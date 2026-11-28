package com.maks.music.core.memory

import com.maks.music.core.TimeBucket
import com.maks.music.media.GenreSimilarity
import com.maks.music.media.LocalTrack
import java.util.Calendar
import kotlin.math.exp
import kotlin.math.ln

class TasteMapEngine(
    private val memoryDb: MusicMemoryDb,
    private val windowDays: Int = 35,
    private val maxEvents: Int = 1_500,
) {
    data class TrackAffinity(
        val score: Double,
        val isFatigued: Boolean,
    )

    data class TasteMap(
        val trackAffinities: Map<String, TrackAffinity> = emptyMap(),
        val bucketGenreAffinity: Map<String, Double> = emptyMap(),
        val relatedArtists: Map<String, Map<String, Double>> = emptyMap(),
        val risingGemIds: Set<String> = emptySet(),
    )

    @Volatile
    private var cachedKey: String? = null

    @Volatile
    private var cachedMap: TasteMap? = null

    fun invalidate() {
        cachedKey = null
        cachedMap = null
    }

    fun getOrBuild(tracks: List<LocalTrack>): TasteMap {
        if (tracks.isEmpty()) return TasteMap()
        val bucket = TimeBucket.current()
        val key = buildCacheKey(tracks, bucket)
        val existing = cachedMap
        if (cachedKey == key && existing != null) {
            return existing
        }
        val built = buildInternal(tracks, bucket)
        cachedKey = key
        cachedMap = built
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

    private fun buildInternal(tracks: List<LocalTrack>, bucket: String): TasteMap {
        val now = System.currentTimeMillis()
        val sinceMs = now - windowDays.toLong() * 24L * 3600L * 1000L

        val statsById = runCatching { memoryDb.getTrackPlayStats() }.getOrDefault(emptyMap())
        val likedKeys = runCatching { memoryDb.getLikedTrackKeys() }.getOrDefault(emptySet())

        val trackById = HashMap<String, LocalTrack>(tracks.size)
        val trackByKey = HashMap<String, LocalTrack>(tracks.size)
        for (t in tracks) {
            trackById[t.id] = t
            val k = MusicMemoryDb.trackKey(t.artist, t.title)
            if (k.isNotEmpty() && k !in trackByKey) {
                trackByKey[k] = t
            }
        }

        val affinities = HashMap<String, TrackAffinity>(tracks.size)
        val risingGems = HashSet<String>()
        val bucketGenreRaw = HashMap<String, Double>()
        val artistCoPlay = HashMap<String, HashMap<String, Double>>()
        var prevArtistKey: String? = null
        var prevArtistTs = 0L

        val recentEvents = runCatching {
            val method = memoryDb.javaClass.methods.firstOrNull { m ->
                (m.name == "getEventsSince" || m.name == "getRecentEvents") && m.parameterCount <= 2
            }
            @Suppress("UNCHECKED_CAST")
            when (method?.parameterCount) {
                2 -> method.invoke(memoryDb, sinceMs, maxEvents) as? List<*>
                1 -> method.invoke(memoryDb, maxEvents) as? List<*>
                else -> null
            }.orEmpty()
        }.getOrDefault(emptyList())

        for (ev in recentEvents.takeLast(maxEvents)) {
            val evObj = ev ?: continue
            val cls = evObj.javaClass
            val type = runCatching { cls.getMethod("getType").invoke(evObj)?.toString() }.getOrNull().orEmpty()
            val trackId = runCatching { cls.getMethod("getTrackId").invoke(evObj)?.toString() }.getOrNull().orEmpty()
            val artist = runCatching { cls.getMethod("getArtist").invoke(evObj)?.toString() }.getOrNull().orEmpty()
            val title = runCatching { cls.getMethod("getTitle").invoke(evObj)?.toString() }.getOrNull().orEmpty()
            val ts = runCatching {
                (cls.getMethod("getTimestampMs").invoke(evObj) as? Number)?.toLong()
            }.getOrNull() ?: now

            val ageDays = ((now - ts).coerceAtLeast(0L)) / 86_400_000.0
            val decay = exp(-ageDays / 14.0)
            val delta = when {
                type.contains("LIKE", ignoreCase = true) -> 2.2
                type.contains("FINISH", ignoreCase = true) -> 1.1
                type.contains("SKIP", ignoreCase = true) -> -1.3
                type.contains("DISLIKE", ignoreCase = true) -> -3.0
                else -> 0.25
            } * decay

            val matched = trackById[trackId] ?: trackByKey[MusicMemoryDb.trackKey(artist, title)]
            val key = matched?.id ?: MusicMemoryDb.trackKey(artist, title).takeIf { it.isNotEmpty() } ?: trackId
            if (key.isNotEmpty()) {
                val prevAff = affinities[key]
                val nextScore = ((prevAff?.score ?: 0.0) + delta).coerceIn(-6.0, 12.0)
                val stat = matched?.let { statsById[it.id] }
                val plays = stat?.first ?: 0
                val lastPlay = stat?.second ?: 0L
                val hoursSincePlay = if (lastPlay > 0L) ((now - lastPlay).coerceAtLeast(0L)) / 3_600_000.0 else 999.0
                val fatigued = plays >= 3 && hoursSincePlay < 18.0
                affinities[key] = TrackAffinity(score = nextScore, isFatigued = fatigued)

                if (matched != null && nextScore >= 1.8 && plays <= 2) {
                    risingGems += matched.id
                }
            }

            val gBucket = matched?.genre
                ?.let { GenreSimilarity.resolveBucket(it)?.canonical }
                ?.takeIf { it.isNotEmpty() }
            if (gBucket != null) {
                val timeWeight = if (bucketForTs(ts) == bucket) 1.35 else 0.75
                bucketGenreRaw[gBucket] = (bucketGenreRaw[gBucket] ?: 0.0) + delta * timeWeight
            }

            val aKey = artist.trim().lowercase()
            if (aKey.isNotEmpty() && delta > 0.0) {
                val prevA = prevArtistKey
                if (prevA != null && prevA != aKey && (ts - prevArtistTs) in 1L..20L * 60L * 1000L) {
                    val mapForPrev = artistCoPlay.getOrPut(prevA) { HashMap() }
                    mapForPrev[aKey] = ((mapForPrev[aKey] ?: 0.0) + delta * 0.5).coerceAtMost(3.0)
                }
                prevArtistKey = aKey
                prevArtistTs = ts
            }
        }

        for (t in tracks) {
            val tKey = MusicMemoryDb.trackKey(t.artist, t.title)
            if (tKey.isNotEmpty() && tKey in likedKeys && t.id !in affinities) {
                affinities[t.id] = TrackAffinity(score = 1.5, isFatigued = false)
            }
        }

        val bucketGenreMult = HashMap<String, Double>(bucketGenreRaw.size)
        for ((g, raw) in bucketGenreRaw) {
            val norm = (raw / (1.0 + ln(1.0 + kotlin.math.abs(raw)))).coerceIn(-0.45, 0.55)
            bucketGenreMult[g] = (1.0 + norm).coerceIn(0.65, 1.45)
        }

        return TasteMap(
            trackAffinities = affinities,
            bucketGenreAffinity = bucketGenreMult,
            relatedArtists = artistCoPlay,
            risingGemIds = risingGems,
        )
    }
}