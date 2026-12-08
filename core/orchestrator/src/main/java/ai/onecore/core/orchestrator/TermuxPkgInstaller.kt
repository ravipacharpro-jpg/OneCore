package ai.onecore.core.orchestrator

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object TermuxPkgInstaller {
    private const val REPO_BASE = "https://packages.termux.dev/apt/termux-main"
    private const val PACKAGES_URL = "$REPO_BASE/dists/stable/main/binary-aarch64/Packages"

    fun installPackage(
        bridge: BridgeProcessManager,
        rootPackage: String,
        onStatus: (String) -> Unit = {},
    ): Result<Unit> = runCatching {
        val usrDir = bridge.prefixDir
        val bashBin = File(usrDir, "bin/bash")
        val dpkgDeb = File(usrDir, "bin/dpkg-deb")
        if (!bashBin.exists() || !dpkgDeb.exists()) {
            error("Install Linux Environment first.")
        }
        val tmpDir = File(usrDir, "tmp").apply { mkdirs() }

        onStatus("Fetching Termux package index...")
        val pkgIndex = run {
            val conn = (URL(PACKAGES_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", "OneCore-Android")
            }
            if (conn.responseCode !in 200..299) error("Packages HTTP ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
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
                            .map { it.trim().substringBefore(" ").substringBefore("(").substringBefore("|").trim() }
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
        queue.add(rootPackage)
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

        if (rootPackage !in toInstall) {
            error("$rootPackage not found in Termux package index.")
        }

        val total = toInstall.size
        var index = 0
        for (pkg in toInstall) {
            index++
            val rel = filenameMap[pkg] ?: continue
            onStatus("Installing $pkg ($index/$total)...")
            val debFile = File(tmpDir, "$pkg.deb")
            val ok = downloadFile("$REPO_BASE/$rel", debFile)
            if (!ok) error("Failed downloading $pkg")

            val extractDir = File(tmpDir, "unpack_$pkg").apply { deleteRecursively(); mkdirs() }
            val unpackCmd =
                "cd '${extractDir.absolutePath}' && '${dpkgDeb.absolutePath}' -x '${debFile.absolutePath}' '${extractDir.absolutePath}' && " +
                    "if [ -d '${extractDir.absolutePath}/data/data/com.termux/files/usr' ]; then " +
                    "cp -af '${extractDir.absolutePath}/data/data/com.termux/files/usr/.' '${usrDir.absolutePath}/'; fi"
            val pb = ProcessBuilder(bashBin.absolutePath, "-c", unpackCmd).apply {
                redirectErrorStream(true)
                environment().apply {
                    put("HOME", bridge.homeDir.absolutePath)
                    put("PREFIX", usrDir.absolutePath)
                    put("TMPDIR", tmpDir.absolutePath)
                    put("PATH", "${usrDir.absolutePath}/bin:/system/bin")
                    put("LD_LIBRARY_PATH", "${usrDir.absolutePath}/lib:${usrDir.absolutePath}/glibc/lib")
                }
            }
            val exitCode = runCatching {
                val proc = pb.start()
                proc.inputStream.bufferedReader().readText()
                proc.waitFor()
            }.getOrDefault(-1)
            debFile.delete()
            extractDir.deleteRecursively()
            if (exitCode != 0 && pkg == rootPackage) {
                error("Unpack failed for $pkg (exit $exitCode)")
            }
        }
    }

    private fun downloadFile(urlStr: String, outFile: File): Boolean = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 60000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "OneCore-Android")
        }
        if (conn.responseCode !in 200..299) return@runCatching false
        conn.inputStream.use { input ->
            outFile.outputStream().use { output -> input.copyTo(output) }
        }
        true
    }.getOrDefault(false)
}
