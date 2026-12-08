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
    val variants: List<String> = emptyList(),
)

data class OpenCodeIntegration(
    val id: String,
    val name: String,
    val supportsKey: Boolean,
    val supportsOAuth: Boolean,
    val isConnected: Boolean,
)

object BridgeCatalog {
    suspend fun warmUpOpenCode(bridge: BridgeProcessManager) = withContext(Dispatchers.IO) {
        if (!bridge.awaitReady(10000L)) return@withContext
        runCatching {
            val conn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/start").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4000
                readTimeout = 20000
                doOutput = true
                bridge.applyAuth(this)
            }
            conn.outputStream.use { it.write("{}".toByteArray()) }
            conn.responseCode
        }
    }

    suspend fun fetchOpenCodeModels(bridge: BridgeProcessManager): List<ModelOption> = withContext(Dispatchers.IO) {
        if (!bridge.awaitReady(10000L)) return@withContext emptyList()
        repeat(5) { attempt ->
            val list = queryOpenCodeModelsOnce(bridge)
            if (list.isNotEmpty()) return@withContext list
            if (attempt < 4) delay(1200)
        }
        emptyList()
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
            val variantsList = mutableListOf<String>()
            val variantsObj = m.optJSONObject("variants")
            if (variantsObj != null) {
                val keys = variantsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next().trim()
                    if (k.isNotEmpty()) {
                        variantsList.add(k.replaceFirstChar { it.uppercase() })
                    }
                }
            } else {
                val variantsArr = m.optJSONArray("variants")
                if (variantsArr != null) {
                    for (j in 0 until variantsArr.length()) {
                        val obj = variantsArr.optJSONObject(j)
                        val raw = obj?.optString("id")?.trim()?.ifBlank { null }
                            ?: variantsArr.optString(j).trim().takeUnless { it.startsWith("{") }
                            ?: ""
                        if (raw.isNotEmpty()) {
                            val label = if (raw.equals("xhigh", ignoreCase = true)) {
                                "XHigh"
                            } else {
                                raw.replaceFirstChar { it.uppercase() }
                            }
                            if (label !in variantsList) variantsList.add(label)
                        }
                    }
                }
            }
            list.add(
                ModelOption(
                    providerId = pid,
                    modelId = mid,
                    displayName = name,
                    isFree = isFree,
                    supportsReasoning = supportsReasoning,
                    variants = variantsList,
                )
            )
        }
        list.sortedWith(compareByDescending<ModelOption> { it.isFree }.thenBy { it.displayName })
    }.onFailure {
        android.util.Log.w("OneCoreModel", "queryOpenCodeModelsOnce failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(emptyList())

    suspend fun fetchOpenCodeIntegrations(bridge: BridgeProcessManager): List<OpenCodeIntegration> = withContext(Dispatchers.IO) {
        if (!bridge.awaitReady(10000L)) return@withContext emptyList()
        repeat(4) { attempt ->
            val list = queryIntegrationsOnce(bridge)
            if (list.isNotEmpty()) return@withContext list
            if (attempt < 3) delay(1200)
        }
        emptyList()
    }

    private fun queryIntegrationsOnce(bridge: BridgeProcessManager): List<OpenCodeIntegration> = runCatching {
        val conn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/integration").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 35000
            bridge.applyAuth(this)
        }
        if (conn.responseCode !in 200..299) return@runCatching emptyList()
        val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val arr = root.optJSONArray("data") ?: return@runCatching emptyList()
        val list = mutableListOf<OpenCodeIntegration>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id")
            val name = obj.optString("name").ifBlank { id }
            val methods = obj.optJSONArray("methods")
            var hasKey = false
            var hasOAuth = false
            if (methods != null) {
                for (j in 0 until methods.length()) {
                    when (methods.optJSONObject(j)?.optString("type")) {
                        "key" -> hasKey = true
                        "oauth" -> hasOAuth = true
                    }
                }
            }
            val conns = obj.optJSONArray("connections")
            val connected = conns != null && conns.length() > 0
            list.add(OpenCodeIntegration(id = id, name = name, supportsKey = hasKey, supportsOAuth = hasOAuth, isConnected = connected))
        }
        list.sortedWith(compareByDescending<OpenCodeIntegration> { it.isConnected }.thenBy { it.name.lowercase() })
    }.getOrDefault(emptyList())

    suspend fun connectOpenCodeKey(
        bridge: BridgeProcessManager,
        integrationId: String,
        apiKey: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!bridge.awaitReady(8000L)) error("OpenCode bridge is not ready")
            val conn = (URL("${BridgeProcessManager.BASE_URL}/api/opencode/x/integration/$integrationId/connect/key").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                bridge.applyAuth(this)
            }
            val payload = org.json.JSONObject()
                .put("key", apiKey.trim())
                .put("label", "Added from OneCore")
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                error("HTTP $code: ${err.take(200)}")
            }
            Unit
        }
    }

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
