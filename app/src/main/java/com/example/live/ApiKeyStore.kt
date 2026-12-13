package com.example.live

import android.content.Context

private const val PREFS_NAME = "musaedi_settings"
private const val KEY_GEMINI_API_KEY = "gemini_api_key"

class ApiKeyStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getKey(): String {
        return prefs.getString(KEY_GEMINI_API_KEY, "")?.trim().orEmpty()
    }

    fun hasKey(): Boolean {
        return getKey().isNotEmpty()
    }

    fun saveKey(key: String) {
        prefs.edit()
            .putString(KEY_GEMINI_API_KEY, key.trim())
            .apply()
    }
}
