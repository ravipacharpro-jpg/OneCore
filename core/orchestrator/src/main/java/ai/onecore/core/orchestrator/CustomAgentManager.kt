package ai.onecore.core.orchestrator

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class CustomAgentProfile(
    val id: String,
    val displayName: String,
    val subtitle: String = "Provisioned CLI agent",
    val command: String,
    val homeDir: String,
    val authCommand: String = "",
    val modelFlag: String = "-m",
    val defaultModel: String = "",
    val models: List<String> = emptyList(),
)

class CustomAgentManager(private val bridge: BridgeProcessManager) {

    private val configFile: File
        get() = File(bridge.homeDir, ".config/onecore/agents.json")

    fun loadAgents(): List<CustomAgentProfile> {
        if (!configFile.exists()) return emptyList()
        return runCatching {
            val raw = configFile.readText().trim()
            if (raw.isEmpty()) return@runCatching emptyList()
            val arr = if (raw.startsWith("[")) JSONArray(raw) else JSONObject(raw).optJSONArray("agents") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val name = o.optString("displayName").trim().ifBlank { id }
                    val cmd = o.optString("command").trim()
                    if (id.isBlank() || cmd.isBlank()) continue
                    val home = o.optString("homeDir").trim().ifBlank {
                        File(bridge.homeDir, ".onecore-agents/$id").absolutePath
                    }
                    val modelsArr = o.optJSONArray("models")
                    val models = buildList {
                        if (modelsArr != null) {
                            for (j in 0 until modelsArr.length()) {
                                val m = modelsArr.optString(j).trim()
                                if (m.isNotBlank()) add(m)
                            }
                        }
                    }
                    add(
                        CustomAgentProfile(
                            id = id,
                            displayName = name,
                            subtitle = o.optString("subtitle").trim().ifBlank { "Isolated CLI agent" },
                            command = cmd,
                            homeDir = home,
                            authCommand = o.optString("authCommand").trim(),
                            modelFlag = o.optString("modelFlag").trim().ifBlank { "-m" },
                            defaultModel = o.optString("defaultModel").trim(),
                            models = models,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun runPrompt(
        agent: CustomAgentProfile,
        prompt: String,
        selectedModel: ModelOption?,
        agentMode: String = "build",
        tokenProvider: (String) -> String? = { null },
    ): Flow<OrchestratorEvent> = flow {
        val isolatedHome = File(agent.homeDir).apply { mkdirs() }
        val step = AgentStep(
            title = agent.displayName,
            detail = "Isolated runtime (${isolatedHome.name})",
            state = TaskStepState.RUNNING,
        )
        emit(OrchestratorEvent.StepUpdate(step))

        val bash = File(bridge.prefixDir, "bin/bash").takeIf { it.exists() }?.absolutePath ?: "/system/bin/sh"
        val modelId = selectedModel?.takeIf { it.providerId == "custom:${agent.id}" }?.modelId?.ifBlank { null }
            ?: agent.defaultModel.ifBlank { null }
        val modelArg = if (modelId != null && agent.modelFlag.isNotBlank()) "${agent.modelFlag} \"$modelId\"" else ""
        val escapedPrompt = prompt.replace("'", "'\"'\"'")
        val fullCmd = "${agent.command} $modelArg '$escapedPrompt'"

        val outBuf = StringBuilder()
        val result = runCatching {
            val pb = ProcessBuilder(bash, "-lc", fullCmd).apply {
                directory(bridge.workspaceDir)
                redirectErrorStream(true)
                environment().apply {
                    put("HOME", isolatedHome.absolutePath)
                    put("PREFIX", bridge.prefixDir.absolutePath)
                    put("TMPDIR", File(bridge.prefixDir, "tmp").apply { mkdirs() }.absolutePath)
                    put("LD_LIBRARY_PATH", "${bridge.prefixDir.absolutePath}/lib:${bridge.prefixDir.absolutePath}/glibc/lib")
                    val certPath = File(bridge.prefixDir, "etc/tls/cert.pem").absolutePath
                    put("SSL_CERT_FILE", certPath)
                    put("CURL_CA_BUNDLE", certPath)
                    put("NODE_EXTRA_CA_CERTS", certPath)
                    put("TERMUX_VERSION", "0.118.0")
                    put("ONECORE_AGENT_MODE", agentMode)
                    tokenProvider("github")?.takeIf { it.isNotBlank() }?.let { gh ->
                        put("GH_TOKEN", gh)
                        put("GITHUB_TOKEN", gh)
                    }
                    put(
                        "PATH",
                        "${isolatedHome.absolutePath}/.npm-global/bin:${isolatedHome.absolutePath}/.local/bin:" +
                            "${bridge.homeDir.absolutePath}/.npm-global/bin:${bridge.prefixDir.absolutePath}/bin:/system/bin",
                    )
                }
            }
            val proc = pb.start()
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    outBuf.appendLine(line)
                    emit(OrchestratorEvent.ContentDelta(outBuf.toString()))
                }
            }
            val code = proc.waitFor()
            if (code != 0 && outBuf.isBlank()) error("${agent.displayName} exited with code $code")
            outBuf.toString().trim()
        }

        result.fold(
            onSuccess = { reply ->
                val finalReply = OneCoreOrchestrator.processGitHubIssueTag(
                    reply.ifBlank { "(No output from ${agent.displayName})" },
                    tokenProvider("github"),
                )
                val done = step.copy(state = TaskStepState.COMPLETED)
                emit(OrchestratorEvent.StepUpdate(done))
                emit(
                    OrchestratorEvent.Completed(
                        ChatMessage(
                            isUser = false,
                            agent = AgentKind.CUSTOM,
                            text = finalReply,
                            steps = listOf(done),
                        ),
                    ),
                )
            },
            onFailure = { err ->
                val fail = step.copy(detail = err.message ?: "Error", state = TaskStepState.FAILED)
                emit(OrchestratorEvent.StepUpdate(fail))
                emit(
                    OrchestratorEvent.Completed(
                        ChatMessage(
                            isUser = false,
                            agent = AgentKind.CUSTOM,
                            text = "${agent.displayName} error: ${err.message}",
                            steps = listOf(fail),
                        ),
                    ),
                )
            },
        )
    }

    suspend fun runLogin(
        agent: CustomAgentProfile,
        onAuthUrl: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val authCmd = agent.authCommand.ifBlank { error("No login command configured for ${agent.displayName}") }
            val isolatedHome = File(agent.homeDir).apply { mkdirs() }
            val bash = File(bridge.prefixDir, "bin/bash").takeIf { it.exists() }?.absolutePath ?: "/system/bin/sh"
            val pb = ProcessBuilder(bash, "-lc", authCmd).apply {
                directory(bridge.workspaceDir)
                redirectErrorStream(true)
                environment().apply {
                    put("HOME", isolatedHome.absolutePath)
                    put("PREFIX", bridge.prefixDir.absolutePath)
                    put("TMPDIR", File(bridge.prefixDir, "tmp").apply { mkdirs() }.absolutePath)
                    put("LD_LIBRARY_PATH", "${bridge.prefixDir.absolutePath}/lib:${bridge.prefixDir.absolutePath}/glibc/lib")
                    val certPath = File(bridge.prefixDir, "etc/tls/cert.pem").absolutePath
                    put("SSL_CERT_FILE", certPath)
                    put("CURL_CA_BUNDLE", certPath)
                    put("NODE_EXTRA_CA_CERTS", certPath)
                    put("TERMUX_VERSION", "0.118.0")
                    put("NO_BROWSER", "true")
                    put(
                        "PATH",
                        "${isolatedHome.absolutePath}/.npm-global/bin:${isolatedHome.absolutePath}/.local/bin:" +
                            "${bridge.homeDir.absolutePath}/.npm-global/bin:${bridge.prefixDir.absolutePath}/bin:/system/bin",
                    )
                }
            }
            val proc = pb.start()
            val urlRegex = Regex("""https://[^\s"'<>]+""")
            var opened = false
            val out = StringBuilder()
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    out.appendLine(line)
                    val m = urlRegex.find(line)
                    if (m != null && !opened) {
                        opened = true
                        onAuthUrl(m.value)
                    }
                }
            }
            val code = proc.waitFor()
            if (code != 0) error(out.toString().trim().take(300).ifBlank { "Login exited with $code" })
            "${agent.displayName} login completed"
        }
    }

    private fun writeAgents(agents: List<CustomAgentProfile>) {
        val arr = JSONArray()
        agents.forEach { a ->
            arr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("displayName", a.displayName)
                    .put("subtitle", a.subtitle)
                    .put("command", a.command)
                    .put("homeDir", a.homeDir)
                    .put("authCommand", a.authCommand)
                    .put("modelFlag", a.modelFlag)
                    .put("defaultModel", a.defaultModel)
                    .put("models", JSONArray(a.models)),
            )
        }
        configFile.parentFile?.mkdirs()
        configFile.writeText(arr.toString(2))
    }

    fun saveAgent(profile: CustomAgentProfile) {
        val updated = loadAgents().filterNot { it.id == profile.id } + profile
        writeAgents(updated)
    }

    suspend fun installFreeBuff(
        onStatus: (String) -> Unit = {},
    ): Result<CustomAgentProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val bash = File(bridge.prefixDir, "bin/bash").takeIf { it.exists() }?.absolutePath
                ?: error("Install Linux Environment first in Modules.")
            val isolatedHome = File(bridge.homeDir, ".onecore-agents/freebuff").apply { mkdirs() }
            val npmGlobal = File(isolatedHome, ".npm-global").apply { mkdirs() }
            val tmpDir = File(bridge.prefixDir, "tmp").apply { mkdirs() }
            val certPath = File(bridge.prefixDir, "etc/tls/cert.pem").absolutePath

            val setupScript = """
                set -e
                if ! command -v npm >/dev/null 2>&1; then
                  echo "__STATUS__:Installing Node.js..."
                  onecore-pkg install nodejs
                fi
                echo "__STATUS__:Installing FreeBuff CLI..."
                npm install -g --prefix "${npmGlobal.absolutePath}" freebuff --no-audit --no-fund
                export PATH="${npmGlobal.absolutePath}/bin:${'$'}PATH"
                freebuff --version >/dev/null 2>&1 || freebuff --help >/dev/null 2>&1
                echo "__STATUS__:Verified FreeBuff CLI"
            """.trimIndent()

            onStatus("Checking Linux environment...")
            val pb = ProcessBuilder(bash, "-lc", setupScript).apply {
                directory(bridge.workspaceDir)
                redirectErrorStream(true)
                environment().apply {
                    put("HOME", isolatedHome.absolutePath)
                    put("PREFIX", bridge.prefixDir.absolutePath)
                    put("TMPDIR", tmpDir.absolutePath)
                    put("LD_LIBRARY_PATH", "${bridge.prefixDir.absolutePath}/lib:${bridge.prefixDir.absolutePath}/glibc/lib")
                    put("SSL_CERT_FILE", certPath)
                    put("CURL_CA_BUNDLE", certPath)
                    put("NODE_EXTRA_CA_CERTS", certPath)
                    put("TERMUX_VERSION", "0.118.0")
                    put(
                        "PATH",
                        "${npmGlobal.absolutePath}/bin:${isolatedHome.absolutePath}/.local/bin:" +
                            "${bridge.homeDir.absolutePath}/.npm-global/bin:${bridge.prefixDir.absolutePath}/bin:/system/bin",
                    )
                }
            }

            val proc = pb.start()
            val out = StringBuilder()
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    if (line.startsWith("__STATUS__:")) {
                        onStatus(line.removePrefix("__STATUS__:").trim())
                    } else {
                        out.appendLine(line)
                    }
                }
            }
            val code = proc.waitFor()
            if (code != 0) {
                error(out.toString().trim().takeLast(240).ifBlank { "FreeBuff setup exited with code $code" })
            }

            val profile = CustomAgentProfile(
                id = "freebuff",
                displayName = "FreeBuff",
                subtitle = "CodebuffAI free coding CLI · Isolated",
                command = "freebuff",
                homeDir = isolatedHome.absolutePath,
                authCommand = "freebuff login",
                modelFlag = "",
                defaultModel = "freebuff-auto",
                models = listOf("freebuff-auto"),
            )
            saveAgent(profile)
            profile
        }
    }

    fun removeAgent(id: String) {
        writeAgents(loadAgents().filterNot { it.id == id })
        File(bridge.homeDir, ".onecore-agents/$id").deleteRecursively()
    }
}
