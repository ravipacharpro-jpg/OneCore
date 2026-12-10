package ai.onecore.app

import ai.onecore.core.design.OneCoreTheme
import ai.onecore.core.orchestrator.BridgeProcessManager
import ai.onecore.core.orchestrator.ChatHistoryRepository
import ai.onecore.core.orchestrator.DynamicIslandPrefs
import ai.onecore.core.orchestrator.ModuleManager
import ai.onecore.core.orchestrator.OneCoreAgentService
import ai.onecore.core.orchestrator.OneCoreDiagnostics
import ai.onecore.core.vault.VaultRepository
import ai.onecore.feature.chat.OneCoreChatScreen
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.util.Log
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
import com.startapp.sdk.adsbase.StartAppAd
import com.startapp.sdk.adsbase.StartAppSDK
import com.google.android.gms.ads.MobileAds

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OneCoreDiagnostics.installCrashHandler(this)
        runCatching {
            // Explicitly make sure test ads are off; leaving them on keeps the Start.io dashboard at 0.
            StartAppSDK.setTestAdsEnabled(false)
            StartAppSDK.init(this, BuildConfig.STARTIO_APP_ID, false)
            StartAppAd.disableSplash()
            Log.i("OneCoreAds", "Start.io initialized with appId=${BuildConfig.STARTIO_APP_ID}")
        }.onFailure {
            Log.e("OneCoreAds", "Start.io init failed (appId=${BuildConfig.STARTIO_APP_ID})", it)
        }
        runCatching {
            // AdMob is the primary network; Start.io stays as the fallback.
            MobileAds.initialize(this) {
                Log.i("OneCoreAds", "AdMob initialized (appId=${BuildConfig.ADMOB_APP_ID})")
            }
        }.onFailure {
            Log.e("OneCoreAds", "AdMob init failed (appId=${BuildConfig.ADMOB_APP_ID})", it)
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
            val systemDark = isSystemInDarkTheme()
            val isDark = when (themeMode) {
                "light" -> false
                "dark" -> true
                else -> systemDark
            }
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
                    admobBannerUnitId = BuildConfig.ADMOB_BANNER_UNIT_ID,
                )
            }
        }
    }
}
