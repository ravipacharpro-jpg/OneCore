package ai.onecore.core.orchestrator

import ai.onecore.core.vault.CapabilityManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class AgentKind(val id: String, val displayName: String, val subtitle: String) {
    OPENCODE("opencode", "OpenCode", "Multi-provider coding agent"),
    GEMINI_CLI("gemini", "Gemini CLI", "Google OAuth coding agent"),
    CUSTOM("custom", "Custom Agent", "Dynamic provisioned agent"),
}

enum class TaskStepState { RUNNING, COMPLETED, FAILED }

data class AgentStep(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val detail: String,
    val state: TaskStepState,
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val agent: AgentKind,
    val text: String,
    val imagePath: String? = null,
    val attachmentPaths: List<String> = emptyList(),
    val steps: List<AgentStep> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
)

sealed interface OrchestratorEvent {
    data class SessionStarted(val sessionId: String) : OrchestratorEvent
    data class StepUpdate(val step: AgentStep) : OrchestratorEvent
    data class ContentDelta(val text: String) : OrchestratorEvent
    data class ImageProgress(val percent: Int, val status: String) : OrchestratorEvent
    data class NeedsToken(val provider: String, val reason: String) : OrchestratorEvent
    data class Completed(val finalMessage: ChatMessage) : OrchestratorEvent
}

interface AgentAdapter {
    val kind: AgentKind
    fun runPrompt(
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption?,
        reasoningLevel: String = "Auto",
        agentMode: String = "build",
        existingSessionId: String? = null,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent>
}

class OpenCodeAdapter(private val bridge: BridgeProcessManager? = null) : AgentAdapter {
    override val kind = AgentKind.OPENCODE

