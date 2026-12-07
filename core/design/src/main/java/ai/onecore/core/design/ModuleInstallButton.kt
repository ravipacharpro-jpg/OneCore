package ai.onecore.core.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

@Composable
fun ModuleInstallAction(
    isInstalled: Boolean,
    isDownloading: Boolean,
    downloadProgress: Float,
    isInstalling: Boolean,
    updateAvailable: Boolean,
    onInstallOrUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        isDownloading -> {
            Box(modifier = modifier.size(34.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { downloadProgress.coerceIn(0.05f, 1f) },
                    modifier = Modifier.size(28.dp),
                    color = OneCoreTokens.Colors.Mint,
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    strokeWidth = 3.dp,
                    strokeCap = StrokeCap.Round,
                )
            }
        }
        isInstalling -> {
            Box(modifier = modifier.size(34.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = OneCoreTokens.Colors.Mint,
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    strokeWidth = 3.dp,
                    strokeCap = StrokeCap.Round,
                )
            }
        }
        isInstalled && updateAvailable -> {
            Button(
                onClick = onInstallOrUpdate,
                shape = OneCoreTokens.Radii.Pill,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = OneCoreTokens.Colors.Mint),
                modifier = modifier,
            ) {
                Text("Update", style = MaterialTheme.typography.labelMedium)
            }
        }
        isInstalled -> {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Installed",
                tint = OneCoreTokens.Colors.Mint,
                modifier = modifier.size(22.dp),
            )
        }
        else -> {
            OutlinedButton(
                onClick = onInstallOrUpdate,
                shape = OneCoreTokens.Radii.Pill,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = modifier,
            ) {
                Text("Install", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
