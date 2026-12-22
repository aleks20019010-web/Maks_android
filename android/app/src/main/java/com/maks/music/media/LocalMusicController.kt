package com.maks.music.media

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.maks.music.core.Phonetic
import com.maks.music.core.memory.AppraisalPolicy
import com.maks.music.core.memory.MusicMemoryDb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

enum class PlaybackSource {
    FAVORITES,    // Сценарий А: из «Избранного» (Любимого)
    LIBRARY,      // Сценарий Б: ручной выбор из Медиатеки/поиска
    WHEEL_WAVE,   // Сценарий В: выбор через 3D-колесо жанров
    PLAYLIST,     // Пользовательский плейлист
}

data class PlayerUiState(
    val currentTrack: LocalTrack? = null,
    val coverArt: Bitmap? = null,
    val currentLyrics: List<LyricLine> = emptyList(),
    val isPlaying: Boolean = false,
    val isScanning: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isCurrentLiked: Boolean = false,
    val modeLabel: String = "Моя волна",
    val waveSettings: WaveSettings = WaveSettings(),
    val libraryCount: Int = 0,
    val allTracks: List<LocalTrack> = emptyList(),
    val likedTrackIds: Set<String> = emptySet(),
    val likedEntries: List<MusicMemoryDb.LikedSeedEntry> = emptyList(),
    val queue: List<LocalTrack> = emptyList(),
    val currentIndex: Int = -1,
    val isShuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val eqPresetIndex: Int = 0,
    val eqEnabled: Boolean = true,
    val eqBandsDb: List<Float> = EqualizerController.FLAT_BANDS,
    val customEqPresets: List<EqualizerController.CustomEqPreset> = emptyList(),
    val activeCustomEqPresetId: String? = null,
    val bassBoostEnabled: Boolean = false,
    val stereoBalance: Float = 0f,
    val replayGainEnabled: Boolean = true,
    val currentTrackReplayGainDb: Float? = null,
    val fadeOnPauseEnabled: Boolean = true,
    val crossfadeSec: Float = 2.0f,
    val volumePercent: Int = 70,
    val sleepTimerMinutesLeft: Int? = null,
    val playlists: List<MusicMemoryDb.UserPlaylist> = emptyList(),
    val playlistTracksMap: Map<Long, List<MusicMemoryDb.PlaylistTrackEntry>> = emptyMap(),
    val listeningStats: MusicMemoryDb.ListeningStatsSnapshot = MusicMemoryDb.ListeningStatsSnapshot(),
    val recentHistory: List<MusicMemoryDb.RecentPlayEntry> = emptyList(),
    val smartMixes: List<SmartMix> = emptyList(),
)

