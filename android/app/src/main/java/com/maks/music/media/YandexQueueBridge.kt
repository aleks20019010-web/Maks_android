package com.maks.music.media

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

class YandexQueueBridge(
    val client: YandexMusicClient,
    private val coordinator: WaveCoordinator? = null,
    private val remoteScorer: ((YandexTrackMeta) -> Double)? = null,
) {
    private val bufferMutex = Mutex()
    private val waveBuffer = ArrayDeque<YandexTrackMeta>()
    private var activeBufferKey: String = ""
    private var activeStationId: String = "user:onyourwave"
    private var activeBatchId: String = ""
    private var stationFallbackIndex: Int = 0
    private val seenYandexIds = LinkedHashSet<String>()
    private var prefetchJob: Job? = null

    fun resetWaveSession() {
        prefetchJob?.cancel()
        prefetchJob = null
        runCatching {
            if (bufferMutex.tryLock()) {
                try {
                    waveBuffer.clear()
                    activeBufferKey = ""
                    stationFallbackIndex = 0
                } finally {
                    bufferMutex.unlock()
                }
            }
        }
        synchronized(seenYandexIds) {
            seenYandexIds.clear()
        }
    }

    fun reportWaveFeedbackAsync(
        scope: CoroutineScope,
        track: LocalTrack,
        eventType: String,
        playedSeconds: Float = 0f,
    ) {
        if (!client.isConfigured() || client.isTemporarilyDown()) return
        val rawYaId = when {
            track.id.startsWith(YA_PREFIX) -> track.id.removePrefix(YA_PREFIX)
            else -> {
                val open = track.displayName.lastIndexOf('[')
                val close = track.displayName.lastIndexOf(']')
                if (open >= 0 && close > open + 1) track.displayName.substring(open + 1, close).trim() else ""
            }
        }
        if (rawYaId.isBlank() || !rawYaId.all { it.isDigit() }) return
        val station = activeStationId.ifBlank { "user:onyourwave" }
        val batch = activeBatchId
        scope.launch(Dispatchers.IO) {
            runCatching {
                client.sendRotorFeedback(
                    stationId = station,
                    type = eventType,
                    trackId = rawYaId,
                    batchId = batch,
                    totalPlayedSeconds = playedSeconds,
                )
            }
        }
    }

    private fun readTargetPrefetchAhead(): Int = runCatching {
        val xml = File(client.cacheDir.parentFile?.parentFile, "shared_prefs/maks_settings.xml")
        if (xml.exists()) {
            Regex("""name="yandex_prefetch_count" value="(\d+)"""")
                .find(xml.readText())?.groupValues?.get(1)?.toIntOrNull()
        } else {
            null
        }
    }.getOrNull()?.coerceIn(1, 15) ?: PREFETCH_AHEAD

    fun ensureWavePrefetch(
        scope: CoroutineScope,
        stationId: String = "user:onyourwave",
        languageFilter: String? = null,
        genreFilter: String? = null,
        settings: WaveSettings = WaveSettings(languageFilter = languageFilter, genreFilter = genreFilter),
        currentQueue: () -> List<LocalTrack>,
        currentIndex: () -> Int,
        localTracksProvider: () -> List<LocalTrack>,
        blacklistedIdsProvider: () -> Set<String>,
        onInsertNextTrack: (insertAt: Int, track: LocalTrack) -> Unit,
    ) {
        if (!client.isConfigured() || client.isTemporarilyDown()) return
        if (settings.character == WaveCharacter.FAVORITES) return
        if (prefetchJob?.isActive == true) return

        prefetchJob = scope.launch(Dispatchers.IO) {
            try {
                val targetAhead = readTargetPrefetchAhead()
                while (true) {
                    if (!client.isConfigured() || client.isTemporarilyDown()) break

                    val q = currentQueue()
                    val idx = currentIndex()
                    if (q.isEmpty() || idx < 0 || idx > q.lastIndex) break

                    val remainingInQueue = q.lastIndex - idx
                    // В режиме «Давно не слушал» приоритет всегда у локальной медиатеки и истории пользователя:
                    // не перекрываем очередь новыми треками с Яндекс Ротора, пока в очереди есть свои забытые треки.
                    if (settings.character == WaveCharacter.FORGOTTEN && remainingInQueue >= 2) {
                        break
                    }

                    val windowEnd = (idx + targetAhead * 3).coerceAtMost(q.lastIndex)
                    var yandexInWindow = 0
                    for (i in (idx + 1)..windowEnd) {
                        if (isYandexWaveTrack(q[i])) {
                            yandexInWindow++
                        }
                    }

                    // Если локальная рекомендательная система SmartWaveEngine уже построила очередь,
                    // аккуратно вплетаем треки Яндекса (по 1 треку после каждых 2 локальных рекомендаций),
                    // чтобы не вытеснять локальные рекомендации из начала очереди.
                    val hasLocalRecommendationsAhead = remainingInQueue >= 3 &&
                        !(idx + 1 <= q.lastIndex && isYandexWaveTrack(q[idx + 1]))
                    val desiredYandexCount = if (hasLocalRecommendationsAhead && settings.character == WaveCharacter.ALL) {
                        (targetAhead / 2).coerceAtLeast(1)
                    } else {
                        targetAhead
                    }
                    if (yandexInWindow >= desiredYandexCount) break

                    val nextTrack = fetchAndPrepareNextWaveTrack(
                        defaultStationId = stationId,
                        settings = settings,
                        localTracks = localTracksProvider(),
                        blacklistedIds = blacklistedIdsProvider(),
                    ) ?: break

                    val curQ = currentQueue()
                    val curIdx = currentIndex()
                    if (curQ.isEmpty() || curIdx < 0) break

                    val insertAt = if (hasLocalRecommendationsAhead && settings.character == WaveCharacter.ALL) {
                        // Вставляем через каждые 2 локальных рекомендованных трека (curIdx + 3, curIdx + 6, ...)
                        (curIdx + 3 + yandexInWindow * 3).coerceIn(curIdx + 1, curQ.size)
                    } else {
                        (curIdx + 1 + yandexInWindow).coerceIn(curIdx + 1, curQ.size)
                    }
                    onInsertNextTrack(insertAt, nextTrack)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "ensureWavePrefetch error: ${e.message}")
            }
        }
    }

    private fun isYandexWaveTrack(track: LocalTrack): Boolean =
        track.id.startsWith(YA_PREFIX) || track.displayName.startsWith(YA_LOCAL_MARKER)

    suspend fun searchTrackMetas(
        query: String,
        limit: Int = 15,
    ): List<YandexTrackMeta> {
        if (query.isBlank() || !client.isConfigured() || client.isTemporarilyDown() || !client.isNetworkAllowed()) {
            return emptyList()
        }
        return client.searchTracks(query.trim(), limit = limit)
    }

    suspend fun resolveMetaToTrack(
        meta: YandexTrackMeta,
        localTracks: List<LocalTrack>,
    ): LocalTrack? = resolveMetaToLocalTrack(meta, localTracks, markAsWaveLocal = false)

    suspend fun searchAndDownloadTracks(
        query: String,
        localTracks: List<LocalTrack>,
        limit: Int = PREFETCH_AHEAD,
        maxDownloads: Int = 1,
    ): List<LocalTrack> {
        val metas = searchTrackMetas(query, limit = limit)
        if (metas.isEmpty()) return emptyList()

        val targetCount = maxDownloads.coerceAtLeast(1)
        val result = mutableListOf<LocalTrack>()
        for (meta in metas) {
            val resolved = resolveMetaToLocalTrack(meta, localTracks, markAsWaveLocal = false)
            if (resolved != null) {
                result.add(resolved)
                if (result.size >= targetCount) break
            }
        }
        return result
    }

    private fun matchesLanguageMeta(meta: YandexTrackMeta, languageFilter: String?): Boolean {
        if (languageFilter == null) return true
        val probe = "${meta.artist} ${meta.title}"
        val hasCyrillic = probe.any { ch -> ch in '\u0410'..'\u044F' || ch == '\u0401' || ch == '\u0451' }
        return when (languageFilter) {
            "russian" -> hasCyrillic
            "not-russian" -> !hasCyrillic
            else -> true
        }
    }

    private fun matchesLanguage(track: LocalTrack, languageFilter: String?): Boolean = when (languageFilter) {
        "russian" -> track.isRussian
        "not-russian" -> !track.isRussian
        else -> true
    }

    private fun matchesGenreStrict(
        rawGenre: String,
        genreFilter: String?,
        fromExactGenreStation: Boolean,
    ): Boolean {
        if (genreFilter.isNullOrBlank()) return true
        val clean = EmbeddedCoverParser.normalizeGenreTag(rawGenre)
        if (clean.isBlank() || clean.equals("yandex", ignoreCase = true)) {
            // Если Яндекс вообще не прислал тег жанра, доверяем треку ТОЛЬКО если он пришёл
            // напрямую с профильной жанровой станции (например genre:ruspop), а не с общей волны.
            return fromExactGenreStation
        }
        return GenreSimilarity.isExactGenreMatch(clean, genreFilter)
    }

    private fun matchesMoodTrack(track: LocalTrack, mood: WaveMood, hasExplicitGenre: Boolean): Boolean {
        if (mood == WaveMood.ANY) return true
        val hay = "${track.genre} ${track.album} ${track.title}".lowercase()
        val bucket = GenreSimilarity.resolveBucket(track.genre)?.canonical.orEmpty()
        val calmMarkers = listOf(
            "ambient", "chill", "acoustic", "indie", "jazz", "blues", "classical",
            "ballad", "lofi", "lo-fi", "piano", "instrumental", "slow", "soft",
            "lounge", "lullaby", "nocturne", "adagio", "спокой", "лирик", "ночь",
            "акуст", "медляк", "тишина", "колыбель", "релакс",
        )
        val energeticMarkers = listOf(
            "rock", "pop", "dance", "dnb", "drum", "house", "punk", "electronic",
            "rap", "hip", "disco", "club", "upbeat", "party", "remix", "phonk",
            "synthwave", "retrowave", "hardstyle", "энерг", "бодр", "танц", "движ",
        )
        val heavyMarkers = listOf(
            "metal", "hard", "heavy", "thrash", "death", "doom", "punk", "core",
            "industrial", "grunge", "dnb", "dubstep", "hardstyle", "phonk", "trap",
            "drill", "dark", "rave", "метал", "хард", "тяж",
        )
        return when (mood) {
            WaveMood.ENERGETIC -> {
                val isCalmOnly = calmMarkers.any { it in hay } && !energeticMarkers.any { it in hay }
                if (hasExplicitGenre) {
                    !isCalmOnly
                } else {
                    !isCalmOnly && (
                        bucket in setOf("pop", "electronic", "rap", "rock", "metal", "indie") ||
                            energeticMarkers.any { it in hay }
                    )
                }
            }
            WaveMood.CALM -> {
                val isHardOrClub = heavyMarkers.any { it in hay }
                if (hasExplicitGenre) {
                    !isHardOrClub || calmMarkers.any { it in hay }
                } else {
                    !isHardOrClub && (
                        bucket in setOf("ambient", "jazz", "rnb", "indie", "pop") ||
                            calmMarkers.any { it in hay }
                    )
                }
            }
            WaveMood.HEAVY -> {
                if (hasExplicitGenre) {
                    val isSoftOnly = calmMarkers.any { it in hay } && !heavyMarkers.any { it in hay }
                    !isSoftOnly && (bucket in setOf("metal", "rock", "electronic", "rap") || heavyMarkers.any { it in hay })
                } else {
                    bucket in setOf("metal", "rock") || heavyMarkers.any { it in hay }
                }
            }
            WaveMood.ANY -> true
        }
    }

    suspend fun fetchNextWaveTrack(
        defaultStationId: String = "user:onyourwave",
        languageFilter: String? = null,
        genreFilter: String? = null,
        settings: WaveSettings = WaveSettings(languageFilter = languageFilter, genreFilter = genreFilter),
        localTracks: List<LocalTrack>,
        blacklistedIds: Set<String>,
    ): LocalTrack? {
        if (!client.isConfigured() || client.isTemporarilyDown()) return null
        return fetchAndPrepareNextWaveTrack(
            defaultStationId = defaultStationId,
            settings = settings,
            localTracks = localTracks,
            blacklistedIds = blacklistedIds,
        )
    }

    private suspend fun fetchAndPrepareNextWaveTrack(
        defaultStationId: String,
        settings: WaveSettings,
        localTracks: List<LocalTrack>,
        blacklistedIds: Set<String>,
    ): LocalTrack? {
        val languageFilter = settings.languageFilter
        val genreFilter = settings.genreFilter
        val hasExplicitGenre = !genreFilter.isNullOrBlank()
        val stationChain = if (hasExplicitGenre || settings.mood != WaveMood.ANY) {
            GenreSimilarity.yandexStationChain(genreFilter, languageFilter, settings.mood)
        } else {
            listOf(defaultStationId)
        }
        val fromExactGenreStation = hasExplicitGenre && stationChain.all { it.startsWith("genre:") }

        val attempts = if (languageFilter != null || genreFilter != null || settings.mood != WaveMood.ANY) 24 else 8
        repeat(attempts) {
            val meta = popNextWaveMeta(stationChain) ?: return null
            val yaId = "$YA_PREFIX${meta.id}"
            if (yaId in blacklistedIds) return@repeat

            // Сначала фильтруем по языку и строгому жанру ДО скачивания файла,
            // чтобы не тянуть в кэш и папку загрузок чужие жанры (рэп/электронику под поп).
            if (!matchesLanguageMeta(meta, languageFilter)) return@repeat
            if (!matchesGenreStrict(meta.genre, genreFilter, fromExactGenreStation)) return@repeat

            val resolved = resolveMetaToLocalTrack(meta, localTracks, markAsWaveLocal = true)
            if (
                resolved != null &&
                resolved.id !in blacklistedIds &&
                matchesLanguage(resolved, languageFilter) &&
                matchesGenreStrict(
                    rawGenre = resolved.genre.ifBlank { meta.genre },
                    genreFilter = genreFilter,
                    fromExactGenreStation = fromExactGenreStation,
                ) &&
                matchesMoodTrack(resolved, settings.mood, hasExplicitGenre) &&
                (coordinator?.acceptRemoteCandidate(
                    track = resolved,
                    settings = settings,
                    blacklistedTracks = blacklistedIds,
                ) ?: true)
            ) {
                return resolved
            }
        }
        return null
    }

    private suspend fun popNextWaveMeta(stationChain: List<String>): YandexTrackMeta? = bufferMutex.withLock {
        val chainKey = stationChain.joinToString("|")
        if (activeBufferKey != chainKey) {
            waveBuffer.clear()
            activeBufferKey = chainKey
            stationFallbackIndex = 0
        }

        if (waveBuffer.isEmpty()) {
            for (offset in stationChain.indices) {
                val idx = (stationFallbackIndex + offset) % stationChain.size
                val targetStation = stationChain[idx]
                val batch = client.fetchWaveTracksBatch(targetStation)
                val freshCandidates = mutableListOf<YandexTrackMeta>()
                for (m in batch.tracks) {
                    val isNew = synchronized(seenYandexIds) {
                        if (seenYandexIds.size >= MAX_SEEN_IDS) {
                            val oldest = seenYandexIds.firstOrNull()
                            if (oldest != null) seenYandexIds.remove(oldest)
                        }
                        seenYandexIds.add(m.id)
                    }
                    if (isNew) {
                        freshCandidates += m
                    }
                }
                if (freshCandidates.isNotEmpty()) {
                    activeStationId = targetStation
                    activeBatchId = batch.batchId
                    // Ранжируем полученный пакет треков Яндекса по локальной карте вкуса пользователя
                    val ordered = if (remoteScorer != null) {
                        freshCandidates.sortedByDescending { remoteScorer.invoke(it) }
                    } else {
                        freshCandidates
                    }
                    for (m in ordered) {
                        waveBuffer.addLast(m)
                    }
                    stationFallbackIndex = idx
                    break
                } else {
                    Log.d(TAG, "Station $targetStation exhausted/empty, trying next station")
                }
            }
        }
        waveBuffer.removeFirstOrNull()
    }

    private suspend fun resolveMetaToLocalTrack(
        meta: YandexTrackMeta,
        localTracks: List<LocalTrack>,
        markAsWaveLocal: Boolean,
    ): LocalTrack? {
        val matchedLocal = matchLocalTrack(meta, localTracks)
        if (matchedLocal != null) {
            Log.d(TAG, "Wave matched local: ${matchedLocal.artist} - ${matchedLocal.title}")
            client.cacheCoverIfMissing(meta)
            val effectiveGenre = matchedLocal.genre.ifBlank { EmbeddedCoverParser.normalizeGenreTag(meta.genre) }
            return if (markAsWaveLocal) {
                matchedLocal.copy(
                    displayName = "$YA_LOCAL_MARKER${matchedLocal.displayName}",
                    genre = effectiveGenre,
                )
            } else {
                matchedLocal.copy(genre = effectiveGenre)
            }
        }

        val file: File = client.downloadTrack(meta) ?: return null
        val cleanedTitle = LocalTrack.cleanTrackTitle(
            meta.title.ifBlank { file.nameWithoutExtension }
        ).ifBlank { "Без названия" }
        return LocalTrack(
            id = "$YA_PREFIX${meta.id}",
            contentUri = Uri.fromFile(file),
            artist = meta.artist.ifBlank { "Неизвестный артист" },
            title = cleanedTitle,
            album = meta.album,
            genre = EmbeddedCoverParser.normalizeGenreTag(meta.genre),
            durationMs = meta.durationMs,
            albumId = 0L,
            displayName = file.name,
        )
    }

    private fun matchLocalTrack(meta: YandexTrackMeta, localTracks: List<LocalTrack>): LocalTrack? {
        val targetTitle = normalizeKey(meta.title)
        val targetArtist = normalizeKey(meta.artist)
        if (targetTitle.isBlank()) return null

        return localTracks.firstOrNull { local ->
            val lTitle = normalizeKey(local.title)
            val lArtist = normalizeKey(local.artist)
            lTitle == targetTitle && (
                targetArtist.isBlank() ||
                    lArtist == targetArtist ||
                    lArtist.contains(targetArtist) ||
                    targetArtist.contains(lArtist)
            )
        }
    }

    private fun normalizeKey(s: String): String =
        s.lowercase()
            .replace(Regex("""[^a-z\u0430-\u044f\u04510-9 ]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    companion object {
        private const val TAG = "YandexQueueBridge"
        const val PREFETCH_AHEAD = 5
        private const val MAX_SEEN_IDS = 1000
        private const val YA_PREFIX = "ya_"
        private const val YA_LOCAL_MARKER = "[ya_local]"
    }
}