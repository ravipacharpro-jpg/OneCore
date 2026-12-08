package ai.onecore.core.orchestrator

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

data class AppReleaseInfo(
    val title: String,
    val notes: String,
    val downloadUrl: String,
    val publishedAtMs: Long,
    val sizeBytes: Long,
)

object OneCoreAppUpdater {
    private const val RELEASES_API = "https://api.github.com/repos/ravipacharpro-jpg/OneCore/releases/latest"

    suspend fun checkForUpdate(context: Context): AppReleaseInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val installedAtMs = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            }.getOrDefault(0L)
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
            if (publishedMs <= installedAtMs + 60_000L) return@runCatching null
            val downloadUrl = apkAsset.optString("browser_download_url")
            if (downloadUrl.isBlank()) return@runCatching null
            AppReleaseInfo(
                title = json.optString("name").ifBlank { "OneCore Update" },
                notes = json.optString("body").trim(),
                downloadUrl = downloadUrl,
                publishedAtMs = publishedMs,
                sizeBytes = apkAsset.optLong("size", 0L),
            )
        }.getOrNull()
    }

    suspend fun downloadAndInstall(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (Int) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val outDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val outFile = File(outDir, "onecore-latest.apk")
            val conn = (URL(release.downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "OneCore-Android")
            }
            if (conn.responseCode !in 200..299) return@runCatching false
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
            conn.inputStream.use { input ->
                outFile.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    var readTotal = 0L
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
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
