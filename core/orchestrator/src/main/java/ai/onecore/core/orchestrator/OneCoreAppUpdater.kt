package ai.onecore.core.orchestrator

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

data class AppReleaseInfo(
    val title: String,
    val notes: String,
    val downloadUrl: String,
    val publishedAtMs: Long,
    val sizeBytes: Long,
    val versionCode: Long? = null,
)

/** Package id + versionCode read straight from an APK file. */
data class ApkIdentity(val packageName: String, val versionCode: Long)

object OneCoreAppUpdater {
    private const val RELEASES_API = "https://api.github.com/repos/ravipacharpro-jpg/TunTun/releases/latest"
    private const val UPDATES_DIR = "updates"
    private const val APK_FILE_NAME = "onecore-latest.apk"
    private const val PART_FILE_NAME = "onecore-latest.apk.part"
    private const val META_FILE_NAME = "onecore-latest.meta.json"
    private val VERSION_CODE_LINE = Regex("(?im)^\\s*versionCode\\s*[:=]\\s*(\\d+)\\s*$")

    private fun updatesDir(context: Context): File =
        File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }

    fun readApkIdentity(context: Context, file: File): ApkIdentity? {
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, 0)
            } ?: return null
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            ApkIdentity(info.packageName, code)
        }.getOrNull()
    }

    fun installedVersionCode(context: Context): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }.getOrDefault(0L)

    private fun isValidApk(context: Context, file: File): Boolean =
        readApkIdentity(context, file) != null

    private fun isExpectedBuild(context: Context, file: File, release: AppReleaseInfo): Boolean {
        val identity = readApkIdentity(context, file) ?: return false
        if (identity.packageName != context.packageName) return false
        return release.versionCode == null || identity.versionCode >= release.versionCode
    }

    /**
     * Returns null when the APK can update the installed app in place, or a user-facing
     * reason when installing it would create a separate app / reinstall the same build.
     *
     * Installing an APK whose package id differs from the running app creates a second
     * icon instead of updating; installing one whose versionCode is not newer either
     * fails or reinstalls the same build. Both are blocked here.
     */
    fun validateInstall(context: Context, apkFile: File): String? {
        val identity = readApkIdentity(context, apkFile)
            ?: return "This download is not a valid APK. Tap Retry to download it again."
        if (identity.packageName != context.packageName) {
            return "This APK is for ${identity.packageName}, but TunTun is ${context.packageName}. " +
                "Uninstall the old TunTun copy first, then install the latest build."
        }
        val installed = installedVersionCode(context)
        if (identity.versionCode <= installed) {
            return "Already up to date: installed build $installed."
        }
        return null
    }

    private fun clearCache(dir: File) {
        runCatching {
            File(dir, APK_FILE_NAME).delete()
            File(dir, PART_FILE_NAME).delete()
            File(dir, META_FILE_NAME).delete()
        }
    }

    private fun readMeta(dir: File): JSONObject? = runCatching {
        val metaFile = File(dir, META_FILE_NAME)
        if (!metaFile.exists()) return null
        JSONObject(metaFile.readText())
    }.getOrNull()

    private fun writeMeta(dir: File, release: AppReleaseInfo, complete: Boolean) {
        runCatching {
            val json = JSONObject()
                .put("publishedAtMs", release.publishedAtMs)
                .put("sizeBytes", release.sizeBytes)
                .put("downloadUrl", release.downloadUrl)
                .put("title", release.title)
                .put("complete", complete)
            File(dir, META_FILE_NAME).writeText(json.toString())
        }
    }

    fun getInstalledUpdateTimeMs(context: Context): Long = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    fun getCachedApk(context: Context, release: AppReleaseInfo): File? {
        val dir = updatesDir(context)
        val outFile = File(dir, APK_FILE_NAME)
        if (!outFile.exists() || outFile.length() <= 0L) return null
        val meta = readMeta(dir) ?: return null
        val matchesRelease = meta.optBoolean("complete", false) &&
            meta.optLong("publishedAtMs", -1L) == release.publishedAtMs &&
            meta.optString("downloadUrl") == release.downloadUrl
        if (!matchesRelease) return null
        if (release.sizeBytes > 0L && outFile.length() != release.sizeBytes) return null
        val identity = readApkIdentity(context, outFile)
        val wrongPackage = identity == null || identity.packageName != context.packageName
        val tooOld = identity != null && release.versionCode != null && identity.versionCode < release.versionCode
        if (wrongPackage || tooOld || !isValidApk(context, outFile)) {
            clearCache(dir)
            return null
        }
        return outFile
    }

    /** Null when the installer was launched; otherwise a user-facing error message. */
    fun launchInstall(context: Context, apkFile: File): String? {
        validateInstall(context, apkFile)?.let { return it }
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
            null
        }.getOrElse {
            "Could not open the installer. Allow 'Install unknown apps' for TunTun and try again."
        }
    }

    suspend fun checkForUpdate(context: Context): AppReleaseInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val installedAtMs = getInstalledUpdateTimeMs(context)
            val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "OneCore-Android")
            }
            if (conn.responseCode !in 200..299) return@runCatching null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val assets = json.optJSONArray("assets") ?: return@runCatching null
            var apkAsset: JSONObject? = null
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                    apkAsset = a
                    break
                }
            }
            if (apkAsset == null) return@runCatching null
            val updatedIso = apkAsset.optString("updated_at").ifBlank { json.optString("published_at") }
            val publishedMs = runCatching { Instant.parse(updatedIso).toEpochMilli() }.getOrDefault(0L)
            val notes = json.optString("body").trim()
            val declaredCode = VERSION_CODE_LINE.find(notes)?.groupValues?.getOrNull(1)?.toLongOrNull()
            val installedCode = installedVersionCode(context)
            if (declaredCode != null && declaredCode <= installedCode) {
                clearCache(updatesDir(context))
                return@runCatching null
            }
            if (declaredCode == null && publishedMs <= installedAtMs + 60_000L) {
                clearCache(updatesDir(context))
                return@runCatching null
            }
            val downloadUrl = apkAsset.optString("browser_download_url")
            if (downloadUrl.isBlank()) return@runCatching null
            AppReleaseInfo(
                title = json.optString("name").ifBlank { "TunTun Update" },
                notes = notes,
                downloadUrl = downloadUrl,
                publishedAtMs = publishedMs,
                sizeBytes = apkAsset.optLong("size", 0L),
                versionCode = declaredCode,
            )
        }.getOrNull()
    }

    suspend fun downloadApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (Int) -> Unit,
    ): File? = withContext(Dispatchers.IO) {
        getCachedApk(context, release)?.let { cached ->
            onProgress(100)
            return@withContext cached
        }

        runCatching {
            val dir = updatesDir(context)
            val outFile = File(dir, APK_FILE_NAME)
            val partFile = File(dir, PART_FILE_NAME)
            val meta = readMeta(dir)
            val samePending = meta != null &&
                meta.optLong("publishedAtMs", -1L) == release.publishedAtMs &&
                meta.optString("downloadUrl") == release.downloadUrl

            if (!samePending) {
                clearCache(dir)
            } else if (outFile.exists()) {
                outFile.delete()
            }

            val existingBytes = if (partFile.exists()) partFile.length() else 0L
            if (release.sizeBytes > 0L && existingBytes == release.sizeBytes && isExpectedBuild(context, partFile, release)) {
                if (outFile.exists()) outFile.delete()
                if (partFile.renameTo(outFile)) {
                    writeMeta(dir, release, complete = true)
                    onProgress(100)
                    return@runCatching outFile
                }
            }

            writeMeta(dir, release, complete = false)

            val conn = (URL(release.downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "OneCore-Android")
                if (existingBytes > 0L && (release.sizeBytes <= 0L || existingBytes < release.sizeBytes)) {
                    setRequestProperty("Range", "bytes=$existingBytes-")
                }
            }
            val code = conn.responseCode
            if (code == 416 && partFile.exists() && isExpectedBuild(context, partFile, release)) {
                if (outFile.exists()) outFile.delete()
                if (partFile.renameTo(outFile)) {
                    writeMeta(dir, release, complete = true)
                    onProgress(100)
                    return@runCatching outFile
                }
            }
            if (code !in 200..299) return@runCatching null

            val append = code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L
            val baseOffset = if (append) existingBytes else 0L
            val remainingLen = conn.contentLengthLong
            val total = when {
                release.sizeBytes > 0L -> release.sizeBytes
                remainingLen > 0L -> baseOffset + remainingLen
                else -> 0L
            }

            conn.inputStream.use { input ->
                FileOutputStream(partFile, append).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var readTotal = baseOffset
                    if (total > 0L && baseOffset > 0L) {
                        onProgress(((readTotal * 100L) / total).toInt().coerceIn(0, 100))
                    }
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        readTotal += n
                        if (total > 0L) {
                            onProgress(((readTotal * 100L) / total).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }

            if (release.sizeBytes > 0L && partFile.length() != release.sizeBytes) {
                return@runCatching null
            }
            if (!isExpectedBuild(context, partFile, release)) {
                clearCache(dir)
                return@runCatching null
            }
            if (outFile.exists()) outFile.delete()
            if (!partFile.renameTo(outFile)) {
                partFile.copyTo(outFile, overwrite = true)
                partFile.delete()
            }
            writeMeta(dir, release, complete = true)
            onProgress(100)
            outFile
        }.getOrNull()
    }
}
