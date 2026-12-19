package com.maks.music.media

import com.maks.music.core.TimeBucket
import com.maks.music.core.memory.MusicMemoryDb
import java.util.Calendar
import kotlin.random.Random

data class SmartMix(
    val id: String,
    val title: String,
    val subtitle: String,
    val badge: String,
    val accentHex: Long,
    val tracks: List<LocalTrack>,
)

object SmartMixGenerator {

    private const val MAX_MIX_SIZE = 32
    private const val FORGOTTEN_THRESHOLD_MS = 10L * 86_400_000L

    private val ENERGETIC_GENRE_HINTS = listOf(
        "rock", "rusrock", "metal", "punk", "electronic", "dnb", "dance", "edm",
        "house", "techno", "rap", "hip-hop", "pop", "рок", "метал", "электрон", "рэп", "панк"
    )
    private val CALM_GENRE_HINTS = listOf(
        "ambient", "classical", "jazz", "blues", "lofi", "lo-fi", "chill",
        "acoustic", "indie", "folk", "bard", "классик", "джаз", "эмбиент", "инди", "бард"
    )

    fun generate(
        allTracks: List<LocalTrack>,
        trackMetrics: Map<String, MusicMemoryDb.TrackPlayMetric>,
        artistWeights: Map<String, Double>,
        likedTrackIds: Set<String>,
        likedKeys: Set<String>,
        blacklistedTrackIds: Set<String> = emptySet(),
        blacklistedArtistKeys: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
    ): List<SmartMix> {
        if (allTracks.isEmpty()) return emptyList()

        val eligible = allTracks.filter { track ->
            track.id !in blacklistedTrackIds &&
                track.artist.trim().lowercase() !in blacklistedArtistKeys
        }
        if (eligible.isEmpty()) return emptyList()

        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val daySeed = cal.get(Calendar.YEAR) * 400 + cal.get(Calendar.DAY_OF_YEAR)
        val currentBucket = TimeBucket.bucketForHour(hour).lowercase()

        fun metricFor(t: LocalTrack): MusicMemoryDb.TrackPlayMetric? {
            val k = MusicMemoryDb.likeKey(t.id, t.artist, t.title)
            return trackMetrics[k] ?: trackMetrics["id::${t.id}"]
        }

        fun isLiked(t: LocalTrack): Boolean {
            if (t.id in likedTrackIds) return true
            val k = MusicMemoryDb.likeKey(t.id, t.artist, t.title)
            return k in likedKeys
        }

        fun artistWeightFor(t: LocalTrack): Double {
            val ak = t.artist.trim().lowercase()
            return if (ak.isEmpty()) 0.0 else (artistWeights[ak] ?: 0.0)
        }

        val mixes = ArrayList<SmartMix>()

        // 1. Микс дня (адаптация под текущее время суток + вкусы + дневная ротация)
        val (dailyTitle, dailyAccent) = when (currentBucket) {
            "morning" -> "Утренний заряд" to 0xFFFF9F43L
            "day" -> "Дневной ритм" to 0xFF00E5FFL
            "evening" -> "Вечерний вайб" to 0xFF9D4EDDL
            else -> "Ночная волна" to 0xFF5A67D8L
        }
        val dailyScored = eligible.sortedByDescending { track ->
            val m = metricFor(track)
            val bucketHits = (m?.bucketCounts?.get(currentBucket) ?: 0).toDouble()
            val affinity = artistWeightFor(track).coerceIn(-3.0, 8.0)
            val likeBonus = if (isLiked(track)) 2.4 else 0.0
            val skipPenalty = ((m?.skips ?: 0) * 1.1)
            val dailyJitter = (((track.id.hashCode() * 31) xor daySeed) and 0xFF) / 255.0 * 1.8
            bucketHits * 1.6 + affinity + likeBonus + dailyJitter - skipPenalty
        }
        val dailyTracks = diversifyByArtist(dailyScored, MAX_MIX_SIZE, maxPerArtist = 2)
        if (dailyTracks.isNotEmpty()) {
            mixes += SmartMix(
                id = "daily_mix",
                title = dailyTitle,
                subtitle = "${dailyTracks.size} треков · Подобрано на сегодня",
                badge = "МИКС ДНЯ",
                accentHex = dailyAccent,
                tracks = dailyTracks,
            )
        }

        // 2. На повторе (самые часто дослушиваемые треки)
        val repeated = eligible
            .mapNotNull { track ->
                val m = metricFor(track) ?: return@mapNotNull null
                val score = m.plays + m.finishes * 2 - m.skips
                if (m.plays <= 0 && m.finishes <= 0) null else track to score
            }
            .sortedByDescending { it.second }
            .map { it.first }
        val onRepeatTracks = diversifyByArtist(repeated, MAX_MIX_SIZE, maxPerArtist = 3)
        if (onRepeatTracks.size >= 3) {
            mixes += SmartMix(
                id = "on_repeat",
                title = "На повторе",
                subtitle = "${onRepeatTracks.size} треков · Ваши частые хиты",
                badge = "ХИТЫ",
                accentHex = 0xFFFF3366L,
                tracks = onRepeatTracks,
            )
        }

        // 3. Забытые сокровища (любимые или близкие по вкусу, не игравшие >= 10 дней)
        val forgotten = eligible
            .filter { track ->
                val likedOrAffinity = isLiked(track) || artistWeightFor(track) > 0.5
                if (!likedOrAffinity) return@filter false
                val lastAt = metricFor(track)?.lastPlayedAt ?: 0L
                lastAt == 0L || (nowMs - lastAt) >= FORGOTTEN_THRESHOLD_MS
            }
            .sortedByDescending { track ->
                val likeScore = if (isLiked(track)) 4.0 else 0.0
                val aff = artistWeightFor(track)
                val lastAt = metricFor(track)?.lastPlayedAt ?: 0L
                val ageBonus = if (lastAt == 0L) 2.5 else 1.5
                likeScore + aff + ageBonus
            }
        val forgottenTracks = diversifyByArtist(forgotten, MAX_MIX_SIZE, maxPerArtist = 3)
        if (forgottenTracks.size >= 3) {
            mixes += SmartMix(
                id = "forgotten_hits",
                title = "Забытые хиты",
                subtitle = "${forgottenTracks.size} треков · Давно не звучали",
                badge = "НОСТАЛЬГИЯ",
                accentHex = 0xFFF59E0BL,
                tracks = forgottenTracks,
            )
        }

        // 4. Новые открытия (треки из библиотеки без прослушиваний)
        val unheard = eligible
            .filter { track ->
                val m = metricFor(track)
                (m == null || m.plays == 0) && !isLiked(track)
            }
            .shuffled(Random(daySeed + 17))
        val discoveryTracks = diversifyByArtist(unheard, MAX_MIX_SIZE, maxPerArtist = 2)
        if (discoveryTracks.size >= 4) {
            mixes += SmartMix(
                id = "fresh_discoveries",
                title = "Новые открытия",
                subtitle = "${discoveryTracks.size} треков · Ещё не звучали",
                badge = "СВЕЖЕЕ",
                accentHex = 0xFF10B981L,
                tracks = discoveryTracks,
            )
        }

        // 5. Энергичный драйв / Спокойный фокус по жанрам библиотеки
        val energeticPool = eligible.filter { t ->
            val g = t.genre.lowercase()
            g.isNotBlank() && ENERGETIC_GENRE_HINTS.any { it in g }
        }.shuffled(Random(daySeed + 31))
        val energeticTracks = diversifyByArtist(energeticPool, MAX_MIX_SIZE, maxPerArtist = 3)
        if (energeticTracks.size >= 4) {
            mixes += SmartMix(
                id = "energetic_drive",
                title = "Энергичный драйв",
                subtitle = "${energeticTracks.size} треков · Рок, бит и темп",
                badge = "ДРАЙВ",
                accentHex = 0xFFEC4899L,
                tracks = energeticTracks,
            )
        }

        val calmPool = eligible.filter { t ->
            val g = t.genre.lowercase()
            g.isNotBlank() && CALM_GENRE_HINTS.any { it in g }
        }.shuffled(Random(daySeed + 47))
        val calmTracks = diversifyByArtist(calmPool, MAX_MIX_SIZE, maxPerArtist = 3)
        if (calmTracks.size >= 4) {
            mixes += SmartMix(
                id = "calm_focus",
                title = "Спокойный фокус",
                subtitle = "${calmTracks.size} треков · Лёгкий фон",
                badge = "ФОКУС",
                accentHex = 0xFF38BDF8L,
                tracks = calmTracks,
            )
        }

        return mixes
    }

    private fun diversifyByArtist(
        candidates: List<LocalTrack>,
        limit: Int,
        maxPerArtist: Int,
    ): List<LocalTrack> {
        if (candidates.isEmpty()) return emptyList()
        val counts = HashMap<String, Int>()
        val selected = ArrayList<LocalTrack>(minOf(limit, candidates.size))
        val overflow = ArrayList<LocalTrack>()
        for (track in candidates) {
            if (selected.size >= limit) break
            val ak = track.artist.trim().lowercase().ifEmpty { "_unknown_" }
            val currentCount = counts[ak] ?: 0
            if (currentCount < maxPerArtist) {
                counts[ak] = currentCount + 1
                selected += track
            } else {
                overflow += track
            }
        }
        if (selected.size < limit && overflow.isNotEmpty()) {
            for (track in overflow) {
                if (selected.size >= limit) break
                selected += track
            }
        }
        return selected
    }
}
