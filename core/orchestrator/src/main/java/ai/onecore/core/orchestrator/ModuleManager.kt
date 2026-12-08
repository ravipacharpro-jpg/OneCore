package ai.onecore.core.orchestrator

import android.content.Context
import android.system.Os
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
import java.util.zip.ZipFile

enum class ManagedModuleId(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val githubRepo: String?,
) {
    LINUX_ENV("linux_env", "Linux Environment", "Isolated bash, curl & CLI tools", null),
    OPENCODE("opencode", "OpenCode", "Multi-provider coding agent", "anomalyco/opencode"),
    GEMINI_CLI("gemini_cli", "Gemini CLI", "Google OAuth coding agent (Node + CLI)", "google-gemini/gemini-cli"),
    OBSCURA("obscura", "Obscura Browser", "Headless Rust agent browser", "h4ckf0r0day/obscura"),
    ADB_TOOLS("adb_tools", "ADB Tools", "Wireless ADB & device control", null),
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

    private fun relocateLinuxEnvConfigs() {
        runCatching {
            val usr = bridge.prefixDir
            if (!File(usr, "bin/bash").exists()) return
            File(usr, "tmp").mkdirs()
            File(usr, "var/cache/apt/archives/partial").mkdirs()
            File(usr, "var/lib/apt/lists/partial").mkdirs()
            val files = buildList {
                add(File(usr, "etc/apt/sources.list"))
                add(File(usr, "etc/apt/apt.conf"))
                add(File(usr, "bin/pkg"))
                File(usr, "etc/apt/sources.list.d").listFiles()?.let { addAll(it) }
            }
            files.forEach { f ->
                if (f.exists() && f.isFile) {
                    val txt = f.readText()
                    if (txt.contains("/data/data/com.termux/files/usr")) {
                        f.writeText(txt.replace("/data/data/com.termux/files/usr", usr.absolutePath))
                    }
                }
            }
            val pkgShim = """
                |#!${usr.absolutePath}/bin/bash
                |set -e
                |PREFIX="${usr.absolutePath}"
                |export LD_LIBRARY_PATH="${'$'}PREFIX/lib"
                |export PATH="${'$'}PREFIX/bin:/system/bin"
                |export TMPDIR="${'$'}PREFIX/tmp"
                |export SSL_CERT_FILE="${'$'}PREFIX/etc/tls/cert.pem"
                |mkdir -p "${'$'}TMPDIR"
                |CMD="${'$'}1"
                |if [ "${'$'}CMD" = "update" ]; then
                |  curl -fsSL "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages" -o "${'$'}TMPDIR/Packages.idx"
                |  echo "Package index updated."
                |  exit 0
                |fi
                |if [ "${'$'}CMD" = "install" ] || [ "${'$'}CMD" = "in" ]; then
                |  shift
                |  [ -s "${'$'}TMPDIR/Packages.idx" ] || curl -fsSL "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages" -o "${'$'}TMPDIR/Packages.idx"
                |  for P in "${'$'}@"; do
                |    [ "${'$'}P" = "-y" ] && continue
                |    REL=$(awk -v pkg="${'$'}P" 'BEGIN{RS="\n\n"} ${'$'}0 ~ ("Package: " pkg "\n"){for(i=1;i<=NF;i++){if(${'$'}i=="Filename:"){print ${'$'}(i+1); exit}}}' "${'$'}TMPDIR/Packages.idx")
                |    if [ -n "${'$'}REL" ]; then
                |      echo "Installing ${'$'}P..."
                |      curl -fsSL "https://packages.termux.dev/apt/termux-main/${'$'}REL" -o "${'$'}TMPDIR/${'$'}P.deb"
                |      rm -rf "${'$'}TMPDIR/unp_${'$'}P" && mkdir -p "${'$'}TMPDIR/unp_${'$'}P"
                |      "${'$'}PREFIX/bin/dpkg-deb" -x "${'$'}TMPDIR/${'$'}P.deb" "${'$'}TMPDIR/unp_${'$'}P"
                |      if [ -d "${'$'}TMPDIR/unp_${'$'}P/data/data/com.termux/files/usr" ]; then
                |        cp -af "${'$'}TMPDIR/unp_${'$'}P/data/data/com.termux/files/usr/." "${'$'}PREFIX/"
                |      fi
                |      rm -rf "${'$'}TMPDIR/${'$'}P.deb" "${'$'}TMPDIR/unp_${'$'}P"
                |    else
                |      echo "Package not found: ${'$'}P"
                |    fi
                |  done
                |  exit 0
                |fi
                |echo "Usage: onecore-pkg update | install <pkg>..."
            """.trimMargin()
            val pkgFile = File(usr, "bin/onecore-pkg")
            pkgFile.writeText(pkgShim)
            pkgFile.setExecutable(true, false)
            val pkgAlias = File(usr, "bin/pkg")
            pkgAlias.writeText(pkgShim)
            pkgAlias.setExecutable(true, false)
        }
    }

    private fun loadInitialStates(): List<ManagedModuleInfo> {
        relocateLinuxEnvConfigs()
        return ManagedModuleId.entries.map { mod ->
        val binaryPresent = when (mod) {
            ManagedModuleId.LINUX_ENV -> File(bridge.prefixDir, "bin/bash").exists() && File(bridge.prefixDir, "bin/curl").exists()
            ManagedModuleId.OPENCODE -> File(bridge.homeDir, ".opencode/bin/opencode").exists()
            ManagedModuleId.GEMINI_CLI -> GoogleCliAccountManager(bridge).findGeminiBinary() != null
            ManagedModuleId.OBSCURA -> File(bridge.prefixDir, "bin/obscura").exists()
            ManagedModuleId.ADB_TOOLS -> File(bridge.prefixDir, "bin/adb").exists()
        }
        val installedVer = prefs.getString("ver_${mod.id}", null) ?: when {
            mod == ManagedModuleId.LINUX_ENV && binaryPresent -> "termux-bootstrap"
            mod == ManagedModuleId.OPENCODE && binaryPresent -> "opencode-cli"
            mod == ManagedModuleId.GEMINI_CLI && binaryPresent -> "gemini-cli"
            mod == ManagedModuleId.OBSCURA && binaryPresent -> "v0.2.8"
            mod == ManagedModuleId.ADB_TOOLS && binaryPresent -> "android-tools"
            else -> null
        }
        val pendingUpdate = if (mod.githubRepo == null) {
            prefs.edit().remove("upd_${mod.id}").apply()
            null
        } else {
            prefs.getString("upd_${mod.id}", null)
        }
        val state = if (!installedVer.isNullOrBlank() && binaryPresent) {
            ModuleInstallState.Installed(installedVer, pendingUpdate)
        } else {
            ModuleInstallState.NotInstalled
        }
        ManagedModuleInfo(mod, state)
    }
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

            if (mod == ManagedModuleId.LINUX_ENV) {
                val ok = installLinuxEnv()
                if (!ok) {
                    setState(mod, ModuleInstallState.Failed("Linux environment setup failed. Tap to retry."))
                }
                return@launch
            }

            if (mod == ManagedModuleId.OPENCODE) {
                if (!bridge.awaitReady()) {
                    setState(mod, ModuleInstallState.Failed("Bridge not ready. Tap to retry."))
                    return@launch
                }
                if (tryBridgeInstall(mod, "/api/opencode/cli/install", "/api/opencode/cli/job")) {
                    setState(mod, ModuleInstallState.Installing)
                    delay(500)
                    val resolvedVer = mod.githubRepo?.let { fetchLatestReleaseTag(it)?.first }
                        ?: prefs.getString("upd_${mod.id}", null)
                        ?: "opencode-cli"
                    prefs.edit().putString("ver_${mod.id}", resolvedVer).remove("upd_${mod.id}").apply()
                    setState(mod, ModuleInstallState.Installed(version = resolvedVer, updateVersion = null))
                } else {
                    setState(mod, ModuleInstallState.Failed("OpenCode install failed. Tap to retry."))
                }
                return@launch
            }

            if (mod == ManagedModuleId.OBSCURA) {
                installObscura()
                return@launch
            }
            if (mod == ManagedModuleId.ADB_TOOLS) {
                installAdbTools()
                return@launch
            }
            if (mod == ManagedModuleId.GEMINI_CLI) {
                setState(mod, ModuleInstallState.Downloading(0.25f))
                val res = GoogleCliAccountManager(bridge).ensureGeminiCliInstalled { status ->
                    if (status.contains("gemini-cli", ignoreCase = true)) {
                        setState(mod, ModuleInstallState.Downloading(0.75f))
                    }
                }
                res.fold(
                    onSuccess = {
                        setState(mod, ModuleInstallState.Installing)
                        val resolvedVer = mod.githubRepo?.let { fetchLatestReleaseTag(it)?.first }
                            ?: prefs.getString("upd_${mod.id}", null)
                            ?: "gemini-cli"
                        prefs.edit().putString("ver_${mod.id}", resolvedVer).remove("upd_${mod.id}").apply()
                        setState(mod, ModuleInstallState.Installed(version = resolvedVer, updateVersion = null))
                    },
                    onFailure = { err ->
                        setState(mod, ModuleInstallState.Failed(err.message?.take(120) ?: "Gemini CLI install failed"))
                    },
                )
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
                val sameVersion = latest.removePrefix("v").equals(currentVer.removePrefix("v"), ignoreCase = true)
                if (!sameVersion) {
                    prefs.edit().putString("upd_${mod.id}", latest).apply()
                    setState(mod, ModuleInstallState.Installed(version = currentVer, updateVersion = latest))
                } else {
                    prefs.edit().remove("upd_${mod.id}").apply()
                    setState(mod, ModuleInstallState.Installed(version = currentVer, updateVersion = null))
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
                if (name.contains("aarch64-linux-stealth") || name.contains("android") || name.contains("arm64") || name.contains("aarch64-linux")) {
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
        if (conn.responseCode !in 200..299) return@runCatching false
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

    fun deleteModule(mod: ManagedModuleId) {
        scope.launch(Dispatchers.IO) {
            when (mod) {
                ManagedModuleId.LINUX_ENV -> {
                    bridge.prefixDir.deleteRecursively()
                }
                ManagedModuleId.OPENCODE -> {
                    File(bridge.homeDir, ".opencode").deleteRecursively()
                }
                ManagedModuleId.OBSCURA -> {
                    File(bridge.prefixDir, "bin/obscura").delete()
                    File(bridge.prefixDir, "bin/obscura.elf").delete()
                    File(bridge.homeDir, ".obscura").deleteRecursively()
                }
                ManagedModuleId.ADB_TOOLS -> {
                    File(bridge.prefixDir, "bin/adb").delete()
                }
                ManagedModuleId.GEMINI_CLI -> {
                    File(bridge.homeDir, ".npm-global/bin/gemini").delete()
                    File(bridge.homeDir, ".npm-global/lib/node_modules/@google/gemini-cli").deleteRecursively()
                }
            }
            File(rootDir, mod.id).deleteRecursively()
            prefs.edit().remove("ver_${mod.id}").remove("upd_${mod.id}").apply()
            setState(mod, ModuleInstallState.NotInstalled)
        }
    }

    private fun installAdbTools(): Boolean {
        val usrDir = bridge.prefixDir
        val bashBin = File(usrDir, "bin/bash")
        if (!bashBin.exists()) {
            setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Failed("Install Linux Environment first."))
            return false
        }
        setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Downloading(0.10f))
        relocateLinuxEnvConfigs()
        val adbBin = File(usrDir, "bin/adb")
        val tmpDir = File(usrDir, "tmp").apply { mkdirs() }

        val pkgIndex = runCatching {
            val conn = (URL("https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages").openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 30000
                setRequestProperty("User-Agent", "OneCore-Android")
            }
            if (conn.responseCode !in 200..299) error("Packages HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
        }.getOrElse { err ->
            setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Failed("Index fetch failed: ${err.message}"))
            return false
        }

        val filenameMap = HashMap<String, String>()
        val depsMap = HashMap<String, List<String>>()
        pkgIndex.split("\n\n").forEach { block ->
            var pkgName = ""
            var fileRel = ""
            var deps = emptyList<String>()
            block.lineSequence().forEach { line ->
                when {
                    line.startsWith("Package: ") -> pkgName = line.removePrefix("Package: ").trim()
                    line.startsWith("Filename: ") -> fileRel = line.removePrefix("Filename: ").trim()
                    line.startsWith("Depends: ") -> {
                        deps = line.removePrefix("Depends: ")
                            .split(",")
                            .map { it.trim().substringBefore(" ").substringBefore("(").trim() }
                            .filter { it.isNotBlank() }
                    }
                }
            }
            if (pkgName.isNotEmpty() && fileRel.isNotEmpty()) {
                filenameMap[pkgName] = fileRel
                depsMap[pkgName] = deps
            }
        }

        val queue = ArrayDeque<String>()
        val toInstall = linkedSetOf<String>()
        queue.add("android-tools")
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur in toInstall || !filenameMap.containsKey(cur)) continue
            toInstall.add(cur)
            depsMap[cur].orEmpty().forEach { dep ->
                if (dep !in toInstall && filenameMap.containsKey(dep)) {
                    queue.add(dep)
                }
            }
        }

        if ("android-tools" !in toInstall) {
            setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Failed("android-tools not found in Termux index."))
            return false
        }

        val totalPkgs = toInstall.size.coerceAtLeast(1)
        var doneCount = 0
        for (pkg in toInstall) {
            val rel = filenameMap[pkg] ?: continue
            val debFile = File(tmpDir, "${pkg}.deb")
            val ok = downloadWithProgress("https://packages.termux.dev/apt/termux-main/$rel", debFile) { p ->
                val overall = (doneCount + p) / totalPkgs.toFloat()
                setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Downloading(overall.coerceIn(0.1f, 0.95f)))
            }
            if (!ok) {
                setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Failed("Failed downloading $pkg"))
                return false
            }
            setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Installing)
            val extractDir = File(tmpDir, "unpack_$pkg").apply { deleteRecursively(); mkdirs() }
            val unpackCmd = "cd '${extractDir.absolutePath}' && '${usrDir.absolutePath}/bin/dpkg-deb' -x '${debFile.absolutePath}' '${extractDir.absolutePath}' && if [ -d '${extractDir.absolutePath}/data/data/com.termux/files/usr' ]; then cp -af '${extractDir.absolutePath}/data/data/com.termux/files/usr/.' '${usrDir.absolutePath}/'; fi"
            val pb = ProcessBuilder(bashBin.absolutePath, "-c", unpackCmd)
            pb.environment().apply {
                put("HOME", bridge.homeDir.absolutePath)
                put("PREFIX", usrDir.absolutePath)
                put("TMPDIR", tmpDir.absolutePath)
                put("PATH", "${usrDir.absolutePath}/bin:/system/bin")
                put("LD_LIBRARY_PATH", "${usrDir.absolutePath}/lib")
            }
            pb.redirectErrorStream(true)
            val exitCode = runCatching {
                val proc = pb.start()
                proc.inputStream.bufferedReader().readText()
                proc.waitFor()
            }.getOrDefault(-1)
            debFile.delete()
            extractDir.deleteRecursively()
            if (exitCode != 0 && pkg == "android-tools") {
                setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Failed("Unpack failed for $pkg (exit $exitCode)"))
                return false
            }
            doneCount++
        }

        adbBin.setExecutable(true, false)
        return if (adbBin.exists()) {
            prefs.edit()
                .putString("ver_${ManagedModuleId.ADB_TOOLS.id}", "android-tools")
                .remove("upd_${ManagedModuleId.ADB_TOOLS.id}")
                .apply()
            setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Installed(version = "android-tools", updateVersion = null))
            true
        } else {
            setState(ManagedModuleId.ADB_TOOLS, ModuleInstallState.Failed("adb binary missing after unpack."))
            false
        }
    }

    private fun installObscura(): Boolean {
        setState(ManagedModuleId.OBSCURA, ModuleInstallState.Downloading(0.05f))
        val release = fetchLatestReleaseTag("h4ckf0r0day/obscura")
        val tag = release?.first ?: "v0.2.8"
        val url = release?.second
            ?: "https://github.com/h4ckf0r0day/obscura/releases/download/v0.2.8/obscura-aarch64-linux-stealth.tar.gz"
        val tmpTarGz = File(context.cacheDir, "obscura-aarch64.tar.gz")
        val ok = downloadWithProgress(url, tmpTarGz) { p ->
            setState(ManagedModuleId.OBSCURA, ModuleInstallState.Downloading(p))
        }
        if (!ok) {
            setState(ManagedModuleId.OBSCURA, ModuleInstallState.Failed("Obscura download failed. Tap to retry."))
            return false
        }
        setState(ManagedModuleId.OBSCURA, ModuleInstallState.Installing)
        val binDir = File(bridge.prefixDir, "bin").apply { mkdirs() }
        val outBin = File(binDir, "obscura.elf")
        val wrapperBin = File(binDir, "obscura")
        File(bridge.homeDir, ".obscura").mkdirs()

        val extracted = runCatching {
            java.util.zip.GZIPInputStream(tmpTarGz.inputStream().buffered()).use { gz ->
                val header = ByteArray(512)
                var wrote = false
                while (true) {
                    val read = readFully(gz, header)
                    if (read < 512 || header.all { it == 0.toByte() }) break
                    val rawName = String(header, 0, 100, Charsets.UTF_8).trimEnd('\u0000', ' ')
                    val sizeOctal = String(header, 124, 12, Charsets.UTF_8).trimEnd('\u0000', ' ')
                    val fileSize = sizeOctal.toLongOrNull(8) ?: 0L
                    val typeFlag = header[156].toInt().toChar()
                    val isRegFile = typeFlag == '0' || typeFlag == '\u0000'
                    val baseName = rawName.substringAfterLast('/')
                    if (isRegFile && fileSize > 0L && (baseName == "obscura" || baseName.startsWith("obscura-"))) {
                        outBin.outputStream().use { out ->
                            copyExact(gz, out, fileSize)
                        }
                        outBin.setExecutable(true, false)
                        wrote = true
                        val rem = (512 - (fileSize % 512)) % 512
                        if (rem > 0) skipExact(gz, rem)
                        break
                    } else {
                        val padded = ((fileSize + 511L) / 512L) * 512L
                        skipExact(gz, padded)
                    }
                }
                wrote
            }
        }.getOrDefault(false)
        tmpTarGz.delete()

        return if (extracted && outBin.exists()) {
            val loader = File(bridge.prefixDir, "glibc/lib/ld-linux-aarch64.so.1")
            if (loader.exists()) {
                val wrapper = "#!/system/bin/sh\nexec \"${loader.absolutePath}\" --library-path \"${bridge.prefixDir.absolutePath}/glibc/lib:${bridge.prefixDir.absolutePath}/lib\" \"${outBin.absolutePath}\" \"\$@\"\n"
                wrapperBin.writeText(wrapper)
                wrapperBin.setExecutable(true, false)
            } else {
                outBin.copyTo(wrapperBin, overwrite = true)
                wrapperBin.setExecutable(true, false)
            }
            prefs.edit()
                .putString("ver_${ManagedModuleId.OBSCURA.id}", tag)
                .remove("upd_${ManagedModuleId.OBSCURA.id}")
                .apply()
            setState(ManagedModuleId.OBSCURA, ModuleInstallState.Installed(version = tag, updateVersion = null))
            true
        } else {
            setState(ManagedModuleId.OBSCURA, ModuleInstallState.Failed("Obscura unpack failed."))
            false
        }
    }

    private fun readFully(input: java.io.InputStream, buf: ByteArray): Int {
        var offset = 0
        while (offset < buf.size) {
            val n = input.read(buf, offset, buf.size - offset)
            if (n <= 0) break
            offset += n
        }
        return offset
    }

    private fun copyExact(input: java.io.InputStream, out: java.io.OutputStream, bytes: Long) {
        val buf = ByteArray(16 * 1024)
        var left = bytes
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) break
            out.write(buf, 0, n)
            left -= n
        }
    }

    private fun skipExact(input: java.io.InputStream, bytes: Long) {
        var left = bytes
        val buf = ByteArray(8192)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) break
            left -= n
        }
    }

    private fun installLinuxEnv(): Boolean {
        setState(ManagedModuleId.LINUX_ENV, ModuleInstallState.Downloading(0.05f))
        val candidateUrls = resolveBootstrapUrls()
        val tmpZip = File(context.cacheDir, "onecore-bootstrap-aarch64.zip")
        var downloaded = false
        for (url in candidateUrls) {
            val ok = downloadWithProgress(url, tmpZip) { p ->
                setState(ManagedModuleId.LINUX_ENV, ModuleInstallState.Downloading(p))
            }
            if (ok && tmpZip.length() > 5L * 1024 * 1024) {
                downloaded = true
                break
            }
            tmpZip.delete()
        }
        if (!downloaded) {
            setState(ManagedModuleId.LINUX_ENV, ModuleInstallState.Failed("Bootstrap download failed."))
            return false
        }

        setState(ManagedModuleId.LINUX_ENV, ModuleInstallState.Installing)
        val extracted = runCatching {
            val symlinks = mutableListOf<Pair<String, String>>()
            ZipFile(tmpZip).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.name == "SYMLINKS.txt" || entry.name.endsWith("/SYMLINKS.txt")) {
                        zip.getInputStream(entry).bufferedReader().useLines { lines ->
                            lines.forEach { line ->
                                val parts = line.trim().split("←")
                                if (parts.size == 2) symlinks.add(parts[0].trim() to parts[1].trim())
                            }
                        }
                        continue
                    }
                    val rel = entry.name.removePrefix("./").removePrefix("/")
                    if (rel.isEmpty() || rel.contains("..")) continue
                    val out = File(bridge.prefixDir, rel)
                    if (!out.parentFile?.canonicalPath.orEmpty().startsWith(bridge.prefixDir.canonicalPath)) continue
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        if (out.exists() || runCatching { Os.lstat(out.absolutePath) != null }.getOrDefault(false)) {
                            out.setWritable(true, true)
                            out.delete()
                        }
                        zip.getInputStream(entry).use { input ->
                            out.outputStream().use { input.copyTo(it) }
                        }
                        if (rel.startsWith("bin/") || rel.startsWith("libexec/") || rel.startsWith("lib/apt/methods/")) {
                            out.setExecutable(true, false)
                        }
                    }
                }
            }
            for ((rawTarget, linkRel) in symlinks) {
                val target = rawTarget.replace("/data/data/com.termux/files/usr", bridge.prefixDir.absolutePath)
                val rel = linkRel.removePrefix("./").removePrefix("/")
                if (rel.isEmpty() || rel.contains("..")) continue
                val linkFile = File(bridge.prefixDir, rel)
                if (!linkFile.canonicalPath.startsWith(bridge.prefixDir.canonicalPath)) continue
                linkFile.parentFile?.mkdirs()
                if (linkFile.exists()) linkFile.delete()
                runCatching { Os.symlink(target, linkFile.absolutePath) }
            }
            true
        }.getOrDefault(false)
        tmpZip.delete()

        return if (extracted && File(bridge.prefixDir, "bin/bash").exists()) {
            relocateLinuxEnvConfigs()
            prefs.edit()
                .putString("ver_${ManagedModuleId.LINUX_ENV.id}", "termux-bootstrap")
                .remove("upd_${ManagedModuleId.LINUX_ENV.id}")
                .apply()
            setState(ManagedModuleId.LINUX_ENV, ModuleInstallState.Installed(version = "termux-bootstrap", updateVersion = null))
            true
        } else {
            setState(ManagedModuleId.LINUX_ENV, ModuleInstallState.Failed("Bootstrap extraction failed."))
            false
        }
    }

    private fun resolveBootstrapUrls(): List<String> {
        val urls = mutableListOf<String>()
        runCatching {
            val conn = (URL("https://api.github.com/repos/termux/termux-packages/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "OneCore-Android")
            }
            if (conn.responseCode in 200..299) {
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.optString("name") == "bootstrap-aarch64.zip") {
                            val u = a.optString("browser_download_url")
                            if (u.isNotBlank()) urls.add(u)
                        }
                    }
                }
            }
        }
        listOf(
            "bootstrap-2026.08.30-r1+apt.android-7",
            "bootstrap-2026.08.23-r1+apt.android-7",
            "bootstrap-2026.08.16-r1+apt.android-7",
        ).forEach { tag ->
            val enc = tag.replace("+", "%2B")
            urls.add("https://github.com/termux/termux-packages/releases/download/$enc/bootstrap-aarch64.zip")
        }
        return urls
    }

    private suspend fun tryBridgeInstall(mod: ManagedModuleId, startPath: String, pollPath: String): Boolean {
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
                setState(mod, ModuleInstallState.Downloading(prog))
            } else {
                val exit = if (job.isNull("exit_code")) -1 else job.optInt("exit_code", -1)
                return exit == 0
            }
        }
        return false
    }
}
