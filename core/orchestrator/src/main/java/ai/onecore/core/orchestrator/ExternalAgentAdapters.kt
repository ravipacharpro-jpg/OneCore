package ai.onecore.core.orchestrator

import ai.onecore.core.vault.CapabilityManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Google AI Studio (Gemini REST API) adapter running inside TunTun's UI.
 */
class AiStudioAdapter(private val bridge: BridgeProcessManager? = null) : AgentAdapter {
    override val kind = AgentKind.AI_STUDIO

    override fun runPrompt(
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption?,
        reasoningLevel: String,
        agentMode: String,
        existingSessionId: String?,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent> = flow {
        val step1 = AgentStep(title = "Checking Google AI Studio Key", detail = "Vault lookup (gemini)", state = TaskStepState.RUNNING)
        emit(OrchestratorEvent.StepUpdate(step1))

        val apiKey = tokenProvider("gemini")
        if (apiKey.isNullOrBlank()) {
            emit(step1.copy(state = TaskStepState.FAILED, detail = "Google AI Studio API key not connected").let { OrchestratorEvent.StepUpdate(it) })
            emit(OrchestratorEvent.NeedsToken("gemini", "Paste your Google AI Studio API key from aistudio.google.com/apikey"))
            emit(
                OrchestratorEvent.Completed(
                    ChatMessage(
                        isUser = false,
                        agent = kind,
                        text = "Google AI Studio API key is not connected yet. Paste your key from aistudio.google.com/apikey to activate AI Studio.",
                    )
                )
            )
            return@flow
        }

        val rawModel = selectedModel?.modelId?.substringAfter("/")?.takeIf { it.contains("gemini", ignoreCase = true) }
            ?: "gemini-2.5-flash"
        val step2 = AgentStep(title = "Calling Google AI Studio ($rawModel)", detail = "generativelanguage.googleapis.com", state = TaskStepState.RUNNING)
        emit(OrchestratorEvent.StepUpdate(step1.copy(state = TaskStepState.COMPLETED, detail = "Key ready")))
        emit(OrchestratorEvent.StepUpdate(step2))

        val result = runCatching {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$rawModel:generateContent?key=$apiKey")
            val sysPrompt = buildString {
                append("You are Google AI Studio inside TunTun Android app. ")
                if (bridge != null && DynamicIslandPrefs.isGlobalContextEnabled(bridge.appContext)) {
                    val topics = ChatHistoryRepository(bridge.appContext).sessions.value
                        .take(5).mapNotNull { it.title.trim().takeIf { t -> t.isNotBlank() } }.distinct()
                    if (topics.isNotEmpty()) append("Recent topics: ${topics.joinToString(" | ")}. ")
                }
                append("Reply clearly and concisely.")
            }
            val body = JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
                put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            }
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val resp = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("HTTP $code: ${resp.take(300)}")
            val json = JSONObject(resp)
            json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()
                .orEmpty()
                .ifBlank { "Empty response from Google AI Studio." }
        }

        result.fold(
            onSuccess = { reply ->
                emit(OrchestratorEvent.StepUpdate(step2.copy(state = TaskStepState.COMPLETED, detail = "Response received")))
                emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = reply)))
            },
            onFailure = { err ->
                emit(OrchestratorEvent.StepUpdate(step2.copy(state = TaskStepState.FAILED, detail = err.message ?: "Request failed")))
                emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = "Google AI Studio error: ${err.message}")))
            },
        )
    }.flowOn(Dispatchers.IO)
}

/**
 * OpenAI Codex App-Server adapter routed through the local Go bridge (/api/codex/).
 */
