package com.maks.music.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maks.music.MaksApplication
import com.maks.music.MaksBanner
import com.maks.music.core.MaksSettingsState
import com.maks.music.core.PlayerVisualStyle
import com.maks.music.core.SpeechTextCleaner
import com.maks.music.core.memory.MusicMemoryDb
import com.maks.music.core.personality.MaksReply
import com.maks.music.media.AudioBandEnergy
import com.maks.music.media.LocalLibraryScanner
import com.maks.music.media.LocalTrack
import com.maks.music.media.LyricsExtractor
import com.maks.music.media.M3uPlaylistCodec
import com.maks.music.media.MusicAlarmScheduler
import com.maks.music.media.PlayerUiState
import com.maks.music.media.WaveSettings
import com.maks.music.media.YandexTrackMeta
import com.maks.music.voice.VoiceEngineState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MaksViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MaksApplication

    val playerState: StateFlow<PlayerUiState> = app.musicController.uiState
    val settingsState: StateFlow<MaksSettingsState> = app.settingsStore.state
    val banner: StateFlow<MaksBanner?> = app.banner
    val voiceState: StateFlow<VoiceEngineState> = app.voiceEngine.state
    val micLevel: StateFlow<Float> = app.voiceEngine.micLevel
    val isTtsSpeaking: StateFlow<Boolean> = app.ttsManager.isSpeaking
    val lastEmotion: StateFlow<String> = app.lastEmotion
    // ── VISUALIZER / MUSIC ENERGY ──
    // FFT-энергия по низам (0..1) от LocalMusicController.visualizer.
    // UI читает и пульсирует аватаром/спектром под бит.
    val musicEnergy: StateFlow<Float> = app.musicController.musicEnergy
    val audioBands: StateFlow<AudioBandEnergy> = app.musicController.audioBands

    fun refreshLibrary(forceRescan: Boolean = true) {
        viewModelScope.launch {
            runCatching { app.musicController.refreshLibrary(forceRescan = forceRescan) }
        }
    }

    fun ensureLibraryLoadedOnResume() {
        app.musicController.ensureLibraryLoadedOnResume()
    }

    fun savePlaybackSession() {
        app.musicController.saveSessionNow(synchronous = false)
    }

    fun addMusicFolder(treeUri: Uri) {
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                runCatching { app.libraryScanner.addMusicFolder(treeUri) }.getOrDefault(false)
            }
            if (added) {
                runCatching { app.musicController.refreshLibrary(forceRescan = true) }
            } else {
                Toast.makeText(app, "Не удалось открыть выбранную папку", Toast.LENGTH_SHORT).show()
            }
        }
    }

    suspend fun loadTrackThumbnail(track: LocalTrack): Bitmap? = withContext(Dispatchers.IO) {
        app.libraryScanner.loadCachedThumbnail(track)
    }

    fun submitCommand(text: String) = app.submitTextCommand(text)
    fun dismissBanner() = app.dismissBanner()
    fun shutdownApp() = app.shutdownApp()

    fun togglePlayPause() = app.musicController.togglePlayPause()
    fun nextTrack() = app.musicController.next(isUserSkip = true)
    fun prevTrack() = app.musicController.prev()
    fun seekTo(ms: Long) = app.musicController.seekTo(ms)
    fun toggleLike() = app.musicController.toggleLikeCurrent()
    fun toggleLikeTrack(track: LocalTrack) = app.musicController.toggleLikeTrack(track)
    fun dislike() = app.musicController.dislikeCurrent()
    fun toggleShuffle() = app.musicController.toggleShuffle()
    fun cycleRepeatMode() = app.musicController.cycleRepeatMode()
    fun selectEqPreset(index: Int) = app.musicController.selectEqPreset(index)
    fun saveCustomEqPreset(name: String): Boolean = app.musicController.saveCustomEqPreset(name)
    fun selectCustomEqPreset(presetId: String) = app.musicController.selectCustomEqPreset(presetId)
    fun deleteCustomEqPreset(presetId: String) = app.musicController.deleteCustomEqPreset(presetId)
    fun setEqEnabled(enabled: Boolean) = app.musicController.setEqEnabled(enabled)
    fun setEqBandDb(bandIndex: Int, db: Float) = app.musicController.setEqBandDb(bandIndex, db)
    fun setBassBoostEnabled(enabled: Boolean) = app.musicController.setBassBoostEnabled(enabled)
    fun setReplayGainEnabled(enabled: Boolean) = app.musicController.setReplayGainEnabled(enabled)
    fun setFadeOnPauseEnabled(enabled: Boolean) = app.musicController.setFadeOnPauseEnabled(enabled)
    fun setStereoBalance(balance: Float) = app.musicController.setStereoBalance(balance)
    fun setCrossfadeSec(seconds: Float) = app.musicController.setCrossfadeSec(seconds)
    fun setVolumePercent(pct: Int) = app.musicController.setSystemVolumePercent(pct)
    fun setSleepTimer(minutes: Int?) = app.musicController.setSleepTimer(minutes)

    fun exportPreferencesToUri(uri: Uri) {
        viewModelScope.launch {
            val ok = runCatching {
                val json = app.musicController.exportPreferencesJson()
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("Не удалось открыть файл для записи")
                }
            }.isSuccess
            val msg = if (ok) "Лайки и дизлайки сохранены в JSON" else "Ошибка экспорта JSON"
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun importPreferencesFromUri(uri: Uri) {
        viewModelScope.launch {
            val result = runCatching {
                val raw = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error("Не удалось прочитать файл")
                }
                app.musicController.importPreferencesJson(raw)
            }.getOrNull()

            val msg = if (result != null) {
                "Импорт: +${result.likedAdded} лайков, +${result.dislikedTracksAdded} дизлайков"
            } else {
                "Ошибка чтения JSON"
            }
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun playWave(lang: String? = null) = app.musicController.playWave(lang)
    fun playWaveWithSettings(settings: WaveSettings) = app.musicController.playWave(settings)
    fun playGenreWave(genreKey: String) {
        val current = app.musicController.uiState.value.waveSettings
        app.musicController.playWave(
            current.copy(genreFilter = genreKey.takeIf { it.isNotBlank() })
        )
    }
    fun playLiked() = app.musicController.playLocalLiked()
    fun playLikedEntry(entry: MusicMemoryDb.LikedSeedEntry) = app.musicController.playLikedEntry(entry)
    fun playArtist(artist: String) = app.musicController.playArtist(artist)
    fun playFromLibrary(tracks: List<LocalTrack>, index: Int, label: String = "Медиатека") =
        app.musicController.playFromLibrary(tracks, index, label)
    fun playQueueIndex(index: Int) = app.musicController.playQueueIndex(index)

    fun playNextTrack(track: LocalTrack) {
        app.musicController.playNext(track)
        Toast.makeText(app, "Следующим: ${track.title}", Toast.LENGTH_SHORT).show()
    }

    fun playNextTracks(tracks: List<LocalTrack>, label: String = "") {
        if (tracks.isEmpty()) return
        app.musicController.playNext(tracks)
        val msg = if (label.isNotBlank()) "«$label» добавлено следующим" else "Добавлено ${tracks.size} треков следующим"
        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
    }

    fun addToQueueEnd(track: LocalTrack) {
        app.musicController.addToQueueEnd(track)
        Toast.makeText(app, "В конец очереди: ${track.title}", Toast.LENGTH_SHORT).show()
    }

    fun addToQueueEnd(tracks: List<LocalTrack>, label: String = "") {
        if (tracks.isEmpty()) return
        app.musicController.addToQueueEnd(tracks)
        val msg = if (label.isNotBlank()) "«$label» добавлено в очередь" else "Добавлено ${tracks.size} треков в очередь"
        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
    }

    fun removeFromQueue(index: Int) = app.musicController.removeFromQueue(index)
    fun moveQueueItem(fromIndex: Int, toIndex: Int) = app.musicController.moveQueueItem(fromIndex, toIndex)

    fun tellArtistFact() {
        val currentTrack = app.musicController.uiState.value.currentTrack
        val artist = currentTrack?.artist?.takeIf { it.isNotBlank() } ?: "этого исполнителя"
        val fact = "Интересный факт об артисте $artist: этот музыкант оставил яркий след в музыкальной культуре, а его треки звучат по всему миру."
        app.ttsManager.speak(
            MaksReply(
                rawText = fact,
                displayText = SpeechTextCleaner.toDisplayText(fact),
                speechChunks = SpeechTextCleaner.toSpeechChunks(fact),
                emotion = "excited",
            )
        )
    }

    fun refreshPlaylistsAndStats() = app.musicController.refreshPlaylistsAndStatsAsync()

    fun createPlaylist(
        name: String,
        initialTracks: List<LocalTrack> = emptyList(),
        onCreated: ((Long) -> Unit)? = null,
    ) {
        app.musicController.createPlaylistAsync(name, initialTracks) { newId ->
            if (newId > 0L) {
                val msg = if (initialTracks.isNotEmpty()) {
                    "Создан плейлист «${name.trim()}» (${initialTracks.size})"
                } else {
                    "Плейлист «${name.trim()}» создан"
                }
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
            }
            onCreated?.invoke(newId)
        }
    }

    fun renamePlaylist(playlistId: Long, newName: String) {
        app.musicController.renamePlaylistAsync(playlistId, newName) { ok ->
            if (ok) Toast.makeText(app, "Переименовано в «${newName.trim()}»", Toast.LENGTH_SHORT).show()
        }
    }

    fun deletePlaylist(playlistId: Long, name: String = "") {
        app.musicController.deletePlaylistAsync(playlistId) { ok ->
            if (ok) {
                val msg = if (name.isNotBlank()) "Плейлист «$name» удалён" else "Плейлист удалён"
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun addTracksToPlaylist(playlistId: Long, playlistName: String, tracks: List<LocalTrack>) {
        app.musicController.addTracksToPlaylistAsync(playlistId, tracks) { added ->
            val msg = if (added > 0) {
                "Добавлено в «$playlistName»: +$added"
            } else {
                "Все выбранные треки уже в «$playlistName»"
            }
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun removeTrackFromPlaylist(playlistId: Long, entryId: Long) =
        app.musicController.removeTrackFromPlaylistAsync(playlistId, entryId)

    fun moveTrackInPlaylist(playlistId: Long, fromIndex: Int, toIndex: Int) =
        app.musicController.moveTrackInPlaylistAsync(playlistId, fromIndex, toIndex)

    fun resolvePlaylistTracks(playlistId: Long): List<LocalTrack> =
        app.musicController.resolvePlaylistTracks(playlistId)

    fun playPlaylist(playlistId: Long, startIndex: Int = 0, shuffled: Boolean = false): Boolean {
        val ok = app.musicController.playPlaylist(playlistId, startIndex, shuffled)
        if (!ok) {
            Toast.makeText(app, "В плейлисте нет доступных треков на устройстве", Toast.LENGTH_SHORT).show()
        }
        return ok
    }

    fun playSmartMix(mixId: String, startIndex: Int = 0, shuffled: Boolean = false): Boolean {
        val ok = app.musicController.playSmartMix(mixId, startIndex, shuffled)
        if (!ok) {
            Toast.makeText(app, "В этом авто-миксе пока нет треков", Toast.LENGTH_SHORT).show()
        }
        return ok
    }

    fun playHistoryEntry(entry: MusicMemoryDb.RecentPlayEntry): Boolean {
        val ok = app.musicController.playHistoryEntry(entry)
        if (!ok) {
            Toast.makeText(app, "Трек «${entry.title}» не найден на устройстве", Toast.LENGTH_SHORT).show()
        }
        return ok
    }

    fun clearPlayHistory() {
        app.musicController.clearPlayHistoryAsync {
            Toast.makeText(app, "История прослушиваний очищена", Toast.LENGTH_SHORT).show()
        }
    }

    fun importM3uFromUri(uri: Uri) {
        viewModelScope.launch {
            val payload = runCatching {
                withContext(Dispatchers.IO) {
                    val fileName = resolveDisplayNameFromUri(uri) ?: uri.lastPathSegment
                    val raw = LyricsExtractor.readTextFromUri(app, uri, maxBytes = 2 * 1024 * 1024)
                        ?: error("Не удалось прочитать файл")
                    M3uPlaylistCodec.derivePlaylistName(fileName) to raw
                }
            }.getOrNull()

            if (payload == null) {
                Toast.makeText(app, "Не удалось прочитать M3U файл", Toast.LENGTH_SHORT).show()
                return@launch
            }

            val (name, rawContent) = payload
            app.musicController.importM3uPlaylistAsync(name, rawContent) { playlistId, matched, total ->
                val msg = when {
                    playlistId > 0L -> "Импорт «$name»: $matched из $total треков"
                    total == 0 -> "Файл плейлиста пустой"
                    else -> "Треки из M3U не найдены в медиатеке"
                }
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun exportPlaylistM3uToUri(playlistId: Long, uri: Uri) {
        viewModelScope.launch {
            val pair = app.musicController.buildM3u8ExportContent(playlistId)
            if (pair == null) {
                Toast.makeText(app, "В плейлисте нет локальных треков для экспорта", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val (plName, m3uContent) = pair
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(m3uContent.toByteArray(Charsets.UTF_8))
                    } ?: error("Не удалось записать файл")
                }
            }.isSuccess
            val msg = if (ok) "Плейлист «$plName» сохранён в M3U8" else "Ошибка сохранения M3U8"
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun attachLyricsFromUri(uri: Uri) {
        viewModelScope.launch {
            val raw = runCatching {
                withContext(Dispatchers.IO) {
                    LyricsExtractor.readTextFromUri(app, uri, maxBytes = 512 * 1024)
                }
            }.getOrNull()
            if (raw.isNullOrBlank()) {
                Toast.makeText(app, "Не удалось прочитать файл текста", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val count = app.musicController.attachCustomLyricsForCurrent(raw)
            val msg = if (count > 0) "Загружено строк текста: $count" else "Строки текста не найдены"
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun attachLyricsFromText(rawText: String) {
        val count = app.musicController.attachCustomLyricsForCurrent(rawText)
        val msg = if (count > 0) "Текст сохранён ($count строк)" else "Введите хотя бы одну строку текста"
        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
    }

    fun clearCustomLyrics() {
        app.musicController.clearCustomLyricsForCurrent()
        Toast.makeText(app, "Пользовательский текст сброшен", Toast.LENGTH_SHORT).show()
    }

    fun setPlayerVisualStyle(style: PlayerVisualStyle) {
        app.settingsStore.setPlayerVisualStyle(style)
    }

    fun cyclePlayerVisualStyle(): PlayerVisualStyle {
        val next = PlayerVisualStyle.fromId(app.settingsStore.state.value.playerVisualStyle).next()
        app.settingsStore.setPlayerVisualStyle(next)
        return next
    }

    fun canScheduleExactAlarms(): Boolean = MusicAlarmScheduler.canScheduleExact(app)

    fun saveMusicAlarm(
        enabled: Boolean,
        hour: Int,
        minute: Int,
        daysMask: Int,
        source: String,
        fadeInSec: Int,
    ) {
        app.settingsStore.setAlarmConfig(
            enabled = enabled,
            hour = hour,
            minute = minute,
            daysMask = daysMask,
            source = source,
            fadeInSec = fadeInSec,
        )
        val triggerMs = MusicAlarmScheduler.scheduleOrCancel(app, app.settingsStore.state.value)
        val timeText = MusicAlarmScheduler.formatAlarmTime(hour, minute)
        val msg = if (enabled && triggerMs != null) {
            "Будильник включён на $timeText (${MusicAlarmScheduler.formatDaysSummary(daysMask)})"
        } else {
            "Музыкальный будильник выключен"
        }
        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
    }

    fun hasTrackMetadataOverride(trackId: String): Boolean =
        app.musicController.hasTrackMetadataOverride(trackId)

    fun updateTrackMetadata(
        track: LocalTrack,
        title: String,
        artist: String,
        album: String,
        genre: String,
        pickedCoverUri: Uri?,
        removeCustomCover: Boolean,
    ) {
        app.musicController.updateTrackMetadataAsync(
            track = track,
            newTitle = title,
            newArtist = artist,
            newAlbum = album,
            newGenre = genre,
            pickedCoverUri = pickedCoverUri,
            removeCustomCover = removeCustomCover,
        ) { ok ->
            val msg = if (ok) "Теги трека обновлены" else "Не удалось сохранить изменения"
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun resetTrackMetadata(trackId: String) {
        app.musicController.resetTrackMetadataAsync(trackId) { ok ->
            val msg = if (ok) "Исходные теги восстановлены" else "Нет сохранённых изменений"
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolveDisplayNameFromUri(uri: Uri): String? {
        return runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }


    fun setYandexToken(token: String) {
        app.settingsStore.setYandexToken(token)
        app.musicController.setYandexToken(token)
    }

    fun isYandexConfigured(): Boolean = app.musicController.isYandexConfigured()
    suspend fun searchYandexCatalog(query: String, limit: Int = 15): List<YandexTrackMeta> =
        app.musicController.searchYandexCatalog(query, limit)

    fun playYandexTrack(
        meta: YandexTrackMeta,
        siblingMetas: List<YandexTrackMeta> = emptyList(),
        queryLabel: String = "",
        onFinished: (Boolean) -> Unit = {},
    ) {
        app.musicController.playYandexSearchMeta(
            meta = meta,
            siblingMetas = siblingMetas,
            queryLabel = queryLabel,
        ) { started ->
            if (started == null) {
                Toast.makeText(app, "Не удалось загрузить трек из Яндекс Музыки", Toast.LENGTH_SHORT).show()
            }
            onFinished(started != null)
        }
    }

    suspend fun testYandexConnection(): Result<String> = app.musicController.yandexClient.testConnection()
    fun getYandexCacheStats(): Pair<Int, Long> = app.musicController.yandexClient.getCacheStats()
    fun clearYandexCache(): Int = app.musicController.yandexClient.clearCache()
    fun isYandexTemporarilyDown(): Boolean = app.musicController.yandexClient.isTemporarilyDown()
    fun resetYandexCircuitBreaker() = app.musicController.yandexClient.resetCircuitBreaker()

    fun setYandexPrefetchCount(count: Int) = app.settingsStore.setYandexPrefetchCount(count)
    fun setYandexWifiOnly(enabled: Boolean) = app.settingsStore.setYandexWifiOnly(enabled)
    fun setYandexCacheLimitMb(limitMb: Int) {
        app.settingsStore.setYandexCacheLimitMb(limitMb)
        app.musicController.yandexClient.enforceCacheLimit()
    }
    fun setYandexHighQuality(high: Boolean) = app.settingsStore.setYandexHighQuality(high)

    fun setHotwordsEnabled(enabled: Boolean) = app.settingsStore.setHotwordsEnabled(enabled)
    fun setPauseListeningOnHeadset(enabled: Boolean) = app.settingsStore.setPauseListeningOnHeadset(enabled)
    fun setSilentControls(enabled: Boolean) = app.settingsStore.setSilentControls(enabled)
    fun setTtsSpeechRate(rate: Float) = app.settingsStore.setTtsSpeechRate(rate)
    fun setDuckLevelPercent(percent: Int) = app.settingsStore.setDuckLevelPercent(percent)

    fun setIgnoreShortTracksSec(sec: Int) {
        app.settingsStore.setIgnoreShortTracksSec(sec)
        refreshLibrary()
    }

    fun setDefaultWaveLanguage(lang: String?) = app.settingsStore.setDefaultWaveLanguage(lang)
    fun setResumeOnBluetooth(enabled: Boolean) = app.settingsStore.setResumeOnBluetooth(enabled)

    fun getBlacklistedEntries(): List<MusicMemoryDb.BlacklistedEntry> = app.memoryDb.getBlacklistedEntries()
    fun unblacklistEntry(entry: MusicMemoryDb.BlacklistedEntry) {
        if (entry.isArtist) app.memoryDb.unblacklistArtist(entry.id)
        else app.memoryDb.unblacklistTrack(entry.id)
        app.musicController.refreshBlacklistCache()
    }

    suspend fun findDuplicateGroups(): List<LocalLibraryScanner.DuplicateGroup> =
        app.musicController.findDuplicateGroups()

    fun hiddenTracksCount(): Int = app.musicController.hiddenTracksCount()

    suspend fun hideDuplicateTracks(trackIds: Collection<String>): Int =
        app.musicController.hideDuplicateTracks(trackIds)

    suspend fun unhideAllTracks(): Int = app.musicController.unhideAllTracks()

    suspend fun deleteDuplicateTracks(targets: List<LocalTrack>): LocalLibraryScanner.DeleteTracksResult =
        app.musicController.deleteDuplicateTracks(targets)

    suspend fun finalizeDeletedTracks(trackIds: Collection<String>) =
        app.musicController.finalizeDeletedTracks(trackIds)

    fun triggerPushToTalk() = app.voiceEngine.triggerPushToTalk()

    fun setAgcEnabled(enabled: Boolean) {
        app.settingsStore.setAgcEnabled(enabled)
        app.voiceEngine.applyMicGainSettings(enabled, app.settingsStore.state.value.micGainMultiplier)
    }

    fun setMicGainMultiplier(multiplier: Float) {
        val clamped = multiplier.coerceIn(0.5f, 3.0f)
        app.settingsStore.setMicGainMultiplier(clamped)
        app.voiceEngine.applyMicGainSettings(app.settingsStore.state.value.agcEnabled, clamped)
    }

    fun setYandexDownloadDirUri(uri: String) {
        app.settingsStore.setYandexDownloadDirUri(uri)
        if (uri.isNotBlank()) {
            refreshLibrary(forceRescan = true)
        }
    }
}