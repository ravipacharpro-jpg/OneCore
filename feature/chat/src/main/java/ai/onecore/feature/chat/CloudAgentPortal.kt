package ai.onecore.feature.chat

import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.BridgeProcessManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Stores signed-in account labels per cloud agent.
 */
internal object CloudAgentAccountStore {
    private const val PREFS = "tuntun_cloud_accounts"

    fun listAccounts(context: Context, agentKey: String): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("accounts_$agentKey", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList())
    }

    fun activeAccount(context: Context, agentKey: String): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val active = prefs.getString("active_$agentKey", "").orEmpty()
        return active.ifBlank { listAccounts(context, agentKey).firstOrNull().orEmpty() }
    }

    fun addOrSelectAccount(context: Context, agentKey: String, label: String) {
        val clean = label.trim()
        if (clean.isBlank()) return
        val current = listAccounts(context, agentKey).toMutableList()
        if (!current.any { it.equals(clean, ignoreCase = true) }) {
            current.add(clean)
        }
        val arr = JSONArray()
        current.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("accounts_$agentKey", arr.toString())
            .putString("active_$agentKey", clean)
            .apply()
    }

    fun switchAccount(context: Context, agentKey: String, label: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("active_$agentKey", label)
            .apply()
    }
}

internal fun AgentKind.isCloudAgent(): Boolean = when (this) {
    AgentKind.AI_STUDIO,
    AgentKind.CODEX,
    AgentKind.ANTIGRAVITY,
    AgentKind.DEEPSEEK,
    AgentKind.GEMINI_WEB -> true
    else -> false
}

internal fun AgentKind.supportsLocalBridgeOAuth(): Boolean = when (this) {
    AgentKind.ANTIGRAVITY,
    AgentKind.CODEX -> true
    else -> false
}

internal fun cloudUrlForAgent(kind: AgentKind): String = when (kind) {
    AgentKind.AI_STUDIO -> "https://aistudio.google.com/"
    AgentKind.CODEX -> "https://chatgpt.com/codex"
    AgentKind.ANTIGRAVITY -> "https://antigravity.google/"
    AgentKind.DEEPSEEK -> "https://chat.deepseek.com/"
    AgentKind.GEMINI_WEB -> "https://gemini.google.com/"
    else -> "https://aistudio.google.com/"
}

internal fun openChromeCustomTab(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Standard Android Custom Tabs extras (no extra dependency needed)
        putExtras(
            Bundle().apply {
                putBinder("android.support.customtabs.extra.SESSION", null)
                putInt("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF0F1419.toInt())
            },
        )
    }
    runCatching { context.startActivity(intent) }
}

/**
 * Opens Chrome Custom Tab for 1-tap Gmail login:
 * - Antigravity: uses Go bridge /api/auth/start-login -> /api/auth/login-url (returns logged-in to TunTun)
 * - Codex: tries /api/codex/rpc account/login/start, falls back to chatgpt.com/codex
 * - Gemini / AI Studio / DeepSeek: opens directly in Chrome Custom Tab (phone's Gmail accounts ready in 1 tap)
 */
internal fun launchDirectBrowserSignIn(context: Context, kind: AgentKind) {
    val agentKey = kind.name.lowercase()
    if (CloudAgentAccountStore.listAccounts(context, agentKey).isEmpty()) {
        CloudAgentAccountStore.addOrSelectAccount(context, agentKey, "Google Account 1")
    }
    if (kind == AgentKind.ANTIGRAVITY) {
        Thread {
            val bridgeAuth = BridgeProcessManager(context)
            var oauthUrl = ""
            runCatching {
                val startConn = (URL("${BridgeProcessManager.BASE_URL}/api/auth/start-login").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 4000
                    readTimeout = 6000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    bridgeAuth.applyAuth(this)
                }
                startConn.outputStream.use { it.write("{}".toByteArray()) }
                startConn.responseCode
                repeat(8) {
                    Thread.sleep(450)
                    val urlConn = (URL("${BridgeProcessManager.BASE_URL}/api/auth/login-url").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 3000
                        readTimeout = 4000
                        bridgeAuth.applyAuth(this)
                    }
                    val body = (if (urlConn.responseCode in 200..299) urlConn.inputStream else urlConn.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val u = runCatching { JSONObject(body).optString("loginUrl", "") }.getOrDefault("")
                    if (u.isNotBlank()) {
                        oauthUrl = u
                        return@repeat
                    }
                }
            }
            openChromeCustomTab(context, oauthUrl.ifBlank { cloudUrlForAgent(kind) })
        }.start()
        return
    }
    if (kind == AgentKind.CODEX) {
        Thread {
            val bridgeAuth = BridgeProcessManager(context)
            var authUrl = ""
            runCatching {
                val startConn = (URL("${BridgeProcessManager.BASE_URL}/api/codex/start").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 4000
                    readTimeout = 6000
                    doOutput = true
                    bridgeAuth.applyAuth(this)
                }
                startConn.outputStream.use { it.write("{}".toByteArray()) }
                startConn.responseCode

                val rpcConn = (URL("${BridgeProcessManager.BASE_URL}/api/codex/rpc").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 4000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    bridgeAuth.applyAuth(this)
                }
                val payload = JSONObject()
                    .put("method", "account/login/start")
                    .put("params", JSONObject().put("type", "chatgpt"))
                    .put("timeout_ms", 8000)
                rpcConn.outputStream.use { it.write(payload.toString().toByteArray()) }
                val body = (if (rpcConn.responseCode in 200..299) rpcConn.inputStream else rpcConn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                val res = JSONObject(body).optJSONObject("result")
                authUrl = res?.optString("authUrl", "").orEmpty()
                    .ifBlank { res?.optString("url", "").orEmpty() }
            }
            openChromeCustomTab(context, authUrl.ifBlank { cloudUrlForAgent(kind) })
        }.start()
        return
    }
    openChromeCustomTab(context, cloudUrlForAgent(kind))
}
