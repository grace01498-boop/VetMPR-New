package com.vetmpr.mpr.data

import android.content.Context

/** Stores the user's own Gemini API key on the phone (never logged, never hardcoded). */
object GeminiKeyStore {
    const val PREFS = "vetmpr_prefs"
    const val KEY = "gemini_api_key"

    fun load(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "")?.trim() ?: ""
    }

    fun save(context: Context, key: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, key.trim()).apply()
    }
}
