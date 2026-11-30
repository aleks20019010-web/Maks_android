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
) {
    private val bufferMutex = Mutex()
    private val waveBuffer = ArrayDeque<YandexTrackMeta>()
    private var activeBufferKey: String = ""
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
        currentQueue: () -> List<LocalTrack>,
        currentIndex: () -> Int,
        localTracksProvider: () -> List<LocalTrack>,
        blacklistedIdsProvider: () -> Set<String>,
        onInsertNextTrack: (insertAt: Int, track: LocalTrack) -> Unit,
    ) {
        if (!client.isConfigured() || client.isTemporarilyDown()) return
        if (prefetchJob?.isActive == true) return

        prefetchJob = scope.launch(Dispatchers.IO) {
            try {
                val targetAhead = readTargetPrefetchAhead()
                while (true) {
                    if (!client.isConfigured() || client.isTemporarilyDown()) break

                    val q = currentQueue()
                    val idx = currentIndex()
                    if (q.isEmpty() || idx < 0 || idx > q.lastIndex) break

                    val lookaheadEnd = (idx + targetAhead).coerceAtMost(q.lastIndex)
                    var readyAhead = 0
                    for (i in (idx + 1)..lookaheadEnd) {
                        if (q[i].id.startsWith(YA_PREFIX) || q[i].displayName.startsWith(YA_LOCAL_MARKER)) {
                            readyAhead++
                        } else {
                            break
                        }
                    }
                    if (readyAhead >= targetAhead) break

                    val nextTrack = fetchAndPrepareNextWaveTrack(
                        defaultStationId = stationId,
                        languageFilter = languageFilter,
                        genreFilter = genreFilter,
                        localTracks = localTracksProvider(),
                        blacklistedIds = blacklistedIdsProvider(),
                    ) ?: break

                    val insertAt = (currentIndex() + 1 + readyAhead).coerceIn(0, currentQueue().size)
                    onInsertNextTrack(insertAt, nextTrack)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "ensureWavePrefetch error: ${e.message}")
            }
        }
    }

    suspend fun searchAndDownloadTracks(
        query: String,
        localTracks: List<LocalTrack>,
        limit: Int = PREFETCH_AHEAD,
    ): List<LocalTrack> {
        if (!client.isConfigured() || client.isTemporarilyDown()) return emptyList()
        val metas = client.searchTracks(query, limit = limit)
        if (metas.isEmpty()) return emptyList()

        val result = mutableListOf<LocalTrack>()
        for (meta in metas) {
            val resolved = resolveMetaToLocalTrack(meta, localTracks, markAsWaveLocal = false)
            if (resolved != null) {
                result.add(resolved)
                if (result.size >= 1) break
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

    suspend fun fetchNextWaveTrack(
        defaultStationId: String = "user:onyourwave",
        languageFilter: String? = null,
        genreFilter: String? = null,
        localTracks: List<LocalTrack>,
        blacklistedIds: Set<String>,
    ): LocalTrack? {
        if (!client.isConfigured() || client.isTemporarilyDown()) return null
        return fetchAndPrepareNextWaveTrack(
            defaultStationId = defaultStationId,
            languageFilter = languageFilter,
            genreFilter = genreFilter,
            localTracks = localTracks,
            blacklistedIds = blacklistedIds,
        )
    }

    private suspend fun fetchAndPrepareNextWaveTrack(
        defaultStationId: String,
        languageFilter: String?,
        genreFilter: String?,
        localTracks: List<LocalTrack>,
        blacklistedIds: Set<String>,
    ): LocalTrack? {
        val stationChain = if (!genreFilter.isNullOrBlank()) {
            GenreSimilarity.yandexStationChain(genreFilter, languageFilter)
        } else {
            listOf(defaultStationId)
        }
        val fromExactGenreStation = !genreFilter.isNullOrBlank() && stationChain.all { it.startsWith("genre:") }

        val attempts = if (languageFilter != null || genreFilter != null) 24 else 8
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
                (coordinator?.acceptRemoteCandidate(
                    track = resolved,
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
                val fetched = client.fetchWaveTracks(targetStation)
                var addedCount = 0
                for (m in fetched) {
                    val isNew = synchronized(seenYandexIds) {
                        if (seenYandexIds.size >= MAX_SEEN_IDS) {
                            val oldest = seenYandexIds.firstOrNull()
                            if (oldest != null) seenYandexIds.remove(oldest)
                        }
                        seenYandexIds.add(m.id)
                    }
                    if (isNew) {
                        waveBuffer.addLast(m)
                        addedCount++
                    }
                }
                if (addedCount > 0) {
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
        return LocalTrack(
            id = "$YA_PREFIX${meta.id}",
            contentUri = Uri.fromFile(file),
            artist = meta.artist.ifBlank { "Неизвестный артист" },
            title = meta.title.ifBlank { file.nameWithoutExtension },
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