package ai.onecore.feature.chat

import ai.onecore.core.design.ModuleInstallAction
import ai.onecore.core.design.OneCoreMarkdownText
import ai.onecore.core.design.OneCoreTokens
import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.AgentStep
import ai.onecore.core.orchestrator.AppReleaseInfo
import ai.onecore.core.orchestrator.BridgeCatalog
import ai.onecore.core.orchestrator.BridgeProcessManager
import ai.onecore.core.orchestrator.ChatHistoryRepository
import ai.onecore.core.orchestrator.ChatMessage
import ai.onecore.core.orchestrator.ChatSessionSummary
import ai.onecore.core.orchestrator.CustomAgentManager
import ai.onecore.core.orchestrator.CustomAgentProfile
import ai.onecore.core.orchestrator.DynamicIslandPrefs
import ai.onecore.core.orchestrator.ManagedModuleId
import ai.onecore.core.orchestrator.ManagedModuleInfo
import ai.onecore.core.orchestrator.ModelOption
import ai.onecore.core.orchestrator.ModuleInstallState
import ai.onecore.core.orchestrator.ModuleManager
import ai.onecore.core.orchestrator.OneCoreAgentService
import ai.onecore.core.orchestrator.OneCoreAppUpdater
import ai.onecore.core.orchestrator.OneCoreOrchestrator
import ai.onecore.core.orchestrator.OpenCodeCommand
import ai.onecore.core.orchestrator.OpenCodeIntegration
import ai.onecore.core.orchestrator.OrchestratorEvent
import ai.onecore.core.orchestrator.PendingQuestion
import ai.onecore.core.orchestrator.QuestionOption
import ai.onecore.core.orchestrator.TaskStepState
import ai.onecore.core.vault.CapabilityManifest
import ai.onecore.core.vault.GitHubSignInSheet
import ai.onecore.core.vault.TokenRequestPayload
import ai.onecore.core.vault.TokenRequestSheet
import ai.onecore.core.vault.VaultRepository
import ai.onecore.feature.browser.ObscuraBrowserSheet
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import java.io.File

private data class AttachedUpload(
    val name: String,
    val localPath: String,
    val mimeType: String,
)

private fun isImageUpload(upload: AttachedUpload): Boolean {
    if (upload.mimeType.startsWith("image/", ignoreCase = true)) return true
    val lower = upload.name.lowercase()
    return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".gif")
}

private fun truncateFileName(name: String, maxLen: Int = 22): String {
    if (name.length <= maxLen) return name
    val dot = name.lastIndexOf('.')
    return if (dot in 1 until name.length - 1 && name.length - dot <= 6) {
        val ext = name.substring(dot)
        val keep = (maxLen - ext.length - 3).coerceAtLeast(4)
        "${name.take(keep)}...$ext"
    } else {
        "${name.take(maxLen - 3)}..."
    }
}

/** Small Meta-style "9:41 AM" label for message bubbles. */
private fun formatMessageTime(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    return runCatching {
        java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
            .format(java.util.Date(timestampMs))
    }.getOrDefault("")
}

/** One row of OpenCode's Ctrl+P command palette, mirrored inside the app menu. */
private data class OpenCodePaletteAction(
    val id: String,
    val title: String,
    val category: String,
    val slash: String? = null,
)

/** Same actions OpenCode lists in its command palette, grouped the way OpenCode groups them. */
private fun openCodePaletteActions(hasVariants: Boolean): List<OpenCodePaletteAction> = buildList {
    add(OpenCodePaletteAction("session.list", "Switch session", "Session", "sessions"))
    add(OpenCodePaletteAction("session.new", "New session", "Session", "new"))
    add(OpenCodePaletteAction("session.clear", "Clear session", "Session", "clear"))
    add(OpenCodePaletteAction("open.menu", "Open session or project", "Session", "open"))
    add(OpenCodePaletteAction("model.list", "Switch model", "Agent", "models"))
    add(OpenCodePaletteAction("agent.list", "Switch agent", "Agent", "agents"))
    add(OpenCodePaletteAction("usage.show", "View usage", "Agent", "usage"))
    add(OpenCodePaletteAction("mcp.list", "MCP servers", "Agent", "mcps"))
    add(OpenCodePaletteAction("variant.cycle", "Variant cycle", "Agent"))
    if (hasVariants) add(OpenCodePaletteAction("variant.list", "Switch model variant", "Agent", "variants"))
    add(OpenCodePaletteAction("provider.connect", "Connect an integration", "Integration", "connect"))
    add(OpenCodePaletteAction("opencode.settings", "Open settings", "System", "settings"))
    add(OpenCodePaletteAction("opencode.status", "View status", "System", "status"))
    add(OpenCodePaletteAction("opencode.update", "Update OpenCode", "System", "update"))
    add(OpenCodePaletteAction("server.pair", "Pair device", "System", "pair"))
    add(OpenCodePaletteAction("service.restart", "Restart service", "System", "restart"))
    add(OpenCodePaletteAction("location.reload", "Reload configuration", "System", "reload"))
    add(OpenCodePaletteAction("opencode.debug", "View debug info", "System", "debug"))
    add(OpenCodePaletteAction("theme.switch", "Switch theme", "System", "themes"))
    add(OpenCodePaletteAction("help.show", "Help", "System", "help"))
    add(OpenCodePaletteAction("docs.open", "Open docs", "System"))
    add(OpenCodePaletteAction("app.exit", "Exit the app", "System", "exit"))
}

/** Slash commands that open an app section instead of being sent to the engine. */
private data class ClientSlashAction(
    val triggers: List<String>,
    val title: String,
    val actionId: String,
)

private val ClientSlashActions = listOf(
    ClientSlashAction(listOf("model", "models"), "Switch model", "model.list"),
    ClientSlashAction(listOf("agent", "agents"), "Switch agent", "agent.list"),
    ClientSlashAction(listOf("usage"), "View usage", "usage.show"),
    ClientSlashAction(listOf("connect", "login", "auth"), "Connect an integration", "provider.connect"),
    ClientSlashAction(listOf("reload"), "Reload configuration", "location.reload"),
    ClientSlashAction(listOf("restart"), "Restart service", "service.restart"),
    ClientSlashAction(listOf("sessions", "resume", "continue"), "Switch session", "session.list"),
    ClientSlashAction(listOf("new"), "New session", "session.new"),
    ClientSlashAction(listOf("clear"), "Clear session", "session.clear"),
    ClientSlashAction(listOf("open", "projects", "project"), "Open session or project", "open.menu"),
    ClientSlashAction(listOf("settings"), "Open settings", "opencode.settings"),
    ClientSlashAction(listOf("status"), "View status", "opencode.status"),
    ClientSlashAction(listOf("themes", "theme"), "Switch theme", "theme.switch"),
    ClientSlashAction(listOf("variants", "variant", "thinking", "effort"), "Switch model variant", "variant.list"),
    ClientSlashAction(listOf("help"), "Help", "help.show"),
    ClientSlashAction(listOf("debug"), "View debug info", "opencode.debug"),
    ClientSlashAction(listOf("exit", "quit", "q"), "Exit the app", "app.exit"),
)

private data class SlashSuggestion(
    val trigger: String,
    val aliases: List<String> = emptyList(),
    val title: String,
    val description: String = "",
    val actionId: String? = null,
) {
    fun matches(query: String): Boolean {
        if (query.isBlank()) return true
        return (listOf(trigger) + aliases).any { it.contains(query, ignoreCase = true) } ||
            title.contains(query, ignoreCase = true)
    }
}

private val FallbackOpenCodeCommands = listOf(
    OpenCodeCommand("init", "Create or update AGENTS.md"),
    OpenCodeCommand("compact", "Compact the current session"),
    OpenCodeCommand("share", "Share this session"),
    OpenCodeCommand("undo", "Undo the last change"),
    OpenCodeCommand("redo", "Redo the last undone change"),
    OpenCodeCommand("review", "Review the current changes"),
)

/** Mirrors OpenCode's "/" menu: app actions first, then the engine's own commands. */
private fun buildSlashSuggestions(serverCommands: List<OpenCodeCommand>): List<SlashSuggestion> {
    val result = mutableListOf<SlashSuggestion>()
    val seen = mutableSetOf<String>()
    ClientSlashActions.forEach { action ->
        val primary = action.triggers.first()
        action.triggers.forEach { seen.add(it) }
        result.add(
            SlashSuggestion(
                trigger = primary,
                aliases = action.triggers.drop(1),
                title = action.title,
                actionId = action.actionId,
            )
        )
    }
    (serverCommands.ifEmpty { FallbackOpenCodeCommands }).forEach { command ->
        if (seen.add(command.name)) {
            result.add(
                SlashSuggestion(
                    trigger = command.name,
                    title = command.description.ifBlank { "Run /${command.name}" },
                    description = command.description,
                )
            )
        }
    }
    return result
}

private fun clientSlashActionFor(name: String): ClientSlashAction? =
    ClientSlashActions.firstOrNull { action -> action.triggers.any { it.equals(name, ignoreCase = true) } }

