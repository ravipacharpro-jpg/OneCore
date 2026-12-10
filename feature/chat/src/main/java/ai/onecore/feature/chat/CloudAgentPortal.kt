package ai.onecore.feature.chat

import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.BridgeProcessManager
import ai.onecore.core.orchestrator.ModelOption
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
 * Installs Antigravity (`agy`) or Codex (`codex`) CLI via the Go bridge with live progress updates.
 */
internal suspend fun installBridgeCli(
    context: Context,
    kind: AgentKind,
    onProgress: (Float, String) -> Unit,
): Boolean = withContext(Dispatchers.IO) {
    val bridgeAuth = BridgeProcessManager(context)
    val bashBin = java.io.File(bridgeAuth.prefixDir, "bin/bash")
    if (!bashBin.exists()) {
        onProgress(0f, "Install Linux Environment first (Settings → Environment & Runtimes).")
        return@withContext false
    }
    onProgress(0.08f, "Starting bridge...")
    bridgeAuth.ensureStarted()
    if (bridgeGet(bridgeAuth, "/api/health") == null) {
        onProgress(0f, "Bridge is offline. Try Restart Bridge in Settings.")
        return@withContext false
    }

    val installPath = if (kind == AgentKind.ANTIGRAVITY) "/api/agy/cli/install" else "/api/codex/cli/install"
    val jobPath = if (kind == AgentKind.ANTIGRAVITY) "/api/agy/cli" else "/api/codex/cli/job"
    val checkPath = if (kind == AgentKind.ANTIGRAVITY) "/api/agy/cli" else "/api/codex/status"

    onProgress(0.15f, "Starting ${kind.displayName} CLI installer...")
    val startRes = bridgePost(bridgeAuth, installPath)
    if (startRes == null) {
        onProgress(0f, "Failed to reach bridge ($installPath).")
        return@withContext false
    }
    if (startRes.optBoolean("success", true) == false && !startRes.optString("error").contains("already running", true)) {
        onProgress(0f, startRes.optString("error").ifBlank { "Install failed to start" })
        return@withContext false
    }

    var pct = 0.20f
    repeat(180) {
        delay(1000)
        val jobResp = bridgeGet(bridgeAuth, jobPath)
        val jobObj = jobResp?.optJSONObject("job")
        val running = jobObj?.optBoolean("running", false) == true
        val output = jobObj?.optString("output", "").orEmpty()
        val lastLines = output.lines().filter { it.isNotBlank() }.takeLast(3).joinToString("\n")
        val parsedPct = Regex("""(\d{1,3})%""").findAll(output).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
        pct = if (parsedPct != null && parsedPct in 1..99) {
            (parsedPct / 100f).coerceIn(0.15f, 0.96f)
        } else {
            (pct + 0.03f).coerceAtMost(0.92f)
        }
        onProgress(pct, lastLines.ifBlank { "Installing ${kind.displayName} CLI..." })

        if (!running) {
            val st = bridgeGet(bridgeAuth, checkPath)
            val ok = st?.optBoolean("installed", false) == true
            if (ok) {
                onProgress(1f, "${kind.displayName} CLI installed!")
                return@withContext true
            }
            val exitCode = if (jobObj?.has("exitCode") == true) jobObj.optInt("exitCode", 1) else 1
            if (exitCode != 0) {
                onProgress(0f, lastLines.ifBlank { "Install exited with code $exitCode" })
                return@withContext false
            }
        }
    }
    false
}

internal suspend fun fetchCodexModels(context: Context): List<ModelOption> = withContext(Dispatchers.IO) {
    val bridgeAuth = BridgeProcessManager(context)
    val res = bridgePost(
        bridgeAuth,
        "/api/codex/rpc",
        JSONObject().put("method", "model/list").put("params", JSONObject()).put("timeout_ms", 5000).toString(),
    )
    val arr = res?.optJSONObject("result")?.optJSONArray("data")
        ?: res?.optJSONObject("result")?.optJSONArray("models")
    val list = mutableListOf<ModelOption>()
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").ifBlank { obj.optString("model") }
            val name = obj.optString("displayName").ifBlank { obj.optString("name") }.ifBlank { id }
            if (id.isNotBlank()) {
                list.add(ModelOption(providerId = "codex", modelId = id, displayName = name, supportsReasoning = true))
            }
        }
    }
    if (list.isEmpty()) {
        list.addAll(
            listOf(
                ModelOption(providerId = "codex", modelId = "gpt-5.3-codex", displayName = "GPT-5.3 Codex", supportsReasoning = true),
                ModelOption(providerId = "codex", modelId = "gpt-5.1-codex", displayName = "GPT-5.1 Codex", supportsReasoning = true),
                ModelOption(providerId = "codex", modelId = "o3", displayName = "o3", supportsReasoning = true),
            ),
        )
    }
    list
}

