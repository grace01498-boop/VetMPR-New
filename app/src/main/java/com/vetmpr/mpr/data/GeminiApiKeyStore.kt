package com.vetmpr.mpr.data

import android.content.Context
import android.content.SharedPreferences

object GeminiApiKeyStore {
    const val PREFS = "vetmpr_prefs"
    const val KEY = "gemini_api_key"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun get(context: Context): String? =
        prefs(context).getString(KEY, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun set(context: Context, key: String) {
        val k = key.trim()
        prefs(context).edit().apply {
            if (k.isEmpty()) remove(KEY) else putString(KEY, k)
        }.apply()
    }
}
