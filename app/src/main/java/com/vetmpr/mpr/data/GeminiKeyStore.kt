package com.vetmpr.mpr.data

import android.content.Context

enum class AiThinkingMode(val level: String, val label: String) {
    FAST("LOW", "Fast"),
    BALANCED("MEDIUM", "Smart (Recommended)"),
    HIGH("HIGH", "Deep Accuracy")
}

/** Stores the user's own Gemini API key and AI mode on the phone (never logged, never hardcoded). */
object GeminiKeyStore {
    const val PREFS = "vetmpr_prefs"
    const val KEY = "gemini_api_key"
    const val KEY_MODE = "gemini_thinking_mode"

    fun load(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "")?.trim() ?: ""
    }

    fun save(context: Context, key: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, key.trim()).apply()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
    }

    fun loadMode(context: Context): AiThinkingMode {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, AiThinkingMode.BALANCED.name)
        return AiThinkingMode.entries.firstOrNull { it.name == raw } ?: AiThinkingMode.BALANCED
    }

    fun saveMode(context: Context, mode: AiThinkingMode) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, mode.name).apply()
    }

    fun maskedPreview(key: String): String {
        val k = key.trim()
        if (k.isEmpty()) return ""
        return if (k.length <= 8) "••••" else "${k.take(4)}••••${k.takeLast(4)}"
    }
}
