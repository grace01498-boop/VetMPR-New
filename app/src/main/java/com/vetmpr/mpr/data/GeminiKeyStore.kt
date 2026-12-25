package com.vetmpr.mpr.data

import android.content.Context

enum class AiThinkingMode(val level: String, val label: String) {
    FAST("LOW", "Fast"),
    BALANCED("MEDIUM", "Smart (Recommended)"),
    HIGH("HIGH", "Deep Accuracy")
}

/**
 * Permanently stores the user's own Gemini API key, verification state, and AI mode
 * on the phone (synchronous commit() so saving once never gets lost on restart).
 * Never logged, never hardcoded, never cleared on transient network errors.
 */
object GeminiKeyStore {
    const val PREFS = "vetmpr_prefs"
    const val KEY = "gemini_api_key"
    const val KEY_MODE = "gemini_thinking_mode"
    const val KEY_VERIFIED = "gemini_key_verified"
    const val KEY_VERIFIED_MODEL = "gemini_verified_model"

    fun sanitizeKey(raw: String): String {
        var k = raw.trim()
            .replace("\n", "")
            .replace("\r", "")
            .replace(" ", "")
            .trim('"', '\'', '`')
        if (k.startsWith("GEMINI_API_KEY=", ignoreCase = true)) {
            k = k.substringAfter("=").trim('"', '\'')
        }
        if (k.startsWith("Bearer ", ignoreCase = true)) {
            k = k.substringAfter(" ").trim()
        }
        return k
    }

    fun load(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "")?.let { sanitizeKey(it) } ?: ""
    }

    /** Synchronously saves the key to disk so it persists permanently after one save. */
    fun save(context: Context, key: String): String {
        val clean = sanitizeKey(key)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY, clean)
            .putBoolean(KEY_VERIFIED, false)
            .remove(KEY_VERIFIED_MODEL)
            .commit()
        return clean
    }

    fun markVerified(context: Context, model: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VERIFIED, true)
            .putString(KEY_VERIFIED_MODEL, model)
            .commit()
    }

    fun isVerified(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY, "").orEmpty().isNotBlank() && prefs.getBoolean(KEY_VERIFIED, false)
    }

    fun verifiedModel(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VERIFIED_MODEL, "") ?: ""
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY)
            .remove(KEY_VERIFIED)
            .remove(KEY_VERIFIED_MODEL)
            .commit()
    }

    fun loadMode(context: Context): AiThinkingMode {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, AiThinkingMode.BALANCED.name)
        return AiThinkingMode.entries.firstOrNull { it.name == raw } ?: AiThinkingMode.BALANCED
    }

    fun saveMode(context: Context, mode: AiThinkingMode) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, mode.name).commit()
    }

    fun maskedPreview(key: String): String {
        val k = sanitizeKey(key)
        if (k.isEmpty()) return ""
        return if (k.length <= 8) "••••" else "${k.take(4)}••••${k.takeLast(4)}"
    }
}
