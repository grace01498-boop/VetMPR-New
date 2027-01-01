package com.vetmpr.mpr.ui.theme

import android.content.Context

enum class ThemeMode(val label: String) {
    DARK("Black • Charcoal • Purple")
}

object ThemePrefs {
    fun load(context: Context): ThemeMode = ThemeMode.DARK
    fun save(context: Context, mode: ThemeMode) { /* Unified v5.0 Black/Charcoal/Purple theme */ }
}
