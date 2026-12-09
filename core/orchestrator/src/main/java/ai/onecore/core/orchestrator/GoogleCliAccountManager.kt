package ai.onecore.core.orchestrator

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class GoogleCliAccount(
    val email: String,
    val isActive: Boolean,
    val profileKey: String,
)

class GoogleCliAccountManager(private val bridge: BridgeProcessManager) {

    private val geminiDir: File
        get() = File(bridge.homeDir, ".gemini").apply { mkdirs() }

    private val profilesRoot: File
        get() = File(bridge.homeDir, ".onecore-google-profiles").apply { mkdirs() }

    private val oauthCredsFile: File
        get() = File(geminiDir, "oauth_creds.json")

    private val googleAccountsFile: File
        get() = File(geminiDir, "google_accounts.json")

    fun findGeminiBinary(): File? {
        val candidates = listOf(
            File(bridge.homeDir, ".npm-global/lib/node_modules/@google/gemini-cli/bundle/gemini.js"),
            File(bridge.homeDir, ".npm-global/lib/node_modules/@google/gemini-cli/dist/index.js"),
            File(bridge.prefixDir, "lib/node_modules/@google/gemini-cli/bundle/gemini.js"),
            File(bridge.prefixDir, "lib/node_modules/@google/gemini-cli/dist/index.js"),
            File(bridge.homeDir, ".npm-global/bin/gemini"),
            File(bridge.prefixDir, "bin/gemini"),
        )
        return candidates.firstOrNull { it.exists() }
    }

