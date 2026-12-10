package ai.onecore.feature.chat

import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.BridgeProcessManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class BridgeAuthStatus(
    val cliInstalled: Boolean = false,
    val signedIn: Boolean = false,
    val accountEmail: String = "",
    val statusDetail: String = "",
)

/**
 * Legacy helper kept only for any persisted labels; real auth state comes from the Go bridge.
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
        if (!current.any { it.equals(clean, ignoreCase = true) }) current.add(clean)
        val arr = JSONArray().apply { current.forEach { put(it) } }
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

internal fun AgentKind.supportsLocalBridgeOAuth(): Boolean = when (this) {
    AgentKind.ANTIGRAVITY,
    AgentKind.CODEX -> true
    else -> false
}

internal fun openChromeCustomTab(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtras(
            Bundle().apply {
                putBinder("android.support.customtabs.extra.SESSION", null)
                putInt("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF0F1419.toInt())
            },
        )
    }
    runCatching { context.startActivity(intent) }
}

private fun bridgeGet(bridgeAuth: BridgeProcessManager, path: String): JSONObject? = runCatching {
    val conn = (URL("${BridgeProcessManager.BASE_URL}$path").openConnection() as HttpURLConnection).apply {
        connectTimeout = 4000
        readTimeout = 6000
        bridgeAuth.applyAuth(this)
    }
    val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
    JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty())
}.getOrNull()

private fun bridgePost(bridgeAuth: BridgeProcessManager, path: String, jsonBody: String = "{}"): JSONObject? = runCatching {
    val conn = (URL("${BridgeProcessManager.BASE_URL}$path").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 5000
        readTimeout = 15000
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        bridgeAuth.applyAuth(this)
    }
    conn.outputStream.use { it.write(jsonBody.toByteArray()) }
    val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
    JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty())
}.getOrNull()

/**
 * Queries the real live Go bridge for Antigravity or Codex login state (never fakes Connected).
 */
internal suspend fun fetchBridgeAuthStatus(context: Context, kind: AgentKind): BridgeAuthStatus = withContext(Dispatchers.IO) {
    val bridgeAuth = BridgeProcessManager(context)
    when (kind) {
        AgentKind.ANTIGRAVITY -> {
            val cli = bridgeGet(bridgeAuth, "/api/agy/cli")
            val installed = cli?.optBoolean("installed", false) == true
            val acct = bridgeGet(bridgeAuth, "/api/agy/accounts")
            val email = acct?.optString("activeEmail", "").orEmpty()
            val loggedIn = email.isNotBlank() || acct?.optBoolean("loggedIn", false) == true
            BridgeAuthStatus(
                cliInstalled = installed,
                signedIn = loggedIn,
                accountEmail = email,
                statusDetail = when {
                    loggedIn && email.isNotBlank() -> email
                    installed -> "Ready for Google Sign-In"
                    else -> "Sign in to set up Antigravity"
                },
            )
        }
        AgentKind.CODEX -> {
            val st = bridgeGet(bridgeAuth, "/api/codex/status")
            val installed = st?.optBoolean("installed", false) == true
            val running = st?.optBoolean("running", false) == true
            var loggedIn = false
            var email = ""
            if (installed && running) {
                val acctRes = bridgePost(
                    bridgeAuth,
                    "/api/codex/rpc",
                    JSONObject().put("method", "account/read").put("params", JSONObject()).put("timeout_ms", 4000).toString(),
                )
                val res = acctRes?.optJSONObject("result")
                val accountObj = res?.optJSONObject("account")
                email = accountObj?.optString("email", "").orEmpty()
                loggedIn = accountObj != null && email.isNotBlank()
            }
            BridgeAuthStatus(
                cliInstalled = installed,
                signedIn = loggedIn,
                accountEmail = email,
                statusDetail = when {
                    loggedIn && email.isNotBlank() -> email
                    installed -> "Ready for OpenAI Sign-In"
                    else -> "Sign in to set up Codex"
                },
            )
        }
        else -> BridgeAuthStatus()
    }
}

/**
 * Runs AntiGem's exact 1-click browser OAuth flow via the local Go bridge:
 * 1. Ensures bridge + CLI (`agy` or `codex`) is installed
 * 2. Requests the real OAuth URL from Go bridge (/api/auth/start-login or /api/codex/rpc account/login/start)
 * 3. Opens Chrome Custom Tab so user picks Gmail in 1 tap -> "Login done" page -> returns logged-in to TunTun!
 */
internal suspend fun launchDirectBrowserSignIn(
    context: Context,
    kind: AgentKind,
    onProgress: (String) -> Unit = {},
): Boolean = withContext(Dispatchers.IO) {
    val bridgeAuth = BridgeProcessManager(context)
    bridgeAuth.ensureStarted()

    if (kind == AgentKind.ANTIGRAVITY) {
        val cli = bridgeGet(bridgeAuth, "/api/agy/cli")
        if (cli?.optBoolean("installed", false) != true) {
            onProgress("Preparing Antigravity runtime...")
            bridgePost(bridgeAuth, "/api/agy/cli/install")
            repeat(20) {
                delay(1500)
                if (bridgeGet(bridgeAuth, "/api/agy/cli")?.optBoolean("installed", false) == true) return@repeat
            }
        }
        onProgress("Starting Google Sign-In...")
        bridgePost(bridgeAuth, "/api/auth/start-login")
        var oauthUrl = ""
        repeat(12) {
            delay(500)
            val u = bridgeGet(bridgeAuth, "/api/auth/login-url")?.optString("loginUrl", "").orEmpty()
            if (u.isNotBlank()) {
                oauthUrl = u
                return@repeat
            }
        }
        if (oauthUrl.isNotBlank()) {
            onProgress("Opening Chrome for 1-tap Gmail Sign-In...")
            openChromeCustomTab(context, oauthUrl)
            return@withContext true
        }
        onProgress("Could not start Google OAuth yet. Ensure Linux Environment is installed and try again.")
        return@withContext false
    }

    if (kind == AgentKind.CODEX) {
        val st = bridgeGet(bridgeAuth, "/api/codex/status")
        if (st?.optBoolean("installed", false) != true) {
            onProgress("Preparing OpenAI Codex runtime...")
            bridgePost(bridgeAuth, "/api/codex/cli/install")
            repeat(20) {
                delay(1500)
                if (bridgeGet(bridgeAuth, "/api/codex/status")?.optBoolean("installed", false) == true) return@repeat
            }
        }
        onProgress("Starting Codex OAuth...")
        bridgePost(bridgeAuth, "/api/codex/start")
        val rpcRes = bridgePost(
            bridgeAuth,
            "/api/codex/rpc",
            JSONObject()
                .put("method", "account/login/start")
                .put("params", JSONObject().put("type", "chatgpt"))
                .put("timeout_ms", 10000)
                .toString(),
        )
        val res = rpcRes?.optJSONObject("result")
        val authUrl = res?.optString("authUrl", "").orEmpty()
            .ifBlank { res?.optString("url", "").orEmpty() }
        if (authUrl.isNotBlank()) {
            onProgress("Opening Chrome for 1-tap Sign-In...")
            openChromeCustomTab(context, authUrl)
            return@withContext true
        }
        val errMsg = rpcRes?.optString("error", "").orEmpty()
        onProgress(
            if (errMsg.isNotBlank()) "Codex login error: $errMsg"
            else "Codex CLI not ready yet. Ensure Linux Environment is installed and try again.",
        )
        return@withContext false
    }
    false
}
