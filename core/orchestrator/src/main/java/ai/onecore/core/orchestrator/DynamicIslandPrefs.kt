package ai.onecore.core.orchestrator

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * Shared preferences & control bridge for the Apple-style Dynamic Island Voice Assistant.
 */
object DynamicIslandPrefs {
    private const val PREFS_NAME = "onecore_ui_prefs"
    private const val KEY_ENABLED = "dynamic_island_enabled"
    private const val KEY_WAKE_WORD = "dynamic_island_wake_word"
    private const val KEY_HANDS_FREE = "dynamic_island_hands_free"
    private const val KEY_VOICE_GENDER = "dynamic_island_voice_gender"
    private const val KEY_VOICE_PRESET = "dynamic_island_voice_preset"
    private const val KEY_API_PROVIDER = "dynamic_island_api_provider"
    private const val KEY_GLOBAL_CONTEXT = "global_context_enabled"

    const val ACTION_START = "ai.onecore.action.DYNAMIC_ISLAND_START"
    const val ACTION_STOP = "ai.onecore.action.DYNAMIC_ISLAND_STOP"
    const val ACTION_REFRESH = "ai.onecore.action.DYNAMIC_ISLAND_REFRESH"
    const val ACTION_VOICE_AGENT_COMMAND = "ai.onecore.action.VOICE_AGENT_COMMAND"
    const val EXTRA_COMMAND = "command"

    const val SERVICE_CLASS_NAME = "ai.onecore.app.DynamicIslandService"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isGlobalContextEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GLOBAL_CONTEXT, false)

    fun setGlobalContextEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_GLOBAL_CONTEXT, enabled).apply()
    }

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getWakeWord(context: Context): String {
        val raw = prefs(context).getString(KEY_WAKE_WORD, "Hey TunTun")?.trim().orEmpty()
        if (raw.isBlank() || raw.equals("Hey OneCore", ignoreCase = true) || raw.equals("OneCore", ignoreCase = true)) {
            prefs(context).edit().putString(KEY_WAKE_WORD, "Hey TunTun").apply()
            return "Hey TunTun"
        }
        return raw
    }

    fun setWakeWord(context: Context, wakeWord: String) {
        val cleaned = wakeWord.trim().ifBlank { "Hey TunTun" }
        prefs(context).edit().putString(KEY_WAKE_WORD, cleaned).apply()
    }

    fun isHandsFreeWakeWord(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HANDS_FREE, true)

    fun setHandsFreeWakeWord(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HANDS_FREE, enabled).apply()
    }

    /** "female" or "male" */
    fun getVoiceGender(context: Context): String =
        prefs(context).getString(KEY_VOICE_GENDER, "female") ?: "female"

    fun setVoiceGender(context: Context, gender: String) {
        val norm = if (gender.equals("male", ignoreCase = true)) "male" else "female"
        prefs(context).edit().putString(KEY_VOICE_GENDER, norm).apply()
    }

    fun getVoicePreset(context: Context): String =
        prefs(context).getString(KEY_VOICE_PRESET, "nova") ?: "nova"

    fun setVoicePreset(context: Context, preset: String) {
        val cleaned = preset.lowercase().ifBlank { "nova" }
        val inferredGender = if (cleaned in setOf("onyx", "echo", "ash", "madhur", "prabhat")) "male" else "female"
        prefs(context).edit()
            .putString(KEY_VOICE_PRESET, cleaned)
            .putString(KEY_VOICE_GENDER, inferredGender)
            .apply()
    }

    /** "auto", "gemini", "openai", "anthropic", "openrouter", "opencode" */
    fun getApiProvider(context: Context): String =
        prefs(context).getString(KEY_API_PROVIDER, "auto") ?: "auto"

    fun setApiProvider(context: Context, provider: String) {
        prefs(context).edit().putString(KEY_API_PROVIDER, provider.lowercase().ifBlank { "auto" }).apply()
    }

    fun hasOverlayPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }

    fun startService(context: Context) {
        if (!hasOverlayPermission(context)) return
        runCatching {
            val intent = Intent().setClassName(context.packageName, SERVICE_CLASS_NAME)
                .setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    fun stopService(context: Context) {
        setEnabled(context, false)
        runCatching {
            val intent = Intent().setClassName(context.packageName, SERVICE_CLASS_NAME)
                .setAction(ACTION_STOP)
            context.startService(intent)
        }
    }

    fun refreshService(context: Context) {
        if (!isEnabled(context) || !hasOverlayPermission(context)) return
        runCatching {
            val intent = Intent().setClassName(context.packageName, SERVICE_CLASS_NAME)
                .setAction(ACTION_REFRESH)
            context.startService(intent)
        }
    }
}
