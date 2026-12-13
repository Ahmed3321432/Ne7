package com.example.live

import android.content.Context

private const val SETTINGS_PREFS_NAME = "musaedi_settings"
private const val KEY_DAILY_SUMMARY_HOUR = "daily_summary_hour"
private const val KEY_DAILY_SUMMARY_MINUTE = "daily_summary_minute"
private const val KEY_DAILY_SUMMARY_CALL_ID = "daily_summary_call_id"
private const val KEY_VOICE_NAME = "voice_name"
private const val KEY_PERSONA_ID = "persona_id"
private const val KEY_FLOATING_BUBBLE_ENABLED = "floating_bubble_enabled"
private const val KEY_DRIVING_MODE_ENABLED = "driving_mode_enabled"
private const val KEY_ENGLISH_MODE_ENABLED = "english_mode_enabled"
private const val KEY_ASSISTANT_NAME = "assistant_name"
private const val KEY_USER_NAME = "user_name"
private const val KEY_ALWAYS_LISTENING_ENABLED = "always_listening_enabled"
private const val KEY_ALWAYS_LISTENING_INITIALIZED = "always_listening_initialized"
const val DEFAULT_ASSISTANT_NAME = "مندوبي"

data class LiveVoiceOption(
    val name: String,
    val description: String
)

enum class PersonaOption(
    val id: String,
    val displayLabel: String
) {
    WARM_FRIEND("WARM_FRIEND", "صاحب مصري دافي (الحالي)"),
    ENERGETIC_COACH("ENERGETIC_COACH", "مدرب متحمس"),
    CALM_REASSURING("CALM_REASSURING", "هادي ومطمن");

    companion object {
        fun fromId(raw: String?): PersonaOption =
            entries.firstOrNull { it.id == raw } ?: WARM_FRIEND
    }
}

val AVAILABLE_LIVE_VOICES = listOf(
    LiveVoiceOption("Puck", "شبابي خفيف"),
    LiveVoiceOption("Charon", "صوت عميق"),
    LiveVoiceOption("Kore", "دافي"),
    LiveVoiceOption("Fenrir", "حماسي"),
    LiveVoiceOption("Aoede", "هادي"),
    LiveVoiceOption("Leda", "ناعم"),
    LiveVoiceOption("Orus", "واثق"),
    LiveVoiceOption("Zephyr", "مشرق"),
    LiveVoiceOption("Algenib", "جدي"),
    LiveVoiceOption("Achernar", "ودود")
)

class AppSettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        SETTINGS_PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun getDailySummaryHour(): Int = prefs.getInt(KEY_DAILY_SUMMARY_HOUR, 22).coerceIn(0, 23)

    fun getDailySummaryMinute(): Int = prefs.getInt(KEY_DAILY_SUMMARY_MINUTE, 0).coerceIn(0, 59)

    fun saveDailySummaryTime(hour: Int, minute: Int) {
        prefs.edit()
            .putInt(KEY_DAILY_SUMMARY_HOUR, hour.coerceIn(0, 23))
            .putInt(KEY_DAILY_SUMMARY_MINUTE, minute.coerceIn(0, 59))
            .apply()
    }

    fun getDailySummaryCallId(): Int = prefs.getInt(KEY_DAILY_SUMMARY_CALL_ID, -1)

    fun saveDailySummaryCallId(callId: Int) {
        prefs.edit().putInt(KEY_DAILY_SUMMARY_CALL_ID, callId).apply()
    }

    fun getVoiceName(): String {
        val saved = prefs.getString(KEY_VOICE_NAME, "Puck").orEmpty()
        return AVAILABLE_LIVE_VOICES.firstOrNull { it.name == saved }?.name ?: "Puck"
    }

    fun saveVoiceName(voiceName: String) {
        val valid = AVAILABLE_LIVE_VOICES.firstOrNull { it.name == voiceName }?.name ?: "Puck"
        prefs.edit().putString(KEY_VOICE_NAME, valid).apply()
    }

    fun getPersona(): PersonaOption {
        return PersonaOption.fromId(prefs.getString(KEY_PERSONA_ID, PersonaOption.WARM_FRIEND.id))
    }

    fun savePersona(persona: PersonaOption) {
        prefs.edit().putString(KEY_PERSONA_ID, persona.id).apply()
    }

    fun isFloatingBubbleEnabled(): Boolean =
        prefs.getBoolean(KEY_FLOATING_BUBBLE_ENABLED, false)

    fun setFloatingBubbleEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FLOATING_BUBBLE_ENABLED, enabled).apply()
    }

    fun isDrivingModeEnabled(): Boolean =
        prefs.getBoolean(KEY_DRIVING_MODE_ENABLED, false)

    fun setDrivingModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DRIVING_MODE_ENABLED, enabled).apply()
    }

    fun isEnglishModeEnabled(): Boolean =
        prefs.getBoolean(KEY_ENGLISH_MODE_ENABLED, false)

    fun setEnglishModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENGLISH_MODE_ENABLED, enabled).apply()
    }

    fun getAssistantName(): String {
        val saved = prefs.getString(KEY_ASSISTANT_NAME, DEFAULT_ASSISTANT_NAME).orEmpty().trim()
        return saved.ifEmpty { DEFAULT_ASSISTANT_NAME }
    }

    fun saveAssistantName(name: String) {
        val cleaned = name.trim().ifEmpty { DEFAULT_ASSISTANT_NAME }
        prefs.edit().putString(KEY_ASSISTANT_NAME, cleaned).apply()
    }

    fun getUserName(): String =
        prefs.getString(KEY_USER_NAME, "").orEmpty().trim()

    fun saveUserName(name: String) {
        prefs.edit().putString(KEY_USER_NAME, name.trim()).apply()
    }

    fun isAlwaysListeningEnabled(): Boolean =
        prefs.getBoolean(KEY_ALWAYS_LISTENING_ENABLED, false)

    fun setAlwaysListeningEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_ALWAYS_LISTENING_ENABLED, enabled)
            .putBoolean(KEY_ALWAYS_LISTENING_INITIALIZED, true)
            .apply()
    }

    fun enableAlwaysListeningOnFirstKeySave(): Boolean {
        if (!prefs.getBoolean(KEY_ALWAYS_LISTENING_INITIALIZED, false)) {
            prefs.edit()
                .putBoolean(KEY_ALWAYS_LISTENING_ENABLED, true)
                .putBoolean(KEY_ALWAYS_LISTENING_INITIALIZED, true)
                .apply()
            return true
        }
        return isAlwaysListeningEnabled()
    }
}