    fun activeEmail(): String? {
        if (!oauthCredsFile.exists() || oauthCredsFile.length() < 10L) return null
        return runCatching {
            val json = JSONObject(googleAccountsFile.readText())
            json.optString("active").trim().takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /** Back up the currently active ~/.gemini credentials into its profile folder. */
    fun syncActiveProfile() {
        val email = activeEmail() ?: return
        if (!oauthCredsFile.exists() || !googleAccountsFile.exists()) return
        val dir = File(profilesRoot, sanitizeKey(email)).apply { mkdirs() }
        oauthCredsFile.copyTo(File(dir, "oauth_creds.json"), overwrite = true)
        googleAccountsFile.copyTo(File(dir, "google_accounts.json"), overwrite = true)
    }

    fun listAccounts(): List<GoogleCliAccount> {
        syncActiveProfile()
        val current = activeEmail()
        val accounts = mutableListOf<GoogleCliAccount>()
        profilesRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach { dir ->
            val creds = File(dir, "oauth_creds.json")
            val accFile = File(dir, "google_accounts.json")
            if (creds.exists() && accFile.exists()) {
                val email = runCatching {
                    JSONObject(accFile.readText()).optString("active").trim()
                }.getOrNull().orEmpty()
                if (email.isNotBlank()) {
                    accounts.add(
                        GoogleCliAccount(
                            email = email,
                            isActive = email.equals(current, ignoreCase = true),
                            profileKey = dir.name,
                        ),
                    )
                }
            }
        }
        return accounts
    }

    fun switchAccount(email: String): Boolean {
        syncActiveProfile()
        val dir = File(profilesRoot, sanitizeKey(email))
        val creds = File(dir, "oauth_creds.json")
        val accFile = File(dir, "google_accounts.json")
        if (!creds.exists() || !accFile.exists()) return false
        creds.copyTo(oauthCredsFile, overwrite = true)
        accFile.copyTo(googleAccountsFile, overwrite = true)
        return true
    }

    fun removeAccount(email: String) {
        val current = activeEmail()
        File(profilesRoot, sanitizeKey(email)).deleteRecursively()
        if (email.equals(current, ignoreCase = true)) {
            oauthCredsFile.delete()
            googleAccountsFile.delete()
        }
    }

    suspend fun ensureGeminiCliInstalled(onStatus: (String) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            findGeminiBinary()?.let { return@runCatching it }
            val bash = File(bridge.prefixDir, "bin/bash").takeIf { it.exists() }?.absolutePath ?: "/system/bin/sh"
            val nodeBin = File(bridge.prefixDir, "bin/node")
            val npmBin = File(bridge.prefixDir, "bin/npm")
            val npmCliJs = File(bridge.prefixDir, "lib/node_modules/npm/bin/npm-cli.js")
            if (!nodeBin.exists()) {
                onStatus("Installing Node.js runtime...")
                TermuxPkgInstaller.installPackage(bridge, "nodejs-lts", onStatus)
                    .recoverCatching { TermuxPkgInstaller.installPackage(bridge, "nodejs", onStatus).getOrThrow() }
                    .getOrThrow()
            }
            val certFile = File(bridge.prefixDir, "etc/tls/cert.pem")
            if (!certFile.exists()) {
                onStatus("Installing CA certificates...")
                TermuxPkgInstaller.installPackage(bridge, "ca-certificates", onStatus)
            }
            if (!npmBin.exists() && !npmCliJs.exists()) {
                onStatus("Installing npm package manager...")
                TermuxPkgInstaller.installPackage(bridge, "npm", onStatus).getOrThrow()
            }
            if (!nodeBin.exists()) error("node binary missing after install")
            val npmCmd = when {
                npmCliJs.exists() -> "\"${nodeBin.absolutePath}\" \"${npmCliJs.absolutePath}\""
                npmBin.exists() -> "\"${npmBin.absolutePath}\""
                else -> error("npm missing after nodejs install")
            }
            onStatus("Installing @google/gemini-cli...")
            val caFlag = if (certFile.exists()) "$npmCmd config set cafile \"${certFile.absolutePath}\" && " else ""
            val npmRes = runShell(
                bash,
                "${caFlag}$npmCmd config set prefix \"${bridge.homeDir.absolutePath}/.npm-global\" && $npmCmd install -g @google/gemini-cli",
            )
            if (npmRes.first != 0) error("Failed to install @google/gemini-cli: ${npmRes.second.takeLast(300)}")
            // Ensure xdg-open / termux-open-url shims inside onecore-usr/bin print OAuth URLs cleanly
            listOf("xdg-open", "termux-open-url").forEach { shimName ->
                val shim = File(bridge.prefixDir, "bin/$shimName")
                if (!shim.exists()) {
                    shim.writeText("#!${bash}\necho \"\$1\"\n")
                    shim.setExecutable(true, false)
                }
            }
            patchGeminiCliForAndroid()
            findGeminiBinary() ?: error("gemini binary not found after install")
        }
    }

    suspend fun startGoogleOAuthLogin(
        onStatus: (String) -> Unit,
        onAuthUrl: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            syncActiveProfile()
            val geminiBin = ensureGeminiCliInstalled(onStatus).getOrElse { throw it }

            // Clear active ~/.gemini auth so a fresh Google account login starts without overwriting saved ones
            oauthCredsFile.delete()
            googleAccountsFile.delete()

            // Force oauth-personal auth type in ~/.gemini/settings.json
            val settingsFile = File(geminiDir, "settings.json")
            val settingsJson = runCatching { JSONObject(settingsFile.readText()) }.getOrElse { JSONObject() }
            val securityObj = settingsJson.optJSONObject("security") ?: JSONObject()
            val authObj = securityObj.optJSONObject("auth") ?: JSONObject()
            authObj.put("selectedType", "oauth-personal")
            securityObj.put("auth", authObj)
            settingsJson.put("security", securityObj)
            settingsFile.writeText(settingsJson.toString(2))

            onStatus("Starting Google OAuth login...")
            patchGeminiCliForAndroid()
            val bash = File(bridge.prefixDir, "bin/bash").takeIf { it.exists() }?.absolutePath ?: "/system/bin/sh"
            listOf("xdg-open", "termux-open-url").forEach { shimName ->
                val shim = File(bridge.prefixDir, "bin/$shimName")
                if (!shim.exists()) {
                    shim.writeText("#!${bash}\necho \"\$1\"\n")
                    shim.setExecutable(true, false)
                }
            }
            val cmd = if (geminiBin.name.endsWith(".js")) {
                "\"${File(bridge.prefixDir, "bin/node").absolutePath}\" \"${geminiBin.absolutePath}\" -p \"ping\""
            } else {
                "\"${geminiBin.absolutePath}\" -p \"ping\""
            }
            val pb = ProcessBuilder(bash, "-lc", cmd).apply {
                directory(bridge.workspaceDir)
                redirectErrorStream(true)
                environment().apply {
                    put("HOME", bridge.homeDir.absolutePath)
                    put("PREFIX", bridge.prefixDir.absolutePath)
                    put("TMPDIR", File(bridge.prefixDir, "tmp").apply { mkdirs() }.absolutePath)
                    put("LD_LIBRARY_PATH", "${bridge.prefixDir.absolutePath}/lib:${bridge.prefixDir.absolutePath}/glibc/lib")
                    val certPath = File(bridge.prefixDir, "etc/tls/cert.pem").absolutePath
                    put("SSL_CERT_FILE", certPath)
                    put("CURL_CA_BUNDLE", certPath)
                    put("NODE_EXTRA_CA_CERTS", certPath)
                    put("PATH", "${bridge.homeDir.absolutePath}/.npm-global/bin:${bridge.prefixDir.absolutePath}/bin:/system/bin")
                    put("TERMUX_VERSION", "0.118.0")
                    put("NO_BROWSER", "true")
                }
            }
            val proc = pb.start()
            val urlRegex = Regex("""https://accounts\.google\.com/[^\s"'<>]+""")
            var urlOpened = false
            val logTail = StringBuilder()

            val readerThread = Thread {
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        logTail.appendLine(line)
                        if (logTail.length > 2000) logTail.delete(0, logTail.length - 1500)
                        val match = urlRegex.find(line)
                        if (match != null && !urlOpened) {
                            urlOpened = true
                            onStatus("Approve Google Sign-In in browser...")
                            onAuthUrl(match.value)
                        }
                    }
                }
            }.apply { start() }

