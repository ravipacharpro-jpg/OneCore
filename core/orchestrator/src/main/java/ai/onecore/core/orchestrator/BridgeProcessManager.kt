package ai.onecore.core.orchestrator

import ai.onecore.core.vault.VaultRepository
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class BridgeProcessManager(private val context: Context) {
    val appContext: Context = context.applicationContext
    companion object {
        const val BRIDGE_PORT = 1250
        const val HUB_PORT = 1251
        const val BASE_URL = "http://127.0.0.1:$BRIDGE_PORT"

        /**
         * Every screen/service builds its own BridgeProcessManager, so the old per-instance
         * `startInFlight` flag let two of them unpack glibc into the same paths and spawn two
         * bridges at once (port clash / corrupted binaries). Serialize globally instead.
         */
        private val startMutex = Mutex()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val homeDir = File(context.filesDir, "onecore-home").apply { mkdirs() }
    val prefixDir = File(context.filesDir, "onecore-usr").apply { mkdirs() }
    val glibcDir = prefixDir
    val workspaceDir = File(homeDir, "workspace").apply { mkdirs() }

    @Volatile
    private var process: Process? = null
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    fun ensureStarted() {
        if (process?.isAlive == true && _running.value) return
        scope.launch {
            startMutex.withLock {
                if (pingBridge() && csrfToken().isNotBlank()) {
                    _running.value = true
                    return@withLock
                }
                unpackGlibcIfNeeded()
                startBridgeProcess()
                repeat(30) {
                    if (pingBridge() && csrfToken().isNotBlank()) {
                        _running.value = true
                        return@withLock
                    }
                    delay(250)
                }
            }
        }
    }

    suspend fun awaitReady(timeoutMs: Long = 10000L): Boolean {
        ensureStarted()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (_running.value && csrfToken().isNotBlank()) return true
            if (pingBridge() && csrfToken().isNotBlank()) {
                _running.value = true
                return true
            }
            delay(250)
        }
        return false
    }

    fun csrfToken(): String {
        val f = File(homeDir, ".antigem_bridge/csrf_token.txt")
        return if (f.exists()) f.readText().trim() else ""
    }

    fun authHeaderName(): String? {
        val tok = csrfToken()
        if (tok.isBlank()) return null
        val t12 = tok.padEnd(12, ' ').take(12)
        return "x-ag${t12}_9qx"
    }

    fun applyAuth(conn: HttpURLConnection) {
        authHeaderName()?.let { conn.setRequestProperty(it, "1") }
    }

    private fun unpackGlibcIfNeeded() {
        val loader = File(prefixDir, "glibc/lib/ld-linux-aarch64.so.1")
        val marker = File(prefixDir, ".glibc_unpacked_v2")
        if (!marker.exists() || !loader.exists()) {
            runCatching {
                context.assets.open("glibc-min-arm64.tar.xz").use { raw ->
                    XZInputStream(BufferedInputStream(raw)).use { xz ->
                        TarArchiveInputStream(xz).use { tar ->
                            var entry = tar.nextEntry
                            while (entry != null) {
                                val out = File(prefixDir, entry.name)
                                if (out.canonicalPath.startsWith(prefixDir.canonicalPath)) {
                                    if (entry.isDirectory) {
                                        out.mkdirs()
                                    } else {
                                        out.parentFile?.mkdirs()
                                        out.outputStream().use { tar.copyTo(it) }
                                        if ((entry.mode and 0b001_000_000) != 0 || out.name.contains("ld-linux")) {
                                            out.setExecutable(true, false)
                                        }
                                    }
                                }
                                entry = tar.nextEntry
                            }
                        }
                    }
                }
                marker.writeText("ok")
            }
        }
        loader.setExecutable(true, false)
        ensureDnsFiles()
        ensureObscuraWrapper()
    }

    private fun ensureObscuraWrapper() {
        runCatching {
            val binDir = File(prefixDir, "bin")
            val obscura = File(binDir, "obscura")
            val obscuraElf = File(binDir, "obscura.elf")
            val loader = File(prefixDir, "glibc/lib/ld-linux-aarch64.so.1")
            if (obscura.exists() && !obscuraElf.exists() && obscura.length() > 1024L) {
                val head = ByteArray(4)
                obscura.inputStream().use { it.read(head) }
                if (head[0] == 0x7f.toByte() && head[1] == 'E'.code.toByte() && head[2] == 'L'.code.toByte() && head[3] == 'F'.code.toByte()) {
                    obscura.renameTo(obscuraElf)
                    obscuraElf.setExecutable(true, false)
                }
            }
            if (obscuraElf.exists() && loader.exists()) {
                val wrapper = "#!/system/bin/sh\nexec \"${loader.absolutePath}\" --library-path \"${prefixDir.absolutePath}/glibc/lib:${prefixDir.absolutePath}/lib\" \"${obscuraElf.absolutePath}\" \"\$@\"\n"
                if (!obscura.exists() || obscura.readText() != wrapper) {
                    obscura.writeText(wrapper)
                    obscura.setExecutable(true, false)
                }
            }
        }
    }

    fun restartOpenCodeAsync() {
        scope.launch {
            runCatching {
                val conn = (URL("$BASE_URL/api/opencode/restart").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 3000
                    readTimeout = 20000
                    doOutput = true
                    applyAuth(this)
                }
                conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
                conn.responseCode
            }
        }
    }

    /**
     * Starts the OpenCode engine before the first message, so the chat does not sit on a
     * one-minute cold start. Safe to call repeatedly; the bridge keeps a single engine.
     */
    fun warmOpenCodeAsync() {
        scope.launch {
            repeat(8) {
                val result = runCatching {
                    val conn = (URL("$BASE_URL/api/opencode/start").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 3000
                        readTimeout = 120000
                        doOutput = true
                        applyAuth(this)
                    }
                    conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
                    if (conn.responseCode !in 200..299) null
                    else conn.inputStream.bufferedReader().use { it.readText() }
                }.getOrNull()
                if (result != null) {
                    Log.i("OneCoreBridge", "opencode warm start: $result")
                    return@launch
                }
                delay(4000)
            }
        }
    }

    private fun ensureDnsFiles() {
        val resolvContent = "nameserver 8.8.8.8\nnameserver 8.8.4.4\nnameserver 1.1.1.1\n"
        val hostsContent = "127.0.0.1 localhost\n::1 localhost\n"
        val nsswitchContent = "hosts: files dns\nnetworks: files\nprotocols: files\nservices: files\n"
        listOf(File(prefixDir, "etc"), File(prefixDir, "glibc/etc")).forEach { dir ->
            dir.mkdirs()
            val resolv = File(dir, "resolv.conf")
            if (!resolv.exists()) resolv.writeText(resolvContent)
            val hosts = File(dir, "hosts")
            if (!hosts.exists()) hosts.writeText(hostsContent)
            val nss = File(dir, "nsswitch.conf")
            if (!nss.exists()) nss.writeText(nsswitchContent)
        }
    }

    private fun startBridgeProcess() {
        if (process?.isAlive == true) return
        val bin = File(context.applicationInfo.nativeLibraryDir, "libonecore_bridge.so")
        if (!bin.exists()) return

        val pb = ProcessBuilder(
            bin.absolutePath,
            "-f",
            "--port", BRIDGE_PORT.toString(),
            "--hub-port", HUB_PORT.toString(),
            "--no-claude",
            "--no-dsh",
            "--no-proxy-headers",
            "--dir", workspaceDir.absolutePath,
        )
        pb.directory(workspaceDir)
        pb.redirectErrorStream(true)
        pb.environment().apply {
            put("HOME", homeDir.absolutePath)
            put("PREFIX", prefixDir.absolutePath)
            put("SHELL", "${prefixDir.absolutePath}/bin/bash")
            put("TMPDIR", context.cacheDir.absolutePath)
            put("DEBIAN_FRONTEND", "noninteractive")
            put("GIT_TERMINAL_PROMPT", "0")
            put("PIP_NO_INPUT", "1")
            put("APT_CONFIG", "${prefixDir.absolutePath}/etc/apt/apt.conf")
            put("GLIBC_DIR", glibcDir.absolutePath)
            put("LD_LIBRARY_PATH", "${prefixDir.absolutePath}/lib")
            put("SSL_CERT_FILE", "${prefixDir.absolutePath}/etc/tls/cert.pem")
            put("CURL_CA_BUNDLE", "${prefixDir.absolutePath}/etc/tls/cert.pem")
            runCatching {
                VaultRepository(context).getToken("github")?.takeIf { it.isNotBlank() }?.let { ghTok ->
                    put("GITHUB_PERSONAL_ACCESS_TOKEN", ghTok)
                    put("GITHUB_TOKEN", ghTok)
                    put("GH_TOKEN", ghTok)
                }
            }
            put(
                "PATH",
                listOf(
                    "${homeDir.absolutePath}/.opencode/bin",
                    "${homeDir.absolutePath}/.local/bin",
                    "${homeDir.absolutePath}/.antigravity/bin",
                    "${prefixDir.absolutePath}/bin",
                    "/system/bin",
                    "/system/xbin",
                ).joinToString(":")
            )
        }
        process = runCatching { pb.start() }.getOrNull()
    }

    private fun pingBridge(): Boolean = runCatching {
        val conn = (URL("$BASE_URL/api/health").openConnection() as HttpURLConnection).apply {
            connectTimeout = 800
            readTimeout = 800
        }
        conn.responseCode in 200..499
    }.onFailure {
        Log.w("OneCoreBridge", "pingBridge failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(false)
}
