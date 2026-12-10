package ai.onecore.core.orchestrator

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class ChatSessionSummary(
    val id: String,
    val title: String,
    val agent: AgentKind,
    val customAgentId: String? = null,
    val remoteSessionId: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val pinned: Boolean = false,
)

class ChatHistoryRepository(context: Context) {
    private val dir = File(context.filesDir, "onecore-chats").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")

    /** Serializes read-modify-write of index.json and session files (saves can race). */
    private val mutex = Mutex()

    private val _sessions = MutableStateFlow<List<ChatSessionSummary>>(emptyList())
    val sessions: StateFlow<List<ChatSessionSummary>> = _sessions.asStateFlow()

    init {
        _sessions.value = readIndex()
    }

    fun newSessionId(): String = UUID.randomUUID().toString()

    suspend fun loadMessages(sessionId: String): List<ChatMessage> = withContext(Dispatchers.IO) {
        val f = File(dir, "$sessionId.json")
        if (!f.exists()) return@withContext emptyList()
        runCatching {
            val arr = JSONArray(f.readText())
            val out = ArrayList<ChatMessage>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val agent = AgentKind.entries.firstOrNull { it.id == o.optString("agent") } ?: AgentKind.OPENCODE
                val stepsArr = o.optJSONArray("steps")
                val steps = buildList {
                    if (stepsArr != null) {
                        for (j in 0 until stepsArr.length()) {
                            val s = stepsArr.optJSONObject(j) ?: continue
                            val st = runCatching { TaskStepState.valueOf(s.optString("state")) }.getOrDefault(TaskStepState.COMPLETED)
                            add(AgentStep(id = s.optString("id"), title = s.optString("title"), detail = s.optString("detail"), state = st))
                        }
                    }
                }
                out.add(
                    ChatMessage(
                        id = o.optString("id"),
                        isUser = o.optBoolean("isUser"),
                        agent = agent,
                        text = o.optString("text"),
                        imagePath = o.optString("imagePath").ifBlank { null },
                        attachmentPaths = o.optJSONArray("attachmentPaths")?.let { paths ->
                            buildList {
                                for (k in 0 until paths.length()) {
                                    paths.optString(k).takeIf { it.isNotBlank() }?.let { add(it) }
                                }
                            }
                        } ?: emptyList(),
                        steps = steps,
                        timestampMs = o.optLong("timestampMs", System.currentTimeMillis()),
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    suspend fun saveSession(
        sessionId: String,
        agent: AgentKind,
        messages: List<ChatMessage>,
        remoteSessionId: String? = null,
        customAgentId: String? = null,
    ) = withContext(Dispatchers.IO) {
        if (messages.isEmpty()) return@withContext
        val arr = JSONArray()
        messages.forEach { m ->
            val stepsArr = JSONArray()
            m.steps.forEach { s ->
                stepsArr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("title", s.title)
                        .put("detail", s.detail)
                        .put("state", s.state.name)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("isUser", m.isUser)
                    .put("agent", m.agent.id)
                    .put("text", m.text)
                    .put("imagePath", m.imagePath ?: "")
                    .put("attachmentPaths", JSONArray(m.attachmentPaths))
                    .put("steps", stepsArr)
                    .put("timestampMs", m.timestampMs)
            )
        }
        mutex.withLock {
            writeAtomic(File(dir, "$sessionId.json"), arr.toString())

            val firstUserText = messages.firstOrNull { it.isUser }?.text?.trim().orEmpty()
            val title = firstUserText.ifBlank { agent.displayName }.take(42)
            val current = _sessions.value.toMutableList()
            val existingIdx = current.indexOfFirst { it.id == sessionId }
            val updated = ChatSessionSummary(
                id = sessionId,
                title = title,
                agent = agent,
                customAgentId = customAgentId,
                remoteSessionId = remoteSessionId ?: current.getOrNull(existingIdx)?.remoteSessionId,
                updatedAtMs = System.currentTimeMillis(),
                pinned = current.getOrNull(existingIdx)?.pinned ?: false,
            )
            if (existingIdx >= 0) current[existingIdx] = updated else current.add(0, updated)
            val sorted = sortSessions(current).take(200)
            writeIndex(sorted)
            _sessions.value = sorted
        }
    }

    suspend fun renameSession(sessionId: String, title: String) = withContext(Dispatchers.IO) {
        val clean = title.trim().take(80)
        if (clean.isEmpty()) return@withContext
        mutex.withLock {
            val updated = _sessions.value.map { if (it.id == sessionId) it.copy(title = clean) else it }
            val sorted = sortSessions(updated).take(200)
            writeIndex(sorted)
            _sessions.value = sorted
        }
    }

    suspend fun setPinned(sessionId: String, pinned: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val updated = _sessions.value.map { if (it.id == sessionId) it.copy(pinned = pinned) else it }
            val sorted = sortSessions(updated).take(200)
            writeIndex(sorted)
            _sessions.value = sorted
        }
    }

    private fun sortSessions(list: List<ChatSessionSummary>): List<ChatSessionSummary> =
        list.sortedWith(compareByDescending<ChatSessionSummary> { it.pinned }.thenByDescending { it.updatedAtMs })

    suspend fun findRelevantSnippets(
        query: String,
        excludeSessionId: String? = null,
        limit: Int = 2,
    ): List<String> = withContext(Dispatchers.IO) {
        val terms = query.lowercase()
            .split(Regex("[^a-z0-9\\u0900-\\u097F]+"))
            .filter { it.length >= 3 }
            .distinct()
        if (terms.isEmpty()) return@withContext emptyList()

        val scored = mutableListOf<Pair<Int, String>>()
        for (summary in _sessions.value.take(10)) {
            if (summary.id == excludeSessionId) continue
            val f = File(dir, "${summary.id}.json")
            if (!f.exists()) continue
            runCatching {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val text = arr.optJSONObject(i)?.optString("text").orEmpty().trim()
                    if (text.length < 12) continue
                    val lower = text.lowercase()
                    val hits = terms.count { lower.contains(it) }
                    if (hits >= 2 || (terms.size == 1 && hits == 1)) {
                        scored.add(hits to "[${summary.title}]: ${text.take(200)}")
                    }
                }
            }
        }
        scored.sortedByDescending { it.first }
            .map { it.second }
            .distinct()
            .take(limit)
    }

    suspend fun deleteSession(sessionId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            File(dir, "$sessionId.json").delete()
            val updated = _sessions.value.filterNot { it.id == sessionId }
            writeIndex(updated)
            _sessions.value = updated
        }
    }

    /** Write via a temp file so a crash mid-write cannot leave a truncated JSON index. */
    private fun writeAtomic(file: File, content: String) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        runCatching {
            tmp.writeText(content)
            if (!tmp.renameTo(file)) {
                file.writeText(content)
                tmp.delete()
            }
        }.onFailure {
            runCatching { tmp.delete() }
            file.writeText(content)
        }
    }

    private fun readIndex(): List<ChatSessionSummary> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val agent = AgentKind.entries.firstOrNull { it.id == o.optString("agent") } ?: AgentKind.OPENCODE
                    val id = o.optString("id")
                    if (id.isBlank()) continue
                    add(
                        ChatSessionSummary(
                            id = id,
                            title = o.optString("title", "Chat"),
                            agent = agent,
                            customAgentId = o.optString("customAgentId").ifBlank { null },
                            remoteSessionId = o.optString("remoteSessionId").ifBlank { null },
                            updatedAtMs = o.optLong("updatedAtMs", 0L),
                            pinned = o.optBoolean("pinned", false),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeIndex(list: List<ChatSessionSummary>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("agent", s.agent.id)
                    .put("customAgentId", s.customAgentId ?: "")
                    .put("remoteSessionId", s.remoteSessionId ?: "")
                    .put("updatedAtMs", s.updatedAtMs)
                    .put("pinned", s.pinned)
            )
        }
        writeAtomic(indexFile, arr.toString())
    }
}
