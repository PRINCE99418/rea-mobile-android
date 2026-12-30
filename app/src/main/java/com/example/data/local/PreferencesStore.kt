package com.example.data.local

import android.content.Context

class PreferencesStore(context: Context) {
    private val prefs = context.getSharedPreferences("rea_mobile_prefs", Context.MODE_PRIVATE)

    fun isDarkTheme(): Boolean = prefs.getBoolean(KEY_DARK_THEME, true)

    fun setDarkTheme(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_THEME, enabled).apply()
    }

    companion object {
        private const val KEY_DARK_THEME = "dark_theme_enabled"
    }
}
