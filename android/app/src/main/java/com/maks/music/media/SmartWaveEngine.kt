package com.maks.music.media

import com.maks.music.core.TimeBucket
import com.maks.music.core.memory.MusicMemoryDb
import com.maks.music.core.memory.TasteMapEngine
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp
import kotlin.random.Random

enum class WaveCharacter(val label: String) {
    ALL("Всё подряд"),
    FAVORITES("Любимое"),
    FORGOTTEN("Давно не слушал"),
    NEW("Новое"),
}

enum class WaveMood(val label: String) {
    ANY("Любое"),
    ENERGETIC("Бодрое"),
    CALM("Спокойное"),
    HEAVY("Тяжёлое"),
}

data class WaveSettings(
    val character: WaveCharacter = WaveCharacter.ALL,
    val mood: WaveMood = WaveMood.ANY,
    val languageFilter: String? = null,
    val genreFilter: String? = null,
) {
    fun displayLabel(): String {
        val parts = mutableListOf<String>()
        if (character != WaveCharacter.ALL) parts += character.label
        if (mood != WaveMood.ANY) parts += mood.label
        when (languageFilter) {
            "russian" -> parts += "Русская"
            "not-russian" -> parts += "Зарубежная"
        }
        genreFilter?.takeIf { it.isNotBlank() }?.let { g ->
            val gLabel = when (g.lowercase().removePrefix("genre:")) {
                "rock" -> "Рок"
                "electronic", "dnb", "dance" -> "Электроника"
                "pop" -> "Поп"
                "rap", "hip-hop" -> "Рэп"
                "metal" -> "Метал"
                "indie" -> "Инди"
                "jazz", "blues" -> "Джаз"
                "classical", "ambient" -> "Классика"
                else -> g.removePrefix("genre:")
            }
            parts += gLabel
        }
        return if (parts.isEmpty()) "Моя волна" else "Волна · ${parts.joinToString(" · ")}"
    }
}