class LocalMusicController(
    private val context: Context,
    val scanner: LocalLibraryScanner,
    private val memoryDb: MusicMemoryDb,
    val appraisalPolicy: AppraisalPolicy,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    @Volatile
    private var player: ExoPlayer? = null

    @Volatile
    private var pendingPlayWhenBound: Boolean = false

    @Volatile
    private var crossfadeOutTriggeredForTrackId: String? = null

    @Volatile
    private var hasCompletedInitialScan: Boolean = false

    val musicEnergy = MutableStateFlow(0f)
    val audioBands = MutableStateFlow(AudioBandEnergy.ZERO)

    private val artworkBytesCache = object : LruCache<String, ByteArray>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    val equalizer = EqualizerController()
    private val replayGainReader = ReplayGainReader(context)
    val waveEngine = SmartWaveEngine(memoryDb)
    val ducking = DuckingController(scope) { vol ->
        runCatching { player?.volume = vol }
    }

    private data class RestoredAudioPrefs(
        val crossfadeSec: Float,
        val customPresets: List<EqualizerController.CustomEqPreset>,
        val replayGainEnabled: Boolean,
        val fadeOnPauseEnabled: Boolean,
    )

    private val wavePrefs = context.getSharedPreferences("maks_settings", Context.MODE_PRIVATE)
    private var currentWaveSettings: WaveSettings = loadSavedWaveSettings()
    private val initialAudioPrefs: RestoredAudioPrefs = restoreSavedEqAndAudioSettings()

    @Volatile
    private var isFadingOutToPause: Boolean = false

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            volumePercent = getSystemVolumePercent(),
            waveSettings = currentWaveSettings,
            eqPresetIndex = equalizer.currentPresetIndex,
            eqEnabled = equalizer.eqEnabled,
            eqBandsDb = equalizer.currentBandsDb,
            customEqPresets = initialAudioPrefs.customPresets,
            activeCustomEqPresetId = equalizer.activeCustomPresetId,
            bassBoostEnabled = equalizer.bassBoostEnabled,
            stereoBalance = equalizer.stereoBalance,
            replayGainEnabled = initialAudioPrefs.replayGainEnabled,
            fadeOnPauseEnabled = initialAudioPrefs.fadeOnPauseEnabled,
            crossfadeSec = initialAudioPrefs.crossfadeSec,
        )
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    var onAppraisalTriggered: ((AppraisalPolicy.AppraisalDecision) -> Unit)? = null
    var onLikeStateChanged: ((Boolean) -> Unit)? = null
    var onStereoBalanceChanged: ((Float) -> Unit)? = null
    var onReplayGainChanged: ((Float) -> Unit)? = null

    @Volatile
    private var playbackSource: PlaybackSource = PlaybackSource.WHEEL_WAVE

    @Volatile
    private var librarySeedTrack: LocalTrack? = null

    @Volatile
    private var queue: List<LocalTrack> = emptyList()

    @Volatile
    private var originalQueue: List<LocalTrack> = emptyList()

    @Volatile
    private var currentIndex: Int = -1
    private var progressJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var waveBuildJob: Job? = null
    private var likedActionJob: Job? = null
    private var refreshJob: Job? = null
    private val refreshLock = Any()

    @Volatile
    private var pendingRescan: Boolean = false

    @Volatile
    private var consecutivePlaybackErrors: Int = 0
    @Volatile
    private var similarQueueSessionSeq: Long = 0L
    @Volatile
    private var lastResumeEnsureScanMs: Long = 0L
    @Volatile
    private var pendingResumePositionMs: Long = 0L
    @Volatile
    private var sessionRestoreSuperseded: Boolean = false
    @Volatile
    private var hasRestoredUnplayedSession: Boolean = false
    @Volatile
    private var lastPeriodicSessionSaveAtMs: Long = 0L
    @Volatile
    private var lastSavedSessionPosMs: Long = -1L
    @Volatile
    private var lastSavedSessionTrackId: String? = null
    private val sessionFileLock = Any()
    private var sessionSaveJob: Job? = null
    private var sessionRestoreJob: Job? = null
    @Volatile
    private var likeMutationSeq: Long = 0L
    private var likePersistJob: Job? = null
    @Volatile
    private var pendingAlarmFadeDurationMs: Long = 0L
    @Volatile
    private var trackOverridesCache: Map<String, MusicMemoryDb.TrackMetadataOverride> = emptyMap()
    private var yandexSyncJob: Job? = null
    private var trackMetaJob: Job? = null

    @Volatile
    private var lastPausedAtMs: Long = 0L

    @Volatile
    private var cachedBlacklistedTrackIds: Set<String> = emptySet()

    @Volatile
    private var cachedBlacklistedArtists: Set<String> = emptySet()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                consecutivePlaybackErrors = 0
                if (isFadingOutToPause) return
            } else if (!isFadingOutToPause) {
                ducking.setPlayPauseImmediate(1.0f)
            }
            _uiState.update { it.copy(isPlaying = isPlaying) }
            if (!isPlaying) {
                lastPausedAtMs = System.currentTimeMillis()
                musicEnergy.value = 0f
                audioBands.value = AudioBandEnergy.ZERO
                if (queue.isNotEmpty() && currentTrack() != null) {
                    scheduleSessionSave(immediate = true)
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                consecutivePlaybackErrors = 0
            } else if (playbackState == Player.STATE_ENDED) {
                onTrackCompletedNaturally()
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId != 0) {
                equalizer.attachToAudioSession(audioSessionId)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            consecutivePlaybackErrors++
            _uiState.update { it.copy(isPlaying = false) }
            if (consecutivePlaybackErrors <= 3 && queue.size > 1) {
                scope.launch(Dispatchers.Main) {
                    next(isUserSkip = false)
                }
            }
        }
    }

    init {
        restoreLastSessionAtStartup()
        initLikedAtStartup()
    }

    private data class PlaybackSessionSnapshot(
        val queue: List<LocalTrack>,
        val currentIndex: Int,
        val currentTrackId: String,
        val positionMs: Long,
        val durationMs: Long,
        val modeLabel: String,
        val isWaveMode: Boolean,
        val isShuffle: Boolean,
        val repeatMode: RepeatMode,
        val waveSettings: WaveSettings,
    )

    private fun captureSessionSnapshot(overridePositionMs: Long? = null): PlaybackSessionSnapshot? {
        val curQueue = queue
        val idx = currentIndex
        if (curQueue.isEmpty() || idx !in curQueue.indices) return null

        val activeTrack = curQueue[idx]
        val state = _uiState.value
        val p = player
        val isMainThread = Looper.myLooper() == Looper.getMainLooper()
        val livePos = if (overridePositionMs != null) {
            overridePositionMs
        } else if (p != null && isMainThread) {
            runCatching {
                if (p.playbackState != Player.STATE_IDLE && p.mediaItemCount > 0) {
                    p.currentPosition
                } else {
                    pendingResumePositionMs.takeIf { it > 0L } ?: state.positionMs
                }
            }.getOrDefault(state.positionMs)
        } else {
            pendingResumePositionMs.takeIf { it > 0L } ?: state.positionMs
        }.coerceAtLeast(0L)

        val liveDur = if (p != null && isMainThread) {
            runCatching { p.duration.takeIf { it > 0L } }.getOrNull()
        } else {
            null
        } ?: maxOf(state.durationMs, activeTrack.durationMs, 0L)

        // Ограничиваем размер сохранённой очереди окном вокруг текущего трека,
        // чтобы запись и чтение оставались мгновенными даже при очереди на тысячи треков.
        val windowStart: Int
        val windowEnd: Int
        if (curQueue.size <= MAX_PERSISTED_QUEUE_SIZE) {
            windowStart = 0
            windowEnd = curQueue.size
        } else {
            val preferredBack = 30
            var start = (idx - preferredBack).coerceAtLeast(0)
            var end = (start + MAX_PERSISTED_QUEUE_SIZE).coerceAtMost(curQueue.size)
            if (end - start < MAX_PERSISTED_QUEUE_SIZE) {
                start = (end - MAX_PERSISTED_QUEUE_SIZE).coerceAtLeast(0)
            }
            windowStart = start
            windowEnd = end
        }
        val sliced = curQueue.subList(windowStart, windowEnd).toList()
        val slicedIdx = (idx - windowStart).coerceIn(0, sliced.lastIndex)

        return PlaybackSessionSnapshot(
            queue = sliced,
            currentIndex = slicedIdx,
            currentTrackId = activeTrack.id,
            positionMs = livePos,
            durationMs = liveDur,
            modeLabel = state.modeLabel.ifBlank { "Моя волна" },
            isWaveMode = isWaveMode,
            isShuffle = state.isShuffle,
            repeatMode = state.repeatMode,
            waveSettings = currentWaveSettings,
        )
    }

    private fun writeSessionSnapshotToDisk(snapshot: PlaybackSessionSnapshot) {
        synchronized(sessionFileLock) {
            runCatching {
                val queueArr = JSONArray()
                for (t in snapshot.queue) {
                    queueArr.put(
                        JSONObject().apply {
                            put("id", t.id)
                            put("uri", t.contentUri.toString())
                            put("artist", t.artist)
                            put("title", t.title)
                            put("album", t.album)
                            put("genre", t.genre)
                            put("durationMs", t.durationMs)
                            put("albumId", t.albumId)
                            put("displayName", t.displayName)
                            if (t.folderPath.isNotBlank()) put("folderPath", t.folderPath)
                        }
                    )
                }
                val root = JSONObject().apply {
                    put("version", SESSION_SCHEMA_VERSION)
                    put("savedAtMs", System.currentTimeMillis())
                    put("currentIndex", snapshot.currentIndex)
                    put("currentTrackId", snapshot.currentTrackId)
                    put("positionMs", snapshot.positionMs)
                    put("durationMs", snapshot.durationMs)
                    put("modeLabel", snapshot.modeLabel)
                    put("isWaveMode", snapshot.isWaveMode)
                    put("isShuffle", snapshot.isShuffle)
                    put("repeatMode", snapshot.repeatMode.name)
                    put("waveCharacter", snapshot.waveSettings.character.name)
                    put("waveMood", snapshot.waveSettings.mood.name)
                    put("waveLang", snapshot.waveSettings.languageFilter.orEmpty())
                    put("waveGenre", snapshot.waveSettings.genreFilter.orEmpty())
                    put("queue", queueArr)
                }
                val payload = root.toString()
                val target = File(context.filesDir, SESSION_FILE_NAME)
                val tmp = File(context.filesDir, "$SESSION_FILE_NAME.tmp")
                tmp.writeText(payload, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(payload, Charsets.UTF_8)
                    tmp.delete()
                }
                lastSavedSessionPosMs = snapshot.positionMs
                lastSavedSessionTrackId = snapshot.currentTrackId
                lastPeriodicSessionSaveAtMs = SystemClock.elapsedRealtime()
            }
        }
    }

    private fun readSessionSnapshotFromDisk(): PlaybackSessionSnapshot? {
        return synchronized(sessionFileLock) {
            val file = File(context.filesDir, SESSION_FILE_NAME)
            if (!file.exists() || !file.isFile || file.length() <= 2L) return@synchronized null
            runCatching {
                val root = JSONObject(file.readText(Charsets.UTF_8))
                val arr = root.optJSONArray("queue") ?: return@runCatching null
                val parsed = ArrayList<LocalTrack>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val uriStr = obj.optString("uri").trim()
                    if (id.isEmpty() || uriStr.isEmpty()) continue
                    val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
                    if (uri.scheme == "file") {
                        val path = uri.path
                        if (path.isNullOrBlank() || !File(path).exists()) continue
                    }
                    parsed += LocalTrack(
                        id = id,
                        contentUri = uri,
                        artist = obj.optString("artist", ""),
                        title = LocalTrack.cleanTrackTitle(obj.optString("title", "Без названия")).ifBlank { "Без названия" },
                        album = obj.optString("album", ""),
                        genre = obj.optString("genre", ""),
                        durationMs = obj.optLong("durationMs", 0L),
                        albumId = obj.optLong("albumId", 0L),
                        displayName = obj.optString("displayName", ""),
                        folderPath = obj.optString("folderPath", ""),
                    )
                }
                if (parsed.isEmpty()) return@runCatching null

                val savedTrackId = root.optString("currentTrackId").trim()
                val rawIdx = root.optInt("currentIndex", 0)
                val byIdIdx = if (savedTrackId.isNotEmpty()) parsed.indexOfFirst { it.id == savedTrackId } else -1
                val safeIdx = if (byIdIdx >= 0) byIdIdx else rawIdx.coerceIn(0, parsed.lastIndex)

                val repeatName = root.optString("repeatMode", RepeatMode.OFF.name)
                val repeatMode = runCatching { RepeatMode.valueOf(repeatName) }.getOrDefault(RepeatMode.OFF)

                val charName = root.optString("waveCharacter", currentWaveSettings.character.name)
                val moodName = root.optString("waveMood", currentWaveSettings.mood.name)
                val waveLang = root.optString("waveLang", "").takeIf { it.isNotBlank() }
                val waveGenre = root.optString("waveGenre", "").takeIf { it.isNotBlank() }
                val waveSettings = WaveSettings(
                    character = runCatching { WaveCharacter.valueOf(charName) }.getOrDefault(WaveCharacter.ALL),
                    mood = runCatching { WaveMood.valueOf(moodName) }.getOrDefault(WaveMood.ANY),
                    languageFilter = waveLang,
                    genreFilter = waveGenre,
                )

                val activeTrack = parsed[safeIdx]
                val durationMs = maxOf(root.optLong("durationMs", 0L), activeTrack.durationMs, 0L)
                var positionMs = root.optLong("positionMs", 0L).coerceAtLeast(0L)
                if (byIdIdx < 0 && savedTrackId.isNotEmpty()) {
                    positionMs = 0L
                } else if (durationMs > 0L && positionMs >= durationMs - 2_000L) {
                    positionMs = 0L
                }

                PlaybackSessionSnapshot(
                    queue = parsed,
                    currentIndex = safeIdx,
                    currentTrackId = activeTrack.id,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    modeLabel = root.optString("modeLabel", "Моя волна").ifBlank { "Моя волна" },
                    isWaveMode = root.optBoolean("isWaveMode", false),
                    isShuffle = root.optBoolean("isShuffle", false),
                    repeatMode = repeatMode,
                    waveSettings = waveSettings,
                )
            }.getOrNull()
        }
    }

    private fun scheduleSessionSave(immediate: Boolean = false, overridePositionMs: Long? = null) {
        if (queue.isEmpty() || currentTrack() == null) return
        val snapshot = captureSessionSnapshot(overridePositionMs) ?: return
        sessionSaveJob?.cancel()
        sessionSaveJob = scope.launch(Dispatchers.IO) {
            if (!immediate) delay(350L)
            writeSessionSnapshotToDisk(snapshot)
        }
    }

    fun saveSessionNow(synchronous: Boolean = false, overridePositionMs: Long? = null) {
        val snapshot = captureSessionSnapshot(overridePositionMs) ?: return
        sessionSaveJob?.cancel()
        if (synchronous) {
            writeSessionSnapshotToDisk(snapshot)
        } else {
            sessionSaveJob = scope.launch(Dispatchers.IO) {
                writeSessionSnapshotToDisk(snapshot)
            }
        }
    }

    fun runAfterSessionRestore(action: () -> Unit) {
        val job = sessionRestoreJob
        if (currentTrack() != null || job == null || job.isCompleted) {
            action()
            return
        }
        scope.launch {
            runCatching { job.join() }
            action()
        }
    }

    private fun restoreLastSessionAtStartup() {
        sessionRestoreJob = scope.launch(Dispatchers.IO) {
            val saved = readSessionSnapshotFromDisk() ?: return@launch
            val libraryById = scanner.allTracks().associateBy { it.id }
            val resolvedQueue = if (libraryById.isNotEmpty()) {
                saved.queue.map { t -> libraryById[t.id] ?: t }
            } else {
                saved.queue
            }
            val safeIdx = saved.currentIndex.coerceIn(0, resolvedQueue.lastIndex)
            val track = resolvedQueue[safeIdx]
            val durationMs = maxOf(saved.durationMs, track.durationMs, 0L)
            val positionMs = if (durationMs > 0L && saved.positionMs >= durationMs - 2_000L) {
                0L
            } else {
                saved.positionMs.coerceAtLeast(0L)
            }

            val applied = withContext(Dispatchers.Main) {
                if (sessionRestoreSuperseded || queue.isNotEmpty() || _uiState.value.currentTrack != null) {
                    return@withContext false
                }
                queue = resolvedQueue
                originalQueue = resolvedQueue
                currentIndex = safeIdx
                isWaveMode = saved.isWaveMode
                currentWaveSettings = saved.waveSettings
                pendingResumePositionMs = positionMs
                hasRestoredUnplayedSession = true
                lastSavedSessionPosMs = positionMs
                lastSavedSessionTrackId = track.id
                waveEngine.coordinator.registerQueueTracks(resolvedQueue)

                val initialLiked = track.id in _uiState.value.likedTrackIds ||
                    isTrackInLikedEntries(track, _uiState.value.likedEntries)
                _uiState.update {
                    it.copy(
                        currentTrack = track,
                        coverArt = null,
                        currentLyrics = emptyList(),
                        isPlaying = false,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        isCurrentLiked = initialLiked,
                        modeLabel = saved.modeLabel,
                        waveSettings = saved.waveSettings,
                        queue = resolvedQueue,
                        currentIndex = safeIdx,
                        isShuffle = saved.isShuffle,
                        repeatMode = saved.repeatMode,
                    )
                }
                onLikeStateChanged?.invoke(initialLiked)
                loadRestoredTrackVisuals(track)
                true
            }
            if (!applied) return@launch
        }
    }

    private fun loadRestoredTrackVisuals(track: LocalTrack) {
        val startLikeSeq = likeMutationSeq
        trackMetaJob?.cancel()
        trackMetaJob = scope.launch(Dispatchers.IO) {
            val likedInDb = runCatching {
                memoryDb.isLiked(track.artist, track.title, track.id) ||
                    memoryDb.isLiked(track.title, track.artist, track.id)
            }.getOrDefault(false)
            val cover = runCatching { scanner.loadCoverArt(track) }.getOrNull()?.takeIf { !it.isRecycled }
            withContext(Dispatchers.Main) {
                if (!hasRestoredUnplayedSession || currentTrack()?.id != track.id) return@withContext
                val safeCover = cover?.takeIf { !it.isRecycled }
                val keepLikeState = likeMutationSeq != startLikeSeq
                val likedNow = if (keepLikeState) {
                    _uiState.value.isCurrentLiked
                } else {
                    _uiState.value.isCurrentLiked || likedInDb
                }
                _uiState.update {
                    it.copy(
                        coverArt = safeCover,
                        isCurrentLiked = likedNow,
                        likedTrackIds = if (!keepLikeState && likedNow) it.likedTrackIds + track.id else it.likedTrackIds,
                    )
                }
                onLikeStateChanged?.invoke(likedNow)
            }

            val lyrics = runCatching {
                LyricsExtractor.extract(
                    context = context,
                    uri = track.contentUri,
                    trackId = track.id,
                    displayName = track.displayName,
                    sidecarUri = scanner.findSidecarLrcUri(track),
                )
            }.getOrDefault(emptyList())
            if (lyrics.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    if (hasRestoredUnplayedSession && currentTrack()?.id == track.id) {
                        _uiState.update { it.copy(currentLyrics = lyrics) }
                    }
                }
            }
        }
    }

    private suspend fun reconcileRestoredSessionWithLibrary(liveTracks: List<LocalTrack>) {
        if (!hasRestoredUnplayedSession || _uiState.value.isPlaying || liveTracks.isEmpty()) return
        val curQueue = queue
        if (curQueue.isEmpty()) return

        val byId = liveTracks.associateBy { it.id }
        val hasLiveSaf = liveTracks.any { it.id.startsWith("saf_") }
        val keepMissingSaf = scanner.hasCustomFolders() && !hasLiveSaf

        val prevTrackId = currentTrack()?.id
        val reconciled = ArrayList<LocalTrack>(curQueue.size)
        for (t in curQueue) {
            val fresh = byId[t.id]
            when {
                fresh != null -> reconciled += fresh
                t.id.startsWith("ya_") -> {
                    val fileOk = t.contentUri.scheme != "file" ||
                        t.contentUri.path?.let { File(it).exists() } == true
                    if (fileOk) reconciled += t
                }
                t.id.startsWith("saf_") && keepMissingSaf -> reconciled += t
                t.contentUri.scheme == "file" -> {
                    if (t.contentUri.path?.let { File(it).exists() } == true) reconciled += t
                }
            }
        }

        val shouldClearFile = withContext(Dispatchers.Main) {
            if (!hasRestoredUnplayedSession || _uiState.value.isPlaying) return@withContext false
            if (reconciled.isEmpty()) {
                queue = emptyList()
                originalQueue = emptyList()
                currentIndex = -1
                pendingResumePositionMs = 0L
                hasRestoredUnplayedSession = false
                _uiState.update {
                    it.copy(
                        currentTrack = null,
                        coverArt = null,
                        currentLyrics = emptyList(),
                        positionMs = 0L,
                        durationMs = 0L,
                        queue = emptyList(),
                        currentIndex = -1,
                        isCurrentLiked = false,
                    )
                }
                return@withContext true
            }

            val keptActiveIdx = if (!prevTrackId.isNullOrBlank()) {
                reconciled.indexOfFirst { it.id == prevTrackId }
            } else {
                -1
            }
            val newIdx = if (keptActiveIdx >= 0) keptActiveIdx else currentIndex.coerceIn(0, reconciled.lastIndex)
            val newTrack = reconciled[newIdx]
            val activeChanged = newTrack.id != prevTrackId
            if (activeChanged) {
                pendingResumePositionMs = 0L
            }
            val newDur = if (activeChanged) {
                newTrack.durationMs
            } else {
                maxOf(_uiState.value.durationMs, newTrack.durationMs, 0L)
            }
            val newPos = if (activeChanged) 0L else _uiState.value.positionMs

            queue = reconciled
            originalQueue = reconciled
            currentIndex = newIdx
            waveEngine.coordinator.registerQueueTracks(reconciled)
            _uiState.update {
                it.copy(
                    currentTrack = newTrack,
                    coverArt = if (activeChanged) null else it.coverArt,
                    currentLyrics = if (activeChanged) emptyList() else it.currentLyrics,
                    durationMs = newDur,
                    positionMs = newPos,
                    queue = reconciled,
                    currentIndex = newIdx,
                )
            }
            if (activeChanged) {
                loadRestoredTrackVisuals(newTrack)
                scheduleSessionSave(immediate = true)
            } else if (reconciled.size != curQueue.size) {
                scheduleSessionSave()
            }
            false
        }

        if (shouldClearFile) {
            synchronized(sessionFileLock) {
                runCatching { File(context.filesDir, SESSION_FILE_NAME).delete() }
            }
        }
    }

    fun refreshBlacklistCache() {
        scope.launch(Dispatchers.IO) {
            cachedBlacklistedTrackIds = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
            cachedBlacklistedArtists = runCatching { memoryDb.getBlacklistedArtists() }.getOrDefault(emptySet())
        }
    }

    fun initLikedAtStartup() {
        scope.launch(Dispatchers.IO) {
            val startLikeSeq = likeMutationSeq
            runCatching { memoryDb.seedInitialLikesIfNeeded() }
            cachedBlacklistedTrackIds = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
            cachedBlacklistedArtists = runCatching { memoryDb.getBlacklistedArtists() }.getOrDefault(emptySet())
            val preloaded = preloadSnapshotIfNeeded()
            val updated = loadCombinedLikedEntries()
            val pool = preloaded.ifEmpty { scanner.allTracks() }.ifEmpty { _uiState.value.allTracks }
            val matchedIds = computeMatchedLikedIds(pool, updated)
            val loadedPlaylists = runCatching { memoryDb.getPlaylists() }.getOrDefault(emptyList())
            val loadedPlaylistMap = runCatching { memoryDb.getAllPlaylistTracksMap() }.getOrDefault(emptyMap())
            val stats = buildListeningStatsSnapshot(pool, totalLikesOverride = updated.size)
            val history = runCatching { memoryDb.getRecentPlayHistory(80) }.getOrDefault(emptyList())
            val mixes = buildSmartMixes(pool, matchedIds, updated)
            withContext(Dispatchers.Main) {
                val cur = currentTrack()
                val applyLikes = likeMutationSeq == startLikeSeq
                val curLiked = if (applyLikes) {
                    cur != null && (cur.id in matchedIds || isTrackInLikedEntries(cur, updated))
                } else {
                    _uiState.value.isCurrentLiked
                }
                _uiState.update {
                    it.copy(
                        libraryCount = if (it.allTracks.isEmpty() && pool.isNotEmpty()) pool.size else it.libraryCount,
                        allTracks = if (it.allTracks.isEmpty() && pool.isNotEmpty()) pool else it.allTracks,
                        likedEntries = if (applyLikes) updated else it.likedEntries,
                        likedTrackIds = if (applyLikes) {
                            if (curLiked && cur != null) matchedIds + cur.id else matchedIds
                        } else {
                            it.likedTrackIds
                        },
                        isCurrentLiked = curLiked,
                        playlists = loadedPlaylists,
                        playlistTracksMap = loadedPlaylistMap,
                        listeningStats = stats,
                        recentHistory = history,
                        smartMixes = mixes,
                    )
                }
                if (applyLikes) onLikeStateChanged?.invoke(curLiked)
            }
        }
    }

    private suspend fun preloadSnapshotIfNeeded(): List<LocalTrack> {
        val current = scanner.allTracks()
        if (current.isNotEmpty()) {
            if (_uiState.value.allTracks.isEmpty()) {
                withContext(Dispatchers.Main) {
                    _uiState.update { state ->
                        if (state.allTracks.isEmpty()) {
                            state.copy(libraryCount = current.size, allTracks = current)
                        } else {
                            state
                        }
                    }
                }
            }
            return current
        }

        val cached = runCatching { scanner.loadCachedSnapshot() }.getOrDefault(emptyList())
        if (cached.isNotEmpty()) {
            val entries = loadCombinedLikedEntries()
            val matchedLikedIds = computeMatchedLikedIds(cached, entries)
            withContext(Dispatchers.Main) {
                _uiState.update { state ->
                    if (state.allTracks.isEmpty()) {
                        state.copy(
                            libraryCount = cached.size,
                            allTracks = cached,
                            likedTrackIds = state.likedTrackIds + matchedLikedIds,
                            likedEntries = if (state.likedEntries.isEmpty()) entries else state.likedEntries,
                        )
                    } else {
                        state
                    }
                }
            }
        }
        return cached
    }

    private fun loadCombinedLikedEntries(): List<MusicMemoryDb.LikedSeedEntry> {
        runCatching { memoryDb.seedInitialLikesIfNeeded() }
        val dbEntries = runCatching { memoryDb.getLikedEntries() }.getOrDefault(emptyList())
        val sourceList = if (dbEntries.isNotEmpty() || memoryDb.isInitialLikesSeeded()) {
            dbEntries
        } else {
            runCatching { memoryDb.loadBundledLikedEntries() }.getOrDefault(emptyList())
        }

        val result = ArrayList<MusicMemoryDb.LikedSeedEntry>(sourceList.size)
        val seenKeys = HashSet<String>(sourceList.size * 2)
        for (item in sourceList) {
            val dedupeKey = MusicMemoryDb.likeKey(item.trackId, item.artist, item.title)
            if (dedupeKey.isNotBlank() && seenKeys.add(dedupeKey)) {
                result += item
            }
        }
        return result
    }

    private fun entryMatchesTrack(entry: MusicMemoryDb.LikedSeedEntry, track: LocalTrack): Boolean {
        val eId = entry.trackId.trim()
        if (eId.isNotBlank()) {
            val cleanTrackId = track.id.trim()
            if (cleanTrackId == eId ||
                cleanTrackId == "ya_$eId" ||
                "ya_$cleanTrackId" == eId
            ) {
                return true
            }
        }
        val directKey = MusicMemoryDb.likeKey(track.id, track.artist, track.title)
        val swappedKey = MusicMemoryDb.trackKey(track.title, track.artist)
        val eKey = MusicMemoryDb.likeKey(entry.trackId, entry.artist, entry.title)
        if (eKey.isNotBlank() && (eKey == directKey || (swappedKey.isNotBlank() && eKey == swappedKey))) {
            return true
        }
        val titleOnlyKey = MusicMemoryDb.trackKey("", track.title)
        if (titleOnlyKey.isNotBlank() && MusicMemoryDb.trackKey("", entry.title) == titleOnlyKey && entry.artist.isNotBlank()) {
            val normArtist = entry.artist.lowercase().replace('ё', 'е').trim()
            val trackFull = "${track.artist} ${track.title}".lowercase().replace('ё', 'е')
            if (normArtist.length >= 3 && trackFull.contains(normArtist)) {
                return true
            }
        }
        return false
    }

    private fun applyOptimisticLikedEntries(
        current: List<MusicMemoryDb.LikedSeedEntry>,
        track: LocalTrack,
        liked: Boolean,
    ): List<MusicMemoryDb.LikedSeedEntry> {
        val filtered = current.filterNot { entryMatchesTrack(it, track) }
        if (!liked) return filtered
        val newEntry = MusicMemoryDb.LikedSeedEntry(
            artist = track.artist.trim(),
            title = track.title.trim().ifBlank { track.displayName.ifBlank { "Без названия" } },
            trackId = track.id,
            ts = System.currentTimeMillis(),
            source = if (track.id.startsWith("ya_")) "yandex" else "db",
        )
        return buildList(filtered.size + 1) {
            add(newEntry)
            addAll(filtered)
        }
    }

    private fun isTrackInLikedEntries(
        track: LocalTrack,
        entries: List<MusicMemoryDb.LikedSeedEntry>,
    ): Boolean = entries.any { entryMatchesTrack(it, track) }

    private fun computeMatchedLikedIds(
        pool: List<LocalTrack>,
        entries: List<MusicMemoryDb.LikedSeedEntry>,
    ): Set<String> {
        if (pool.isEmpty()) return emptySet()
        val likedIds = runCatching { memoryDb.getLikedTrackIds() }.getOrDefault(emptySet())
        val likedKeys = runCatching { memoryDb.getLikedTrackKeys() }.getOrDefault(emptySet()).toMutableSet()
        val entryIds = HashSet<String>(entries.size * 2)
        val artistsByTitleKey = HashMap<String, MutableList<String>>(entries.size)

        for (e in entries) {
            val k = MusicMemoryDb.likeKey(e.trackId, e.artist, e.title)
            if (k.isNotBlank()) likedKeys += k
            if (e.trackId.isNotBlank()) {
                entryIds += e.trackId
                entryIds += "ya_${e.trackId}"
                if (e.trackId.startsWith("ya_")) {
                    entryIds += e.trackId.removePrefix("ya_")
                }
            }
            val tKey = MusicMemoryDb.trackKey("", e.title)
            val normArtist = e.artist.lowercase().replace('ё', 'е').trim()
            if (tKey.isNotBlank() && normArtist.length >= 3) {
                artistsByTitleKey.getOrPut(tKey) { mutableListOf() }.add(normArtist)
            }
        }

        val matched = HashSet<String>()
        for (track in pool) {
            if (
                track.id in likedIds ||
                "ya_${track.id}" in likedIds ||
                (track.id.startsWith("ya_") && track.id.removePrefix("ya_") in likedIds)
            ) {
                matched += track.id
                continue
            }
            val directKey = MusicMemoryDb.likeKey(track.id, track.artist, track.title)
            if (directKey.isNotBlank() && directKey in likedKeys) {
                matched += track.id
                continue
            }
            val swappedKey = MusicMemoryDb.trackKey(track.title, track.artist)
            if (swappedKey.isNotBlank() && swappedKey in likedKeys) {
                matched += track.id
                continue
            }
            val titleOnlyKey = MusicMemoryDb.trackKey("", track.title)
            val candidateArtists = if (titleOnlyKey.isNotBlank()) artistsByTitleKey[titleOnlyKey] else null
            if (!candidateArtists.isNullOrEmpty()) {
                val trackFull = "${track.artist} ${track.title}".lowercase().replace('ё', 'е')
                if (candidateArtists.any { trackFull.contains(it) }) {
                    matched += track.id
                }
            }
        }
        return matched
    }

    private fun ensurePlaybackServiceStarted() {
        val intent = Intent(context, MaksPlaybackService::class.java)
        try {
            // MediaSessionService сам переводит себя в foreground при старте воспроизведения;
            // принудительный startForegroundService до начала play() роняет Android 12-15 с ForegroundServiceDidNotStartInTimeException.
            context.startService(intent)
        } catch (_: IllegalStateException) {
            // При запуске из фона (например, нажатие Play на виджете при закрытом приложении)
            // Android 12–15 разрешает startForegroundService по временному исключению виджета.
            runCatching {
                intent.putExtra(MaksPlaybackService.EXTRA_START_FOREGROUND, true)
                ContextCompat.startForegroundService(context, intent)
            }
        } catch (_: Throwable) {
            // Игнорируем прочие системные ограничения запуска сервиса
        }
    }

    fun onAudioEnergySample(energy: Float) {
        if (_uiState.value.isPlaying) {
            musicEnergy.value = energy.coerceIn(0f, 1f)
        } else {
            musicEnergy.value = 0f
        }
    }

    fun onAudioBandsSample(bands: AudioBandEnergy) {
        if (_uiState.value.isPlaying) {
            audioBands.value = bands
        } else {
            audioBands.value = AudioBandEnergy.ZERO
        }
    }

    @OptIn(UnstableApi::class)
    fun bindPlayer(exoPlayer: ExoPlayer) {
        player = exoPlayer
        exoPlayer.addListener(playerListener)
        val sessionId = exoPlayer.audioSessionId
        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0) {
            equalizer.attachToAudioSession(sessionId)
        }
        onStereoBalanceChanged?.invoke(equalizer.stereoBalance)
        onReplayGainChanged?.invoke(effectiveReplayGainDb())

        startProgressTicker()
        if (pendingPlayWhenBound && currentTrack() != null) {
            pendingPlayWhenBound = false
            val startPos = pendingResumePositionMs
            playCurrentIndex(useFadeIn = false, startPositionMs = startPos)
        }
    }

    fun unbindPlayer() {
        saveEqAndAudioSettings(synchronous = true)
        saveSessionNow(synchronous = true)
        progressJob?.cancel()
        trackMetaJob?.cancel()
        runCatching { player?.removeListener(playerListener) }
        equalizer.release()
        musicEnergy.value = 0f
        audioBands.value = AudioBandEnergy.ZERO
        player = null
    }

    private suspend fun ensureTracksLoaded(forceScan: Boolean = false): List<LocalTrack> {
        if (!forceScan) {
            val fromScanner = scanner.allTracks()
            if (fromScanner.isNotEmpty()) return fromScanner

            val fromState = _uiState.value.allTracks
            if (fromState.isNotEmpty()) return fromState

            val fromSnapshot = preloadSnapshotIfNeeded()
            if (fromSnapshot.isNotEmpty()) return fromSnapshot

            if (hasCompletedInitialScan) return emptyList()
        }

        val scanned = runCatching { scanner.scan() }.getOrElse { err ->
            if (err is CancellationException) throw err
            scanner.allTracks()
        }
        hasCompletedInitialScan = true
        if (scanned.isNotEmpty()) {
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        libraryCount = scanned.size,
                        allTracks = scanned,
                    )
                }
            }
        }
        return scanned
    }

    private fun launchBackgroundYandexSync(onSynced: (() -> Unit)? = null) {
        if (yandexSyncJob?.isActive == true) return
        yandexSyncJob = scope.launch(Dispatchers.IO) {
            val added = runCatching { syncYandexLikesToLocal() }.getOrDefault(0)
            if (added > 0 && onSynced != null) {
                withContext(Dispatchers.Main) { onSynced() }
            }
        }
    }

    suspend fun syncYandexLikesToLocal(): Int {
        if (!yandexClient.isConfigured() || yandexClient.isTemporarilyDown() || !yandexClient.isNetworkAllowed()) {
            return 0
        }
        val remoteLikes: List<YandexTrackMeta> = runCatching { yandexClient.fetchLikedTracks() }
            .getOrDefault(emptyList())
        if (remoteLikes.isEmpty()) return 0

        return withContext(Dispatchers.IO) {
            val existingKeys = runCatching { memoryDb.getLikedTrackKeys() }.getOrDefault(emptySet())
            val toInsert = ArrayList<Triple<String, String, String>>()
            val seenBatch = HashSet<String>()
            for (meta in remoteLikes) {
                val key = MusicMemoryDb.trackKey(meta.artist, meta.title)
                if (key.isNotBlank() && key !in existingKeys && seenBatch.add(key)) {
                    toInsert += Triple("ya_${meta.id}", meta.artist, meta.title)
                }
            }
            val added = if (toInsert.isNotEmpty()) {
                runCatching { memoryDb.addLikesBatch(toInsert) }.getOrDefault(0)
            } else {
                0
            }
            if (added > 0) {
                waveEngine.tasteMapEngine.invalidate()
            }
            added
        }
    }

    fun ensureLibraryLoadedOnResume() {
        val state = _uiState.value
        if (state.isScanning) return
        if (state.allTracks.isNotEmpty() && scanner.allTracks().isNotEmpty()) return
        val now = System.currentTimeMillis()
        if (now - lastResumeEnsureScanMs < 4_000L) return
        lastResumeEnsureScanMs = now
        scope.launch {
            runCatching { refreshLibrary(forceRescan = true) }
        }
    }

    suspend fun refreshLibrary(forceRescan: Boolean = false): Int {
        val jobToAwait: Job = synchronized(refreshLock) {
            val active = refreshJob
            if (active != null && active.isActive) {
                if (forceRescan) {
                    pendingRescan = true
                }
                active
            } else {
                pendingRescan = false
                val newJob = scope.launch(Dispatchers.IO) {
                    preloadSnapshotIfNeeded()
                    withContext(Dispatchers.Main) {
                        _uiState.update { it.copy(isScanning = true) }
                    }
                    try {
                        do {
                            pendingRescan = false
                            artworkBytesCache.evictAll()
                            runCatching { memoryDb.seedInitialLikesIfNeeded() }
                            cachedBlacklistedTrackIds = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
                            cachedBlacklistedArtists = runCatching { memoryDb.getBlacklistedArtists() }.getOrDefault(emptySet())
                            val overrides = loadAndSyncTrackOverrides()
                            val rawList = runCatching {
                                scanner.scan(
                                    onPartialResults = { partial ->
                                        if (partial.isNotEmpty()) {
                                            val patchedPartial = applyTrackMetadataOverrides(partial, overrides)
                                            scope.launch(Dispatchers.Main) {
                                                _uiState.update { state ->
                                                    if (state.allTracks.isEmpty() || patchedPartial.size >= state.allTracks.size) {
                                                        state.copy(
                                                            libraryCount = patchedPartial.size,
                                                            allTracks = patchedPartial,
                                                        )
                                                    } else {
                                                        state
                                                    }
                                                }
                                            }
                                        }
                                    },
                                )
                            }.getOrElse { err ->
                                if (err is CancellationException) throw err
                                scanner.allTracks()
                            }
                            val list = applyTrackMetadataOverrides(rawList, overrides)
                            if (overrides.isNotEmpty() && list !== rawList) {
                                scanner.replaceTracksSnapshot(list)
                            }
                            hasCompletedInitialScan = true
                            val startLikeSeq = likeMutationSeq
                            val entries = loadCombinedLikedEntries()
                            val matchedLikedIds = computeMatchedLikedIds(list, entries)
                            val refreshedStats = buildListeningStatsSnapshot(list, totalLikesOverride = entries.size)
                            val refreshedMixes = buildSmartMixes(list, matchedLikedIds, entries)
                            withContext(Dispatchers.Main) {
                                val applyLikes = likeMutationSeq == startLikeSeq
                                val cur = currentTrack()
                                val likedNow = if (applyLikes) {
                                    cur != null && (cur.id in matchedLikedIds || isTrackInLikedEntries(cur, entries))
                                } else {
                                    _uiState.value.isCurrentLiked
                                }
                                _uiState.update {
                                    it.copy(
                                        libraryCount = list.size,
                                        allTracks = list,
                                        likedTrackIds = if (applyLikes) {
                                            if (likedNow && cur != null) matchedLikedIds + cur.id else matchedLikedIds
                                        } else {
                                            it.likedTrackIds
                                        },
                                        likedEntries = if (applyLikes) entries else it.likedEntries,
                                        isCurrentLiked = likedNow,
                                        listeningStats = refreshedStats,
                                        smartMixes = refreshedMixes,
                                    )
                                }
                                if (applyLikes) onLikeStateChanged?.invoke(likedNow)
                            }
                            reconcileRestoredSessionWithLibrary(list)
                        } while (pendingRescan)

                        launchBackgroundYandexSync {
                            scope.launch(Dispatchers.IO) {
                                val startLikeSeq = likeMutationSeq
                                val updatedEntries = loadCombinedLikedEntries()
                                val currentList = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
                                val updatedMatched = computeMatchedLikedIds(currentList, updatedEntries)
                                withContext(Dispatchers.Main) {
                                    if (likeMutationSeq == startLikeSeq) {
                                        val cur = currentTrack()
                                        val curLiked = cur != null &&
                                            (cur.id in updatedMatched || isTrackInLikedEntries(cur, updatedEntries))
                                        _uiState.update {
                                            it.copy(
                                                likedEntries = updatedEntries,
                                                likedTrackIds = if (curLiked && cur != null) updatedMatched + cur.id else updatedMatched,
                                                isCurrentLiked = curLiked,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Фоновое дочитывание реальных тегов жанра (ID3v2/FLAC/MP4/Ogg) для треков без тега в MediaStore/SAF
                        genreEnrichJob?.cancel()
                        genreEnrichJob = scope.launch(Dispatchers.IO) {
                            runCatching {
                                scanner.enrichMissingGenres { updatedTracks ->
                                    scope.launch(Dispatchers.Main) {
                                        _uiState.update {
                                            it.copy(
                                                libraryCount = updatedTracks.size,
                                                allTracks = updatedTracks,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } finally {
                        withContext(NonCancellable + Dispatchers.Main) {
                            _uiState.update { it.copy(isScanning = false) }
                        }
                    }
                }
                refreshJob = newJob
                newJob
            }
        }
        jobToAwait.join()
        return _uiState.value.allTracks.size
    }

    suspend fun exportPreferencesJson(): String = withContext(Dispatchers.IO) {
        memoryDb.exportPreferencesJson()
    }

    suspend fun importPreferencesJson(rawJson: String): MusicMemoryDb.ImportResult {
        val result = withContext(Dispatchers.IO) {
            memoryDb.importPreferencesJson(rawJson)
        }
        waveEngine.tasteMapEngine.invalidate()
        refreshLibrary()
        refreshPlaylistsAndStatsAsync()
        return result
    }

    fun setCrossfadeSec(seconds: Float) {
        val clamped = seconds.coerceIn(0f, 3.0f)
        _uiState.update { it.copy(crossfadeSec = clamped) }
        saveEqAndAudioSettings(crossfadeOverride = clamped)
    }

    suspend fun findDuplicateGroups(): List<LocalLibraryScanner.DuplicateGroup> = withContext(Dispatchers.IO) {
        val pool = scanner.allTracks().ifEmpty {
            scanner.loadCachedSnapshot().ifEmpty { _uiState.value.allTracks }
        }
        scanner.findDuplicateGroups(pool)
    }

    fun hiddenTracksCount(): Int = scanner.hiddenTracksCount()

    suspend fun hideDuplicateTracks(trackIds: Collection<String>): Int {
        val clean = trackIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (clean.isEmpty()) return 0
        val count = withContext(Dispatchers.IO) {
            scanner.hideTracks(clean)
        }
        pruneRemovedTracksFromUi(clean)
        return count
    }

    suspend fun unhideAllTracks(): Int {
        val restored = withContext(Dispatchers.IO) {
            scanner.unhideAllTracks()
        }
        if (restored > 0) {
            refreshLibrary(forceRescan = true)
        }
        return restored
    }

    suspend fun deleteDuplicateTracks(targets: List<LocalTrack>): LocalLibraryScanner.DeleteTracksResult {
        val result = withContext(Dispatchers.IO) {
            scanner.deleteTrackFiles(targets)
        }
        if (result.deletedIds.isNotEmpty()) {
            pruneRemovedTracksFromUi(result.deletedIds.toSet())
        }
        return result
    }

    suspend fun finalizeDeletedTracks(trackIds: Collection<String>) {
        val clean = trackIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (clean.isEmpty()) return
        withContext(Dispatchers.IO) {
            scanner.removeTracksFromMemory(clean)
        }
        pruneRemovedTracksFromUi(clean)
    }

    private suspend fun pruneRemovedTracksFromUi(removedIds: Set<String>) {
        if (removedIds.isEmpty()) return
        val updatedLibrary = withContext(Dispatchers.IO) { scanner.allTracks() }
        val entries = _uiState.value.likedEntries
        val matchedIds = withContext(Dispatchers.IO) { computeMatchedLikedIds(updatedLibrary, entries) }
        withContext(Dispatchers.Main) {
            val active = currentTrack()
            if (queue.isNotEmpty()) {
                val filteredQueue = queue.filter { it.id !in removedIds || it.id == active?.id }
                val filteredOrig = originalQueue.filter { it.id !in removedIds || it.id == active?.id }
                queue = filteredQueue
                originalQueue = filteredOrig
                currentIndex = if (active != null) {
                    filteredQueue.indexOfFirst { it.id == active.id }.coerceAtLeast(-1)
                } else {
                    -1
                }
            }
            _uiState.update { state ->
                val cur = currentTrack()
                val curLiked = cur != null && (cur.id in matchedIds || isTrackInLikedEntries(cur, state.likedEntries))
                state.copy(
                    allTracks = updatedLibrary,
                    libraryCount = updatedLibrary.size,
                    likedTrackIds = if (curLiked && cur != null) matchedIds + cur.id else matchedIds,
                    isCurrentLiked = curLiked,
                    queue = queue,
                    currentIndex = currentIndex,
                )
            }
            scheduleSessionSave(immediate = true)
        }
    }

    val yandexClient = YandexMusicClient(context)
    private val yandexBridge = YandexQueueBridge(
        client = yandexClient,
        coordinator = waveEngine.coordinator,
        remoteScorer = { meta ->
            val pool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            waveEngine.scoreRemoteMeta(meta, pool)
        },
    )
    private var genreEnrichJob: Job? = null
    private var yandexSearchJob: Job? = null

    @Volatile
    private var isWaveMode: Boolean = false

    fun setYandexToken(token: String) = yandexClient.setToken(token)
    fun getYandexToken(): String = yandexClient.getToken()
    fun isYandexConfigured(): Boolean = yandexClient.isConfigured()
    fun isYandexSearchAvailable(): Boolean =
        yandexClient.isConfigured() && !yandexClient.isTemporarilyDown() && yandexClient.isNetworkAllowed()

    private fun triggerWavePrefetchIfNeeded() {
        if (!isWaveMode || currentWaveSettings.character == WaveCharacter.FAVORITES) return
        if (currentWaveSettings.character == WaveCharacter.FORGOTTEN && (queue.lastIndex - currentIndex) >= 2) {
            return
        }
        yandexBridge.ensureWavePrefetch(
            scope = scope,
            stationId = "user:onyourwave",
            languageFilter = currentWaveSettings.languageFilter,
            genreFilter = currentWaveSettings.genreFilter,
            settings = currentWaveSettings,
            currentQueue = { queue },
            currentIndex = { currentIndex },
            localTracksProvider = { scanner.allTracks().ifEmpty { _uiState.value.allTracks } },
            blacklistedIdsProvider = { runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet()) },
            onInsertNextTrack = { insertAt, track ->
                scope.launch(Dispatchers.Main) {
                    if (!isWaveMode) return@launch
                    val mutable = queue.toMutableList()
                    val safeIdx = insertAt.coerceIn(0, mutable.size)
                    if (mutable.any { it.id == track.id }) return@launch
                    mutable.add(safeIdx, track)
                    queue = mutable
                    waveEngine.coordinator.registerQueueTracks(queue)
                    _uiState.update { it.copy(queue = queue) }
                    scheduleSessionSave()
                }
            },
        )
    }

    private fun gentleAdjustQueueAfterSkip(skippedTrack: LocalTrack) {
        if (!isWaveMode || currentIndex < 0 || currentIndex >= queue.lastIndex) return
        val keepCount = (currentIndex + 1).coerceAtMost(queue.size)
        val upcoming = queue.drop(keepCount)
        if (upcoming.size <= 1) return

        // Мгновенно отодвигаем треки того же артиста в конец очереди без блокировки UI,
        // а полное переранжирование по карте вкуса выполняем в фоновом IO-потоке.
        val skippedArtist = skippedTrack.artist.trim().lowercase()
        if (skippedArtist.isNotEmpty()) {
            val playedAndCurrent = queue.take(keepCount)
            val mut = upcoming.toMutableList()
            val conflicting = mut.filter { it.artist.trim().lowercase() == skippedArtist }
            if (conflicting.isNotEmpty() && conflicting.size < mut.size) {
                mut.removeAll(conflicting)
                mut.addAll(conflicting)
                queue = playedAndCurrent + mut
                originalQueue = queue
                _uiState.update { it.copy(queue = queue) }
                scheduleSessionSave()
            }
        }

        scope.launch(Dispatchers.IO) {
            val allPool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val reranked = runCatching {
                waveEngine.rerankUpcomingQueue(
                    upcoming = upcoming,
                    allTracks = allPool,
                    settings = currentWaveSettings,
                )
            }.getOrNull() ?: return@launch

            withContext(Dispatchers.Main) {
                if (!isWaveMode || currentIndex + 1 > queue.size) return@withContext
                val currentHead = queue.take(currentIndex + 1)
                val headIds = currentHead.map { it.id }.toSet()
                val merged = currentHead + reranked.filterNot { it.id in headIds }
                if (merged.size == queue.size) {
                    queue = merged
                    originalQueue = merged
                    waveEngine.coordinator.registerQueueTracks(queue)
                    _uiState.update { it.copy(queue = queue) }
                    scheduleSessionSave()
                }
            }
        }
    }

    private fun gentleRerankAfterPositiveFeedback() {
        if (!isWaveMode || currentIndex < 0 || currentIndex >= queue.lastIndex) return
        // Оставляем следующий ближайший трек нетронутым (на случай если он уже предзагружен),
        // а весь остальной хвост очереди плавно переранжируем под новый якорь вкуса.
        val keepCount = (currentIndex + 2).coerceAtMost(queue.size)
        val head = queue.take(keepCount)
        val tailToRerank = queue.drop(keepCount)
        if (tailToRerank.size <= 2) return

        scope.launch(Dispatchers.IO) {
            val allPool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val rerankedTail = runCatching {
                waveEngine.rerankUpcomingQueue(
                    upcoming = tailToRerank,
                    allTracks = allPool,
                    settings = currentWaveSettings,
                )
            }.getOrNull() ?: return@launch

            withContext(Dispatchers.Main) {
                if (!isWaveMode || currentIndex + 2 > queue.size) return@withContext
                val currentHead = queue.take(keepCount)
                val headIds = currentHead.map { it.id }.toSet()
                val merged = currentHead + rerankedTail.filterNot { it.id in headIds }
                if (merged.size == queue.size) {
                    queue = merged
                    originalQueue = merged
                    _uiState.update { it.copy(queue = queue) }
                    scheduleSessionSave()
                }
            }
        }
    }

    private fun loadSavedWaveSettings(): WaveSettings = runCatching {
        val charName = wavePrefs.getString("wave_character", WaveCharacter.ALL.name).orEmpty()
        val moodName = wavePrefs.getString("wave_mood", WaveMood.ANY.name).orEmpty()
        val lang = wavePrefs.getString("wave_lang", null)?.takeIf { it.isNotBlank() }
        val genre = wavePrefs.getString("wave_genre", null)?.takeIf { it.isNotBlank() }
        val character = runCatching { WaveCharacter.valueOf(charName) }.getOrDefault(WaveCharacter.ALL)
        val mood = runCatching { WaveMood.valueOf(moodName) }.getOrDefault(WaveMood.ANY)
        WaveSettings(
            character = character,
            mood = mood,
            languageFilter = lang,
            genreFilter = genre,
        )
    }.getOrDefault(WaveSettings())

    private fun saveWaveSettings(settings: WaveSettings) {
        runCatching {
            wavePrefs.edit()
                .putString("wave_character", settings.character.name)
                .putString("wave_mood", settings.mood.name)
                .putString("wave_lang", settings.languageFilter.orEmpty())
                .putString("wave_genre", settings.genreFilter.orEmpty())
                .apply()
        }
    }

    fun playWave(languageFilter: String? = null): Boolean {
        val nextSettings = if (languageFilter != null) {
            currentWaveSettings.copy(languageFilter = languageFilter)
        } else {
            currentWaveSettings
        }
        return playWave(nextSettings)
    }

    fun playWave(settings: WaveSettings, useFadeIn: Boolean = false): Boolean {
        val cachedPool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }

        val canUseYandexWave = settings.character != WaveCharacter.FAVORITES &&
            yandexClient.isConfigured() &&
            !yandexClient.isTemporarilyDown()

        // Сверхбыстрая проверка (0.1 мс в памяти без SQLite), чтобы голосовой роутер сразу знал, есть ли треки
        val hasLocalCandidate = cachedPool.isNotEmpty() && waveEngine.hasAnyLocalMatchFast(
            allTracks = cachedPool,
            settings = settings,
            cachedBlacklistedTracks = cachedBlacklistedTrackIds,
            cachedBlacklistedArtists = cachedBlacklistedArtists,
        )
        if (cachedPool.isNotEmpty() && !hasLocalCandidate && !canUseYandexWave) {
            return false
        }
        if (cachedPool.isEmpty() && hasCompletedInitialScan && !canUseYandexWave) {
            return false
        }

        // Мгновенно обновляем состояние UI на главном потоке (< 1 мс), чтобы анимации и 3D-колесо не зависали ни на кадр
        similarQueueSessionSeq++
        waveEngine.resetSessionFeedback()
        waveEngine.coordinator.startNewWave(settings)
        currentWaveSettings = settings
        saveWaveSettings(settings)
        isWaveMode = true
        playbackSource = PlaybackSource.WHEEL_WAVE
        librarySeedTrack = null
        yandexBridge.resetWaveSession()
        _uiState.update {
            it.copy(
                waveSettings = settings,
                modeLabel = settings.displayLabel(),
            )
        }

        // Вся работа с БД и рекомендательным движком выполняется строго в фоновом потоке Dispatchers.IO:
        // Шаг 1 (~3-10 мс): быстрый старт из 3 треков -> мгновенный запуск ExoPlayer.
        // Шаг 2: фоновая сборка полного умного хвоста из 30 треков по карте вкуса и подклейка в очередь.
        waveBuildJob?.cancel()
        waveBuildJob = scope.launch(Dispatchers.IO) {
            if (settings.character == WaveCharacter.FAVORITES) {
                runCatching { memoryDb.seedInitialLikesIfNeeded() }
                launchBackgroundYandexSync()
            }
            val pool = if (cachedPool.isNotEmpty()) cachedPool else ensureTracksLoaded()

            val quickList = if (pool.isNotEmpty()) {
                runCatching {
                    waveEngine.buildQuickStartQueue(
                        allTracks = pool,
                        settings = settings,
                        initialCount = 3,
                        cachedBlacklistedTracks = cachedBlacklistedTrackIds,
                        cachedBlacklistedArtists = cachedBlacklistedArtists,
                    )
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            if (quickList.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    if (!isWaveMode || currentWaveSettings != settings) return@withContext
                    startQueue(quickList, settings.displayLabel(), useFadeIn = useFadeIn)
                    waveEngine.coordinator.registerQueueTracks(queue)
                }
            }

            val seedIds = quickList.map { it.id }.toSet()
            val tail = if (pool.isNotEmpty()) {
                runCatching {
                    waveEngine.buildWaveQueue(
                        allTracks = pool,
                        settings = settings,
                        size = (30 - quickList.size).coerceAtLeast(10),
                        excludeTrackIds = seedIds,
                        cachedBlacklistedTracks = cachedBlacklistedTrackIds,
                        cachedBlacklistedArtists = cachedBlacklistedArtists,
                    )
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            // Если локальная библиотека не дала треков под заданный жанр/язык, пробуем загрузить первый трек с Яндекса
            var yandexStarter: LocalTrack? = null
            if (quickList.isEmpty() && tail.isEmpty() && canUseYandexWave) {
                val blacklisted = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(cachedBlacklistedTrackIds)
                yandexStarter = runCatching {
                    yandexBridge.fetchNextWaveTrack(
                        defaultStationId = "user:onyourwave",
                        languageFilter = settings.languageFilter,
                        genreFilter = settings.genreFilter,
                        settings = settings,
                        localTracks = pool,
                        blacklistedIds = blacklisted,
                    )
                }.getOrNull()
            }

            withContext(Dispatchers.Main) {
                if (!isWaveMode || currentWaveSettings != settings) return@withContext
                if (quickList.isEmpty()) {
                    val hasStrictFilter = settings.character != WaveCharacter.ALL ||
                        settings.mood != WaveMood.ANY ||
                        settings.languageFilter != null ||
                        !settings.genreFilter.isNullOrBlank()
                    val full = when {
                        tail.isNotEmpty() -> tail
                        yandexStarter != null -> listOf(yandexStarter)
                        pool.isNotEmpty() && !hasStrictFilter -> pool.shuffled().take(30)
                        else -> emptyList()
                    }
                    if (full.isNotEmpty()) {
                        startQueue(full, settings.displayLabel(), useFadeIn = useFadeIn)
                        waveEngine.coordinator.registerQueueTracks(queue)
                        triggerWavePrefetchIfNeeded()
                    }
                } else if (tail.isNotEmpty()) {
                    val existingIds = queue.map { it.id }.toSet()
                    val merged = queue + tail.filterNot { it.id in existingIds }
                    queue = merged
                    originalQueue = merged
                    waveEngine.coordinator.registerQueueTracks(queue)
                    _uiState.update { it.copy(queue = queue) }
                    scheduleSessionSave()
                    triggerWavePrefetchIfNeeded()
                }
            }
        }

        return true
    }

    fun playArtist(artist: String): Boolean {
        val cached = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
        if (cached.isNotEmpty()) {
            val list = scanner.findByArtist(artist, cachedBlacklistedTrackIds)
            if (list.isEmpty()) return false
            yandexSearchJob?.cancel()
            isWaveMode = false
            yandexBridge.resetWaveSession()
            if (list.size < 8 && cached.size > list.size) {
                enqueueWithSimilarTracks(
                    exactMatches = list,
                    pool = cached,
                    modeLabel = artist,
                    language = null,
                    pinFirstTrack = false,
                )
            } else {
                similarQueueSessionSeq++
                startQueue(list, artist)
            }
            return true
        }
        if (hasCompletedInitialScan) return false
        scope.launch(Dispatchers.IO) {
            val pool = ensureTracksLoaded()
            if (pool.isEmpty()) return@launch
            val blacklisted = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
            cachedBlacklistedTrackIds = blacklisted
            val list = scanner.findByArtist(artist, blacklisted)
            if (list.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    isWaveMode = false
                    yandexBridge.resetWaveSession()
                    if (list.size < 8 && pool.size > list.size) {
                        enqueueWithSimilarTracks(
                            exactMatches = list,
                            pool = pool,
                            modeLabel = artist,
                            language = null,
                            pinFirstTrack = false,
                        )
                    } else {
                        similarQueueSessionSeq++
                        startQueue(list, artist)
                    }
                }
            }
        }
        return true
    }

    fun playGenre(genre: String, language: String? = null): Boolean {
        val cached = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
        if (cached.isEmpty()) return false
        val matched = scanner.findByGenre(genre, cachedBlacklistedTrackIds, language)
        if (matched.isEmpty()) return false
        val cleanGenre = genre.lowercase().removePrefix("genre:").trim()
        val effectiveLang = language ?: if (cleanGenre.startsWith("rus")) "russian" else null
        val genreWaveSettings = WaveSettings(
            character = WaveCharacter.ALL,
            mood = WaveMood.ANY,
            languageFilter = effectiveLang,
            genreFilter = cleanGenre,
        )
        similarQueueSessionSeq++
        isWaveMode = false
        yandexBridge.resetWaveSession()
        val label = "Жанр · ${com.maks.music.core.router.MusicRouter.genreDisplayLabel(genre, language).replaceFirstChar { it.uppercase() }}"

        waveBuildJob?.cancel()
        waveBuildJob = scope.launch(Dispatchers.IO) {
            val recommended = runCatching {
                waveEngine.buildWaveQueue(
                    allTracks = matched,
                    settings = genreWaveSettings,
                    size = matched.size.coerceIn(1, 40),
                    cachedBlacklistedTracks = cachedBlacklistedTrackIds,
                    cachedBlacklistedArtists = cachedBlacklistedArtists,
                )
            }.getOrDefault(emptyList()).ifEmpty { matched }
            withContext(Dispatchers.Main) {
                startQueue(recommended, label)
            }
        }
        return true
    }

    fun playMood(mood: String, language: String? = null): Boolean {
        val cached = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
        if (cached.isEmpty()) return false
        val lowMood = mood.lowercase()
        val resolvedWaveMood = when {
            lowMood.contains("бодр") || lowMood.contains("энерг") || lowMood.contains("весел") || lowMood.contains("energetic") -> WaveMood.ENERGETIC
            lowMood.contains("спокой") || lowMood.contains("груст") || lowMood.contains("расслаб") || lowMood.contains("calm") -> WaveMood.CALM
            lowMood.contains("тяж") || lowMood.contains("агресс") || lowMood.contains("heavy") -> WaveMood.HEAVY
            else -> WaveMood.ANY
        }
        val moodSettings = WaveSettings(
            character = WaveCharacter.ALL,
            mood = resolvedWaveMood,
            languageFilter = language,
        )
        val matched = scanner.findByMood(mood, cachedBlacklistedTrackIds, language)
        if (matched.isEmpty() && !waveEngine.hasAnyLocalMatchFast(cached, moodSettings, cachedBlacklistedTrackIds, cachedBlacklistedArtists)) {
            return false
        }
        similarQueueSessionSeq++
        isWaveMode = false
        yandexBridge.resetWaveSession()

        waveBuildJob?.cancel()
        waveBuildJob = scope.launch(Dispatchers.IO) {
            val candidatePool = matched.ifEmpty { cached }
            val recommended = runCatching {
                waveEngine.buildWaveQueue(
                    allTracks = candidatePool,
                    settings = moodSettings,
                    size = candidatePool.size.coerceIn(1, 40),
                    cachedBlacklistedTracks = cachedBlacklistedTrackIds,
                    cachedBlacklistedArtists = cachedBlacklistedArtists,
                )
            }.getOrDefault(emptyList()).ifEmpty { matched }
            if (recommended.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    startQueue(recommended, mood)
                }
            }
        }
        return true
    }

    fun playSearch(query: String, language: String? = null): LocalTrack? {
        val cached = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
        if (cached.isEmpty()) return null
        val list = scanner.searchLocal(query, cachedBlacklistedTrackIds, language)
        if (list.isEmpty()) return null
        yandexSearchJob?.cancel()
        isWaveMode = false
        yandexBridge.resetWaveSession()
        enqueueWithSimilarTracks(
            exactMatches = list,
            pool = cached,
            modeLabel = "Поиск · $query",
            language = language,
            pinFirstTrack = true,
        )
        return list.first()
    }

    suspend fun searchYandexCatalog(query: String, limit: Int = 15): List<YandexTrackMeta> {
        val clean = query.trim()
        if (clean.length < 2 || !isYandexSearchAvailable()) return emptyList()
        return runCatching { yandexBridge.searchTrackMetas(clean, limit = limit) }
            .getOrDefault(emptyList())
    }

    /**
     * Фолбэк-поиск и запуск трека из Яндекс Музыки, если в локальной медиатеке ничего не нашлось.
     * Первый найденный трек стартует сразу, остальные (до 3) подкачиваются в фон и ставятся следом.
     */
    fun playFromYandexSearchAsync(
        query: String,
        language: String? = null,
        isArtistQuery: Boolean = false,
        onResult: (LocalTrack?) -> Unit,
    ) {
        val clean = query.trim()
        if (clean.isEmpty() || !isYandexSearchAvailable()) {
            onResult(null)
            return
        }
        yandexSearchJob?.cancel()
        yandexSearchJob = scope.launch(Dispatchers.IO) {
            val localPool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val blacklisted = runCatching { memoryDb.getBlacklistedTrackIds() }
                .getOrDefault(cachedBlacklistedTrackIds)
            val rawMetas = runCatching {
                yandexBridge.searchTrackMetas(clean, limit = if (isArtistQuery) 12 else 8)
            }.getOrDefault(emptyList())
                .filter { "ya_${it.id}" !in blacklisted }

            if (rawMetas.isEmpty()) {
                withContext(Dispatchers.Main) { onResult(null) }
                return@launch
            }

            val orderedMetas = if (language != null) {
                val langMatched = rawMetas.filter { meta ->
                    val probe = "${meta.artist} ${meta.title}"
                    val hasCyr = probe.any { ch -> ch in '\u0410'..'\u044F' || ch == '\u0401' || ch == '\u0451' }
                    if (language == "russian") hasCyr else !hasCyr
                }
                langMatched.ifEmpty { rawMetas }
            } else {
                rawMetas
            }

            var firstTrack: LocalTrack? = null
            var firstIdx = -1
            for (i in orderedMetas.indices) {
                val resolved = runCatching {
                    yandexBridge.resolveMetaToTrack(orderedMetas[i], localPool)
                }.getOrNull()
                if (resolved != null && resolved.id !in blacklisted) {
                    firstTrack = resolved
                    firstIdx = i
                    break
                }
            }

            val started = firstTrack
            if (started == null) {
                withContext(Dispatchers.Main) { onResult(null) }
                return@launch
            }

            val label = if (isArtistQuery) "$clean · Яндекс" else "Яндекс · $clean"
            var activeSessionSeq = 0L
            withContext(Dispatchers.Main) {
                isWaveMode = false
                yandexBridge.resetWaveSession()
                if (localPool.isNotEmpty()) {
                    enqueueWithSimilarTracks(
                        exactMatches = listOf(started),
                        pool = localPool,
                        modeLabel = label,
                        language = language,
                        pinFirstTrack = true,
                    )
                    activeSessionSeq = similarQueueSessionSeq
                } else {
                    activeSessionSeq = ++similarQueueSessionSeq
                    startQueue(listOf(started), label, pinFirstTrack = true)
                }
                onResult(started)
            }

            // Фоново подгружаем ещё несколько релевантных треков (особенно полезно для поиска по артисту)
            val followCount = if (isArtistQuery) 4 else 2
            val followMetas = orderedMetas.drop(firstIdx + 1).take(followCount + 3)
            var inserted = 0
            for (meta in followMetas) {
                if (inserted >= followCount) break
                val extra = runCatching {
                    yandexBridge.resolveMetaToTrack(meta, localPool)
                }.getOrNull() ?: continue
                if (extra.id in blacklisted) continue
                withContext(Dispatchers.Main) {
                    if (isWaveMode || similarQueueSessionSeq != activeSessionSeq) return@withContext
                    val exists = queue.any {
                        it.id == extra.id ||
                            MusicMemoryDb.trackKey(it.artist, it.title) == MusicMemoryDb.trackKey(extra.artist, extra.title)
                    }
                    if (!exists) {
                        val insertAt = (currentIndex + 1 + inserted).coerceIn(0, queue.size)
                        val updated = queue.toMutableList().apply { add(insertAt, extra) }
                        queue = updated
                        originalQueue = originalQueue.toMutableList().apply {
                            add(insertAt.coerceIn(0, size), extra)
                        }
                        _uiState.update { it.copy(queue = queue) }
                        inserted++
                    }
                }
            }
        }
    }

    /**
     * Запускает конкретный трек, выбранный пользователем из результатов поиска Яндекс Музыки в Медиатеке.
     */
    fun playYandexSearchMeta(
        meta: YandexTrackMeta,
        siblingMetas: List<YandexTrackMeta> = emptyList(),
        queryLabel: String = "",
        onFinished: ((LocalTrack?) -> Unit)? = null,
    ) {
        if (!isYandexSearchAvailable()) {
            onFinished?.invoke(null)
            return
        }
        yandexSearchJob?.cancel()
        yandexSearchJob = scope.launch(Dispatchers.IO) {
            val localPool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val resolved = runCatching { yandexBridge.resolveMetaToTrack(meta, localPool) }.getOrNull()
            if (resolved == null) {
                withContext(Dispatchers.Main) { onFinished?.invoke(null) }
                return@launch
            }
            val label = if (queryLabel.isNotBlank()) "Яндекс · $queryLabel" else "Яндекс Музыка"
            var activeSessionSeq = 0L
            withContext(Dispatchers.Main) {
                isWaveMode = false
                yandexBridge.resetWaveSession()
                if (localPool.isNotEmpty()) {
                    enqueueWithSimilarTracks(
                        exactMatches = listOf(resolved),
                        pool = localPool,
                        modeLabel = label,
                        language = null,
                        pinFirstTrack = true,
                    )
                    activeSessionSeq = similarQueueSessionSeq
                } else {
                    activeSessionSeq = ++similarQueueSessionSeq
                    startQueue(listOf(resolved), label, pinFirstTrack = true)
                }
                onFinished?.invoke(resolved)
            }

            val nextMetas = siblingMetas.filter { it.id != meta.id }.take(3)
            var inserted = 0
            for (next in nextMetas) {
                val extra = runCatching { yandexBridge.resolveMetaToTrack(next, localPool) }.getOrNull() ?: continue
                withContext(Dispatchers.Main) {
                    if (isWaveMode || similarQueueSessionSeq != activeSessionSeq) return@withContext
                    val exists = queue.any {
                        it.id == extra.id ||
                            MusicMemoryDb.trackKey(it.artist, it.title) == MusicMemoryDb.trackKey(extra.artist, extra.title)
                    }
                    if (!exists) {
                        val insertAt = (currentIndex + 1 + inserted).coerceIn(0, queue.size)
                        queue = queue.toMutableList().apply { add(insertAt, extra) }
                        originalQueue = originalQueue.toMutableList().apply {
                            add(insertAt.coerceIn(0, size), extra)
                        }
                        _uiState.update { it.copy(queue = queue) }
                        inserted++
                    }
                }
            }
        }
    }

    private fun enqueueWithSimilarTracks(
        exactMatches: List<LocalTrack>,
        pool: List<LocalTrack>,
        modeLabel: String,
        language: String?,
        pinFirstTrack: Boolean,
    ) {
        val seed = exactMatches.first()
        val exactIds = exactMatches.map { it.id }.toSet()
        val quickSimilar = waveEngine.buildQuickSimilarTracks(
            seedTrack = seed,
            allTracks = pool,
            limit = 24,
            excludeTrackIds = exactIds,
            languageFilter = language,
            cachedBlacklistedTracks = cachedBlacklistedTrackIds,
            cachedBlacklistedArtists = cachedBlacklistedArtists,
        )
        val initialQueue = exactMatches + quickSimilar
        val sessionId = ++similarQueueSessionSeq
        startQueue(initialQueue, modeLabel, pinFirstTrack = pinFirstTrack)

        waveBuildJob?.cancel()
        waveBuildJob = scope.launch(Dispatchers.IO) {
            val fullPool = scanner.allTracks().ifEmpty { pool }
            val blacklistedIds = runCatching { memoryDb.getBlacklistedTrackIds() }
                .getOrDefault(cachedBlacklistedTrackIds)
            val blacklistedArtists = runCatching { memoryDb.getBlacklistedArtists() }
                .getOrDefault(cachedBlacklistedArtists)

            val refinedSimilar = runCatching {
                waveEngine.buildSimilarTracksQueue(
                    seedTrack = seed,
                    allTracks = fullPool,
                    size = 28,
                    excludeTrackIds = exactIds,
                    languageFilter = language,
                    cachedBlacklistedTracks = blacklistedIds,
                    cachedBlacklistedArtists = blacklistedArtists,
                )
            }.getOrDefault(quickSimilar)

            withContext(Dispatchers.Main) {
                if (isWaveMode || similarQueueSessionSeq != sessionId) return@withContext
                if (refinedSimilar.isNotEmpty()) {
                    val keepCount = (currentIndex + 1).coerceAtLeast(exactMatches.size).coerceAtMost(queue.size)
                    val head = queue.take(keepCount)
                    val headIds = head.map { it.id }.toSet()
                    val headKeys = head.map { MusicMemoryDb.trackKey(it.artist, it.title) }.toSet()
                    val tailFiltered = refinedSimilar.filter { cand ->
                        cand.id !in headIds && MusicMemoryDb.trackKey(cand.artist, cand.title) !in headKeys
                    }
                    val merged = head + tailFiltered
                    originalQueue = merged
                    queue = if (_uiState.value.isShuffle && keepCount < merged.size) {
                        head + tailFiltered.shuffled()
                    } else {
                        merged
                    }
                    _uiState.update { it.copy(queue = queue) }
                    scheduleSessionSave()
                }
            }

            if (refinedSimilar.size < 10 && yandexClient.isConfigured() && !yandexClient.isTemporarilyDown()) {
                val yaTrackId = resolveYandexTrackId(seed)
                val fallbackGenre = seed.genre.ifBlank { null }
                val stationId = if (!yaTrackId.isNullOrBlank()) {
                    "track:$yaTrackId"
                } else {
                    GenreSimilarity.yandexStationChain(
                        targetGenreRaw = fallbackGenre,
                        languageFilter = language ?: if (seed.isRussian) "russian" else null,
                    ).firstOrNull() ?: "user:onyourwave"
                }
                val radioSettings = WaveSettings(
                    character = WaveCharacter.ALL,
                    mood = WaveMood.ANY,
                    languageFilter = language,
                    genreFilter = if (yaTrackId.isNullOrBlank()) fallbackGenre else null,
                )
                repeat(5) {
                    if (isWaveMode || similarQueueSessionSeq != sessionId) return@launch
                    val extra = runCatching {
                        yandexBridge.fetchNextWaveTrack(
                            defaultStationId = stationId,
                            languageFilter = language,
                            genreFilter = radioSettings.genreFilter,
                            settings = radioSettings,
                            localTracks = fullPool,
                            blacklistedIds = blacklistedIds,
                        )
                    }.getOrNull() ?: return@repeat

                    withContext(Dispatchers.Main) {
                        if (isWaveMode || similarQueueSessionSeq != sessionId) return@withContext
                        val curIds = queue.map { it.id }.toSet()
                        val curKeys = queue.map { MusicMemoryDb.trackKey(it.artist, it.title) }.toSet()
                        val extraKey = MusicMemoryDb.trackKey(extra.artist, extra.title)
                        if (extra.id !in curIds && extraKey !in curKeys) {
                            val updated = queue + extra
                            queue = updated
                            originalQueue = updated
                            _uiState.update { it.copy(queue = queue) }
                            scheduleSessionSave()
                        }
                    }
                }
            }
        }
    }

    private suspend fun resolveYandexTrackId(track: LocalTrack): String? {
        if (track.id.startsWith("ya_")) {
            val raw = track.id.removePrefix("ya_")
            if (raw.isNotBlank() && raw.all { it.isDigit() }) return raw
        }
        val bracketId = Regex("""\[(\d+)]""").find(track.displayName)?.groupValues?.getOrNull(1)
        if (!bracketId.isNullOrBlank()) return bracketId
        val q = listOf(track.artist, track.title).filter { it.isNotBlank() }.joinToString(" ")
        if (q.isBlank()) return null
        return runCatching {
            yandexClient.searchTracks(q, limit = 1).firstOrNull()?.id
        }.getOrNull()
    }

    private fun playFromFavoritesQueue(tracks: List<LocalTrack>) {
        if (tracks.isEmpty()) return
        waveBuildJob?.cancel()
        yandexSearchJob?.cancel()
        similarQueueSessionSeq++
        playbackSource = PlaybackSource.FAVORITES
        isWaveMode = false
        librarySeedTrack = null
        val favSettings = WaveSettings(character = WaveCharacter.FAVORITES)
        currentWaveSettings = favSettings
        saveWaveSettings(favSettings)
        originalQueue = tracks
        queue = tracks
        currentIndex = 0
        _uiState.update {
            it.copy(
                modeLabel = "Избранное",
                queue = queue,
                currentIndex = 0,
                waveSettings = favSettings,
            )
        }
        playCurrentIndex(useFadeIn = false)
    }

    fun playFavoritesShuffled(): Boolean {
        similarQueueSessionSeq++
        isWaveMode = false
        playbackSource = PlaybackSource.FAVORITES
        yandexBridge.resetWaveSession()

        likedActionJob?.cancel()
        likedActionJob = scope.launch(Dispatchers.IO) {
            val pool = ensureTracksLoaded()
            val entries = _uiState.value.likedEntries.ifEmpty { loadCombinedLikedEntries() }
            val matchedIds = computeMatchedLikedIds(pool, entries)
            val matched = pool.filter { it.id in matchedIds }

            if (matched.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(likedTrackIds = it.likedTrackIds + matchedIds) }
                    playFromFavoritesQueue(matched.shuffled())
                }
                return@launch
            }

            if (entries.isNotEmpty() && pool.isNotEmpty()) {
                val fallbackQueue = ArrayList<LocalTrack>()
                val seenIds = HashSet<String>()
                for (item in entries.shuffled()) {
                    val titleNorm = item.title.lowercase().replace('ё', 'е').trim()
                    val artistNorm = item.artist.lowercase().replace('ё', 'е').trim()
                    val hit = pool.firstOrNull { t ->
                        val tTitle = t.title.lowercase().replace('ё', 'е')
                        val tArtist = t.artist.lowercase().replace('ё', 'е')
                        (titleNorm.length >= 3 && tTitle.contains(titleNorm)) ||
                            (artistNorm.length >= 3 && (tArtist.contains(artistNorm) || tTitle.contains(artistNorm)))
                    }
                    if (hit != null && seenIds.add(hit.id)) {
                        fallbackQueue += hit
                    }
                    if (fallbackQueue.size >= 25) break
                }
                if (fallbackQueue.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        playFromFavoritesQueue(fallbackQueue)
                    }
                    return@launch
                }
            }

            val firstEntry = entries.shuffled().firstOrNull()
            val query = listOfNotNull(firstEntry?.artist, firstEntry?.title)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            if (query.isNotBlank() && pool.isNotEmpty()) {
                val blacklisted = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
                val searched = scanner.searchLocal(query, blacklisted)
                if (searched.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        playFromFavoritesQueue(searched)
                    }
                }
            }
        }
        return true
    }

    fun playLocalLiked(): Boolean {
        val st = _uiState.value
        val cached = scanner.allTracks().ifEmpty { st.allTracks }
        if (cached.isNotEmpty() && st.likedTrackIds.isEmpty() && st.likedEntries.isEmpty()) {
            return false
        }
        return playFavoritesShuffled()
    }

    fun isCurrentTrackLiked(): Boolean = _uiState.value.isCurrentLiked

    fun isTrackBlacklisted(trackId: String): Boolean = trackId in cachedBlacklistedTrackIds

    fun playLikedEntry(entry: MusicMemoryDb.LikedSeedEntry): Boolean {
        waveBuildJob?.cancel()
        yandexSearchJob?.cancel()
        similarQueueSessionSeq++
        isWaveMode = false
        playbackSource = PlaybackSource.FAVORITES
        librarySeedTrack = null
        yandexBridge.resetWaveSession()

        val favSettings = WaveSettings(character = WaveCharacter.FAVORITES)
        currentWaveSettings = favSettings
        saveWaveSettings(favSettings)
        _uiState.update {
            it.copy(
                waveSettings = favSettings,
                modeLabel = "Избранное",
            )
        }

        likedActionJob?.cancel()
        likedActionJob = scope.launch(Dispatchers.IO) {
            val libraryPool = ensureTracksLoaded()
            val activeQueue = queue
            val pool = if (activeQueue.isEmpty()) {
                libraryPool
            } else {
                val seenPool = HashSet<String>(libraryPool.size + activeQueue.size)
                buildList(libraryPool.size + activeQueue.size) {
                    for (t in libraryPool) if (seenPool.add(t.id)) add(t)
                    for (t in activeQueue) if (seenPool.add(t.id)) add(t)
                }
            }
            val entries = _uiState.value.likedEntries.ifEmpty { loadCombinedLikedEntries() }

            val byId = HashMap<String, LocalTrack>(pool.size)
            val byKey = HashMap<String, LocalTrack>(pool.size * 2)
            for (t in pool) {
                byId[t.id] = t
                byId["ya_${t.id}"] = t
                if (t.id.startsWith("ya_")) byId[t.id.removePrefix("ya_")] = t
                val k1 = MusicMemoryDb.likeKey(t.id, t.artist, t.title)
                if (k1.isNotBlank() && k1 !in byKey) byKey[k1] = t
                val k2 = MusicMemoryDb.trackKey(t.title, t.artist)
                if (k2.isNotBlank() && k2 !in byKey) byKey[k2] = t
            }

            val orderedLiked = ArrayList<LocalTrack>(entries.size)
            val seenIds = HashSet<String>()
            var targetTrack: LocalTrack? = null

            val targetKey = MusicMemoryDb.likeKey(entry.trackId, entry.artist, entry.title)
            if (targetKey.isNotBlank()) {
                targetTrack = byKey[targetKey]
            }
            if (targetTrack == null && entry.trackId.isNotBlank()) {
                targetTrack = byId[entry.trackId] ?: byId["ya_${entry.trackId}"]
            }
            if (targetTrack == null && entry.title.isNotBlank()) {
                val qTitle = entry.title.lowercase().replace('ё', 'е').trim()
                targetTrack = pool.firstOrNull {
                    it.title.lowercase().replace('ё', 'е').contains(qTitle)
                }
            }

            for (item in entries) {
                val k = MusicMemoryDb.likeKey(item.trackId, item.artist, item.title)
                val found = (if (k.isNotBlank()) byKey[k] else null)
                    ?: (if (item.trackId.isNotBlank()) byId[item.trackId] ?: byId["ya_${item.trackId}"] else null)
                if (found != null && seenIds.add(found.id)) {
                    orderedLiked += found
                }
            }

            if (targetTrack != null && seenIds.add(targetTrack.id)) {
                orderedLiked.add(0, targetTrack)
            }

            val startIdx = if (targetTrack != null) {
                orderedLiked.indexOfFirst { it.id == targetTrack.id }.coerceAtLeast(0)
            } else {
                0
            }

            if (orderedLiked.isNotEmpty()) {
                val matchedIds = orderedLiked.map { it.id }.toSet()
                // Сценарий А: очередь воспроизведения = список избранного по порядку, стартуя с выбранного трека
                val reordered = if (startIdx > 0 && startIdx < orderedLiked.size) {
                    orderedLiked.drop(startIdx) + orderedLiked.take(startIdx)
                } else {
                    orderedLiked
                }
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(likedTrackIds = it.likedTrackIds + matchedIds) }
                    playFromFavoritesQueue(reordered)
                }
                return@launch
            }

            val query = listOf(entry.artist, entry.title).filter { it.isNotBlank() }.joinToString(" ")
            if (query.isNotBlank()) {
                val blacklisted = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
                val foundList = scanner.searchLocal(query, blacklisted)
                if (foundList.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        playFromFavoritesQueue(foundList)
                    }
                }
            }
        }
        return true
    }

    fun playFromLibrary(tracks: List<LocalTrack>, startIndex: Int, label: String = "Медиатека") {
        if (tracks.isEmpty()) return
        waveBuildJob?.cancel()
        yandexSearchJob?.cancel()
        similarQueueSessionSeq++
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        val fullPool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
        val isFavoritesLabel = label == "Мне нравится" || label == "Мои лайки" || label == "Избранное"

        if (isFavoritesLabel) {
            // Сценарий А — выбор трека из «Избранного» (Любимого):
            // колесо автоматически переходит на сектор «Избранное»;
            // очередь воспроизведения = список избранного по порядку, стартуя с выбранного трека.
            // Никаких «похожих» треков или старых жанров.
            val reordered = if (safeIdx > 0 && safeIdx < tracks.size) {
                tracks.drop(safeIdx) + tracks.take(safeIdx)
            } else {
                tracks
            }
            playFromFavoritesQueue(reordered)
            return
        }

        // Сценарий Б — ручной выбор трека из «Медиатеки»/поиска:
        // колесо переходит ровно на «Мою волну» и не скачет по жанрам;
        // очередь подстраивается под выбранный трек (похожие треки по жанру/настроению).
        val chosen = tracks[safeIdx]
        val inferredFilter = inferWaveSettingsForTrack(chosen)
        val myWaveSettings = WaveSettings()
        playbackSource = PlaybackSource.LIBRARY
        isWaveMode = true
        librarySeedTrack = chosen
        currentWaveSettings = myWaveSettings
        saveWaveSettings(myWaveSettings)

        val similarTracks = if (fullPool.size > 1) {
            val foundSimilar = waveEngine.buildQuickSimilarTracks(
                seedTrack = chosen,
                allTracks = fullPool,
                limit = 25,
                excludeTrackIds = setOf(chosen.id),
                languageFilter = inferredFilter.languageFilter,
                cachedBlacklistedTracks = cachedBlacklistedTrackIds,
                cachedBlacklistedArtists = cachedBlacklistedArtists,
            )
            if (foundSimilar.isNotEmpty()) {
                foundSimilar
            } else {
                val gFilter = inferredFilter.genreFilter
                fullPool.filter {
                    it.id != chosen.id && (
                        it.genre.equals(chosen.genre, ignoreCase = true) ||
                        it.artist.equals(chosen.artist, ignoreCase = true) ||
                        (gFilter != null && it.genre.contains(gFilter, ignoreCase = true))
                    )
                }.shuffled().take(25)
            }
        } else {
            emptyList()
        }

        val effectiveQueue = listOf(chosen) + similarTracks
        originalQueue = effectiveQueue
        queue = effectiveQueue
        currentIndex = 0

        _uiState.update {
            it.copy(
                modeLabel = "Моя волна",
                queue = effectiveQueue,
                currentIndex = 0,
                waveSettings = myWaveSettings,
            )
        }
        playCurrentIndex(useFadeIn = false)
    }

    fun playQueueIndex(index: Int) {
        if (index !in queue.indices) return
        currentIndex = index
        _uiState.update { it.copy(currentIndex = currentIndex) }
        playCurrentIndex(useFadeIn = false)
    }

    fun playNext(track: LocalTrack) = playNext(listOf(track))

    fun playNext(tracks: List<LocalTrack>) {
        if (tracks.isEmpty()) return
        if (queue.isEmpty() || currentIndex !in queue.indices) {
            startQueue(tracks, "Очередь")
            return
        }
        val insertAt = (currentIndex + 1).coerceIn(0, queue.size)
        val updatedQueue = queue.toMutableList().apply { addAll(insertAt, tracks) }
        val updatedOriginal = if (originalQueue.isNotEmpty()) {
            val curId = currentTrack()?.id
            val origCurIdx = if (curId != null) originalQueue.indexOfFirst { it.id == curId } else -1
            val origInsertAt = if (origCurIdx >= 0) (origCurIdx + 1).coerceIn(0, originalQueue.size) else originalQueue.size
            originalQueue.toMutableList().apply { addAll(origInsertAt, tracks) }
        } else {
            updatedQueue
        }
        queue = updatedQueue
        originalQueue = updatedOriginal
        _uiState.update { it.copy(queue = updatedQueue, currentIndex = currentIndex) }
        scheduleSessionSave()
    }

    fun addToQueueEnd(track: LocalTrack) = addToQueueEnd(listOf(track))

    fun addToQueueEnd(tracks: List<LocalTrack>) {
        if (tracks.isEmpty()) return
        if (queue.isEmpty() || currentIndex !in queue.indices) {
            startQueue(tracks, "Очередь")
            return
        }
        val updatedQueue = queue + tracks
        val updatedOriginal = if (originalQueue.isNotEmpty()) originalQueue + tracks else updatedQueue
        queue = updatedQueue
        originalQueue = updatedOriginal
        _uiState.update { it.copy(queue = updatedQueue, currentIndex = currentIndex) }
        scheduleSessionSave()
    }

    fun removeFromQueue(index: Int) {
        if (index !in queue.indices) return
        val removed = queue[index]
        val updatedQueue = queue.toMutableList().apply { removeAt(index) }
        val updatedOriginal = if (originalQueue.isNotEmpty()) {
            originalQueue.toMutableList().apply {
                val oi = indexOfFirst { it.id == removed.id }
                if (oi >= 0) removeAt(oi)
            }
        } else {
            updatedQueue
        }

        if (updatedQueue.isEmpty()) {
            queue = emptyList()
            originalQueue = emptyList()
            currentIndex = -1
            stop()
            _uiState.update {
                it.copy(
                    queue = emptyList(),
                    currentIndex = -1,
                    currentTrack = null,
                    coverArt = null,
                    currentLyrics = emptyList(),
                    durationMs = 0L,
                    positionMs = 0L,
                    isCurrentLiked = false,
                )
            }
            return
        }

        val wasCurrent = index == currentIndex
        val nextIndex = when {
            index < currentIndex -> currentIndex - 1
            wasCurrent -> currentIndex.coerceIn(0, updatedQueue.lastIndex)
            else -> currentIndex
        }
        queue = updatedQueue
        originalQueue = updatedOriginal
        currentIndex = nextIndex
        _uiState.update { it.copy(queue = updatedQueue, currentIndex = nextIndex) }
        if (wasCurrent) {
            playCurrentIndex(useFadeIn = false)
        } else {
            scheduleSessionSave()
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) return
        val updated = queue.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(toIndex, moved)
        val newCurIdx = when (currentIndex) {
            fromIndex -> toIndex
            in (fromIndex + 1)..toIndex -> currentIndex - 1
            in toIndex until fromIndex -> currentIndex + 1
            else -> currentIndex
        }
        queue = updated
        if (!_uiState.value.isShuffle) {
            originalQueue = updated
        }
        currentIndex = newCurIdx
        _uiState.update { it.copy(queue = updated, currentIndex = newCurIdx) }
        scheduleSessionSave()
    }

    // ─────────────────────────── Пользовательские плейлисты и статистика ───────────────────────────

    fun refreshPlaylistsAndStatsAsync() {
        scope.launch(Dispatchers.IO) {
            val playlists = runCatching { memoryDb.getPlaylists() }.getOrDefault(emptyList())
            val map = runCatching { memoryDb.getAllPlaylistTracksMap() }.getOrDefault(emptyMap())
            val pool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val stateSnap = _uiState.value
            val stats = buildListeningStatsSnapshot(pool, totalLikesOverride = stateSnap.likedEntries.size.takeIf { it > 0 })
            val history = runCatching { memoryDb.getRecentPlayHistory(80) }.getOrDefault(emptyList())
            val mixes = buildSmartMixes(pool, stateSnap.likedTrackIds, stateSnap.likedEntries)
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        playlists = playlists,
                        playlistTracksMap = map,
                        listeningStats = stats,
                        recentHistory = history,
                        smartMixes = mixes,
                    )
                }
            }
        }
    }

    private fun buildSmartMixes(
        pool: List<LocalTrack>,
        likedIds: Set<String>,
        likedEntries: List<MusicMemoryDb.LikedSeedEntry>,
    ): List<SmartMix> {
        if (pool.isEmpty()) return emptyList()
        val metrics = runCatching { memoryDb.getTrackPlayMetrics() }.getOrDefault(emptyMap())
        val topArtists = runCatching { memoryDb.getTopArtists(limit = 200) }.getOrDefault(emptyList())
        val artistWeights = topArtists.associate { it.artist.trim().lowercase() to it.weight }
        val likedKeys = likedEntries.mapNotNullTo(HashSet()) { entry ->
            MusicMemoryDb.likeKey(entry.trackId, entry.artist, entry.title).takeIf { it.isNotBlank() }
        }
        val bl = runCatching { memoryDb.getBlacklistedEntries() }.getOrDefault(emptyList())
        val blTrackIds = bl.filter { !it.isArtist }.mapTo(HashSet()) { it.id }
        val blArtistKeys = bl.filter { it.isArtist }.mapTo(HashSet()) { it.artist.trim().lowercase() }
        return SmartMixGenerator.generate(
            allTracks = pool,
            trackMetrics = metrics,
            artistWeights = artistWeights,
            likedTrackIds = likedIds,
            likedKeys = likedKeys,
            blacklistedTrackIds = blTrackIds,
            blacklistedArtistKeys = blArtistKeys,
        )
    }

    fun playSmartMix(mixId: String, startIndex: Int = 0, shuffled: Boolean = false): Boolean {
        val mix = _uiState.value.smartMixes.firstOrNull { it.id == mixId } ?: return false
        if (mix.tracks.isEmpty()) return false
        waveBuildJob?.cancel()
        yandexSearchJob?.cancel()
        playbackSource = PlaybackSource.PLAYLIST
        isWaveMode = false
        librarySeedTrack = null
        if (shuffled) {
            startQueue(mix.tracks.shuffled(), mix.title)
        } else {
            val safeIdx = startIndex.coerceIn(0, mix.tracks.lastIndex)
            originalQueue = mix.tracks
            queue = mix.tracks
            currentIndex = safeIdx
            _uiState.update {
                it.copy(
                    modeLabel = mix.title,
                    queue = mix.tracks,
                    currentIndex = safeIdx,
                )
            }
            playCurrentIndex(useFadeIn = false)
        }
        return true
    }

    fun playHistoryEntry(entry: MusicMemoryDb.RecentPlayEntry): Boolean {
        val pool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
        val entryKey = MusicMemoryDb.trackKey(entry.artist, entry.title)
        val matched = pool.firstOrNull { it.id == entry.trackId }
            ?: pool.firstOrNull { entryKey.isNotEmpty() && MusicMemoryDb.trackKey(it.artist, it.title) == entryKey }
        if (matched != null) {
            waveBuildJob?.cancel()
            yandexSearchJob?.cancel()
            playbackSource = PlaybackSource.PLAYLIST
            isWaveMode = false
            librarySeedTrack = null
            val artistTracks = if (matched.artist.isNotBlank()) {
                pool.filter { it.artist.equals(matched.artist, ignoreCase = true) }
            } else {
                listOf(matched)
            }
            val rest = artistTracks.filterNot { it.id == matched.id }
            startQueue(listOf(matched) + rest, "История")
            return true
        }
        if (entry.artist.isNotBlank()) {
            val artistMatches = pool.filter { it.artist.equals(entry.artist, ignoreCase = true) }
            if (artistMatches.isNotEmpty()) {
                waveBuildJob?.cancel()
                yandexSearchJob?.cancel()
                playbackSource = PlaybackSource.PLAYLIST
                isWaveMode = false
                librarySeedTrack = null
                startQueue(artistMatches, entry.artist)
                return true
            }
        }
        return false
    }

    fun clearPlayHistoryAsync(onDone: ((Int) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val deleted = runCatching { memoryDb.clearPlayHistory() }.getOrDefault(0)
            val pool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val stateSnap = _uiState.value
            val stats = buildListeningStatsSnapshot(pool, totalLikesOverride = stateSnap.likedEntries.size.takeIf { it > 0 })
            val mixes = buildSmartMixes(pool, stateSnap.likedTrackIds, stateSnap.likedEntries)
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        recentHistory = emptyList(),
                        listeningStats = stats,
                        smartMixes = mixes,
                    )
                }
                onDone?.invoke(deleted)
            }
        }
    }

    fun importM3uPlaylistAsync(
        playlistName: String,
        rawContent: String,
        onDone: (playlistId: Long, matchedCount: Int, totalEntries: Int) -> Unit,
    ) {
        scope.launch(Dispatchers.IO) {
            val parsed = M3uPlaylistCodec.parseM3u(rawContent)
            val pool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val matched = M3uPlaylistCodec.matchLibraryTracks(parsed, pool)
            if (matched.isEmpty()) {
                withContext(Dispatchers.Main) {
                    onDone(-1L, 0, parsed.size)
                }
                return@launch
            }
            val seeds = matched.map {
                MusicMemoryDb.PlaylistTrackSeed(
                    trackId = it.id,
                    artist = it.artist,
                    title = it.title,
                    album = it.album,
                    durationMs = it.durationMs,
                )
            }
            val newId = runCatching { memoryDb.createPlaylist(playlistName, seeds) }.getOrDefault(-1L)
            val playlists = runCatching { memoryDb.getPlaylists() }.getOrDefault(emptyList())
            val map = runCatching { memoryDb.getAllPlaylistTracksMap() }.getOrDefault(emptyMap())
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(playlists = playlists, playlistTracksMap = map) }
                onDone(newId, matched.size, parsed.size)
            }
        }
    }

    fun buildM3u8ExportContent(playlistId: Long): Pair<String, String>? {
        val pl = _uiState.value.playlists.firstOrNull { it.id == playlistId } ?: return null
        val tracks = resolvePlaylistTracks(playlistId)
        if (tracks.isEmpty()) return null
        val content = M3uPlaylistCodec.serializeM3u8(pl.name, tracks)
        return pl.name to content
    }

    fun attachCustomLyricsForCurrent(rawLrcText: String): Int {
        val track = currentTrack() ?: return 0
        val parsed = LyricsExtractor.saveCustomLyrics(context, track.id, rawLrcText)
        if (parsed.isNotEmpty() && currentTrack()?.id == track.id) {
            _uiState.update { it.copy(currentLyrics = parsed) }
        }
        return parsed.size
    }

    fun clearCustomLyricsForCurrent() {
        val track = currentTrack() ?: return
        LyricsExtractor.clearCustomLyrics(context, track.id)
        scope.launch(Dispatchers.IO) {
            val fallback = runCatching {
                LyricsExtractor.extract(
                    context = context,
                    uri = track.contentUri,
                    trackId = track.id,
                    displayName = track.displayName,
                    sidecarUri = scanner.findSidecarLrcUri(track),
                )
            }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                if (currentTrack()?.id == track.id) {
                    _uiState.update { it.copy(currentLyrics = fallback) }
                }
            }
        }
    }

    private fun loadAndSyncTrackOverrides(): Map<String, MusicMemoryDb.TrackMetadataOverride> {
        val loaded = runCatching { memoryDb.getAllTrackMetadataOverrides() }.getOrDefault(emptyMap())
        trackOverridesCache = loaded
        scanner.syncCustomCoverPaths(loaded.mapValues { it.value.customCoverPath })
        return loaded
    }

    private fun applySingleOverride(
        track: LocalTrack,
        ov: MusicMemoryDb.TrackMetadataOverride,
    ): LocalTrack {
        val newTitle = ov.title.ifBlank { track.title }
        val newArtist = ov.artist
        val newAlbum = ov.album
        val newGenre = ov.genre
        return track.copy(
            title = newTitle,
            artist = newArtist,
            album = newAlbum,
            genre = newGenre,
            phonArtist = Phonetic.phon(newArtist),
            phonTitle = Phonetic.phon(newTitle),
            isRussian = LocalTrack.detectRussian(newArtist, newTitle, newGenre, track.displayName),
        )
    }

    private fun applyTrackMetadataOverrides(
        tracks: List<LocalTrack>,
        overrides: Map<String, MusicMemoryDb.TrackMetadataOverride>,
    ): List<LocalTrack> {
        if (overrides.isEmpty() || tracks.isEmpty()) return tracks
        var changed = false
        val mapped = tracks.map { t ->
            val ov = overrides[t.id]
            if (ov != null) {
                changed = true
                applySingleOverride(t, ov)
            } else {
                t
            }
        }
        return if (changed) mapped else tracks
    }

    fun hasTrackMetadataOverride(trackId: String): Boolean =
        trackId.isNotBlank() && trackId in trackOverridesCache

    fun updateTrackMetadataAsync(
        track: LocalTrack,
        newTitle: String,
        newArtist: String,
        newAlbum: String,
        newGenre: String,
        pickedCoverUri: Uri?,
        removeCustomCover: Boolean,
        onDone: (Boolean) -> Unit = {},
    ) {
        val cleanTitle = newTitle.trim().ifBlank { track.title }
        val cleanArtist = newArtist.trim()
        val cleanAlbum = newAlbum.trim()
        val cleanGenre = newGenre.trim()

        scope.launch(Dispatchers.IO) {
            val prevOverride = trackOverridesCache[track.id]
            val finalCoverPath = when {
                removeCustomCover -> {
                    scanner.deleteCustomCoverFile(track.id)
                    ""
                }
                pickedCoverUri != null -> {
                    scanner.saveCustomCoverFile(track.id, pickedCoverUri) ?: prevOverride?.customCoverPath.orEmpty()
                }
                else -> prevOverride?.customCoverPath.orEmpty()
            }

            memoryDb.upsertTrackMetadataOverride(
                trackId = track.id,
                title = cleanTitle,
                artist = cleanArtist,
                album = cleanAlbum,
                genre = cleanGenre,
                customCoverPath = finalCoverPath,
            )
            artworkBytesCache.remove(track.id)
            scanner.invalidateTrackArtworkCache(track.id)

            val updatedOverrides = loadAndSyncTrackOverrides()
            val ov = updatedOverrides[track.id]
            val basePool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val updatedPool = applyTrackMetadataOverrides(basePool, updatedOverrides)
            scanner.replaceTracksSnapshot(updatedPool)

            val updatedTrack = updatedPool.firstOrNull { it.id == track.id }
                ?: if (ov != null) applySingleOverride(track, ov) else track.copy(
                    title = cleanTitle,
                    artist = cleanArtist,
                    album = cleanAlbum,
                    genre = cleanGenre,
                    phonArtist = Phonetic.phon(cleanArtist),
                    phonTitle = Phonetic.phon(cleanTitle),
                    isRussian = LocalTrack.detectRussian(cleanArtist, cleanTitle, cleanGenre, track.displayName),
                )

            val stateSnap = _uiState.value
            val refreshedMixes = buildSmartMixes(updatedPool, stateSnap.likedTrackIds, stateSnap.likedEntries)
            val refreshedStats = buildListeningStatsSnapshot(
                updatedPool,
                totalLikesOverride = stateSnap.likedEntries.size.takeIf { it > 0 },
            )
            val newCurrentCover = if (currentTrack()?.id == track.id) {
                runCatching { scanner.loadCoverArt(updatedTrack) }.getOrNull()?.takeIf { !it.isRecycled }
            } else {
                null
            }

            withContext(Dispatchers.Main) {
                val replaceInList: (List<LocalTrack>) -> List<LocalTrack> = { list ->
                    list.map { if (it.id == track.id) updatedTrack else it }
                }
                queue = replaceInList(queue)
                originalQueue = replaceInList(originalQueue)
                val curNow = currentTrack()
                val isEditingCurrent = curNow?.id == track.id

                _uiState.update { st ->
                    st.copy(
                        libraryCount = updatedPool.size,
                        allTracks = updatedPool,
                        queue = queue,
                        currentTrack = if (isEditingCurrent) updatedTrack else st.currentTrack,
                        coverArt = if (isEditingCurrent) newCurrentCover else st.coverArt,
                        smartMixes = refreshedMixes,
                        listeningStats = refreshedStats,
                    )
                }

                if (isEditingCurrent) {
                    val p = player
                    if (p != null && p.mediaItemCount > 0) {
                        val encBytes = newCurrentCover?.let { getOrEncodeArtworkBytes(updatedTrack.id, it) }
                        runCatching {
                            p.replaceMediaItem(0, buildMediaItem(updatedTrack, encBytes))
                        }
                    }
                    scheduleSessionSave()
                }
                onDone(true)
            }
        }
    }

    fun resetTrackMetadataAsync(trackId: String, onDone: (Boolean) -> Unit = {}) {
        if (trackId.isBlank()) {
            onDone(false)
            return
        }
        scope.launch(Dispatchers.IO) {
            runCatching { memoryDb.deleteTrackMetadataOverride(trackId) }
            scanner.deleteCustomCoverFile(trackId)
            artworkBytesCache.remove(trackId)
            loadAndSyncTrackOverrides()
            withContext(Dispatchers.Main) {
                onDone(true)
            }
            refreshLibrary(forceRescan = false)
        }
    }

    fun startAlarmPlayback(
        source: String,
        fadeInSec: Int,
        onReadyBanner: (String) -> Unit = {},
        onFinishedDispatch: () -> Unit = {},
    ) {
        scope.launch {
            try {
                // Если мультимедийная громкость была на нуле, поднимаем до комфортного утреннего уровня
                audioManager?.let { am ->
                    runCatching {
                        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        if (cur <= 0 && max > 0) {
                            am.setStreamVolume(
                                AudioManager.STREAM_MUSIC,
                                (max * 0.45f).toInt().coerceAtLeast(1),
                                0,
                            )
                        }
                    }
                }

                pendingAlarmFadeDurationMs = fadeInSec.coerceIn(5, 90) * 1000L

                val restoredDone = kotlinx.coroutines.CompletableDeferred<Unit>()
                runAfterSessionRestore {
                    restoredDone.complete(Unit)
                }
                restoredDone.await()

                val tracks = withContext(Dispatchers.IO) {
                    ensureTracksLoaded(forceScan = false)
                }

                when (source.lowercase()) {
                    "liked" -> {
                        if (!playLocalLiked()) {
                            playWave(currentWaveSettings)
                        }
                    }
                    "last" -> {
                        val cur = currentTrack()
                        if (cur != null && queue.isNotEmpty()) {
                            resume()
                        } else if (tracks.isNotEmpty()) {
                            playWave(currentWaveSettings)
                        } else {
                            playWave(currentWaveSettings)
                        }
                    }
                    else -> {
                        playWave(currentWaveSettings)
                    }
                }
                onReadyBanner("Доброе утро! Включаю музыку по будильнику")
            } finally {
                onFinishedDispatch()
            }
        }
    }

    fun createPlaylistAsync(
        name: String,
        initialTracks: List<LocalTrack> = emptyList(),
        onDone: ((Long) -> Unit)? = null,
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            onDone?.invoke(-1L)
            return
        }
        scope.launch(Dispatchers.IO) {
            val seeds = initialTracks.map {
                MusicMemoryDb.PlaylistTrackSeed(
                    trackId = it.id,
                    artist = it.artist,
                    title = it.title,
                    album = it.album,
                    durationMs = it.durationMs,
                )
            }
            val newId = runCatching { memoryDb.createPlaylist(cleanName, seeds) }.getOrDefault(-1L)
            val playlists = runCatching { memoryDb.getPlaylists() }.getOrDefault(emptyList())
            val map = runCatching { memoryDb.getAllPlaylistTracksMap() }.getOrDefault(emptyMap())
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(playlists = playlists, playlistTracksMap = map) }
                onDone?.invoke(newId)
            }
        }
    }

    fun renamePlaylistAsync(playlistId: Long, newName: String, onDone: ((Boolean) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val ok = runCatching { memoryDb.renamePlaylist(playlistId, newName) }.getOrDefault(false)
            val playlists = runCatching { memoryDb.getPlaylists() }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(playlists = playlists) }
                onDone?.invoke(ok)
            }
        }
    }

    fun deletePlaylistAsync(playlistId: Long, onDone: ((Boolean) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val ok = runCatching { memoryDb.deletePlaylist(playlistId) }.getOrDefault(false)
            val playlists = runCatching { memoryDb.getPlaylists() }.getOrDefault(emptyList())
            val map = runCatching { memoryDb.getAllPlaylistTracksMap() }.getOrDefault(emptyMap())
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(playlists = playlists, playlistTracksMap = map) }
                onDone?.invoke(ok)
            }
        }
    }

    fun addTracksToPlaylistAsync(
        playlistId: Long,
        tracks: List<LocalTrack>,
        onDone: ((Int) -> Unit)? = null,
    ) {
        if (tracks.isEmpty()) {
            onDone?.invoke(0)
            return
        }
        scope.launch(Dispatchers.IO) {
            val seeds = tracks.map {
                MusicMemoryDb.PlaylistTrackSeed(
                    trackId = it.id,
                    artist = it.artist,
                    title = it.title,
                    album = it.album,
                    durationMs = it.durationMs,
                )
            }
            val added = runCatching { memoryDb.addTracksToPlaylist(playlistId, seeds) }.getOrDefault(0)
            val playlists = runCatching { memoryDb.getPlaylists() }.getOrDefault(emptyList())
            val map = runCatching { memoryDb.getAllPlaylistTracksMap() }.getOrDefault(emptyMap())
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(playlists = playlists, playlistTracksMap = map) }
                onDone?.invoke(added)
            }
        }
    }

    fun removeTrackFromPlaylistAsync(playlistId: Long, entryId: Long) {
        scope.launch(Dispatchers.IO) {
            runCatching { memoryDb.removeTrackFromPlaylist(playlistId, entryId) }
            val playlists = runCatching { memoryDb.getPlaylists() }.getOrDefault(emptyList())
            val map = runCatching { memoryDb.getAllPlaylistTracksMap() }.getOrDefault(emptyMap())
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(playlists = playlists, playlistTracksMap = map) }
            }
        }
    }

    fun moveTrackInPlaylistAsync(playlistId: Long, fromIndex: Int, toIndex: Int) {
        scope.launch(Dispatchers.IO) {
            val moved = runCatching { memoryDb.moveTrackInPlaylist(playlistId, fromIndex, toIndex) }.getOrDefault(false)
            if (!moved) return@launch
            val playlists = runCatching { memoryDb.getPlaylists() }.getOrDefault(emptyList())
            val map = runCatching { memoryDb.getAllPlaylistTracksMap() }.getOrDefault(emptyMap())
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(playlists = playlists, playlistTracksMap = map) }
            }
        }
    }

    fun resolvePlaylistTracks(playlistId: Long): List<LocalTrack> {
        val entries = _uiState.value.playlistTracksMap[playlistId].orEmpty()
        if (entries.isEmpty()) return emptyList()
        val pool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
        val byId = pool.associateBy { it.id }
        val byKey = HashMap<String, LocalTrack>(pool.size)
        for (t in pool) {
            val k = MusicMemoryDb.trackKey(t.artist, t.title)
            if (k.isNotEmpty() && k !in byKey) byKey[k] = t
        }
        return entries.mapNotNull { entry ->
            byId[entry.trackId]
                ?: byKey[MusicMemoryDb.trackKey(entry.artist, entry.title)]
        }
    }

    fun playPlaylist(playlistId: Long, startIndex: Int = 0, shuffled: Boolean = false): Boolean {
        val pl = _uiState.value.playlists.firstOrNull { it.id == playlistId } ?: return false
        val resolved = resolvePlaylistTracks(playlistId)
        if (resolved.isEmpty()) return false
        waveBuildJob?.cancel()
        yandexSearchJob?.cancel()
        playbackSource = PlaybackSource.PLAYLIST
        isWaveMode = false
        librarySeedTrack = null
        if (shuffled) {
            startQueue(resolved.shuffled(), pl.name)
        } else {
            val safeIdx = startIndex.coerceIn(0, resolved.lastIndex)
            originalQueue = resolved
            queue = resolved
            currentIndex = safeIdx
            _uiState.update {
                it.copy(
                    modeLabel = pl.name,
                    queue = resolved,
                    currentIndex = safeIdx,
                )
            }
            playCurrentIndex(useFadeIn = false)
        }
        return true
    }

    private fun buildListeningStatsSnapshot(
        pool: List<LocalTrack>,
        totalLikesOverride: Int? = null,
    ): MusicMemoryDb.ListeningStatsSnapshot {
        val tasteMap = runCatching { waveEngine.tasteMapEngine.getOrBuild(pool) }.getOrNull()
        val topGenres = tasteMap?.globalGenreShare
            ?.entries
            ?.sortedByDescending { it.value }
            ?.take(6)
            ?.map { (bucket, share) ->
                MusicMemoryDb.GenreStatItem(
                    genreKey = bucket,
                    label = localizedGenreLabel(bucket),
                    sharePercent = (share * 100.0).toInt().coerceIn(1, 100),
                )
            }
            .orEmpty()
        return runCatching {
            memoryDb.getListeningStatsSnapshot(
                topGenres = topGenres,
                totalLikesOverride = totalLikesOverride,
            )
        }.getOrDefault(MusicMemoryDb.ListeningStatsSnapshot())
    }

    private fun localizedGenreLabel(bucket: String): String = when (bucket.lowercase()) {
        "pop" -> "Поп"
        "electronic" -> "Электроника"
        "rap" -> "Рэп / Хип-хоп"
        "rock" -> "Рок"
        "metal" -> "Метал"
        "indie" -> "Инди / Фолк"
        "jazz" -> "Джаз / Блюз"
        "rnb" -> "R&B / Соул"
        "ambient" -> "Классика / Эмбиент"
        else -> bucket.replaceFirstChar { it.uppercase() }
    }

    fun toggleShuffle() {
        val nextShuffle = !_uiState.value.isShuffle
        val cur = currentTrack()
        if (queue.isNotEmpty() && cur != null) {
            if (nextShuffle) {
                originalQueue = queue
                val rest = queue.filterIndexed { idx, _ -> idx != currentIndex }.shuffled()
                queue = listOf(cur) + rest
                currentIndex = 0
            } else if (originalQueue.isNotEmpty()) {
                val restoredIdx = originalQueue.indexOfFirst { it.id == cur.id }.coerceAtLeast(0)
                queue = originalQueue
                currentIndex = restoredIdx
            }
        }
        _uiState.update {
            it.copy(
                isShuffle = nextShuffle,
                queue = queue,
                currentIndex = currentIndex,
            )
        }
        scheduleSessionSave()
    }

    fun cycleRepeatMode() {
        val nextMode = when (_uiState.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _uiState.update { it.copy(repeatMode = nextMode) }
        scheduleSessionSave()
    }

    fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _uiState.update { it.copy(sleepTimerMinutesLeft = null) }
            return
        }
        _uiState.update { it.copy(sleepTimerMinutesLeft = minutes) }
        sleepTimerJob = scope.launch {
            var remaining = minutes
            while (remaining > 0 && isActive) {
                delay(60_000L)
                remaining--
                _uiState.update { it.copy(sleepTimerMinutesLeft = remaining.takeIf { r -> r > 0 }) }
            }
            pause()
        }
    }

    fun next(isUserSkip: Boolean = true): LocalTrack? {
        val current = currentTrack()
        val p = player
        if (isUserSkip && current != null && p != null) {
            val secPlayed = runCatching { (p.currentPosition / 1000L).toInt() }.getOrDefault(0)
            val durMs = runCatching { p.duration.takeIf { it > 0L } }.getOrNull() ?: current.durationMs
            val durSec = (durMs / 1000L).toInt()
            val ratio = if (durSec > 0) (secPlayed.toFloat() / durSec.toFloat()).coerceIn(0f, 1f) else 0f

            if (durSec <= 0 || ratio < 0.72f) {
                scope.launch(Dispatchers.IO) {
                    runCatching { memoryDb.recordSkip(current.id, current.artist, current.title, secPlayed, durSec) }
                }
                if (isWaveMode) {
                    waveEngine.recordSessionSkip(current, ratio)
                    gentleAdjustQueueAfterSkip(current)
                    yandexBridge.reportWaveFeedbackAsync(scope, current, "skip", secPlayed.toFloat())
                }
                // Считаем скип для реакции Макса только если пользователь не дослушал хотя бы половину трека
                if (durSec <= 0 || ratio < 0.55f) {
                    val appraisal = appraisalPolicy.onTrackSkipped(current.artist)
                    if (appraisal.shouldReact) {
                        onAppraisalTriggered?.invoke(appraisal)
                    }
                }
            } else {
                // Если пользователь переключил трек после 72% длительности — засчитываем как успешное прослушивание
                appraisalPolicy.onTrackFinishedOrLiked(current.artist)
                if (isWaveMode) {
                    waveEngine.recordSessionPositive(current, isExplicitLike = false)
                    yandexBridge.reportWaveFeedbackAsync(scope, current, "trackFinished", secPlayed.toFloat())
                }
                scope.launch(Dispatchers.IO) {
                    runCatching { memoryDb.recordFinish(current.id, current.artist, current.title, secPlayed) }
                }
            }
        }

        val shouldFadeIn = !isUserSkip && _uiState.value.crossfadeSec > 0f

        if (queue.isEmpty()) {
            return if (playWave(currentWaveSettings, useFadeIn = shouldFadeIn)) currentTrack() else null
        }

        if (!isUserSkip && _uiState.value.repeatMode == RepeatMode.ONE) {
            playCurrentIndex(useFadeIn = shouldFadeIn)
            return currentTrack()
        }

        if (currentIndex + 1 < queue.size) {
            currentIndex++
            _uiState.update { it.copy(currentIndex = currentIndex) }
            playCurrentIndex(useFadeIn = shouldFadeIn)
            return currentTrack()
        }

        // Конец очереди: поведение строго зависит от сценария воспроизведения
        return when (playbackSource) {
            PlaybackSource.FAVORITES -> {
                // Сценарий А: список избранного строго по порядку, никаких «похожих» треков или старых жанров
                if (_uiState.value.repeatMode == RepeatMode.ALL) {
                    currentIndex = 0
                    _uiState.update { it.copy(currentIndex = currentIndex) }
                    playCurrentIndex(useFadeIn = shouldFadeIn)
                    currentTrack()
                } else {
                    pause()
                    null
                }
            }
            PlaybackSource.WHEEL_WAVE -> {
                // Сценарий В: колесо фиксируется на выбранном секторе, очередь строго из выбранного жанра
                playWave(currentWaveSettings, useFadeIn = shouldFadeIn)
                currentTrack()
            }
            PlaybackSource.LIBRARY -> {
                // Сценарий Б: продолжаем похожими треками к исходному выбранному треку,
                // не меняя положение колеса («Моя волна»)
                if (_uiState.value.repeatMode == RepeatMode.ALL) {
                    currentIndex = 0
                    _uiState.update { it.copy(currentIndex = currentIndex) }
                    playCurrentIndex(useFadeIn = shouldFadeIn)
                    currentTrack()
                } else {
                    val seed = librarySeedTrack ?: queue.firstOrNull()
                    val fullPool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
                    val moreSimilar = if (seed != null && fullPool.size > 1) {
                        val existingIds = queue.map { it.id }.toSet()
                        val inferredFilter = inferWaveSettingsForTrack(seed)
                        waveEngine.buildQuickSimilarTracks(
                            seedTrack = seed,
                            allTracks = fullPool,
                            limit = 20,
                            excludeTrackIds = existingIds,
                            languageFilter = inferredFilter.languageFilter,
                            cachedBlacklistedTracks = cachedBlacklistedTrackIds,
                            cachedBlacklistedArtists = cachedBlacklistedArtists,
                        )
                    } else {
                        emptyList()
                    }
                    if (moreSimilar.isNotEmpty()) {
                        queue = queue + moreSimilar
                        originalQueue = originalQueue + moreSimilar
                        currentIndex++
                        _uiState.update { it.copy(queue = queue, currentIndex = currentIndex) }
                        playCurrentIndex(useFadeIn = shouldFadeIn)
                        currentTrack()
                    } else if (isWaveMode) {
                        playWave(currentWaveSettings, useFadeIn = shouldFadeIn)
                        currentTrack()
                    } else {
                        pause()
                        null
                    }
                }
            }
            PlaybackSource.PLAYLIST -> {
                if (_uiState.value.repeatMode == RepeatMode.ALL) {
                    currentIndex = 0
                    _uiState.update { it.copy(currentIndex = currentIndex) }
                    playCurrentIndex(useFadeIn = shouldFadeIn)
                    currentTrack()
                } else {
                    pause()
                    null
                }
            }
        }
    }

    fun prev(): LocalTrack? {
        val p = player
        val curPos = if (p != null && runCatching { p.playbackState != Player.STATE_IDLE && p.mediaItemCount > 0 }.getOrDefault(false)) {
            runCatching { p.currentPosition }.getOrDefault(_uiState.value.positionMs)
        } else {
            _uiState.value.positionMs
        }
        if (curPos > 4_000L) {
            seekTo(0L)
            return currentTrack()
        }
        if (queue.isEmpty()) return null
        currentIndex = if (currentIndex > 0) currentIndex - 1 else queue.lastIndex
        _uiState.update { it.copy(currentIndex = currentIndex) }
        playCurrentIndex(useFadeIn = false)
        return currentTrack()
    }

    fun pause() {
        lastPausedAtMs = System.currentTimeMillis()
        val p = player
        val shouldFade = _uiState.value.fadeOnPauseEnabled &&
            p != null &&
            runCatching { p.isPlaying }.getOrDefault(false)
        if (shouldFade && !isFadingOutToPause) {
            isFadingOutToPause = true
            _uiState.update { it.copy(isPlaying = false) }
            musicEnergy.value = 0f
            audioBands.value = AudioBandEnergy.ZERO
            ducking.fadeOutForPause(PAUSE_FADE_MS) {
                if (!isFadingOutToPause) return@fadeOutForPause
                isFadingOutToPause = false
                runCatching { player?.pause() }
                ducking.setPlayPauseImmediate(1.0f)
                scheduleSessionSave(immediate = true)
            }
        } else {
            isFadingOutToPause = false
            ducking.setPlayPauseImmediate(1.0f)
            runCatching { p?.pause() }
            _uiState.update { it.copy(isPlaying = false) }
            scheduleSessionSave(immediate = true)
        }
    }

    fun resume() {
        val nowMs = System.currentTimeMillis()
        if (lastPausedAtMs > 0L && (nowMs - lastPausedAtMs) > AppraisalPolicy.DEFAULT_SKIP_WINDOW_MS) {
            appraisalPolicy.resetAll()
            waveEngine.resetExpiredSkipStreak(nowMs)
        }
        lastPausedAtMs = 0L

        val track = currentTrack()
        if (track == null || queue.isEmpty()) {
            playWave(currentWaveSettings)
            return
        }
        val p = player
        val useFade = _uiState.value.fadeOnPauseEnabled
        if (p != null) {
            val wasFadingOut = isFadingOutToPause
            isFadingOutToPause = false
            ducking.setCrossfadeImmediate(1.0f)
            runCatching {
                if (wasFadingOut && p.isPlaying) {
                    _uiState.update { it.copy(isPlaying = true) }
                    if (useFade) {
                        ducking.fadeInOnPlay(PAUSE_FADE_MS)
                    } else {
                        ducking.setPlayPauseImmediate(1.0f)
                    }
                } else if (p.playbackState == Player.STATE_IDLE || p.mediaItemCount == 0) {
                    val startPos = pendingResumePositionMs
                    playCurrentIndex(useFadeIn = false, startPositionMs = startPos, usePlayFade = useFade)
                } else {
                    hasRestoredUnplayedSession = false
                    pendingResumePositionMs = 0L
                    if (useFade) {
                        ducking.setPlayPauseImmediate(0.02f)
                        p.play()
                        ducking.fadeInOnPlay(PAUSE_FADE_MS)
                    } else {
                        ducking.setPlayPauseImmediate(1.0f)
                        p.play()
                    }
                }
            }
        } else {
            pendingPlayWhenBound = true
            ensurePlaybackServiceStarted()
        }
    }

    fun togglePlayPause() {
        if (_uiState.value.isPlaying && !isFadingOutToPause) pause() else resume()
    }

    fun stop(preservePosition: Boolean = false) {
        isFadingOutToPause = false
        val p = player
        val savedPos = if (preservePosition) {
            if (p != null && runCatching { p.playbackState != Player.STATE_IDLE && p.mediaItemCount > 0 }.getOrDefault(false)) {
                runCatching { p.currentPosition.coerceAtLeast(0L) }.getOrDefault(_uiState.value.positionMs)
            } else {
                pendingResumePositionMs.takeIf { it > 0L } ?: _uiState.value.positionMs
            }
        } else {
            0L
        }
        saveEqAndAudioSettings(synchronous = true)
        saveSessionNow(synchronous = true, overridePositionMs = savedPos)
        similarQueueSessionSeq++
        waveBuildJob?.cancel()
        likedActionJob?.cancel()
        trackMetaJob?.cancel()
        pendingPlayWhenBound = false
        pendingResumePositionMs = savedPos
        runCatching { p?.stop() }
        ducking.setCrossfadeImmediate(1.0f)
        ducking.setPlayPauseImmediate(1.0f)
        _uiState.update { it.copy(isPlaying = false, positionMs = savedPos) }
    }

    fun seekTo(positionMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        crossfadeOutTriggeredForTrackId = null
        ducking.setCrossfadeImmediate(1.0f)
        if (!isFadingOutToPause) {
            ducking.setPlayPauseImmediate(1.0f)
        }
        val p = player
        val isPrepared = p != null && runCatching { p.playbackState != Player.STATE_IDLE && p.mediaItemCount > 0 }.getOrDefault(false)
        if (isPrepared) {
            runCatching { p?.seekTo(safePos) }
        } else {
            pendingResumePositionMs = safePos
        }
        _uiState.update { it.copy(positionMs = safePos) }
        scheduleSessionSave(overridePositionMs = safePos)
    }

    private fun persistLikeChangeAsync(track: LocalTrack, liked: Boolean) {
        val seq = ++likeMutationSeq
        val prevJob = likePersistJob
        likePersistJob = scope.launch(Dispatchers.IO) {
            prevJob?.join()
            runCatching {
                if (liked) {
                    memoryDb.addLike(track.id, track.artist, track.title)
                } else {
                    memoryDb.removeLike(track.artist, track.title, track.id)
                }
            }
            waveEngine.tasteMapEngine.invalidate()
            val updated = loadCombinedLikedEntries()
            val pool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val matchedIds = computeMatchedLikedIds(pool, updated)
            val updatedStats = buildListeningStatsSnapshot(pool, totalLikesOverride = updated.size)
            val updatedMixes = buildSmartMixes(pool, matchedIds, updated)
            withContext(Dispatchers.Main) {
                if (likeMutationSeq == seq) {
                    val cur = currentTrack()
                    val curLiked = cur != null && (cur.id in matchedIds || isTrackInLikedEntries(cur, updated))
                    val finalIds = if (curLiked && cur != null) matchedIds + cur.id else matchedIds
                    _uiState.update {
                        it.copy(
                            likedEntries = updated,
                            likedTrackIds = finalIds,
                            isCurrentLiked = curLiked,
                            listeningStats = updatedStats,
                            smartMixes = updatedMixes,
                        )
                    }
                    onLikeStateChanged?.invoke(curLiked)
                }
            }
        }
    }

    private fun persistDislikeChangeAsync(track: LocalTrack) {
        val seq = ++likeMutationSeq
        val prevJob = likePersistJob
        likePersistJob = scope.launch(Dispatchers.IO) {
            prevJob?.join()
            runCatching {
                memoryDb.blacklistTrack(track.id, track.artist, track.title)
            }
            waveEngine.tasteMapEngine.invalidate()
            val updated = loadCombinedLikedEntries()
            val pool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
            val matchedIds = computeMatchedLikedIds(pool, updated)
            val updatedStats = buildListeningStatsSnapshot(pool, totalLikesOverride = updated.size)
            val updatedMixes = buildSmartMixes(pool, matchedIds, updated)
            withContext(Dispatchers.Main) {
                if (likeMutationSeq == seq) {
                    val cur = currentTrack()
                    val curLiked = cur != null && (cur.id in matchedIds || isTrackInLikedEntries(cur, updated))
                    val finalIds = if (curLiked && cur != null) matchedIds + cur.id else matchedIds
                    _uiState.update {
                        it.copy(
                            likedEntries = updated,
                            likedTrackIds = finalIds,
                            isCurrentLiked = curLiked,
                            listeningStats = updatedStats,
                            smartMixes = updatedMixes,
                        )
                    }
                    onLikeStateChanged?.invoke(curLiked)
                }
            }
        }
    }

    private fun removeFromCachedBlacklist(trackId: String) {
        if (trackId.isBlank()) return
        val altId = if (trackId.startsWith("ya_")) trackId.removePrefix("ya_") else "ya_$trackId"
        if (trackId in cachedBlacklistedTrackIds || altId in cachedBlacklistedTrackIds) {
            cachedBlacklistedTrackIds = cachedBlacklistedTrackIds - trackId - altId
        }
    }

    fun likeCurrent(): LocalTrack? {
        val track = currentTrack() ?: return null
        removeFromCachedBlacklist(track.id)
        appraisalPolicy.onTrackFinishedOrLiked(track.artist)
        waveEngine.recordSessionPositive(track, isExplicitLike = true)
        gentleRerankAfterPositiveFeedback()
        if (isWaveMode) {
            yandexBridge.reportWaveFeedbackAsync(scope, track, "like")
        }
        _uiState.update { state ->
            state.copy(
                isCurrentLiked = true,
                likedTrackIds = state.likedTrackIds + track.id,
                likedEntries = applyOptimisticLikedEntries(state.likedEntries, track, liked = true),
            )
        }
        onLikeStateChanged?.invoke(true)
        persistLikeChangeAsync(track, liked = true)
        return track
    }

    fun toggleLikeTrack(track: LocalTrack): Boolean {
        val stateNow = _uiState.value
        val currentlyLiked = track.id in stateNow.likedTrackIds ||
            (stateNow.currentTrack?.id == track.id && stateNow.isCurrentLiked) ||
            isTrackInLikedEntries(track, stateNow.likedEntries)
        val nowLiked = !currentlyLiked
        if (nowLiked) {
            removeFromCachedBlacklist(track.id)
            appraisalPolicy.onTrackFinishedOrLiked(track.artist)
            waveEngine.recordSessionPositive(track, isExplicitLike = true)
            gentleRerankAfterPositiveFeedback()
            if (isWaveMode) {
                yandexBridge.reportWaveFeedbackAsync(scope, track, "like")
            }
        }
        val isCurrent = stateNow.currentTrack?.id == track.id
        _uiState.update { state ->
            val updatedSet = if (nowLiked) state.likedTrackIds + track.id else state.likedTrackIds - track.id
            state.copy(
                likedTrackIds = updatedSet,
                likedEntries = applyOptimisticLikedEntries(state.likedEntries, track, liked = nowLiked),
                isCurrentLiked = if (isCurrent) nowLiked else state.isCurrentLiked,
            )
        }
        if (isCurrent) {
            onLikeStateChanged?.invoke(nowLiked)
        }
        persistLikeChangeAsync(track, liked = nowLiked)
        return nowLiked
    }

    fun toggleLikeCurrent(): Boolean {
        val track = currentTrack() ?: return false
        return toggleLikeTrack(track)
    }

    fun dislikeCurrent(): LocalTrack? {
        val track = currentTrack() ?: return null
        appraisalPolicy.onTrackDisliked(track.artist)
        cachedBlacklistedTrackIds = cachedBlacklistedTrackIds + track.id
        if (isWaveMode) {
            waveEngine.recordSessionSkip(track, 0.0f)
            gentleAdjustQueueAfterSkip(track)
            yandexBridge.reportWaveFeedbackAsync(scope, track, "dislike")
        }
        _uiState.update { state ->
            state.copy(
                isCurrentLiked = false,
                likedTrackIds = state.likedTrackIds - track.id,
                likedEntries = applyOptimisticLikedEntries(state.likedEntries, track, liked = false),
            )
        }
        onLikeStateChanged?.invoke(false)
        persistDislikeChangeAsync(track)
        next(isUserSkip = false)
        return track
    }

    fun blacklistArtist(artist: String) {
        val key = artist.trim().lowercase()
        if (key.isNotEmpty()) {
            cachedBlacklistedArtists = cachedBlacklistedArtists + key
        }
        scope.launch(Dispatchers.IO) {
            runCatching { memoryDb.blacklistArtist(artist) }
        }
        if (currentTrack()?.artist.equals(artist, ignoreCase = true)) {
            next(isUserSkip = false)
        }
    }

    fun volumeUp(): Int = stepSystemVolume(+1)
    fun volumeDown(): Int = stepSystemVolume(-1)

    private fun stepSystemVolume(direction: Int): Int {
        val am = audioManager
            ?: return setSystemVolumePercent((getSystemVolumePercent() + direction * 7).coerceIn(0, 100))
        val newPercent = runCatching {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val step = (max / 15).coerceAtLeast(1)
            val target = (cur + direction * step).coerceIn(0, max)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            ((target * 100f) / max).toInt().coerceIn(0, 100)
        }.getOrElse {
            (getSystemVolumePercent() + direction * 7).coerceIn(0, 100)
        }
        _uiState.update { it.copy(volumePercent = newPercent) }
        return newPercent
    }

    fun setSystemVolumePercent(percent: Int): Int {
        val clamped = percent.coerceIn(0, 100)
        runCatching {
            val am = audioManager ?: return@runCatching
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = ((clamped / 100f) * max).toInt().coerceIn(0, max)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
        _uiState.update { it.copy(volumePercent = clamped) }
        return clamped
    }

    fun getSystemVolumePercent(): Int = runCatching {
        val am = audioManager ?: return@runCatching 70
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        ((cur * 100f) / max).toInt().coerceIn(0, 100)
    }.getOrDefault(70)

    private fun loadSavedCustomEqPresets(): List<EqualizerController.CustomEqPreset> {
        val raw = wavePrefs.getString(KEY_EQ_CUSTOM_PRESETS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<EqualizerController.CustomEqPreset>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                val name = obj.optString("name").trim()
                val bandsArr = obj.optJSONArray("bands") ?: continue
                if (id.isEmpty() || name.isEmpty()) continue
                val rawBands = List(bandsArr.length()) { idx -> bandsArr.optDouble(idx, 0.0).toFloat() }
                list += EqualizerController.CustomEqPreset(
                    id = id,
                    name = name,
                    bandsDb = EqualizerController.normalizeBandList(rawBands),
                )
            }
            list
        }.getOrDefault(emptyList())
    }

    private fun saveCustomEqPresets(presets: List<EqualizerController.CustomEqPreset>, synchronous: Boolean = false) {
        val arr = JSONArray()
        for (p in presets) {
            val bArr = JSONArray()
            p.bandsDb.forEach { bArr.put(it.toDouble()) }
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("bands", bArr)
                }
            )
        }
        val editor = wavePrefs.edit().putString(KEY_EQ_CUSTOM_PRESETS, arr.toString())
        if (synchronous) runCatching { editor.commit() } else editor.apply()
    }

    private fun restoreSavedEqAndAudioSettings(): RestoredAudioPrefs {
        val enabled = wavePrefs.getBoolean(KEY_EQ_ENABLED, true)
        val presetIdx = wavePrefs.getInt(KEY_EQ_PRESET_INDEX, 0)
        val rawBands = wavePrefs.getString(KEY_EQ_BANDS_DB, null).orEmpty()
        val parsedBands = if (rawBands.isNotBlank()) {
            rawBands.split(',').mapNotNull { it.trim().toFloatOrNull() }
        } else {
            emptyList()
        }
        val bands = EqualizerController.normalizeBandList(parsedBands)
        val bassBoost = wavePrefs.getBoolean(KEY_EQ_BASS_BOOST, false)
        val balance = wavePrefs.getFloat(KEY_EQ_STEREO_BALANCE, 0f).coerceIn(-1f, 1f)
        val crossfade = wavePrefs.getFloat(KEY_AUDIO_CROSSFADE_SEC, 2.0f).coerceIn(0f, 3.0f)
        val replayGainEnabled = wavePrefs.getBoolean(KEY_REPLAY_GAIN_ENABLED, true)
        val fadeOnPauseEnabled = wavePrefs.getBoolean(KEY_FADE_ON_PAUSE_ENABLED, true)
        val customPresets = loadSavedCustomEqPresets()
        val savedCustomId = wavePrefs.getString(KEY_EQ_ACTIVE_CUSTOM_ID, null)?.trim()?.takeIf { id ->
            id.isNotEmpty() && customPresets.any { it.id == id }
        }

        equalizer.restoreState(
            enabled = enabled,
            presetIndex = presetIdx,
            bandsDb = bands,
            bassBoost = bassBoost,
            balance = balance,
            customPresetId = savedCustomId,
        )
        return RestoredAudioPrefs(
            crossfadeSec = crossfade,
            customPresets = customPresets,
            replayGainEnabled = replayGainEnabled,
            fadeOnPauseEnabled = fadeOnPauseEnabled,
        )
    }

    private fun saveEqAndAudioSettings(
        synchronous: Boolean = false,
        crossfadeOverride: Float? = null,
        replayGainOverride: Boolean? = null,
        fadeOnPauseOverride: Boolean? = null,
    ) {
        val st = _uiState.value
        val crossfade = (crossfadeOverride ?: st.crossfadeSec).coerceIn(0f, 3.0f)
        val rgEnabled = replayGainOverride ?: st.replayGainEnabled
        val fadeEnabled = fadeOnPauseOverride ?: st.fadeOnPauseEnabled
        val bandsStr = equalizer.currentBandsDb.joinToString(",") { "%.2f".format(java.util.Locale.US, it) }
        val editor = wavePrefs.edit()
            .putBoolean(KEY_EQ_ENABLED, equalizer.eqEnabled)
            .putInt(KEY_EQ_PRESET_INDEX, equalizer.currentPresetIndex)
            .putString(KEY_EQ_ACTIVE_CUSTOM_ID, equalizer.activeCustomPresetId.orEmpty())
            .putString(KEY_EQ_BANDS_DB, bandsStr)
            .putBoolean(KEY_EQ_BASS_BOOST, equalizer.bassBoostEnabled)
            .putFloat(KEY_EQ_STEREO_BALANCE, equalizer.stereoBalance)
            .putFloat(KEY_AUDIO_CROSSFADE_SEC, crossfade)
            .putBoolean(KEY_REPLAY_GAIN_ENABLED, rgEnabled)
            .putBoolean(KEY_FADE_ON_PAUSE_ENABLED, fadeEnabled)
        if (synchronous) {
            runCatching { editor.commit() }
        } else {
            editor.apply()
        }
    }

    fun effectiveReplayGainDb(): Float {
        val st = _uiState.value
        return if (st.replayGainEnabled) (st.currentTrackReplayGainDb ?: 0f) else 0f
    }

    fun selectEqPreset(index: Int) {
        equalizer.applyPreset(index)
        _uiState.update {
            it.copy(
                eqPresetIndex = equalizer.currentPresetIndex,
                activeCustomEqPresetId = null,
                eqBandsDb = equalizer.currentBandsDb,
            )
        }
        saveEqAndAudioSettings()
    }

    fun saveCustomEqPreset(rawName: String): Boolean {
        val cleanName = rawName.trim().take(28)
        if (cleanName.isEmpty()) return false
        val currentBands = EqualizerController.normalizeBandList(equalizer.currentBandsDb)
        val existing = _uiState.value.customEqPresets
        val matchIdx = existing.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
        val savedPreset: EqualizerController.CustomEqPreset
        val updated = if (matchIdx >= 0) {
            savedPreset = existing[matchIdx].copy(name = cleanName, bandsDb = currentBands)
            existing.toMutableList().apply { set(matchIdx, savedPreset) }
        } else {
            savedPreset = EqualizerController.CustomEqPreset(
                id = "custom_${System.currentTimeMillis()}",
                name = cleanName,
                bandsDb = currentBands,
            )
            existing + savedPreset
        }
        equalizer.markActiveCustomPreset(savedPreset.id)
        _uiState.update {
            it.copy(
                eqPresetIndex = -1,
                customEqPresets = updated,
                activeCustomEqPresetId = savedPreset.id,
                eqBandsDb = currentBands,
            )
        }
        saveCustomEqPresets(updated, synchronous = true)
        saveEqAndAudioSettings(synchronous = true)
        return true
    }

    fun selectCustomEqPreset(presetId: String) {
        val found = _uiState.value.customEqPresets.firstOrNull { it.id == presetId } ?: return
        equalizer.applyCustomPreset(found)
        _uiState.update {
            it.copy(
                eqPresetIndex = -1,
                activeCustomEqPresetId = found.id,
                eqBandsDb = equalizer.currentBandsDb,
            )
        }
        saveEqAndAudioSettings()
    }

    fun deleteCustomEqPreset(presetId: String) {
        val current = _uiState.value.customEqPresets
        val updated = current.filterNot { it.id == presetId }
        if (updated.size == current.size) return
        val wasActive = _uiState.value.activeCustomEqPresetId == presetId
        if (wasActive) {
            equalizer.markActiveCustomPreset(null)
        }
        _uiState.update {
            it.copy(
                customEqPresets = updated,
                activeCustomEqPresetId = if (wasActive) null else it.activeCustomEqPresetId,
            )
        }
        saveCustomEqPresets(updated, synchronous = true)
        saveEqAndAudioSettings()
    }

    fun setEqEnabled(enabled: Boolean) {
        equalizer.setEqEnabled(enabled)
        _uiState.update { it.copy(eqEnabled = equalizer.eqEnabled) }
        saveEqAndAudioSettings()
    }

    fun setEqBandDb(bandIndex: Int, db: Float) {
        equalizer.setBandGainDb(bandIndex, db)
        _uiState.update {
            it.copy(
                eqPresetIndex = equalizer.currentPresetIndex,
                activeCustomEqPresetId = null,
                eqBandsDb = equalizer.currentBandsDb,
            )
        }
        saveEqAndAudioSettings()
    }

    fun setBassBoostEnabled(enabled: Boolean) {
        equalizer.setBassBoostEnabled(enabled)
        _uiState.update { it.copy(bassBoostEnabled = equalizer.bassBoostEnabled) }
        saveEqAndAudioSettings()
    }

    fun setStereoBalance(balance: Float) {
        equalizer.setStereoBalance(balance)
        onStereoBalanceChanged?.invoke(equalizer.stereoBalance)
        _uiState.update { it.copy(stereoBalance = equalizer.stereoBalance) }
        saveEqAndAudioSettings()
    }

    fun setReplayGainEnabled(enabled: Boolean) {
        _uiState.update { it.copy(replayGainEnabled = enabled) }
        onReplayGainChanged?.invoke(if (enabled) (_uiState.value.currentTrackReplayGainDb ?: 0f) else 0f)
        saveEqAndAudioSettings(replayGainOverride = enabled)
    }

    fun setFadeOnPauseEnabled(enabled: Boolean) {
        _uiState.update { it.copy(fadeOnPauseEnabled = enabled) }
        saveEqAndAudioSettings(fadeOnPauseOverride = enabled)
    }

    fun currentTrack(): LocalTrack? = queue.getOrNull(currentIndex)

    private fun startQueue(
        newQueue: List<LocalTrack>,
        modeLabel: String,
        useFadeIn: Boolean = false,
        pinFirstTrack: Boolean = false,
    ) {
        originalQueue = newQueue
        queue = if (_uiState.value.isShuffle) {
            if (pinFirstTrack && newQueue.size > 1) {
                listOf(newQueue.first()) + newQueue.drop(1).shuffled()
            } else {
                newQueue.shuffled()
            }
        } else {
            newQueue
        }
        currentIndex = 0
        _uiState.update {
            it.copy(
                modeLabel = modeLabel,
                queue = queue,
                currentIndex = currentIndex,
            )
        }
        playCurrentIndex(useFadeIn = useFadeIn)
    }

    private fun buildMediaItem(track: LocalTrack, artworkBytes: ByteArray?): MediaItem {
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setIsBrowsable(false)
            .setIsPlayable(true)

        if (artworkBytes != null && artworkBytes.isNotEmpty()) {
            metadataBuilder.setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        } else if (track.albumId > 0L) {
            val albumArtUri = ContentUris.withAppendedId(
                Uri.parse("content://media/external/audio/albumart"),
                track.albumId,
            )
            metadataBuilder.setArtworkUri(albumArtUri)
        }

        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(track.contentUri)
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun getOrEncodeArtworkBytes(trackId: String, bitmap: Bitmap): ByteArray? {
        if (bitmap.isRecycled) return null
        artworkBytesCache.get(trackId)?.let { return it }
        return runCatching {
            val maxSide = 256
            val scaled = if (bitmap.width > maxSide || bitmap.height > maxSide) {
                val ratio = minOf(maxSide.toFloat() / bitmap.width, maxSide.toFloat() / bitmap.height)
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * ratio).toInt().coerceAtLeast(1),
                    (bitmap.height * ratio).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                bitmap
            }
            val bytes = ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 75, out)
                out.toByteArray()
            }
            if (scaled !== bitmap) scaled.recycle()
            // Защита от Binder TransactionTooLargeException в MediaSession/Bluetooth AVRCP
            if (bytes.size > 96 * 1024) return@runCatching null
            artworkBytesCache.put(trackId, bytes)
            bytes
        }.getOrNull()
    }

    private fun inferWaveSettingsForTrack(track: LocalTrack): WaveSettings {
        val g = track.genre.lowercase().trim()
        val artist = track.artist.lowercase().trim()
        val title = track.title.lowercase().trim()
        val isRussian = artist.any { it in '\u0400'..'\u04FF' } || title.any { it in '\u0400'..'\u04FF' }
        return when {
            g.contains("rock") || g.contains("рок") -> {
                if (isRussian) WaveSettings(languageFilter = "russian", genreFilter = "rock")
                else WaveSettings(genreFilter = "rock")
            }
            g.contains("pop") || g.contains("поп") -> {
                if (isRussian) WaveSettings(languageFilter = "russian", genreFilter = "pop")
                else WaveSettings(genreFilter = "pop")
            }
            g.contains("metal") || g.contains("метал") -> WaveSettings(mood = WaveMood.HEAVY, genreFilter = "metal")
            g.contains("electronic") || g.contains("dance") || g.contains("edm") || g.contains("house") -> WaveSettings(genreFilter = "electronic")
            g.contains("hip-hop") || g.contains("rap") || g.contains("рэп") -> {
                if (isRussian) WaveSettings(languageFilter = "russian", genreFilter = "hip-hop")
                else WaveSettings(genreFilter = "hip-hop")
            }
            g.contains("indie") || g.contains("инди") || g.contains("alt") -> WaveSettings(genreFilter = "indie")
            g.contains("jazz") || g.contains("джаз") || g.contains("blues") || g.contains("блюз") -> WaveSettings(genreFilter = "jazz")
            g.contains("ambient") || g.contains("lofi") || g.contains("chill") || g.contains("calm") -> WaveSettings(mood = WaveMood.CALM)
            isRussian -> WaveSettings(languageFilter = "russian")
            else -> WaveSettings()
        }
    }

    private fun playCurrentIndex(
        useFadeIn: Boolean = false,
        startPositionMs: Long = 0L,
        usePlayFade: Boolean = false,
    ) {
        val track = currentTrack() ?: return
        isFadingOutToPause = false
        sessionRestoreSuperseded = true
        hasRestoredUnplayedSession = false
        val safeStartPos = startPositionMs.coerceAtLeast(0L)
        crossfadeOutTriggeredForTrackId = null

        val initialLiked = track.id in _uiState.value.likedTrackIds ||
            isTrackInLikedEntries(track, _uiState.value.likedEntries)

        val keepExistingCover = _uiState.value.currentTrack?.id == track.id &&
            _uiState.value.coverArt?.isRecycled == false
        val preservedCover = if (keepExistingCover) _uiState.value.coverArt else null
        val preservedLyrics = if (keepExistingCover) _uiState.value.currentLyrics else emptyList()

        // Сбрасываем ReplayGain предыдущего трека до чтения тега нового, чтобы +дБ не ударили по громкому треку
        onReplayGainChanged?.invoke(0f)

        val p = player
        if (p == null) {
            pendingResumePositionMs = safeStartPos
            pendingPlayWhenBound = true
            ensurePlaybackServiceStarted()
            _uiState.update {
                it.copy(
                    currentTrack = track,
                    coverArt = preservedCover,
                    currentLyrics = preservedLyrics,
                    currentTrackReplayGainDb = null,
                    durationMs = maxOf(track.durationMs, if (keepExistingCover) it.durationMs else 0L),
                    positionMs = safeStartPos,
                    isCurrentLiked = initialLiked,
                )
            }
            onLikeStateChanged?.invoke(initialLiked)
            scheduleSessionSave(immediate = true, overridePositionMs = safeStartPos)
            return
        }

        pendingResumePositionMs = 0L
        waveEngine.markPlayed(track)
        triggerWavePrefetchIfNeeded()

        val alarmFadeMs = pendingAlarmFadeDurationMs
        pendingAlarmFadeDurationMs = 0L

        val crossfadeMs = (_uiState.value.crossfadeSec * 1000f).toLong()
        if (alarmFadeMs > 0L) {
            ducking.setCrossfadeImmediate(1.0f)
            ducking.setPlayPauseImmediate(0.03f)
        } else if (useFadeIn && crossfadeMs > 0L) {
            ducking.setCrossfadeImmediate(0.02f)
            ducking.setPlayPauseImmediate(1.0f)
        } else if (usePlayFade) {
            ducking.setCrossfadeImmediate(1.0f)
            ducking.setPlayPauseImmediate(0.02f)
        } else {
            ducking.setCrossfadeImmediate(1.0f)
            ducking.setPlayPauseImmediate(1.0f)
        }

        val cachedBytes = artworkBytesCache.get(track.id)
        val initialItem = buildMediaItem(track, artworkBytes = cachedBytes)
        val startedOk = runCatching {
            if (safeStartPos > 0L) {
                p.setMediaItem(initialItem, safeStartPos)
            } else {
                p.setMediaItem(initialItem)
            }
            p.prepare()
            p.play()
            true
        }.getOrDefault(false)
        if (!startedOk) {
            ducking.setPlayPauseImmediate(1.0f)
            _uiState.update { it.copy(isPlaying = false) }
            return
        }

        if (alarmFadeMs > 0L) {
            ducking.fadeInOnPlay(alarmFadeMs, startFromLevel = 0.03f)
        } else if (useFadeIn && crossfadeMs > 0L) {
            ducking.fadeCrossfade(1.0f, crossfadeMs)
        } else if (usePlayFade) {
            ducking.fadeInOnPlay(PAUSE_FADE_MS)
        }

        _uiState.update {
            it.copy(
                currentTrack = track,
                coverArt = preservedCover,
                currentLyrics = preservedLyrics,
                currentTrackReplayGainDb = null,
                durationMs = maxOf(track.durationMs, if (keepExistingCover) it.durationMs else 0L),
                positionMs = safeStartPos,
                isCurrentLiked = initialLiked,
            )
        }
        onLikeStateChanged?.invoke(initialLiked)
        scheduleSessionSave(immediate = true, overridePositionMs = safeStartPos)

        val startLikeSeq = likeMutationSeq
        trackMetaJob?.cancel()
        trackMetaJob = scope.launch(Dispatchers.IO) {
            val rgDb = runCatching { replayGainReader.readGainDb(track) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (currentTrack()?.id == track.id) {
                    _uiState.update { it.copy(currentTrackReplayGainDb = rgDb) }
                    onReplayGainChanged?.invoke(if (_uiState.value.replayGainEnabled) (rgDb ?: 0f) else 0f)
                }
            }
            runCatching { memoryDb.recordPlay(track.id, track.artist, track.title) }
            val updatedHistory = runCatching { memoryDb.getRecentPlayHistory(80) }.getOrDefault(_uiState.value.recentHistory)
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(recentHistory = updatedHistory) }
            }
            val likedInDb = runCatching {
                memoryDb.isLiked(track.artist, track.title, track.id) ||
                    memoryDb.isLiked(track.title, track.artist, track.id)
            }.getOrDefault(false)
            val liked = initialLiked || likedInDb
            val cover = runCatching { scanner.loadCoverArt(track) }.getOrNull()?.takeIf { !it.isRecycled }
            val artBytes = cover?.let { getOrEncodeArtworkBytes(track.id, it) }

            // Показываем обложку и статус лайка МГНОВЕННО, не дожидаясь парсинга текста песни
            withContext(Dispatchers.Main) {
                if (currentTrack()?.id == track.id) {
                    val safeCover = cover?.takeIf { !it.isRecycled }
                    val keepUserToggle = likeMutationSeq != startLikeSeq
                    val effectiveLiked = if (keepUserToggle) _uiState.value.isCurrentLiked else liked
                    _uiState.update {
                        it.copy(
                            coverArt = safeCover,
                            isCurrentLiked = effectiveLiked,
                            likedTrackIds = if (!keepUserToggle && effectiveLiked) it.likedTrackIds + track.id else it.likedTrackIds,
                        )
                    }
                    if (!keepUserToggle) {
                        onLikeStateChanged?.invoke(effectiveLiked)
                    }

                    val activePlayer = player
                    if (
                        cachedBytes == null &&
                        artBytes != null &&
                        activePlayer != null &&
                        activePlayer === p
                    ) {
                        runCatching {
                            if (
                                activePlayer.playbackState != Player.STATE_IDLE &&
                                activePlayer.mediaItemCount > 0 &&
                                activePlayer.currentMediaItem?.mediaId == track.id
                            ) {
                                val updatedItem = buildMediaItem(track, artworkBytes = artBytes)
                                activePlayer.replaceMediaItem(0, updatedItem)
                            }
                        }
                    }
                }
            }

            if (track.genre.isBlank()) {
                runCatching { scanner.extractAndCacheGenreForTrack(track) }
            }

            val lyrics = runCatching {
                LyricsExtractor.extract(
                    context = context,
                    uri = track.contentUri,
                    trackId = track.id,
                    displayName = track.displayName,
                    sidecarUri = scanner.findSidecarLrcUri(track),
                )
            }.getOrDefault(emptyList())
            if (lyrics.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    if (currentTrack()?.id == track.id) {
                        _uiState.update { it.copy(currentLyrics = lyrics) }
                    }
                }
            }
        }
    }

    private fun onTrackCompletedNaturally() {
        val track = currentTrack()
        if (track != null) {
            appraisalPolicy.onTrackFinishedOrLiked(track.artist)
            waveEngine.recordSessionPositive(track, isExplicitLike = false)
            gentleRerankAfterPositiveFeedback()
            val durSec = (track.durationMs / 1000L).toInt()
            if (isWaveMode) {
                yandexBridge.reportWaveFeedbackAsync(scope, track, "trackFinished", durSec.toFloat())
            }
            scope.launch(Dispatchers.IO) {
                runCatching {
                    memoryDb.recordFinish(track.id, track.artist, track.title, durSec)
                }
                val pool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
                val snap = _uiState.value
                val updatedStats = buildListeningStatsSnapshot(pool, totalLikesOverride = snap.likedEntries.size.takeIf { it > 0 })
                val updatedMixes = buildSmartMixes(pool, snap.likedTrackIds, snap.likedEntries)
                withContext(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(
                            listeningStats = updatedStats,
                            smartMixes = updatedMixes,
                        )
                    }
                }
            }
        }
        next(isUserSkip = false)
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val p = player
                val playing = p != null && runCatching { p.isPlaying }.getOrDefault(false)
                if (p != null && playing) {
                    val pos = runCatching { p.currentPosition.coerceAtLeast(0L) }.getOrDefault(_uiState.value.positionMs)
                    val dur = runCatching { p.duration.takeIf { d -> d > 0 } }.getOrNull() ?: _uiState.value.durationMs
                    val prevState = _uiState.value
                    if (prevState.positionMs != pos || prevState.durationMs != dur) {
                        _uiState.update {
                            it.copy(
                                positionMs = pos,
                                durationMs = dur,
                            )
                        }
                    }

                    val crossfadeMs = (_uiState.value.crossfadeSec * 1000f).toLong()
                    val curTrack = currentTrack()
                    if (crossfadeMs > 0L && curTrack != null && dur > crossfadeMs * 2L + 4_000L) {
                        val remaining = dur - pos
                        if (remaining in 300L..crossfadeMs && crossfadeOutTriggeredForTrackId != curTrack.id) {
                            crossfadeOutTriggeredForTrackId = curTrack.id
                            ducking.fadeCrossfade(0.02f, remaining)
                        }
                    }

                    val nowElapsed = SystemClock.elapsedRealtime()
                    if (curTrack != null && nowElapsed - lastPeriodicSessionSaveAtMs >= SESSION_PERIODIC_SAVE_MS) {
                        val movedEnough = kotlin.math.abs(pos - lastSavedSessionPosMs) >= 2_000L
                        val trackChanged = curTrack.id != lastSavedSessionTrackId
                        if (movedEnough || trackChanged) {
                            lastPeriodicSessionSaveAtMs = nowElapsed
                            scheduleSessionSave(immediate = true, overridePositionMs = pos)
                        }
                    }
                }
                delay(350L)
            }
        }
    }

    private companion object {
        const val SESSION_FILE_NAME = "playback_session_v1.json"
        const val SESSION_SCHEMA_VERSION = 1
        const val MAX_PERSISTED_QUEUE_SIZE = 150
        const val SESSION_PERIODIC_SAVE_MS = 5_000L

        const val KEY_EQ_ENABLED = "eq_enabled_v1"
        const val KEY_EQ_PRESET_INDEX = "eq_preset_index_v1"
        const val KEY_EQ_ACTIVE_CUSTOM_ID = "eq_active_custom_id_v1"
        const val KEY_EQ_CUSTOM_PRESETS = "eq_custom_presets_json_v1"
        const val KEY_EQ_BANDS_DB = "eq_bands_db_v1"
        const val KEY_EQ_BASS_BOOST = "eq_bass_boost_v1"
        const val KEY_EQ_STEREO_BALANCE = "eq_stereo_balance_v1"
        const val KEY_AUDIO_CROSSFADE_SEC = "audio_crossfade_sec_v1"
        const val KEY_REPLAY_GAIN_ENABLED = "audio_replay_gain_enabled_v1"
        const val KEY_FADE_ON_PAUSE_ENABLED = "audio_fade_on_pause_enabled_v1"

        const val PAUSE_FADE_MS = 260L
    }
}