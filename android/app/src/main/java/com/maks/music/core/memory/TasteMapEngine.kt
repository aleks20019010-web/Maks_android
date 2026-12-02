package com.maks.music.core.memory

import com.maks.music.core.TimeBucket
import com.maks.music.media.GenreSimilarity
import com.maks.music.media.LocalTrack
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Многофакторная карта вкуса пользователя (по образцу стриминговых рекомендательных систем):
 * - Байесовская оценка симпатии к артисту (с учётом доли дослушиваний, лайков, ранних/поздних скипов);
 * - Индивидуальная симпатия к треку с экспоненциальным затуханием, учётом кривой усталости (fatigue)
 *   и обнаружением «восходящих хитов» (rising gems) и «забытых фаворитов» (rediscovery);
 * - Контекстная матрица жанров по времени суток (утро / день / вечер / ночь);
 * - Двунаправленный граф совместного прослушивания артистов (collaborative co-listening graph)
 *   по реальным сессиям и совпадению жанровых кластеров.
 */
class TasteMapEngine(
    private val memoryDb: MusicMemoryDb,
    private val windowDays: Int = 45,
    private val maxEvents: Int = 2_000,
) {
    data class TrackAffinity(
        val score: Double,
        val completionRate: Double,
        val isFatigued: Boolean,
        val isForgottenFavorite: Boolean = false,
    )

    data class TasteMap(
        val trackAffinities: Map<String, TrackAffinity> = emptyMap(),
        val artistBayesianAffinity: Map<String, Double> = emptyMap(),
        val bucketGenreAffinity: Map<String, Double> = emptyMap(),
        val globalGenreShare: Map<String, Double> = emptyMap(),
        val relatedArtists: Map<String, Map<String, Double>> = emptyMap(),
        val risingGemIds: Set<String> = emptySet(),
        val forgottenFavoriteIds: Set<String> = emptySet(),
    )

    @Volatile
    private var cachedKey: String? = null

    @Volatile
    private var cachedMap: TasteMap? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    fun invalidate() {
        cachedKey = null
        cachedMap = null
        cachedAtMs = 0L
    }

    fun getOrBuild(tracks: List<LocalTrack>): TasteMap {
        if (tracks.isEmpty()) return TasteMap()
        val now = System.currentTimeMillis()
        val bucket = TimeBucket.current()
        val key = buildCacheKey(tracks, bucket)
        val existing = cachedMap
        if (cachedKey == key && existing != null && (now - cachedAtMs) < 90_000L) {
            return existing
        }
        val built = buildInternal(tracks, bucket, now)
        cachedKey = key
        cachedMap = built
        cachedAtMs = now
        return built
    }

    private fun buildCacheKey(tracks: List<LocalTrack>, bucket: String): String {
        var h = 17
        for (t in tracks) {
            h = 31 * h + t.id.hashCode()
            h = 31 * h + t.genre.hashCode()
        }
        val likedCount = runCatching { memoryDb.getLikedTrackKeys().size }.getOrDefault(0)
        val bannedCount = runCatching { memoryDb.getBlacklistedTrackIds().size }.getOrDefault(0)
        return "${tracks.size}:$h:$bucket:$likedCount:$bannedCount"
    }

    private fun bucketForTs(ts: Long): String {
        val hour = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.HOUR_OF_DAY)
        return TimeBucket.bucketForHour(hour)
    }

    private fun buildInternal(tracks: List<LocalTrack>, bucket: String, now: Long): TasteMap {
        val sinceMs = now - windowDays.toLong() * 24L * 3600L * 1000L

        val statsById = runCatching { memoryDb.getTrackPlayStats() }.getOrDefault(emptyMap())
        val likedKeys = runCatching { memoryDb.getLikedTrackKeys() }.getOrDefault(emptySet())
        val likedIds = runCatching { memoryDb.getLikedTrackIds() }.getOrDefault(emptySet())
        val artistStats = runCatching { memoryDb.getArtistStatsMap() }.getOrDefault(emptyMap())
        val recentEvents = runCatching { memoryDb.getEventsSince(sinceMs, maxEvents) }.getOrDefault(emptyList())

        val trackById = HashMap<String, LocalTrack>(tracks.size * 2)
        val trackByKey = HashMap<String, LocalTrack>(tracks.size * 2)
        val artistsByGenreBucket = HashMap<String, MutableSet<String>>()

        for (t in tracks) {
            trackById[t.id] = t
            trackById["ya_${t.id}"] = t
            val k = MusicMemoryDb.trackKey(t.artist, t.title)
            if (k.isNotEmpty() && k !in trackByKey) {
                trackByKey[k] = t
            }
            val gBucket = GenreSimilarity.resolveBucket(t.genre)?.canonical.orEmpty()
            val aKey = t.artist.trim().lowercase()
            if (gBucket.isNotEmpty() && aKey.isNotEmpty()) {
                artistsByGenreBucket.getOrPut(gBucket) { HashSet() }.add(aKey)
            }
        }

        // 1. Байесовская симпатия к артисту с Laplace-сглаживанием (prior: 2 прослушивания со средним успехом 0.55)
        val artistBayesian = HashMap<String, Double>(artistStats.size + 32)
        for ((aKey, st) in artistStats) {
            val totalTrials = (st.finishes + st.skips + st.likes * 2 + st.dislikes * 2).coerceAtLeast(1)
            val positiveTrials = st.finishes + st.likes * 2.4
            val bayesianSuccess = (positiveTrials + 2.0 * 0.58) / (totalTrials + 2.0)
            val weightBoost = (st.weight * 0.08).coerceIn(-0.45, 0.75)
            val ageDays = if (st.lastTs > 0L) ((now - st.lastTs).coerceAtLeast(0L)) / 86_400_000.0 else 15.0
            val recencyRetention = 0.75 + 0.25 * exp(-ageDays / 30.0)
            // Нормированный множитель артиста в диапазоне [0.30 .. 2.25]
            artistBayesian[aKey] = ((0.55 + bayesianSuccess * 0.95 + weightBoost) * recencyRetention)
                .coerceIn(0.30, 2.25)
        }

        val rawScores = HashMap<String, Double>(tracks.size)
        val finishCounts = HashMap<String, Int>()
        val skipCounts = HashMap<String, Int>()
        val recent24hPlays = HashMap<String, Int>()
        val bucketGenreRaw = HashMap<String, Double>()
        val globalGenrePositive = HashMap<String, Double>()
        val artistCoPlay = HashMap<String, HashMap<String, Double>>()

        // Окно недавних позитивных артистов в рамках одной сессии (до 25 минут между треками)
        val sessionPositiveWindow = ArrayDeque<Pair<String, Long>>()

        for (ev in recentEvents) {
            val type = ev.type.lowercase()
            val ts = ev.timestampMs.takeIf { it > 0L } ?: now
            val ageDays = ((now - ts).coerceAtLeast(0L)) / 86_400_000.0
            val decay = exp(-ageDays / 16.0)

            val skipRatio = ev.extra.toDoubleOrNull()
            val delta = when {
                type.contains("like") && !type.contains("dislike") -> 2.45
                type.contains("finish") -> 1.25
                type.contains("dislike") -> -3.20
                type.contains("skip") -> {
                    when {
                        skipRatio != null && skipRatio < 0.12 -> -1.75
                        skipRatio != null && skipRatio >= 0.55 -> -0.30
                        ev.durationSec in 1..9 -> -1.70
                        ev.durationSec >= 95 -> -0.35
                        else -> -1.15
                    }
                }
                type.contains("play_start") -> 0.20
                else -> 0.15
            } * decay

            val matched = trackById[ev.trackId] ?: trackByKey[MusicMemoryDb.trackKey(ev.artist, ev.title)]
            val key = matched?.id ?: MusicMemoryDb.trackKey(ev.artist, ev.title).takeIf { it.isNotEmpty() } ?: ev.trackId
            if (key.isNotEmpty()) {
                rawScores[key] = ((rawScores[key] ?: 0.0) + delta).coerceIn(-7.0, 14.0)
                if (type.contains("finish") || (type.contains("like") && !type.contains("dislike"))) {
                    finishCounts[key] = (finishCounts[key] ?: 0) + 1
                } else if (type.contains("skip") && (skipRatio == null || skipRatio < 0.50)) {
                    skipCounts[key] = (skipCounts[key] ?: 0) + 1
                }
                if ((now - ts) <= 24L * 3_600_000L && (type.contains("play_start") || type.contains("finish"))) {
                    recent24hPlays[key] = (recent24hPlays[key] ?: 0) + 1
                }
            }

            val gBucket = matched?.genre
                ?.let { GenreSimilarity.resolveBucket(it)?.canonical }
                ?.takeIf { it.isNotEmpty() }
            if (gBucket != null) {
                val evBucket = ev.timeBucket.ifBlank { bucketForTs(ts) }
                val timeWeight = if (evBucket == bucket) 1.40 else 0.70
                bucketGenreRaw[gBucket] = (bucketGenreRaw[gBucket] ?: 0.0) + delta * timeWeight
                if (delta > 0.0) {
                    globalGenrePositive[gBucket] = (globalGenrePositive[gBucket] ?: 0.0) + delta
                }
            }

            // Граф совместного прослушивания артистов (двунаправленный, окно 25 минут)
            val aKey = ev.artist.trim().lowercase()
            if (aKey.isNotEmpty() && delta >= 0.4) {
                while (sessionPositiveWindow.isNotEmpty() && (ts - sessionPositiveWindow.first().second) > 25L * 60_000L) {
                    sessionPositiveWindow.removeFirst()
                }
                var distance = sessionPositiveWindow.size
                for ((prevArtist, _) in sessionPositiveWindow) {
                    if (prevArtist != aKey) {
                        val proximityWeight = (1.0 / (1.0 + distance * 0.45)) * delta * 0.55
                        val forward = artistCoPlay.getOrPut(prevArtist) { HashMap() }
                        forward[aKey] = ((forward[aKey] ?: 0.0) + proximityWeight).coerceAtMost(3.5)
                        val backward = artistCoPlay.getOrPut(aKey) { HashMap() }
                        backward[prevArtist] = ((backward[prevArtist] ?: 0.0) + proximityWeight * 0.85).coerceAtMost(3.5)
                    }
                    distance--
                }
                sessionPositiveWindow.removeAll { it.first == aKey }
                sessionPositiveWindow.addLast(aKey to ts)
                while (sessionPositiveWindow.size > 5) sessionPositiveWindow.removeFirst()
            } else if (aKey.isNotEmpty() && delta <= -1.0) {
                // Если артиста скипнули сразу после предыдущего — ослабляем связь между ними
                val lastPositive = sessionPositiveWindow.lastOrNull()?.first
                if (lastPositive != null && lastPositive != aKey) {
                    artistCoPlay[lastPositive]?.computeIfPresent(aKey) { _, v -> (v - 0.35).coerceAtLeast(0.0) }
                }
            }
        }

        // Дополняем граф связей артистами одного жанра с высоким рейтингом (content-based similarity)
        for ((_, sameGenreArtists) in artistsByGenreBucket) {
            if (sameGenreArtists.size < 2) continue
            val topInGenre = sameGenreArtists
                .filter { (artistBayesian[it] ?: 1.0) >= 1.05 }
                .take(18)
            for (a1 in topInGenre) {
                val map1 = artistCoPlay.getOrPut(a1) { HashMap() }
                for (a2 in topInGenre) {
                    if (a1 != a2) {
                        map1[a2] = maxOf(map1[a2] ?: 0.0, 0.35)
                    }
                }
            }
        }

        val affinities = HashMap<String, TrackAffinity>(tracks.size)
        val risingGems = HashSet<String>()
        val forgottenFavorites = HashSet<String>()

        for (t in tracks) {
            val tKey = MusicMemoryDb.trackKey(t.artist, t.title)
            val isLiked = t.id in likedIds || "ya_${t.id}" in likedIds || (tKey.isNotEmpty() && tKey in likedKeys)
            val stat = statsById[t.id]
            val plays = stat?.first ?: 0
            val lastPlay = stat?.second ?: 0L
            val hoursSincePlay = if (lastPlay > 0L) ((now - lastPlay).coerceAtLeast(0L)) / 3_600_000.0 else 999.0

            val fCnt = finishCounts[t.id] ?: finishCounts[tKey] ?: 0
            val sCnt = skipCounts[t.id] ?: skipCounts[tKey] ?: 0
            // Байесовский completion rate трека
            val completionRate = ((fCnt + if (isLiked) 1.5 else 0.7) / (fCnt + sCnt + 1.4)).coerceIn(0.08, 1.0)

            var score = rawScores[t.id] ?: rawScores[tKey] ?: 0.0
            if (isLiked && score < 1.6) {
                score = (score + 1.8).coerceAtLeast(1.6)
            }

            // Усталость от трека (burnout): если трек крутился >= 2 раз за 12ч или >= 3 раз за 24ч
            val plays24h = recent24hPlays[t.id] ?: 0
            val fatigued = (plays24h >= 2 && hoursSincePlay < 10.0) ||
                (plays24h >= 3 && hoursSincePlay < 22.0) ||
                (plays >= 5 && hoursSincePlay < 16.0)

            // Забытый фаворит (rediscovery): любимый или высокий рейтинг, но не играл > 5 дней
            val isForgottenFav = (isLiked || score >= 2.0 || completionRate >= 0.78 && plays >= 2) &&
                hoursSincePlay >= 120.0

            if (isForgottenFav) {
                forgottenFavorites += t.id
            }
            if ((score >= 1.5 || isLiked) && plays in 1..3 && !fatigued && completionRate >= 0.70) {
                risingGems += t.id
            }

            if (score != 0.0 || isLiked || plays > 0) {
                affinities[t.id] = TrackAffinity(
                    score = score,
                    completionRate = completionRate,
                    isFatigued = fatigued,
                    isForgottenFavorite = isForgottenFav,
                )
            }
        }

        val bucketGenreMult = HashMap<String, Double>(bucketGenreRaw.size)
        for ((g, raw) in bucketGenreRaw) {
            val norm = (raw / (1.0 + ln(1.0 + abs(raw)))).coerceIn(-0.45, 0.60)
            bucketGenreMult[g] = (1.0 + norm).coerceIn(0.60, 1.55)
        }

        val totalPositiveGenre = globalGenrePositive.values.sum().coerceAtLeast(1.0)
        val genreShare = globalGenrePositive.mapValues { (_, v) ->
            (v / totalPositiveGenre).coerceIn(0.02, 0.85)
        }

        return TasteMap(
            trackAffinities = affinities,
            artistBayesianAffinity = artistBayesian,
            bucketGenreAffinity = bucketGenreMult,
            globalGenreShare = genreShare,
            relatedArtists = artistCoPlay,
            risingGemIds = risingGems,
            forgottenFavoriteIds = forgottenFavorites,
        )
    }
}