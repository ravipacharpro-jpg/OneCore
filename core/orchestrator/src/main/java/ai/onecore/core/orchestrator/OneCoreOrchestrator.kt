package ai.onecore.core.orchestrator

import ai.onecore.core.vault.CapabilityManifest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.UUID

enum class AgentKind(val id: String, val displayName: String, val subtitle: String) {
    OPENCODE("opencode", "OpenCode", "Multi-provider coding agent"),
    ANTIGRAVITY("antigravity", "Antigravity", "Cloud & local reasoning agent"),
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
    data class Completed(val finalMessage: ChatMessage) : OrchestratorEvent
}

interface AgentAdapter {
    val kind: AgentKind
    fun runPrompt(prompt: String, manifest: CapabilityManifest): Flow<OrchestratorEvent>
}

class OpenCodeAdapter : AgentAdapter {
    override val kind = AgentKind.OPENCODE

    override fun runPrompt(prompt: String, manifest: CapabilityManifest): Flow<OrchestratorEvent> = flow {
        val step1 = AgentStep(title = "Reading Capability Manifest", detail = manifest.summaryLine(), state = TaskStepState.COMPLETED)
        emit(OrchestratorEvent.StepUpdate(step1))
        delay(120)
        val step2 = AgentStep(title = "OpenCode Session", detail = "Prepared task context for: $prompt", state = TaskStepState.COMPLETED)
        emit(OrchestratorEvent.StepUpdate(step2))
        val reply = "OpenCode ready. ${manifest.summaryLine()}.\nReceived: \"$prompt\""
        emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = reply, steps = listOf(step1, step2))))
    }
}

class AntigravityAdapter : AgentAdapter {
    override val kind = AgentKind.ANTIGRAVITY

    override fun runPrompt(prompt: String, manifest: CapabilityManifest): Flow<OrchestratorEvent> = flow {
        val step1 = AgentStep(title = "Syncing Environment Context", detail = manifest.summaryLine(), state = TaskStepState.COMPLETED)
        emit(OrchestratorEvent.StepUpdate(step1))
        delay(120)
        val step2 = AgentStep(title = "Antigravity Hub", detail = "Routed task with tools: ${manifest.tools.joinToString(", ")}", state = TaskStepState.COMPLETED)
        emit(OrchestratorEvent.StepUpdate(step2))
        val reply = "Antigravity ready. ${manifest.summaryLine()}.\nReceived: \"$prompt\""
        emit(OrchestratorEvent.Completed(ChatMessage(isUser = false, agent = kind, text = reply, steps = listOf(step1, step2))))
    }
}

class OneCoreOrchestrator(
    adapters: List<AgentAdapter> = listOf(OpenCodeAdapter(), AntigravityAdapter()),
) {
    private val registry: Map<AgentKind, AgentAdapter> = adapters.associateBy { it.kind }

    fun availableAgents(): List<AgentKind> = registry.keys.toList()

    fun dispatch(agent: AgentKind, prompt: String, manifest: CapabilityManifest): Flow<OrchestratorEvent> {
        val adapter = registry[agent] ?: error("Agent ${agent.id} is not registered")
        return adapter.runPrompt(prompt, manifest)
    }
}
