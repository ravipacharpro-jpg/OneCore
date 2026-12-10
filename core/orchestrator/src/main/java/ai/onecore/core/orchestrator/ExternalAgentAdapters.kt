package ai.onecore.core.orchestrator

import ai.onecore.core.vault.CapabilityManifest
import ai.onecore.core.vault.VaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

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

            val turnParams = JSONObject()
                .put("threadId", threadId)
                .put("input", JSONArray().put(JSONObject().put("type", "text").put("text", prompt)))
            selectedModel?.modelId?.takeIf { it.isNotBlank() && selectedModel.providerId == "codex" }?.let {
                turnParams.put("model", it)
            }
            val turnRes = postRpc("turn/start", turnParams, timeoutMs = 90000)
            if (!turnRes.optBoolean("success", false)) {
                error(turnRes.optString("error", "Codex turn failed — sign in to Codex first"))
            }
            val turnObj = turnRes.optJSONObject("result")?.optJSONObject("turn")
            val turnId = turnObj?.optString("id").orEmpty()
            var finalReply = ""
            var lastStatus = turnObj?.optString("status").orEmpty()

            if (lastStatus == "inProgress" || lastStatus.isBlank()) {
                for (attempt in 0 until 150) {
                    delay(600)
                    val readRes = postRpc(
                        "thread/read",
                        JSONObject().put("threadId", threadId).put("includeTurns", true),
                        timeoutMs = 10000,
                    )
                    val threadObj = readRes.optJSONObject("result")?.optJSONObject("thread")
                        ?: readRes.optJSONObject("result")
                    val turns = threadObj?.optJSONArray("turns") ?: JSONArray()
                    var matchedTurn: JSONObject? = null
                    for (i in turns.length() - 1 downTo 0) {
                        val t = turns.optJSONObject(i) ?: continue
                        if (turnId.isBlank() || t.optString("id") == turnId) {
                            matchedTurn = t
                            break
                        }
                    }
                    if (matchedTurn != null) {
                        lastStatus = matchedTurn.optString("status", "")
                        val items = matchedTurn.optJSONArray("items") ?: JSONArray()
                        val msgTexts = mutableListOf<String>()
                        for (j in 0 until items.length()) {
                            val item = items.optJSONObject(j) ?: continue
                            if (item.optString("type") == "agentMessage") {
                                item.optString("text").takeIf { it.isNotBlank() }?.let { msgTexts.add(it) }
                            }
                        }
                        if (msgTexts.isNotEmpty()) {
                            finalReply = msgTexts.joinToString("\n\n").trim()
                        }
                        if (lastStatus != "inProgress") {
                            if (lastStatus == "failed") {
                                val errMsg = matchedTurn.optJSONObject("error")?.optString("message")
                                    ?.takeIf { it.isNotBlank() } ?: "Codex turn failed"
                                error(errMsg)
                            }
                            break
                        }
                    }
                }
            }
            Pair(threadId, finalReply.ifBlank { "Codex finished ($lastStatus) with empty message." })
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
        // The bridge nests the live login under "current" ({signedIn, email, ...});
        // there is no top-level activeEmail/loggedIn field.
        val currentAcct = acctInfo?.optJSONObject("current")
        val accountEmail = currentAcct?.optString("email", "").orEmpty()
        val signedIn = currentAcct?.optBoolean("signedIn", false) == true || accountEmail.isNotBlank()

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

        // Diagnostics are nested under "hub" in the bridge response.
        val hubState = diag?.optJSONObject("hub")
        val hubOk = hubState?.optBoolean("running", false) == true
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
                    text = "Antigravity Hub is active (`$accountEmail`). Use OpenCode or send cascade tasks via Hub port ${BridgeProcessManager.HUB_PORT}.",
                )
            )
        )
    }.flowOn(Dispatchers.IO)
}
