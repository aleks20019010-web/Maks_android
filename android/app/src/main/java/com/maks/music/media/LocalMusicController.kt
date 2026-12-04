package com.maks.music.media

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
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
import java.io.ByteArrayOutputStream

enum class RepeatMode {
    OFF,
    ALL,
    ONE,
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
    val eqBandsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val bassBoostEnabled: Boolean = false,
    val stereoBalance: Float = 0f,
    val crossfadeSec: Float = 2.0f,
    val volumePercent: Int = 70,
    val sleepTimerMinutesLeft: Int? = null,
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
    val waveEngine = SmartWaveEngine(memoryDb)
    val ducking = DuckingController(scope) { vol ->
        runCatching { player?.volume = vol }
    }

    private val wavePrefs = context.getSharedPreferences("maks_settings", Context.MODE_PRIVATE)
    private var currentWaveSettings: WaveSettings = loadSavedWaveSettings()

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            volumePercent = getSystemVolumePercent(),
            waveSettings = currentWaveSettings,
        )
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    var onAppraisalTriggered: ((AppraisalPolicy.AppraisalDecision) -> Unit)? = null
    var onLikeStateChanged: ((Boolean) -> Unit)? = null
    var onStereoBalanceChanged: ((Float) -> Unit)? = null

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
    private var yandexSyncJob: Job? = null
    private var trackMetaJob: Job? = null

    @Volatile
    private var cachedBlacklistedTrackIds: Set<String> = emptySet()

    @Volatile
    private var cachedBlacklistedArtists: Set<String> = emptySet()

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                consecutivePlaybackErrors = 0
            }
            _uiState.update { it.copy(isPlaying = isPlaying) }
            if (!isPlaying) {
                musicEnergy.value = 0f
                audioBands.value = AudioBandEnergy.ZERO
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                consecutivePlaybackErrors = 0
            } else if (playbackState == Player.STATE_ENDED) {
                onTrackCompletedNaturally()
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
        initLikedAtStartup()
    }

    fun refreshBlacklistCache() {
        scope.launch(Dispatchers.IO) {
            cachedBlacklistedTrackIds = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
            cachedBlacklistedArtists = runCatching { memoryDb.getBlacklistedArtists() }.getOrDefault(emptySet())
        }
    }

    fun initLikedAtStartup() {
        scope.launch(Dispatchers.IO) {
            runCatching { memoryDb.seedInitialLikesIfNeeded() }
            cachedBlacklistedTrackIds = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
            cachedBlacklistedArtists = runCatching { memoryDb.getBlacklistedArtists() }.getOrDefault(emptySet())
            val preloaded = preloadSnapshotIfNeeded()
            val updated = loadCombinedLikedEntries()
            val pool = preloaded.ifEmpty { scanner.allTracks() }.ifEmpty { _uiState.value.allTracks }
            val matchedIds = computeMatchedLikedIds(pool, updated)
            withContext(Dispatchers.Main) {
                val cur = currentTrack()
                val curLiked = cur != null && (cur.id in matchedIds || isTrackInLikedEntries(cur, updated))
                _uiState.update {
                    it.copy(
                        libraryCount = if (it.allTracks.isEmpty() && pool.isNotEmpty()) pool.size else it.libraryCount,
                        allTracks = if (it.allTracks.isEmpty() && pool.isNotEmpty()) pool else it.allTracks,
                        likedEntries = updated,
                        likedTrackIds = it.likedTrackIds + matchedIds,
                        isCurrentLiked = it.isCurrentLiked || curLiked,
                    )
                }
                if (curLiked) onLikeStateChanged?.invoke(true)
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
        val bundled = runCatching { memoryDb.loadBundledLikedEntries() }.getOrDefault(emptyList())
        val dbKeys = runCatching { memoryDb.getLikedTrackKeys() }.getOrDefault(emptySet())
        val result = ArrayList<MusicMemoryDb.LikedSeedEntry>(bundled.size + dbKeys.size)
        val seen = HashSet<String>()

        for (item in bundled) {
            val key = MusicMemoryDb.trackKey(item.artist, item.title)
            if (key.isNotBlank() && seen.add(key)) {
                result += item
            }
        }
        for (key in dbKeys) {
            if (key.isNotBlank() && seen.add(key)) {
                val parts = key.split("::", limit = 2)
                result += MusicMemoryDb.LikedSeedEntry(
                    artist = parts.getOrElse(0) { "" },
                    title = parts.getOrElse(1) { key },
                    trackId = "",
                    ts = 0L,
                    source = "db",
                )
            }
        }
        return result
    }

    private fun isTrackInLikedEntries(
        track: LocalTrack,
        entries: List<MusicMemoryDb.LikedSeedEntry>,
    ): Boolean {
        val directKey = MusicMemoryDb.trackKey(track.artist, track.title)
        val swappedKey = MusicMemoryDb.trackKey(track.title, track.artist)
        val titleOnlyKey = MusicMemoryDb.trackKey("", track.title)
        for (e in entries) {
            if (e.trackId.isNotBlank() && (track.id == e.trackId || track.id == "ya_${e.trackId}")) {
                return true
            }
            val eKey = MusicMemoryDb.trackKey(e.artist, e.title)
            if (eKey.isNotBlank() && (eKey == directKey || eKey == swappedKey)) {
                return true
            }
            if (titleOnlyKey.isNotBlank() && MusicMemoryDb.trackKey("", e.title) == titleOnlyKey && e.artist.isNotBlank()) {
                val normArtist = e.artist.lowercase().replace('ё', 'е').trim()
                val trackFull = "${track.artist} ${track.title}".lowercase().replace('ё', 'е')
                if (normArtist.length >= 3 && trackFull.contains(normArtist)) {
                    return true
                }
            }
        }
        return false
    }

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
            val k = MusicMemoryDb.trackKey(e.artist, e.title)
            if (k.isNotBlank()) likedKeys += k
            if (e.trackId.isNotBlank()) {
                entryIds += e.trackId
                entryIds += "ya_${e.trackId}"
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
                track.id in entryIds
            ) {
                matched += track.id
                continue
            }
            val directKey = MusicMemoryDb.trackKey(track.artist, track.title)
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
        runCatching {
            val intent = Intent(context, MaksPlaybackService::class.java)
            // MediaSessionService сам переводит себя в foreground при старте воспроизведения;
            // принудительный startForegroundService до начала play() роняет Android 12-15 с ForegroundServiceDidNotStartInTimeException.
            context.startService(intent)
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

        startProgressTicker()
        if (pendingPlayWhenBound && currentTrack() != null) {
            pendingPlayWhenBound = false
            playCurrentIndex(useFadeIn = false)
        }
    }

    fun unbindPlayer() {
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
                            val list = runCatching {
                                scanner.scan(
                                    onPartialResults = { partial ->
                                        if (partial.isNotEmpty()) {
                                            scope.launch(Dispatchers.Main) {
                                                _uiState.update { state ->
                                                    if (state.allTracks.isEmpty() || partial.size >= state.allTracks.size) {
                                                        state.copy(
                                                            libraryCount = partial.size,
                                                            allTracks = partial,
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
                            hasCompletedInitialScan = true
                            val entries = loadCombinedLikedEntries()
                            val matchedLikedIds = computeMatchedLikedIds(list, entries)
                            val cur = currentTrack()
                            val likedNow = cur != null && (cur.id in matchedLikedIds || isTrackInLikedEntries(cur, entries))
                            withContext(Dispatchers.Main) {
                                _uiState.update {
                                    it.copy(
                                        libraryCount = list.size,
                                        allTracks = list,
                                        likedTrackIds = matchedLikedIds,
                                        likedEntries = entries,
                                        isCurrentLiked = likedNow,
                                    )
                                }
                                onLikeStateChanged?.invoke(likedNow)
                            }
                        } while (pendingRescan)

                        launchBackgroundYandexSync {
                            scope.launch(Dispatchers.IO) {
                                val updatedEntries = loadCombinedLikedEntries()
                                val currentList = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
                                val updatedMatched = computeMatchedLikedIds(currentList, updatedEntries)
                                withContext(Dispatchers.Main) {
                                    _uiState.update {
                                        it.copy(
                                            likedEntries = updatedEntries,
                                            likedTrackIds = it.likedTrackIds + updatedMatched,
                                        )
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
        return result
    }

    fun setCrossfadeSec(seconds: Float) {
        val clamped = seconds.coerceIn(0f, 3.0f)
        _uiState.update { it.copy(crossfadeSec = clamped) }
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

    @Volatile
    private var isWaveMode: Boolean = false

    fun setYandexToken(token: String) = yandexClient.setToken(token)
    fun getYandexToken(): String = yandexClient.getToken()
    fun isYandexConfigured(): Boolean = yandexClient.isConfigured()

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

    fun playFavoritesShuffled(): Boolean {
        similarQueueSessionSeq++
        isWaveMode = false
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
                    startQueue(matched.shuffled(), "Избранное")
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
                        startQueue(fallbackQueue, "Избранное")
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
                        startQueue(searched, "Избранное")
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
        similarQueueSessionSeq++
        isWaveMode = false
        yandexBridge.resetWaveSession()

        likedActionJob?.cancel()
        likedActionJob = scope.launch(Dispatchers.IO) {
            val pool = ensureTracksLoaded()
            val entries = _uiState.value.likedEntries.ifEmpty { loadCombinedLikedEntries() }

            val byId = HashMap<String, LocalTrack>(pool.size)
            val byKey = HashMap<String, LocalTrack>(pool.size * 2)
            for (t in pool) {
                byId[t.id] = t
                byId["ya_${t.id}"] = t
                val k1 = MusicMemoryDb.trackKey(t.artist, t.title)
                if (k1.isNotBlank() && k1 !in byKey) byKey[k1] = t
                val k2 = MusicMemoryDb.trackKey(t.title, t.artist)
                if (k2.isNotBlank() && k2 !in byKey) byKey[k2] = t
            }

            val orderedLiked = ArrayList<LocalTrack>(entries.size)
            val seenIds = HashSet<String>()
            var targetTrack: LocalTrack? = null

            val targetKey = MusicMemoryDb.trackKey(entry.artist, entry.title)
            if (entry.trackId.isNotBlank()) {
                targetTrack = byId[entry.trackId] ?: byId["ya_${entry.trackId}"]
            }
            if (targetTrack == null && targetKey.isNotBlank()) {
                targetTrack = byKey[targetKey]
            }
            if (targetTrack == null && entry.title.isNotBlank()) {
                val qTitle = entry.title.lowercase().replace('ё', 'е').trim()
                targetTrack = pool.firstOrNull {
                    it.title.lowercase().replace('ё', 'е').contains(qTitle)
                }
            }

            for (item in entries) {
                val k = MusicMemoryDb.trackKey(item.artist, item.title)
                val found = (if (item.trackId.isNotBlank()) byId[item.trackId] ?: byId["ya_${item.trackId}"] else null)
                    ?: (if (k.isNotBlank()) byKey[k] else null)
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
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(likedTrackIds = it.likedTrackIds + matchedIds) }
                    playFromLibrary(orderedLiked, startIdx, label = "Мне нравится")
                }
                return@launch
            }

            val query = listOf(entry.artist, entry.title).filter { it.isNotBlank() }.joinToString(" ")
            if (query.isNotBlank()) {
                val blacklisted = runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
                val foundList = scanner.searchLocal(query, blacklisted)
                if (foundList.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        startQueue(foundList, "Мне нравится")
                    }
                }
            }
        }
        return true
    }

    fun playFromLibrary(tracks: List<LocalTrack>, startIndex: Int, label: String = "Медиатека") {
        if (tracks.isEmpty()) return
        similarQueueSessionSeq++
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        val fullPool = scanner.allTracks().ifEmpty { _uiState.value.allTracks }
        val isFavoritesLabel = label == "Мне нравится" || label == "Мои лайки" || label == "Избранное"
        val effectiveTracks = if (!isFavoritesLabel && tracks.size <= 3 && fullPool.size > tracks.size) {
            val chosen = tracks[safeIdx]
            val restOfList = tracks.filterIndexed { idx, _ -> idx != safeIdx }
            val reorderedHead = listOf(chosen) + restOfList
            val similarTail = waveEngine.buildQuickSimilarTracks(
                seedTrack = chosen,
                allTracks = fullPool,
                limit = 24,
                excludeTrackIds = reorderedHead.map { it.id }.toSet(),
                languageFilter = null,
                cachedBlacklistedTracks = cachedBlacklistedTrackIds,
                cachedBlacklistedArtists = cachedBlacklistedArtists,
            )
            reorderedHead + similarTail
        } else {
            tracks
        }
        val effectiveIdx = if (effectiveTracks !== tracks) 0 else safeIdx
        originalQueue = effectiveTracks
        if (_uiState.value.isShuffle) {
            val chosen = effectiveTracks[effectiveIdx]
            val rest = effectiveTracks.filterIndexed { i, _ -> i != effectiveIdx }.shuffled()
            queue = listOf(chosen) + rest
            currentIndex = 0
        } else {
            queue = effectiveTracks
            currentIndex = effectiveIdx
        }
        _uiState.update {
            it.copy(
                modeLabel = label,
                queue = queue,
                currentIndex = currentIndex,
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
    }

    fun cycleRepeatMode() {
        val nextMode = when (_uiState.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _uiState.update { it.copy(repeatMode = nextMode) }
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

        if (_uiState.value.repeatMode == RepeatMode.ALL) {
            currentIndex = 0
            _uiState.update { it.copy(currentIndex = currentIndex) }
            playCurrentIndex(useFadeIn = shouldFadeIn)
            return currentTrack()
        }

        if (!isWaveMode) {
            currentIndex = 0
            _uiState.update { it.copy(currentIndex = currentIndex) }
            playCurrentIndex(useFadeIn = shouldFadeIn)
            return currentTrack()
        }

        // Не блокируем вызывающий поток: пересобираем следующую волну в IO (с быстрым стартом)
        playWave(currentWaveSettings, useFadeIn = shouldFadeIn)
        return currentTrack()
    }

    fun prev(): LocalTrack? {
        val p = player
        val curPos = if (p != null) runCatching { p.currentPosition }.getOrDefault(0L) else 0L
        if (p != null && curPos > 4_000L) {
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
        runCatching { player?.pause() }
    }

    fun resume() {
        val track = currentTrack()
        if (track == null || queue.isEmpty()) {
            playWave(currentWaveSettings)
            return
        }
        val p = player
        if (p != null) {
            ducking.setCrossfadeImmediate(1.0f)
            runCatching {
                if (p.playbackState == Player.STATE_IDLE || p.mediaItemCount == 0) {
                    playCurrentIndex(useFadeIn = false)
                } else {
                    p.play()
                }
            }
        } else {
            pendingPlayWhenBound = true
            ensurePlaybackServiceStarted()
        }
    }

    fun togglePlayPause() {
        if (_uiState.value.isPlaying) pause() else resume()
    }

    fun stop() {
        similarQueueSessionSeq++
        waveBuildJob?.cancel()
        likedActionJob?.cancel()
        trackMetaJob?.cancel()
        runCatching { player?.stop() }
        ducking.setCrossfadeImmediate(1.0f)
        _uiState.update { it.copy(isPlaying = false, positionMs = 0L) }
    }

    fun seekTo(positionMs: Long) {
        crossfadeOutTriggeredForTrackId = null
        ducking.setCrossfadeImmediate(1.0f)
        runCatching { player?.seekTo(positionMs) }
        _uiState.update { it.copy(positionMs = positionMs) }
    }

    fun likeCurrent(): LocalTrack? {
        val track = currentTrack() ?: return null
        appraisalPolicy.onTrackFinishedOrLiked(track.artist)
        waveEngine.recordSessionPositive(track, isExplicitLike = true)
        gentleRerankAfterPositiveFeedback()
        if (isWaveMode) {
            yandexBridge.reportWaveFeedbackAsync(scope, track, "like")
        }
        scope.launch(Dispatchers.IO) {
            runCatching { memoryDb.addLike(track.id, track.artist, track.title) }
            val updated = loadCombinedLikedEntries()
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(likedEntries = updated) }
            }
        }
        _uiState.update {
            it.copy(
                isCurrentLiked = true,
                likedTrackIds = it.likedTrackIds + track.id,
            )
        }
        onLikeStateChanged?.invoke(true)
        return track
    }

    fun toggleLikeTrack(track: LocalTrack): Boolean {
        val currentlyLiked = track.id in _uiState.value.likedTrackIds ||
            (_uiState.value.currentTrack?.id == track.id && _uiState.value.isCurrentLiked)
        val nowLiked = !currentlyLiked
        if (nowLiked) {
            appraisalPolicy.onTrackFinishedOrLiked(track.artist)
            waveEngine.recordSessionPositive(track, isExplicitLike = true)
            gentleRerankAfterPositiveFeedback()
            if (isWaveMode) {
                yandexBridge.reportWaveFeedbackAsync(scope, track, "like")
            }
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (nowLiked) memoryDb.addLike(track.id, track.artist, track.title)
                else memoryDb.removeLike(track.artist, track.title)
            }
            val updated = loadCombinedLikedEntries()
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(likedEntries = updated) }
            }
        }
        val isCurrent = _uiState.value.currentTrack?.id == track.id
        _uiState.update { state ->
            val updatedSet = if (nowLiked) state.likedTrackIds + track.id else state.likedTrackIds - track.id
            state.copy(
                likedTrackIds = updatedSet,
                isCurrentLiked = if (isCurrent) nowLiked else state.isCurrentLiked,
            )
        }
        if (isCurrent) {
            onLikeStateChanged?.invoke(nowLiked)
        }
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
        scope.launch(Dispatchers.IO) {
            runCatching { memoryDb.blacklistTrack(track.id, track.artist, track.title) }
        }
        _uiState.update {
            it.copy(
                isCurrentLiked = false,
                likedTrackIds = it.likedTrackIds - track.id,
            )
        }
        onLikeStateChanged?.invoke(false)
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

    fun selectEqPreset(index: Int) {
        equalizer.applyPreset(index)
        _uiState.update {
            it.copy(
                eqPresetIndex = equalizer.currentPresetIndex,
                eqBandsDb = equalizer.currentBandsDb,
            )
        }
    }

    fun setEqEnabled(enabled: Boolean) {
        equalizer.setEqEnabled(enabled)
        _uiState.update { it.copy(eqEnabled = equalizer.eqEnabled) }
    }

    fun setEqBandDb(bandIndex: Int, db: Float) {
        equalizer.setBandGainDb(bandIndex, db)
        _uiState.update {
            it.copy(
                eqPresetIndex = equalizer.currentPresetIndex,
                eqBandsDb = equalizer.currentBandsDb,
            )
        }
    }

    fun setBassBoostEnabled(enabled: Boolean) {
        equalizer.setBassBoostEnabled(enabled)
        _uiState.update { it.copy(bassBoostEnabled = equalizer.bassBoostEnabled) }
    }

    fun setStereoBalance(balance: Float) {
        equalizer.setStereoBalance(balance)
        onStereoBalanceChanged?.invoke(equalizer.stereoBalance)
        _uiState.update { it.copy(stereoBalance = equalizer.stereoBalance) }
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

    private fun playCurrentIndex(useFadeIn: Boolean = false) {
        val track = currentTrack() ?: return
        crossfadeOutTriggeredForTrackId = null

        val initialLiked = track.id in _uiState.value.likedTrackIds ||
            isTrackInLikedEntries(track, _uiState.value.likedEntries)

        val p = player
        if (p == null) {
            pendingPlayWhenBound = true
            ensurePlaybackServiceStarted()
            _uiState.update {
                it.copy(
                    currentTrack = track,
                    coverArt = null,
                    currentLyrics = emptyList(),
                    durationMs = track.durationMs,
                    positionMs = 0L,
                    isCurrentLiked = initialLiked,
                )
            }
            onLikeStateChanged?.invoke(initialLiked)
            return
        }

        waveEngine.markPlayed(track)
        triggerWavePrefetchIfNeeded()

        val crossfadeMs = (_uiState.value.crossfadeSec * 1000f).toLong()
        if (useFadeIn && crossfadeMs > 0L) {
            ducking.setCrossfadeImmediate(0.02f)
        } else {
            ducking.setCrossfadeImmediate(1.0f)
        }

        val cachedBytes = artworkBytesCache.get(track.id)
        val initialItem = buildMediaItem(track, artworkBytes = cachedBytes)
        val startedOk = runCatching {
            p.setMediaItem(initialItem)
            p.prepare()
            p.play()
            true
        }.getOrDefault(false)
        if (!startedOk) {
            _uiState.update { it.copy(isPlaying = false) }
            return
        }

        if (useFadeIn && crossfadeMs > 0L) {
            ducking.fadeCrossfade(1.0f, crossfadeMs)
        }

        _uiState.update {
            it.copy(
                currentTrack = track,
                coverArt = null,
                currentLyrics = emptyList(),
                durationMs = track.durationMs,
                positionMs = 0L,
                isCurrentLiked = initialLiked,
            )
        }
        onLikeStateChanged?.invoke(initialLiked)

        trackMetaJob?.cancel()
        trackMetaJob = scope.launch(Dispatchers.IO) {
            runCatching { memoryDb.recordPlay(track.id, track.artist, track.title) }
            val likedInDb = runCatching {
                memoryDb.isLiked(track.artist, track.title) || memoryDb.isLiked(track.title, track.artist)
            }.getOrDefault(false)
            val liked = initialLiked || likedInDb
            val cover = runCatching { scanner.loadCoverArt(track) }.getOrNull()?.takeIf { !it.isRecycled }
            val artBytes = cover?.let { getOrEncodeArtworkBytes(track.id, it) }

            // Показываем обложку и статус лайка МГНОВЕННО, не дожидаясь парсинга текста песни
            withContext(Dispatchers.Main) {
                if (currentTrack()?.id == track.id) {
                    val safeCover = cover?.takeIf { !it.isRecycled }
                    _uiState.update {
                        it.copy(
                            coverArt = safeCover,
                            isCurrentLiked = liked,
                            likedTrackIds = if (liked) it.likedTrackIds + track.id else it.likedTrackIds,
                        )
                    }
                    onLikeStateChanged?.invoke(liked)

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

            val lyrics = runCatching { LyricsExtractor.extract(context, track.contentUri) }.getOrDefault(emptyList())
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
                }
                delay(350L)
            }
        }
    }
}