            val deadline = System.currentTimeMillis() + 180_000L
            while (System.currentTimeMillis() < deadline) {
                val email = activeEmail()
                if (!email.isNullOrBlank() && oauthCredsFile.exists()) {
                    syncActiveProfile()
                    runCatching { proc.destroyForcibly() }
                    return@runCatching email
                }
                if (!proc.isAlive) break
                Thread.sleep(500L)
            }
            runCatching { proc.destroyForcibly() }
            readerThread.join(1000L)
            val finalEmail = activeEmail()
            if (!finalEmail.isNullOrBlank()) {
                syncActiveProfile()
                finalEmail
            } else {
                val fullLog = logTail.toString().trim()
                android.util.Log.e("OneCoreGoogleCli", fullLog)
                error("Google login timed out or failed.\n${fullLog.take(450)}")
            }
        }
    }

    private fun runShell(bash: String, script: String): Pair<Int, String> {
        val pb = ProcessBuilder(bash, "-lc", script).apply {
            directory(bridge.workspaceDir)
            redirectErrorStream(true)
            environment().apply {
                put("HOME", bridge.homeDir.absolutePath)
                put("PREFIX", bridge.prefixDir.absolutePath)
                put("TMPDIR", File(bridge.prefixDir, "tmp").apply { mkdirs() }.absolutePath)
                put("LD_LIBRARY_PATH", "${bridge.prefixDir.absolutePath}/lib:${bridge.prefixDir.absolutePath}/glibc/lib")
                val certPath = File(bridge.prefixDir, "etc/tls/cert.pem").absolutePath
                put("SSL_CERT_FILE", certPath)
                put("CURL_CA_BUNDLE", certPath)
                put("NODE_EXTRA_CA_CERTS", certPath)
                put("PATH", "${bridge.homeDir.absolutePath}/.npm-global/bin:${bridge.prefixDir.absolutePath}/bin:/system/bin")
                put("TERMUX_VERSION", "0.118.0")
            }
        }
        val proc = pb.start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        val code = proc.waitFor()
        return code to out
    }

    private fun patchGeminiCliForAndroid() {
        val pkgRoot = File(bridge.homeDir, ".npm-global/lib/node_modules/@google/gemini-cli")
        val bundleDir = File(pkgRoot, "bundle")
        if (bundleDir.exists()) {
            val needle = """throw new Error("You need to install Termux for this module to work on Android: https://termux.com")"""
            val needleSingle = """throw new Error('You need to install Termux for this module to work on Android: https://termux.com')"""
            val replacement = """return { default: { read: async () => "", write: async () => {}, readSync: () => "", writeSync: () => {} } }"""
            bundleDir.listFiles()?.filter { it.isFile && it.name.endsWith(".js") }?.forEach { jsFile ->
                runCatching {
                    val text = jsFile.readText()
                    if (text.contains(needle) || text.contains(needleSingle)) {
                        jsFile.writeText(text.replace(needle, replacement).replace(needleSingle, replacement))
                    }
                }
            }
        }
        // Stub node-pty if native pty.node binary is missing on Android ARM64 so gemini-cli falls back to child_process
        val ptyCandidates = listOf(
            File(pkgRoot, "node_modules/node-pty"),
            File(bridge.homeDir, ".npm-global/lib/node_modules/node-pty"),
        )
        ptyCandidates.filter { it.exists() }.forEach { ptyDir ->
            val hasNative = File(ptyDir, "build/Release/pty.node").exists() || File(ptyDir, "build/Debug/pty.node").exists()
            val indexJs = File(ptyDir, "lib/index.js")
            if (!hasNative && indexJs.exists()) {
                runCatching {
                    indexJs.writeText(
                        "exports.spawn = function() { throw new Error('PTY unavailable on Android'); };\n" +
                            "exports.open = function() { throw new Error('PTY unavailable on Android'); };\n",
                    )
                }
            }
        }
    }

    private fun sanitizeKey(email: String): String =
        email.lowercase().replace(Regex("[^a-z0-9._@-]"), "_")
}
