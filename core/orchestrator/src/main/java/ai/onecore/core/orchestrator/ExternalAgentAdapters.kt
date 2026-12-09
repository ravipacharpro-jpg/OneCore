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
            val workspaceRoot = bridge?.workspaceDir?.absolutePath ?: "/sdcard"
            val ghToken = bridge?.let { runCatching { VaultRepository(it.appContext).getToken("github") }.getOrNull() }
                ?: tokenProvider("github")
            val sysPrompt = buildString {
                append("You are Google AI Studio inside TunTun Android app. ")
                append("You have local device tools (run_shell, read_file, write_file, list_files) rooted at `$workspaceRoot` with access to phone files, ADB (`adb`), and GitHub (`gh` / `GITHUB_TOKEN`). ")
                if (!ghToken.isNullOrBlank()) append("GitHub token is connected. ")
                if (bridge != null && DynamicIslandPrefs.isGlobalContextEnabled(bridge.appContext)) {
                    val topics = ChatHistoryRepository(bridge.appContext).sessions.value
                        .take(5).mapNotNull { it.title.trim().takeIf { t -> t.isNotBlank() } }.distinct()
                    if (topics.isNotEmpty()) append("Recent topics: ${topics.joinToString(" | ")}. ")
                }
                append("Use tools when the user asks to inspect files, run ADB, or interact with GitHub. Reply clearly and concisely.")
            }

            val toolsDecl = JSONArray().put(
                JSONObject().put(
                    "functionDeclarations",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("name", "run_shell")
                                .put("description", "Run a shell, adb, or git/gh command in the TunTun workspace.")
                                .put(
                                    "parameters",
                                    JSONObject()
                                        .put("type", "OBJECT")
                                        .put("properties", JSONObject().put("command", JSONObject().put("type", "STRING")))
                                        .put("required", JSONArray().put("command")),
                                ),
                        )
                        .put(
                            JSONObject()
                                .put("name", "read_file")
                                .put("description", "Read a file from the phone or workspace.")
                                .put(
                                    "parameters",
                                    JSONObject()
                                        .put("type", "OBJECT")
                                        .put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")))
                                        .put("required", JSONArray().put("path")),
                                ),
                        )
                        .put(
                            JSONObject()
                                .put("name", "write_file")
                                .put("description", "Write text content to a file in the phone or workspace.")
                                .put(
                                    "parameters",
                                    JSONObject()
                                        .put("type", "OBJECT")
                                        .put(
                                            "properties",
                                            JSONObject()
                                                .put("path", JSONObject().put("type", "STRING"))
                                                .put("content", JSONObject().put("type", "STRING")),
                                        )
                                        .put("required", JSONArray().put("path").put("content")),
                                ),
                        )
                        .put(
                            JSONObject()
                                .put("name", "list_files")
                                .put("description", "List files in a directory.")
                                .put(
                                    "parameters",
                                    JSONObject()
                                        .put("type", "OBJECT")
                                        .put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")))
                                        .put("required", JSONArray().put("path")),
                                ),
                        ),
                ),
            )

            val contents = JSONArray().put(
                JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt))),
            )

            fun resolveLocalFile(rawPath: String): File {
                val f = File(rawPath)
                return if (f.isAbsolute) f else File(workspaceRoot, rawPath)
            }

            fun execLocalTool(name: String, args: JSONObject): String = runCatching {
                when (name) {
                    "read_file" -> {
                        val f = resolveLocalFile(args.optString("path"))
                        if (!f.exists()) "File not found: ${f.absolutePath}" else f.readText().take(16_000)
                    }
                    "write_file" -> {
                        val f = resolveLocalFile(args.optString("path"))
                        f.parentFile?.mkdirs()
                        f.writeText(args.optString("content"))
                        "Wrote ${f.length()} bytes to ${f.absolutePath}"
                    }
                    "list_files" -> {
                        val f = resolveLocalFile(args.optString("path").ifBlank { "." })
                        if (!f.exists()) "Not found: ${f.absolutePath}"
                        else f.listFiles()?.take(100)?.joinToString("\n") {
                            if (it.isDirectory) "${it.name}/" else "${it.name} (${it.length()}B)"
                        }.orEmpty().ifBlank { "(empty)" }
                    }
                    "run_shell" -> {
                        val cmd = args.optString("command")
                        val shellBin = bridge?.let { File(it.prefixDir, "bin/bash").takeIf { b -> b.exists() }?.absolutePath } ?: "/system/bin/sh"
                        val pb = ProcessBuilder(shellBin, "-c", cmd).apply {
                            directory(File(workspaceRoot).takeIf { it.exists() })
                            redirectErrorStream(true)
                            environment().apply {
                                bridge?.let { b ->
                                    put("HOME", b.homeDir.absolutePath)
                                    put("PREFIX", b.prefixDir.absolutePath)
                                    put("PATH", "${b.prefixDir.absolutePath}/bin:${System.getenv("PATH").orEmpty()}")
                                }
                                if (!ghToken.isNullOrBlank()) {
                                    put("GITHUB_TOKEN", ghToken)
                                    put("GH_TOKEN", ghToken)
                                }
                            }
                        }
                        val proc = pb.start()
                        val out = proc.inputStream.bufferedReader().use { it.readText() }
                        val exit = proc.waitFor()
                        "exit=$exit\n${out.take(12_000)}"
                    }
                    else -> "Unknown tool: $name"
                }
            }.getOrElse { "Tool error: ${it.message}" }

            var finalText = ""
            for (turn in 0 until 6) {
                val body = JSONObject().apply {
                    put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
                    put("contents", contents)
                    if (bridge != null) put("tools", toolsDecl)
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
                val modelContent = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")
                val parts = modelContent?.optJSONArray("parts") ?: JSONArray()
                val calls = mutableListOf<JSONObject>()
                val texts = mutableListOf<String>()
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    if (p.has("functionCall")) calls.add(p.getJSONObject("functionCall"))
                    p.optString("text").takeIf { it.isNotBlank() }?.let { texts.add(it) }
                }
                if (calls.isEmpty()) {
                    finalText = texts.joinToString("\n").trim()
                    break
                }
                contents.put(modelContent)
                val fnRespParts = JSONArray()
                for (fc in calls) {
                    val fnName = fc.optString("name")
                    val fnArgs = fc.optJSONObject("args") ?: JSONObject()
                    val toolOut = execLocalTool(fnName, fnArgs)
                    fnRespParts.put(
                        JSONObject().put(
                            "functionResponse",
                            JSONObject()
                                .put("name", fnName)
                                .put("response", JSONObject().put("result", toolOut)),
                        ),
                    )
                }
                contents.put(JSONObject().put("role", "user").put("parts", fnRespParts))
            }
            finalText.ifBlank { "Empty response from Google AI Studio." }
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

