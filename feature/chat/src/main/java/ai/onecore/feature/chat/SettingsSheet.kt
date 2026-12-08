package ai.onecore.feature.chat

import ai.onecore.core.design.OneCoreTokens
import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.ManagedModuleId
import ai.onecore.core.orchestrator.ManagedModuleInfo
import ai.onecore.core.orchestrator.ModuleInstallState
import ai.onecore.core.orchestrator.OneCoreAdbPairManager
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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.Extension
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
import androidx.compose.runtime.collectAsState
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    activeAgent: AgentKind,
    manifest: CapabilityManifest,
    moduleInfos: List<ManagedModuleInfo>,
    chatFontScale: Float,
    voicePreset: String,
    agentAccessMode: String,
    modelCount: Int,
    providerCount: Int,
    onChangeFontScale: (Float) -> Unit,
    onChangeVoicePreset: (String) -> Unit,
    onChangeAgentAccessMode: (String) -> Unit,
    onTestVoice: () -> Unit,
    onSelectAgent: (AgentKind) -> Unit,
    onInstallOrUpdateModule: (ManagedModuleId) -> Unit,
    onDeleteModule: (ManagedModuleId) -> Unit,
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
                            "mcp" -> "MCP Servers"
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
                            icon = Icons.Rounded.Extension,
                            badgeColor = Color(0xFF30D158),
                            title = "MCP Servers",
                            subtitle = "Manage OpenCode MCP tools & servers",
                            onClick = { category = "mcp" },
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
                    Surface(
                        shape = OneCoreTokens.Radii.Card,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Agent Access Level", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (agentAccessMode == "limited") {
                                    "Limited: prompts Allow / Deny before running commands or accessing device storage."
                                } else {
                                    "Full Access: agents execute workspace tasks and commands autonomously."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("full" to "Full Access", "limited" to "Limited (Ask First)").forEach { (mode, label) ->
                                    val active = agentAccessMode == mode
                                    Surface(
                                        onClick = { onChangeAgentAccessMode(mode) },
                                        shape = OneCoreTokens.Radii.Pill,
                                        color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    PermissionsListSection()
                }

                "adb" -> {
                    WirelessAdbSection()
                }

                "mcp" -> {
                    McpServersSection()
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
                                val st = info.state
                                if (st is ModuleInstallState.Installed && st.updateVersion == null) {
                                    Surface(
                                        onClick = { onDeleteModule(info.module) },
                                        shape = OneCoreTokens.Radii.Pill,
                                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                    ) {
                                        Text(
                                            text = "Delete",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                } else {
                                    ModuleStateBadge(info = info) { onInstallOrUpdateModule(info.module) }
                                }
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
                            "Aarav" to "HI + EN",
                            "Ananya" to "HI + EN",
                            "Rohan" to "EN-IN",
                            "Clara" to "EN-US",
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
    var pairCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val adbBin = remember { File(context.filesDir, "onecore-usr/bin/adb") }
    val bashBin = remember { File(context.filesDir, "onecore-usr/bin/bash") }
    val usrDir = remember { File(context.filesDir, "onecore-usr") }
    val homeDir = remember { File(context.filesDir, "onecore-home") }
    var adbInstalled by remember { mutableStateOf(adbBin.exists()) }
    var installNote by remember { mutableStateOf<String?>(null) }
    val pairStatus by OneCoreAdbPairManager.status.collectAsState()
    val pairTarget by OneCoreAdbPairManager.discoveredPairingTarget.collectAsState()

    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Notification Wireless ADB Pairing", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = if (adbInstalled) {
                    "No IP or port typing needed. Tap Start Pairing Notification, open Wireless Debugging -> Pair device with pairing code, and enter the 6-digit code right in the notification."
                } else {
                    "ADB tools are not installed in LINUX_ENV yet. Tap Install ADB Tools below (~15 MB)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!adbInstalled) {
                Surface(
                    onClick = {
                        if (!busy) {
                            if (!bashBin.exists()) {
                                installNote = "Install Linux Environment in Modules & Runtimes first."
                                return@Surface
                            }
                            busy = true
                            installNote = "Installing android-tools..."
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val tmpDir = File(usrDir, "tmp").apply { mkdirs() }
                                        File(usrDir, "var/cache/apt/archives/partial").mkdirs()
                                        File(usrDir, "var/lib/apt/lists/partial").mkdirs()
                                        val aptEtc = File(usrDir, "etc/apt")
                                        val relocateFiles = buildList {
                                            add(File(aptEtc, "sources.list"))
                                            File(aptEtc, "sources.list.d").listFiles()?.let { addAll(it) }
                                        }
                                        relocateFiles.forEach { f ->
                                            if (f.exists() && f.isFile) {
                                                val txt = f.readText()
                                                if (txt.contains("/data/data/com.termux/files/usr")) {
                                                    f.writeText(txt.replace("/data/data/com.termux/files/usr", usrDir.absolutePath))
                                                }
                                            }
                                        }
                                        val certFile = File(usrDir, "etc/tls/cert.pem")
                                        val caOpt = if (certFile.exists()) " -o Acquire::https::CaInfo=${certFile.absolutePath}" else ""
                                        val aptOpts = "-o Dir=${usrDir.absolutePath} -o Dir::State=${usrDir.absolutePath}/var/lib/apt -o Dir::Cache=${usrDir.absolutePath}/var/cache/apt -o Dir::Etc=${aptEtc.absolutePath} -o Dir::Bin::dpkg=${usrDir.absolutePath}/bin/dpkg -o DPkg::Options::=--admindir=${usrDir.absolutePath}/var/lib/dpkg$caOpt"
                                        val cmd = "apt-get $aptOpts update && apt-get $aptOpts install -y android-tools"
                                        val pb = ProcessBuilder(bashBin.absolutePath, "-c", cmd)
                                        val env = pb.environment()
                                        env["HOME"] = homeDir.absolutePath
                                        env["PREFIX"] = usrDir.absolutePath
                                        env["TMPDIR"] = tmpDir.absolutePath
                                        env["DEBIAN_FRONTEND"] = "noninteractive"
                                        if (certFile.exists()) env["SSL_CERT_FILE"] = certFile.absolutePath
                                        env["PATH"] = "${usrDir.absolutePath}/bin:/system/bin"
                                        env["LD_LIBRARY_PATH"] = "${usrDir.absolutePath}/lib"
                                        val execLib = File(usrDir, "lib/libtermux-exec.so")
                                        if (execLib.exists()) env["LD_PRELOAD"] = execLib.absolutePath
                                        pb.redirectErrorStream(true)
                                        val p = pb.start()
                                        val out = p.inputStream.bufferedReader().readText().trim()
                                        val code = p.waitFor()
                                        if (code == 0 || adbBin.exists()) "ADB tools installed." else out.takeLast(260).ifBlank { "Install failed (exit $code)" }
                                    }.getOrElse { it.message ?: "Install failed" }
                                }
                                adbInstalled = adbBin.exists()
                                installNote = result
                                busy = false
                            }
                        }
                    },
                    shape = OneCoreTokens.Radii.Pill,
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Text(
                        text = if (busy) "Installing..." else "Install ADB Tools",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            } else {
                Surface(
                    onClick = {
                        OneCoreAdbPairManager.startDiscoveryAndNotification(context)
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                    shape = OneCoreTokens.Radii.Pill,
                    color = MaterialTheme.colorScheme.primary,
                ) {
                    Text(
                        text = "Start Pairing Notification & Open Settings",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
                OutlinedTextField(
                    value = pairCode,
                    onValueChange = { pairCode = it },
                    label = { Text("6-digit Pairing Code") },
                    singleLine = true,
                    shape = OneCoreTokens.Radii.Input,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !busy && pairCode.isNotBlank(),
                        onClick = {
                            busy = true
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    OneCoreAdbPairManager.pairWithCode(context, pairCode)
                                }
                                busy = false
                            }
                        },
                        shape = OneCoreTokens.Radii.Pill,
                    ) { Text(if (busy) "Pairing..." else "Pair with Code") }
                }
            }
            Text(
                text = installNote ?: pairStatus,
                style = MaterialTheme.typography.bodySmall,
                color = if (pairTarget != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

@Composable
private fun McpServersSection() {
    val context = LocalContext.current
    val configFile = remember { File(context.filesDir, "onecore-home/.config/opencode/opencode.json") }

    fun loadMcpMap(): LinkedHashMap<String, Pair<String, Boolean>> {
        val out = linkedMapOf<String, Pair<String, Boolean>>()
        runCatching {
            if (!configFile.exists()) return out
            val root = JSONObject(configFile.readText())
            val mcp = root.optJSONObject("mcp") ?: return out
            val keys = mcp.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val entry = mcp.optJSONObject(k) ?: continue
                val enabled = entry.optBoolean("enabled", true)
                val target = if (entry.optString("type") == "remote") {
                    entry.optString("url")
                } else {
                    val arr = entry.optJSONArray("command")
                    if (arr != null) (0 until arr.length()).joinToString(" ") { arr.optString(it) } else ""
                }
                out[k] = target to enabled
            }
        }
        return out
    }

    var servers by remember { mutableStateOf(loadMcpMap()) }
    var newName by remember { mutableStateOf("") }
    var newTarget by remember { mutableStateOf("") }
    var isRemote by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    fun saveEntry(name: String, target: String, remote: Boolean, enabled: Boolean) {
        runCatching {
            configFile.parentFile?.mkdirs()
            val root = if (configFile.exists()) runCatching { JSONObject(configFile.readText()) }.getOrDefault(JSONObject()) else JSONObject()
            val mcp = root.optJSONObject("mcp") ?: JSONObject()
            val entry = JSONObject().apply {
                put("enabled", enabled)
                if (remote) {
                    put("type", "remote")
                    put("url", target.trim())
                } else {
                    put("type", "local")
                    val parts = target.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                    put("command", JSONArray(parts))
                }
            }
            mcp.put(name.trim(), entry)
            root.put("mcp", mcp)
            configFile.writeText(root.toString(2))
            servers = loadMcpMap()
            statusMsg = "Saved '${name.trim()}' to opencode.json"
        }.onFailure { statusMsg = "Failed: ${it.message}" }
    }

    fun removeEntry(name: String) {
        runCatching {
            if (!configFile.exists()) return
            val root = JSONObject(configFile.readText())
            root.optJSONObject("mcp")?.remove(name)
            configFile.writeText(root.toString(2))
            servers = loadMcpMap()
        }
    }

    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("OpenCode MCP Servers", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = "File access, bash terminal, and web fetch are built into OpenCode. Add extra MCP servers here (stored in ~/.config/opencode/opencode.json).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { saveEntry("fetch", "npx -y @modelcontextprotocol/server-fetch", false, true) },
                    shape = OneCoreTokens.Radii.Pill,
                ) { Text("+ Web Fetch") }
                OutlinedButton(
                    onClick = { saveEntry("github", "npx -y @modelcontextprotocol/server-github", false, true) },
                    shape = OneCoreTokens.Radii.Pill,
                ) { Text("+ GitHub") }
            }
            if (servers.isEmpty()) {
                Text("No custom MCP servers configured yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                servers.forEach { (name, pair) ->
                    val (target, enabled) = pair
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(target, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { saveEntry(name, target, target.startsWith("http"), it) },
                        )
                        IconButton(onClick = { removeEntry(name) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Remove MCP", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                label = { Text("Server Name (e.g. fetch, github)") },
                singleLine = true,
                shape = OneCoreTokens.Radii.Input,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = newTarget,
                onValueChange = { newTarget = it },
                label = { Text(if (isRemote) "Remote MCP URL (https://...)" else "Command (e.g. npx -y @modelcontextprotocol/server-fetch)") },
                singleLine = true,
                shape = OneCoreTokens.Radii.Input,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Remote HTTP/SSE Server", style = MaterialTheme.typography.bodySmall)
                Switch(checked = isRemote, onCheckedChange = { isRemote = it })
            }
            if (statusMsg != null) {
                Text(statusMsg.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Surface(
                onClick = {
                    if (newName.isNotBlank() && newTarget.isNotBlank()) {
                        saveEntry(newName, newTarget, isRemote, true)
                        newName = ""
                        newTarget = ""
                    }
                },
                shape = OneCoreTokens.Radii.Pill,
                color = if (newName.isNotBlank() && newTarget.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            ) {
                Text(
                    text = "Add MCP Server",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (newName.isNotBlank() && newTarget.isNotBlank()) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}
