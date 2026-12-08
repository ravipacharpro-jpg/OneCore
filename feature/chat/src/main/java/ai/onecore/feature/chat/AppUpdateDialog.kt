package ai.onecore.feature.chat

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import ai.onecore.core.orchestrator.AppReleaseInfo
import ai.onecore.core.orchestrator.OneCoreAppUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun AppUpdateDialog(
    release: AppReleaseInfo,
    context: Context,
    scope: CoroutineScope,
    uiPrefs: SharedPreferences,
    downloadPct: Int?,
    onDownloadPctChange: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var downloadError by remember(release.publishedAtMs) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = {
            if (downloadPct == null) {
                uiPrefs.edit().putLong("dismissed_update_at", release.publishedAtMs).apply()
                onDismiss()
            }
        },
        title = { Text(release.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = release.notes.ifBlank { "A new build from main is ready to install." },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                downloadPct?.let { pct ->
                    LinearProgressIndicator(
                        progress = { pct / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Downloading update: $pct%", style = MaterialTheme.typography.labelSmall)
                }
                downloadError?.let { errMsg ->
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = downloadPct == null,
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                        !context.packageManager.canRequestPackageInstalls()
                    ) {
                        downloadError = "Allow 'Install unknown apps' for OneCore, then tap again."
                        runCatching {
                            val permIntent = Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${context.packageName}"),
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(permIntent)
                        }
                        return@TextButton
                    }
                    downloadError = null
                    onDownloadPctChange(0)
                    scope.launch {
                        val apkFile = OneCoreAppUpdater.downloadApk(context, release) { pct ->
                            onDownloadPctChange(pct)
                        }
                        if (apkFile != null && apkFile.exists()) {
                            val launched = runCatching {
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
                            }.isSuccess
                            onDownloadPctChange(null)
                            if (launched) {
                                onDismiss()
                            } else {
                                downloadError = "Could not launch installer. Check app install permission."
                            }
                        } else {
                            onDownloadPctChange(null)
                            downloadError = "Download failed. Check your connection and tap Retry."
                        }
                    }
                },
            ) {
                Text(
                    when {
                        downloadPct != null -> "Downloading..."
                        downloadError != null -> "Retry"
                        else -> "Download & Install"
                    },
                )
            }
        },
        dismissButton = {
            if (downloadPct == null) {
                TextButton(
                    onClick = {
                        uiPrefs.edit().putLong("dismissed_update_at", release.publishedAtMs).apply()
                        onDismiss()
                    },
                ) { Text("Later") }
            }
        },
    )
}