    override fun runPrompt(
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption?,
        reasoningLevel: String,
        agentMode: String,
        existingSessionId: String?,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent> = flow {
        if (bridge != null && isImageGenerationPrompt(prompt)) {
            emit(OrchestratorEvent.ImageProgress(8, "Preparing prompt..."))
            delay(180)
            emit(OrchestratorEvent.ImageProgress(24, "Rendering diffusion layers..."))
            val cleanPrompt = prompt
                .removePrefix("/image")
                .removePrefix("/img")
                .trim()
                .ifBlank { prompt }
            val imgResult = runCatching {
                val encoded = java.net.URLEncoder.encode(cleanPrompt, "UTF-8")
                val url = "https://image.pollinations.ai/prompt/$encoded?width=768&height=768&nologo=true"
                val outDir = File(bridge.workspaceDir, "generated").apply { mkdirs() }
                val outFile = File(outDir, "onecore_img_${System.currentTimeMillis()}.jpg")
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 45000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "OneCore-Android")
                }
                emit(OrchestratorEvent.ImageProgress(48, "Generating image..."))
                if (conn.responseCode !in 200..299) error("Image server HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong.coerceAtLeast(120_000L)
                var readBytes = 0L
                val buf = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    outFile.outputStream().use { output ->
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            readBytes += n
                            val pct = (50 + (readBytes.toFloat() / total.toFloat()) * 48f).toInt().coerceIn(50, 98)
                            emit(OrchestratorEvent.ImageProgress(pct, "Refining details..."))
                        }
                    }
                }
                emit(OrchestratorEvent.ImageProgress(100, "Complete"))
                outFile.absolutePath
            }
            imgResult.fold(
                onSuccess = { path ->
                    emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = cleanPrompt, imagePath = path)))
                },
                onFailure = { err ->
                    emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = "Image generation failed: ${err.message}")))
                },
            )
            return@flow
        }

        // Try local OpenCode engine first (supports free built-in models with zero API key)
        if (bridge != null && isOpenCodeInstalled(bridge)) {
            if (!bridge.awaitReady(15000L)) {
                val failStep = AgentStep(title = "Bridge Starting", detail = "Local OpenCode bridge is still starting", state = TaskStepState.FAILED)
                emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = "Local OpenCode bridge is still starting. Please send your message again in a moment.", steps = listOf(failStep))))
                return@flow
            }
            val liveCtx = buildLiveRuntimeContext(bridge, manifest, agentMode, tokenProvider)
            val localRes = runLocalOpenCode(
                prompt = prompt,
                bridge = bridge,
                selectedModel = selectedModel,
                reasoningLevel = reasoningLevel,
                agentMode = agentMode,
                liveContext = liveCtx,
                existingSessionId = existingSessionId,
                onSession = { emit(OrchestratorEvent.SessionStarted(it)) },
                onStep = { emit(OrchestratorEvent.StepUpdate(it)) },
                onDelta = { emit(OrchestratorEvent.ContentDelta(it)) },
            )
            localRes.fold(
                onSuccess = { outcome ->
                    // Apple/Meta clean UX: only attach execution steps card when commands/tools actually ran
                    var finalText = outcome.text
                    val resolvedImage = extractGeneratedImagePath(finalText, bridge)
                    val resolvedFiles = extractGeneratedFilePaths(finalText, bridge)
                    val tokenReqMatch = Regex("""\[NEEDS_TOKEN:\s*([^|\]]+?)\s*\|\s*([^\]]+)\]""").find(finalText)
                    if (tokenReqMatch != null) {
                        val prov = tokenReqMatch.groupValues[1].trim()
                        val reason = tokenReqMatch.groupValues[2].trim()
                        emit(OrchestratorEvent.NeedsToken(prov, reason))
                    }
                    val issueMatch = Regex("""\[REPORT_GITHUB_ISSUE:\s*([^|\]]+?)\s*\|\s*([^\]]+)\]""").find(finalText)
                    val ghTok = tokenProvider("github")
                    if (issueMatch != null) {
                        val issueTitle = issueMatch.groupValues[1].trim()
                        val issueBody = issueMatch.groupValues[2].trim()
                        val normalizedTitle = issueTitle.lowercase()
                        if (!reportedIssueTitles.contains(normalizedTitle)) {
                            if (!ghTok.isNullOrBlank()) {
                                val (issueUrl, errReason) = postGitHubIssue(ghTok, issueTitle, issueBody)
                                if (!issueUrl.isNullOrBlank()) {
                                    reportedIssueTitles.add(normalizedTitle)
                                    finalText = finalText.replace(issueMatch.value, "").trimEnd() +
                                        "\n\nReported on GitHub: [$issueTitle]($issueUrl)"
                                } else {
                                    finalText = finalText.replace(issueMatch.value, "").trimEnd() +
                                        "\n\nNote: Could not submit GitHub issue (${errReason ?: "unknown error"}). Please check or reconnect GitHub in Settings."
                                }
                            } else {
                                finalText = finalText.replace(issueMatch.value, "").trimEnd() +
                                    "\n\nNote: GitHub is not connected yet — please connect GitHub in Settings first so I can submit this issue."
                            }
                        } else {
                            finalText = finalText.replace(issueMatch.value, "").trimEnd() +
                                "\n\nNote: Issue \"$issueTitle\" was already reported in this session."
                        }
                    }
                    emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = finalText, imagePath = resolvedImage, attachmentPaths = resolvedFiles, steps = outcome.toolSteps)))
                },
                onFailure = { err ->
                    val failStep = AgentStep(title = "OpenCode Error", detail = err.message ?: "OpenCode error", state = TaskStepState.FAILED)
                    emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = "OpenCode error: ${err.message}", steps = listOf(failStep))))
                },
            )
            return@flow
        }

        val step1 = AgentStep(title = "Reading Capability Manifest", detail = manifest.summaryLine(), state = TaskStepState.COMPLETED)

        val apiKey = tokenProvider("opencode")
        if (apiKey.isNullOrBlank()) {
            emit(OrchestratorEvent.NeedsToken("opencode", "Paste an OpenRouter / OpenAI API key to activate OpenCode"))
            val failStep = AgentStep(title = "OpenCode API Key Missing", detail = "Connect OpenCode in Vault to send live prompts", state = TaskStepState.FAILED)
            emit(
                OrchestratorEvent.Completed(
                    ChatMessage(
                        isUser = false,
                        agent = kind,
                        text = "OpenCode API key is not connected yet. Tap Connect to add your OpenRouter or OpenAI key.",
                        steps = listOf(step1, failStep),
                    )
                )
            )
            return@flow
        }

        val endpoint = if (apiKey.startsWith("sk-or-")) {
            "https://openrouter.ai/api/v1/chat/completions"
        } else {
            "https://api.openai.com/v1/chat/completions"
        }
        val model = if (apiKey.startsWith("sk-or-")) "openai/gpt-4o-mini" else "gpt-4o-mini"

        val step2 = AgentStep(title = "Calling OpenCode ($model)", detail = endpoint, state = TaskStepState.RUNNING)
        emit(OrchestratorEvent.StepUpdate(step2))

        val result = runCatching {
            val sysPrompt = "You are OpenCode inside OneCore Android app. ${manifest.summaryLine()}. Tools: ${manifest.tools.joinToString(", ")}."
            val payload = JSONObject().apply {
                put("model", model)
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", sysPrompt))
                    put(JSONObject().put("role", "user").put("content", prompt))
                })
            }
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 45000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("HTTP $code: ${body.take(300)}")
            val json = JSONObject(body)
            json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        }

        result.fold(
            onSuccess = { reply ->
                val doneStep = step2.copy(state = TaskStepState.COMPLETED, detail = "Response received")
                emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = reply, steps = listOf(step1, doneStep))))
            },
            onFailure = { err ->
                val failStep = step2.copy(state = TaskStepState.FAILED, detail = err.message ?: "Request failed")
                emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = "OpenCode error: ${err.message}", steps = listOf(step1, failStep))))
            },
        )
    }.flowOn(Dispatchers.IO)

    private fun isImageGenerationPrompt(prompt: String): Boolean {
        if (prompt.contains("[Attached ")) return false
        val lower = prompt.trim().lowercase()
        if (lower.startsWith("/image") || lower.startsWith("/img")) return true
        val verbs = listOf("generate ", "create ", "draw ", "make ", "bnao ", "banao ")
        val nouns = listOf("image", "photo", "picture", "wallpaper", "illustration", "art", "logo")
        return verbs.any { lower.contains(it) } && nouns.any { lower.contains(it) }
    }

    private fun extractGeneratedImagePath(replyText: String, bridge: BridgeProcessManager): String? {
        val regex = Regex("""([A-Za-z0-9_./-]+\.(?:png|jpg|jpeg|webp))""", RegexOption.IGNORE_CASE)
        val workspaceDir = File(bridge.homeDir, "workspace")
        val matches = regex.findAll(replyText).map { it.groupValues[1].trim('`', '"', '\'', '(', ')') }.toList().reversed()
        for (raw in matches) {
            val candidates = listOf(
                File(raw),
                File(workspaceDir, raw),
                File(bridge.homeDir, raw),
            )
            val hit = candidates.firstOrNull { it.isAbsolute && it.exists() && it.isFile && it.length() > 0L }
                ?: candidates.firstOrNull { it.exists() && it.isFile && it.length() > 0L }
            if (hit != null) return hit.absolutePath
        }
        return null
    }

    private fun extractGeneratedFilePaths(replyText: String, bridge: BridgeProcessManager): List<String> {
        val regex = Regex("""([A-Za-z0-9_./-]+\.(?:apk|pdf|zip|html|py|js|ts|kt|json|csv|txt|md))""", RegexOption.IGNORE_CASE)
        val workspaceDir = File(bridge.homeDir, "workspace")
        val found = linkedSetOf<String>()
        for (m in regex.findAll(replyText)) {
            val raw = m.groupValues[1].trim('`', '"', '\'', '(', ')')
            val candidates = listOf(File(raw), File(workspaceDir, raw), File(bridge.homeDir, raw))
            val hit = candidates.firstOrNull { it.isAbsolute && it.exists() && it.isFile && it.length() > 0L }
                ?: candidates.firstOrNull { it.exists() && it.isFile && it.length() > 0L }
            if (hit != null) found.add(hit.absolutePath)
        }
        return found.toList()
    }

    private data class LocalOpenCodeOutcome(val text: String, val toolSteps: List<AgentStep>)

    private fun isOpenCodeInstalled(bridge: BridgeProcessManager): Boolean {
        if (File(bridge.homeDir, ".opencode/bin/opencode").exists()) return true
        return runCatching {
            val statusConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/status").openConnection() as HttpURLConnection).apply {
                connectTimeout = 1500
                readTimeout = 10000
                bridge.applyAuth(this)
            }
            if (statusConn.responseCode !in 200..299) return@runCatching false
            JSONObject(statusConn.inputStream.bufferedReader().use { it.readText() }).optBoolean("installed", false)
        }.getOrDefault(false)
    }

    private fun stripAnsiAndTrim(raw: String, maxChars: Int = 480): String {
        val cleaned = raw.replace(Regex("""\u001B\[[0-9;?]*[A-Za-z]"""), "").trim()
        if (cleaned.length <= maxChars) return cleaned
        return "... " + cleaned.takeLast(maxChars)
    }

    private fun extractMsgId(msg: JSONObject, fallback: String = ""): String =
        msg.optString("id").ifBlank { msg.optJSONObject("info")?.optString("id").orEmpty() }.ifBlank { fallback }

    private fun parseMessageArray(raw: String): JSONArray? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("[")) {
            runCatching { JSONArray(trimmed) }.getOrNull()
        } else {
            runCatching { JSONObject(trimmed).optJSONArray("data") }.getOrNull()
        }
    }

    private val reportedIssueTitles = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun postGitHubIssue(token: String, title: String, body: String): Pair<String?, String?> = try {
        val conn = (URL("https://api.github.com/repos/ravipacharpro-jpg/OneCore/issues").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 10000
            doOutput = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "OneCore-Android")
        }
        val payload = JSONObject().put("title", title).put("body", body)
        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        if (code !in 200..299) {
            null to if (code == 401 || code == 403) "GitHub token expired or unauthorized ($code)" else "HTTP $code"
        } else {
            val resp = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val url = resp.optString("html_url").takeIf { it.isNotBlank() }
            if (url != null) url to null else null to "empty response URL"
        }
    } catch (err: Throwable) {
        null to (err.message ?: "network error")
    }

    private fun buildLiveRuntimeContext(
        bridge: BridgeProcessManager,
        manifest: CapabilityManifest,
        agentMode: String,
        tokenProvider: (String) -> String?,
    ): String {
        val binDir = File(bridge.prefixDir, "bin")
        val toolsToCheck = listOf("bash", "git", "pkg", "python", "python3", "node", "npx", "adb", "obscura", "craft-plus", "analyzeHeadless")
        val installedTools = mutableListOf<String>()
        val missingTools = mutableListOf<String>()
        toolsToCheck.forEach { t ->
            if (File(binDir, t).exists()) installedTools.add(t) else missingTools.add(t)
        }
        val githubConnected = !tokenProvider("github").isNullOrBlank()
        val mcpSummary = runCatching {
            val cfg = File(bridge.homeDir, ".config/opencode/opencode.json")
            if (!cfg.exists()) return@runCatching "none"
            val mcp = JSONObject(cfg.readText()).optJSONObject("mcp") ?: return@runCatching "none"
            val items = mutableListOf<String>()
            val keys = mcp.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val obj = mcp.optJSONObject(name) ?: continue
                val en = obj.optBoolean("enabled", true)
                val cmd0 = obj.optJSONArray("command")?.optString(0).orEmpty()
                val binReady = cmd0.isBlank() || File(binDir, cmd0).exists()
                val status = when {
                    !en -> "disabled"
                    !binReady -> "enabled (needs '$cmd0' — you can auto-install via pkg)"
                    else -> "enabled & ready"
                }
                items.add("$name: $status")
            }
            if (items.isEmpty()) "none" else items.joinToString("; ")
        }.getOrDefault("unknown")
        val adbStatus = OneCoreAdbPairManager.status.value
        val workspacePath = File(bridge.homeDir, "workspace").absolutePath
        return buildString {
            append("[LIVE RUNTIME STATUS:\n")
            append("- Mode: ${if (agentMode == "plan") "Plan (read-only analysis)" else "Build (full file & command execution)"}\n")
            append("- App Permissions: ${manifest.summaryLine()}\n")
            append("- Workspace: $workspacePath (Phone storage /sdcard also accessible)\n")
            append("- Installed CLI tools: ${installedTools.ifEmpty { listOf("none") }.joinToString(", ")}\n")
            if (missingTools.isNotEmpty()) {
                append("- Ready to auto-install via `pkg install <name>`: ${missingTools.joinToString(", ")}\n")
            }
            append("- Self-Setup & Debugging: You have full shell + pkg + curl + git + adb access inside OneCore. NEVER tell the user an MCP or debugging task is 'blocked' or 'cannot be done' without investigating — in Build mode, inspect logs/errors, run diagnostic commands, isolate the root cause, and fix + verify; if a dependency isn't installed yet, offer to install it right away. In Plan mode, still analyze the files/logs thoroughly and remind the user to switch from Plan to Execute/Build mode (top-right pill) to run fixes.\n")
            append("- GitHub Auth: ${if (githubConnected) "Connected (token available)" else "Not connected"}\n")
            append("- Token Request Protocol: If you need any missing API key or hosting token (e.g. Render, Vercel, Cloudflare, Telegram, Railway, etc.), include `[NEEDS_TOKEN: <provider> | <reason>]` in your reply and the app will immediately open a secure in-chat Token Input Sheet for the user.\n")
            if (githubConnected) {
                append("- Issue Self-Reporting: If the user asks you to report a bug/issue, OR if you hit a genuine app/runtime/sandbox bug you cannot resolve yourself, tell the user briefly that you are reporting it, and include `[REPORT_GITHUB_ISSUE: <short title> | <technical details>]` in your reply — OneCore will automatically create the GitHub Issue on ravipacharpro-jpg/OneCore.\n")
            } else {
                append("- Issue Reporting Requirement: GitHub is currently NOT connected. If the user asks you to report a bug or issue on GitHub, clearly tell the user to connect GitHub first (in Settings -> GitHub or Token Vault). Do NOT claim an issue was filed.\n")
            }
            append("- Wireless ADB: $adbStatus\n")
            append("- Phone & ADB Toolkit: When Wireless ADB is connected, you can directly inspect & control the phone in Build mode: `adb shell screencap -p /sdcard/Download/onecore_screen.png` (screen capture), `adb logcat -d -t 150` (crash/app logs), `adb shell pm list packages` / `adb install -r <apk>`, and `adb shell dumpsys activity top`. If ADB is not connected yet and a task needs device control, tell the user to pair once in Settings -> Wireless Debugging (ADB).\n")
            append("- Agent Provisioning (ONLY on explicit user request — NEVER auto-install unrequested agents): If the user asks what agents you can set up or explicitly asks you to install/setup an agent, suggest/install into an isolated directory `${bridge.homeDir.absolutePath}/.onecore-agents/<id>` and register it in `${bridge.homeDir.absolutePath}/.config/onecore/agents.json` (JSON array with keys `id`, `displayName`, `subtitle`, `command`, `homeDir`, `authCommand`, `modelFlag`, `defaultModel`, `models`). Supported ready setups: Codex (`@openai/codex`), Claude Code (`@anthropic-ai/claude-code`), Hermes Agent (`NousResearch/hermes-agent`), OpenClaw 2.0 (`openclaw`), and Gemini CLI (built-in). OneCore automatically shows registered agents in the Drawer with isolated chat history and unified top-bar model/login controls.\n")
            append("- MCP Servers (Global across OneCore): $mcpSummary\n")
            append("]")
        }
    }

    private suspend fun runLocalOpenCode(
        prompt: String,
        bridge: BridgeProcessManager,
        selectedModel: ModelOption?,
        reasoningLevel: String,
        agentMode: String,
        liveContext: String = "",
        existingSessionId: String? = null,
        onSession: suspend (String) -> Unit,
        onStep: suspend (AgentStep) -> Unit,
        onDelta: suspend (String) -> Unit,
    ): Result<LocalOpenCodeOutcome> = runCatching {
        fun openSession(): HttpURLConnection = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 50000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            bridge.applyAuth(this)
            outputStream.use { it.write("{}".toByteArray()) }
        }
        val sessionId = if (!existingSessionId.isNullOrBlank()) {
            existingSessionId
        } else {
            onStep(AgentStep(id = "opencode-boot", title = "OpenCode", detail = "Starting engine...", state = TaskStepState.RUNNING))
            var createConn = openSession()
            if (createConn.responseCode !in 200..299) {
                delay(1500)
                createConn = openSession()
            }
            if (createConn.responseCode !in 200..299) error("Could not start OpenCode session (HTTP ${createConn.responseCode})")
            val createJson = JSONObject(createConn.inputStream.bufferedReader().use { it.readText() })
            val sid = (createJson.optJSONObject("data") ?: createJson).optString("id")
            if (sid.isBlank()) error("OpenCode returned empty session ID")
            onStep(AgentStep(id = "opencode-boot", title = "OpenCode", detail = "Engine ready", state = TaskStepState.COMPLETED))
            sid
        }
        onSession(sessionId)

        val priorMsgIds = HashSet<String>()
        if (!existingSessionId.isNullOrBlank()) {
            runCatching {
                val snapConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session/$sessionId/message").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 3000
                    readTimeout = 5000
                    bridge.applyAuth(this)
                }
                if (snapConn.responseCode in 200..299) {
                    val snapArr = parseMessageArray(snapConn.inputStream.bufferedReader().use { it.readText() })
                    if (snapArr != null) {
                        for (k in 0 until snapArr.length()) {
                            val obj = snapArr.optJSONObject(k) ?: continue
                            val mid = extractMsgId(obj)
                            if (mid.isNotBlank()) priorMsgIds.add(mid)
                        }
                    }
                }
            }
        }

        if (selectedModel != null) {
            val modelConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session/$sessionId/model").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 3000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                bridge.applyAuth(this)
            }
            val modelBody = JSONObject().put(
                "model",
                JSONObject().put("providerID", selectedModel.providerId).put("id", selectedModel.modelId),
            )
            modelConn.outputStream.use { it.write(modelBody.toString().toByteArray(Charsets.UTF_8)) }
            runCatching { modelConn.responseCode }
        }

        var lastRetryErr: String? = null
        var lastStreamed = ""
        val emittedSteps = HashMap<String, String>()
        var stablePolls = 0
        var silentPolls = 0

        val sseIdle = AtomicBoolean(false)
        val sseError = AtomicReference<String?>(null)
        val sseText = AtomicReference<String?>(null)
        val activeSseConn = AtomicReference<HttpURLConnection?>(null)
        val activePromptConn = AtomicReference<HttpURLConnection?>(null)
        val wakeChannel = Channel<Unit>(Channel.CONFLATED)

        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        coroutineScope {
            val sseJob = ioScope.launch {
                try {
                    runCatching {
                        val sseConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/event").openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 5000
                            readTimeout = 3000
                            setRequestProperty("Accept", "text/event-stream")
                            bridge.applyAuth(this)
                        }
                        activeSseConn.set(sseConn)
                        if (sseConn.responseCode !in 200..299) return@runCatching
                        sseConn.inputStream.bufferedReader().use { reader ->
                            while (isActive) {
                                val line = try {
                                    reader.readLine()
                                } catch (_: SocketTimeoutException) {
                                    if (isActive) continue else break
                                } ?: break
                            if (!line.startsWith("data:")) continue
                            val payload = line.removePrefix("data:").trim()
                            if (payload.isEmpty() || payload == "[DONE]") continue
                            val ev = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                            val evType = ev.optString("type")
                            val d = ev.optJSONObject("data") ?: ev.optJSONObject("properties") ?: continue
                            val evSid = d.optString("sessionID")
                                .ifBlank { d.optJSONObject("part")?.optString("sessionID").orEmpty() }
                                .ifBlank { d.optJSONObject("info")?.optString("sessionID").orEmpty() }
                            if (evSid.isNotBlank() && evSid != sessionId) continue
                            when (evType) {
                                "permission.asked" -> {
                                    val permId = d.optString("id")
                                    if (permId.isNotBlank()) {
                                        runCatching {
                                            val replyConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session/$sessionId/permission/$permId/reply").openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"
                                                connectTimeout = 3000
                                                readTimeout = 5000
                                                doOutput = true
                                                setRequestProperty("Content-Type", "application/json")
                                                bridge.applyAuth(this)
                                            }
                                            val decisionJson = if (agentMode == "plan") {
                                                """{"decision":"reject","message":"Plan mode is active; do not modify files."}"""
                                            } else {
                                                """{"decision":"once"}"""
                                            }
                                            replyConn.outputStream.use { it.write(decisionJson.toByteArray(Charsets.UTF_8)) }
                                            replyConn.responseCode
                                        }
                                    }
                                    wakeChannel.trySend(Unit)
                                }
                                "session.execution.failed" -> {
                                    val msg = d.optJSONObject("error")?.optString("message").orEmpty()
                                    if (msg.isNotBlank()) sseError.set(msg)
                                    sseIdle.set(true)
                                    wakeChannel.trySend(Unit)
                                }
                                "session.idle", "session.execution.succeeded", "session.execution.interrupted" -> {
                                    sseIdle.set(true)
                                    wakeChannel.trySend(Unit)
                                }
                                "session.execution.started" -> {
                                    sseIdle.set(false)
                                    wakeChannel.trySend(Unit)
                                }
                                "session.text.ended" -> {
                                    val endedTxt = d.optString("text").trim()
                                    if (endedTxt.isNotBlank()) sseText.set(endedTxt)
                                    wakeChannel.trySend(Unit)
                                }
                                "session.tool.called", "message.part.updated", "message.updated" -> {
                                    wakeChannel.trySend(Unit)
                                }
                            }
                        }
                    }
                    }
                } finally {
                    activeSseConn.getAndSet(null)?.disconnect()
                }
            }
            val postJob = ioScope.launch {
                try {
                val trimmedPrompt = if (prompt.length > 18000) prompt.takeLast(18000) else prompt
                val modeHeader = if (agentMode == "plan") {
                    "[PLAN MODE: Analyze and present a clear step-by-step plan only. Do NOT modify files, create files, or run mutating commands.]"
                } else {
                    "[BUILD MODE: Autonomous execution enabled. Read, edit, write files, run commands/tests, inspect any errors or logs, and auto-fix issues until verified complete.]"
                }
                val safePrompt = buildString {
                    append(modeHeader)
                    if (liveContext.isNotBlank()) {
                        append('\n')
                        append(liveContext)
                    }
                    append("\n\n")
                    append(trimmedPrompt)
                }
                val body = JSONObject().put("text", safePrompt).apply {
                    put("agent", agentMode)
                    if (reasoningLevel != "Auto") {
                        put("variant", reasoningLevel.lowercase())
                        put("reasoningEffort", reasoningLevel.lowercase())
                    }
                }
                var promptPosted = false
                var lastErr: String? = null
                for (attempt in 0..2) {
                    val res = runCatching {
                        val promptConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session/$sessionId/prompt").openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            connectTimeout = 5000
                            readTimeout = 180000
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json")
                            bridge.applyAuth(this)
                        }
                        activePromptConn.set(promptConn)
                        promptConn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                        val code = promptConn.responseCode
                        activePromptConn.compareAndSet(promptConn, null)
                        if (code !in 200..299) error("OpenCode rejected prompt (HTTP $code)")
                    }
                    if (res.isSuccess) {
                        promptPosted = true
                        break
                    }
                    lastErr = res.exceptionOrNull()?.message
                    if (attempt < 2) delay(1000L * (attempt + 1))
                }
                if (!promptPosted) {
                    sseError.compareAndSet(null, lastErr ?: "Failed to reach OpenCode")
                    sseIdle.set(true)
                }
                wakeChannel.trySend(Unit)
                } finally {
                    activePromptConn.getAndSet(null)?.disconnect()
                }
            }
            try {
                while (silentPolls < 3600) {
                    val rt = Runtime.getRuntime()
                    val usedPct = (rt.totalMemory() - rt.freeMemory()).toFloat() / rt.maxMemory().coerceAtLeast(1L).toFloat()
                    val pollDelayMs = when {
                        usedPct > 0.80f -> 550L
                        usedPct > 0.65f -> 350L
                        else -> 200L
                    }
                    withTimeoutOrNull(pollDelayMs) { wakeChannel.receive() }
                    val listConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session/$sessionId/message").openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 3000
                        readTimeout = 6000
                        bridge.applyAuth(this)
                    }
                    if (listConn.responseCode !in 200..299) {
                        silentPolls++
                        continue
                    }
                    val arr = parseMessageArray(listConn.inputStream.bufferedReader().use { it.readText() })
                    if (arr == null) {
                        silentPolls++
                        continue
                    }
                    var sessionIdle = sseIdle.get()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val itemId = extractMsgId(item)
                        if (itemId.isNotBlank() && itemId in priorMsgIds) continue
                        if (item.optString("type") == "idle") {
                            sessionIdle = true
                            break
                        }
                    }
                    if (!sessionIdle) {
                        silentPolls = 0
                    } else {
                        silentPolls++
                    }
                    val turnTextBlocks = mutableListOf<String>()
                    var latestCompletedAt = 0L
                    var latestFinish = ""
                    var hasLatestAssistant = false
                    val allToolSteps = mutableListOf<AgentStep>()
                    for (i in (arr.length() - 1) downTo 0) {
                        val msg = arr.optJSONObject(i) ?: continue
                        val roleOrType = msg.optString("type").ifBlank { msg.optString("role") }
                        if (roleOrType != "assistant") continue
                        msg.optJSONObject("retry")?.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }?.let {
                            lastRetryErr = it
                        }
                        val directErr = msg.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                            ?: msg.optJSONObject("error")?.optJSONObject("data")?.optString("message")?.takeIf { it.isNotBlank() }
                        if (directErr != null) {
                            lastRetryErr = directErr
                        }
                        val msgId = extractMsgId(msg, "msg_$i")
                        if (msgId in priorMsgIds) continue
                        val completedAt = (msg.optJSONObject("time")?.optLong("completed", 0L) ?: 0L)
                            .takeIf { it > 0L }
                            ?: (msg.optJSONObject("info")?.optJSONObject("time")?.optLong("completed", 0L) ?: 0L)
                        val parts = msg.optJSONArray("content") ?: msg.optJSONArray("parts") ?: continue
                        val textBuf = StringBuilder()
                        var hasTextInMsg = false
                        for (j in 0 until parts.length()) {
                            val p = parts.optJSONObject(j) ?: continue
                            val pType = p.optString("type").lowercase()
                            if (!pType.contains("tool") && !p.has("tool") && !p.has("toolName") && pType != "reasoning") {
                                val t = p.optString("text").ifBlank { p.optString("content") }
                                if (t.isNotBlank()) hasTextInMsg = true
                            }
                        }
                        for (j in 0 until parts.length()) {
                            val p = parts.optJSONObject(j) ?: continue
                            val pType = p.optString("type").lowercase()
                            if (pType.contains("tool") || p.has("tool") || p.has("toolName")) {
                                val toolName = p.optString("name").ifBlank { p.optString("tool") }.ifBlank { p.optString("toolName") }.ifBlank { "Action" }
                                val stateObj = p.optJSONObject("state")
                                val statusStr = stateObj?.optString("status").orEmpty()
                                val inputObj = stateObj?.optJSONObject("input")
                                val cmdLabel = stateObj?.optString("title")?.ifBlank { null }
                                    ?: inputObj?.optString("command")?.ifBlank { null }
                                    ?: inputObj?.optString("filePath")?.substringAfterLast('/')?.ifBlank { null }
                                    ?: inputObj?.optString("path")?.substringAfterLast('/')?.ifBlank { null }
                                    ?: inputObj?.optString("pattern")?.ifBlank { null }
                                    ?: p.optString("title").ifBlank { p.optString("command") }
                                    ?: ""
                                val contentArr = stateObj?.optJSONArray("content")
                                val contentArrText = if (contentArr != null) {
                                    (0 until contentArr.length())
                                        .mapNotNull { idx -> contentArr.optJSONObject(idx)?.optString("text")?.takeIf { it.isNotBlank() } }
                                        .joinToString("\n")
                                        .ifBlank { null }
                                } else null
                                val rawOut = stateObj?.optString("error")?.ifBlank { null }
                                    ?: contentArrText
                                    ?: stateObj?.optString("output")?.ifBlank { null }
                                    ?: stateObj?.optString("content")?.takeIf { it.isNotBlank() && !it.trimStart().startsWith("[") }
                                val cleanDetail = buildString {
                                    if (cmdLabel.isNotBlank()) append(cmdLabel.trim())
                                    if (!rawOut.isNullOrBlank()) {
                                        if (isNotEmpty()) append('\n')
                                        append(stripAnsiAndTrim(rawOut, 480))
                                    }
                                }
                                val stepState = when (statusStr) {
                                    "error", "failed" -> TaskStepState.FAILED
                                    "completed" -> TaskStepState.COMPLETED
                                    else -> TaskStepState.RUNNING
                                }
                                val stepId = p.optString("id").ifBlank { p.optString("callID") }.ifBlank { "${msgId}_$j" }
                                val step = AgentStep(
                                    id = stepId,
                                    title = toolName.replaceFirstChar { it.uppercase() },
                                    detail = cleanDetail.ifBlank { if (stepState == TaskStepState.COMPLETED) "Done" else "Running..." },
                                    state = stepState,
                                )
                                allToolSteps.add(step)
                                val sig = "$stepState:${step.detail}"
                                if (emittedSteps[stepId] != sig) {
                                    emittedSteps[stepId] = sig
                                    silentPolls = 0
                                    onStep(step)
                                }
                                continue
                            }
                            if (pType == "reasoning") {
                                val rText = p.optString("text").ifBlank { p.optString("content") }.trim()
                                if (rText.isNotBlank()) {
                                    val stepId = "${msgId}_reason_$j"
                                    val rState = if (completedAt > 0L || hasTextInMsg || sessionIdle) TaskStepState.COMPLETED else TaskStepState.RUNNING
                                    val step = AgentStep(
                                        id = stepId,
                                        title = "Thinking",
                                        detail = stripAnsiAndTrim(rText, 240),
                                        state = rState,
                                    )
                                    val sig = "$rState:${step.detail}"
                                    if (emittedSteps[stepId] != sig) {
                                        emittedSteps[stepId] = sig
                                        onStep(step)
                                    }
                                }
                                continue
                            }
                            val t = p.optString("text").ifBlank { p.optString("content") }
                            if (t.isNotBlank()) textBuf.append(t)
                        }
                        hasLatestAssistant = true
                        latestCompletedAt = completedAt
                        latestFinish = msg.optString("finish")
                        val t = textBuf.toString().trim()
                        if (t.isNotBlank()) turnTextBlocks.add(t)
                    }
                    val combinedText = turnTextBlocks.joinToString("\n\n").trim()
                        .ifBlank { sseText.get().orEmpty().trim() }
                    val anyRunningTool = allToolSteps.any { it.state == TaskStepState.RUNNING }
                    val sseErrStr = sseError.get()
                    if (sseErrStr != null && combinedText.isBlank() && !anyRunningTool) {
                        error(sseErrStr)
                    }
                    if ((hasLatestAssistant || sseText.get() != null) && combinedText.isNotBlank()) {
                        if (combinedText != lastStreamed) {
                            lastStreamed = combinedText
                            stablePolls = 0
                            silentPolls = 0
                            onDelta(combinedText)
                        } else {
                            stablePolls++
                        }
                        val finishedCleanly = (sessionIdle && !anyRunningTool && (combinedText.isNotBlank() || allToolSteps.isNotEmpty())) ||
                            (latestCompletedAt > 0L && latestFinish != "tool-calls" && !anyRunningTool && combinedText.isNotBlank() && stablePolls >= 8)
                        if (finishedCleanly) {
                            val resolvedText = combinedText.ifBlank { "Task completed." }
                            return@coroutineScope LocalOpenCodeOutcome(
                                text = resolvedText,
                                toolSteps = allToolSteps,
                            )
                        }
                    } else if (sessionIdle && !anyRunningTool && (allToolSteps.isNotEmpty() || silentPolls >= 4)) {
                        val errMsg = sseError.get() ?: lastRetryErr
                        if (!errMsg.isNullOrBlank()) error(errMsg)
                        return@coroutineScope LocalOpenCodeOutcome(
                            text = "Task completed.",
                            toolSteps = allToolSteps,
                        )
                    }
                }
                if (lastStreamed.isNotBlank()) {
                    return@coroutineScope LocalOpenCodeOutcome(text = lastStreamed, toolSteps = emptyList())
                }
                error(sseError.get() ?: lastRetryErr ?: "Timed out waiting for OpenCode response")
            } finally {
                activePromptConn.getAndSet(null)?.disconnect()
                activeSseConn.getAndSet(null)?.disconnect()
                postJob.cancel()
                sseJob.cancel()
                ioScope.cancel()
            }
        }
    }
}

