package ai.onecore.feature.browser

import ai.onecore.core.design.OneCoreTokens
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class ObscuraFetchResult(
    val url: String,
    val statusCode: Int,
    val title: String,
    val ssrfSafe: Boolean,
)

object ObscuraBrowserEngine {
    private val blockedHosts = setOf("localhost", "127.0.0.1", "0.0.0.0", "169.254.169.254")

    fun isSsrfSafe(rawUrl: String): Boolean {
        val uri = runCatching { URL(rawUrl) }.getOrNull() ?: return false
        val host = uri.host.lowercase()
        return (uri.protocol == "https" || uri.protocol == "http") && host !in blockedHosts
    }

    suspend fun inspectPage(rawUrl: String): ObscuraFetchResult = withContext(Dispatchers.IO) {
        if (!isSsrfSafe(rawUrl)) {
            return@withContext ObscuraFetchResult(rawUrl, 403, "Blocked by Obscura SSRF guard", ssrfSafe = false)
        }
        runCatching {
            val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "OneCore-Obscura/1.0")
            }
            val code = conn.responseCode
            val body = conn.inputStream.bufferedReader().use { it.readText().take(8192) }
            val titleMatch = Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(body)
            val title = titleMatch?.groupValues?.getOrNull(1)?.trim().orEmpty().ifBlank { "Page loaded ($code)" }
            ObscuraFetchResult(rawUrl, code, title, ssrfSafe = true)
        }.getOrElse { err ->
            ObscuraFetchResult(rawUrl, 0, err.message ?: "Request failed", ssrfSafe = true)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObscuraBrowserSheet(
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var urlInput by remember { mutableStateOf("https://github.com/h4ckf0r0day/obscura") }
    var lastResult by remember { mutableStateOf<ObscuraFetchResult?>(null) }
    var loading by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = OneCoreTokens.Radii.SheetTop,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Obscura Agent Browser", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("SSRF-guarded headless inspection", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }

            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text("Target URL") },
                singleLine = true,
                shape = OneCoreTokens.Radii.Card,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = {
                    loading = true
                    scope.launch {
                        lastResult = ObscuraBrowserEngine.inspectPage(urlInput.trim())
                        loading = false
                    }
                },
                enabled = !loading && urlInput.isNotBlank(),
                shape = OneCoreTokens.Radii.Pill,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (loading) "Inspecting..." else "Inspect with Obscura")
            }

            lastResult?.let { res ->
                Surface(
                    shape = OneCoreTokens.Radii.Card,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Status: ${res.statusCode} · SSRF Safe: ${res.ssrfSafe}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(res.title, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