/**
 * DeepSeek Cloud adapter — directs users to DeepSeek's login-based Cloud UI inside TunTun
 * with TunTun theme, multi-account switcher, Start.io ads, and local Device Tools (ADB/Files/GitHub).
 */
class DeepSeekAdapter(private val bridge: BridgeProcessManager? = null) : AgentAdapter {
    override val kind = AgentKind.DEEPSEEK

    override fun runPrompt(
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption?,
        reasoningLevel: String,
        agentMode: String,
        existingSessionId: String?,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent> = flow {
        val step = AgentStep(title = "DeepSeek Cloud Mode", detail = "Login-based Cloud UI + TunTun Tools", state = TaskStepState.COMPLETED)
        emit(OrchestratorEvent.StepUpdate(step))
        emit(
            OrchestratorEvent.Completed(
                ChatMessage(
                    isUser = false,
                    agent = kind,
                    text = "DeepSeek runs via **Login Cloud UI** (no API key needed).\n\nOpen **Settings → AI Agents → DeepSeek → Open Cloud UI** to log in, switch accounts, and use the **Device Tools (ADB · Files · GitHub)** bar directly inside DeepSeek.",
                )
            )
        )
    }.flowOn(Dispatchers.IO)
}

/**
 * Gemini Cloud Web adapter — opens gemini.google.com inside TunTun with Live Voice mic support,
 * TunTun theme, multi-account Google Sign-In, Start.io ads, and Device Tools (ADB/Files/GitHub).
 */
class GeminiWebAdapter(private val bridge: BridgeProcessManager? = null) : AgentAdapter {
    override val kind = AgentKind.GEMINI_WEB

    override fun runPrompt(
        prompt: String,
        manifest: CapabilityManifest,
        selectedModel: ModelOption?,
        reasoningLevel: String,
        agentMode: String,
        existingSessionId: String?,
        tokenProvider: (String) -> String?,
    ): Flow<OrchestratorEvent> = flow {
        val step = AgentStep(title = "Gemini Cloud & Voice", detail = "Login-based Cloud UI + Mic + TunTun Tools", state = TaskStepState.COMPLETED)
        emit(OrchestratorEvent.StepUpdate(step))
        emit(
            OrchestratorEvent.Completed(
                ChatMessage(
                    isUser = false,
                    agent = kind,
                    text = "Gemini runs via **Login Cloud UI + Live Voice** (no API key needed).\n\nOpen **Settings → AI Agents → Gemini → Open Cloud UI** to log in, switch Google accounts, use Live Voice, and run **Device Tools (ADB · Files · GitHub)**.",
                )
            )
        )
    }.flowOn(Dispatchers.IO)
}