class CodexAdapter(private val bridge: BridgeProcessManager? = null) : AgentAdapter {
    override val kind = AgentKind.CODEX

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
            emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = "Bridge unavailable for Codex.")))
            return@flow
        }
        val step1 = AgentStep(title = "Checking Codex App-Server", detail = "/api/codex/status", state = TaskStepState.RUNNING)
        emit(OrchestratorEvent.StepUpdate(step1))
        b.ensureStarted()

        val status = runCatching {
            val conn = (URL("${BridgeProcessManager.BASE_URL}/api/codex/status").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                b.applyAuth(this)
            }
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        }.getOrNull()

        if (status == null || !status.optBoolean("installed", false)) {
            val errDetail = status?.optString("error")?.takeIf { it.isNotBlank() } ?: "Codex CLI not installed"
            emit(OrchestratorEvent.StepUpdate(step1.copy(state = TaskStepState.FAILED, detail = errDetail)))
            emit(
                OrchestratorEvent.Completed(
                    ChatMessage(
                        isUser = false,
                        agent = kind,
                        text = "OpenAI Codex CLI is not installed on this device yet.\n\nOpen **Settings → AI Agents → OpenAI Codex** and tap **Install** (or verify Termux/Linux Codex compatibility).",
                    )
                )
            )
            return@flow
        }

        if (!status.optBoolean("running", false)) {
            runCatching {
                val conn = (URL("${BridgeProcessManager.BASE_URL}/api/codex/start").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 15000
                    doOutput = true
                    b.applyAuth(this)
                }
                conn.outputStream.use { it.write("{}".toByteArray()) }
                conn.inputStream.bufferedReader().use { it.readText() }
            }
        }

        emit(OrchestratorEvent.StepUpdate(step1.copy(state = TaskStepState.COMPLETED, detail = "Codex ${status.optString("version")}")))
        val step2 = AgentStep(title = "Running Codex Thread", detail = "JSON-RPC turn", state = TaskStepState.RUNNING)
        emit(OrchestratorEvent.StepUpdate(step2))

        val rpcOutcome = runCatching {
            fun postRpc(method: String, params: JSONObject, timeoutMs: Int = 20000): JSONObject {
                val conn = (URL("${BridgeProcessManager.BASE_URL}/api/codex/rpc").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = timeoutMs + 5000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    b.applyAuth(this)
                }
                val payload = JSONObject()
                    .put("method", method)
                    .put("params", params)
                    .put("timeout_ms", timeoutMs)
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val s = if (code in 200..299) conn.inputStream else conn.errorStream
                return JSONObject(s?.bufferedReader()?.use { it.readText() }.orEmpty())
            }

            val threadId = existingSessionId ?: run {
                val tRes = postRpc("thread/start", JSONObject().put("cwd", b.workspaceDir.absolutePath))
                if (!tRes.optBoolean("success", false)) error(tRes.optString("error", "thread/start failed"))
                tRes.optJSONObject("result")?.optJSONObject("thread")?.optString("id")
                    ?: tRes.optJSONObject("result")?.optString("threadId")
                    ?: error("No Codex threadId returned")
            }

            val turnRes = postRpc(
                "turn/start",
                JSONObject()
                    .put("threadId", threadId)
                    .put("input", JSONArray().put(JSONObject().put("type", "text").put("text", prompt))),
                timeoutMs = 90000,
            )
            if (!turnRes.optBoolean("success", false)) {
                error(turnRes.optString("error", "Codex turn failed — check ChatGPT / OpenAI sign-in in Settings → AI Agents"))
            }
            Pair(threadId, turnRes.optJSONObject("result")?.toString() ?: "Codex turn completed.")
        }

        rpcOutcome.fold(
            onSuccess = { (tid, text) ->
                emit(OrchestratorEvent.SessionStarted(tid))
                emit(OrchestratorEvent.StepUpdate(step2.copy(state = TaskStepState.COMPLETED, detail = "Turn completed")))
                emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = text)))
            },
            onFailure = { err ->
                emit(OrchestratorEvent.StepUpdate(step2.copy(state = TaskStepState.FAILED, detail = err.message ?: "Codex error")))
                emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = "Codex error: ${err.message}")))
            },
        )
    }.flowOn(Dispatchers.IO)
}

/**
 * Google Antigravity (AGY CLI + AGY Hub) adapter routed through the local Go bridge (/api/agy/).
 */