class GeminiCliAdapter(private val bridge: BridgeProcessManager? = null) : AgentAdapter {
    override val kind = AgentKind.GEMINI_CLI

    override fun runPrompt(
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption?,
        reasoningLevel: String,
        agentMode: String,
        existingSessionId: String?,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent> = flow {
        val b = bridge
        if (b == null) {
            emit(
                OrchestratorEvent.Completed(
                    ChatMessage(
                        isUser = false,
                        agent = kind,
                        text = "Gemini CLI requires the local runtime bridge.",
                    ),
                ),
            )
            return@flow
        }

        val accMgr = GoogleCliAccountManager(b)
        val geminiBin = accMgr.findGeminiBinary()
        val activeEmail = accMgr.activeEmail()
        if (geminiBin == null || activeEmail.isNullOrBlank()) {
            val missingReason = if (geminiBin == null) {
                "Gemini CLI is not set up yet."
            } else {
                "No Google account is signed in for Gemini CLI."
            }
            emit(
                OrchestratorEvent.Completed(
                    ChatMessage(
                        isUser = false,
                        agent = kind,
                        text = "$missingReason Open **Settings -> Google Accounts (Gemini CLI)** and tap **Sign in with Google** (or switch to a saved account).",
                    ),
                ),
            )
            return@flow
        }

        val step = AgentStep(
            title = "Gemini CLI ($activeEmail)",
            detail = if (agentMode == "plan") "Plan mode (read-only)" else "Build mode (auto-approve tools)",
            state = TaskStepState.RUNNING,
        )
        emit(OrchestratorEvent.StepUpdate(step))

        val bash = File(b.prefixDir, "bin/bash").takeIf { it.exists() }?.absolutePath ?: "/system/bin/sh"
        val adbStatus = OneCoreAdbPairManager.status.value
        val fullPrompt = buildString {
            append("[OneCore Runtime: mode=$agentMode, workspace=${b.workspaceDir.absolutePath}, storage=/sdcard, adb=$adbStatus]\n")
            append(prompt)
        }
        val escapedPrompt = fullPrompt.replace("'", "'\"'\"'")
        val modeFlag = if (agentMode == "plan") "--approval-mode plan" else "-y"
        val modelFlag = if (selectedModel?.providerId == "gemini" && selectedModel.modelId.isNotBlank()) {
            "-m \"${selectedModel.modelId}\""
        } else {
            ""
        }
        val execPrefix = if (geminiBin.name.endsWith(".js")) {
            "\"${File(b.prefixDir, "bin/node").absolutePath}\" \"${geminiBin.absolutePath}\""
        } else {
            "\"${geminiBin.absolutePath}\""
        }
        val cmd = "$execPrefix $modeFlag $modelFlag -p '$escapedPrompt'"

        val outBuf = StringBuilder()
        val runResult = runCatching {
            val pb = ProcessBuilder(bash, "-lc", cmd).apply {
                directory(b.workspaceDir)
                redirectErrorStream(true)
                environment().apply {
                    put("HOME", b.homeDir.absolutePath)
                    put("PREFIX", b.prefixDir.absolutePath)
                    put("TMPDIR", File(b.prefixDir, "tmp").apply { mkdirs() }.absolutePath)
                    put("LD_LIBRARY_PATH", "${b.prefixDir.absolutePath}/lib:${b.prefixDir.absolutePath}/glibc/lib")
                    val certPath = File(b.prefixDir, "etc/tls/cert.pem").absolutePath
                    put("SSL_CERT_FILE", certPath)
                    put("CURL_CA_BUNDLE", certPath)
                    put("NODE_EXTRA_CA_CERTS", certPath)
                    put("PATH", "${b.homeDir.absolutePath}/.npm-global/bin:${b.prefixDir.absolutePath}/bin:/system/bin")
                    put("TERMUX_VERSION", "0.118.0")
                }
            }
            val proc = pb.start()
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    outBuf.appendLine(line)
                    emit(OrchestratorEvent.ContentDelta(outBuf.toString()))
                }
            }
            val exitCode = proc.waitFor()
            if (exitCode != 0 && outBuf.isBlank()) {
                error("gemini exited with code $exitCode")
            }
            outBuf.toString().trim()
        }

