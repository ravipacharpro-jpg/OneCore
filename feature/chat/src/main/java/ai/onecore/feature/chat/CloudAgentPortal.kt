package ai.onecore.feature.chat

import ai.onecore.core.design.OneCoreTokens
import ai.onecore.core.orchestrator.AgentKind
import ai.onecore.core.orchestrator.BridgeProcessManager
import ai.onecore.core.vault.VaultRepository
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray
import java.io.File

/**
 * Stores multiple signed-in account labels per cloud agent (AI Studio, Codex, Antigravity).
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

    fun removeAccount(context: Context, agentKey: String, label: String) {
        val current = listAccounts(context, agentKey).filterNot { it.equals(label, ignoreCase = true) }
        val arr = JSONArray()
        current.forEach { arr.put(it) }
        val nextActive = current.firstOrNull().orEmpty()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("accounts_$agentKey", arr.toString())
            .putString("active_$agentKey", nextActive)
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

internal fun cloudUrlForAgent(kind: AgentKind): String = when (kind) {
    AgentKind.AI_STUDIO -> "https://aistudio.google.com/"
    AgentKind.CODEX -> "https://chatgpt.com/codex"
    AgentKind.ANTIGRAVITY -> "${BridgeProcessManager.BASE_URL}/api/agy/web"
    AgentKind.DEEPSEEK -> "https://chat.deepseek.com/"
    AgentKind.GEMINI_WEB -> "https://gemini.google.com/"
    else -> "https://aistudio.google.com/"
}

internal fun googleSignInUrlForAgent(kind: AgentKind): String = cloudUrlForAgent(kind)

/**
 * Opens the system browser (Chrome) directly on the real login/OAuth URL (zero 400 error).
 * For Antigravity, uses the Go bridge's real Google OAuth flow (/api/auth/start-login -> /api/auth/login-url).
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
                val startConn = (java.net.URL("${BridgeProcessManager.BASE_URL}/api/auth/start-login").openConnection() as java.net.HttpURLConnection).apply {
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
                    val urlConn = (java.net.URL("${BridgeProcessManager.BASE_URL}/api/auth/login-url").openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 3000
                        readTimeout = 4000
                        bridgeAuth.applyAuth(this)
                    }
                    val body = (if (urlConn.responseCode in 200..299) urlConn.inputStream else urlConn.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val u = runCatching { org.json.JSONObject(body).optString("loginUrl", "") }.getOrDefault("")
                    if (u.isNotBlank()) {
                        oauthUrl = u
                        return@repeat
                    }
                }
            }
            val targetUrl = oauthUrl.ifBlank { "https://antigravity.google/" }
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
        }.start()
        return
    }
    val url = cloudUrlForAgent(kind)
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}

/**
 * Exposes TunTun's local workspace files, ADB, and GitHub connection to the Cloud WebView.
 */
private class TunTunDeviceBridge(private val context: Context) {
    private val bridge by lazy { BridgeProcessManager(context) }

    @JavascriptInterface
    fun workspacePath(): String = bridge.workspaceDir.absolutePath

    @JavascriptInterface
    fun listFiles(relPath: String): String = runCatching {
        val dir = if (relPath.isBlank()) bridge.workspaceDir else File(bridge.workspaceDir, relPath)
        dir.listFiles()?.take(100)?.joinToString("\n") {
            if (it.isDirectory) "${it.name}/" else it.name
        }.orEmpty()
    }.getOrDefault("")

    @JavascriptInterface
    fun readFile(relPath: String): String = runCatching {
        val f = File(relPath).let { if (it.isAbsolute) it else File(bridge.workspaceDir, relPath) }
        if (f.exists()) f.readText().take(16_000) else ""
    }.getOrDefault("")

    @JavascriptInterface
    fun runShell(command: String): String = runCatching {
        val shellBin = File(bridge.prefixDir, "bin/bash").takeIf { it.exists() }?.absolutePath ?: "/system/bin/sh"
        val ghToken = runCatching { VaultRepository(context).getToken("github") }.getOrNull()
        val pb = ProcessBuilder(shellBin, "-c", command).apply {
            directory(bridge.workspaceDir)
            redirectErrorStream(true)
            environment().apply {
                put("HOME", bridge.homeDir.absolutePath)
                put("PREFIX", bridge.prefixDir.absolutePath)
                put("PATH", "${bridge.prefixDir.absolutePath}/bin:${System.getenv("PATH").orEmpty()}")
                if (!ghToken.isNullOrBlank()) {
                    put("GITHUB_TOKEN", ghToken)
                    put("GH_TOKEN", ghToken)
                }
            }
        }
        val proc = pb.start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        proc.waitFor()
        out.take(12_000)
    }.getOrElse { it.message.orEmpty() }
}