class AntigravityAdapter(private val bridge: BridgeProcessManager? = null) : AgentAdapter {
    override val kind = AgentKind.ANTIGRAVITY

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
            emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = "Bridge unavailable for Antigravity.")))
            return@flow
        }
        val step1 = AgentStep(title = "Checking Antigravity CLI (agy)", detail = "/api/agy/cli", state = TaskStepState.RUNNING)
        emit(OrchestratorEvent.StepUpdate(step1))
        b.ensureStarted()

        val cliInfo = runCatching {
            val conn = (URL("${BridgeProcessManager.BASE_URL}/api/agy/cli").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                b.applyAuth(this)
            }
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        }.getOrNull()

        if (cliInfo == null || !cliInfo.optBoolean("installed", false)) {
            emit(OrchestratorEvent.StepUpdate(step1.copy(state = TaskStepState.FAILED, detail = "agy CLI not installed")))
            emit(
                OrchestratorEvent.Completed(
                    ChatMessage(
                        isUser = false,
                        agent = kind,
                        text = "Google Antigravity CLI (`agy`) is not installed on this device yet.\n\nOpen **Settings → AI Agents → Google Antigravity** and tap **Install**, then sign in with Google.",
                    )
                )
            )
            return@flow
        }

        val acctInfo = runCatching {
            val conn = (URL("${BridgeProcessManager.BASE_URL}/api/agy/accounts").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                b.applyAuth(this)
            }
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        }.getOrNull()
        val signedIn = acctInfo?.optString("activeEmail")?.isNotBlank() == true ||
            acctInfo?.optBoolean("loggedIn", false) == true

        if (!signedIn) {
            emit(OrchestratorEvent.StepUpdate(step1.copy(state = TaskStepState.FAILED, detail = "Google sign-in required")))
            emit(
                OrchestratorEvent.Completed(
                    ChatMessage(
                        isUser = false,
                        agent = kind,
                        text = "Antigravity CLI (`${cliInfo.optString("version")}`) is installed, but Google account is not signed in.\n\nOpen **Settings → AI Agents → Google Antigravity** and tap **Sign in with Google**.",
                    )
                )
            )
            return@flow
        }

        emit(OrchestratorEvent.StepUpdate(step1.copy(state = TaskStepState.COMPLETED, detail = "AGY ${cliInfo.optString("version")}")))
        val step2 = AgentStep(title = "Running via AGY Hub", detail = "Port ${BridgeProcessManager.HUB_PORT}", state = TaskStepState.RUNNING)
        emit(OrchestratorEvent.StepUpdate(step2))

        val diag = runCatching {
            delay(150L)
            val conn = (URL("${BridgeProcessManager.BASE_URL}/api/agy/hub/diag").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 10000
                b.applyAuth(this)
            }
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        }.getOrNull()

        val hubOk = diag?.optBoolean("reachable", false) == true || diag?.optBoolean("running", false) == true
        if (!hubOk) {
            emit(OrchestratorEvent.StepUpdate(step2.copy(state = TaskStepState.FAILED, detail = "AGY Hub offline")))
            emit(
                OrchestratorEvent.Completed(
                    ChatMessage(
                        isUser = false,
                        agent = kind,
                        text = "AGY Hub is not running on port ${BridgeProcessManager.HUB_PORT}. Try Restart Bridge in Settings → Workspace & Security.",
                    )
                )
            )
            return@flow
        }
        emit(OrchestratorEvent.StepUpdate(step2.copy(state = TaskStepState.COMPLETED, detail = "AGY Hub ready")))
        emit(
            OrchestratorEvent.Completed(
                ChatMessage(
                    isUser = false,
                    agent = kind,
                    text = "Antigravity Hub is active (`${acctInfo?.optString("activeEmail").orEmpty()}`). Use OpenCode or send cascade tasks via Hub port ${BridgeProcessManager.HUB_PORT}.",
                )
            )
        )
    }.flowOn(Dispatchers.IO)
}
