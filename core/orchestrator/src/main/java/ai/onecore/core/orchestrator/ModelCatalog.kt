package ai.onecore.core.orchestrator

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ModelOption(
    val providerId: String,
    val modelId: String,
    val displayName: String,
    val isFree: Boolean = false,
    val supportsReasoning: Boolean = false,
)

object BridgeCatalog {
    suspend fun fetchOpenCodeModels(bridge: BridgeProcessManager): List<ModelOption> = withContext(Dispatchers.IO) {
        if (!bridge.awaitReady(8000L)) return@withContext emptyList()
        val first = queryOpenCodeModelsOnce(bridge)
        if (first.isNotEmpty()) return@withContext first
        delay(1500)
        queryOpenCodeModelsOnce(bridge)
    }

    private fun queryOpenCodeModelsOnce(bridge: BridgeProcessManager): List<ModelOption> = runCatching {
        val conn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/model").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 35000
            bridge.applyAuth(this)
        }
        if (conn.responseCode !in 200..299) return@runCatching emptyList()
        val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val arr = root.optJSONArray("data") ?: return@runCatching emptyList()
        val list = mutableListOf<ModelOption>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            if (m.optString("type", "chat") != "chat") continue
            if (!m.optBoolean("enabled", true)) continue
            if (m.optString("status") == "deprecated") continue
            val pid = m.optString("providerID")
            val mid = m.optString("id")
            val name = m.optString("name").ifBlank { mid }
            val costArr = m.optJSONArray("cost")
            val firstCost = costArr?.optJSONObject(0)
            val isFree = pid == "opencode" || mid.contains("free", ignoreCase = true) ||
                (firstCost != null && firstCost.optDouble("input", 1.0) == 0.0 && firstCost.optDouble("output", 1.0) == 0.0)
            val supportsReasoning = m.optJSONObject("compatibility")?.has("reasoningField") == true ||
                m.optJSONObject("capabilities")?.optBoolean("reasoning", false) == true
            list.add(
                ModelOption(
                    providerId = pid,
                    modelId = mid,
                    displayName = name,
                    isFree = isFree,
                    supportsReasoning = supportsReasoning,
                )
            )
        }
        list.sortedWith(compareByDescending<ModelOption> { it.isFree }.thenBy { it.displayName })
    }.onFailure {
        android.util.Log.w("OneCoreModel", "queryOpenCodeModelsOnce failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(emptyList())

    suspend fun startAntigravityGoogleLogin(bridge: BridgeProcessManager): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("${BridgeProcessManager.BASE_URL}/api/auth/start-login").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                bridge.applyAuth(this)
            }
            conn.outputStream.use { it.write("{}".toByteArray()) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (conn.responseCode !in 200..299) error("Bridge HTTP ${conn.responseCode}: ${text.take(200)}")
            val json = JSONObject(text)
            val url = json.optString("url").ifBlank { json.optString("login_url") }
            if (url.isBlank()) error("No login URL returned by Antigravity Hub")
            url
        }
    }
}
