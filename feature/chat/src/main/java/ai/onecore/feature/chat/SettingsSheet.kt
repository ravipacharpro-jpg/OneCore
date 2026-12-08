package ai.onecore.feature.chat

import ai.onecore.core.design.OneCoreTokens
import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.ManagedModuleId
import ai.onecore.core.orchestrator.ManagedModuleInfo
import ai.onecore.core.orchestrator.ModuleInstallState
import ai.onecore.core.vault.CapabilityManifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    activeAgent: AgentKind,
    manifest: CapabilityManifest,
    moduleInfos: List<ManagedModuleInfo>,
    chatFontScale: Float,
    voicePreset: String,
    modelCount: Int,
    providerCount: Int,
    onChangeFontScale: (Float) -> Unit,
    onChangeVoicePreset: (String) -> Unit,
    onTestVoice: () -> Unit,
    onSelectAgent: (AgentKind) -> Unit,
    onInstallOrUpdateModule: (ManagedModuleId) -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenObscura: () -> Unit,
    onRequestToken: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var category by remember { mutableStateOf<String?>(null) }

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (category != null) {
                        IconButton(onClick = { category = null }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.ArrowBackIosNew, contentDescription = "Back", modifier = Modifier.size(16.dp))
                        }
                    }
                    Text(
                        text = when (category) {
                            "modules" -> "Modules & Runtimes"
                            "permissions" -> "Permissions"
                            "adb" -> "Wireless Debugging (ADB)"
                            "sync" -> "Cloud Backup & Sync"
                            "accounts" -> "Token Vault"
                            "voice" -> "Voice & Appearance"
                            else -> "Settings"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (category == "modules") {
                    Surface(
                        onClick = onCheckUpdates,
                        shape = OneCoreTokens.Radii.Pill,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            text = "Check Updates",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            when (category) {
                null -> {
                    val installedCount = moduleInfos.count { it.state is ModuleInstallState.Installed }
                    val gh = manifest.providers.firstOrNull { it.provider == "github" }
                    val connectedCount = manifest.providers.count { it.isConnected && !it.provider.equals("github", ignoreCase = true) }

                    SettingsSectionGroup(title = "WORKSPACE") {
                        SettingsGroupRow(
                            icon = Icons.Rounded.Terminal,
                            badgeColor = Color(0xFF34C759),
                            title = "Modules & Runtimes",
                            subtitle = "$installedCount of ${moduleInfos.size} installed",
                            onClick = { category = "modules" },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
                        SettingsGroupRow(
                            icon = Icons.Rounded.Security,
                            badgeColor = Color(0xFF0A84FF),
                            title = "Permissions",
                            subtitle = "Storage, Alerts, Mic & Battery",
                            onClick = { category = "permissions" },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
                        SettingsGroupRow(
                            icon = Icons.Rounded.DeveloperMode,
                            badgeColor = Color(0xFFBF5AF2),
                            title = "Wireless Debugging (ADB)",
                            subtitle = "Pair & connect device over Wi-Fi",
                            onClick = { category = "adb" },
                        )
                    }

                    SettingsSectionGroup(title = "INTELLIGENCE & PERSONALIZATION") {
                        SettingsGroupRow(
                            icon = Icons.Rounded.Hub,
                            badgeColor = Color(0xFF5E5CE6),
                            title = "Models & Providers",
                            subtitle = if (providerCount > 0) "$modelCount models · $providerCount providers" else "OpenCode models & API keys",
                            onClick = onOpenModels,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
                        SettingsGroupRow(
                            icon = Icons.Rounded.VolumeUp,
                            badgeColor = Color(0xFFFF9F0A),
                            title = "Voice & Appearance",
                            subtitle = "$voicePreset · Text Size",
                            onClick = { category = "voice" },
                        )
                    }

                    SettingsSectionGroup(title = "ACCOUNTS & INTEGRATIONS") {
                        SettingsGroupRow(
                            icon = Icons.Rounded.Code,
                            badgeColor = Color(0xFF30D158),
                            title = "GitHub",
                            subtitle = if (gh?.isConnected == true) "Connected as ${gh.accountLabel}" else "Browser OAuth & Personal Token",
                            onClick = { onRequestToken("github") },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
                        SettingsGroupRow(
                            icon = Icons.Rounded.Key,
                            badgeColor = Color(0xFF64D2FF),
                            title = "Token Vault",
                            subtitle = "$connectedCount connected accounts",
                            onClick = { category = "accounts" },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
                        SettingsGroupRow(
                            icon = Icons.Rounded.CloudUpload,
                            badgeColor = Color(0xFF32ADE6),
                            title = "Cloud Backup & Sync",
                            subtitle = "Save or restore chats to Google Drive",
                            onClick = { category = "sync" },
                        )
                    }

                    SettingsSectionGroup(title = "ABOUT") {
                        SettingsGroupRow(
                            icon = Icons.Rounded.Info,
                            badgeColor = Color(0xFF8E8E93),
                            title = "OneCore",
                            subtitle = "Isolated OpenCode Workspace · ${activeAgent.displayName}",
                            showChevron = false,
                            onClick = {},
                        )
                    }
                }

                "permissions" -> {
                    PermissionsListSection()
                }

                "adb" -> {
                    WirelessAdbSection()
                }

                "sync" -> {
                    CloudSyncSection()
                }

                "modules" -> {
                    moduleInfos.forEach { info ->
                        val verText = when (val s = info.state) {
                            is ModuleInstallState.Installed -> if (s.updateVersion != null) "${s.version} -> ${s.updateVersion}" else s.version
                            is ModuleInstallState.Downloading -> "Downloading ${(s.progress * 100).toInt()}%"
                            is ModuleInstallState.Installing -> "Installing..."
                            is ModuleInstallState.Failed -> s.reason
                            ModuleInstallState.NotInstalled -> info.module.subtitle
                        }
                        Surface(
                            onClick = {
                                if (info.module == ManagedModuleId.OBSCURA && info.state is ModuleInstallState.Installed) {
                                    onOpenObscura()
                                } else if (info.module == ManagedModuleId.OPENCODE) {
                                    onSelectAgent(AgentKind.OPENCODE)
                                }
                            },
                            shape = OneCoreTokens.Radii.Card,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                    Text(info.module.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(verText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                ModuleStateBadge(info = info) { onInstallOrUpdateModule(info.module) }
                            }
                        }
                    }
                }

                "voice" -> {
                    Text("Text Size", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Small" to 0.9f, "Default" to 1.0f, "Large" to 1.15f).forEach { (label, scale) ->
                            val active = kotlin.math.abs(chatFontScale - scale) < 0.03f
                            Surface(
                                onClick = { onChangeFontScale(scale) },
                                shape = OneCoreTokens.Radii.Pill,
                                color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("AI Voice Character", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Surface(
                            onClick = onTestVoice,
                            shape = OneCoreTokens.Radii.Pill,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text("Test Voice", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "Aria" to "Female",
                            "Leo" to "Male",
                            "Nova" to "Bright",
                            "Kai" to "Deep",
                        ).forEach { (preset, tag) ->
                            val active = voicePreset == preset
                            Surface(
                                onClick = { onChangeVoicePreset(preset) },
                                shape = OneCoreTokens.Radii.Pill,
                                color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.weight(1f),
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                                ) {
                                    Text(
                                        text = preset,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                "accounts" -> {
                    manifest.providers
                        .filterNot { it.provider.equals("github", ignoreCase = true) }
                        .forEach { cred ->
                        Surface(
                            onClick = { onRequestToken(cred.provider) },
                            shape = OneCoreTokens.Radii.Card,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Column {
                                        Text(cred.provider.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(cred.accountLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Text(
                                    text = if (cred.isConnected) "Connected" else "Configure",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (cred.isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun SettingsSectionGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Surface(
            shape = OneCoreTokens.Radii.Card,
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsGroupRow(
    icon: ImageVector,
    badgeColor: Color,
    title: String,
    subtitle: String,
    showChevron: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = OneCoreTokens.Radii.Card,
            color = badgeColor.copy(alpha = 0.16f),
            modifier = Modifier.size(30.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = badgeColor, modifier = Modifier.size(17.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (showChevron) {
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun WirelessAdbSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ipPort by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var adbStatus by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val adbBin = remember { File(context.filesDir, "onecore-usr/bin/adb") }

    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Pair or Connect Wireless ADB", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = if (adbBin.exists()) {
                    "Open Android Developer Options -> Wireless debugging, then enter IP:Port (and Pairing Code for first-time pair)."
                } else {
                    "adb binary not installed in LINUX_ENV yet. Ask OpenCode to run: apt update && apt install -y android-tools"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
                shape = OneCoreTokens.Radii.Pill,
            ) {
                Text("Open Developer Options")
            }
            OutlinedTextField(
                value = ipPort,
                onValueChange = { ipPort = it },
                label = { Text("IP:Port (e.g. 127.0.0.1:41235)") },
                singleLine = true,
                shape = OneCoreTokens.Radii.Input,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = pairCode,
                onValueChange = { pairCode = it },
                label = { Text("Pairing Code (optional, for Pair only)") },
                singleLine = true,
                shape = OneCoreTokens.Radii.Input,
                modifier = Modifier.fillMaxWidth(),
            )
            if (adbStatus != null) {
                Text(adbStatus.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !busy && adbBin.exists() && ipPort.isNotBlank() && pairCode.isNotBlank(),
                    onClick = {
                        busy = true
                        scope.launch {
                            adbStatus = withContext(Dispatchers.IO) {
                                runCatching {
                                    val pb = ProcessBuilder(adbBin.absolutePath, "pair", ipPort.trim(), pairCode.trim())
                                    pb.environment()["HOME"] = File(context.filesDir, "onecore-home").absolutePath
                                    pb.redirectErrorStream(true)
                                    val p = pb.start()
                                    p.inputStream.bufferedReader().readText().trim().ifBlank { "Paired (exit ${p.waitFor()})" }
                                }.getOrElse { it.message ?: "Pair failed" }
                            }
                            busy = false
                        }
                    },
                    shape = OneCoreTokens.Radii.Pill,
                ) { Text("Pair") }
                Surface(
                    onClick = {
                        if (!busy && adbBin.exists() && ipPort.isNotBlank()) {
                            busy = true
                            scope.launch {
                                adbStatus = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val pb = ProcessBuilder(adbBin.absolutePath, "connect", ipPort.trim())
                                        pb.environment()["HOME"] = File(context.filesDir, "onecore-home").absolutePath
                                        pb.redirectErrorStream(true)
                                        val p = pb.start()
                                        p.inputStream.bufferedReader().readText().trim().ifBlank { "Connected (exit ${p.waitFor()})" }
                                    }.getOrElse { it.message ?: "Connect failed" }
                                }
                                busy = false
                            }
                        }
                    },
                    shape = OneCoreTokens.Radii.Pill,
                    color = if (adbBin.exists() && ipPort.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                ) {
                    Text(
                        text = if (busy) "Running..." else "Connect",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (adbBin.exists() && ipPort.isNotBlank()) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CloudSyncSection() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("onecore_ui", android.content.Context.MODE_PRIVATE) }
    var syncLive by remember { mutableStateOf(prefs.getBoolean("sync_live", false)) }
    var mirrorDelete by remember { mutableStateOf(prefs.getBoolean("sync_mirror_delete", true)) }
    var syncMsg by remember { mutableStateOf<String?>(null) }

    val historyFile = remember { File(context.filesDir, "onecore_chats.json") }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                val data = if (historyFile.exists()) historyFile.readBytes() else "[]".toByteArray()
                context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                syncMsg = "Synced backup (${data.size} bytes) to selected storage / Drive."
            }.onFailure { syncMsg = "Sync failed: ${it.message}" }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: byteArrayOf()
                if (data.isNotEmpty()) {
                    historyFile.writeBytes(data)
                    syncMsg = "Restored backup (${data.size} bytes). Reopen chat history to view."
                }
            }.onFailure { syncMsg = "Restore failed: ${it.message}" }
        }
    }

    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Local-First & Google Drive Backup", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Your chats stay private on-device by default. Tap Sync to Cloud to save or restore your OpenCode chat backup directly via Google Drive or storage.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Live Sync", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("Keep backup preference active for cloud sync", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = syncLive,
                    onCheckedChange = {
                        syncLive = it
                        prefs.edit().putBoolean("sync_live", it).apply()
                    },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Mirror Deletions", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("Remove deleted chats from cloud backup on next sync", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = mirrorDelete,
                    onCheckedChange = {
                        mirrorDelete = it
                        prefs.edit().putBoolean("sync_mirror_delete", it).apply()
                    },
                )
            }
            if (syncMsg != null) {
                Text(syncMsg.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    onClick = { exportLauncher.launch("onecore-chat-backup.json") },
                    shape = OneCoreTokens.Radii.Pill,
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Text(
                        text = "Sync to Cloud",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json")) },
                    shape = OneCoreTokens.Radii.Pill,
                ) {
                    Text("Restore Backup")
                }
            }
        }
    }
}