/**
 * Full-screen TunTun-themed Cloud UI container for AI Studio, Codex, and Antigravity.
 * Keeps original cloud buttons & layout while applying TunTun's dark/mint theme colors,
 * multi-account Google Sign-In switcher, and in-page Start.io ads.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun CloudAgentWebDialog(
    kind: AgentKind,
    initialUrl: String = cloudUrlForAgent(kind),
    adUnitId: String = "211784580",
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val agentKey = kind.name.lowercase()
    var accounts by remember { mutableStateOf(CloudAgentAccountStore.listAccounts(context, agentKey)) }
    var activeAccount by remember { mutableStateOf(CloudAgentAccountStore.activeAccount(context, agentKey)) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var showToolsBar by remember { mutableStateOf(false) }
    var toolCommand by remember { mutableStateOf("adb devices") }
    var toolOutput by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val deviceBridge = remember(context) { TunTunDeviceBridge(context.applicationContext) }

    val themeCss = remember {
        """
        (function() {
          try {
            var id = 'tuntun-theme-inject';
            if (!document.getElementById(id)) {
              var style = document.createElement('style');
              style.id = id;
              style.textContent = `
                :root { color-scheme: dark !important; --tuntun-bg: #0F1419; --tuntun-surface: #182028; --tuntun-accent: #5CE09A; }
                html, body { background-color: #0F1419 !important; color: #F1F5F9 !important; }
                header, nav, aside, [role="navigation"], [role="banner"] {
                  background-color: #161D24 !important;
                  border-color: #252C36 !important;
                }
                a { color: #5CE09A !important; }
                button[type="submit"], [data-testid*="send"], .mdc-button--unelevated {
                  background-color: #5CE09A !important;
                  color: #0F1419 !important;
                }
                ::-webkit-scrollbar { width: 4px; height: 4px; }
                ::-webkit-scrollbar-thumb { background: #2D3744; border-radius: 4px; }
              `;
              (document.head || document.documentElement).appendChild(style);
            }
          } catch (e) {}
        })();
        """.trimIndent()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // TunTun-themed top bar with multi-account switcher
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = kind.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (activeAccount.isNotBlank()) activeAccount else "Cloud UI · TunTun Theme",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Box {
                        Surface(
                            onClick = { showAccountMenu = true },
                            shape = OneCoreTokens.Radii.Pill,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = "Accounts", modifier = Modifier.size(16.dp))
                                Text("Accounts", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
                            }
                        }

                        DropdownMenu(
                            expanded = showAccountMenu,
                            onDismissRequest = { showAccountMenu = false },
                        ) {
                            accounts.forEach { acct ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (acct == activeAccount) "$acct (Active)" else acct,
                                            fontWeight = if (acct == activeAccount) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Rounded.AccountCircle, contentDescription = null) },
                                    onClick = {
                                        showAccountMenu = false
                                        CloudAgentAccountStore.switchAccount(context, agentKey, acct)
                                        activeAccount = acct
                                        launchDirectBrowserSignIn(context, kind)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Add / Sign in with Google") },
                                leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                                onClick = {
                                    showAccountMenu = false
                                    val nextLabel = "Google Account ${accounts.size + 1}"
                                    CloudAgentAccountStore.addOrSelectAccount(context, agentKey, nextLabel)
                                    accounts = CloudAgentAccountStore.listAccounts(context, agentKey)
                                    activeAccount = CloudAgentAccountStore.activeAccount(context, agentKey)
                                    launchDirectBrowserSignIn(context, kind)
                                },
                            )
                        }
                    }

                    IconButton(onClick = { webViewRef?.reload() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Reload", modifier = Modifier.size(18.dp))
                    }
                    Surface(
                        onClick = { showToolsBar = !showToolsBar },
                        shape = OneCoreTokens.Radii.Pill,
                        color = if (showToolsBar) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, if (showToolsBar) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Text(
                            text = "Tools",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // Original Cloud UI inside TunTun-themed WebView
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")
                        addJavascriptInterface(TunTunDeviceBridge(ctx.applicationContext), "TunTunBridge")
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onPermissionRequest(request: PermissionRequest?) {
                                val res = request?.resources ?: return
                                if (res.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
                                    request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                                } else {
                                    request.deny()
                                }
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                view?.evaluateJavascript(themeCss, null)
                            }
                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.evaluateJavascript(themeCss, null)
                            }
                        }
                        loadUrl(initialUrl)
                        webViewRef = this
                    }
                },
            )

            // TunTun Device Tools bar (ADB · Files · GitHub) — injects output into Cloud UI prompt
            if (showToolsBar) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                "ADB" to "adb devices",
                                "Files" to "ls -la",
                                "GitHub" to "git status -s && gh auth status 2>&1 | head -n 5",
                            ).forEach { (label, cmd) ->
                                Surface(
                                    onClick = {
                                        toolCommand = cmd
                                        toolOutput = deviceBridge.runShell(cmd).ifBlank { "(no output)" }
                                    },
                                    shape = OneCoreTokens.Radii.Pill,
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                }
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            if (toolOutput.isNotBlank()) {
                                Surface(
                                    onClick = {
                                        val escaped = org.json.JSONObject.quote("[$toolCommand]\n$toolOutput")
                                        webViewRef?.evaluateJavascript(
                                            """
                                            (function(){
                                              var el = document.querySelector('textarea, [contenteditable="true"], input[type="text"]');
                                              if (!el) return;
                                              var txt = $escaped;
                                              if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
                                                var setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')?.set;
                                                if (setter) setter.call(el, (el.value ? el.value + '\n' : '') + txt);
                                                else el.value = (el.value ? el.value + '\n' : '') + txt;
                                                el.dispatchEvent(new Event('input', { bubbles: true }));
                                              } else {
                                                el.focus();
                                                document.execCommand('insertText', false, txt);
                                              }
                                            })();
                                            """.trimIndent(),
                                            null,
                                        )
                                    },
                                    shape = OneCoreTokens.Radii.Pill,
                                    color = MaterialTheme.colorScheme.primary,
                                ) {
                                    Text(
                                        text = "Send to Chat",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                        if (toolOutput.isNotBlank()) {
                            Text(
                                text = toolOutput.take(260),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // TunTun Start.io Ad docked cleanly inside Cloud UI (same as Chat)
            if (adUnitId.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    NativeAdCard(
                        adUnitId = adUnitId,
                        promptKey = "cloud_${kind.name}_$activeAccount",
                        topicHint = kind.displayName,
                    )
                }
            }
        }
    }
}
