package ai.onecore.feature.chat

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ai.onecore.core.design.OneCoreTokens
import ai.onecore.core.orchestrator.AppReleaseInfo
import ai.onecore.core.orchestrator.OneCoreAppUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@Composable
internal fun AppUpdateDialog(
    release: AppReleaseInfo,
    cachedApk: File?,
    onCachedApkReady: (File) -> Unit,
    context: Context,
    scope: CoroutineScope,
    uiPrefs: SharedPreferences,
    downloadPct: Int?,
    onDownloadPctChange: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var downloadError by remember(release.publishedAtMs) { mutableStateOf<String?>(null) }

    val changelogItems = remember(release.notes) {
        release.notes
            .lines()
            .map { it.trim().removePrefix("- ").removePrefix("* ").removePrefix("• ").trim() }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf("New TunTun build from main is ready to install.") }
    }
    val sizeMbLabel = remember(release.sizeBytes, cachedApk) {
        val bytes = cachedApk?.length()?.takeIf { it > 0L } ?: release.sizeBytes
        if (bytes > 0L) String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0)) else null
    }

    fun tryInstallCached(apkFile: File) {
        val launched = OneCoreAppUpdater.launchInstall(context, apkFile)
        onDownloadPctChange(null)
        if (launched) {
            onDismiss()
        } else {
            downloadError = "Could not launch installer. Check app install permission."
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (downloadPct == null) {
                uiPrefs.edit().putLong("dismissed_update_at", release.publishedAtMs).apply()
                onDismiss()
            }
        },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(release.title)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = OneCoreTokens.Radii.Pill,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = "What's New",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    if (sizeMbLabel != null) {
                        Text(
                            text = sizeMbLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 210.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    changelogItems.forEach { entry ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(5.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                            )
                            Text(
                                text = entry,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (cachedApk != null && downloadPct == null) {
                    Surface(
                        shape = OneCoreTokens.Radii.Card,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "APK already downloaded — tap Install (no re-download needed).",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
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
                        downloadError = "Allow 'Install unknown apps' for TunTun, then tap again."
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
                    val readyCached = cachedApk?.takeIf { it.exists() }
                    if (readyCached != null) {
                        tryInstallCached(readyCached)
                        return@TextButton
                    }
                    onDownloadPctChange(0)
                    scope.launch {
                        val apkFile = OneCoreAppUpdater.downloadApk(context, release) { pct ->
                            onDownloadPctChange(pct)
                        }
                        if (apkFile != null && apkFile.exists()) {
                            onCachedApkReady(apkFile)
                            tryInstallCached(apkFile)
                        } else {
                            onDownloadPctChange(null)
                            downloadError = "Download failed. Tap Retry to resume."
                        }
                    }
                },
            ) {
                Text(
                    when {
                        downloadPct != null -> "Downloading..."
                        cachedApk != null -> "Install"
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
