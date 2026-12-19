package com.maks.music.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class PlayerVisualStyle(val id: String, val label: String) {
    CLASSIC("classic", "Классика"),
    VINYL("vinyl", "Винил"),
    SPECTRUM("spectrum", "Спектр");

    fun next(): PlayerVisualStyle = when (this) {
        CLASSIC -> VINYL
        VINYL -> SPECTRUM
        SPECTRUM -> CLASSIC
    }

    companion object {
        fun fromId(raw: String?): PlayerVisualStyle =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: CLASSIC
    }
}

data class MaksSettingsState(
    val yandexToken: String = "",
    val yandexPrefetchCount: Int = 5,
    val yandexWifiOnly: Boolean = false,
    val yandexCacheLimitMb: Int = 0,
    val yandexDownloadDirUri: String = "",
    val yandexHighQuality: Boolean = true,
    val hotwordsEnabled: Boolean = true,
    val agcEnabled: Boolean = true,
    val micGainMultiplier: Float = 1.0f,
    val pauseListeningOnHeadset: Boolean = false,
    val silentControls: Boolean = false,
    val ttsSpeechRate: Float = 1.0f,
    val duckLevelPercent: Int = 15,
    val ignoreShortTracksSec: Int = 30,
    val defaultWaveLanguage: String? = null,
    val resumeOnBluetooth: Boolean = true,
    val playerVisualStyle: String = PlayerVisualStyle.CLASSIC.id,
    val alarmEnabled: Boolean = false,
    val alarmHour: Int = 7,
    val alarmMinute: Int = 30,
    val alarmDaysMask: Int = 0b0011111,
    val alarmSource: String = "wave",
    val alarmFadeInSec: Int = 30,
)

class MaksSettingsStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val yandexLegacyPrefs = appContext.getSharedPreferences("yandex_music_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(loadInitial())
    val state: StateFlow<MaksSettingsState> = _state.asStateFlow()

    private fun loadInitial(): MaksSettingsState {
        val token = prefs.getString(KEY_YA_TOKEN, null)
            ?: yandexLegacyPrefs.getString("oauth_token", "").orEmpty()
        return MaksSettingsState(
            yandexToken = token.trim(),
            yandexPrefetchCount = prefs.getInt(KEY_YA_PREFETCH, 5).coerceIn(1, 15),
            yandexWifiOnly = prefs.getBoolean(KEY_YA_WIFI_ONLY, false),
            yandexCacheLimitMb = prefs.getInt(KEY_YA_CACHE_LIMIT_MB, 0),
            yandexDownloadDirUri = prefs.getString(KEY_YA_DOWNLOAD_DIR, "").orEmpty(),
            yandexHighQuality = prefs.getBoolean(KEY_YA_HIGH_QUALITY, true),
            hotwordsEnabled = prefs.getBoolean(KEY_HOTWORDS, true),
            agcEnabled = prefs.getBoolean(KEY_AGC_ENABLED, true),
            micGainMultiplier = prefs.getFloat(KEY_MIC_GAIN, 1.0f).coerceIn(0.5f, 3.0f),
            pauseListeningOnHeadset = prefs.getBoolean(KEY_PAUSE_HEADSET, false),
            silentControls = prefs.getBoolean(KEY_SILENT_CONTROLS, false),
            ttsSpeechRate = prefs.getFloat(KEY_TTS_RATE, 1.0f).coerceIn(0.75f, 1.35f),
            duckLevelPercent = prefs.getInt(KEY_DUCK_PERCENT, 15).coerceIn(5, 60),
            ignoreShortTracksSec = prefs.getInt(KEY_IGNORE_SHORT_SEC, 30),
            defaultWaveLanguage = prefs.getString(KEY_WAVE_LANG, null),
            resumeOnBluetooth = prefs.getBoolean(KEY_RESUME_BT, true),
            playerVisualStyle = PlayerVisualStyle.fromId(prefs.getString(KEY_VISUAL_STYLE, null)).id,
            alarmEnabled = prefs.getBoolean(KEY_ALARM_ENABLED, false),
            alarmHour = prefs.getInt(KEY_ALARM_HOUR, 7).coerceIn(0, 23),
            alarmMinute = prefs.getInt(KEY_ALARM_MINUTE, 30).coerceIn(0, 59),
            alarmDaysMask = prefs.getInt(KEY_ALARM_DAYS, 0b0011111) and 0b1111111,
            alarmSource = prefs.getString(KEY_ALARM_SOURCE, "wave").orEmpty().ifBlank { "wave" },
            alarmFadeInSec = prefs.getInt(KEY_ALARM_FADE_SEC, 30).coerceIn(5, 90),
        )
    }

    fun setYandexToken(token: String) {
        val clean = token.trim()
        prefs.edit().putString(KEY_YA_TOKEN, clean).apply()
        yandexLegacyPrefs.edit().putString("oauth_token", clean).apply()
        _state.update { it.copy(yandexToken = clean) }
    }

    fun setYandexPrefetchCount(count: Int) {
        val clamped = count.coerceIn(1, 15)
        prefs.edit().putInt(KEY_YA_PREFETCH, clamped).apply()
        _state.update { it.copy(yandexPrefetchCount = clamped) }
    }

    fun setYandexWifiOnly(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_YA_WIFI_ONLY, enabled).apply()
        _state.update { it.copy(yandexWifiOnly = enabled) }
    }

    fun setYandexCacheLimitMb(limitMb: Int) {
        prefs.edit().putInt(KEY_YA_CACHE_LIMIT_MB, limitMb).apply()
        _state.update { it.copy(yandexCacheLimitMb = limitMb) }
    }

    fun setYandexHighQuality(high: Boolean) {
        prefs.edit().putBoolean(KEY_YA_HIGH_QUALITY, high).apply()
        _state.update { it.copy(yandexHighQuality = high) }
    }

    fun setHotwordsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HOTWORDS, enabled).apply()
        _state.update { it.copy(hotwordsEnabled = enabled) }
    }

    fun setPauseListeningOnHeadset(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PAUSE_HEADSET, enabled).apply()
        _state.update { it.copy(pauseListeningOnHeadset = enabled) }
    }

    fun setSilentControls(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SILENT_CONTROLS, enabled).apply()
        _state.update { it.copy(silentControls = enabled) }
    }

    fun setTtsSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.75f, 1.35f)
        prefs.edit().putFloat(KEY_TTS_RATE, clamped).apply()
        _state.update { it.copy(ttsSpeechRate = clamped) }
    }

    fun setDuckLevelPercent(percent: Int) {
        val clamped = percent.coerceIn(5, 60)
        prefs.edit().putInt(KEY_DUCK_PERCENT, clamped).apply()
        _state.update { it.copy(duckLevelPercent = clamped) }
    }

    fun setIgnoreShortTracksSec(sec: Int) {
        prefs.edit().putInt(KEY_IGNORE_SHORT_SEC, sec).apply()
        _state.update { it.copy(ignoreShortTracksSec = sec) }
    }

    fun setDefaultWaveLanguage(lang: String?) {
        prefs.edit().putString(KEY_WAVE_LANG, lang).apply()
        _state.update { it.copy(defaultWaveLanguage = lang) }
    }

    fun setResumeOnBluetooth(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RESUME_BT, enabled).apply()
        _state.update { it.copy(resumeOnBluetooth = enabled) }
    }

    fun setAgcEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AGC_ENABLED, enabled).apply()
        _state.update { it.copy(agcEnabled = enabled) }
    }

    fun setMicGainMultiplier(multiplier: Float) {
        val clamped = multiplier.coerceIn(0.5f, 3.0f)
        prefs.edit().putFloat(KEY_MIC_GAIN, clamped).apply()
        _state.update { it.copy(micGainMultiplier = clamped) }
    }

    fun setYandexDownloadDirUri(uri: String) {
        val clean = uri.trim()
        prefs.edit().putString(KEY_YA_DOWNLOAD_DIR, clean).apply()
        _state.update { it.copy(yandexDownloadDirUri = clean) }
    }

    fun setPlayerVisualStyle(style: PlayerVisualStyle) {
        prefs.edit().putString(KEY_VISUAL_STYLE, style.id).apply()
        _state.update { it.copy(playerVisualStyle = style.id) }
    }

    fun setAlarmEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALARM_ENABLED, enabled).apply()
        _state.update { it.copy(alarmEnabled = enabled) }
    }

    fun setAlarmConfig(
        enabled: Boolean,
        hour: Int,
        minute: Int,
        daysMask: Int,
        source: String,
        fadeInSec: Int,
    ) {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        val safeDays = daysMask and 0b1111111
        val safeSource = source.ifBlank { "wave" }
        val safeFade = fadeInSec.coerceIn(5, 90)
        prefs.edit()
            .putBoolean(KEY_ALARM_ENABLED, enabled)
            .putInt(KEY_ALARM_HOUR, safeHour)
            .putInt(KEY_ALARM_MINUTE, safeMinute)
            .putInt(KEY_ALARM_DAYS, safeDays)
            .putString(KEY_ALARM_SOURCE, safeSource)
            .putInt(KEY_ALARM_FADE_SEC, safeFade)
            .apply()
        _state.update {
            it.copy(
                alarmEnabled = enabled,
                alarmHour = safeHour,
                alarmMinute = safeMinute,
                alarmDaysMask = safeDays,
                alarmSource = safeSource,
                alarmFadeInSec = safeFade,
            )
        }
    }

    companion object {
        const val PREFS_NAME = "maks_settings"
        private const val KEY_YA_TOKEN = "yandex_token"
        private const val KEY_YA_PREFETCH = "yandex_prefetch_count"
        private const val KEY_YA_WIFI_ONLY = "yandex_wifi_only"
        private const val KEY_YA_CACHE_LIMIT_MB = "yandex_cache_limit_mb"
        private const val KEY_YA_DOWNLOAD_DIR = "yandex_download_dir_uri"
        private const val KEY_YA_HIGH_QUALITY = "yandex_high_quality"
        private const val KEY_HOTWORDS = "hotwords_enabled"
        private const val KEY_AGC_ENABLED = "agc_enabled"
        private const val KEY_MIC_GAIN = "mic_gain_multiplier"
        private const val KEY_PAUSE_HEADSET = "pause_listening_on_headset"
        private const val KEY_SILENT_CONTROLS = "silent_controls"
        private const val KEY_TTS_RATE = "tts_speech_rate"
        private const val KEY_DUCK_PERCENT = "duck_level_percent"
        private const val KEY_IGNORE_SHORT_SEC = "ignore_short_tracks_sec"
        private const val KEY_WAVE_LANG = "default_wave_language"
        private const val KEY_RESUME_BT = "resume_on_bluetooth"
        private const val KEY_VISUAL_STYLE = "player_visual_style"
        private const val KEY_ALARM_ENABLED = "alarm_enabled"
        private const val KEY_ALARM_HOUR = "alarm_hour"
        private const val KEY_ALARM_MINUTE = "alarm_minute"
        private const val KEY_ALARM_DAYS = "alarm_days_mask"
        private const val KEY_ALARM_SOURCE = "alarm_source"
        private const val KEY_ALARM_FADE_SEC = "alarm_fade_sec"
    }
}