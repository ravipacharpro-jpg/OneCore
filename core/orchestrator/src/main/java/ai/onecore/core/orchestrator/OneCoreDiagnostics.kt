package ai.onecore.core.orchestrator

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local crash capture + one-tap diagnostics export.
 *
 * Everything stays on the device: the crash report is written to internal storage and the
 * user decides whether to share it (WhatsApp / Telegram / email) from Settings.
 */
object OneCoreDiagnostics {
    private const val DIR = "diagnostics"
    private const val LAST_CRASH = "last-crash.txt"
    private const val PREFS = "onecore_diag"
    private const val KEY_INSTALLED = "handler_installed"
    private const val KEY_CRASHES = "crash_count"

    private fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun installCrashHandler(context: Context) {
        val app = context.applicationContext
        if (prefs(app).getBoolean(KEY_INSTALLED, false)) return
        prefs(app).edit().putBoolean(KEY_INSTALLED, true).apply()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val report = buildString {
                    appendLine("time: ${timestamp()}")
                    appendLine("thread: ${thread.name}")
                    appendLine("version: ${appVersion(app)} (code ${appVersionCode(app)})")
                    appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                    appendLine()
                    appendLine(throwable.stackTraceToString())
                }
                File(dir(app), LAST_CRASH).writeText(report)
                prefs(app).edit().putInt(KEY_CRASHES, crashCount(app) + 1).apply()
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun crashCount(context: Context): Int = prefs(context).getInt(KEY_CRASHES, 0)

    suspend fun export(context: Context): File? = withContext(Dispatchers.IO) {
        runCatching {
            val out = File(context.cacheDir, "tuntun-diagnostics.txt")
            val logcat = runCatching {
                val process = ProcessBuilder("logcat", "-d", "-t", "3000", "-v", "time")
                    .redirectErrorStream(true)
                    .start()
                process.inputStream.bufferedReader().use { it.readText() }
            }.getOrDefault("(logcat unavailable)")
            val crashFile = File(dir(context), LAST_CRASH)
            out.writeText(
                buildString {
                    appendLine("=== TunTun diagnostics ===")
                    appendLine("generated: ${timestamp()}")
                    appendLine("version: ${appVersion(context)} (code ${appVersionCode(context)})")
                    appendLine("package: ${context.packageName}")
                    appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL}")
                    appendLine("android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                    appendLine("abis: ${Build.SUPPORTED_ABIS.joinToString()}")
                    appendLine("crash count: ${crashCount(context)}")
                    appendLine()
                    appendLine("=== last crash ===")
                    appendLine(if (crashFile.exists()) crashFile.readText() else "(none)")
                    appendLine()
                    appendLine("=== logcat (last 3000 lines) ===")
                    appendLine(logcat)
                },
            )
            out
        }.getOrNull()
    }

    fun share(context: Context, file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "TunTun diagnostics")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(intent, "Share diagnostics")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun appVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    private fun appVersionCode(context: Context): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }.getOrDefault(0L)
}
