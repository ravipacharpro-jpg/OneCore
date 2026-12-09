package ai.onecore.feature.chat

import ai.onecore.core.design.OneCoreTokens
import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.BridgeProcessManager
import ai.onecore.core.orchestrator.CustomAgentProfile
import ai.onecore.core.orchestrator.DynamicIslandPrefs
import ai.onecore.core.orchestrator.ManagedModuleId
import ai.onecore.core.orchestrator.ManagedModuleInfo
import ai.onecore.core.orchestrator.ModuleInstallState
import ai.onecore.core.orchestrator.OneCoreAccessibilityService
import ai.onecore.core.orchestrator.OneCoreAdbPairManager
import ai.onecore.core.vault.CapabilityManifest
import ai.onecore.core.vault.VaultRepository
import android.content.Intent
import android.net.Uri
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
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    activeAgent: AgentKind,
    manifest: CapabilityManifest,
    moduleInfos: List<ManagedModuleInfo>,
    chatFontScale: Float,
    themeMode: String = "default",
    enInVoices: List<String>,
    hiInVoices: List<String>,
    selectedVoiceName: String,
    speechRate: Float,
    voiceAutoSend: Boolean = false,
    agentAccessMode: String,
    modelCount: Int,
    providerCount: Int,
    onChangeFontScale: (Float) -> Unit,
    onChangeThemeMode: (String) -> Unit = {},
    onSelectVoiceName: (String, String) -> Unit,
    onChangeSpeechRate: (Float) -> Unit,
    onChangeVoiceAutoSend: (Boolean) -> Unit = {},
    onChangeAgentAccessMode: (String) -> Unit,
    onTestVoice: () -> Unit,
    onCheckAppUpdate: () -> Unit = {},
    onRestartBridge: () -> Unit = {},
    onSelectAgent: (AgentKind) -> Unit,
    onInstallOrUpdateModule: (ManagedModuleId) -> Unit,
    onDeleteModule: (ManagedModuleId) -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenObscura: () -> Unit,
    onRequestToken: (String) -> Unit,
    customAgents: List<CustomAgentProfile> = emptyList(),
    onDeleteCustomAgent: (String) -> Unit = {},
    freeBuffInstalling: Boolean = false,
    freeBuffStatus: String? = null,
    onInstallFreeBuff: () -> Unit = {},
    onOpenFreeBuff: () -> Unit = {},
    initialCategory: String? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    var category by remember(initialCategory) { mutableStateOf(initialCategory) }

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
                            "agents" -> "AI Agents"
                            "modules" -> "Environment & Runtimes"
                            "permissions" -> "Permissions & Global Context"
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

                    SettingsSectionGroup(title = "AI AGENTS & MODELS") {
                        SettingsGroupRow(
                            icon = Icons.Rounded.SmartToy,
                            badgeColor = Color(0xFF5CE09A),
                            title = "AI Agents",
                            subtitle = "Active: ${activeAgent.displayName} · AI Studio, Codex, Antigravity",
                            onClick = { category = "agents" },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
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
                    }

                    SettingsSectionGroup(title = "VOICE & APPEARANCE") {
                        SettingsGroupRow(
                            icon = Icons.Rounded.VolumeUp,
                            badgeColor = Color(0xFFFF9F0A),
                            title = "Voice & TunTun Buddy",
                            subtitle = run {
                                val enIdx = enInVoices.indexOf(selectedVoiceName)
                                val hiIdx = hiInVoices.indexOf(selectedVoiceName)
                                val voiceLabel = when {
                                    enIdx >= 0 -> "English India · Voice ${enIdx + 1}"
                                    hiIdx >= 0 -> "Hindi India · Voice ${hiIdx + 1}"
                                    else -> "English India / Hindi India"
                                }
                                "$voiceLabel · Text Size & Theme"
                            },
                            onClick = { category = "voice" },
                        )
                    }

                    SettingsSectionGroup(title = "WORKSPACE & SECURITY") {
                        SettingsGroupRow(
                            icon = Icons.Rounded.Terminal,
                            badgeColor = Color(0xFF34C759),
                            title = "Environment & Runtimes",
                            subtitle = "$installedCount of ${moduleInfos.size} runtimes installed",
                            onClick = { category = "modules" },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
                        SettingsGroupRow(
                            icon = Icons.Rounded.Security,
                            badgeColor = Color(0xFF0A84FF),
                            title = "Permissions & Global Context",
                            subtitle = "Storage, Alerts, Mic, Battery & Context",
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
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
                        SettingsGroupRow(
                            icon = Icons.Rounded.Refresh,
                            badgeColor = Color(0xFFFF9F0A),
                            title = "Restart Bridge",
                            subtitle = "Restart OpenCode & AGY Hub if stuck",
                            showChevron = false,
                            onClick = onRestartBridge,
                        )
                    }

                    SettingsSectionGroup(title = "ACCOUNTS & UPDATES") {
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
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
                        SettingsGroupRow(
                            icon = Icons.Rounded.CloudUpload,
                            badgeColor = Color(0xFF30D158),
                            title = "Check for App Update",
                            subtitle = "Check latest release from main branch",
                            showChevron = false,
                            onClick = onCheckAppUpdate,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 52.dp))
                        SettingsGroupRow(
                            icon = Icons.Rounded.Info,
                            badgeColor = Color(0xFF8E8E93),
                            title = "TunTun",
                            subtitle = "Isolated OpenCode Workspace · ${activeAgent.displayName}",
                            showChevron = false,
                            onClick = {},
                        )
                    }
                }

                "agents" -> {
                    AiAgentsSection(
                        activeAgent = activeAgent,
                        manifest = manifest,
                        moduleInfos = moduleInfos,
                        freeBuffInstalling = freeBuffInstalling,
                        freeBuffStatus = freeBuffStatus,
                        onSelectAgent = {
                            onSelectAgent(it)
                            onDismiss()
                        },
                        onOpenModels = onOpenModels,
                        onRequestToken = onRequestToken,
                        onInstallFreeBuff = onInstallFreeBuff,
                        onOpenFreeBuff = onOpenFreeBuff,
                        onOpenModules = { category = "modules" },
                    )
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
                    WirelessAdbSection(
                        adbInfo = moduleInfos.firstOrNull { it.module == ManagedModuleId.ADB_TOOLS },
                        onInstallAdb = { onInstallOrUpdateModule(ManagedModuleId.ADB_TOOLS) },
                        onDeleteAdb = { onDeleteModule(ManagedModuleId.ADB_TOOLS) },
                    )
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
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "One-Tap Agent Setups",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val freeBuffProfile = customAgents.firstOrNull { it.id == "freebuff" }
                    Surface(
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
                                Text(
                                    text = "FreeBuff (CodebuffAI)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = when {
                                        freeBuffInstalling -> freeBuffStatus ?: "Setting up FreeBuff..."
                                        freeBuffProfile != null -> "Installed · Isolated (TunTun UI & ads)"
                                        else -> freeBuffStatus ?: "Free coding CLI · Isolated sandbox"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            when {
                                freeBuffInstalling -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.dp,
                                    )
                                }
                                freeBuffProfile != null -> {
                                    Surface(
                                        onClick = onOpenFreeBuff,
                                        shape = OneCoreTokens.Radii.Pill,
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                                    ) {
                                        Text(
                                            text = "Open",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                                else -> {
                                    Surface(
                                        onClick = onInstallFreeBuff,
                                        shape = OneCoreTokens.Radii.Pill,
                                        color = MaterialTheme.colorScheme.primary,
                                    ) {
                                        Text(
                                            text = "Setup",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (customAgents.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Provisioned Agents",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        customAgents.forEach { agent ->
                            Surface(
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
                                        Text(agent.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                        Text(agent.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Surface(
                                        onClick = { onDeleteCustomAgent(agent.id) },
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
                                }
                            }
                        }
                    }
                }

                "voice" -> {
                    Text("Appearance Theme", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("default" to "Default", "dark" to "Dark", "light" to "Light").forEach { (mode, label) ->
                            val active = (themeMode !in listOf("dark", "light") && mode == "default") || themeMode == mode
                            Surface(
                                onClick = { onChangeThemeMode(mode) },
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

                    Text("Text Size", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("XS" to 0.8f, "Small" to 0.9f, "Medium" to 1.0f, "Large" to 1.15f).forEach { (label, scale) ->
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
                        Text("Speech Voices", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Surface(
                            onClick = onTestVoice,
                            shape = OneCoreTokens.Radii.Pill,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text("Test Audio", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }

                    Text("English India", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    if (enInVoices.isEmpty()) {
                        Text("No English India TTS voices detected yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            enInVoices.take(4).forEachIndexed { idx, voiceName ->
                                val active = selectedVoiceName == voiceName
                                Surface(
                                    onClick = { onSelectVoiceName(voiceName, "Hello, this is English India voice ${idx + 1}.") },
                                    shape = OneCoreTokens.Radii.Pill,
                                    color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = "Voice ${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                    )
                                }
                            }
                        }
                    }

                    Text("Hindi India", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    if (hiInVoices.isEmpty()) {
                        Text("No Hindi India TTS voices detected yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            hiInVoices.take(4).forEachIndexed { idx, voiceName ->
                                val active = selectedVoiceName == voiceName
                                Surface(
                                    onClick = { onSelectVoiceName(voiceName, "नमस्ते, यह हिंदी इंडिया आवाज़ ${idx + 1} है।") },
                                    shape = OneCoreTokens.Radii.Pill,
                                    color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = "Voice ${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                    )
                                }
                            }
                        }
                    }

                    Text("Voice Speed", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            0.80f to "Slow 0.8x",
                            0.90f to "Calm 0.9x",
                            1.00f to "Normal 1.0x",
                        ).forEach { (rate, label) ->
                            val active = kotlin.math.abs(speechRate - rate) < 0.03f
                            Surface(
                                onClick = {
                                    onChangeSpeechRate(rate)
                                    onTestVoice()
                                },
                                shape = OneCoreTokens.Radii.Pill,
                                color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("Voice Command Auto-Send", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text("Send spoken Hindi/English commands automatically", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = voiceAutoSend,
                            onCheckedChange = onChangeVoiceAutoSend,
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    var globalContextEnabled by remember { mutableStateOf(DynamicIslandPrefs.isGlobalContextEnabled(context)) }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("Global Context", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "Share recent cross-chat topics with agents (OFF by default)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = globalContextEnabled,
                            onCheckedChange = { enabled ->
                                globalContextEnabled = enabled
                                DynamicIslandPrefs.setGlobalContextEnabled(context, enabled)
                            },
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(
                        "Dynamic Island Voice Assistant",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    var islandEnabled by remember { mutableStateOf(DynamicIslandPrefs.isEnabled(context)) }
                    var handsFreeWake by remember { mutableStateOf(DynamicIslandPrefs.isHandsFreeWakeWord(context)) }
                    var wakeWordDraft by remember { mutableStateOf(DynamicIslandPrefs.getWakeWord(context)) }
                    var voiceGender by remember { mutableStateOf(DynamicIslandPrefs.getVoiceGender(context)) }
                    var islandApi by remember { mutableStateOf(DynamicIslandPrefs.getApiProvider(context)) }
                    var hasOverlayPerm by remember { mutableStateOf(DynamicIslandPrefs.hasOverlayPermission(context)) }
                    var accessibilityOn by remember { mutableStateOf(OneCoreAccessibilityService.isEnabled()) }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("Apple-Style Dynamic Island", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                if (hasOverlayPerm) "Global floating voice pill across all apps" else "Tap to grant Display Over Other Apps permission",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = islandEnabled && hasOverlayPerm,
                            onCheckedChange = { wantOn ->
                                hasOverlayPerm = DynamicIslandPrefs.hasOverlayPermission(context)
                                if (wantOn && !hasOverlayPerm) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}"),
                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                } else {
                                    islandEnabled = wantOn
                                    DynamicIslandPrefs.setEnabled(context, wantOn)
                                    if (wantOn) {
                                        DynamicIslandPrefs.startService(context)
                                    } else {
                                        DynamicIslandPrefs.stopService(context)
                                    }
                                }
                            },
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("Hands-Free Wake Word", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text("Listen passively for your custom wake phrase", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = handsFreeWake,
                            onCheckedChange = { enabled ->
                                handsFreeWake = enabled
                                DynamicIslandPrefs.setHandsFreeWakeWord(context, enabled)
                                DynamicIslandPrefs.refreshService(context)
                            },
                        )
                    }

                    var wakeWordSaved by remember { mutableStateOf(false) }
                    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = wakeWordDraft,
                            onValueChange = {
                                wakeWordDraft = it
                                wakeWordSaved = false
                            },
                            label = { Text("Custom Wake Word") },
                            placeholder = { Text("Hey TunTun") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.Button(
                            onClick = {
                                DynamicIslandPrefs.setWakeWord(context, wakeWordDraft)
                                wakeWordDraft = DynamicIslandPrefs.getWakeWord(context)
                                DynamicIslandPrefs.refreshService(context)
                                wakeWordSaved = true
                                focusManager.clearFocus()
                                android.widget.Toast.makeText(
                                    context,
                                    "Wake word saved: $wakeWordDraft",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            },
                        ) {
                            Text(if (wakeWordSaved) "Saved" else "Save")
                        }
                    }

                    Text("Assistant Voice (API & Neural)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    var selectedVoicePreset by remember { mutableStateOf(DynamicIslandPrefs.getVoicePreset(context)) }
                    var showMoreVoices by remember { mutableStateOf(false) }
                    val topVoices = listOf(
                        "nova" to "Nova",
                        "aria" to "Aria",
                        "kore" to "Kore",
                    )
                    val extraVoices = listOf(
                        "swara" to "Swara · HI",
                        "madhur" to "Madhur · HI",
                        "neerja" to "Neerja · IN",
                        "prabhat" to "Prabhat · IN",
                        "alloy" to "Alloy",
                        "shimmer" to "Shimmer",
                        "onyx" to "Onyx",
                        "coral" to "Coral",
                        "sage" to "Sage",
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        topVoices.forEach { (id, label) ->
                            val active = selectedVoicePreset == id
                            Surface(
                                onClick = {
                                    selectedVoicePreset = id
                                    DynamicIslandPrefs.setVoicePreset(context, id)
                                    DynamicIslandPrefs.refreshService(context)
                                },
                                modifier = Modifier.weight(1f),
                                shape = OneCoreTokens.Radii.Card,
                                color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(
                                    1.dp,
                                    if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 9.dp),
                                )
                            }
                        }
                        Surface(
                            onClick = { showMoreVoices = !showMoreVoices },
                            modifier = Modifier.weight(0.9f),
                            shape = OneCoreTokens.Radii.Card,
                            color = if (showMoreVoices) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(
                                1.dp,
                                if (showMoreVoices) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            ),
                        ) {
                            Text(
                                text = if (showMoreVoices) "Less" else "More",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (showMoreVoices) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.padding(vertical = 9.dp),
                            )
                        }
                    }
                    if (showMoreVoices) {
                        extraVoices.chunked(3).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                rowItems.forEach { (id, label) ->
                                    val active = selectedVoicePreset == id
                                    Surface(
                                        onClick = {
                                            selectedVoicePreset = id
                                            DynamicIslandPrefs.setVoicePreset(context, id)
                                            DynamicIslandPrefs.refreshService(context)
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = OneCoreTokens.Radii.Card,
                                        color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                                        border = BorderStroke(
                                            1.dp,
                                            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        ),
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text("Voice AI Engine (API)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            "auto" to "Auto",
                            "gemini" to "Gemini",
                            "openai" to "OpenAI",
                            "anthropic" to "Claude",
                            "openrouter" to "Router",
                        ).forEach { (id, label) ->
                            val active = islandApi == id
                            Surface(
                                onClick = {
                                    islandApi = id
                                    DynamicIslandPrefs.setApiProvider(context, id)
                                },
                                modifier = Modifier.weight(1f),
                                shape = OneCoreTokens.Radii.Card,
                                color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(
                                    1.dp,
                                    if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp),
                                )
                            }
                        }
                    }

                    Surface(
                        onClick = {
                            accessibilityOn = OneCoreAccessibilityService.isEnabled()
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        shape = OneCoreTokens.Radii.Card,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Screen & Device Control (Accessibility)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text("Allow voice reading of screen, Back/Home & screenshots", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                text = if (accessibilityOn) "Active" else "Enable",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (accessibilityOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                "accounts" -> {
                    var customProvider by remember { mutableStateOf("") }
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
                    Surface(
                        shape = OneCoreTokens.Radii.Card,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Add Custom Token", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Add multiple tokens (e.g. telegram, whatsapp, render, vercel, openai, cloudflare).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = customProvider,
                                onValueChange = { customProvider = it },
                                label = { Text("Service / Provider name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            androidx.compose.material3.Button(
                                onClick = {
                                    val clean = customProvider.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "_")
                                    if (clean.isNotBlank()) {
                                        customProvider = ""
                                        onRequestToken(clean)
                                    }
                                },
                                enabled = customProvider.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Add Token")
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
private fun WirelessAdbSection(
    adbInfo: ManagedModuleInfo?,
    onInstallAdb: () -> Unit,
    onDeleteAdb: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bridgeAuth = remember(context) { BridgeProcessManager(context) }

    fun readBridgeBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    }

    fun formatBridgeStatus(raw: String, fallback: String): String {
        if (raw.isBlank()) return fallback
        return runCatching {
            val obj = JSONObject(raw)
            val err = obj.optString("error").takeIf { it.isNotBlank() }
            val msg = obj.optString("message").takeIf { it.isNotBlank() }
            when {
                msg != null -> msg
                err != null -> err
                else -> raw.take(140)
            }
        }.getOrElse { raw.take(140) }
    }
    var pairCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val adbInstalled = adbInfo?.state is ModuleInstallState.Installed
    val pairStatus by OneCoreAdbPairManager.status.collectAsState()
    val pairTarget by OneCoreAdbPairManager.discoveredPairingTarget.collectAsState()

    if (adbInfo != null) {
        val verText = when (val s = adbInfo.state) {
            is ModuleInstallState.Installed -> if (s.updateVersion != null) "${s.version} -> ${s.updateVersion}" else s.version
            is ModuleInstallState.Downloading -> "Downloading ${(s.progress * 100).toInt()}%"
            is ModuleInstallState.Installing -> "Installing..."
            is ModuleInstallState.Failed -> s.reason
            ModuleInstallState.NotInstalled -> adbInfo.module.subtitle
        }
        Surface(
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
                    Text(adbInfo.module.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(verText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val st = adbInfo.state
                if (st is ModuleInstallState.Installed && st.updateVersion == null) {
                    Surface(
                        onClick = onDeleteAdb,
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
                    ModuleStateBadge(info = adbInfo, onAction = onInstallAdb)
                }
            }
        }
    }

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
                    "Install ADB Tools above first, then tap Start Pairing Notification to pair using only your 6-digit code."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (adbInstalled) {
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
                text = pairStatus,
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
            if (!remote && name.trim() == "github" && enabled) {
                VaultRepository(context.applicationContext).getToken("github")?.takeIf { it.isNotBlank() }?.let { tok ->
                    entry.put("environment", JSONObject().put("GITHUB_PERSONAL_ACCESS_TOKEN", tok).put("GITHUB_TOKEN", tok))
                }
            }
            if (name.trim() == "fetch") mcp.remove("web-fetch")
            mcp.put(name.trim(), entry)
            root.put("mcp", mcp)
            configFile.writeText(root.toString(2))
            servers = loadMcpMap()
            BridgeProcessManager(context.applicationContext).restartOpenCodeAsync()
            statusMsg = "Saved '${name.trim()}' & restarting OpenCode..."
        }.onFailure { statusMsg = "Failed: ${it.message}" }
    }

    fun removeEntry(name: String) {
        runCatching {
            if (!configFile.exists()) return
            val root = JSONObject(configFile.readText())
            root.optJSONObject("mcp")?.remove(name)
            configFile.writeText(root.toString(2))
            servers = loadMcpMap()
            BridgeProcessManager(context.applicationContext).restartOpenCodeAsync()
            statusMsg = "Removed '$name' & restarting OpenCode..."
        }
    }

    val builtInPresets = remember {
        listOf(
            Triple("obscura-browser", "Browser Automation (Obscura)", "obscura mcp"),
            Triple("craft-anything", "Craft Anything (Reverse Engineering)", "craft-plus --mcp"),
            Triple("ghidra-arm64", "Ghidra ARM64 (Decompiler)", "analyzeHeadless"),
            Triple("fetch", "Web Fetch (Live URLs)", "npx -y fetch-mcp"),
            Triple("github", "GitHub (Repos & Issues)", "npx -y @modelcontextprotocol/server-github"),
        )
    }

    SettingsSectionGroup(title = "BUILT-IN MCP SERVERS") {
        builtInPresets.forEachIndexed { idx, (key, title, cmd) ->
            val current = servers[key]
            val isEnabled = current?.second == true
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(cmd, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = isEnabled,
                    onCheckedChange = { checked ->
                        if (checked) {
                            saveEntry(key, cmd, false, true)
                        } else if (current != null) {
                            saveEntry(key, current.first, false, false)
                        }
                    },
                )
            }
            if (idx < builtInPresets.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = 14.dp))
            }
        }
    }

    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Custom MCP Servers", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                text = "File access, bash terminal, and web fetch are built into OpenCode. Toggle built-in MCPs above or add custom servers below.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

@Composable
private fun AiAgentsSection(
    activeAgent: AgentKind,
    manifest: CapabilityManifest,
    moduleInfos: List<ManagedModuleInfo>,
    freeBuffInstalling: Boolean,
    freeBuffStatus: String?,
    onSelectAgent: (AgentKind) -> Unit,
    onOpenModels: () -> Unit,
    onRequestToken: (String) -> Unit,
    onInstallFreeBuff: () -> Unit,
    onOpenFreeBuff: () -> Unit,
    onOpenModules: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bridgeAuth = remember(context) { BridgeProcessManager(context) }

    fun readBridgeBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    }

    fun formatBridgeStatus(raw: String, fallback: String): String {
        if (raw.isBlank()) return fallback
        return runCatching {
            val obj = JSONObject(raw)
            val err = obj.optString("error").takeIf { it.isNotBlank() }
            val msg = obj.optString("message").takeIf { it.isNotBlank() }
            when {
                msg != null -> msg
                err != null -> err
                else -> raw.take(140)
            }
        }.getOrElse { raw.take(140) }
    }

    var loading by remember { mutableStateOf(true) }
    var actionStatus by remember { mutableStateOf<String?>(null) }

    var activeCloudPortal by remember { mutableStateOf<Pair<AgentKind, String>?>(null) }
    var accountStoreTick by remember { mutableStateOf(0) }

    var agyEmail by remember { mutableStateOf("") }

    suspend fun refreshStatus() {
        loading = true
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL("${BridgeProcessManager.BASE_URL}/api/agy/accounts").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 5000
                    bridgeAuth.applyAuth(this)
                }
                val json = JSONObject(readBridgeBody(conn))
                agyEmail = json.optString("activeEmail", "")
            }
        }
        loading = false
    }

    LaunchedEffect(Unit) {
        refreshStatus()
    }

    val openCodeInstalled = moduleInfos.firstOrNull { it.module == ManagedModuleId.OPENCODE }?.state is ModuleInstallState.Installed
    val geminiConnected = manifest.providers.any { it.provider.equals("gemini", ignoreCase = true) && it.isConnected }
    val openAiConnected = manifest.providers.any { it.provider.equals("openai", ignoreCase = true) && it.isConnected }

    val aiStudioAccounts = remember(accountStoreTick) { CloudAgentAccountStore.listAccounts(context, "ai_studio") }
    val aiStudioActive = remember(accountStoreTick) { CloudAgentAccountStore.activeAccount(context, "ai_studio") }
    val codexAccounts = remember(accountStoreTick) { CloudAgentAccountStore.listAccounts(context, "codex") }
    val codexActive = remember(accountStoreTick) { CloudAgentAccountStore.activeAccount(context, "codex") }
    val agyAccounts = remember(accountStoreTick, agyEmail) {
        val list = CloudAgentAccountStore.listAccounts(context, "antigravity").toMutableList()
        if (agyEmail.isNotBlank() && !list.any { it.equals(agyEmail, ignoreCase = true) }) {
            list.add(0, agyEmail)
        }
        list
    }
    val agyActive = remember(accountStoreTick, agyEmail) {
        CloudAgentAccountStore.activeAccount(context, "antigravity").ifBlank { agyEmail }
    }
    val deepSeekAccounts = remember(accountStoreTick) { CloudAgentAccountStore.listAccounts(context, "deepseek") }
    val deepSeekActive = remember(accountStoreTick) { CloudAgentAccountStore.activeAccount(context, "deepseek") }
    val geminiWebAccounts = remember(accountStoreTick) { CloudAgentAccountStore.listAccounts(context, "gemini_web") }
    val geminiWebActive = remember(accountStoreTick) { CloudAgentAccountStore.activeAccount(context, "gemini_web") }

    activeCloudPortal?.let { (portalKind, portalUrl) ->
        CloudAgentWebDialog(
            kind = portalKind,
            initialUrl = portalUrl,
            onDismiss = {
                activeCloudPortal = null
                accountStoreTick++
            },
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (loading) "Syncing cloud accounts..." else "Cloud UIs use TunTun theme colors + in-chat ads.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { scope.launch { refreshStatus() } }) {
            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.size(4.dp))
            Text("Refresh")
        }
    }

    if (actionStatus != null) {
        Text(
            text = actionStatus.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }

    AgentIntegrationCard(
        icon = Icons.Rounded.Terminal,
        title = "OpenCode",
        subtitle = "Primary autonomous coding engine with local Linux, ADB & MCP tools",
        statusText = if (openCodeInstalled) "Installed" else "Not installed",
        statusPositive = openCodeInstalled,
        isSelected = activeAgent == AgentKind.OPENCODE,
        primaryLabel = if (activeAgent == AgentKind.OPENCODE) "Active" else "Use OpenCode",
        primaryEnabled = activeAgent != AgentKind.OPENCODE,
        onPrimaryClick = { onSelectAgent(AgentKind.OPENCODE) },
        secondaryLabel = if (openCodeInstalled) "Models" else "Install",
        onSecondaryClick = { if (openCodeInstalled) onOpenModels() else onOpenModules() },
    )

    AgentIntegrationCard(
        icon = Icons.Rounded.Cloud,
        title = "Google AI Studio",
        subtitle = "Cloud AI Studio UI in TunTun theme + multi-account Google Sign-In",
        statusText = when {
            aiStudioActive.isNotBlank() -> aiStudioActive
            geminiConnected -> "API Key Connected"
            else -> "Cloud Ready"
        },
        statusPositive = aiStudioActive.isNotBlank() || geminiConnected,
        isSelected = activeAgent == AgentKind.AI_STUDIO,
        accounts = aiStudioAccounts,
        activeAccount = aiStudioActive,
        onSwitchAccount = { acct ->
            CloudAgentAccountStore.switchAccount(context, "ai_studio", acct)
            accountStoreTick++
            activeCloudPortal = AgentKind.AI_STUDIO to googleSignInUrlForAgent(AgentKind.AI_STUDIO)
        },
        onAddAccount = {
            val label = "Google Account ${aiStudioAccounts.size + 1}"
            CloudAgentAccountStore.addOrSelectAccount(context, "ai_studio", label)
            accountStoreTick++
            activeCloudPortal = AgentKind.AI_STUDIO to googleSignInUrlForAgent(AgentKind.AI_STUDIO)
        },
        primaryLabel = "Open Cloud UI",
        primaryEnabled = true,
        onPrimaryClick = { activeCloudPortal = AgentKind.AI_STUDIO to cloudUrlForAgent(AgentKind.AI_STUDIO) },
        secondaryLabel = "Sign in with Google",
        onSecondaryClick = {
            if (aiStudioAccounts.isEmpty()) {
                CloudAgentAccountStore.addOrSelectAccount(context, "ai_studio", "Google Account 1")
                accountStoreTick++
            }
            activeCloudPortal = AgentKind.AI_STUDIO to googleSignInUrlForAgent(AgentKind.AI_STUDIO)
        },
        tertiaryLabel = if (geminiConnected) "API Key ✓" else "Use in Chat (API Key)",
        onTertiaryClick = {
            if (geminiConnected) onSelectAgent(AgentKind.AI_STUDIO) else onRequestToken("gemini")
        },
    )

    AgentIntegrationCard(
        icon = Icons.Rounded.Code,
        title = "OpenAI Codex",
        subtitle = "Cloud Codex UI in TunTun theme + multi-account Google Sign-In",
        statusText = when {
            codexActive.isNotBlank() -> codexActive
            openAiConnected -> "API Key Connected"
            else -> "Cloud Ready"
        },
        statusPositive = codexActive.isNotBlank() || openAiConnected,
        isSelected = activeAgent == AgentKind.CODEX,
        accounts = codexAccounts,
        activeAccount = codexActive,
        onSwitchAccount = { acct ->
            CloudAgentAccountStore.switchAccount(context, "codex", acct)
            accountStoreTick++
            activeCloudPortal = AgentKind.CODEX to googleSignInUrlForAgent(AgentKind.CODEX)
        },
        onAddAccount = {
            val label = "Google Account ${codexAccounts.size + 1}"
            CloudAgentAccountStore.addOrSelectAccount(context, "codex", label)
            accountStoreTick++
            activeCloudPortal = AgentKind.CODEX to googleSignInUrlForAgent(AgentKind.CODEX)
        },
        primaryLabel = "Open Cloud UI",
        primaryEnabled = true,
        onPrimaryClick = { activeCloudPortal = AgentKind.CODEX to cloudUrlForAgent(AgentKind.CODEX) },
        secondaryLabel = "Sign in with Google",
        onSecondaryClick = {
            if (codexAccounts.isEmpty()) {
                CloudAgentAccountStore.addOrSelectAccount(context, "codex", "Google Account 1")
                accountStoreTick++
            }
            activeCloudPortal = AgentKind.CODEX to googleSignInUrlForAgent(AgentKind.CODEX)
        },
        tertiaryLabel = if (openAiConnected) "Use in Chat" else "OpenAI API Key",
        onTertiaryClick = {
            if (openAiConnected) onSelectAgent(AgentKind.CODEX) else onRequestToken("openai")
        },
    )

    AgentIntegrationCard(
        icon = Icons.Rounded.Hub,
        title = "Google Antigravity",
        subtitle = "Cloud Antigravity UI in TunTun theme + multi-account Google Sign-In",
        statusText = if (agyActive.isNotBlank()) agyActive else "Cloud Ready",
        statusPositive = agyActive.isNotBlank(),
        isSelected = activeAgent == AgentKind.ANTIGRAVITY,
        accounts = agyAccounts,
        activeAccount = agyActive,
        onSwitchAccount = { acct ->
            CloudAgentAccountStore.switchAccount(context, "antigravity", acct)
            accountStoreTick++
            activeCloudPortal = AgentKind.ANTIGRAVITY to googleSignInUrlForAgent(AgentKind.ANTIGRAVITY)
        },
        onAddAccount = {
            val label = "Google Account ${agyAccounts.size + 1}"
            CloudAgentAccountStore.addOrSelectAccount(context, "antigravity", label)
            accountStoreTick++
            activeCloudPortal = AgentKind.ANTIGRAVITY to googleSignInUrlForAgent(AgentKind.ANTIGRAVITY)
        },
        primaryLabel = "Open Cloud UI",
        primaryEnabled = true,
        onPrimaryClick = { activeCloudPortal = AgentKind.ANTIGRAVITY to cloudUrlForAgent(AgentKind.ANTIGRAVITY) },
        secondaryLabel = "Sign in with Google",
        onSecondaryClick = {
            if (agyAccounts.isEmpty()) {
                CloudAgentAccountStore.addOrSelectAccount(context, "antigravity", "Google Account 1")
                accountStoreTick++
            }
            activeCloudPortal = AgentKind.ANTIGRAVITY to googleSignInUrlForAgent(AgentKind.ANTIGRAVITY)
        },
        tertiaryLabel = "Use in Chat",
        onTertiaryClick = { onSelectAgent(AgentKind.ANTIGRAVITY) },
    )

    AgentIntegrationCard(
        icon = Icons.Rounded.Cloud,
        title = "DeepSeek",
        subtitle = "Login-based DeepSeek Cloud UI in TunTun theme + ADB/Files/GitHub Tools",
        statusText = if (deepSeekActive.isNotBlank()) deepSeekActive else "Login Ready",
        statusPositive = deepSeekActive.isNotBlank(),
        isSelected = activeAgent == AgentKind.DEEPSEEK,
        accounts = deepSeekAccounts,
        activeAccount = deepSeekActive,
        onSwitchAccount = { acct ->
            CloudAgentAccountStore.switchAccount(context, "deepseek", acct)
            accountStoreTick++
            activeCloudPortal = AgentKind.DEEPSEEK to cloudUrlForAgent(AgentKind.DEEPSEEK)
        },
        onAddAccount = {
            val label = "DeepSeek Account ${deepSeekAccounts.size + 1}"
            CloudAgentAccountStore.addOrSelectAccount(context, "deepseek", label)
            accountStoreTick++
            activeCloudPortal = AgentKind.DEEPSEEK to cloudUrlForAgent(AgentKind.DEEPSEEK)
        },
        primaryLabel = "Open Cloud UI",
        primaryEnabled = true,
        onPrimaryClick = { activeCloudPortal = AgentKind.DEEPSEEK to cloudUrlForAgent(AgentKind.DEEPSEEK) },
        secondaryLabel = "Login / Multi-Account",
        onSecondaryClick = {
            if (deepSeekAccounts.isEmpty()) {
                CloudAgentAccountStore.addOrSelectAccount(context, "deepseek", "DeepSeek Account 1")
                accountStoreTick++
            }
            activeCloudPortal = AgentKind.DEEPSEEK to cloudUrlForAgent(AgentKind.DEEPSEEK)
        },
        tertiaryLabel = "Use in Chat",
        onTertiaryClick = { onSelectAgent(AgentKind.DEEPSEEK) },
    )

    AgentIntegrationCard(
        icon = Icons.Rounded.VolumeUp,
        title = "Gemini (Cloud & Live Voice)",
        subtitle = "Login-based Gemini UI + Live Voice mic in TunTun theme + ADB/Files/GitHub Tools",
        statusText = if (geminiWebActive.isNotBlank()) geminiWebActive else "Login & Voice Ready",
        statusPositive = geminiWebActive.isNotBlank(),
        isSelected = activeAgent == AgentKind.GEMINI_WEB,
        accounts = geminiWebAccounts,
        activeAccount = geminiWebActive,
        onSwitchAccount = { acct ->
            CloudAgentAccountStore.switchAccount(context, "gemini_web", acct)
            accountStoreTick++
            activeCloudPortal = AgentKind.GEMINI_WEB to googleSignInUrlForAgent(AgentKind.GEMINI_WEB)
        },
        onAddAccount = {
            val label = "Google Account ${geminiWebAccounts.size + 1}"
            CloudAgentAccountStore.addOrSelectAccount(context, "gemini_web", label)
            accountStoreTick++
            activeCloudPortal = AgentKind.GEMINI_WEB to googleSignInUrlForAgent(AgentKind.GEMINI_WEB)
        },
        primaryLabel = "Open Cloud UI",
        primaryEnabled = true,
        onPrimaryClick = { activeCloudPortal = AgentKind.GEMINI_WEB to cloudUrlForAgent(AgentKind.GEMINI_WEB) },
        secondaryLabel = "Sign in with Google",
        onSecondaryClick = {
            if (geminiWebAccounts.isEmpty()) {
                CloudAgentAccountStore.addOrSelectAccount(context, "gemini_web", "Google Account 1")
                accountStoreTick++
            }
            activeCloudPortal = AgentKind.GEMINI_WEB to googleSignInUrlForAgent(AgentKind.GEMINI_WEB)
        },
        tertiaryLabel = "Use in Chat",
        onTertiaryClick = { onSelectAgent(AgentKind.GEMINI_WEB) },
    )

    AgentIntegrationCard(
        icon = Icons.Rounded.SmartToy,
        title = "FreeBuff",
        subtitle = "One-tap free agent setup inside TunTun terminal",
        statusText = freeBuffStatus ?: "Ready to launch / setup",
        statusPositive = false,
        isSelected = false,
        primaryLabel = if (freeBuffInstalling) "Setting up..." else "Setup / Launch",
        primaryEnabled = !freeBuffInstalling,
        onPrimaryClick = onInstallFreeBuff,
        secondaryLabel = "Open Terminal",
        onSecondaryClick = onOpenFreeBuff,
    )
}

@Composable
private fun AgentIntegrationCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    statusText: String,
    statusPositive: Boolean,
    isSelected: Boolean,
    accounts: List<String> = emptyList(),
    activeAccount: String = "",
    onSwitchAccount: ((String) -> Unit)? = null,
    onAddAccount: (() -> Unit)? = null,
    primaryLabel: String,
    primaryEnabled: Boolean,
    onPrimaryClick: () -> Unit,
    secondaryLabel: String,
    onSecondaryClick: () -> Unit,
    tertiaryLabel: String? = null,
    onTertiaryClick: (() -> Unit)? = null,
) {
    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusPositive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (accounts.isNotEmpty() && onSwitchAccount != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    accounts.take(3).forEach { acct ->
                        val active = acct == activeAccount
                        Surface(
                            onClick = { onSwitchAccount(acct) },
                            shape = OneCoreTokens.Radii.Pill,
                            color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.AccountCircle, contentDescription = null, modifier = Modifier.size(13.dp))
                                Text(acct, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (onAddAccount != null) {
                        Surface(
                            onClick = onAddAccount,
                            shape = OneCoreTokens.Radii.Pill,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Text("+ Add", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onPrimaryClick,
                    enabled = primaryEnabled,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(primaryLabel, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onSecondaryClick,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(secondaryLabel, maxLines = 1)
                }
            }
            if (tertiaryLabel != null && onTertiaryClick != null) {
                TextButton(
                    onClick = onTertiaryClick,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(tertiaryLabel)
                }
            }
        }
    }
}
