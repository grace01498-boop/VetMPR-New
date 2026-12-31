package com.vetmpr.mpr.ui.theme

import android.content.Context

enum class ThemeMode(val label: String) {
    SYSTEM("सिस्टम"),
    LIGHT("लाइट"),
    DARK("डार्क")
}

object ThemePrefs {
    private const val PREFS = "vetmpr_theme_prefs"
    private const val KEY_MODE = "theme_mode"

    fun load(context: Context): ThemeMode {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, ThemeMode.SYSTEM.name)
        return ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM
    }

    fun save(context: Context, mode: ThemeMode) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.name)
            .commit()
    }
}
