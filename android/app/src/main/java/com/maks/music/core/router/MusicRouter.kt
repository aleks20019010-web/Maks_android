package com.maks.music.core.router

import com.maks.music.core.nlu.DecisionAction
import com.maks.music.core.nlu.NluContext
import com.maks.music.core.nlu.NluPipeline
import com.maks.music.core.nlu.PendingCommand
import com.maks.music.core.nlu.VolumeParser
import com.maks.music.core.personality.MaksReply
import com.maks.music.core.personality.PersonalityEngine
import com.maks.music.media.LocalMusicController
import kotlin.random.Random

class MusicRouter(
    private val pipeline: NluPipeline,
    private val volumeParser: VolumeParser,
    private val nluContext: NluContext,
    private val personality: PersonalityEngine,
    private val music: LocalMusicController,
    private val onReply: (userText: String?, reply: MaksReply) -> Unit,
    private val onStatusBanner: ((String) -> Unit)? = null,
) {
    private var nextCommandsUntilRemark: Int = Random.nextInt(5, 11)
    private val recentArtistsToday = HashSet<String>()
    private val recentTracksToday = HashSet<String>()
    private var recentDayOfYear: Int = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
    private val recentStopTimestamps = ArrayDeque<Long>()

    init {
        music.onAppraisalTriggered = { decision ->
            if (decision.shouldReact) {
                val phraseSet = decision.phraseSet ?: "APPRAISAL_SKIP_3X"
                if (phraseSet == "APPRAISAL_SKIP_3X" && decision.artistDisplay.isNotBlank()) {
                    nluContext.setPending(
                        PendingCommand(
                            kind = PENDING_BLACKLIST_ARTIST,
                            payload = mapOf("artist" to decision.artistDisplay),
                            ttlMs = 60_000L,
                        )
                    )
                }
                val reply = personality.respond(
                    phraseSet = phraseSet,
                    params = mapOf("artist" to decision.artistDisplay),
                )
                onReply(null, reply)
            }
        }
    }

    private fun resetDailyTrackingIfNeeded() {
        val today = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
        if (today != recentDayOfYear) {
            recentDayOfYear = today
            recentArtistsToday.clear()
            recentTracksToday.clear()
        }
    }

    fun handleCommand(rawText: String, silentControls: Boolean = false, allowBareSearch: Boolean = false) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        val lower = text.lowercase()
        resetDailyTrackingIfNeeded()

        // 1. Обработка YES / NO для pending-предложений Макса
        if (lower in YES_WORDS || lower in NO_WORDS) {
            val pending = nluContext.popPending() ?: return
            if (pending.kind == PENDING_BLACKLIST_ARTIST) {
                val artist = pending.payload["artist"].orEmpty()
                if (lower in YES_WORDS && artist.isNotBlank()) {
                    music.blacklistArtist(artist)
                    val reply = personality.respond(
                        "DISLIKE_ADDED",
                        params = mapOf("artist" to artist, "title" to ""),
                        fallbackText = "Хорошо, убрал $artist из волны",
                    )
                    onReply(text, reply)
                } else {
                    val reply = personality.respond("CANCELLED", fallbackText = "Хорошо, оставляю")
                    onReply(text, reply)
                }
                return
            }
        }

        // 2. Прогон через NLU Pipeline
        val decision = pipeline.process(text, allowBareSearch = allowBareSearch)
        if (decision.action != DecisionAction.EXECUTE) {
            val reply = personality.respond("NOT_UNDERSTOOD")
            onReply(text, reply)
            return
        }

        val cmd = decision.command
        val entity = cmd.entity

        val reply: MaksReply? = when (cmd.action) {
            "play_wave" -> {
                val lang = entity?.language ?: entity?.value?.takeIf { it == "russian" || it == "not-russian" }
                if (music.playWave(lang)) {
                    val phraseSet = when (lang) {
                        "russian" -> "PLAY_WAVE_RUSSIAN"
                        "not-russian" -> "PLAY_WAVE_FOREIGN"
                        else -> "PLAY_WAVE"
                    }
                    personality.respond(phraseSet)
                } else if (lang == "russian") {
                    personality.respond(
                        "PLAY_SEARCH_NOT_FOUND",
                        mapOf("query" to "русская музыка"),
                        fallbackText = "В локальной библиотеке не нашлось русских треков",
                    )
                } else if (lang == "not-russian") {
                    personality.respond(
                        "PLAY_SEARCH_NOT_FOUND",
                        mapOf("query" to "зарубежная музыка"),
                        fallbackText = "В локальной библиотеке не нашлось зарубежных треков",
                    )
                } else {
                    personality.respond("MUSIC_EMPTY_LIBRARY")
                }
            }

            "play_artist" -> {
                val artist = entity?.value.orEmpty()
                if (music.playArtist(artist)) {
                    val artistKey = artist.lowercase().trim()
                    val isRepeat = artistKey.isNotEmpty() && !recentArtistsToday.add(artistKey)
                    val phraseSet = if (isRepeat) "REPEAT_ARTIST" else "PLAY_ARTIST"
                    personality.respond(phraseSet, mapOf("artist" to artist))
                } else if (artist.isNotBlank() && music.isYandexSearchAvailable()) {
                    onStatusBanner?.invoke("Ищу «$artist» в Яндекс Музыке…")
                    music.playFromYandexSearchAsync(artist, isArtistQuery = true) { found ->
                        val asyncReply = if (found != null) {
                            val artistKey = artist.lowercase().trim()
                            val isRepeat = artistKey.isNotEmpty() && !recentArtistsToday.add(artistKey)
                            val phraseSet = if (isRepeat) "REPEAT_ARTIST" else "PLAY_ARTIST"
                            personality.respond(
                                phraseSet,
                                mapOf("artist" to artist),
                                fallbackText = "Включаю ${found.label} из Яндекс Музыки",
                            )
                        } else {
                            personality.respond("PLAY_SEARCH_NOT_FOUND", mapOf("query" to artist))
                        }
                        onReply(text, asyncReply)
                    }
                    null
                } else {
                    personality.respond("PLAY_SEARCH_NOT_FOUND", mapOf("query" to artist))
                }
            }

            "play_genre" -> {
                val genre = entity?.value.orEmpty()
                val lang = entity?.language
                val label = genreDisplayLabel(genre, lang)
                if (music.playGenre(genre, lang)) {
                    personality.respond("PLAY_GENRE", mapOf("genre" to label), fallbackText = "Включаю $label")
                } else {
                    personality.respond("PLAY_SEARCH_NOT_FOUND", mapOf("query" to label))
                }
            }

            "play_mood" -> {
                val mood = entity?.value.orEmpty()
                val lang = entity?.language
                if (music.playMood(mood, lang)) {
                    personality.respond("PLAY_MOOD", mapOf("mood" to mood))
                } else {
                    personality.respond("PLAY_SEARCH_NOT_FOUND", mapOf("query" to mood))
                }
            }

            "play_track", "play_search" -> {
                val query = entity?.value.orEmpty()
                val lang = entity?.language
                val found = music.playSearch(query, lang)
                if (found != null) {
                    val trackKey = "${found.artist.lowercase()}::${found.title.lowercase()}"
                    val isRepeat = !recentTracksToday.add(trackKey)
                    val phraseSet = when {
                        isRepeat -> "REPEAT_TRACK"
                        cmd.action == "play_track" -> "PLAY_TRACK"
                        else -> "PLAY_SEARCH_FOUND"
                    }
                    personality.respond(
                        phraseSet,
                        mapOf("artist" to found.artist, "title" to found.title),
                        fallbackText = "Включаю ${found.label}",
                    )
                } else if (query.isNotBlank() && music.isYandexSearchAvailable()) {
                    onStatusBanner?.invoke("Ищу «$query» в Яндекс Музыке…")
                    music.playFromYandexSearchAsync(query, language = lang, isArtistQuery = false) { yaTrack ->
                        val asyncReply = if (yaTrack != null) {
                            val trackKey = "${yaTrack.artist.lowercase()}::${yaTrack.title.lowercase()}"
                            val isRepeat = !recentTracksToday.add(trackKey)
                            val phraseSet = when {
                                isRepeat -> "REPEAT_TRACK"
                                cmd.action == "play_track" -> "PLAY_TRACK"
                                else -> "PLAY_SEARCH_FOUND"
                            }
                            personality.respond(
                                phraseSet,
                                mapOf("artist" to yaTrack.artist, "title" to yaTrack.title),
                                fallbackText = "Включаю ${yaTrack.label}",
                            )
                        } else {
                            personality.respond("PLAY_SEARCH_NOT_FOUND", mapOf("query" to query))
                        }
                        onReply(text, asyncReply)
                    }
                    null
                } else {
                    personality.respond("PLAY_SEARCH_NOT_FOUND", mapOf("query" to query))
                }
            }

            "play_local_liked" -> {
                if (music.playLocalLiked()) {
                    personality.respond("PLAY_LOCAL_LIKED")
                } else {
                    personality.respond("PLAY_LOCAL_LIKED_EMPTY")
                }
            }

            "like_current" -> {
                val cur = music.currentTrack()
                if (cur == null) {
                    personality.respond("NO_TRACK_PLAYING")
                } else if (music.isCurrentTrackLiked()) {
                    personality.respond("LIKE_ALREADY", mapOf("title" to cur.title, "artist" to cur.artist))
                } else {
                    val t = music.likeCurrent() ?: cur
                    personality.respond("LIKE_ADDED", mapOf("title" to t.title, "artist" to t.artist))
                }
            }

            "dislike_current" -> {
                val cur = music.currentTrack()
                if (cur == null) {
                    personality.respond("NO_TRACK_PLAYING")
                } else if (music.isTrackBlacklisted(cur.id)) {
                    personality.respond("DISLIKE_ALREADY", mapOf("title" to cur.title, "artist" to cur.artist))
                } else {
                    val t = music.dislikeCurrent() ?: cur
                    personality.respond("DISLIKE_ADDED", mapOf("title" to t.title, "artist" to t.artist))
                }
            }

            "next" -> {
                music.next(isUserSkip = true)
                nextCommandsUntilRemark--
                if (nextCommandsUntilRemark <= 0) {
                    nextCommandsUntilRemark = Random.nextInt(5, 11)
                    personality.respond("NEXT_TRACK")
                } else {
                    null
                }
            }

            "prev" -> {
                music.prev()
                if (silentControls) null else personality.respond("PREV_TRACK")
            }

            "pause" -> {
                music.pause()
                if (silentControls) null else personality.respond("PAUSE")
            }

            "resume" -> {
                music.resume()
                if (silentControls) null else personality.respond("RESUME")
            }

            "stop" -> {
                music.stop()
                val now = System.currentTimeMillis()
                recentStopTimestamps.addLast(now)
                while (recentStopTimestamps.isNotEmpty() && now - recentStopTimestamps.first() > 120_000L) {
                    recentStopTimestamps.removeFirst()
                }
                if (silentControls) {
                    null
                } else if (recentStopTimestamps.size >= 3) {
                    recentStopTimestamps.clear()
                    personality.respond("MANY_STOP")
                } else {
                    personality.respond("STOP")
                }
            }

            "volume_up" -> {
                val lvl = music.volumeUp()
                if (silentControls) null else personality.respond("VOLUME_UP", mapOf("value" to "$lvl", "level" to "$lvl"))
            }

            "volume_down" -> {
                val lvl = music.volumeDown()
                if (silentControls) null else personality.respond("VOLUME_DOWN", mapOf("value" to "$lvl", "level" to "$lvl"))
            }

            "volume_set" -> {
                val parsed = volumeParser.parseVolume(cmd.originalText)
                if (parsed != null) {
                    val lvl = music.setSystemVolumePercent(parsed)
                    val phraseSet = if (lvl >= 100) "VOLUME_MAX" else "VOLUME_SET"
                    personality.respond(
                        phraseSet,
                        mapOf("value" to "$lvl", "level" to "$lvl"),
                        fallbackText = if (lvl >= 100) "Громкость на максимум" else "Громкость $lvl",
                    )
                } else {
                    personality.respond("NOT_UNDERSTOOD")
                }
            }

            "now_playing" -> {
                val cur = music.currentTrack()
                if (cur != null) {
                    personality.respond(
                        "NOW_PLAYING",
                        mapOf("artist" to cur.artist, "title" to cur.title),
                        fallbackText = "Сейчас играет ${cur.label}",
                    )
                } else {
                    personality.respond("NO_TRACK_PLAYING")
                }
            }

            "smalltalk" -> {
                val phraseKey = when {
                    lower.contains("спасибо") || lower.contains("благодар") -> "THANKS"
                    lower.contains("кто ты") || lower.contains("как тебя зовут") || lower.contains("ты кто") -> "WHO_ARE_YOU"
                    lower.contains("что ты умеешь") || lower.contains("что умеешь") || lower.contains("помощь") -> "WHAT_CAN_YOU_DO"
                    lower.contains("как дела") || lower.contains("как ты") || lower.contains("как настроение") -> "HOW_ARE_YOU"
                    lower.contains("привет") || lower.contains("здравств") || lower.contains("добр") -> "HELLO"
                    else -> "HELLO"
                }
                personality.respond(phraseKey, fallbackText = "Я здесь, готов к музыке")
            }

            else -> personality.respond("NOT_UNDERSTOOD")
        }

        if (reply != null) {
            onReply(text, reply)
        }
    }

    companion object {
        private const val PENDING_BLACKLIST_ARTIST = "blacklist_artist"
        private val YES_WORDS = setOf("да", "давай", "конечно", "ага", "угу", "хорошо", "ок", "окей")
        private val NO_WORDS = setOf("нет", "не", "не надо", "неважно", "не важно", "не хочу", "отмена")

        fun genreDisplayLabel(genreId: String, language: String?): String {
            val clean = genreId.lowercase().removePrefix("genre:").trim()
            val base = when (clean) {
                "rusrock" -> "русский рок"
                "rock" -> "рок"
                "metal" -> "метал"
                "pop", "ruspop" -> "поп"
                "rusestrada" -> "русскую эстраду"
                "alternative" -> "альтернативу"
                "rap", "rusrap" -> "рэп"
                "indie" -> "инди"
                "jazz" -> "джаз"
                "classical" -> "классику"
                "blues" -> "блюз"
                "folk" -> "фолк"
                "hardcore" -> "хардкор"
                "dnb" -> "драм-н-бейс"
                "trance" -> "транс"
                "house" -> "хаус"
                "postrock" -> "пост-рок"
                "shanson" -> "шансон"
                "rnb" -> "ар-н-би"
                "reggae" -> "регги"
                "ska" -> "ска"
                "industrial" -> "индастриал"
                "electro", "electronic", "electronics" -> "электронику"
                else -> clean.ifBlank { "музыку" }
            }
            if (base.startsWith("русск") || base.startsWith("зарубеж")) return base
            return when (language) {
                "russian" -> if (clean == "shanson") "русский шансон" else "русский $base"
                "not-russian" -> "зарубежный $base"
                else -> base
            }
        }
    }
}