internal suspend fun fetchAgyModels(context: Context): List<ModelOption> = withContext(Dispatchers.IO) {
    val bridgeAuth = BridgeProcessManager(context)
    val res = bridgeGet(bridgeAuth, "/api/models")
    val arr = res?.optJSONArray("models") ?: res?.optJSONArray("data")
    val list = mutableListOf<ModelOption>()
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").ifBlank { obj.optString("modelId") }.ifBlank { obj.optString("name") }
            val name = obj.optString("displayName").ifBlank { obj.optString("label") }.ifBlank { id }
            if (id.isNotBlank()) {
                list.add(ModelOption(providerId = "antigravity", modelId = id, displayName = name, supportsReasoning = true))
            }
        }
    }
    if (list.isEmpty()) {
        list.addAll(
            listOf(
                ModelOption(providerId = "antigravity", modelId = "gemini-2.5-pro", displayName = "Gemini 2.5 Pro", supportsReasoning = true),
                ModelOption(providerId = "antigravity", modelId = "gemini-2.5-flash", displayName = "Gemini 2.5 Flash"),
                ModelOption(providerId = "antigravity", modelId = "claude-sonnet-4", displayName = "Claude Sonnet 4", supportsReasoning = true),
            ),
        )
    }
    list
}

/**
 * Runs AntiGem's exact 1-click browser OAuth flow via the local Go bridge:
 * Requests the real OAuth URL from Go bridge (/api/auth/start-login or /api/codex/rpc account/login/start)
 * and opens Chrome Custom Tab so user picks Gmail in 1 tap -> "Login done" page -> returns logged-in to TunTun!
 */
internal suspend fun launchDirectBrowserSignIn(
    context: Context,
    kind: AgentKind,
    onProgress: (String) -> Unit = {},
): Boolean = withContext(Dispatchers.IO) {
    val bridgeAuth = BridgeProcessManager(context)
    bridgeAuth.ensureStarted()

    if (kind == AgentKind.ANTIGRAVITY) {
        onProgress("Starting Google Sign-In...")
        val startRes = bridgePost(bridgeAuth, "/api/auth/start-login")
        if (startRes != null && startRes.optBoolean("success", true) == false) {
            onProgress(startRes.optString("error").ifBlank { "AGY Hub failed to start." })
            return@withContext false
        }
        var oauthUrl = ""
        repeat(16) {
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
        val diag = bridgeGet(bridgeAuth, "/api/agy/hub/diag")
        val hubErr = diag?.optString("lastError")?.takeIf { it.isNotBlank() }
            ?: diag?.optString("status")?.takeIf { it.isNotBlank() }
        onProgress(
            if (hubErr != null) "AGY Hub not ready ($hubErr). Try Restart Bridge in Settings."
            else "Could not get Google OAuth URL from AGY Hub. Try Restart Bridge in Settings.",
        )
        return@withContext false
    }

    if (kind == AgentKind.CODEX) {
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
            else "Could not start Codex login. Try Restart Bridge in Settings.",
        )
        return@withContext false
    }
    false
}

internal suspend fun fetchCodexModels(context: Context): List<ModelOption> = withContext(Dispatchers.IO) {
    val bridgeAuth = BridgeProcessManager(context)
    val res = bridgePost(
        bridgeAuth,
        "/api/codex/rpc",
        JSONObject().put("method", "model/list").put("params", JSONObject()).put("timeout_ms", 5000).toString(),
    )
    val arr = res?.optJSONObject("result")?.optJSONArray("data")
        ?: res?.optJSONObject("result")?.optJSONArray("models")
    val list = mutableListOf<ModelOption>()
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").ifBlank { obj.optString("model") }
            val name = obj.optString("displayName").ifBlank { obj.optString("name") }.ifBlank { id }
            if (id.isNotBlank()) {
                list.add(ModelOption(providerId = "codex", modelId = id, displayName = name, supportsReasoning = true))
            }
        }
    }
    if (list.isEmpty()) {
        list.addAll(
            listOf(
                ModelOption(providerId = "codex", modelId = "gpt-5.3-codex", displayName = "GPT-5.3 Codex", supportsReasoning = true),
                ModelOption(providerId = "codex", modelId = "gpt-5.1-codex", displayName = "GPT-5.1 Codex", supportsReasoning = true),
                ModelOption(providerId = "codex", modelId = "o3", displayName = "o3", supportsReasoning = true),
            ),
        )
    }
    list
}

internal suspend fun fetchAgyModels(context: Context): List<ModelOption> = withContext(Dispatchers.IO) {
    val bridgeAuth = BridgeProcessManager(context)
    val res = bridgeGet(bridgeAuth, "/api/models")
    val arr = res?.optJSONArray("models") ?: res?.optJSONArray("data")
    val list = mutableListOf<ModelOption>()
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").ifBlank { obj.optString("modelId") }.ifBlank { obj.optString("name") }
            val name = obj.optString("displayName").ifBlank { obj.optString("label") }.ifBlank { id }
            if (id.isNotBlank()) {
                list.add(ModelOption(providerId = "antigravity", modelId = id, displayName = name, supportsReasoning = true))
            }
        }
    }
    if (list.isEmpty()) {
        list.addAll(
            listOf(
                ModelOption(providerId = "antigravity", modelId = "gemini-2.5-pro", displayName = "Gemini 2.5 Pro", supportsReasoning = true),
                ModelOption(providerId = "antigravity", modelId = "gemini-2.5-flash", displayName = "Gemini 2.5 Flash"),
                ModelOption(providerId = "antigravity", modelId = "claude-sonnet-4", displayName = "Claude Sonnet 4", supportsReasoning = true),
            ),
        )
    }
    list
}
