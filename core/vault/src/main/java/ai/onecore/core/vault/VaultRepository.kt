package ai.onecore.core.vault

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ProviderCredential(
    val provider: String,
    val accountLabel: String,
    val scopes: List<String>,
    val isConnected: Boolean,
)

data class CapabilityManifest(
    val providers: List<ProviderCredential>,
    val tools: List<String>,
) {
    fun summaryLine(): String {
        val active = providers.filter { it.isConnected }.joinToString(", ") { "${it.provider} (${it.accountLabel})" }
        return if (active.isBlank()) "No external tokens connected" else "Active: $active"
    }
}

data class TokenRequestPayload(
    val requestId: String,
    val provider: String,
    val accountLabel: String,
    val reason: String,
    val scopes: List<String>,
)

class VaultRepository(private val context: Context) {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Created lazily (and pre-warmed below) so a caller that runs before the old async init
     * finished no longer gets a silent null token. That race made the GitHub token never reach
     * the bridge, and made freshly saved tokens invisible to new VaultRepository instances.
     */
    private val prefs: SharedPreferences? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "onecore_vault",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.onFailure {
            Log.e("OneCoreVault", "Encrypted prefs unavailable: ${it.javaClass.simpleName}", it)
        }.getOrNull()
    }

    private val _manifest = MutableStateFlow(emptyManifest())
    val manifest: StateFlow<CapabilityManifest> = _manifest.asStateFlow()

    init {
        // Warm the keystore/prefs off the main thread; accessors still work without waiting.
        ioScope.launch {
            _manifest.value = buildManifest()
        }
    }

    fun saveToken(provider: String, accountLabel: String, token: String, scopes: List<String>) {
        ioScope.launch {
            val p = prefs ?: return@launch
            p.edit()
                .putString("tok_$provider", token.trim())
                .putString("lbl_$provider", accountLabel.ifBlank { "default" })
                .putString("scp_$provider", scopes.joinToString(","))
                .apply()
            _manifest.value = buildManifest()
        }
    }

    fun removeToken(provider: String) {
        ioScope.launch {
            val p = prefs ?: return@launch
            p.edit()
                .remove("tok_$provider")
                .remove("lbl_$provider")
                .remove("scp_$provider")
                .apply()
            _manifest.value = buildManifest()
        }
    }

    fun hasToken(provider: String): Boolean = !prefs?.getString("tok_$provider", null).isNullOrBlank()

    fun getToken(provider: String): String? = prefs?.getString("tok_$provider", null)?.takeIf { it.isNotBlank() }

    private fun emptyManifest(): CapabilityManifest = CapabilityManifest(
        providers = listOf("github", "opencode").map {
            ProviderCredential(it, "Not connected", emptyList(), false)
        },
        tools = listOf("obscura-browser", "github-connect", "orchestrator-bus"),
    )

    private fun buildManifest(): CapabilityManifest {
        val pStore = prefs ?: return emptyManifest()
        val dynamicProviders = pStore.all.keys
            .filter { it.startsWith("tok_") }
            .map { it.removePrefix("tok_") }
            .filter { it.isNotBlank() }
        val known = (listOf("github", "opencode") + dynamicProviders).distinct()
        val list = known.map { p ->
            val tok = pStore.getString("tok_$p", null)
            val lbl = pStore.getString("lbl_$p", null) ?: "Not connected"
            val scp = pStore.getString("scp_$p", null)?.split(",")?.filter { it.isNotBlank() }.orEmpty()
            ProviderCredential(
                provider = p,
                accountLabel = lbl,
                scopes = scp,
                isConnected = !tok.isNullOrBlank(),
            )
        }
        return CapabilityManifest(
            providers = list,
            tools = listOf("obscura-browser", "github-connect", "orchestrator-bus"),
        )
    }
}
