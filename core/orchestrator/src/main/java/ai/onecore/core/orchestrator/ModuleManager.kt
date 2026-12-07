package ai.onecore.core.orchestrator

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

enum class ManagedModuleId(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val githubRepo: String?,
) {
    OPENCODE("opencode", "OpenCode", "Multi-provider coding agent", "anomalyco/opencode"),
    ANTIGRAVITY("antigravity", "Antigravity", "Gemini & cloud reasoning", null),
    OBSCURA("obscura", "Obscura Browser", "Headless Rust agent browser", "h4ckf0r0day/obscura"),
}

sealed interface ModuleInstallState {
    data object NotInstalled : ModuleInstallState
    data class Downloading(val progress: Float) : ModuleInstallState
    data object Installing : ModuleInstallState
    data class Installed(val version: String, val updateVersion: String? = null) : ModuleInstallState
    data class Failed(val reason: String) : ModuleInstallState
}

data class ManagedModuleInfo(
    val module: ManagedModuleId,
    val state: ModuleInstallState,
)

class ModuleManager(
    private val context: Context,
    private val bridge: BridgeProcessManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("onecore_modules", Context.MODE_PRIVATE)
    private val rootDir = File(context.filesDir, "onecore-modules").apply { mkdirs() }

    private val _modules = MutableStateFlow(loadInitialStates())
    val modules: StateFlow<List<ManagedModuleInfo>> = _modules.asStateFlow()

    private fun loadInitialStates(): List<ManagedModuleInfo> = ManagedModuleId.entries.map { mod ->
        val installedVer = prefs.getString("ver_${mod.id}", null)
        val pendingUpdate = prefs.getString("upd_${mod.id}", null)
        val binaryPresent = if (mod == ManagedModuleId.OPENCODE) {
            File(bridge.homeDir, ".opencode/bin/opencode").exists()
        } else {
            true
        }
        val state = if (!installedVer.isNullOrBlank() && binaryPresent) {
            ModuleInstallState.Installed(installedVer, pendingUpdate)
        } else {
            ModuleInstallState.NotInstalled
        }
        ManagedModuleInfo(mod, state)
    }

    private fun setState(mod: ManagedModuleId, state: ModuleInstallState) {
        _modules.update { list ->
            list.map { if (it.module == mod) it.copy(state = state) else it }
        }
    }

    fun isInstalled(mod: ManagedModuleId): Boolean =
        _modules.value.firstOrNull { it.module == mod }?.state is ModuleInstallState.Installed

    fun installOrUpdate(mod: ManagedModuleId) {
        val current = _modules.value.firstOrNull { it.module == mod }?.state
        if (current is ModuleInstallState.Downloading || current is ModuleInstallState.Installing) return

        scope.launch {
            setState(mod, ModuleInstallState.Downloading(0.05f))

            if (mod == ManagedModuleId.OPENCODE) {
                if (!bridge.awaitReady()) {
                    setState(mod, ModuleInstallState.Failed("Bridge not ready. Tap to retry."))
                    return@launch
                }
                if (tryBridgeInstall("/api/opencode/cli/install", "/api/opencode/cli/job")) {
                    setState(mod, ModuleInstallState.Installing)
                    delay(500)
                    prefs.edit().putString("ver_${mod.id}", "opencode-cli").remove("upd_${mod.id}").apply()
                    setState(mod, ModuleInstallState.Installed(version = "opencode-cli", updateVersion = null))
                } else {
                    setState(mod, ModuleInstallState.Failed("OpenCode install failed. Tap to retry."))
                }
                return@launch
            }

            val latestTag = mod.githubRepo?.let { fetchLatestReleaseTag(it) }
            val targetVersion = latestTag?.first ?: "1.0.0"
            val assetUrl = latestTag?.second

            if (assetUrl != null) {
                val modDir = File(rootDir, mod.id).apply { mkdirs() }
                val outFile = File(modDir, "module.pkg")
                val ok = downloadWithProgress(assetUrl, outFile) { p ->
                    setState(mod, ModuleInstallState.Downloading(p))
                }
                if (!ok) {
                    setState(mod, ModuleInstallState.Failed("Download failed. Tap to retry."))
                    return@launch
                }
            } else {
                // Smooth progress when module uses built-in/bundled runtime
                for (step in 1..10) {
                    delay(90)
                    setState(mod, ModuleInstallState.Downloading(step / 10f))
                }
            }

            // Setup / unpack phase (spinning green circle)
            setState(mod, ModuleInstallState.Installing)
            val modDir = File(rootDir, mod.id).apply { mkdirs() }
            File(modDir, "manifest.txt").writeText("module=${mod.id}\nversion=$targetVersion\n")
            delay(750)

            prefs.edit()
                .putString("ver_${mod.id}", targetVersion)
                .remove("upd_${mod.id}")
                .apply()
            setState(mod, ModuleInstallState.Installed(version = targetVersion, updateVersion = null))
        }
    }

    fun checkUpdates() {
        scope.launch {
            ManagedModuleId.entries.forEach { mod ->
                val repo = mod.githubRepo ?: return@forEach
                val currentVer = prefs.getString("ver_${mod.id}", null) ?: return@forEach
                val latest = fetchLatestReleaseTag(repo)?.first ?: return@forEach
                if (latest != currentVer) {
                    prefs.edit().putString("upd_${mod.id}", latest).apply()
                    setState(mod, ModuleInstallState.Installed(version = currentVer, updateVersion = latest))
                }
            }
        }
    }

    private fun fetchLatestReleaseTag(repo: String): Pair<String, String?>? = runCatching {
        val conn = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "OneCore-Android")
        }
        if (conn.responseCode !in 200..299) return@runCatching null
        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val tag = json.optString("tag_name").ifBlank { "latest" }
        val assets = json.optJSONArray("assets")
        var downloadUrl: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name").lowercase()
                if (name.contains("android") || name.contains("arm64") || name.contains("aarch64")) {
                    downloadUrl = a.optString("browser_download_url")
                    break
                }
            }
        }
        tag to downloadUrl
    }.getOrNull()

    private fun downloadWithProgress(
        urlStr: String,
        dest: File,
        onProgress: (Float) -> Unit,
    ): Boolean = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "OneCore-Android")
        }
        val total = conn.contentLengthLong.coerceAtLeast(1L)
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        conn.inputStream.use { input ->
            tmp.outputStream().use { output ->
                val buf = ByteArray(16 * 1024)
                var readTotal = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                    readTotal += n
                    onProgress((readTotal.toFloat() / total.toFloat()).coerceIn(0.05f, 0.99f))
                }
            }
        }
        if (dest.exists()) dest.delete()
        tmp.renameTo(dest)
        true
    }.getOrDefault(false)

    private suspend fun tryBridgeInstall(startPath: String, pollPath: String): Boolean {
        val started = runCatching {
            val conn = (URL("${BridgeProcessManager.BASE_URL}$startPath").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 2000
                readTimeout = 5000
                doOutput = true
                bridge.applyAuth(this)
            }
            conn.outputStream.use { it.write("{}".toByteArray()) }
            conn.responseCode in 200..299
        }.getOrDefault(false)
        if (!started) return false

        var prog = 0.1f
        repeat(150) {
            delay(1000)
            val snap = runCatching {
                val c = (URL("${BridgeProcessManager.BASE_URL}$pollPath").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2000
                    readTimeout = 3000
                    bridge.applyAuth(this)
                }
                JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            }.getOrNull() ?: return@repeat
            val job = snap.optJSONObject("job") ?: snap
            val running = job.optBoolean("running", false)
            if (running) {
                prog = (prog + 0.04f).coerceAtMost(0.92f)
                setState(ManagedModuleId.OPENCODE, ModuleInstallState.Downloading(prog))
            } else {
                val exit = if (job.isNull("exit_code")) -1 else job.optInt("exit_code", -1)
                return exit == 0
            }
        }
        return false
    }
}
