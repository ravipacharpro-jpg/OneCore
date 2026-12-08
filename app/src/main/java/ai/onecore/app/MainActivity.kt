package ai.onecore.app

import ai.onecore.core.design.OneCoreTheme
import ai.onecore.core.orchestrator.BridgeProcessManager
import ai.onecore.core.orchestrator.ChatHistoryRepository
import ai.onecore.core.orchestrator.ModuleManager
import ai.onecore.core.vault.VaultRepository
import ai.onecore.feature.chat.OneCoreChatScreen
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vault = remember { VaultRepository(applicationContext) }
            val bridge = remember { BridgeProcessManager(applicationContext) }
            val moduleManager = remember { ModuleManager(applicationContext, bridge) }
            val historyRepo = remember(bridge) { ChatHistoryRepository(bridge.homeDir) }
            LaunchedEffect(Unit) { bridge.ensureStarted() }
            OneCoreTheme(darkTheme = true) {
                OneCoreChatScreen(
                    vault = vault,
                    bridge = bridge,
                    moduleManager = moduleManager,
                    historyRepo = historyRepo,
                )
            }
        }
    }
}
