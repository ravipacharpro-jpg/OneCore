package ai.onecore.feature.terminal

import ai.onecore.core.design.OneCoreTokens
import ai.onecore.core.orchestrator.BridgeProcessManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OneCoreTerminalSheet(
    bridge: BridgeProcessManager,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var cmd by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("OneCore Isolated Shell (${bridge.workspaceDir.absolutePath})\n") }
    var running by remember { mutableStateOf(false) }

    fun runCmd() {
        val line = cmd.trim()
        if (line.isEmpty() || running) return
        cmd = ""
        running = true
        output += "\n$ $line\n"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val pb = ProcessBuilder("/system/bin/sh", "-c", line)
                    pb.directory(bridge.workspaceDir)
                    pb.redirectErrorStream(true)
                    pb.environment().apply {
                        put("HOME", bridge.homeDir.absolutePath)
                        put("PREFIX", bridge.prefixDir.absolutePath)
                        put("GLIBC_DIR", bridge.glibcDir.absolutePath)
                        put("PATH", "${bridge.homeDir.absolutePath}/.opencode/bin:${bridge.prefixDir.absolutePath}/bin:/system/bin:/system/xbin")
                    }
                    val p = pb.start()
                    val text = p.inputStream.bufferedReader().use { it.readText() }
                    val code = p.waitFor()
                    if (text.isBlank()) "[exit $code]" else text.trimEnd()
                }.getOrElse { "error: ${it.message}" }
            }
            output += "$res\n"
            running = false
        }
    }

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
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text("OneCore Terminal", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Isolated from Termux & AntiGem", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Surface(
                shape = OneCoreTokens.Radii.Card,
                color = OneCoreTokens.Colors.DarkBg,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().height(260.dp),
            ) {
                Text(
                    text = output,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(12.dp).verticalScroll(rememberScrollState()),
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = cmd,
                    onValueChange = { cmd = it },
                    placeholder = { Text("Enter shell command...") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { runCmd() }),
                    shape = OneCoreTokens.Radii.Input,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { runCmd() }, enabled = !running && cmd.isNotBlank()) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Run", modifier = Modifier.size(22.dp))
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
