package ai.onecore.feature.chat

import ai.onecore.core.design.ModuleInstallAction
import ai.onecore.core.design.OneCoreMarkdownText
import ai.onecore.core.design.OneCoreTokens
import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.AgentStep
import ai.onecore.core.orchestrator.BridgeCatalog
import ai.onecore.core.orchestrator.BridgeProcessManager
import ai.onecore.core.orchestrator.ChatHistoryRepository
import ai.onecore.core.orchestrator.ChatMessage
import ai.onecore.core.orchestrator.ManagedModuleId
import ai.onecore.core.orchestrator.ManagedModuleInfo
import ai.onecore.core.orchestrator.ModelOption
import ai.onecore.core.orchestrator.ModuleInstallState
import ai.onecore.core.orchestrator.ModuleManager
import ai.onecore.core.orchestrator.OneCoreOrchestrator
import ai.onecore.core.orchestrator.OrchestratorEvent
import ai.onecore.core.orchestrator.TaskStepState
import ai.onecore.core.vault.CapabilityManifest
import ai.onecore.core.vault.GitHubSignInSheet
import ai.onecore.core.vault.TokenRequestPayload
import ai.onecore.core.vault.TokenRequestSheet
import ai.onecore.core.vault.VaultRepository
import ai.onecore.feature.browser.ObscuraBrowserSheet
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OneCoreChatScreen(
    vault: VaultRepository,
    bridge: BridgeProcessManager,
    moduleManager: ModuleManager,
    historyRepo: ChatHistoryRepository? = null,
    orchestrator: OneCoreOrchestrator = remember(bridge) { OneCoreOrchestrator(bridge) },
) {
    val context = LocalContext.current
    val resolvedHistoryRepo = historyRepo ?: remember(context) { ChatHistoryRepository(context.applicationContext) }
    val manifest by vault.manifest.collectAsState()
    val moduleInfos by moduleManager.modules.collectAsState()
    val savedSessions by resolvedHistoryRepo.sessions.collectAsState()
    var activeAgent by remember { mutableStateOf(AgentKind.OPENCODE) }
    var selectedModel by remember { mutableStateOf<ModelOption?>(null) }
    var reasoningLevel by remember { mutableStateOf("Auto") }
    var availableModels by remember { mutableStateOf<List<ModelOption>>(emptyList()) }
    var modelsLoading by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var currentSessionId by remember { mutableStateOf(resolvedHistoryRepo.newSessionId()) }
    var input by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val liveSteps = remember { mutableStateListOf<AgentStep>() }
    var isRunning by remember { mutableStateOf(false) }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showSetupSheet by remember { mutableStateOf(false) }
    var showObscuraSheet by remember { mutableStateOf(false) }
    var showGitHubSignIn by remember { mutableStateOf(false) }
    var pendingTokenRequest by remember { mutableStateOf<TokenRequestPayload?>(null) }

    val uiPrefs = remember(context) { context.getSharedPreferences("onecore_ui", android.content.Context.MODE_PRIVATE) }
    LaunchedEffect(Unit) {
        val dismissed = uiPrefs.getBoolean("setup_dismissed", false)
        val hasCore = moduleManager.isInstalled(ManagedModuleId.LINUX_ENV) && moduleManager.isInstalled(ManagedModuleId.OPENCODE)
        if (!dismissed && !hasCore) {
            showSetupSheet = true
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(messages.size, liveSteps.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    fun loadModels() {
        modelsLoading = true
        scope.launch {
            availableModels = BridgeCatalog.fetchOpenCodeModels(bridge)
            modelsLoading = false
        }
    }

    fun startNewChat() {
        messages.clear()
        liveSteps.clear()
        currentSessionId = resolvedHistoryRepo.newSessionId()
    }

    fun sendCurrentMessage() {
        val text = input.trim()
        if (text.isEmpty() || isRunning) return
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        input = ""
        messages.add(ChatMessage(isUser = true, agent = activeAgent, text = text))
        liveSteps.clear()
        isRunning = true
        val sessionIdForRun = currentSessionId
        scope.launch {
            resolvedHistoryRepo.saveSession(sessionIdForRun, activeAgent, messages.toList())
            orchestrator.dispatch(activeAgent, text, manifest, selectedModel, reasoningLevel) { vault.getToken(it) }.collect { event ->
                when (event) {
                    is OrchestratorEvent.StepUpdate -> {
                        val idx = liveSteps.indexOfFirst { it.id == event.step.id }
                        if (idx >= 0) liveSteps[idx] = event.step else liveSteps.add(event.step)
                    }
                    is OrchestratorEvent.ContentDelta -> Unit
                    is OrchestratorEvent.NeedsToken -> {
                        pendingTokenRequest = TokenRequestPayload(
                            requestId = "${event.provider}-${System.currentTimeMillis()}",
                            provider = event.provider,
                            accountLabel = "default",
                            reason = event.reason,
                            scopes = listOf("api"),
                        )
                    }
                    is OrchestratorEvent.Completed -> {
                        liveSteps.clear()
                        messages.add(event.finalMessage)
                        resolvedHistoryRepo.saveSession(sessionIdForRun, activeAgent, messages.toList())
                        isRunning = false
                    }
                }
            }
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
                    Text(
                        text = "OneCore",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(4.dp))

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

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Agents",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                        AgentKind.entries.forEach { kind ->
                            NavigationDrawerItem(
                                label = { Text(kind.displayName) },
                                icon = { Icon(Icons.Rounded.Hub, contentDescription = null) },
                                selected = kind == activeAgent,
                                onClick = {
                                    activeAgent = kind
                                    scope.launch { drawerState.close() }
                                },
                            )
                        }

                        Text(
                            text = "Tools",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                        NavigationDrawerItem(
                            label = { Text("Obscura Browser") },
                            icon = { Icon(Icons.Rounded.Language, contentDescription = null) },
                            selected = false,
                            onClick = {
                                if (moduleManager.isInstalled(ManagedModuleId.OBSCURA)) {
                                    scope.launch { drawerState.close() }
                                    showObscuraSheet = true
                                } else {
                                    moduleManager.installOrUpdate(ManagedModuleId.OBSCURA)
                                }
                            },
                            badge = {
                                val info = moduleInfos.firstOrNull { it.module == ManagedModuleId.OBSCURA }
                                if (info != null) {
                                    ModuleStateBadge(info = info) { moduleManager.installOrUpdate(ManagedModuleId.OBSCURA) }
                                }
                            },
                            colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
                        )

                        if (savedSessions.isNotEmpty()) {
                            Text(
                                text = "History",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                            savedSessions.forEach { session ->
                                NavigationDrawerItem(
                                    label = {
                                        Text(
                                            text = session.title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    icon = { Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null) },
                                    selected = session.id == currentSessionId && messages.isNotEmpty(),
                                    onClick = {
                                        scope.launch {
                                            val loaded = resolvedHistoryRepo.loadMessages(session.id)
                                            messages.clear()
                                            messages.addAll(loaded)
                                            liveSteps.clear()
                                            currentSessionId = session.id
                                            activeAgent = session.agent
                                            drawerState.close()
                                        }
                                    },
                                    badge = {
                                        IconButton(
                                            onClick = { scope.launch { resolvedHistoryRepo.deleteSession(session.id) } },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Close,
                                                contentDescription = "Delete chat",
                                                modifier = Modifier.size(16.dp),
                                            )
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
                OneCoreTopBar(
                    activeAgent = activeAgent,
                    selectedModel = selectedModel,
                    reasoningLevel = reasoningLevel,
                    onOpenMenu = { scope.launch { drawerState.open() } },
                    onOpenModels = {
                        showModelSheet = true
                        loadModels()
                    },
                    onNewChat = {
                        startNewChat()
                    },
                )
            },
            bottomBar = {
                OneCoreComposer(
                    value = input,
                    onValueChange = { input = it },
                    enabled = !isRunning && input.isNotBlank(),
                    activeAgent = activeAgent,
                    onSend = ::sendCurrentMessage,
                )
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (messages.isEmpty()) {
                    val coreReady = moduleInfos.any { it.module == ManagedModuleId.OPENCODE && it.state is ModuleInstallState.Installed }
                    EmptyWorkspaceState(
                        activeAgent = activeAgent,
                        showSetupBanner = !coreReady,
                        onSelectAgent = { activeAgent = it },
                        onOpenSetup = { showSetupSheet = true },
                        onQuickPrompt = { prompt ->
                            input = prompt
                            sendCurrentMessage()
                        },
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            MessageBubble(msg = msg)
                        }
                        if (liveSteps.isNotEmpty()) {
                            item(key = "live-steps") {
                                ManusTaskTimelineCard(steps = liveSteps.toList(), initiallyExpanded = true)
                            }
                        } else if (isRunning) {
                            item(key = "typing-pill") {
                                Surface(
                                    shape = OneCoreTokens.Radii.Pill,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                        Text(
                                            text = "Thinking...",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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

    if (showSettingsSheet) {
        SettingsSheet(
            activeAgent = activeAgent,
            manifest = manifest,
            moduleInfos = moduleInfos,
            onSelectAgent = { activeAgent = it },
            onInstallOrUpdateModule = { moduleManager.installOrUpdate(it) },
            onCheckUpdates = { moduleManager.checkUpdates() },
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
            onDismiss = { showSettingsSheet = false },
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

    if (showModelSheet) {
        ModelPickerSheet(
            models = availableModels,
            isLoading = modelsLoading,
            selected = selectedModel,
            reasoningLevel = reasoningLevel,
            onSelectReasoning = { reasoningLevel = it },
            onSelect = {
                selectedModel = it
                showModelSheet = false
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
}

@Composable
private fun OneCoreTopBar(
    activeAgent: AgentKind,
    selectedModel: ModelOption?,
    reasoningLevel: String,
    onOpenMenu: () -> Unit,
    onOpenModels: () -> Unit,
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
                                text = selectedModel?.displayName ?: "Big Pickle (Default)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${activeAgent.displayName} · $reasoningLevel",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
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
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    activeAgent: AgentKind,
    onSend: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    placeholder = { Text("Message ${activeAgent.displayName}...") },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (enabled) onSend() }),
                    shape = OneCoreTokens.Radii.Input,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = onSend,
                    enabled = enabled,
                    shape = OneCoreTokens.Radii.Pill,
                    color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.ArrowUpward,
                            contentDescription = "Send",
                            tint = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessage) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (msg.isUser) Alignment.End else Alignment.Start,
    ) {
        if (!msg.isUser && msg.steps.isNotEmpty()) {
            ManusTaskTimelineCard(steps = msg.steps, initiallyExpanded = false)
            Spacer(modifier = Modifier.height(6.dp))
        }
        Surface(
            shape = OneCoreTokens.Radii.Squircle,
            color = if (msg.isUser) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceVariant,
            border = if (msg.isUser) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            if (msg.isUser) {
                Text(
                    text = msg.text,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            } else {
                OneCoreMarkdownText(
                    markdown = msg.text,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun ManusTaskTimelineCard(steps: List<AgentStep>, initiallyExpanded: Boolean) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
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
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                Text(
                    text = "${steps.size} execution steps",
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
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = if (step.state == TaskStepState.COMPLETED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp).size(14.dp),
                            )
                            Column {
                                Text(step.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                Text(step.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    activeAgent: AgentKind,
    showSetupBanner: Boolean,
    onSelectAgent: (AgentKind) -> Unit,
    onOpenSetup: () -> Unit,
    onQuickPrompt: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Text("OneCore", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Choose an agent to start a conversation.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(20.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AgentKind.entries.forEach { kind ->
                val selected = kind == activeAgent
                Surface(
                    onClick = { onSelectAgent(kind) },
                    shape = OneCoreTokens.Radii.Card,
                    color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(kind.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = kind.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            minLines = 2,
                            maxLines = 2,
                        )
                    }
                }
            }
        }

        if (showSetupBanner) {
            Spacer(modifier = Modifier.height(14.dp))
            Surface(
                onClick = onOpenSetup,
                shape = OneCoreTokens.Radii.Card,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Complete Workspace Setup", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Grant storage & install Linux + AI agents in one tap",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Quick Starters",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "Explain how this workspace is structured",
                "Write a clean Python script to parse JSON logs",
                "Help me debug a Kotlin Coroutines crash",
            ).forEach { starter ->
                Surface(
                    onClick = { onQuickPrompt(starter) },
                    shape = OneCoreTokens.Radii.Pill,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Text(
                        text = starter,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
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
private fun SettingsSheet(
    activeAgent: AgentKind,
    manifest: CapabilityManifest,
    moduleInfos: List<ManagedModuleInfo>,
    onSelectAgent: (AgentKind) -> Unit,
    onInstallOrUpdateModule: (ManagedModuleId) -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenObscura: () -> Unit,
    onRequestToken: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        onClick = onOpenSetup,
                        shape = OneCoreTokens.Radii.Pill,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = "Permissions",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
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

            Text("Modules & Agents", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text("Accounts & Token Vault", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

            manifest.providers.forEach { cred ->
                Surface(
                    onClick = { onRequestToken(cred.provider) },
                    shape = OneCoreTokens.Radii.Card,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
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

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPickerSheet(
    models: List<ModelOption>,
    isLoading: Boolean,
    selected: ModelOption?,
    reasoningLevel: String,
    onSelectReasoning: (String) -> Unit,
    onSelect: (ModelOption?) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
            Text("Models & Thinking Level", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("Auto", "Low", "Medium", "High", "Max").forEach { level ->
                    val active = level == reasoningLevel
                    Surface(
                        onClick = { onSelectReasoning(level) },
                        shape = OneCoreTokens.Radii.Pill,
                        color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = level,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
            if (isLoading && models.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        text = "Loading models from OpenCode bridge...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (models.isEmpty()) {
                Text(
                    text = "Install OpenCode in Settings to load built-in free and provider models.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onRetry, shape = OneCoreTokens.Radii.Pill) {
                    Text("Retry")
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(models, key = { "${it.providerId}/${it.modelId}" }) { m ->
                        val isSel = selected?.modelId == m.modelId && selected.providerId == m.providerId
                        Surface(
                            onClick = { onSelect(m) },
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
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (m.supportsReasoning) {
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
