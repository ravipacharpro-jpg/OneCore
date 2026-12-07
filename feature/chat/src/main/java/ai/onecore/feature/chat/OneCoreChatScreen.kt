package ai.onecore.feature.chat

import ai.onecore.core.design.OneCoreTokens
import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.AgentStep
import ai.onecore.core.orchestrator.ChatMessage
import ai.onecore.core.orchestrator.OneCoreOrchestrator
import ai.onecore.core.orchestrator.OrchestratorEvent
import ai.onecore.core.orchestrator.TaskStepState
import ai.onecore.core.vault.CapabilityManifest
import ai.onecore.core.vault.TokenRequestPayload
import ai.onecore.core.vault.TokenRequestSheet
import ai.onecore.core.vault.VaultRepository
import ai.onecore.feature.browser.ObscuraBrowserSheet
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OneCoreChatScreen(
    vault: VaultRepository,
    orchestrator: OneCoreOrchestrator = remember { OneCoreOrchestrator() },
) {
    val manifest by vault.manifest.collectAsState()
    var activeAgent by remember { mutableStateOf(AgentKind.OPENCODE) }
    var input by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val liveSteps = remember { mutableStateListOf<AgentStep>() }
    var isRunning by remember { mutableStateOf(false) }

    var showHubSheet by remember { mutableStateOf(false) }
    var showObscuraSheet by remember { mutableStateOf(false) }
    var pendingTokenRequest by remember { mutableStateOf<TokenRequestPayload?>(null) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(messages.size, liveSteps.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            OneCoreTopBar(
                activeAgent = activeAgent,
                githubConnected = manifest.providers.firstOrNull { it.provider == "github" }?.isConnected == true,
                onOpenHub = { showHubSheet = true },
                onOpenObscura = { showObscuraSheet = true },
                onQuickGitHub = {
                    pendingTokenRequest = TokenRequestPayload(
                        requestId = "gh-${System.currentTimeMillis()}",
                        provider = "github",
                        accountLabel = "personal",
                        reason = "Connect GitHub for repo access and CI builds",
                        scopes = listOf("repo", "workflow", "read:user"),
                    )
                },
            )
        },
        bottomBar = {
            OneCoreComposer(
                value = input,
                onValueChange = { input = it },
                enabled = !isRunning && input.isNotBlank(),
                activeAgent = activeAgent,
                onSend = {
                    val text = input.trim()
                    if (text.isEmpty() || isRunning) return@OneCoreComposer
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    input = ""
                    messages.add(ChatMessage(isUser = true, agent = activeAgent, text = text))
                    liveSteps.clear()
                    isRunning = true
                    scope.launch {
                        orchestrator.dispatch(activeAgent, text, manifest) { vault.getToken(it) }.collect { event ->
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
                                    isRunning = false
                                }
                            }
                        }
                    }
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
                EmptyWorkspaceState(
                    activeAgent = activeAgent,
                    manifest = manifest,
                    onSelectAgent = { activeAgent = it },
                    onConnectGitHub = {
                        pendingTokenRequest = TokenRequestPayload(
                            requestId = "gh-${System.currentTimeMillis()}",
                            provider = "github",
                            accountLabel = "personal",
                            reason = "Connect GitHub for repo access and CI builds",
                            scopes = listOf("repo", "workflow"),
                        )
                    },
                    onOpenObscura = { showObscuraSheet = true },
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
                    }
                }
            }
        }
    }

    if (showHubSheet) {
        AgentHubSheet(
            activeAgent = activeAgent,
            manifest = manifest,
            onSelectAgent = {
                activeAgent = it
                showHubSheet = false
            },
            onRequestToken = { provider ->
                showHubSheet = false
                pendingTokenRequest = TokenRequestPayload(
                    requestId = "$provider-${System.currentTimeMillis()}",
                    provider = provider,
                    accountLabel = "default",
                    reason = "Save $provider credential to OneCore Vault",
                    scopes = if (provider == "github") listOf("repo", "workflow") else listOf("api"),
                )
            },
            onDismiss = { showHubSheet = false },
        )
    }

    if (showObscuraSheet) {
        ObscuraBrowserSheet(onDismiss = { showObscuraSheet = false })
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
    githubConnected: Boolean,
    onOpenHub: () -> Unit,
    onOpenObscura: () -> Unit,
    onQuickGitHub: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("OneCore", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = activeAgent.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = onQuickGitHub,
                        shape = OneCoreTokens.Radii.Pill,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Code,
                                contentDescription = null,
                                tint = if (githubConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = if (githubConnected) "GitHub" else "Connect",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }

                    IconButton(onClick = onOpenObscura) {
                        Icon(Icons.Rounded.Language, contentDescription = "Obscura Browser")
                    }
                    IconButton(onClick = onOpenHub) {
                        Icon(Icons.Rounded.Hub, contentDescription = "Agents & Vault")
                    }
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
                    placeholder = { Text("Ask ${activeAgent.displayName}...") },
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
            Text(
                text = msg.text,
                color = if (msg.isUser) Color.White else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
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
    manifest: CapabilityManifest,
    onSelectAgent: (AgentKind) -> Unit,
    onConnectGitHub: () -> Unit,
    onOpenObscura: () -> Unit,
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
            text = "Unified workspace for OpenCode, Antigravity, GitHub, and Obscura.",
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
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(kind.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(2.dp))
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

        Spacer(modifier = Modifier.height(14.dp))
        Surface(
            shape = OneCoreTokens.Radii.Card,
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Capability Manifest", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(manifest.summaryLine(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(onClick = onConnectGitHub, shape = OneCoreTokens.Radii.Pill, color = MaterialTheme.colorScheme.surface) {
                        Text("GitHub Connect", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                    Surface(onClick = onOpenObscura, shape = OneCoreTokens.Radii.Pill, color = MaterialTheme.colorScheme.surface) {
                        Text("Obscura Browser", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentHubSheet(
    activeAgent: AgentKind,
    manifest: CapabilityManifest,
    onSelectAgent: (AgentKind) -> Unit,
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
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Agents & Vault", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            AgentKind.entries.forEach { kind ->
                Surface(
                    onClick = { onSelectAgent(kind) },
                    shape = OneCoreTokens.Radii.Card,
                    color = if (kind == activeAgent) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(kind.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(kind.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (kind == activeAgent) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text("Connected Accounts", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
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
                            text = if (cred.isConnected) "Connected" else "Connect",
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
