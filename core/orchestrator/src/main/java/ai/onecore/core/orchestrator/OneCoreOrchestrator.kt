package ai.onecore.core.orchestrator

import ai.onecore.core.vault.CapabilityManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

enum class AgentKind(val id: String, val displayName: String, val subtitle: String) {
    OPENCODE("opencode", "OpenCode", "Multi-provider coding agent"),
    ANTIGRAVITY("antigravity", "Antigravity", "Gemini & cloud reasoning"),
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
    val steps: List<AgentStep> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
)

sealed interface OrchestratorEvent {
    data class StepUpdate(val step: AgentStep) : OrchestratorEvent
    data class ContentDelta(val text: String) : OrchestratorEvent
    data class NeedsToken(val provider: String, val reason: String) : OrchestratorEvent
    data class Completed(val finalMessage: ChatMessage) : OrchestratorEvent
}

interface AgentAdapter {
    val kind: AgentKind
    fun runPrompt(
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption?,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent>
}

class OpenCodeAdapter(private val bridge: BridgeProcessManager? = null) : AgentAdapter {
    override val kind = AgentKind.OPENCODE

    override fun runPrompt(
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption?,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent> = flow {
        val step1 = AgentStep(title = "Reading Capability Manifest", detail = manifest.summaryLine(), state = TaskStepState.COMPLETED)
        emit(OrchestratorEvent.StepUpdate(step1))

        // Try local OpenCode engine first (supports free built-in models with zero API key)
        val localReply = tryLocalOpenCode(prompt, bridge, selectedModel)
        if (localReply != null) {
            val stepLocal = AgentStep(title = "OpenCode Local Engine", detail = "Executed via on-device opencode serve", state = TaskStepState.COMPLETED)
            emit(OrchestratorEvent.StepUpdate(stepLocal))
            emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = localReply, steps = listOf(step1, stepLocal))))
            return@flow
        }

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

    private fun tryLocalOpenCode(prompt: String, bridge: BridgeProcessManager?, selectedModel: ModelOption?): String? = runCatching {
        val statusConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/status").openConnection() as HttpURLConnection).apply {
            connectTimeout = 1000
            readTimeout = 2000
            bridge?.applyAuth(this)
        }
        if (statusConn.responseCode !in 200..299) return@runCatching null
        val statusJson = JSONObject(statusConn.inputStream.bufferedReader().use { it.readText() })
        if (!statusJson.optBoolean("installed", false)) return@runCatching null

        val createConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 4000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            bridge?.applyAuth(this)
        }
        createConn.outputStream.use { it.write("{}".toByteArray()) }
        if (createConn.responseCode !in 200..299) return@runCatching null
        val createJson = JSONObject(createConn.inputStream.bufferedReader().use { it.readText() })
        val sessionId = (createJson.optJSONObject("data") ?: createJson).optString("id")
        if (sessionId.isBlank()) return@runCatching null

        if (selectedModel != null) {
            val modelConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session/$sessionId/model").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 3000
                readTimeout = 5000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                bridge?.applyAuth(this)
            }
            val modelBody = JSONObject().put(
                "model",
                JSONObject().put("providerID", selectedModel.providerId).put("id", selectedModel.modelId),
            )
            modelConn.outputStream.use { it.write(modelBody.toString().toByteArray(Charsets.UTF_8)) }
            runCatching { modelConn.responseCode }
        }

        val promptConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session/$sessionId/prompt").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 60000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            bridge?.applyAuth(this)
        }
        val body = JSONObject().put("text", prompt)
        promptConn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        if (promptConn.responseCode !in 200..299) return@runCatching null

        // Poll session messages for the assistant reply
        repeat(45) {
            Thread.sleep(700)
            val listConn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/session/$sessionId/message?limit=6&order=desc").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3000
                readTimeout = 5000
                bridge?.applyAuth(this)
            }
            if (listConn.responseCode !in 200..299) return@repeat
            val listJson = JSONObject(listConn.inputStream.bufferedReader().use { it.readText() })
            val arr = listJson.optJSONArray("data") ?: return@repeat
            for (i in 0 until arr.length()) {
                val msg = arr.optJSONObject(i) ?: continue
                val roleOrType = msg.optString("type").ifBlank { msg.optString("role") }
                if (roleOrType != "assistant") continue
                val parts = msg.optJSONArray("content") ?: msg.optJSONArray("parts")
                val text = buildString {
                    if (parts != null) {
                        for (j in 0 until parts.length()) {
                            val p = parts.optJSONObject(j) ?: continue
                            val t = p.optString("text").ifBlank { p.optString("content") }
                            if (t.isNotBlank()) append(t)
                        }
                    }
                }
                if (text.isNotBlank()) return@runCatching text
            }
        }
        null
    }.getOrNull()
}

class AntigravityAdapter : AgentAdapter {
    override val kind = AgentKind.ANTIGRAVITY

    override fun runPrompt(
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption?,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent> = flow {
        val step1 = AgentStep(title = "Syncing Environment Context", detail = manifest.summaryLine(), state = TaskStepState.COMPLETED)
        emit(OrchestratorEvent.StepUpdate(step1))

        val apiKey = tokenProvider("antigravity")
        if (apiKey.isNullOrBlank()) {
            emit(OrchestratorEvent.NeedsToken("antigravity", "Paste your Gemini API key to activate Antigravity"))
            val failStep = AgentStep(title = "Antigravity Key Missing", detail = "Connect Antigravity in Vault to send live prompts", state = TaskStepState.FAILED)
            emit(
                OrchestratorEvent.Completed(
                    ChatMessage(
                        isUser = false,
                        agent = kind,
                        text = "Antigravity API key is not connected yet. Tap Connect to add your Gemini API key.",
                        steps = listOf(step1, failStep),
                    )
                )
            )
            return@flow
        }

        val step2 = AgentStep(title = "Calling Antigravity (Gemini 2.5 Flash)", detail = "generativelanguage.googleapis.com", state = TaskStepState.RUNNING)
        emit(OrchestratorEvent.StepUpdate(step2))

        val result = runCatching {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
            val sysText = "You are Antigravity inside OneCore Android app. ${manifest.summaryLine()}. Available tools: ${manifest.tools.joinToString(", ")}."
            val payload = JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysText))))
                put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            }
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 45000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("HTTP $code: ${body.take(300)}")
            val json = JSONObject(body)
            json.getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        }

        result.fold(
            onSuccess = { reply ->
                val doneStep = step2.copy(state = TaskStepState.COMPLETED, detail = "Response received")
                emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = reply, steps = listOf(step1, doneStep))))
            },
            onFailure = { err ->
                val failStep = step2.copy(state = TaskStepState.FAILED, detail = err.message ?: "Request failed")
                emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = "Antigravity error: ${err.message}", steps = listOf(step1, failStep))))
            },
        )
    }.flowOn(Dispatchers.IO)
}

class OneCoreOrchestrator(
    bridge: BridgeProcessManager? = null,
    adapters: List<AgentAdapter> = listOf(OpenCodeAdapter(bridge), AntigravityAdapter()),
) {
    private val registry: Map<AgentKind, AgentAdapter> = adapters.associateBy { it.kind }

    fun availableAgents(): List<AgentKind> = registry.keys.toList()

    fun dispatch(
        agent: AgentKind,
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption? = null,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent> {
        val adapter = registry[agent] ?: error("Agent ${agent.id} is not registered")
        return adapter.runPrompt(prompt, manifest, selectedModel, tokenProvider)
    }
}
