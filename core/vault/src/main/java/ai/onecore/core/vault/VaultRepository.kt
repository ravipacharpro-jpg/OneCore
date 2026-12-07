package ai.onecore.core.vault

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

class VaultRepository(context: Context) {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs = EncryptedSharedPreferences.create(
        context,
        "onecore_vault",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    private val _manifest = MutableStateFlow(buildManifest())
    val manifest: StateFlow<CapabilityManifest> = _manifest.asStateFlow()

    fun saveToken(provider: String, accountLabel: String, token: String, scopes: List<String>) {
        prefs.edit()
            .putString("tok_$provider", token.trim())
            .putString("lbl_$provider", accountLabel.ifBlank { "default" })
            .putString("scp_$provider", scopes.joinToString(","))
            .apply()
        _manifest.value = buildManifest()
    }

    fun removeToken(provider: String) {
        prefs.edit()
            .remove("tok_$provider")
            .remove("lbl_$provider")
            .remove("scp_$provider")
            .apply()
        _manifest.value = buildManifest()
    }

    fun hasToken(provider: String): Boolean = !prefs.getString("tok_$provider", null).isNullOrBlank()

    fun getToken(provider: String): String? = prefs.getString("tok_$provider", null)?.takeIf { it.isNotBlank() }

    private fun buildManifest(): CapabilityManifest {
        val known = listOf("github", "antigravity", "opencode")
        val list = known.map { p ->
            val tok = prefs.getString("tok_$p", null)
            val lbl = prefs.getString("lbl_$p", null) ?: "Not connected"
            val scp = prefs.getString("scp_$p", null)?.split(",")?.filter { it.isNotBlank() }.orEmpty()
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
