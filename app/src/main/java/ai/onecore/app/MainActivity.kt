package ai.onecore.app

import ai.onecore.core.design.OneCoreTheme
import ai.onecore.core.orchestrator.BridgeProcessManager
import ai.onecore.core.orchestrator.ChatHistoryRepository
import ai.onecore.core.orchestrator.DynamicIslandPrefs
import ai.onecore.core.orchestrator.ModuleManager
import ai.onecore.core.orchestrator.OneCoreAgentService
import ai.onecore.core.vault.VaultRepository
import ai.onecore.feature.chat.OneCoreChatScreen
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            MobileAds.setRequestConfiguration(
                RequestConfiguration.Builder()
                    .setTestDeviceIds(listOf("967D06531A025103D88B14DA24D43CAE"))
                    .build()
            )
            MobileAds.initialize(this) {}
        }
        enableEdgeToEdge()
        setContent {
            val vault = remember { VaultRepository(applicationContext) }
            val bridge = remember { BridgeProcessManager(applicationContext) }
            val moduleManager = remember { ModuleManager(applicationContext, bridge) }
            val historyRepo = remember { ChatHistoryRepository(applicationContext) }
            val uiPrefs = remember { getSharedPreferences("onecore_ui", Context.MODE_PRIVATE) }
            var themeMode by remember { mutableStateOf(uiPrefs.getString("theme_mode", "default") ?: "default") }
            DisposableEffect(uiPrefs) {
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
                    if (key == "theme_mode") {
                        themeMode = sp.getString("theme_mode", "default") ?: "default"
                    }
                }
                uiPrefs.registerOnSharedPreferenceChangeListener(listener)
                onDispose { uiPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
            }
            val isDark = themeMode != "light"
            LaunchedEffect(Unit) {
                bridge.ensureStarted()
                OneCoreAgentService.start(applicationContext, "OpenCode Workspace active")
                if (DynamicIslandPrefs.isEnabled(applicationContext) && DynamicIslandPrefs.hasOverlayPermission(applicationContext)) {
                    DynamicIslandPrefs.startService(applicationContext)
                }
            }
            DisposableEffect(Unit) {
                val exitReceiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        finishAffinity()
                    }
                }
                val filter = IntentFilter(OneCoreAgentService.ACTION_APP_EXIT)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(exitReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    registerReceiver(exitReceiver, filter)
                }
                onDispose { runCatching { unregisterReceiver(exitReceiver) } }
            }
            OneCoreTheme(darkTheme = isDark, themeMode = themeMode) {
                OneCoreChatScreen(
                    vault = vault,
                    bridge = bridge,
                    moduleManager = moduleManager,
                    historyRepo = historyRepo,
                    admobNativeUnitId = BuildConfig.ADMOB_NATIVE_UNIT_ID,
                )
            }
        }
    }
}