/** Returns (name, arguments) for "/name args", or null when the text is not a slash command. */
private fun parseSlashInput(text: String): Pair<String, String>? {
    val trimmed = text.trim()
    if (!trimmed.startsWith("/") || trimmed.contains('\n')) return null
    val body = trimmed.removePrefix("/")
    val separator = body.indexOfFirst { it.isWhitespace() }
    val name = if (separator == -1) body else body.substring(0, separator)
    if (name.isBlank()) return null
    val args = if (separator == -1) "" else body.substring(separator + 1).trim()
    return name to args
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OneCoreChatScreen(
    vault: VaultRepository,
    bridge: BridgeProcessManager,
    moduleManager: ModuleManager,
    historyRepo: ChatHistoryRepository? = null,
    admobNativeUnitId: String = "",
    admobBannerUnitId: String = "",
    orchestrator: OneCoreOrchestrator = remember(bridge) { OneCoreOrchestrator(bridge) },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val resolvedHistoryRepo = historyRepo ?: remember(context) { ChatHistoryRepository(context.applicationContext) }
    val manifest by vault.manifest.collectAsState()
    val moduleInfos by moduleManager.modules.collectAsState()
    val savedSessions by resolvedHistoryRepo.sessions.collectAsState()
    var activeAgent by remember { mutableStateOf(AgentKind.OPENCODE) }
    var selectedModel by remember { mutableStateOf<ModelOption?>(null) }
    var reasoningLevel by remember { mutableStateOf("Auto") }
    var agentMode by remember { mutableStateOf("build") }
    var availableModels by remember { mutableStateOf<List<ModelOption>>(emptyList()) }
    var availableIntegrations by remember { mutableStateOf<List<OpenCodeIntegration>>(emptyList()) }
    var modelsLoading by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showControlMenu by remember { mutableStateOf(false) }
    var controlCommands by remember { mutableStateOf<List<OpenCodeCommand>>(emptyList()) }
    var controlCommandsLoading by remember { mutableStateOf(false) }
    var currentSessionId by remember { mutableStateOf(resolvedHistoryRepo.newSessionId()) }
    var input by remember { mutableStateOf(TextFieldValue("")) }
    val composerFocus = remember { FocusRequester() }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val liveSteps = remember { mutableStateListOf<AgentStep>() }
    var isRunning by remember { mutableStateOf(false) }
    var streamingText by remember { mutableStateOf("") }
    var displayedStreamText by remember { mutableStateOf("") }
    var runError by remember { mutableStateOf<String?>(null) }
    var retryPrompt by remember { mutableStateOf<String?>(null) }
    var imageGenProgress by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var activeRunJob by remember { mutableStateOf<Job?>(null) }
    var activeRemoteSessionId by remember { mutableStateOf<String?>(null) }
    var chatRemoteSessionId by remember { mutableStateOf<String?>(null) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }
    val attachedFiles = remember { mutableStateListOf<AttachedUpload>() }
    val queuedPrompts = remember { mutableStateListOf<Triple<String, String, String?>>() }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var showSettingsSheet by remember { mutableStateOf(false) }
    var settingsInitialCategory by remember { mutableStateOf<String?>(null) }
    var sessionMenuId by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<ChatSessionSummary?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var contextUsage by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var showContextDialog by remember { mutableStateOf(false) }
    var showSetupSheet by remember { mutableStateOf(false) }
    var showObscuraSheet by remember { mutableStateOf(false) }
    var showGitHubSignIn by remember { mutableStateOf(false) }
    var pendingTokenRequest by remember { mutableStateOf<TokenRequestPayload?>(null) }
    val customAgentManager = remember(bridge) { CustomAgentManager(bridge) }
    var customAgents by remember { mutableStateOf(customAgentManager.loadAgents()) }
    var activeCustomAgent by remember { mutableStateOf<CustomAgentProfile?>(null) }

    val uiPrefs = remember(context) { context.getSharedPreferences("onecore_ui", android.content.Context.MODE_PRIVATE) }
    var chatFontScale by remember { mutableFloatStateOf(uiPrefs.getFloat("font_scale", 1.0f)) }
    var themeMode by remember { mutableStateOf(uiPrefs.getString("theme_mode", "default") ?: "default") }
    var selectedVoiceName by remember { mutableStateOf(uiPrefs.getString("tts_voice_name", "") ?: "") }
    var speechRate by remember { mutableFloatStateOf(uiPrefs.getFloat("tts_speech_rate", 0.90f)) }
    var voiceAutoSend by remember { mutableStateOf(uiPrefs.getBoolean("voice_auto_send", false)) }
    var pendingVoiceSend by remember { mutableStateOf(false) }
    val agentTabSnapshots = remember {
        mutableMapOf<String, Pair<Pair<String, String?>, Pair<List<ChatMessage>, ModelOption?>>>()
    }
    DisposableEffect(context) {
        val voiceCmdReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val cmd = intent?.getStringExtra(DynamicIslandPrefs.EXTRA_COMMAND)?.trim().orEmpty()
                if (cmd.isNotEmpty()) {
                    input = TextFieldValue(cmd)
                    pendingVoiceSend = true
                }
            }
        }
        val filter = IntentFilter(DynamicIslandPrefs.ACTION_VOICE_AGENT_COMMAND)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(voiceCmdReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(voiceCmdReceiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(voiceCmdReceiver) } }
    }
    var agentAccessMode by remember { mutableStateOf(uiPrefs.getString("agent_access_mode", "full") ?: "full") }
    var pendingActionPopup by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
    var pendingQuestion by remember { mutableStateOf<PendingQuestion?>(null) }
    var questionSending by remember { mutableStateOf(false) }
    var questionError by remember { mutableStateOf<String?>(null) }
    var pendingTokenRemoval by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingAppUpdate by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var cachedUpdateApk by remember { mutableStateOf<File?>(null) }
    var updateDownloadPct by remember { mutableStateOf<Int?>(null) }
    var freeBuffInstalling by remember { mutableStateOf(false) }
    var freeBuffStatus by remember { mutableStateOf<String?>(null) }
    var isOnline by remember { mutableStateOf(true) }

    DisposableEffect(context) {
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        fun refreshOnline() {
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            isOnline = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
        refreshOnline()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { isOnline = true }
            override fun onLost(network: Network) { refreshOnline() }
        }
        runCatching {
            cm?.registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                cb,
            )
        }
        onDispose {
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
    }

    // Self-heal the local bridge whenever the device comes back online.
    LaunchedEffect(isOnline) {
        if (isOnline) {
            runCatching { bridge.ensureStarted() }
            bridge.warmOpenCodeAsync()
        }
    }

    LaunchedEffect(Unit) {
        val rel = OneCoreAppUpdater.checkForUpdate(context)
        if (rel != null) {
            val cached = withContext(Dispatchers.IO) { OneCoreAppUpdater.getCachedApk(context, rel) }
            pendingAppUpdate = rel
            cachedUpdateApk = cached
            val dismissedAt = uiPrefs.getLong("dismissed_update_at", 0L)
            if (rel.publishedAtMs > dismissedAt || cached != null) {
                showUpdateDialog = true
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val currentScope = rememberCoroutineScope()
    DisposableEffect(lifecycleOwner, pendingAppUpdate?.publishedAtMs) {
        val observer = LifecycleEventObserver { _, event ->
            val rel = pendingAppUpdate
            if (event == Lifecycle.Event.ON_RESUME && rel != null) {
                currentScope.launch {
                    val installedAt = withContext(Dispatchers.IO) {
                        OneCoreAppUpdater.getInstalledUpdateTimeMs(context)
                    }
                    if (rel.publishedAtMs <= installedAt + 60_000L) {
                        pendingAppUpdate = null
                        cachedUpdateApk = null
                        showUpdateDialog = false
                    } else {
                        cachedUpdateApk = withContext(Dispatchers.IO) {
                            OneCoreAppUpdater.getCachedApk(context, rel)
                        }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun restoreOpenCodeModel(): ModelOption? {
        val savedPid = uiPrefs.getString("sel_model_provider", null) ?: return null
        if (savedPid.startsWith("custom:")) return null
        val savedId = uiPrefs.getString("sel_model_id", null) ?: return null
        val savedName = uiPrefs.getString("sel_model_name", null) ?: savedId
        return ModelOption(
            providerId = savedPid,
            modelId = savedId,
            displayName = savedName,
            isFree = uiPrefs.getBoolean("sel_model_free", true),
            supportsReasoning = uiPrefs.getBoolean("sel_model_reason", false),
        )
    }

    LaunchedEffect(Unit) {
        selectedModel = restoreOpenCodeModel()
        reasoningLevel = uiPrefs.getString("reasoning_level", "Auto") ?: "Auto"
        agentMode = uiPrefs.getString("agent_mode", "build") ?: "build"

        val dismissed = uiPrefs.getBoolean("setup_dismissed", false)
        val hasCore = moduleManager.isInstalled(ManagedModuleId.LINUX_ENV) && moduleManager.isInstalled(ManagedModuleId.OPENCODE)
        if (!dismissed && !hasCore) {
            settingsInitialCategory = "modules"
            showSettingsSheet = true
        }
    }

    LaunchedEffect(Unit) {
        if (moduleManager.isInstalled(ManagedModuleId.OPENCODE)) {
            BridgeCatalog.warmUpOpenCode(bridge)
            val m = BridgeCatalog.fetchOpenCodeModels(bridge)
            if (m.isNotEmpty()) {
                availableModels = m
                selectedModel?.let { current ->
                    val fresh = m.firstOrNull { it.providerId == current.providerId && it.modelId == current.modelId }
                    if (fresh != null) {
                        selectedModel = fresh
                    }
                }
            }
            val integ = BridgeCatalog.fetchOpenCodeIntegrations(bridge)
            if (integ.isNotEmpty()) availableIntegrations = integ
        }
    }

    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current

    fun importSelectedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val uploadDir = File(bridge.workspaceDir, "uploads").apply { mkdirs() }
            uris.forEach { uri ->
                runCatching {
                    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                    var displayName = "file_${System.currentTimeMillis()}"
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) displayName = c.getString(idx) ?: displayName
                        }
                    }
                    val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val dest = File(uploadDir, safeName)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    withContext(Dispatchers.Main) {
                        if (attachedFiles.none { it.localPath == dest.absolutePath }) {
                            attachedFiles.add(AttachedUpload(name = displayName, localPath = dest.absolutePath, mimeType = mime))
                        }
                    }
                }
            }
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> importSelectedUris(uris) }

    val galleryPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris -> importSelectedUris(uris) }

    var isVoiceListening by remember { mutableStateOf(false) }
    var voiceRms by remember { mutableFloatStateOf(0f) }
    var voiceBaseText by remember { mutableStateOf("") }

    val speechRecognizer = remember(context) {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
        } else null
    }

    DisposableEffect(speechRecognizer) {
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                voiceRms = ((rmsdB + 2f) / 10f).coerceIn(0.05f, 1f)
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                isVoiceListening = false
                voiceRms = 0f
            }
            override fun onError(error: Int) {
                isVoiceListening = false
                voiceRms = 0f
            }
            override fun onResults(results: Bundle?) {
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                if (!spoken.isNullOrBlank()) {
                    val merged = if (voiceBaseText.isBlank()) spoken else "${voiceBaseText.trimEnd()} $spoken"
                    input = TextFieldValue(text = merged, selection = TextRange(merged.length))
                    if (voiceAutoSend) {
                        pendingVoiceSend = true
                    }
                }
                isVoiceListening = false
                voiceRms = 0f
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                if (!partial.isNullOrBlank()) {
                    val merged = if (voiceBaseText.isBlank()) partial else "${voiceBaseText.trimEnd()} $partial"
                    input = TextFieldValue(text = merged, selection = TextRange(merged.length))
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        onDispose {
            runCatching { speechRecognizer?.destroy() }
        }
    }

    fun startInlineListening() {
        val sr = speechRecognizer ?: return
        voiceBaseText = input.text
        val langTag = java.util.Locale.getDefault().toLanguageTag().ifBlank { "en-IN" }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
        }
        isVoiceListening = true
        voiceRms = 0.25f
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        runCatching { sr.startListening(intent) }.onFailure {
            isVoiceListening = false
            voiceRms = 0f
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startInlineListening()
    }

    fun launchVoiceInput() {
        if (isVoiceListening) {
            runCatching { speechRecognizer?.stopListening() }
            isVoiceListening = false
            voiceRms = 0f
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startInlineListening()
        } else {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    var speakingMessageId by remember { mutableStateOf<String?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var enInVoices by remember { mutableStateOf<List<String>>(emptyList()) }
    var hiInVoices by remember { mutableStateOf<List<String>>(emptyList()) }
    val tts = remember(context) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = java.util.Locale("en", "IN")
                val all = runCatching { engine?.voices?.toList().orEmpty() }.getOrDefault(emptyList())
                enInVoices = all
                    .filter { it.locale.language == "en" && it.locale.country == "IN" && !it.isNetworkConnectionRequired }
                    .ifEmpty { all.filter { it.locale.language == "en" && it.locale.country == "IN" } }
                    .sortedBy { it.name }
                    .map { it.name }
                hiInVoices = all
                    .filter { it.locale.language == "hi" && it.locale.country == "IN" && !it.isNetworkConnectionRequired }
                    .ifEmpty { all.filter { it.locale.language == "hi" && it.locale.country == "IN" } }
                    .sortedBy { it.name }
                    .map { it.name }
                engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (speakingMessageId == utteranceId) speakingMessageId = null
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (speakingMessageId == utteranceId) speakingMessageId = null
                    }
                })
                ttsReady = true
            }
        }
        engine
    }

    DisposableEffect(tts) {
        onDispose {
            runCatching { tts.stop(); tts.shutdown() }
        }
    }

    fun toggleSpeak(messageId: String, rawText: String, previewVoiceName: String? = null) {
        if (previewVoiceName == null && speakingMessageId == messageId) {
            tts.stop()
            speakingMessageId = null
            return
        }
        if (!ttsReady) return
        val clean = rawText
            .replace(Regex("```[\\s\\S]*?```"), " code snippet ")
            .replace("`", "")
            .replace("**", "")
            .replace("#", "")
            .trim()
        if (clean.isBlank()) return
        speakingMessageId = messageId

        val targetName = previewVoiceName ?: selectedVoiceName
        val allVoices = runCatching { tts.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        val exactVoice = targetName.takeIf { it.isNotBlank() }?.let { n -> allVoices.firstOrNull { it.name == n } }
        if (exactVoice != null) {
            runCatching {
                tts.language = exactVoice.locale
                tts.voice = exactVoice
            }
        } else {
            val hasHindi = Regex("[\\u0900-\\u097F]").containsMatchIn(clean)
            val fallbackLocale = if (hasHindi) java.util.Locale("hi", "IN") else java.util.Locale("en", "IN")
            runCatching { tts.language = fallbackLocale }
            val fallbackName = if (hasHindi) hiInVoices.firstOrNull() else enInVoices.firstOrNull()
            fallbackName?.let { fn -> allVoices.firstOrNull { it.name == fn } }?.let { fv ->
                runCatching { tts.voice = fv }
            }
        }
        tts.setSpeechRate(speechRate)
        tts.setPitch(1.0f)
        tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, messageId)
    }

    fun loadModels(forAgent: AgentKind = activeAgent) {
        modelsLoading = true
        scope.launch {
            when {
                activeCustomAgent != null -> {}
                forAgent == AgentKind.CODEX -> {
                    availableModels = fetchCodexModels(context)
                }
                forAgent == AgentKind.ANTIGRAVITY -> {
                    availableModels = fetchAgyModels(context)
                }
                else -> {
                    val m = BridgeCatalog.fetchOpenCodeModels(bridge)
                    if (m.isNotEmpty()) {
                        availableModels = m
                        selectedModel?.let { current ->
                            val fresh = m.firstOrNull { it.providerId == current.providerId && it.modelId == current.modelId }
                            if (fresh != null) {
                                selectedModel = fresh
                            }
                        }
                    }
                    val integ = BridgeCatalog.fetchOpenCodeIntegrations(bridge)
                    if (integ.isNotEmpty()) availableIntegrations = integ
                }
            }
            modelsLoading = false
        }
    }

    fun switchAgent(kind: AgentKind, custom: CustomAgentProfile?) {
        val currentKey = activeCustomAgent?.id ?: activeAgent.id
        val targetKey = custom?.id ?: kind.id
        if (currentKey == targetKey && activeAgent == kind) return

        // Non-destructive switch: snapshot current agent's session without killing background runs.
        val snapSessionId = currentSessionId
        val snapAgent = activeAgent
        val snapMessages = messages.toList()
        val snapRemoteId = chatRemoteSessionId
        agentTabSnapshots[currentKey] = (snapSessionId to snapRemoteId) to (snapMessages to selectedModel)
        if (snapMessages.isNotEmpty()) {
            scope.launch {
                runCatching {
                    resolvedHistoryRepo.saveSession(snapSessionId, snapAgent, snapMessages, snapRemoteId)
                }
            }
        }

        streamingText = ""
        displayedStreamText = ""
        imageGenProgress = null
        liveSteps.clear()

        activeCustomAgent = custom
        activeAgent = kind

        val restored = agentTabSnapshots[targetKey]
        messages.clear()
        if (restored != null) {
            currentSessionId = restored.first.first
            chatRemoteSessionId = restored.first.second
            messages.addAll(restored.second.first)
            selectedModel = restored.second.second
        } else {
            currentSessionId = resolvedHistoryRepo.newSessionId()
            chatRemoteSessionId = null
            selectedModel = runCatching {
                if (custom != null) {
                    val m = custom.defaultModel.ifBlank { custom.models.firstOrNull().orEmpty() }
                    if (m.isNotBlank()) ModelOption("custom:${custom.id}", m, m, isFree = true, supportsReasoning = false) else null
                } else {
                    restoreOpenCodeModel()
                }
            }.getOrNull()
        }
        if (custom == null && availableModels.isEmpty()) {
            runCatching { loadModels() }
        }
    }

    LaunchedEffect(isRunning, drawerState.isOpen, showSettingsSheet) {
        if (!isRunning) {
            customAgents = customAgentManager.loadAgents()
        }
    }

    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(imeBottomPx) {
        // Keyboard opening shrinks the list viewport. Force the newest content above the IME,
        // even if a scroll was in progress, so the reply never sits under the keyboard.
        if (imeBottomPx > 0) {
            val total = listState.layoutInfo.totalItemsCount
            if (total > 0) listState.scrollToItem(total - 1, 100_000)
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty() && !listState.isScrollInProgress) {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            val nearBottom = total <= 2 || lastVisible >= (total - 3).coerceAtLeast(0)
            val userJustSent = messages.lastOrNull()?.isUser == true
            if (total > 0 && (nearBottom || userJustSent)) {
                listState.animateScrollToItem(total - 1, 100_000)
            }
        }
    }

    LaunchedEffect(messages.size, displayedStreamText.length / 8, liveSteps.size, isRunning) {
        if (!isRunning) return@LaunchedEffect
        val info = listState.layoutInfo
        val total = info.totalItemsCount
        if (total == 0) return@LaunchedEffect
        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
        // Follow the stream only while the user is at/near the bottom, so manual scroll-up wins.
        if (total <= 2 || lastVisible >= (total - 2).coerceAtLeast(0)) {
            listState.scrollToItem(total - 1, 100_000)
        }
    }

    LaunchedEffect(streamingText, isRunning) {
        if (!isRunning || streamingText.isEmpty()) {
            displayedStreamText = ""
            return@LaunchedEffect
        }
        if (displayedStreamText.length > streamingText.length || !streamingText.startsWith(displayedStreamText)) {
            displayedStreamText = streamingText
            return@LaunchedEffect
        }
        while (displayedStreamText.length < streamingText.length) {
            val remaining = streamingText.length - displayedStreamText.length
            val step = (remaining / 4).coerceIn(2, 14)
            displayedStreamText = streamingText.take(displayedStreamText.length + step)
            delay(14L)
        }
    }

    fun startNewChat() {
        activeRunJob?.cancel()
        activeRunJob = null
        activeRemoteSessionId = null
        chatRemoteSessionId = null
        isRunning = false
        streamingText = ""
        editingIndex = null
        messages.clear()
        liveSteps.clear()
        queuedPrompts.clear()
        pendingQuestion = null
        questionSending = false
        questionError = null
        runError = null
        retryPrompt = null
        currentSessionId = resolvedHistoryRepo.newSessionId()
    }

    fun openSavedSession(session: ChatSessionSummary) {
        scope.launch {
            val loaded = resolvedHistoryRepo.loadMessages(session.id)
            messages.clear()
            messages.addAll(loaded)
            liveSteps.clear()
            streamingText = ""
            displayedStreamText = ""
            pendingQuestion = null
            questionSending = false
            questionError = null
            currentSessionId = session.id
            chatRemoteSessionId = session.remoteSessionId
            activeRemoteSessionId = null
            activeAgent = session.agent
            activeCustomAgent = if (session.customAgentId != null) {
                customAgents.firstOrNull { it.id == session.customAgentId }
            } else {
                null
            }
        }
    }

    fun stopCurrentGeneration() {
        queuedPrompts.clear()
        activeRunJob?.cancel()
        activeRunJob = null
        orchestrator.abortSession(activeRemoteSessionId)
        activeRemoteSessionId = null
        if (streamingText.isNotBlank()) {
            messages.add(ChatMessage(isUser = false, agent = activeAgent, text = streamingText))
            val sid = currentSessionId
            scope.launch { resolvedHistoryRepo.saveSession(sid, activeAgent, messages.toList()) }
        }
        streamingText = ""
        liveSteps.clear()
        pendingQuestion = null
        questionSending = false
        questionError = null
        isRunning = false
    }

    fun dispatchPrompt(
        promptToAgent: String,
        displayPrompt: String = promptToAgent,
        userImagePath: String? = null,
        bypassLimitedCheck: Boolean = false,
        alreadyAddedToChat: Boolean = false,
        commandName: String? = null,
        commandText: String = "",
    ) {
        if (promptToAgent.isEmpty()) return
        if (!bypassLimitedCheck && agentAccessMode == "limited") {
            val lower = promptToAgent.lowercase()
            val needsConfirm = listOf("/sdcard", "/data", "rm ", "delete ", "install ", "git push", "bash ", "shell ").any { lower.contains(it) }
            if (needsConfirm) {
                pendingActionPopup = Triple(promptToAgent, displayPrompt, userImagePath)
                return
            }
        }
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        runError = null
        retryPrompt = null
        if (isRunning && !alreadyAddedToChat) {
            // AntiGem-style steering: a message typed mid-run goes straight into the live OpenCode
            // session (delivered before the next model call) instead of waiting in a local queue.
            val steerSession = activeRemoteSessionId ?: chatRemoteSessionId
            if (activeAgent == AgentKind.OPENCODE && activeCustomAgent == null && !steerSession.isNullOrBlank()) {
                scope.launch {
                    val sent = orchestrator.steer(steerSession, promptToAgent)
                    if (sent.isSuccess) {
                        messages.add(ChatMessage(isUser = true, agent = activeAgent, text = displayPrompt, imagePath = userImagePath))
                    } else {
                        // Keep the message instead of losing it when the live run cannot take it.
                        queuedPrompts.add(Triple(promptToAgent, displayPrompt, userImagePath))
                    }
                }
                return
            }
            queuedPrompts.add(Triple(promptToAgent, displayPrompt, userImagePath))
            return
        }
        val editIdx = editingIndex
        if (editIdx != null && editIdx in messages.indices) {
            while (messages.size > editIdx) {
                messages.removeAt(messages.lastIndex)
            }
            editingIndex = null
        }
        if (!alreadyAddedToChat) {
            messages.add(ChatMessage(isUser = true, agent = activeAgent, text = displayPrompt, imagePath = userImagePath))
        }
        liveSteps.clear()
        streamingText = ""
        activeRemoteSessionId = null
        isRunning = true
        val sessionIdForRun = currentSessionId
        activeRunJob = scope.launch {
            OneCoreAgentService.start(context, "${selectedModel?.displayName ?: "OpenCode"} · ${agentMode.replaceFirstChar { it.uppercase() }}")
            try {
                resolvedHistoryRepo.saveSession(sessionIdForRun, activeAgent, messages.toList(), customAgentId = activeCustomAgent?.id)
                val recalled = resolvedHistoryRepo.findRelevantSnippets(promptToAgent, excludeSessionId = sessionIdForRun)
                val effectivePrompt = if (recalled.isNotEmpty()) {
                    "[Background memory from past chats:\n${recalled.joinToString("\n")}\n]\n\n$promptToAgent"
                } else {
                    promptToAgent
                }
                val activeFlow = if (activeCustomAgent != null) {
                    customAgentManager.runPrompt(activeCustomAgent!!, effectivePrompt, selectedModel, agentMode) { vault.getToken(it) }
                } else {
                    orchestrator.dispatch(activeAgent, effectivePrompt, manifest, selectedModel, reasoningLevel, agentMode, chatRemoteSessionId, commandName = commandName, commandText = commandText) { vault.getToken(it) }
                }
                try {
                activeFlow.collect { event ->
                    when (event) {
                        is OrchestratorEvent.SessionStarted -> {
                            activeRemoteSessionId = event.sessionId
                            chatRemoteSessionId = event.sessionId
                        }
                        is OrchestratorEvent.StepUpdate -> {
                            val idx = liveSteps.indexOfFirst { it.id == event.step.id }
                            if (idx >= 0) liveSteps[idx] = event.step else liveSteps.add(event.step)
                        }
                        is OrchestratorEvent.ContentDelta -> {
                            // A run can produce several assistant blocks. The orchestrator normally sends the
                            // full accumulated text, but if it sends a fresh block, keep the earlier text too —
                            // otherwise the previous answer vanishes as soon as a new message arrives.
                            val incoming = event.text.trim()
                            val current = streamingText.trim()
                            if (incoming.isNotBlank()) {
                                streamingText = when {
                                    current.isBlank() -> incoming
                                    incoming.startsWith(current) -> incoming
                                    current.startsWith(incoming) -> current
                                    incoming.endsWith(current) -> incoming
                                    current.endsWith(incoming) -> current
                                    else -> "$current\n\n$incoming"
                                }
                            }
                        }
                        is OrchestratorEvent.ImageProgress -> {
                            imageGenProgress = event.percent to event.status
                        }
                        is OrchestratorEvent.NeedsToken -> {
                            pendingTokenRequest = TokenRequestPayload(
                                requestId = "${event.provider}-${System.currentTimeMillis()}",
                                provider = event.provider,
                                accountLabel = "default",
                                reason = event.reason,
                                scopes = listOf("api"),
                            )
                        }
                        is OrchestratorEvent.QuestionAsked -> {
                            pendingQuestion = event.question
                            questionSending = false
                            questionError = null
                        }
                        is OrchestratorEvent.QuestionClosed -> {
                            if (event.formId.isBlank() || pendingQuestion?.formId == event.formId) {
                                pendingQuestion = null
                            }
                            questionSending = false
                        }
                        is OrchestratorEvent.Completed -> {
                            pendingQuestion = null
                            questionSending = false
                            liveSteps.clear()
                            val streamed = streamingText.trim()
                            streamingText = ""
                            imageGenProgress = null
                            activeRemoteSessionId = null
                            // Never drop text that was already on screen if the final message arrives empty.
                            val finalMessage = if (event.finalMessage.text.isBlank() && streamed.isNotBlank()) {
                                event.finalMessage.copy(text = streamed)
                            } else {
                                event.finalMessage
                            }
                            messages.add(finalMessage)
                            resolvedHistoryRepo.saveSession(sessionIdForRun, activeAgent, messages.toList(), customAgentId = activeCustomAgent?.id)
                            isRunning = false
                        }
                    }
                }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    // Keep whatever the model already streamed instead of dropping it on a broken stream.
                    val partial = streamingText.trim()
                    if (partial.isNotBlank()) {
                        messages.add(ChatMessage(isUser = false, agent = activeAgent, text = partial))
                        resolvedHistoryRepo.saveSession(sessionIdForRun, activeAgent, messages.toList(), customAgentId = activeCustomAgent?.id)
                    }
                    streamingText = ""
                    retryPrompt = promptToAgent
                    runError = t.message?.takeIf { it.isNotBlank() }
                        ?: "The connection dropped before the reply finished. Tap Retry to send it again."
                }
            } finally {
                OneCoreAgentService.start(context, "OpenCode Workspace active")
                liveSteps.clear()
                isRunning = false
                imageGenProgress = null
                activeRemoteSessionId = null
                if (queuedPrompts.isNotEmpty()) {
                    val next = queuedPrompts.removeAt(0)
                    dispatchPrompt(next.first, next.second, next.third, bypassLimitedCheck = true, alreadyAddedToChat = false)
                }
            }
        }
    }

    fun showToast(message: String) {
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun openSettings(category: String? = null) {
        settingsInitialCategory = category
        showSettingsSheet = true
    }

    /**
     * Runs one item of OpenCode's Ctrl+P command palette (mirrored in the Menu sheet and the
     * "/" suggestions) using this app's own screens.
     */
    fun handlePaletteAction(actionId: String) {
        showControlMenu = false
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when (actionId) {
            "session.list", "open.menu" -> {
                focusManager.clearFocus()
                keyboardController?.hide()
                scope.launch { drawerState.open() }
            }
            "session.new", "session.clear" -> startNewChat()
            "model.list" -> {
                showModelSheet = true
                if (activeCustomAgent == null) loadModels(activeAgent)
            }
            "agent.list" -> {
                val selectable = AgentKind.entries.filter { it != AgentKind.CUSTOM }
                val current = selectable.indexOf(activeAgent).coerceAtLeast(0)
                if (selectable.isNotEmpty()) {
                    val next = selectable[(current + 1) % selectable.size]
                    switchAgent(next, null)
                }
            }
            "usage.show" -> {
                val sid = chatRemoteSessionId
                if (sid.isNullOrBlank()) {
                    showToast("Send a message first to start a session")
                } else {
                    scope.launch {
                        val usage = runCatching { orchestrator.sessionUsage(sid) }.getOrNull()
                        if (usage == null) {
                            showToast("Usage is not available yet")
                        } else {
                            showToast("Context ${usage.first} / ${usage.second} tokens")
                        }
                    }
                }
            }
            "mcp.list" -> openSettings("mcp")
            "variant.cycle" -> {
                val options = when {
                    selectedModel?.variants?.isNotEmpty() == true -> listOf("Auto") + selectedModel!!.variants
                    selectedModel?.supportsReasoning == true -> listOf("Auto", "Low", "Medium", "High")
                    else -> emptyList()
                }
                if (options.isEmpty()) {
                    showToast("This model has no variants")
                } else {
                    val idx = options.indexOf(reasoningLevel).coerceAtLeast(0)
                    reasoningLevel = options[(idx + 1) % options.size]
                    uiPrefs.edit().putString("reasoning_level", reasoningLevel).apply()
                    showToast("Variant: $reasoningLevel")
                }
            }
            "variant.list" -> {
                showModelSheet = true
                if (activeCustomAgent == null) loadModels(activeAgent)
            }
            "provider.connect" -> openSettings("accounts")
            "opencode.settings" -> openSettings()
            "opencode.status" -> showToast(
                if (isOnline) "OpenCode bridge: online" else "OpenCode bridge: offline"
            )
            "opencode.update" -> scope.launch {
                val rel = OneCoreAppUpdater.checkForUpdate(context)
                if (rel != null) {
                    val cached = withContext(Dispatchers.IO) { OneCoreAppUpdater.getCachedApk(context, rel) }
                    pendingAppUpdate = rel
                    cachedUpdateApk = cached
                    showUpdateDialog = true
                } else {
                    showToast("TunTun is up to date")
                }
            }
            "server.pair" -> openSettings("sync")
            "service.restart", "location.reload" -> {
                bridge.restartOpenCodeAsync()
                showToast("Restarting OpenCode bridge...")
            }
            "opencode.debug" -> openSettings("permissions")
            "theme.switch" -> openSettings()
            "help.show", "docs.open" -> {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://opencode.ai/docs"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
            "app.exit" -> (context as? android.app.Activity)?.finish()
            else -> showToast("Coming soon")
        }
    }

    fun sendCurrentMessage() {
        val rawText = input.text.trim()
        if (rawText.isEmpty() && attachedFiles.isEmpty()) return
        if (attachedFiles.isEmpty()) {
            // Typing a client command like "/models" opens the matching screen, like OpenCode.
            val parsed = parseSlashInput(rawText)
            val client = parsed?.let { clientSlashActionFor(it.first) }
            if (client != null) {
                input = TextFieldValue("")
                handlePaletteAction(client.actionId)
                return
            }
        }
        var engineCommand: Pair<String, String>? = null
        if (attachedFiles.isEmpty() && !isRunning && activeAgent == AgentKind.OPENCODE && activeCustomAgent == null) {
            // Known engine commands such as "/init" run through OpenCode's command endpoint.
            val parsed = parseSlashInput(rawText)
            if (parsed != null && clientSlashActionFor(parsed.first) == null) {
                val known = controlCommands.any { it.name.equals(parsed.first, ignoreCase = true) } ||
                    FallbackOpenCodeCommands.any { it.name.equals(parsed.first, ignoreCase = true) }
                if (known) engineCommand = parsed
            }
        }
        val files = attachedFiles.toList()
        attachedFiles.clear()
        input = TextFieldValue("")
        val fullPrompt = if (files.isEmpty()) {
            rawText
        } else {
            val header = files.joinToString("\n") { "[Attached ${it.mimeType}: ${it.localPath}]" }
            if (rawText.isEmpty()) "Analyze the attached files:\n$header" else "$header\n\n$rawText"
        }
        val firstImage = files.firstOrNull { isImageUpload(it) }?.localPath
        val nonImageFiles = files.filterNot { isImageUpload(it) }
        val displayPrompt = when {
            files.isEmpty() -> rawText
            firstImage != null && nonImageFiles.isEmpty() -> rawText
            else -> {
                val shortNames = nonImageFiles.ifEmpty { files }.joinToString(", ") { truncateFileName(it.name) }
                if (rawText.isEmpty()) "Attached: $shortNames" else "Attached: $shortNames\n$rawText"
            }
        }
        dispatchPrompt(
            fullPrompt,
            displayPrompt,
            firstImage,
            commandName = engineCommand?.first,
            commandText = engineCommand?.second ?: "",
        )
    }

    LaunchedEffect(pendingVoiceSend) {
        if (pendingVoiceSend) {
            pendingVoiceSend = false
            sendCurrentMessage()
        }
    }

    // The command palette comes from the engine, so refresh it whenever the menu opens.
    LaunchedEffect(showControlMenu) {
        if (!showControlMenu) return@LaunchedEffect
        if (activeCustomAgent != null || activeAgent != AgentKind.OPENCODE) {
            controlCommands = emptyList()
            return@LaunchedEffect
        }
        controlCommandsLoading = true
        controlCommands = runCatching { orchestrator.listCommands() }.getOrDefault(emptyList())
        controlCommandsLoading = false
    }

    // "/" at the start of the composer opens the command list, matching OpenCode.
    val slashQuery: String? = input.text.let { text ->
        if (text.startsWith("/") && !text.contains('\n') && text.drop(1).none { it.isWhitespace() }) {
            text.drop(1)
        } else {
            null
        }
    }
    LaunchedEffect(slashQuery) {
        if (slashQuery == null) return@LaunchedEffect
        if (controlCommands.isNotEmpty() || controlCommandsLoading) return@LaunchedEffect
        if (activeCustomAgent != null || activeAgent != AgentKind.OPENCODE) return@LaunchedEffect
        controlCommandsLoading = true
        controlCommands = runCatching { orchestrator.listCommands() }.getOrDefault(emptyList())
        controlCommandsLoading = false
    }
    val slashSuggestions = remember(slashQuery, controlCommands) {
        slashQuery?.let { query ->
            buildSlashSuggestions(controlCommands).filter { it.matches(query) }.take(9)
        } ?: emptyList()
    }

    // Refresh the context meter when a run finishes (or when the remote session changes).
    LaunchedEffect(chatRemoteSessionId, isRunning) {
        val sid = chatRemoteSessionId
        if (sid.isNullOrBlank()) {
            contextUsage = null
        } else if (!isRunning) {
            contextUsage = runCatching { orchestrator.sessionUsage(sid) }.getOrNull()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.widthIn(max = 300.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = OneCoreTokens.Radii.Pill,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            modifier = Modifier.size(40.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "T",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "TunTun",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "AI workspace",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(2.dp))

                    NavigationDrawerItem(
                        label = { Text("New Chat") },
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        selected = false,
                        onClick = {
                            startNewChat()
                            scope.launch { drawerState.close() }
                        },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                    )

                    NavigationDrawerItem(
                        label = { Text("Commands") },
                        icon = { Icon(Icons.Rounded.Terminal, contentDescription = null) },
                        selected = false,
                        onClick = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            scope.launch { drawerState.close() }
                            showControlMenu = true
                            if (activeCustomAgent == null) loadModels(activeAgent)
                        },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "AGENTS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                        AgentKind.entries.filter { it != AgentKind.CUSTOM }.forEach { kind ->
                            NavigationDrawerItem(
                                label = { Text(kind.displayName) },
                                icon = { Icon(Icons.Rounded.Hub, contentDescription = null) },
                                selected = activeCustomAgent == null && kind == activeAgent,
                                onClick = {
                                    switchAgent(kind, null)
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { drawerState.close() }
                                },
                            )
                        }
                        customAgents.forEach { custom ->
                            NavigationDrawerItem(
                                label = { Text(custom.displayName) },
                                icon = { Icon(Icons.Rounded.Hub, contentDescription = null) },
                                selected = activeCustomAgent?.id == custom.id,
                                onClick = {
                                    switchAgent(AgentKind.CUSTOM, custom)
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { drawerState.close() }
                                },
                            )
                        }

                        val filteredSessions = savedSessions.filter { s ->
                            val ca = activeCustomAgent
                            if (ca != null) {
                                s.agent == AgentKind.CUSTOM && s.customAgentId == ca.id
                            } else {
                                s.agent == activeAgent && s.customAgentId == null
                            }
                        }
                        if (filteredSessions.isNotEmpty()) {
                            Text(
                                text = "HISTORY",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                            filteredSessions.forEach { session ->
                                NavigationDrawerItem(
                                    label = {
                                        Text(
                                            text = session.title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    icon = {
                                        Icon(
                                            if (session.pinned) Icons.Rounded.PushPin else Icons.Rounded.ChatBubbleOutline,
                                            contentDescription = null,
                                        )
                                    },
                                    selected = session.id == currentSessionId && messages.isNotEmpty(),
                                    onClick = {
                                        openSavedSession(session)
                                        scope.launch { drawerState.close() }
                                    },
                                    badge = {
                                        Box {
                                            IconButton(
                                                onClick = { sessionMenuId = session.id },
                                                modifier = Modifier.size(28.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.MoreVert,
                                                    contentDescription = "Chat options",
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = sessionMenuId == session.id,
                                                onDismissRequest = { sessionMenuId = null },
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text(if (session.pinned) "Unpin" else "Pin to top") },
                                                    leadingIcon = {
                                                        Icon(
                                                            Icons.Rounded.PushPin,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                    },
                                                    onClick = {
                                                        sessionMenuId = null
                                                        scope.launch { resolvedHistoryRepo.setPinned(session.id, !session.pinned) }
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Rename") },
                                                    leadingIcon = {
                                                        Icon(
                                                            Icons.Rounded.Edit,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                    },
                                                    onClick = {
                                                        sessionMenuId = null
                                                        renameTarget = session
                                                        renameDraft = session.title
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                                    leadingIcon = {
                                                        Icon(
                                                            Icons.Rounded.Close,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.error,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                    },
                                                    onClick = {
                                                        sessionMenuId = null
                                                        scope.launch { resolvedHistoryRepo.deleteSession(session.id) }
                                                    },
                                                )
                                            }
                                        }
                                    },
                                    colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    NavigationDrawerItem(
                        label = { Text("Settings") },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            showSettingsSheet = true
                        },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                    )
                }
            }
        },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                Column {
                    OneCoreTopBar(
                        activeAgent = activeAgent,
                        activeCustomAgent = activeCustomAgent,
                        selectedModel = selectedModel,
                        reasoningLevel = reasoningLevel,
                        agentMode = agentMode,
                        isOnline = isOnline,
                        contextUsage = contextUsage,
                        onContextClick = { showContextDialog = true },
                        onToggleAgentMode = {
                            agentMode = if (agentMode == "build") "plan" else "build"
                            uiPrefs.edit().putString("agent_mode", agentMode).apply()
                        },
                        onOpenMenu = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            scope.launch { drawerState.open() }
                        },
                        onOpenModels = {
                            showModelSheet = true
                            if (activeCustomAgent == null) {
                                loadModels(activeAgent)
                            }
                        },
                        onOpenCustomLogin = {
                            val ca = activeCustomAgent
                            if (ca != null) {
                                if (ca.authCommand.isNotBlank()) {
                                    scope.launch {
                                        android.widget.Toast.makeText(context, "Starting ${ca.displayName} login...", android.widget.Toast.LENGTH_SHORT).show()
                                        val res = customAgentManager.runLogin(ca) { url ->
                                            scope.launch {
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                    )
                                                }
                                            }
                                        }
                                        res.fold(
                                            onSuccess = { msg -> android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show() },
                                            onFailure = { err -> android.widget.Toast.makeText(context, "${ca.displayName} login: ${err.message}", android.widget.Toast.LENGTH_LONG).show() },
                                        )
                                    }
                                } else {
                                    showSettingsSheet = true
                                }
                            }
                        },
                        onNewChat = {
                            startNewChat()
                        },
                    )
                    val topUpdate = pendingAppUpdate
                    if (topUpdate != null) {
                        val readyFile = cachedUpdateApk?.takeIf { it.exists() }
                        Surface(
                            onClick = {
                                if (readyFile != null) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                                        !context.packageManager.canRequestPackageInstalls()
                                    ) {
                                        showUpdateDialog = true
                                    } else {
                                        val error = OneCoreAppUpdater.launchInstall(context, readyFile)
                                        if (error != null) {
                                            showToast(error)
                                        }
                                    }
                                } else {
                                    showUpdateDialog = true
                                }
                            },
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            shape = OneCoreTokens.Radii.Card,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = when {
                                        updateDownloadPct != null -> "Downloading update · ${updateDownloadPct}%"
                                        readyFile != null -> "${topUpdate.title} · Ready to install"
                                        else -> "${topUpdate.title} available"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                Surface(
                                    shape = OneCoreTokens.Radii.Pill,
                                    color = MaterialTheme.colorScheme.primary,
                                ) {
                                    Text(
                                        text = when {
                                            updateDownloadPct != null -> "${updateDownloadPct}%"
                                            readyFile != null -> "Install"
                                            else -> "Update"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            },
            bottomBar = {
                OneCoreComposer(
                        value = input,
                        onValueChange = { newVal ->
                            val deltaLen = newVal.text.length - input.text.length
                            if (deltaLen > 500 || newVal.text.length > 2500) {
                                val uploadsDir = File(bridge.homeDir, "workspace/uploads").apply { mkdirs() }
                                val fname = "pasted_${System.currentTimeMillis()}.txt"
                                val outFile = File(uploadsDir, fname)
                                runCatching { outFile.writeText(newVal.text) }
                                val kb = (newVal.text.length / 1024.0)
                                val sizeLabel = if (kb >= 1.0) String.format("%.1f KB", kb) else "${newVal.text.length} B"
                                attachedFiles.add(
                                    AttachedUpload(
                                        name = "$fname ($sizeLabel)",
                                        mimeType = "text/plain",
                                        localPath = outFile.absolutePath,
                                    )
                                )
                                input = TextFieldValue("")
                            } else {
                                input = newVal
                            }
                        },
                        isRunning = isRunning,
                        isEditing = editingIndex != null,
                        isVoiceListening = isVoiceListening,
                        voiceRms = voiceRms,
                        attachedFiles = attachedFiles.toList(),
                        enabled = input.text.isNotBlank() || attachedFiles.isNotEmpty(),
                        activeAgent = activeAgent,
                        focusRequester = composerFocus,
                        slashSuggestions = slashSuggestions,
                        onSlashPick = { suggestion ->
                            val actionId = suggestion.actionId
                            if (actionId != null) {
                                input = TextFieldValue("")
                                handlePaletteAction(actionId)
                            } else {
                                val text = "/${suggestion.trigger} "
                                input = TextFieldValue(text = text, selection = TextRange(text.length))
                                composerFocus.requestFocus()
                            }
                        },
                        onAttachGallery = {
                            galleryPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onAttachFiles = { filePickerLauncher.launch(arrayOf("*/*")) },
                        onRemoveAttachment = { path -> attachedFiles.removeAll { it.localPath == path } },
                        onMicClick = ::launchVoiceInput,
                        onCancelEdit = {
                            editingIndex = null
                            input = TextFieldValue("")
                        },
                        onStop = ::stopCurrentGeneration,
                        onSend = ::sendCurrentMessage,
                        questionContent = {
                            PendingQuestionSlot(
                                question = pendingQuestion,
                                isSending = questionSending,
                                errorText = questionError,
                                onAnswer = { q, answers ->
                                    questionSending = true
                                    questionError = null
                                    scope.launch {
                                        runCatching { orchestrator.answerQuestion(q, answers) }
                                            .onFailure { questionError = it.message ?: "Could not send the answer" }
                                            .onSuccess {
                                                if (pendingQuestion?.formId == q.formId) pendingQuestion = null
                                                // Answering used to make the card disappear without a trace even though
                                                // OpenCode received the choice, so keep it visible in the chat history.
                                                val summary = questionAnswerSummary(q, answers)
                                                if (summary.isNotBlank()) {
                                                    messages.add(ChatMessage(isUser = true, agent = activeAgent, text = summary))
                                                    runCatching {
                                                        resolvedHistoryRepo.saveSession(
                                                            currentSessionId,
                                                            activeAgent,
                                                            messages.toList(),
                                                            customAgentId = activeCustomAgent?.id,
                                                        )
                                                    }
                                                }
                                            }
                                        questionSending = false
                                    }
                                },
                                onSkip = { q ->
                                    questionSending = true
                                    questionError = null
                                    scope.launch {
                                        runCatching { orchestrator.cancelQuestion(q) }
                                        if (pendingQuestion?.formId == q.formId) pendingQuestion = null
                                        messages.add(ChatMessage(isUser = true, agent = activeAgent, text = "Skipped the question"))
                                        runCatching {
                                            resolvedHistoryRepo.saveSession(
                                                currentSessionId,
                                                activeAgent,
                                                messages.toList(),
                                                customAgentId = activeCustomAgent?.id,
                                            )
                                        }
                                        questionSending = false
                                    }
                                },
                            )
                        },
                    )
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (messages.isEmpty()) {
                    val linuxState = moduleInfos.firstOrNull { it.module == ManagedModuleId.LINUX_ENV }?.state
                        ?: ModuleInstallState.NotInstalled
                    val openCodeState = moduleInfos.firstOrNull { it.module == ManagedModuleId.OPENCODE }?.state
                        ?: ModuleInstallState.NotInstalled
                    val coreReady = openCodeState is ModuleInstallState.Installed
                    var bridgeAuthStatus by remember(activeAgent) { mutableStateOf(BridgeAuthStatus()) }
                    var signInBusy by remember(activeAgent) { mutableStateOf(false) }
                    var installProgress by remember(activeAgent) { mutableStateOf(0f) }
                    var signInStatusText by remember(activeAgent) { mutableStateOf("") }
                    var resumeTick by remember { mutableStateOf(0) }
                    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
                        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                resumeTick++
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }
                    LaunchedEffect(activeAgent, resumeTick) {
                        if (activeAgent.supportsLocalBridgeOAuth()) {
                            bridgeAuthStatus = fetchBridgeAuthStatus(context, activeAgent)
                        }
                    }
                    EmptyWorkspaceState(
                        activeAgent = activeAgent,
                        activeAgentName = activeCustomAgent?.displayName ?: activeAgent.displayName,
                        bridgeAuthStatus = bridgeAuthStatus,
                        signInBusy = signInBusy,
                        installProgress = installProgress,
                        signInStatusText = signInStatusText,
                        onInstallCli = {
                            if (!signInBusy) {
                                signInBusy = true
                                installProgress = 0.05f
                                signInStatusText = "Preparing ${activeAgent.displayName} CLI..."
                                scope.launch {
                                    installBridgeCli(context, activeAgent) { pct, msg ->
                                        installProgress = pct
                                        signInStatusText = msg
                                    }
                                    signInBusy = false
                                    bridgeAuthStatus = fetchBridgeAuthStatus(context, activeAgent)
                                }
                            }
                        },
                        onDirectSignIn = {
                            if (!signInBusy) {
                                signInBusy = true
                                signInStatusText = "Starting ${activeAgent.displayName} Sign-In..."
                                scope.launch {
                                    launchDirectBrowserSignIn(context, activeAgent) { msg ->
                                        signInStatusText = msg
                                    }
                                    signInBusy = false
                                    bridgeAuthStatus = fetchBridgeAuthStatus(context, activeAgent)
                                }
                            }
                        },
                        showSetupBanner = !coreReady,
                        linuxState = linuxState,
                        openCodeState = openCodeState,
                        onInstallLinux = { moduleManager.installOrUpdate(ManagedModuleId.LINUX_ENV) },
                        onInstallOpenCode = { moduleManager.installOrUpdate(ManagedModuleId.OPENCODE) },
                        onOpenSetup = { showSetupSheet = true },
                        onAttachMedia = {
                            galleryPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onQuickPrompt = { prompt ->
                            input = TextFieldValue("")
                            dispatchPrompt(prompt)
                        },
                    )
                } else {
                    val baseDensity = LocalDensity.current
                    val showJumpToBottom by remember { androidx.compose.runtime.derivedStateOf { listState.canScrollForward } }
                    CompositionLocalProvider(
                        LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * chatFontScale)
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                        val recentUserIndices = remember(messages.size) {
                            messages.indices.filter { messages[it].isUser }.takeLast(3).toSet()
                        }
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                        items(messages.size, key = { messages[it].id }) { idx ->
                            val msg = messages[idx]
                            MessageBubble(
                                msg = msg,
                                isSpeaking = speakingMessageId == msg.id,
                                onSpeakToggle = { toggleSpeak(msg.id, msg.text) },
                                onCopy = {
                                    clipboard.setText(AnnotatedString(msg.text))
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onEdit = if (msg.isUser && !isRunning) {
                                    {
                                        editingIndex = idx
                                        input = TextFieldValue(
                                            text = msg.text,
                                            selection = TextRange(msg.text.length),
                                        )
                                        runCatching { composerFocus.requestFocus() }
                                    }
                                } else {
                                    null
                                },
                                onRegenerate = if (!msg.isUser && !isRunning) {
                                    {
                                        val prevUserIdx = (idx - 1 downTo 0).firstOrNull { messages[it].isUser }
                                        if (prevUserIdx != null) {
                                            val promptText = messages[prevUserIdx].text
                                            editingIndex = prevUserIdx
                                            dispatchPrompt(promptText)
                                        }
                                    }
                                } else {
                                    null
                                },
                                onBreakChat = if (!msg.isUser && !isRunning) {
                                    {
                                        chatRemoteSessionId = null
                                        messages.add(
                                            ChatMessage(
                                                isUser = false,
                                                agent = activeAgent,
                                                text = "---\n*New context started — previous session disconnected.*",
                                            )
                                        )
                                        val sid = currentSessionId
                                        scope.launch { resolvedHistoryRepo.saveSession(sid, activeAgent, messages.toList()) }
                                    }
                                } else {
                                    null
                                },
                            )
                            if (msg.isUser && idx in recentUserIndices && admobNativeUnitId.isNotBlank()) {
                                val nextMsgText = messages.getOrNull(idx + 1)?.text.orEmpty().lowercase()
                                val isQuotaMsg = listOf("token", "limit", "quota", "429", "credit", "exhausted", "rate limit").any { nextMsgText.contains(it) }
                                NativeAdCard(
                                    adUnitId = admobNativeUnitId,
                                    adMobBannerUnitId = admobBannerUnitId,
                                    promptKey = "$currentSessionId:${msg.id}",
                                    topicHint = if (isQuotaMsg) "free_tokens_limit" else msg.text,
                                )
                            }
                        }
                        if (imageGenProgress != null) {
                            item(key = "image-gen-card") {
                                val (pct, statusText) = imageGenProgress!!
                                ImageGenerationProgressCard(percent = pct, status = statusText)
                            }
                        } else if (liveSteps.isNotEmpty()) {
                            item(key = "live-steps") {
                                ManusTaskTimelineCard(steps = liveSteps.toList(), initiallyExpanded = false, isLive = true)
                            }
                        } else if (isRunning && displayedStreamText.isBlank()) {
                            item(key = "typing-pill") {
                                val lastUserPrompt = messages.lastOrNull { it.isUser }?.text.orEmpty().lowercase()
                                val ackText = when {
                                    messages.lastOrNull { it.isUser }?.imagePath != null ||
                                        lastUserPrompt.contains("image") || lastUserPrompt.contains("photo") || lastUserPrompt.contains("edit") ->
                                        "Analyzing image..."
                                    listOf("code", "python", "bot", "script", "app", "build", "fix", "function", "html", "kotlin").any { lastUserPrompt.contains(it) } ->
                                        "Working on code..."
                                    else ->
                                        "Thinking..."
                                }
                                var elapsedSec by remember { mutableStateOf(0) }
                                LaunchedEffect(Unit) {
                                    while (true) {
                                        delay(1000L)
                                        elapsedSec++
                                    }
                                }
                                val stageStatus = when {
                                    elapsedSec < 5 -> null
                                    elapsedSec < 11 -> "Drafting the structure and logic · ${elapsedSec}s"
                                    elapsedSec < 20 -> "Refining details and verifying output · ${elapsedSec}s"
                                    else -> "Still working on a thorough reply · ${elapsedSec}s"
                                }
                                val shimmerTransition = rememberInfiniteTransition(label = "skeleton_shimmer")
                                val shimmerAlpha by shimmerTransition.animateFloat(
                                    initialValue = 0.16f,
                                    targetValue = 0.42f,
                                    animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
                                    label = "skeleton_alpha",
                                )
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                        Text(
                                            text = stageStatus ?: ackText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(0.92f)
                                            .height(11.dp)
                                            .clip(OneCoreTokens.Radii.Pill)
                                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = shimmerAlpha)),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(0.76f)
                                            .height(11.dp)
                                            .clip(OneCoreTokens.Radii.Pill)
                                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = shimmerAlpha)),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(0.52f)
                                            .height(11.dp)
                                            .clip(OneCoreTokens.Radii.Pill)
                                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = shimmerAlpha)),
                                    )
                                }
                            }
                        }
                        if (displayedStreamText.isNotBlank()) {
                            item(key = "streaming-bubble") {
                                MessageBubble(
                                    msg = ChatMessage(isUser = false, agent = activeAgent, text = displayedStreamText),
                                    onCopy = {
                                        clipboard.setText(AnnotatedString(streamingText.ifBlank { displayedStreamText }))
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                )
                            }
                        }
                        if (queuedPrompts.isNotEmpty()) {
                            items(queuedPrompts.size, key = { idx -> "queued-$idx-${queuedPrompts[idx].second.hashCode()}" }) { qIdx ->
                                val (_, qDisplay, _) = queuedPrompts[qIdx]
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    Surface(
                                        shape = OneCoreTokens.Radii.Card,
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.widthIn(max = 280.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                                Text(
                                                    text = "Queued",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                                Text(
                                                    text = qDisplay,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 3,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            IconButton(
                                                onClick = { if (qIdx in queuedPrompts.indices) queuedPrompts.removeAt(qIdx) },
                                                modifier = Modifier.size(24.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Close,
                                                    contentDescription = "Remove queued message",
                                                    modifier = Modifier.size(14.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        runError?.let { err ->
                            item(key = "run-error-card") {
                                RunErrorCard(
                                    message = err,
                                    canRetry = retryPrompt != null && !isRunning,
                                    onRetry = {
                                        val p = retryPrompt
                                        runError = null
                                        retryPrompt = null
                                        if (p != null) {
                                            val alreadyShown = messages.lastOrNull()?.let { it.isUser && it.text == p } == true
                                            dispatchPrompt(p, bypassLimitedCheck = true, alreadyAddedToChat = alreadyShown)
                                        }
                                    },
                                    onDismiss = {
                                        runError = null
                                        retryPrompt = null
                                    },
                                )
                            }
                        }
                        }
                        AnimatedVisibility(
                            visible = showJumpToBottom && messages.isNotEmpty(),
                            enter = androidx.compose.animation.fadeIn(),
                            exit = androidx.compose.animation.fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = 14.dp),
                        ) {
                            Surface(
                                onClick = {
                                    scope.launch {
                                        val total = listState.layoutInfo.totalItemsCount
                                        if (total > 0) {
                                            listState.animateScrollToItem(total - 1, 100_000)
                                        }
                                    }
                                },
                                shape = OneCoreTokens.Radii.Pill,
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 4.dp,
                                shadowElevation = 6.dp,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.size(38.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "Jump to latest",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                        }
                    }
                }
            }
        }
    }

    if (showContextDialog) {
        val usage = contextUsage
        AlertDialog(
            onDismissRequest = { showContextDialog = false },
            title = { Text("Context usage") },
            text = {
                Text(
                    if (usage == null || usage.second <= 0) {
                        "Usage is not available yet. Send a message first."
                    } else {
                        val pct = ((usage.first.toDouble() / usage.second) * 100).roundToInt()
                        "${usage.first} of ${usage.second} tokens used ($pct%).\n\n" +
                            "Compacting summarises older turns so the model keeps working without hitting the limit."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !isRunning && !chatRemoteSessionId.isNullOrBlank(),
                    onClick = {
                        showContextDialog = false
                        input = TextFieldValue("/compact")
                        sendCurrentMessage()
                    },
                ) { Text("Compact now") }
            },
            dismissButton = {
                TextButton(onClick = { showContextDialog = false }) { Text("Close") }
            },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename chat") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    label = { Text("Title") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val title = renameDraft.trim()
                        if (title.isNotEmpty()) {
                            scope.launch { resolvedHistoryRepo.renameSession(target.id, title) }
                        }
                        renameTarget = null
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }

    if (showSettingsSheet) {
        SettingsSheet(
            activeAgent = activeAgent,
            manifest = manifest,
            moduleInfos = moduleInfos,
            chatFontScale = chatFontScale,
            themeMode = themeMode,
            enInVoices = enInVoices,
            hiInVoices = hiInVoices,
            selectedVoiceName = selectedVoiceName,
            speechRate = speechRate,
            voiceAutoSend = voiceAutoSend,
            modelCount = availableModels.size,
            providerCount = availableIntegrations.size,
            onChangeFontScale = { scale ->
                chatFontScale = scale
                uiPrefs.edit().putFloat("font_scale", scale).apply()
            },
            onChangeThemeMode = { mode ->
                themeMode = mode
                uiPrefs.edit().putString("theme_mode", mode).apply()
            },
            onSelectVoiceName = { voiceName, sampleText ->
                selectedVoiceName = voiceName
                uiPrefs.edit().putString("tts_voice_name", voiceName).apply()
                toggleSpeak("settings-test-$voiceName", sampleText, previewVoiceName = voiceName)
            },
            onChangeSpeechRate = { rate ->
                speechRate = rate
                uiPrefs.edit().putFloat("tts_speech_rate", rate).apply()
            },
            onChangeVoiceAutoSend = { enabled ->
                voiceAutoSend = enabled
                uiPrefs.edit().putBoolean("voice_auto_send", enabled).apply()
            },
            onCheckAppUpdate = {
                scope.launch {
                    val rel = OneCoreAppUpdater.checkForUpdate(context)
                    if (rel != null) {
                        val cached = withContext(Dispatchers.IO) { OneCoreAppUpdater.getCachedApk(context, rel) }
                        showSettingsSheet = false
                        pendingAppUpdate = rel
                        cachedUpdateApk = cached
                        showUpdateDialog = true
                    } else {
                        android.widget.Toast.makeText(context, "TunTun is up to date", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onRestartBridge = {
                bridge.restartOpenCodeAsync()
                showSettingsSheet = false
                android.widget.Toast.makeText(context, "Restarting OpenCode bridge...", android.widget.Toast.LENGTH_SHORT).show()
            },
            onTestVoice = {
                val sample = if (selectedVoiceName in hiInVoices) {
                    "नमस्ते, यह आपकी चुनी हुई हिंदी इंडिया आवाज़ है।"
                } else {
                    "Hello, this is your selected English India voice."
                }
                toggleSpeak("settings-test", sample)
            },
            agentAccessMode = agentAccessMode,
            onChangeAgentAccessMode = { mode ->
                agentAccessMode = mode
                uiPrefs.edit().putString("agent_access_mode", mode).apply()
            },
            onSelectAgent = { activeAgent = it },
            onInstallOrUpdateModule = { moduleManager.installOrUpdate(it) },
            onDeleteModule = { moduleManager.deleteModule(it) },
            onCheckUpdates = { moduleManager.checkUpdates() },
            onOpenModels = {
                showSettingsSheet = false
                showModelSheet = true
                loadModels()
            },
            onOpenSetup = {
                showSettingsSheet = false
                showSetupSheet = true
            },
            onOpenObscura = {
                showSettingsSheet = false
                showObscuraSheet = true
            },
            onRequestToken = { provider ->
                showSettingsSheet = false
                if (provider == "github") {
                    showGitHubSignIn = true
                } else {
                    pendingTokenRequest = TokenRequestPayload(
                        requestId = "$provider-${System.currentTimeMillis()}",
                        provider = provider,
                        accountLabel = "default",
                        reason = "Add your $provider API key to enable live responses",
                        scopes = listOf("api"),
                    )
                }
            },
            customAgents = customAgents,
            onDeleteCustomAgent = { agentId ->
                customAgentManager.removeAgent(agentId)
                customAgents = customAgentManager.loadAgents()
                if (activeCustomAgent?.id == agentId) {
                    activeCustomAgent = null
                    activeAgent = AgentKind.OPENCODE
                    messages.clear()
                }
            },
            freeBuffInstalling = freeBuffInstalling,
            freeBuffStatus = freeBuffStatus,
            onInstallFreeBuff = {
                if (!freeBuffInstalling) {
                    freeBuffInstalling = true
                    freeBuffStatus = "Starting setup..."
                    scope.launch {
                        val res = customAgentManager.installFreeBuff { status ->
                            scope.launch { freeBuffStatus = status }
                        }
                        freeBuffInstalling = false
                        res.fold(
                            onSuccess = {
                                customAgents = customAgentManager.loadAgents()
                                freeBuffStatus = null
                                android.widget.Toast.makeText(context, "FreeBuff ready! Tap Open to launch.", android.widget.Toast.LENGTH_SHORT).show()
                            },
                            onFailure = { err ->
                                freeBuffStatus = err.message ?: "Setup failed"
                                android.widget.Toast.makeText(context, "FreeBuff setup failed: ${err.message}", android.widget.Toast.LENGTH_LONG).show()
                            },
                        )
                    }
                }
            },
            onOpenFreeBuff = {
                val fb = customAgents.firstOrNull { it.id == "freebuff" }
                if (fb != null) {
                    switchAgent(AgentKind.CUSTOM, fb)
                    showSettingsSheet = false
                }
            },
            initialCategory = settingsInitialCategory,
            onDismiss = {
                if (settingsInitialCategory == "modules") {
                    uiPrefs.edit().putBoolean("setup_dismissed", true).apply()
                }
                settingsInitialCategory = null
                showSettingsSheet = false
            },
        )
    }

    if (showSetupSheet) {
        WorkspaceSetupSheet(
            moduleInfos = moduleInfos,
            onInstallModule = { moduleManager.installOrUpdate(it) },
            onInstallAll = {
                moduleManager.installOrUpdate(ManagedModuleId.LINUX_ENV)
                moduleManager.installOrUpdate(ManagedModuleId.OPENCODE)
            },
            onDismiss = {
                uiPrefs.edit().putBoolean("setup_dismissed", true).apply()
                showSetupSheet = false
            },
        )
    }

    if (showObscuraSheet) {
        ObscuraBrowserSheet(onDismiss = { showObscuraSheet = false })
    }

    if (showControlMenu) {
        val menuSessions = savedSessions.filter { s ->
            val ca = activeCustomAgent
            if (ca != null) {
                s.agent == AgentKind.CUSTOM && s.customAgentId == ca.id
            } else {
                s.agent == activeAgent && s.customAgentId == null
            }
        }
        OneCoreControlSheet(
            activeAgent = activeAgent,
            activeCustomAgent = activeCustomAgent,
            selectedModel = selectedModel,
            reasoningLevel = reasoningLevel,
            agentMode = agentMode,
            customAgents = customAgents,
            sessions = menuSessions,
            currentSessionId = currentSessionId,
            commands = controlCommands,
            commandsLoading = controlCommandsLoading,
            hasVariants = selectedModel?.variants?.isNotEmpty() == true,
            onDismiss = { showControlMenu = false },
            onPaletteAction = { actionId -> handlePaletteAction(actionId) },
            onOpenModels = {
                showControlMenu = false
                showModelSheet = true
                if (activeCustomAgent == null) loadModels(activeAgent)
            },
            onToggleMode = {
                agentMode = if (agentMode == "build") "plan" else "build"
                uiPrefs.edit().putString("agent_mode", agentMode).apply()
            },
            onSelectReasoning = {
                reasoningLevel = it
                uiPrefs.edit().putString("reasoning_level", it).apply()
            },
            onSwitchAgent = { kind, custom ->
                showControlMenu = false
                switchAgent(kind, custom)
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            },
            onNewChat = {
                showControlMenu = false
                startNewChat()
            },
            onOpenSession = { session ->
                showControlMenu = false
                openSavedSession(session)
            },
            onOpenSettings = {
                showControlMenu = false
                showSettingsSheet = true
            },
            onPickCommand = { command ->
                showControlMenu = false
                val text = "/${command.name} "
                input = TextFieldValue(text = text, selection = TextRange(text.length))
                composerFocus.requestFocus()
            },
        )
    }

    if (showModelSheet) {
        val customModels = remember(activeCustomAgent) {
            val ca = activeCustomAgent
            if (ca == null) emptyList()
            else {
                val list = ca.models.ifEmpty { listOfNotNull(ca.defaultModel.ifBlank { null }) }
                list.map { m ->
                    ModelOption(
                        providerId = "custom:${ca.id}",
                        modelId = m,
                        displayName = m,
                        isFree = true,
                        supportsReasoning = false,
                    )
                }
            }
        }
        val pickerModels = if (activeCustomAgent != null) customModels else availableModels
        val pickerIntegrations = if (activeCustomAgent == null) availableIntegrations else emptyList()
        val pickerSelected = if (activeCustomAgent != null) {
            selectedModel?.takeIf { it.providerId == "custom:${activeCustomAgent?.id}" } ?: customModels.firstOrNull()
        } else {
            selectedModel?.takeIf { !it.providerId.startsWith("custom:") }
        }
        ModelPickerSheet(
            models = pickerModels,
            integrations = pickerIntegrations,
            isLoading = if (activeCustomAgent == null) modelsLoading else false,
            selected = pickerSelected,
            reasoningLevel = reasoningLevel,
            onSelectReasoning = {
                reasoningLevel = it
                uiPrefs.edit().putString("reasoning_level", it).apply()
            },
            onSelect = { model, shouldClose ->
                selectedModel = model
                if (model != null && activeCustomAgent == null && !model.providerId.startsWith("custom:")) {
                    val allowed = when {
                        model.variants.isNotEmpty() -> listOf("Auto") + model.variants
                        model.supportsReasoning -> listOf("Auto", "Low", "Medium", "High")
                        else -> listOf("Auto")
                    }
                    if (reasoningLevel !in allowed) {
                        reasoningLevel = "Auto"
                        uiPrefs.edit().putString("reasoning_level", "Auto").apply()
                    }
                    uiPrefs.edit()
                        .putString("sel_model_provider", model.providerId)
                        .putString("sel_model_id", model.modelId)
                        .putString("sel_model_name", model.displayName)
                        .putBoolean("sel_model_free", model.isFree)
                        .putBoolean("sel_model_reason", model.supportsReasoning)
                        .apply()
                }
                if (shouldClose) {
                    showModelSheet = false
                }
            },
            onConnectProviderKey = { integrationId, key ->
                val res = BridgeCatalog.connectOpenCodeKey(bridge, integrationId, key)
                if (res.isSuccess) {
                    loadModels()
                }
                res
            },
            onRetry = ::loadModels,
            onDismiss = { showModelSheet = false },
        )
    }

    if (showGitHubSignIn) {
        val ghCred = manifest.providers.firstOrNull { it.provider == "github" }
        GitHubSignInSheet(
            isConnected = ghCred?.isConnected == true,
            connectedUser = ghCred?.accountLabel ?: "",
            onSignedIn = { username, token ->
                vault.saveToken("github", username, token, listOf("repo", "workflow", "read:user"))
                showGitHubSignIn = false
            },
            onDisconnect = {
                vault.removeToken("github")
                showGitHubSignIn = false
            },
            onFallbackManualToken = {
                showGitHubSignIn = false
                pendingTokenRequest = TokenRequestPayload(
                    requestId = "github-${System.currentTimeMillis()}",
                    provider = "github",
                    accountLabel = "personal",
                    reason = "Paste a GitHub Personal Access Token",
                    scopes = listOf("repo", "workflow"),
                )
            },
            onDismiss = { showGitHubSignIn = false },
        )
    }

    pendingTokenRequest?.let { req ->
        TokenRequestSheet(
            payload = req,
            onSave = { label, token ->
                vault.saveToken(req.provider, label, token, req.scopes)
                pendingTokenRequest = null
            },
            onDismiss = { pendingTokenRequest = null },
        )
    }

    pendingActionPopup?.let { (pAgent, pDisplay, pImage) ->
        AlertDialog(
            onDismissRequest = { pendingActionPopup = null },
            title = { Text("Permission Required") },
            text = { Text("Agent Access is set to Limited. Allow TunTun to run this file/command request?\n\n${pDisplay.take(180)}") },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        agentAccessMode = "full"
                        uiPrefs.edit().putString("agent_access_mode", "full").apply()
                        pendingActionPopup = null
                        dispatchPrompt(pAgent, pDisplay, pImage, bypassLimitedCheck = true)
                    }) { Text("Full Access") }
                    TextButton(onClick = {
                        pendingActionPopup = null
                        dispatchPrompt(pAgent, pDisplay, pImage, bypassLimitedCheck = true)
                    }) { Text("Allow Once") }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingActionPopup = null }) { Text("Deny") }
            },
        )
    }

    pendingTokenRemoval?.let { (provider, accountLabel) ->
        AlertDialog(
            onDismissRequest = { pendingTokenRemoval = null },
            title = { Text("Remove Invalid Token?") },
            text = { Text("The saved token for $provider ($accountLabel) appears invalid or expired. Remove it from Token Vault?") },
            confirmButton = {
                TextButton(onClick = {
                    vault.saveToken(provider, accountLabel, "", emptyList())
                    pendingTokenRemoval = null
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingTokenRemoval = null }) { Text("Keep") }
            },
        )
    }
    val dialogRelease = pendingAppUpdate
    if (showUpdateDialog && dialogRelease != null) {
        AppUpdateDialog(
            release = dialogRelease,
            cachedApk = cachedUpdateApk,
            onCachedApkReady = { file -> cachedUpdateApk = file },
            context = context,
            scope = scope,
            uiPrefs = uiPrefs,
            downloadPct = updateDownloadPct,
            onDownloadPctChange = { updateDownloadPct = it },
            onDismiss = { showUpdateDialog = false },
        )
    }
}

@Composable
private fun OneCoreTopBar(
    activeAgent: AgentKind,
    activeCustomAgent: CustomAgentProfile? = null,
    selectedModel: ModelOption?,
    reasoningLevel: String,
    agentMode: String,
    isOnline: Boolean,
    contextUsage: Pair<Int, Int>? = null,
    onContextClick: () -> Unit = {},
    onToggleAgentMode: () -> Unit,
    onOpenMenu: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenCustomLogin: () -> Unit = {},
    onNewChat: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onOpenMenu) {
                    Icon(Icons.Rounded.Menu, contentDescription = "Menu")
                }
                Surface(
                    onClick = onOpenModels,
                    shape = OneCoreTokens.Radii.Pill,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (activeCustomAgent != null) {
                                    selectedModel?.takeIf { it.providerId == "custom:${activeCustomAgent.id}" }?.displayName
                                        ?: activeCustomAgent.defaultModel.ifBlank { activeCustomAgent.displayName }
                                } else if (activeAgent.supportsLocalBridgeOAuth()) {
                                    selectedModel?.takeIf { it.providerId == activeAgent.id }?.displayName
                                        ?: "${activeAgent.displayName} (Default)"
                                } else {
                                    selectedModel?.takeIf { !it.providerId.startsWith("custom:") && it.providerId != "codex" && it.providerId != "antigravity" }?.displayName
                                        ?: "Big Pickle (Default)"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (activeCustomAgent != null) {
                                    "${activeCustomAgent.displayName} · Isolated"
                                } else {
                                    "${activeAgent.displayName} · $reasoningLevel"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Switch model",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                contextUsage?.let { (used, total) ->
                    if (total > 0) {
                        val pct = ((used.toDouble() / total) * 100).roundToInt().coerceIn(0, 100)
                        val warn = pct >= 80
                        Surface(
                            onClick = onContextClick,
                            shape = OneCoreTokens.Radii.Pill,
                            color = if (warn) MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(
                                1.dp,
                                if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier.padding(start = 4.dp),
                        ) {
                            Text(
                                text = "$pct%",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                if (!isOnline) {
                    Surface(
                        shape = OneCoreTokens.Radii.Pill,
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                        modifier = Modifier.padding(end = 6.dp),
                    ) {
                        Text(
                            text = "Offline",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
                if (activeCustomAgent != null) {
                    Surface(
                        onClick = onOpenCustomLogin,
                        shape = OneCoreTokens.Radii.Pill,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = "Agent Login",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else if (!activeAgent.supportsLocalBridgeOAuth()) {
                    Surface(
                        onClick = onToggleAgentMode,
                        shape = OneCoreTokens.Radii.Pill,
                        color = if (agentMode == "plan") MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, if (agentMode == "plan") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Text(
                            text = if (agentMode == "plan") "Plan" else "Build",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (agentMode == "plan") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        )
                    }
                }
                IconButton(onClick = onNewChat) {
                    Icon(Icons.Rounded.Add, contentDescription = "New Chat")
                }
            }
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun OneCoreComposer(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    isRunning: Boolean,
    isEditing: Boolean,
    isVoiceListening: Boolean,
    voiceRms: Float,
    attachedFiles: List<AttachedUpload>,
    enabled: Boolean,
    activeAgent: AgentKind,
    focusRequester: FocusRequester,
    slashSuggestions: List<SlashSuggestion> = emptyList(),
    onSlashPick: (SlashSuggestion) -> Unit = {},
    onAttachGallery: () -> Unit,
    onAttachFiles: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onMicClick: () -> Unit,
    onCancelEdit: () -> Unit,
    onStop: () -> Unit,
    onSend: () -> Unit,
    questionContent: (@Composable () -> Unit)? = null,
) {
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            questionContent?.invoke()
            if (isEditing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Editing message",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    IconButton(onClick = onCancelEdit, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cancel edit", modifier = Modifier.size(16.dp))
                    }
                }
            }
            if (attachedFiles.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    attachedFiles.forEach { f ->
                        if (isImageUpload(f)) {
                            val thumb = remember(f.localPath) {
                                runCatching {
                                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                                    BitmapFactory.decodeFile(f.localPath, opts)?.asImageBitmap()
                                }.getOrNull()
                            }
                            Box(modifier = Modifier.size(56.dp)) {
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb,
                                        contentDescription = f.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(OneCoreTokens.Radii.Card),
                                    )
                                } else {
                                    Surface(
                                        shape = OneCoreTokens.Radii.Card,
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier.fillMaxSize(),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.Image, contentDescription = f.name, modifier = Modifier.size(22.dp))
                                        }
                                    }
                                }
                                Surface(
                                    onClick = { onRemoveAttachment(f.localPath) },
                                    shape = OneCoreTokens.Radii.Pill,
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(3.dp)
                                        .size(18.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "Remove attachment",
                                            modifier = Modifier.size(12.dp),
                                            tint = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        } else {
                            Surface(
                                shape = OneCoreTokens.Radii.Pill,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = truncateFileName(f.name),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 150.dp),
                                    )
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Remove attachment",
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable { onRemoveAttachment(f.localPath) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (slashSuggestions.isNotEmpty()) {
                Surface(
                    shape = OneCoreTokens.Radii.Card,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    tonalElevation = 6.dp,
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Column(modifier = Modifier.padding(vertical = 6.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "COMMANDS",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "${slashSuggestions.size} results",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                        Column(
                            modifier = Modifier
                                .heightIn(max = 268.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            slashSuggestions.forEach { suggestion ->
                                Surface(
                                    onClick = { onSlashPick(suggestion) },
                                    shape = OneCoreTokens.Radii.Card,
                                    color = Color.Transparent,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Surface(
                                            shape = OneCoreTokens.Radii.Card,
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = if (suggestion.actionId != null) Icons.Rounded.ChevronRight else Icons.Rounded.Terminal,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = "/${suggestion.trigger}",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                                Text(
                                                    text = if (suggestion.actionId != null) "Open" else "Run",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier
                                                        .clip(OneCoreTokens.Radii.Pill)
                                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                                )
                                            }
                                            if (suggestion.title.isNotBlank()) {
                                                Text(
                                                    text = suggestion.title,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            var showAttachMenu by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box {
                    IconButton(
                        onClick = { showAttachMenu = true },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            Icons.Rounded.AttachFile,
                            contentDescription = "Attach Gallery or Files",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(
                        expanded = showAttachMenu,
                        onDismissRequest = { showAttachMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("Gallery (Photos & Videos)") },
                            leadingIcon = { Icon(Icons.Rounded.Image, contentDescription = null) },
                            onClick = {
                                showAttachMenu = false
                                onAttachGallery()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Files & Documents") },
                            leadingIcon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
                            onClick = {
                                showAttachMenu = false
                                onAttachFiles()
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    placeholder = {
                        Text(
                            "Message ${activeAgent.displayName}...",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (enabled) onSend() }),
                    shape = OneCoreTokens.Radii.Input,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                )
                val infiniteTransition = rememberInfiniteTransition(label = "mic_pulse")
                val pulsePhase by infiniteTransition.animateFloat(
                    initialValue = 0.85f,
                    targetValue = 1.25f,
                    animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
                    label = "mic_ring",
                )
                val smoothRms by animateFloatAsState(targetValue = voiceRms, label = "mic_rms")
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(44.dp),
                ) {
                    if (isVoiceListening) {
                        val ringColor = MaterialTheme.colorScheme.primary
                        Canvas(modifier = Modifier.size(44.dp)) {
                            val r = (size.minDimension / 2f) * (0.72f + smoothRms * 0.28f) * pulsePhase.coerceAtMost(1.15f)
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(ringColor.copy(alpha = 0.42f), ringColor.copy(alpha = 0f)),
                                ),
                                radius = r,
                            )
                        }
                    }
                    IconButton(
                        onClick = onMicClick,
                        enabled = !isRunning,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = if (isVoiceListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = if (isVoiceListening) "Stop listening" else "Voice input",
                            tint = if (isVoiceListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                val showStop = isRunning && !enabled
                Surface(
                    onClick = if (showStop) onStop else onSend,
                    enabled = showStop || enabled,
                    shape = OneCoreTokens.Radii.Pill,
                    color = when {
                        showStop -> MaterialTheme.colorScheme.error.copy(alpha = 0.18f)
                        enabled -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (showStop) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                            contentDescription = if (showStop) "Stop" else "Send",
                            tint = when {
                                showStop -> MaterialTheme.colorScheme.error
                                enabled -> MaterialTheme.colorScheme.onPrimary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RunErrorCard(
    message: String,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "Reply interrupted",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canRetry) {
                Surface(
                    onClick = onRetry,
                    shape = OneCoreTokens.Radii.Pill,
                    color = MaterialTheme.colorScheme.error,
                ) {
                    Text(
                        text = "Retry",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onError,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Dismiss error",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessageBubble(
    msg: ChatMessage,
    isSpeaking: Boolean = false,
    onSpeakToggle: (() -> Unit)? = null,
    onCopy: () -> Unit = {},
    onEdit: (() -> Unit)? = null,
    onRegenerate: (() -> Unit)? = null,
    onBreakChat: (() -> Unit)? = null,
) {
    var copied by remember { mutableStateOf(false) }
    var showUserActions by remember(msg.id) { mutableStateOf(false) }
    val isLongMessage = !msg.isUser && msg.text.length > 900
    var expanded by remember(msg.id) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (msg.isUser) Alignment.End else Alignment.Start,
    ) {
        if (!msg.isUser && msg.steps.isNotEmpty()) {
            ManusTaskTimelineCard(steps = msg.steps, initiallyExpanded = false)
            Spacer(modifier = Modifier.height(6.dp))
        }
        if (msg.isUser) {
            Surface(
                onClick = { showUserActions = !showUserActions },
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 6.dp, bottomStart = 20.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
                modifier = Modifier.widthIn(max = 320.dp),
            ) {
                val userBmp = remember(msg.imagePath) {
                    msg.imagePath?.let { path ->
                        runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
                    }
                }
                if (userBmp != null) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Image(
                            bitmap = userBmp,
                            contentDescription = "Attached photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .clip(OneCoreTokens.Radii.Card),
                        )
                        if (msg.text.isNotBlank()) {
                            Text(
                                text = msg.text,
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                    }
                } else {
                    Text(
                        text = msg.text,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
            val sentAt = formatMessageTime(msg.timestampMs)
            if (sentAt.isNotBlank()) {
                Text(
                    text = sentAt,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 3.dp, end = 4.dp),
                )
            }
        } else if (!msg.imagePath.isNullOrBlank()) {
            val bmp = remember(msg.imagePath) {
                runCatching { BitmapFactory.decodeFile(msg.imagePath)?.asImageBitmap() }.getOrNull()
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = msg.text,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .clip(OneCoreTokens.Radii.Card),
                    )
                }
                if (msg.text.isNotBlank()) {
                    OneCoreMarkdownText(
                        markdown = msg.text,
                        textColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                        richOpenCodeMode = msg.agent == AgentKind.OPENCODE,
                    )
                }
            }
        } else {
            Column {
                Box(
                    modifier = if (isLongMessage && !expanded) {
                        Modifier.fillMaxWidth().heightIn(max = 380.dp).clipToBounds()
                    } else {
                        Modifier.fillMaxWidth()
                    },
                ) {
                    OneCoreMarkdownText(
                        markdown = msg.text,
                        textColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp),
                        richOpenCodeMode = msg.agent == AgentKind.OPENCODE,
                    )
                }
                if (isLongMessage) {
                    Row(
                        modifier = Modifier
                            .clickable { expanded = !expanded }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.ExpandMore,
                            contentDescription = if (expanded) "Show less" else "Show more",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = if (expanded) "Show less" else "Show more",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        if (!msg.isUser && msg.attachmentPaths.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Column(
                modifier = Modifier.widthIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                msg.attachmentPaths.forEach { filePath ->
                    GeneratedFileActionCard(filePath = filePath)
                }
            }
        }
        FlowRow(
            modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (msg.isUser) {
                AnimatedVisibility(visible = showUserActions && onEdit != null) {
                    Row(
                        modifier = Modifier
                            .clickable {
                                showUserActions = false
                                onEdit?.invoke()
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Edit", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.clickable {
                        onCopy()
                        copied = true
                    }.padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(13.dp), tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = if (copied) "Copied" else "Copy",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onSpeakToggle != null) {
                    Row(
                        modifier = Modifier.clickable { onSpeakToggle() }.padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isSpeaking) Icons.Rounded.Stop else Icons.Rounded.VolumeUp,
                            contentDescription = if (isSpeaking) "Stop audio" else "Listen",
                            modifier = Modifier.size(13.dp),
                            tint = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = if (isSpeaking) "Stop" else "Listen",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (onRegenerate != null) {
                    Row(
                        modifier = Modifier.clickable { onRegenerate() }.padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Regenerate", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Retry", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (onBreakChat != null) {
                    Row(
                        modifier = Modifier.clickable { onBreakChat() }.padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "New chat", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("New chat", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (!msg.isUser) {
            val repliedAt = formatMessageTime(msg.timestampMs)
            if (repliedAt.isNotBlank()) {
                Text(
                    text = repliedAt,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.padding(start = 6.dp, top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun ImageGenerationProgressCard(percent: Int, status: String) {
    val infiniteTransition = rememberInfiniteTransition(label = "img_shimmer")
    val shimmerAlpha by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "shimmer_alpha",
    )
    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = shimmerAlpha)),
        modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(OneCoreTokens.Radii.Card)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f * shimmerAlpha),
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f * shimmerAlpha),
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f * shimmerAlpha),
                            )
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            LinearProgressIndicator(
                progress = { (percent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(OneCoreTokens.Radii.Pill),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surface,
            )
        }
    }
}

@Composable
private fun ManusTaskTimelineCard(steps: List<AgentStep>, initiallyExpanded: Boolean, isLive: Boolean = false) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val latest = steps.lastOrNull()
    val latestKey = "${latest?.title.orEmpty()} ${latest?.detail.orEmpty()}".lowercase()
    val statusLabel = when {
        listOf("think", "reason").any { latestKey.contains(it) } ->
            if (isLive) "Thinking..." else "Thought process"
        listOf("read", "glob", "grep", "list", "inspect").any { latestKey.contains(it) } ->
            if (isLive) "Analyzing..." else "Analyzed files"
        listOf("edit", "write", "patch", "create").any { latestKey.contains(it) } ->
            if (isLive) "Editing..." else "Edited files"
        listOf("bash", "shell", "command", "exec", "run").any { latestKey.contains(it) } ->
            if (isLive) "Running command..." else "Executed commands"
        listOf("fetch", "search", "obscura", "web", "http").any { latestKey.contains(it) } ->
            if (isLive) "Browsing..." else "Researched web"
        else -> if (isLive) "Working..." else "Completed actions"
    }
    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded },
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isLive) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Rounded.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = OneCoreTokens.Motion.snappySpring()),
                exit = shrinkVertically(animationSpec = OneCoreTokens.Motion.snappySpring()),
            ) {
                Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    steps.forEach { step ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            when (step.state) {
                                TaskStepState.RUNNING -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.padding(top = 3.dp).size(12.dp),
                                        strokeWidth = 1.8.dp,
                                    )
                                }
                                TaskStepState.FAILED -> {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(top = 2.dp).size(14.dp),
                                    )
                                }
                                TaskStepState.COMPLETED -> {
                                    Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(top = 2.dp).size(14.dp),
                                    )
                                }
                            }
                            Column {
                                Text(step.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = step.detail,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = if ('\n' in step.detail) androidx.compose.ui.text.font.FontFamily.Monospace else androidx.compose.ui.text.font.FontFamily.Default,
                                    ),
                                    color = if (step.state == TaskStepState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 8,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyWorkspaceState(
    activeAgent: AgentKind = AgentKind.OPENCODE,
    activeAgentName: String = AgentKind.OPENCODE.displayName,
    bridgeAuthStatus: BridgeAuthStatus = BridgeAuthStatus(),
    signInBusy: Boolean = false,
    installProgress: Float = 0f,
    signInStatusText: String = "",
    onInstallCli: () -> Unit = {},
    onDirectSignIn: () -> Unit = {},
    showSetupBanner: Boolean,
    linuxState: ModuleInstallState,
    openCodeState: ModuleInstallState,
    onInstallLinux: () -> Unit,
    onInstallOpenCode: () -> Unit,
    onOpenSetup: () -> Unit,
    onAttachMedia: () -> Unit,
    onQuickPrompt: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        if (activeAgent.supportsLocalBridgeOAuth() && !bridgeAuthStatus.signedIn) {
            Surface(
                shape = OneCoreTokens.Radii.Card,
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = when {
                            bridgeAuthStatus.signedIn -> "$activeAgentName Signed In"
                            bridgeAuthStatus.cliInstalled -> "Sign in to $activeAgentName"
                            else -> "Install $activeAgentName CLI"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = when {
                            signInStatusText.isNotBlank() -> signInStatusText
                            bridgeAuthStatus.signedIn && bridgeAuthStatus.accountEmail.isNotBlank() ->
                                "Signed in as ${bridgeAuthStatus.accountEmail}. Type a message below to start."
                            bridgeAuthStatus.signedIn ->
                                "Signed in and ready. Type a message below to start."
                            bridgeAuthStatus.cliInstalled ->
                                "CLI installed. Tap Sign in to open Chrome, pick your Gmail account in 1 tap, and return to TunTun."
                            else ->
                                "Install $activeAgentName CLI first to enable 1-click Sign in and native TunTun chat."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (signInBusy && !bridgeAuthStatus.cliInstalled && installProgress > 0f) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { installProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else if (signInBusy) {
                        androidx.compose.material3.LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    androidx.compose.material3.Button(
                        onClick = {
                            if (!bridgeAuthStatus.cliInstalled) onInstallCli() else onDirectSignIn()
                        },
                        enabled = !signInBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (signInBusy) {
                            androidx.compose.material3.CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.size(8.dp))
                        }
                        Text(
                            text = when {
                                signInBusy && !bridgeAuthStatus.cliInstalled ->
                                    "Installing... ${(installProgress * 100).toInt()}%"
                                signInBusy -> "Opening Chrome..."
                                !bridgeAuthStatus.cliInstalled -> "Install $activeAgentName"
                                bridgeAuthStatus.signedIn -> "Switch Account"
                                else -> "Sign in"
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
            return@Column
        }

        Surface(
            shape = OneCoreTokens.Radii.Pill,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        ) {
            Text(
                text = "TunTun · $activeAgentName",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "What would you like to build?",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Ask anything, attach files or media, or pick a quick action below.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(22.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StartActionCard(
                icon = Icons.Rounded.Code,
                title = "Write Code",
                subtitle = "Scripts, APIs & clean UI",
                onClick = { onQuickPrompt("Write a clean Python script to parse JSON logs") },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            StartActionCard(
                icon = Icons.Rounded.AttachFile,
                title = "Analyze Media",
                subtitle = "Images, videos & docs",
                onClick = onAttachMedia,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StartActionCard(
                icon = Icons.Rounded.BugReport,
                title = "Debug & Fix",
                subtitle = "Trace errors & crashes",
                onClick = { onQuickPrompt("Help me debug a Kotlin Coroutines crash") },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            StartActionCard(
                icon = Icons.Rounded.Terminal,
                title = "Workspace",
                subtitle = "Inspect project files",
                onClick = { onQuickPrompt("Explain how this workspace is structured") },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }

        if (showSetupBanner) {
            Spacer(modifier = Modifier.height(16.dp))
            val linuxReady = linuxState is ModuleInstallState.Installed
            val activeState = if (!linuxReady) linuxState else openCodeState
            val isInstalling = activeState is ModuleInstallState.Downloading || activeState is ModuleInstallState.Installing
            val isFailed = activeState is ModuleInstallState.Failed
            val stepTitle = when {
                !linuxReady && isInstalling -> "Installing Linux Environment..."
                !linuxReady && isFailed -> "Retry Linux Environment"
                !linuxReady -> "1. Install Linux Environment"
                isInstalling -> "Installing OpenCode..."
                isFailed -> "Retry OpenCode Install"
                else -> "2. Install OpenCode"
            }
            val stepSubtitle = when (activeState) {
                is ModuleInstallState.Downloading -> "${(activeState.progress * 100).toInt()}% · Downloading..."
                is ModuleInstallState.Installing -> "Extracting & configuring..."
                is ModuleInstallState.Failed -> activeState.reason
                else -> if (!linuxReady) {
                    "Required isolated sandbox runtime (~first-time setup)"
                } else {
                    "Linux is ready — tap to install OpenCode AI engine"
                }
            }
            Surface(
                onClick = {
                    if (!isInstalling) {
                        if (!linuxReady) onInstallLinux() else onInstallOpenCode()
                    }
                },
                shape = OneCoreTokens.Radii.Card,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.50f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stepTitle, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                text = stepSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            shape = OneCoreTokens.Radii.Pill,
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Text(
                                text = if (isInstalling) "Installing" else "Install",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                    if (activeState is ModuleInstallState.Downloading) {
                        LinearProgressIndicator(
                            progress = { activeState.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(OneCoreTokens.Radii.Pill),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surface,
                        )
                    } else if (activeState is ModuleInstallState.Installing) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(OneCoreTokens.Radii.Pill),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StartActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        }
    }
}

@Composable
internal fun ModuleStateBadge(
    info: ManagedModuleInfo,
    onAction: () -> Unit,
) {
    val state = info.state
    ModuleInstallAction(
        isInstalled = state is ModuleInstallState.Installed,
        isDownloading = state is ModuleInstallState.Downloading,
        downloadProgress = (state as? ModuleInstallState.Downloading)?.progress ?: 0f,
        isInstalling = state is ModuleInstallState.Installing,
        updateAvailable = (state as? ModuleInstallState.Installed)?.updateVersion != null,
        onInstallOrUpdate = onAction,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OneCoreControlSheet(
    activeAgent: AgentKind,
    activeCustomAgent: CustomAgentProfile?,
    selectedModel: ModelOption?,
    reasoningLevel: String,
    agentMode: String,
    customAgents: List<CustomAgentProfile>,
    sessions: List<ChatSessionSummary>,
    currentSessionId: String,
    commands: List<OpenCodeCommand>,
    commandsLoading: Boolean,
    hasVariants: Boolean,
    onDismiss: () -> Unit,
    onPaletteAction: (String) -> Unit,
    onOpenModels: () -> Unit,
    onToggleMode: () -> Unit,
    onSelectReasoning: (String) -> Unit,
    onSwitchAgent: (AgentKind, CustomAgentProfile?) -> Unit,
    onNewChat: () -> Unit,
    onOpenSession: (ChatSessionSummary) -> Unit,
    onOpenSettings: () -> Unit,
    onPickCommand: (OpenCodeCommand) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }
    val query = searchQuery.trim()

    val modelLabel = when {
        activeCustomAgent != null -> selectedModel
            ?.takeIf { it.providerId == "custom:${activeCustomAgent.id}" }
            ?.displayName
            ?: activeCustomAgent.defaultModel.ifBlank { activeCustomAgent.displayName }
        else -> selectedModel?.takeIf { it.providerId == activeAgent.id || !it.providerId.startsWith("custom:") }?.displayName
            ?: "${activeAgent.displayName} (Default)"
    }
    val reasoningOptions = when {
        selectedModel?.variants?.isNotEmpty() == true -> listOf("Auto") + selectedModel.variants
        selectedModel?.supportsReasoning == true -> listOf("Auto", "Low", "Medium", "High")
        else -> emptyList()
    }
    val filteredSessions = remember(sessions, query) {
        if (query.isEmpty()) sessions else sessions.filter { it.title.contains(query, ignoreCase = true) }
    }
    val filteredCommands = remember(commands, query) {
        if (query.isEmpty()) commands else commands.filter {
            it.name.contains(query, ignoreCase = true) || it.description.contains(query, ignoreCase = true)
        }
    }
    val showCommands = activeCustomAgent == null && activeAgent == AgentKind.OPENCODE
    val paletteActions = remember(hasVariants) { openCodePaletteActions(hasVariants) }
    val filteredPalette = remember(paletteActions, query) {
        if (query.isEmpty()) {
            paletteActions
        } else {
            paletteActions.filter {
                it.title.contains(query, ignoreCase = true) || it.category.contains(query, ignoreCase = true)
            }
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
                .heightIn(max = 640.dp)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "OpenCode",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Commands, models, mode and chats",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = OneCoreTokens.Radii.Pill,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = if (agentMode == "plan") "Plan mode" else "Build mode",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search chats and commands") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = OneCoreTokens.Radii.Card,
                modifier = Modifier.fillMaxWidth(),
            )

            if (filteredPalette.isEmpty()) {
                Text(
                    text = "No actions match \"$query\"",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                filteredPalette.groupBy { it.category }.forEach { (category, actions) ->
                    ControlMenuLabel(category)
                    actions.forEach { action ->
                        Surface(
                            onClick = { onPaletteAction(action.id) },
                            shape = OneCoreTokens.Radii.Card,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.size(10.dp))
                                Text(
                                    text = action.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (action.slash != null) {
                                    Text(
                                        text = "/${action.slash}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ControlMenuLabel("Model")
            Surface(
                onClick = onOpenModels,
                shape = OneCoreTokens.Radii.Card,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Hub, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.size(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = modelLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${activeAgent.displayName} · $reasoningLevel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = "Choose model", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            ControlMenuLabel("Mode")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ControlMenuPill("Build", agentMode == "build") { if (agentMode != "build") onToggleMode() }
                ControlMenuPill("Plan", agentMode == "plan") { if (agentMode != "plan") onToggleMode() }
            }

            if (reasoningOptions.size > 1) {
                ControlMenuLabel("Reasoning")
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    reasoningOptions.forEach { option ->
                        ControlMenuPill(option, reasoningLevel == option) {
                            if (reasoningLevel != option) onSelectReasoning(option)
                        }
                    }
                }
            }

            ControlMenuLabel("Agents")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AgentKind.entries.filter { it != AgentKind.CUSTOM }.forEach { kind ->
                    val selected = activeCustomAgent == null && activeAgent == kind
                    ControlMenuPill(kind.displayName, selected) {
                        if (!selected) onSwitchAgent(kind, null)
                    }
                }
                customAgents.forEach { custom ->
                    val selected = activeCustomAgent?.id == custom.id
                    ControlMenuPill(custom.displayName, selected) {
                        if (!selected) onSwitchAgent(AgentKind.CUSTOM, custom)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ControlMenuLabel("Chats")
                TextButton(onClick = onNewChat) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("New")
                }
            }
            if (filteredSessions.isEmpty()) {
                Text(
                    text = if (query.isEmpty()) "No saved chats yet" else "No chats match \"$query\"",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                filteredSessions.take(10).forEach { session ->
                    val isCurrent = session.id == currentSessionId
                    Surface(
                        onClick = { onOpenSession(session) },
                        shape = OneCoreTokens.Radii.Card,
                        color = if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        border = BorderStroke(1.dp, if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (isCurrent) Icons.Rounded.CheckCircle else Icons.Rounded.ChatBubbleOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.size(10.dp))
                            Text(
                                text = session.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (showCommands) {
                ControlMenuLabel("Commands")
                if (commandsLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else if (filteredCommands.isEmpty()) {
                    Text(
                        text = if (query.isEmpty()) "No commands available" else "No commands match \"$query\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    filteredCommands.take(12).forEach { command ->
                        Surface(
                            onClick = { onPickCommand(command) },
                            shape = OneCoreTokens.Radii.Card,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Terminal,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.size(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "/${command.name}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (command.description.isNotBlank()) {
                                        Text(
                                            text = command.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Surface(
                onClick = onOpenSettings,
                shape = OneCoreTokens.Radii.Card,
                color = Color.Transparent,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.size(10.dp))
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ControlMenuLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun ControlMenuPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = OneCoreTokens.Radii.Pill,
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPickerSheet(
    models: List<ModelOption>,
    integrations: List<OpenCodeIntegration>,
    isLoading: Boolean,
    selected: ModelOption?,
    reasoningLevel: String,
    onSelectReasoning: (String) -> Unit,
    onSelect: (ModelOption?, Boolean) -> Unit,
    onConnectProviderKey: suspend (String, String) -> Result<Unit>,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember { mutableStateOf(0) } // 0 = Models, 1 = Providers (300+)
    var searchQuery by remember { mutableStateOf("") }
    var inspectingModel by remember { mutableStateOf<ModelOption?>(null) }
    var connectingProvider by remember { mutableStateOf<OpenCodeIntegration?>(null) }
    var apiKeyInput by remember { mutableStateOf("") }
    var connectError by remember { mutableStateOf<String?>(null) }
    var connectingBusy by remember { mutableStateOf(false) }
    val sheetScope = rememberCoroutineScope()

    val pickerContext = LocalContext.current
    val pickerPrefs = remember(pickerContext) {
        pickerContext.getSharedPreferences("onecore_ui", android.content.Context.MODE_PRIVATE)
    }
    fun modelKey(m: ModelOption): String = "${m.providerId}/${m.modelId}"
    var favoriteKeys by remember {
        mutableStateOf<Set<String>>(
            pickerPrefs.getStringSet("favorite_models", emptySet())?.toSet() ?: emptySet()
        )
    }
    var recentKeys by remember {
        mutableStateOf(
            pickerPrefs.getString("recent_models", "").orEmpty()
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        )
    }
    fun rememberRecent(m: ModelOption) {
        val key = modelKey(m)
        val updated = (listOf(key) + recentKeys.filter { it != key }).take(6)
        recentKeys = updated
        pickerPrefs.edit().putString("recent_models", updated.joinToString(",")).apply()
    }
    fun toggleFavorite(m: ModelOption) {
        val key = modelKey(m)
        val updated = if (key in favoriteKeys) favoriteKeys - key else favoriteKeys + key
        favoriteKeys = updated
        pickerPrefs.edit().putStringSet("favorite_models", updated).apply()
    }
    val recentModels = remember(models, recentKeys) {
        recentKeys.mapNotNull { key -> models.firstOrNull { modelKey(it) == key } }
    }
    val favoriteModels = remember(models, favoriteKeys) {
        models.filter { modelKey(it) in favoriteKeys }
    }

    val filteredModels = remember(models, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) models else models.filter {
            it.displayName.contains(q, ignoreCase = true) || it.providerId.contains(q, ignoreCase = true)
        }
    }
    val displayedModels = remember(filteredModels, favoriteKeys) {
        filteredModels.sortedByDescending { modelKey(it) in favoriteKeys }
    }
    val filteredProviders = remember(integrations, searchQuery) {
        val q = searchQuery.trim()
        val aliases = mapOf(
            "openai" to listOf("gpt", "chatgpt"),
            "anthropic" to listOf("claude"),
            "google" to listOf("gemini", "palm", "vertex"),
            "xai" to listOf("grok"),
            "meta" to listOf("llama"),
            "mistral" to listOf("mistral"),
            "deepseek" to listOf("deepseek", "r1"),
            "groq" to listOf("groq", "llama"),
        )
        val base = if (q.isEmpty()) {
            integrations
        } else {
            integrations.filter { p ->
                p.name.contains(q, ignoreCase = true) ||
                    p.id.contains(q, ignoreCase = true) ||
                    aliases.any { (key, words) ->
                        (p.id.contains(key, ignoreCase = true) || p.name.contains(key, ignoreCase = true)) &&
                            words.any { it.contains(q, ignoreCase = true) }
                    }
            }
        }
        base.sortedWith(
            compareByDescending<OpenCodeIntegration> { it.isConnected }
                .thenBy { it.name.lowercase() }
        )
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
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val subModel = inspectingModel
            if (subModel != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = { inspectingModel = null },
                        shape = OneCoreTokens.Radii.Pill,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowBackIosNew,
                                contentDescription = "Back",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Models",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    Text(
                        text = subModel.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Surface(
                        onClick = onDismiss,
                        shape = OneCoreTokens.Radii.Pill,
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Text(
                            text = "Done",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }

                Text(
                    text = "THINKING LEVEL",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                )

                val subLevels = if (subModel.variants.isNotEmpty()) {
                    listOf("Auto") + subModel.variants
                } else {
                    listOf("Auto", "Low", "Medium", "High")
                }
                val isCurrentModel = selected?.modelId == subModel.modelId && selected.providerId == subModel.providerId
                val activeLevel = if (isCurrentModel && reasoningLevel in subLevels) reasoningLevel else "Auto"

                Surface(
                    shape = OneCoreTokens.Radii.Card,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        subLevels.forEachIndexed { idx, level ->
                            val isLevelActive = level == activeLevel
                            val subtitle = when (level.lowercase()) {
                                "auto" -> "Recommended default for ${subModel.displayName}"
                                "low" -> "Fastest response with light reasoning"
                                "medium" -> "Balanced speed and reasoning depth"
                                "high" -> "Maximum reasoning depth"
                                else -> "${subModel.displayName} $level mode"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectReasoning(level)
                                        rememberRecent(subModel)
                                        onSelect(subModel, true)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = level,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isLevelActive) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isLevelActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (isLevelActive) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            if (idx < subLevels.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Models & Thinking Level", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Surface(
                        onClick = onDismiss,
                        shape = OneCoreTokens.Radii.Pill,
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Text(
                            text = "Done",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("Models (${models.size})", "Providers (${integrations.size})").forEachIndexed { idx, label ->
                        val active = activeTab == idx
                        Surface(
                            onClick = { activeTab = idx },
                            shape = OneCoreTokens.Radii.Pill,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.padding(vertical = 9.dp),
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(if (activeTab == 0) "Search models..." else "Search providers...") },
                    singleLine = true,
                    shape = OneCoreTokens.Radii.Input,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(36.dp)) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                if (activeTab == 0 && searchQuery.isBlank() && (favoriteModels.isNotEmpty() || recentModels.isNotEmpty())) {
                    val quickPicks = (favoriteModels + recentModels).distinctBy { modelKey(it) }.take(10)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "QUICK PICKS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            quickPicks.forEach { m ->
                                val isFav = modelKey(m) in favoriteKeys
                                Surface(
                                    onClick = {
                                        rememberRecent(m)
                                        onSelect(m, true)
                                    },
                                    shape = OneCoreTokens.Radii.Pill,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        if (isFav) {
                                            Icon(
                                                imageVector = Icons.Rounded.Star,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                        Text(
                                            text = m.displayName,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 150.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

            connectingProvider?.let { target ->
                Surface(
                    shape = OneCoreTokens.Radii.Card,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Connect ${target.name}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it },
                            placeholder = { Text("Paste ${target.name} API key") },
                            singleLine = true,
                            shape = OneCoreTokens.Radii.Input,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (connectError != null) {
                            Text(connectError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    connectingProvider = null
                                    apiKeyInput = ""
                                    connectError = null
                                },
                                shape = OneCoreTokens.Radii.Pill,
                            ) { Text("Cancel") }
                            Surface(
                                onClick = {
                                    if (apiKeyInput.isNotBlank() && !connectingBusy) {
                                        connectingBusy = true
                                        connectError = null
                                        sheetScope.launch {
                                            val res = onConnectProviderKey(target.id, apiKeyInput)
                                            connectingBusy = false
                                            if (res.isSuccess) {
                                                connectingProvider = null
                                                apiKeyInput = ""
                                                activeTab = 0
                                            } else {
                                                connectError = res.exceptionOrNull()?.message ?: "Failed to connect key"
                                            }
                                        }
                                    }
                                },
                                shape = OneCoreTokens.Radii.Pill,
                                color = MaterialTheme.colorScheme.primary,
                            ) {
                                Text(
                                    text = if (connectingBusy) "Saving..." else "Save Key",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (isLoading && models.isEmpty() && integrations.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        text = "Loading models & providers from OpenCode...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (activeTab == 0) {
                if (filteredModels.isEmpty()) {
                    Text(
                        text = if (models.isEmpty()) "No models loaded yet. Tap Retry or connect a provider." else "No matching models.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = onRetry, shape = OneCoreTokens.Radii.Pill) {
                        Text("Retry")
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().height(300.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(displayedModels, key = { "${it.providerId}/${it.modelId}" }) { m ->
                            val isSel = selected?.modelId == m.modelId && selected.providerId == m.providerId
                            val hasLevels = m.variants.isNotEmpty() || m.supportsReasoning
                            Surface(
                                onClick = {
                                    if (hasLevels) {
                                        inspectingModel = m
                                    } else {
                                        rememberRecent(m)
                                        onSelect(m, true)
                                    }
                                },
                                shape = OneCoreTokens.Radii.Card,
                                color = if (isSel) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(m.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(m.providerId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        IconButton(
                                            onClick = { toggleFavorite(m) },
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Star,
                                                contentDescription = if (modelKey(m) in favoriteKeys) "Remove favorite" else "Favorite model",
                                                tint = if (modelKey(m) in favoriteKeys) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        if (isSel) {
                                            Surface(shape = OneCoreTokens.Radii.Pill, color = MaterialTheme.colorScheme.primary) {
                                                Text(
                                                    text = reasoningLevel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        if (m.supportsReasoning && !isSel) {
                                            Surface(shape = OneCoreTokens.Radii.Pill, color = MaterialTheme.colorScheme.surface) {
                                                Text(
                                                    text = "Thinking",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        if (m.isFree) {
                                            Surface(shape = OneCoreTokens.Radii.Pill, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)) {
                                                Text(
                                                    text = "Free",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        if (hasLevels) {
                                            Icon(
                                                imageVector = Icons.Rounded.ChevronRight,
                                                contentDescription = "Choose thinking level",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (filteredProviders.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (integrations.isEmpty()) "Providers are still loading..." else "No providers match \"$searchQuery\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        if (integrations.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Try \"gpt\", \"claude\", \"gemini\" or \"grok\".",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 4.dp),
                ) {
                    items(filteredProviders, key = { it.id }) { p ->
                        Surface(
                            onClick = {
                                if (p.supportsKey) {
                                    connectingProvider = p
                                    apiKeyInput = ""
                                    connectError = null
                                }
                            },
                            shape = OneCoreTokens.Radii.Card,
                            color = if (p.isConnected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, if (p.isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = p.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = p.id,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Surface(
                                    shape = OneCoreTokens.Radii.Pill,
                                    color = if (p.isConnected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface,
                                ) {
                                    Text(
                                        text = when {
                                            p.isConnected -> "Connected"
                                            p.supportsKey -> "Add Key"
                                            else -> "OAuth"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (p.isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                                Icon(
                                    imageVector = if (p.supportsKey) Icons.Rounded.Add else Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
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
private fun GeneratedFileActionCard(filePath: String) {
    val context = LocalContext.current
    val file = remember(filePath) { java.io.File(filePath) }
    val isApk = remember(filePath) { file.name.endsWith(".apk", ignoreCase = true) }
    val sizeLabel = remember(filePath) {
        val bytes = file.length()
        when {
            bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> "${bytes / 1024L} KB"
            else -> "$bytes B"
        }
    }

    Surface(
        shape = OneCoreTokens.Radii.Card,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (isApk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = OneCoreTokens.Radii.Card,
                color = if (isApk) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isApk) Icons.Rounded.InstallMobile else Icons.Rounded.InsertDriveFile,
                        contentDescription = null,
                        tint = if (isApk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (isApk) "Android Package · $sizeLabel" else "Generated File · $sizeLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                onClick = {
                    runCatching {
                        if (isApk && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                            !context.packageManager.canRequestPackageInstalls()
                        ) {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:${context.packageName}"),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            return@runCatching
                        }
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        val mime = if (isApk) {
                            "application/vnd.android.package-archive"
                        } else {
                            android.webkit.MimeTypeMap.getSingleton()
                                .getMimeTypeFromExtension(file.extension.lowercase())
                                ?: "application/octet-stream"
                        }
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mime)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(Intent.createChooser(intent, if (isApk) "Install APK" else "Open File").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure { err ->
                        android.widget.Toast.makeText(context, "Unable to open file: ${err.message}", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                shape = OneCoreTokens.Radii.Pill,
                color = MaterialTheme.colorScheme.primary,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (isApk) "Install" else "Open",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Icon(
                        imageVector = Icons.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

/** Human-readable summary of a question form answer, used as a normal chat message. */
private fun questionAnswerSummary(question: PendingQuestion, answers: Map<String, Any?>): String {
    return question.fields.mapNotNull { field ->
        val value = answers[field.key] ?: return@mapNotNull null
        val text = when (value) {
            is Boolean -> if (value) "Yes" else "No"
            is Collection<*> -> value.mapNotNull { item ->
                val raw = item?.toString().orEmpty()
                if (raw.isBlank()) null else field.options.firstOrNull { it.value == raw || it.label == raw }?.label ?: raw
            }.joinToString(", ")
            else -> {
                val raw = value.toString()
                field.options.firstOrNull { it.value == raw || it.label == raw }?.label ?: raw
            }
        }.trim()
        if (text.isBlank()) null else {
            val title = field.title.ifBlank { field.description }.ifBlank { field.key }
            "$title: $text"
        }
    }.joinToString("\n")
}

@Composable
private fun PendingQuestionSlot(
    question: PendingQuestion?,
    isSending: Boolean,
    errorText: String?,
    onAnswer: (PendingQuestion, Map<String, Any?>) -> Unit,
    onSkip: (PendingQuestion) -> Unit,
) {
    if (question == null) return
    QuestionAnswerCard(
        question = question,
        isSending = isSending,
        errorText = errorText,
        onSubmit = { answers -> onAnswer(question, answers) },
        onSkip = { onSkip(question) },
    )
}

@Composable
private fun QuestionAnswerCard(
    question: PendingQuestion,
    isSending: Boolean,
    errorText: String?,
    onSubmit: (Map<String, Any?>) -> Unit,
    onSkip: () -> Unit,
) {
    val selections = remember(question.formId) { mutableStateMapOf<String, Any?>() }
    val customTexts = remember(question.formId) { mutableStateMapOf<String, String>() }

    fun multiValues(key: String): List<String> =
        (selections[key] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()

    fun toggleMulti(key: String, value: String) {
        val next = multiValues(key).toMutableList()
        if (next.contains(value)) next.remove(value) else next.add(value)
        selections[key] = next
    }

    val missingRequired = question.fields.any { field ->
        if (!field.required) {
            false
        } else {
            val custom = customTexts[field.key]?.trim().orEmpty()
            when (field.type) {
                "multiselect" -> multiValues(field.key).isEmpty() && custom.isEmpty()
                "boolean" -> selections[field.key] == null
                else -> custom.isEmpty() && (selections[field.key] as? String).isNullOrBlank()
            }
        }
    }

    fun submit() {
        val out = LinkedHashMap<String, Any?>()
        question.fields.forEach { field ->
            val custom = customTexts[field.key]?.trim().orEmpty()
            when (field.type) {
                "multiselect" -> {
                    val values = multiValues(field.key).toMutableList()
                    if (custom.isNotEmpty() && !values.contains(custom)) values.add(custom)
                    out[field.key] = values
                }
                "boolean" -> out[field.key] = selections[field.key] as? Boolean ?: false
                "integer" -> {
                    val raw = if (custom.isNotEmpty()) custom else (selections[field.key] as? String).orEmpty()
                    out[field.key] = raw.toIntOrNull() ?: raw.toDoubleOrNull() ?: raw
                }
                "number" -> {
                    val raw = if (custom.isNotEmpty()) custom else (selections[field.key] as? String).orEmpty()
                    out[field.key] = raw.toDoubleOrNull() ?: raw
                }
                else -> out[field.key] = if (custom.isNotEmpty()) custom else (selections[field.key] as? String).orEmpty()
            }
        }
        onSubmit(out)
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = OneCoreTokens.Radii.Card,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 380.dp)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = question.title.takeIf { it.isNotBlank() && !it.equals("Questions", ignoreCase = true) }
                    ?: "Question from OpenCode",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
            question.fields.forEach { field ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (field.title.isNotBlank()) {
                        Text(
                            text = field.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (field.description.isNotBlank()) {
                        Text(
                            text = field.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when {
                        field.type == "boolean" -> {
                            QuestionChoiceRow("Yes", "", selections[field.key] == true) {
                                selections[field.key] = true
                            }
                            QuestionChoiceRow("No", "", selections[field.key] == false) {
                                selections[field.key] = false
                            }
                        }
                        field.options.isNotEmpty() -> {
                            field.options.forEach { option: QuestionOption ->
                                val selected = if (field.type == "multiselect") {
                                    multiValues(field.key).contains(option.value)
                                } else {
                                    selections[field.key] == option.value
                                }
                                QuestionChoiceRow(option.label, option.description, selected) {
                                    if (field.type == "multiselect") {
                                        toggleMulti(field.key, option.value)
                                    } else {
                                        selections[field.key] = option.value
                                    }
                                }
                            }
                            if (field.allowCustom) {
                                OutlinedTextField(
                                    value = customTexts[field.key].orEmpty(),
                                    onValueChange = { customTexts[field.key] = it },
                                    placeholder = { Text("Or type your own answer") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        else -> {
                            OutlinedTextField(
                                value = customTexts[field.key].orEmpty(),
                                onValueChange = { customTexts[field.key] = it },
                                placeholder = {
                                    Text(if (field.type == "number" || field.type == "integer") "Type a number" else "Type your answer")
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
            if (!errorText.isNullOrBlank()) {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onSkip, enabled = !isSending) { Text("Skip") }
                Spacer(Modifier.size(8.dp))
                Button(onClick = { submit() }, enabled = !isSending && !missingRequired) {
                    if (isSending) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Submit")
                    }
                }
            }
        }
    }
}

@Composable
private fun QuestionChoiceRow(
    label: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = OneCoreTokens.Radii.Card,
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (selected) "\u2713" else "\u25cb",
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column {
                Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                if (description.isNotBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