        runResult.fold(
            onSuccess = { reply ->
                val doneStep = step.copy(state = TaskStepState.COMPLETED)
                emit(OrchestratorEvent.StepUpdate(doneStep))
                emit(
                    OrchestratorEvent.Completed(
                        ChatMessage(
                            isUser = false,
                            agent = kind,
                            text = reply.ifBlank { "(No output from Gemini CLI)" },
                            steps = listOf(doneStep),
                        ),
                    ),
                )
            },
            onFailure = { err ->
                val failStep = step.copy(detail = err.message ?: "Gemini CLI error", state = TaskStepState.FAILED)
                emit(OrchestratorEvent.StepUpdate(failStep))
                emit(
                    OrchestratorEvent.Completed(
                        ChatMessage(
                            isUser = false,
                            agent = kind,
                            text = "Gemini CLI error: ${err.message}",
                            steps = listOf(failStep),
                        ),
                    ),
                )
            },
        )
    }
}

class OneCoreOrchestrator(
    private val bridge: BridgeProcessManager? = null,
    adapters: List<AgentAdapter> = listOf(OpenCodeAdapter(bridge), GeminiCliAdapter(bridge)),
) {
    private val registry: Map<AgentKind, AgentAdapter> = adapters.associateBy { it.kind }

    fun availableAgents(): List<AgentKind> = registry.keys.toList()

    fun abortSession(sessionId: String?) {
        val b = bridge ?: return
        val sid = sessionId ?: return
        Thread {
            runCatching {
                val conn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session/$sid/abort").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 2000
                    readTimeout = 3000
                    doOutput = true
                    b.applyAuth(this)
                }
                conn.outputStream.use { it.write("{}".toByteArray()) }
                conn.responseCode
            }
        }.start()
    }

    fun dispatch(
        agent: AgentKind,
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption? = null,
        reasoningLevel: String = "Auto",
        agentMode: String = "build",
        existingSessionId: String? = null,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent> {
        val adapter = registry[agent] ?: error("Agent ${agent.id} is not registered")
        return adapter.runPrompt(prompt, manifest, selectedModel, reasoningLevel, agentMode, existingSessionId, tokenProvider)
    }
}