class SmartWaveEngine(
    private val memoryDb: MusicMemoryDb,
    private val random: Random = Random.Default,
    val coordinator: WaveCoordinator = WaveCoordinator(memoryDb),
) {
    val tasteMapEngine = TasteMapEngine(memoryDb)

    private val sessionArtistPenalty = ConcurrentHashMap<String, Double>()
    private val sessionGenrePenalty = ConcurrentHashMap<String, Double>()
    private val sessionArtistBoost = ConcurrentHashMap<String, Double>()
    private val sessionGenreBoost = ConcurrentHashMap<String, Double>()

    @Volatile
    private var lastAnchorArtistKey: String = ""

    @Volatile
    private var lastAnchorGenreBucket: String = ""

    @Volatile
    private var consecutiveSkipsInSession: Int = 0

    fun resetSessionFeedback() {
        sessionArtistPenalty.clear()
        sessionGenrePenalty.clear()
        sessionArtistBoost.clear()
        sessionGenreBoost.clear()
        lastAnchorArtistKey = ""
        lastAnchorGenreBucket = ""
        consecutiveSkipsInSession = 0
    }

    fun recordSessionSkip(track: LocalTrack, completionRatio: Float) {
        consecutiveSkipsInSession++
        val severity = when {
            completionRatio < 0.12f -> 0.18
            completionRatio < 0.35f -> 0.42
            completionRatio < 0.60f -> 0.68
            else -> 0.85
        }
        val artistKey = track.artist.trim().lowercase()
        if (artistKey.isNotEmpty()) {
            sessionArtistBoost.remove(artistKey)
            val prev = sessionArtistPenalty[artistKey] ?: 1.0
            sessionArtistPenalty[artistKey] = (prev * severity).coerceAtLeast(0.05)
        }
        val bucketKey = GenreSimilarity.resolveBucket(track.genre)?.canonical
            ?: track.genre.trim().lowercase()
        if (bucketKey.isNotEmpty()) {
            val prevG = sessionGenrePenalty[bucketKey] ?: 1.0
            val gFactor = when {
                completionRatio < 0.15f -> 0.58
                completionRatio < 0.40f -> 0.78
                else -> 0.90
            }
            sessionGenrePenalty[bucketKey] = (prevG * gFactor).coerceAtLeast(0.20)
            if (lastAnchorGenreBucket == bucketKey && completionRatio < 0.25f) {
                lastAnchorGenreBucket = ""
            }
        }
    }

    fun recordSessionPositive(track: LocalTrack, isExplicitLike: Boolean = false) {
        consecutiveSkipsInSession = 0
        val artistKey = track.artist.trim().lowercase()
        if (artistKey.isNotEmpty()) {
            sessionArtistPenalty.remove(artistKey)
            val curBoost = sessionArtistBoost[artistKey] ?: 1.0
            val boostStep = if (isExplicitLike) 1.45 else 1.22
            sessionArtistBoost[artistKey] = (curBoost * boostStep).coerceAtMost(2.10)
            lastAnchorArtistKey = artistKey
        }
        val bucketKey = GenreSimilarity.resolveBucket(track.genre)?.canonical
            ?: track.genre.trim().lowercase()
        if (bucketKey.isNotEmpty()) {
            lastAnchorGenreBucket = bucketKey
            val curPenalty = sessionGenrePenalty[bucketKey] ?: 1.0
            if (curPenalty < 1.0) {
                sessionGenrePenalty[bucketKey] = (curPenalty * 1.35).coerceAtMost(1.0)
            }
            val curGBoost = sessionGenreBoost[bucketKey] ?: 1.0
            val gStep = if (isExplicitLike) 1.30 else 1.14
            sessionGenreBoost[bucketKey] = (curGBoost * gStep).coerceAtMost(1.75)
        }
        if (isExplicitLike) {
            tasteMapEngine.invalidate()
        }
    }

    fun markPlayed(trackId: String) {
        coordinator.markPlayedById(trackId)
    }

    fun markPlayed(track: LocalTrack) {
        coordinator.markPlayed(track)
    }

    /**
     * Сверхбыстрая проверка (без SQLite и без блокировки UI): есть ли в локальном пуле хотя бы один трек под фильтр языка/жанра.
     */
    fun hasAnyLocalMatchFast(
        allTracks: List<LocalTrack>,
        settings: WaveSettings,
        cachedBlacklistedTracks: Set<String> = emptySet(),
        cachedBlacklistedArtists: Set<String> = emptySet(),
    ): Boolean {
        if (allTracks.isEmpty()) return false
        val targetGenre = settings.genreFilter?.trim()?.lowercase()?.removePrefix("genre:")
        for (t in allTracks) {
            if (t.id in cachedBlacklistedTracks) continue
            if (settings.languageFilter == "russian" && !t.isRussian) continue
            if (settings.languageFilter == "not-russian" && t.isRussian) continue
            if (!targetGenre.isNullOrBlank() && GenreSimilarity.matchWeight(t, targetGenre) < 1.0) continue
            val artistKey = t.artist.trim().lowercase()
            if (artistKey.isNotEmpty() && artistKey in cachedBlacklistedArtists) continue
            return true
        }
        return false
    }

    fun buildQuickStartQueue(
        allTracks: List<LocalTrack>,
        settings: WaveSettings,
        initialCount: Int = 3,
        cachedBlacklistedTracks: Set<String>? = null,
        cachedBlacklistedArtists: Set<String>? = null,
    ): List<LocalTrack> = buildWaveQueue(
        allTracks = allTracks,
        settings = settings,
        size = initialCount,
        excludeTrackIds = emptySet(),
        cachedBlacklistedTracks = cachedBlacklistedTracks,
        cachedBlacklistedArtists = cachedBlacklistedArtists,
        quickStart = true,
    )

    fun buildWaveQueue(
        allTracks: List<LocalTrack>,
        languageFilter: String? = null,
        size: Int = 30,
    ): List<LocalTrack> = buildWaveQueue(
        allTracks = allTracks,
        settings = WaveSettings(languageFilter = languageFilter),
        size = size,
    )

    /**
     * Типы слотов в потоке «Моей волны» (аналог Яндекс Музыки / Spotify Radio):
     * - CORE_FAVORITE : проверенные любимые треки и топ-артисты (особенно в начале сессии и после серии скипов);
     * - FLOW_ANCHOR   : плавное продолжение текущего вайба (связанные артисты по графу ко-прослушиваний и текущему жанру);
     * - REDISCOVERY   : хорошо знакомые или любимые треки, которые пользователь не включал > 5 дней;
     * - EXPLORATION   : новые или редко звучавшие треки и «восходящие хиты» (rising gems).
     */
    private enum class WaveSlotRole {
        CORE_FAVORITE,
        FLOW_ANCHOR,
        REDISCOVERY,
        EXPLORATION,
    }

    private class PreparedCandidate(
        val track: LocalTrack,
        val artistKey: String,
        val albumKey: String,
        val genreBucket: String,
        val isLiked: Boolean,
        val isRisingGem: Boolean,
        val isForgottenFavorite: Boolean,
        val isUnplayed: Boolean,
        val baseScoreCore: Double,
        val baseScoreFlow: Double,
        val baseScoreRediscovery: Double,
        val baseScoreExploration: Double,
    )

    private fun resolveSlotRole(slotIndex: Int, character: WaveCharacter): WaveSlotRole {
        when (character) {
            WaveCharacter.FAVORITES -> return WaveSlotRole.CORE_FAVORITE
            WaveCharacter.FORGOTTEN -> return WaveSlotRole.REDISCOVERY
            WaveCharacter.NEW -> return WaveSlotRole.EXPLORATION
            WaveCharacter.ALL -> {
                // Если пользователь сделал 2+ скипа подряд — возвращаем волну в «безопасную гавань» любимых хитов
                if (consecutiveSkipsInSession >= 2 && slotIndex < 3) {
                    return WaveSlotRole.CORE_FAVORITE
                }
                return when (slotIndex % 6) {
                    0, 2 -> WaveSlotRole.CORE_FAVORITE
                    1, 4 -> WaveSlotRole.FLOW_ANCHOR
                    3 -> WaveSlotRole.REDISCOVERY
                    else -> WaveSlotRole.EXPLORATION
                }
            }
        }
    }

    fun buildWaveQueue(
        allTracks: List<LocalTrack>,
        settings: WaveSettings,
        size: Int = 30,
        excludeTrackIds: Set<String> = emptySet(),
        cachedBlacklistedTracks: Set<String>? = null,
        cachedBlacklistedArtists: Set<String>? = null,
        quickStart: Boolean = false,
    ): List<LocalTrack> {
        if (allTracks.isEmpty()) return emptyList()

        val filtered = filterCandidatePool(
            allTracks = allTracks,
            settings = settings,
            includeTasteMap = !quickStart,
            cachedBlacklistedTracks = cachedBlacklistedTracks,
            cachedBlacklistedArtists = cachedBlacklistedArtists,
        )
        if (filtered.pool.isEmpty()) return emptyList()

        val baseFresh = filtered.fresh.filterNot { it.id in excludeTrackIds }
        val basePool = filtered.pool.filterNot { it.id in excludeTrackIds }
        val fullCandidates = baseFresh.ifEmpty { basePool }
        if (fullCandidates.isEmpty()) return emptyList()

        // Для быстрого старта первых 3 треков берём случайную выборку до 96 подходящих кандидатов,
        // чтобы мгновенно начать воспроизведение за ~2 мс, пока полный хвост из 30 треков строится следом.
        val rawCandidates = if (quickStart && fullCandidates.size > 96) {
            fullCandidates.shuffled(random).take(96)
        } else {
            fullCandidates
        }

        val anchorNeighbors = lastAnchorArtistKey
            .takeIf { it.isNotEmpty() }
            ?.let { filtered.tasteMap?.relatedArtists?.get(it) }
            .orEmpty()

        val remaining = rawCandidates.mapTo(ArrayList(rawCandidates.size)) { track ->
            prepareCandidate(
                track = track,
                settings = settings,
                tasteMap = filtered.tasteMap,
                artistWeights = filtered.artistWeights,
                habitScores = filtered.habitScores,
                trackStats = filtered.trackStats,
                likedIds = filtered.likedIds,
                likedKeys = filtered.likedKeys,
                genreWeightMap = filtered.genreWeightMap,
                moodMatchMap = filtered.moodMatchMap,
                anchorNeighbors = anchorNeighbors,
                nowMs = filtered.nowMs,
            )
        }

        val queue = mutableListOf<LocalTrack>()
        val recentArtists = ArrayDeque<String>()
        val recentAlbums = ArrayDeque<String>()
        val recentGenres = ArrayDeque<String>()

        if (lastAnchorArtistKey.isNotEmpty()) recentArtists.addLast(lastAnchorArtistKey)
        if (lastAnchorGenreBucket.isNotEmpty()) recentGenres.addLast(lastAnchorGenreBucket)

        while (queue.size < size && remaining.isNotEmpty()) {
            val slotRole = resolveSlotRole(queue.size, settings.character)
            val prevArtist = recentArtists.lastOrNull().orEmpty()
            val prevGenre = recentGenres.lastOrNull().orEmpty()
            val dynamicNeighbors = if (prevArtist.isNotEmpty()) {
                filtered.tasteMap?.relatedArtists?.get(prevArtist).orEmpty()
            } else {
                anchorNeighbors
            }

            val pickedIdx = pickWeightedIndex(
                candidates = remaining,
                slotRole = slotRole,
                recentArtists = recentArtists,
                recentAlbums = recentAlbums,
                prevGenreBucket = prevGenre,
                dynamicNeighbors = dynamicNeighbors,
            )
            val picked = remaining[pickedIdx]
            queue += picked.track

            val lastIdx = remaining.lastIndex
            if (pickedIdx != lastIdx) {
                remaining[pickedIdx] = remaining[lastIdx]
            }
            remaining.removeAt(lastIdx)

            if (picked.artistKey.isNotEmpty()) {
                recentArtists.addLast(picked.artistKey)
                while (recentArtists.size > 6) recentArtists.removeFirst()
            }
            if (picked.albumKey.isNotEmpty()) {
                recentAlbums.addLast(picked.albumKey)
                while (recentAlbums.size > 4) recentAlbums.removeFirst()
            }
            if (picked.genreBucket.isNotEmpty()) {
                recentGenres.addLast(picked.genreBucket)
                while (recentGenres.size > 4) recentGenres.removeFirst()
            }
        }

        coordinator.registerQueueTracks(queue)
        return queue
    }

    /**
     * Динамическое переранжирование предстоящего хвоста очереди «Моей волны»
     * в реальном времени после лайка, дослушивания или скипа (как в Яндекс Музыке).
     */
    fun rerankUpcomingQueue(
        upcoming: List<LocalTrack>,
        allTracks: List<LocalTrack>,
        settings: WaveSettings,
    ): List<LocalTrack> {
        if (upcoming.size <= 2) return upcoming
        val tasteMap = runCatching { tasteMapEngine.getOrBuild(allTracks.ifEmpty { upcoming }) }.getOrNull()
        val artistWeights = runCatching { memoryDb.getArtistWeights() }.getOrDefault(emptyMap())
        val habitScores = runCatching { memoryDb.getHabitScores(TimeBucket.current()) }.getOrDefault(emptyMap())
        val trackStats = runCatching { memoryDb.getTrackPlayStats() }.getOrDefault(emptyMap())
        val likedIds = runCatching { memoryDb.getLikedTrackIds() }.getOrDefault(emptySet())
        val likedKeys = runCatching { memoryDb.getLikedTrackKeys() }.getOrDefault(emptySet())
        val nowMs = System.currentTimeMillis()

        val anchorNeighbors = lastAnchorArtistKey
            .takeIf { it.isNotEmpty() }
            ?.let { tasteMap?.relatedArtists?.get(it) }
            .orEmpty()

        val remaining = upcoming.mapTo(ArrayList(upcoming.size)) { track ->
            prepareCandidate(
                track = track,
                settings = settings,
                tasteMap = tasteMap,
                artistWeights = artistWeights,
                habitScores = habitScores,
                trackStats = trackStats,
                likedIds = likedIds,
                likedKeys = likedKeys,
                genreWeightMap = emptyMap(),
                moodMatchMap = emptyMap(),
                anchorNeighbors = anchorNeighbors,
                nowMs = nowMs,
            )
        }

        val reordered = ArrayList<LocalTrack>(upcoming.size)
        val recentArtists = ArrayDeque<String>()
        val recentAlbums = ArrayDeque<String>()
        var prevGenre = lastAnchorGenreBucket
        if (lastAnchorArtistKey.isNotEmpty()) recentArtists.addLast(lastAnchorArtistKey)

        while (remaining.isNotEmpty()) {
            val role = resolveSlotRole(reordered.size, settings.character)
            val prevArtist = recentArtists.lastOrNull().orEmpty()
            val dynamicNeighbors = if (prevArtist.isNotEmpty()) {
                tasteMap?.relatedArtists?.get(prevArtist).orEmpty()
            } else {
                anchorNeighbors
            }
            val idx = pickWeightedIndex(
                candidates = remaining,
                slotRole = role,
                recentArtists = recentArtists,
                recentAlbums = recentAlbums,
                prevGenreBucket = prevGenre,
                dynamicNeighbors = dynamicNeighbors,
            )
            val picked = remaining[idx]
            reordered += picked.track

            val lastIdx = remaining.lastIndex
            if (idx != lastIdx) remaining[idx] = remaining[lastIdx]
            remaining.removeAt(lastIdx)

            if (picked.artistKey.isNotEmpty()) {
                recentArtists.addLast(picked.artistKey)
                while (recentArtists.size > 6) recentArtists.removeFirst()
            }
            if (picked.albumKey.isNotEmpty()) {
                recentAlbums.addLast(picked.albumKey)
                while (recentAlbums.size > 4) recentAlbums.removeFirst()
            }
            if (picked.genreBucket.isNotEmpty()) {
                prevGenre = picked.genreBucket
            }
        }
        return reordered
    }

    /**
     * Оценка удалённого кандидата из Яндекс Музыки по локальной карте вкуса пользователя
     * (используется в YandexQueueBridge для выбора лучшего трека из пачки Rotor).
     */
    fun scoreRemoteMeta(
        meta: YandexTrackMeta,
        allTracks: List<LocalTrack>,
    ): Double {
        val artistKey = meta.artist.trim().lowercase()
        val genreBucket = GenreSimilarity.resolveBucket(meta.genre)?.canonical.orEmpty()
        val tasteMap = runCatching { tasteMapEngine.getOrBuild(allTracks) }.getOrNull()

        var score = 1.0
        if (artistKey.isNotEmpty()) {
            val bayesian = tasteMap?.artistBayesianAffinity?.get(artistKey) ?: 1.0
            score *= bayesian
            sessionArtistPenalty[artistKey]?.let { score *= it }
            sessionArtistBoost[artistKey]?.let { score *= it }
            if (lastAnchorArtistKey.isNotEmpty()) {
                val link = tasteMap?.relatedArtists?.get(lastAnchorArtistKey)?.get(artistKey) ?: 0.0
                if (link > 0.0) score *= (1.0 + link * 0.45)
            }
        }
        if (genreBucket.isNotEmpty()) {
            tasteMap?.bucketGenreAffinity?.get(genreBucket)?.let { score *= it }
            sessionGenrePenalty[genreBucket]?.let { score *= it }
            sessionGenreBoost[genreBucket]?.let { score *= it }
            if (lastAnchorGenreBucket.isNotEmpty() && genreBucket == lastAnchorGenreBucket) {
                score *= 1.25
            }
        }
        return score
    }

    private fun prepareCandidate(
        track: LocalTrack,
        settings: WaveSettings,
        tasteMap: TasteMapEngine.TasteMap?,
        artistWeights: Map<String, Double>,
        habitScores: Map<String, Double>,
        trackStats: Map<String, Pair<Int, Long>>,
        likedIds: Set<String>,
        likedKeys: Set<String>,
        genreWeightMap: Map<String, Double>,
        moodMatchMap: Map<String, Boolean>,
        anchorNeighbors: Map<String, Double>,
        nowMs: Long,
    ): PreparedCandidate {
        val artistKey = track.artist.trim().lowercase()
        val albumKey = track.album.trim().lowercase()
        val tKey = MusicMemoryDb.trackKey(track.artist, track.title)
        val w = artistWeights[artistKey] ?: 0.0
        val habit = habitScores[artistKey] ?: 0.0
        val stat = resolveTrackStat(track, trackStats)
        val playCount = stat?.first ?: 0
        val lastPlayed = stat?.second ?: 0L
        val isLiked = isTrackLiked(track, likedIds, likedKeys)

        val affinity = tasteMap?.trackAffinities?.get(track.id) ?: tasteMap?.trackAffinities?.get(tKey)
        val bayesianArtist = tasteMap?.artistBayesianAffinity?.get(artistKey) ?: 1.0

        // Базовый скор сочетает долгосрочный вес, байесовскую конверсию дослушиваний и привычку по времени суток
        var score = (exp((w * 0.22).coerceIn(-1.4, 1.9)) * bayesianArtist) + (habit * 0.16).coerceAtMost(1.5)
        if (isLiked) score *= 1.42

        if (affinity != null) {
            val affinityFactor = (1.0 + affinity.score * 0.14).coerceIn(0.38, 2.05)
            val completionFactor = (0.65 + affinity.completionRate * 0.65).coerceIn(0.55, 1.30)
            score *= affinityFactor * completionFactor
            if (affinity.isFatigued && settings.character != WaveCharacter.FAVORITES) {
                score *= 0.18
            }
        }

        val isRisingGem = tasteMap != null && track.id in tasteMap.risingGemIds
        val isForgottenFavorite = (tasteMap != null && track.id in tasteMap.forgottenFavoriteIds) ||
            (affinity?.isForgottenFavorite == true)

        if (isRisingGem) score *= 1.28

        anchorNeighbors[artistKey]?.let { linkStrength ->
            score *= (1.0 + linkStrength * 0.50)
        }

        val bucketKey = GenreSimilarity.resolveBucket(track.genre)?.canonical
            ?: track.genre.trim().lowercase()
        val hasExplicitGenreFilter = !settings.genreFilter.isNullOrBlank()
        if (bucketKey.isNotEmpty()) {
            tasteMap?.bucketGenreAffinity?.get(bucketKey)?.let { timeMult ->
                score *= timeMult
            }
            if (!hasExplicitGenreFilter) {
                tasteMap?.globalGenreShare?.get(bucketKey)?.let { share ->
                    // Мягкий бонус профильным жанрам пользователя в общей волне без фильтра
                    score *= (0.90 + share * 0.55).coerceIn(0.88, 1.35)
                }
                // Штрафуем жанр при скипах только если пользователь САМ явно не зафиксировал этот жанр в настройках волны
                sessionGenrePenalty[bucketKey]?.let { gp -> score *= gp }
            }
            sessionGenreBoost[bucketKey]?.let { gb -> score *= gb }
        }
        genreWeightMap[track.id]?.let { gw -> score *= gw }

        if (settings.mood != WaveMood.ANY) {
            if (moodMatchMap[track.id] == true) {
                score *= 1.50
            } else {
                score *= 0.50
            }
        }

        if (artistKey.isNotEmpty()) {
            sessionArtistPenalty[artistKey]?.let { p -> score *= p }
            sessionArtistBoost[artistKey]?.let { b -> score *= b }
        }

        // Плавная логарифмическая защита от заезженности одного и того же трека
        if (playCount > 2 && settings.character != WaveCharacter.FAVORITES) {
            score /= (1.0 + (playCount - 2) * 0.16).coerceAtMost(2.3)
        }

        val hoursAgo = if (lastPlayed > 0L) ((nowMs - lastPlayed).coerceAtLeast(0L)) / 3_600_000.0 else 999.0
        val recencyMultiplier = when {
            settings.character == WaveCharacter.FORGOTTEN -> when {
                lastPlayed > 0L && hoursAgo < 24.0 -> 0.05
                lastPlayed > 0L && hoursAgo < 48.0 -> 0.25
                lastPlayed > 0L && hoursAgo >= 120.0 -> 1.45
                lastPlayed > 0L && hoursAgo >= 72.0 -> 1.25
                else -> 1.05
            }
            lastPlayed == 0L -> 1.15
            hoursAgo < 6.0 -> 0.22
            hoursAgo < 16.0 -> 0.48
            hoursAgo < 36.0 -> 0.80
            hoursAgo > 96.0 -> 1.22
            else -> 1.0
        }

        val base = (score * recencyMultiplier).coerceAtLeast(0.04)

        val scoreCore = base * (if (isLiked) 1.55 else 1.0) * (if (bayesianArtist >= 1.15) 1.30 else 0.92)
        val scoreFlow = base * (if (isRisingGem) 1.25 else 1.0)
        val scoreRediscovery = base * when {
            isForgottenFavorite -> 2.50
            playCount > 0 && hoursAgo > 120.0 -> 2.25
            (isLiked || playCount > 0) && hoursAgo > 48.0 -> 1.85
            lastPlayed == 0L -> 1.35
            else -> 0.55
        }
        val scoreExploration = base * when {
            lastPlayed == 0L -> 2.15
            isRisingGem -> 1.85
            playCount == 1 && hoursAgo > 24.0 -> 1.55
            else -> 0.75
        }

        return PreparedCandidate(
            track = track,
            artistKey = artistKey,
            albumKey = albumKey,
            genreBucket = bucketKey,
            isLiked = isLiked,
            isRisingGem = isRisingGem,
            isForgottenFavorite = isForgottenFavorite,
            isUnplayed = lastPlayed == 0L,
            baseScoreCore = scoreCore,
            baseScoreFlow = scoreFlow,
            baseScoreRediscovery = scoreRediscovery,
            baseScoreExploration = scoreExploration,
        )
    }

    private fun pickWeightedIndex(
        candidates: List<PreparedCandidate>,
        slotRole: WaveSlotRole,
        recentArtists: ArrayDeque<String>,
        recentAlbums: ArrayDeque<String>,
        prevGenreBucket: String,
        dynamicNeighbors: Map<String, Double>,
    ): Int {
        val weights = DoubleArray(candidates.size)
        var total = 0.0

        for (i in candidates.indices) {
            val c = candidates[i]
            var s = when (slotRole) {
                WaveSlotRole.CORE_FAVORITE -> c.baseScoreCore
                WaveSlotRole.FLOW_ANCHOR -> c.baseScoreFlow
                WaveSlotRole.REDISCOVERY -> c.baseScoreRediscovery
                WaveSlotRole.EXPLORATION -> c.baseScoreExploration
            }

            // 1. Связь с предыдущим артистом в очереди (collaborative transition boost)
            if (c.artistKey.isNotEmpty() && dynamicNeighbors.isNotEmpty()) {
                val link = dynamicNeighbors[c.artistKey] ?: 0.0
                if (link > 0.0) {
                    val mult = if (slotRole == WaveSlotRole.FLOW_ANCHOR) 1.0 + link * 0.70 else 1.0 + link * 0.35
                    s *= mult
                }
            }

            // 2. Плавность жанрового потока (Mood/Genre continuity — чтобы не прыгать резко из метала в эмбиент)
            if (prevGenreBucket.isNotEmpty() && c.genreBucket.isNotEmpty()) {
                if (c.genreBucket == prevGenreBucket) {
                    s *= if (slotRole == WaveSlotRole.FLOW_ANCHOR) 1.38 else 1.15
                } else {
                    val prevBucketObj = GenreSimilarity.resolveBucket(prevGenreBucket)
                    val isCloseGenre = prevBucketObj?.neighbors?.contains(c.genreBucket) == true
                    s *= if (isCloseGenre) 1.05 else 0.78
                }
            }

            // 3. Строгое разнесение одного и того же артиста в очереди (до 6 треков окна)
            if (c.artistKey.isNotEmpty() && c.artistKey in recentArtists) {
                val distFromEnd = recentArtists.reversed().indexOf(c.artistKey)
                s *= when (distFromEnd) {
                    0 -> 0.03
                    1 -> 0.12
                    2 -> 0.28
                    3 -> 0.50
                    else -> 0.72
                }
            }

            // 4. Разнесение треков с одного альбома
            if (c.albumKey.isNotEmpty() && c.albumKey in recentAlbums) {
                val albDist = recentAlbums.reversed().indexOf(c.albumKey)
                if (albDist <= 1) s *= 0.45 else s *= 0.75
            }

            // Контролируемая температура стохастического сэмплирования (меньше шума для CORE, больше для EXPLORATION)
            val jitter = if (slotRole == WaveSlotRole.EXPLORATION) {
                0.74 + random.nextDouble() * 0.52
            } else {
                0.84 + random.nextDouble() * 0.32
            }
            s *= jitter
            val finalScore = s.coerceAtLeast(0.02)
            weights[i] = finalScore
            total += finalScore
        }

        var r = random.nextDouble() * total
        for (i in weights.indices) {
            r -= weights[i]
            if (r <= 0.0) return i
        }
        return weights.lastIndex
    }

    private data class FilteredPool(
        val pool: List<LocalTrack>,
        val fresh: List<LocalTrack>,
        val nowMs: Long,
        val artistWeights: Map<String, Double>,
        val habitScores: Map<String, Double>,
        val trackStats: Map<String, Pair<Int, Long>>,
        val likedIds: Set<String>,
        val likedKeys: Set<String>,
        val genreWeightMap: Map<String, Double>,
        val moodMatchMap: Map<String, Boolean>,
        val tasteMap: TasteMapEngine.TasteMap?,
    )

    private fun filterCandidatePool(
        allTracks: List<LocalTrack>,
        settings: WaveSettings,
        includeTasteMap: Boolean,
        cachedBlacklistedTracks: Set<String>? = null,
        cachedBlacklistedArtists: Set<String>? = null,
    ): FilteredPool {
        val blacklistedTracks = cachedBlacklistedTracks
            ?: runCatching { memoryDb.getBlacklistedTrackIds() }.getOrDefault(emptySet())
        val blacklistedArtists = cachedBlacklistedArtists
            ?: runCatching { memoryDb.getBlacklistedArtists() }.getOrDefault(emptySet())
        val artistWeights = if (includeTasteMap) {
            runCatching { memoryDb.getArtistWeights() }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        val habitScores = if (includeTasteMap) {
            runCatching { memoryDb.getHabitScores(TimeBucket.current()) }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        val trackStats = runCatching { memoryDb.getTrackPlayStats() }.getOrDefault(emptyMap())
        val needLikes = includeTasteMap ||
            settings.character == WaveCharacter.FAVORITES ||
            settings.character == WaveCharacter.FORGOTTEN
        val likedIds = if (needLikes) {
            runCatching { memoryDb.getLikedTrackIds() }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val likedKeys = if (needLikes) {
            runCatching { memoryDb.getLikedTrackKeys() }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val tasteMap = if (includeTasteMap) {
            runCatching { tasteMapEngine.getOrBuild(allTracks) }.getOrNull()
        } else {
            tasteMapEngine.peekCached()
        }
        val now = System.currentTimeMillis()

        // 1. Чёрный список треков и артистов
        var pool = allTracks.filter { t ->
            t.id !in blacklistedTracks && t.artist.trim().lowercase() !in blacklistedArtists
        }
        if (pool.isEmpty()) pool = allTracks

        // 2. Строгий языковой фильтр («Русская» / «Зарубежная»)
        pool = when (settings.languageFilter) {
            "russian" -> pool.filter { it.isRussian }
            "not-russian" -> pool.filter { !it.isRussian }
            else -> pool
        }
        if (pool.isEmpty()) {
            return FilteredPool(
                pool = emptyList(),
                fresh = emptyList(),
                nowMs = now,
                artistWeights = artistWeights,
                habitScores = habitScores,
                trackStats = trackStats,
                likedIds = likedIds,
                likedKeys = likedKeys,
                genreWeightMap = emptyMap(),
                moodMatchMap = emptyMap(),
                tasteMap = tasteMap,
            )
        }

        // 3. Строгий жанровый фильтр (например «Рок», «Поп») — применяется ДО фильтра характера,
        // чтобы «Давно не слушал» / «Новое» / «Любимое» выбирались строго внутри заданного жанра и языка!
        val targetGenre = settings.genreFilter?.trim()?.lowercase()?.removePrefix("genre:")
        val genreWeightMap = HashMap<String, Double>(pool.size)
        if (!targetGenre.isNullOrBlank()) {
            val exactMatches = mutableListOf<LocalTrack>()
            for (t in pool) {
                val w = GenreSimilarity.matchWeight(t, targetGenre)
                if (w >= 1.0) {
                    exactMatches += t
                    genreWeightMap[t.id] = 1.0
                }
            }
            if (exactMatches.isEmpty()) {
                return FilteredPool(
                    pool = emptyList(),
                    fresh = emptyList(),
                    nowMs = now,
                    artistWeights = artistWeights,
                    habitScores = habitScores,
                    trackStats = trackStats,
                    likedIds = likedIds,
                    likedKeys = likedKeys,
                    genreWeightMap = emptyMap(),
                    moodMatchMap = emptyMap(),
                    tasteMap = tasteMap,
                )
            }
            pool = exactMatches
        }

        // 4. Фильтр настроения («Бодрое» / «Спокойное» / «Тяжёлое»)
        val moodMatchMap = HashMap<String, Boolean>(pool.size)
        if (settings.mood != WaveMood.ANY) {
            val hasExplicitGenre = !targetGenre.isNullOrBlank()
            for (t in pool) {
                moodMatchMap[t.id] = matchesMood(t, settings.mood, hasExplicitGenre)
            }
            val moodPool = pool.filter { moodMatchMap[it.id] == true }
            if (moodPool.isNotEmpty()) {
                pool = moodPool
            }
        }

        // 5. Строгий фильтр характера волны («Всё подряд» / «Любимое» / «Давно не слушал» / «Новое»)
        val fiveDaysAgo = now - 5L * 24L * 3600L * 1000L
        val twoDaysAgo = now - 2L * 24L * 3600L * 1000L
        val sixHoursAgo = now - 6L * 3600L * 1000L

        pool = when (settings.character) {
            WaveCharacter.ALL -> pool
            WaveCharacter.FAVORITES -> pool.filter { t -> isTrackLiked(t, likedIds, likedKeys) }
            WaveCharacter.FORGOTTEN -> {
                // Tier 1: треки из истории или лайков, которые реально слушали раньше и не включали >= 5 дней (или >= 2 дней)
                val tier1FiveDays = pool.filter { t ->
                    val stat = resolveTrackStat(t, trackStats)
                    val plays = stat?.first ?: 0
                    val lastTs = stat?.second ?: 0L
                    (plays > 0 && lastTs in 1 until fiveDaysAgo) ||
                        (isTrackLiked(t, likedIds, likedKeys) && (lastTs == 0L || lastTs < fiveDaysAgo))
                }
                val tier1TwoDays = if (tier1FiveDays.size >= 5) {
                    tier1FiveDays
                } else {
                    pool.filter { t ->
                        val stat = resolveTrackStat(t, trackStats)
                        val plays = stat?.first ?: 0
                        val lastTs = stat?.second ?: 0L
                        (plays > 0 && lastTs in 1 until twoDaysAgo) ||
                            (isTrackLiked(t, likedIds, likedKeys) && (lastTs == 0L || lastTs < twoDaysAgo))
                    }
                }
                // Tier 2: если в БД приложения ещё мало старой истории по этому жанру, берём все треки этого жанра/языка
                // из медиатеки, которые НЕ включались за последние 48 часов (давно лежащие на телефоне треки)
                if (tier1TwoDays.size >= 8) {
                    tier1TwoDays
                } else {
                    val notPlayed48h = pool.filter { t ->
                        val lastTs = resolveTrackStat(t, trackStats)?.second ?: 0L
                        lastTs == 0L || lastTs < twoDaysAgo
                    }
                    notPlayed48h.ifEmpty {
                        pool.filter { t ->
                            val lastTs = resolveTrackStat(t, trackStats)?.second ?: 0L
                            lastTs == 0L || lastTs < sixHoursAgo
                        }
                    }
                }
            }
            WaveCharacter.NEW -> {
                val neverPlayed = pool.filter { t -> (resolveTrackStat(t, trackStats)?.first ?: 0) == 0 }
                neverPlayed.ifEmpty {
                    pool.filter { t ->
                        val stat = resolveTrackStat(t, trackStats)
                        val plays = stat?.first ?: 0
                        val lastTs = stat?.second ?: 0L
                        plays <= 1 && (lastTs == 0L || lastTs < twoDaysAgo)
                    }
                }
            }
        }
        if (pool.isEmpty()) {
            return FilteredPool(
                pool = emptyList(),
                fresh = emptyList(),
                nowMs = now,
                artistWeights = artistWeights,
                habitScores = habitScores,
                trackStats = trackStats,
                likedIds = likedIds,
                likedKeys = likedKeys,
                genreWeightMap = emptyMap(),
                moodMatchMap = emptyMap(),
                tasteMap = tasteMap,
            )
        }

        val fresh = coordinator.filterLocalCandidates(
            candidates = pool,
            settings = settings,
            trackStats = trackStats,
            blacklistedTracks = blacklistedTracks,
            blacklistedArtists = blacklistedArtists,
            nowMs = now,
        ).ifEmpty { pool }

        return FilteredPool(
            pool = pool,
            fresh = fresh,
            nowMs = now,
            artistWeights = artistWeights,
            habitScores = habitScores,
            trackStats = trackStats,
            likedIds = likedIds,
            likedKeys = likedKeys,
            genreWeightMap = genreWeightMap,
            moodMatchMap = moodMatchMap,
            tasteMap = tasteMap,
        )
    }

    private fun resolveTrackStat(
        track: LocalTrack,
        trackStats: Map<String, Pair<Int, Long>>,
    ): Pair<Int, Long>? {
        trackStats[track.id]?.let { return it }
        val key = MusicMemoryDb.trackKey(track.artist, track.title)
        if (key.isNotEmpty()) {
            trackStats[key]?.let { return it }
        }
        return null
    }

    private fun isTrackLiked(
        track: LocalTrack,
        likedIds: Set<String>,
        likedKeys: Set<String>,
    ): Boolean {
        val key = MusicMemoryDb.trackKey(track.artist, track.title)
        return track.id in likedIds ||
            "ya_${track.id}" in likedIds ||
            (key.isNotEmpty() && key in likedKeys)
    }

    private fun matchesMood(
        track: LocalTrack,
        mood: WaveMood,
        hasExplicitGenre: Boolean = false,
    ): Boolean {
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
}