package com.maks.music.core.personality

import com.maks.music.core.AssetProvider
import com.maks.music.core.SpeechTextCleaner
import com.maks.music.core.TimeBucket
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.random.Random

data class PhraseEntry(
    val text: String,
    val style: String = "normal",
    val weight: Double = 1.0,
    val night: Boolean = false,
    val drowsy: Boolean = false,
    val emotion: String = "neutral",
    val rate: String? = null,
    val pitch: String? = null,
)

data class MaksReply(
    val rawText: String,
    val displayText: String,
    val speechChunks: List<SpeechTextCleaner.SpeechChunk>,
    val emotion: String = "neutral",
    val speechRate: Float = 1.04f,
    val speechPitch: Float = 0.96f,
)

private data class ComposerRule(
    val opening: String? = null,
    val core: String? = null,
    val closing: String? = null,
)

/**
 * Ядро ответов Макса на основе вшитых JSON-файлов responses/:
 *   - Строго одна точная реплика на событие (без склейки opening + closing с чужим временем суток).
 *   - Осознанная реакция на wake («Макс») с учётом времени суток (утро/день/вечер/ночь) и повторов.
 *   - Анти-повтор по каждому набору фраз и адаптация темпа/тона под ночной режим.
 */
class PersonalityEngine(
    assets: AssetProvider,
    val selfState: SelfState = SelfState(),
    private val random: Random = Random.Default,
) {
    private val phrasesByKey: Map<String, List<PhraseEntry>>
    private val composerRules: Map<String, ComposerRule>
    private val lastPickBySet = HashMap<String, String>()
    private val recentTexts = ArrayDeque<String>()
    private val identityAbout: String
    private val identityCan: String

    @Volatile
    private var lastWakeAtMs: Long = 0L

    @Volatile
    private var lastGreetedBucket: String? = null

    init {
        val loaded = LinkedHashMap<String, MutableList<PhraseEntry>>()
        val rules = LinkedHashMap<String, ComposerRule>()

        val idObj = runCatching {
            assets.readText("config/identity.json")?.let { Json.parseToJsonElement(it).jsonObject }
        }.getOrNull()
        val idName = idObj?.get("name")?.jsonPrimitive?.content ?: "Макс"
        val idRole = idObj?.get("role")?.jsonPrimitive?.content ?: "музыкальный помощник"
        val idPurpose = idObj?.get("purpose")?.jsonPrimitive?.content ?: "Включаю вашу локальную музыку и помню вкусы."
        identityAbout = "Я $idName, ваш $idRole. $idPurpose"
        identityCan = "Я умею включать русскую и зарубежную музыку, жанры, артистов, треки, вашу волну, лайки и управлять громкостью."

        for (fileName in assets.listFiles("responses")) {
            if (!fileName.endsWith(".json")) continue
            val raw = assets.readText("responses/$fileName") ?: continue

            if (fileName == "composer.json") {
                runCatching {
                    val root = Json.parseToJsonElement(raw).jsonObject
                    for ((key, value) in root) {
                        val obj = value as? JsonObject ?: continue
                        rules[key] = ComposerRule(
                            opening = obj["opening"]?.jsonPrimitive?.content,
                            core = obj["core"]?.jsonPrimitive?.content,
                            closing = obj["closing"]?.jsonPrimitive?.content,
                        )
                    }
                }
                continue
            }

            runCatching {
                val root = Json.parseToJsonElement(raw).jsonObject
                for ((key, value) in root) {
                    if (value !is JsonArray) continue
                    val list = loaded.getOrPut(key) { mutableListOf() }
                    for (el in value) {
                        when (el) {
                            is JsonObject -> {
                                val text = el["text"]?.jsonPrimitive?.content ?: continue
                                val style = el["style"]?.jsonPrimitive?.content ?: "normal"
                                val isDrowsy = el["drowsy"]?.jsonPrimitive?.booleanOrNull ?: false
                                val isNightEntry = (el["night"]?.jsonPrimitive?.booleanOrNull ?: false) ||
                                    style == "night"
                                list += PhraseEntry(
                                    text = text,
                                    style = style,
                                    weight = el["weight"]?.jsonPrimitive?.doubleOrNull ?: 1.0,
                                    night = isNightEntry,
                                    drowsy = isDrowsy,
                                    emotion = el["emotion"]?.jsonPrimitive?.content ?: "neutral",
                                    rate = el["rate"]?.jsonPrimitive?.content,
                                    pitch = el["pitch"]?.jsonPrimitive?.content,
                                )
                            }
                            else -> {
                                val text = el.jsonPrimitive.content
                                if (text.isNotBlank()) list += PhraseEntry(text = text)
                            }
                        }
                    }
                }
            }
        }
        phrasesByKey = loaded
        composerRules = rules
    }

    /**
     * Осознанный ответ на активацию по wake-слову «Макс» с учётом времени суток и частоты вызовов.
     * Всегда возвращает ровно одну уместную реплику без склейки и без несоответствия времени суток.
     */
    fun respondWake(
        hour: Int = TimeBucket.currentHour(),
        nowMs: Long = System.currentTimeMillis(),
    ): MaksReply {
        val bucket = TimeBucket.bucketForHour(hour)
        val elapsedMs = if (lastWakeAtMs > 0L) (nowMs - lastWakeAtMs).coerceAtLeast(0L) else Long.MAX_VALUE
        val isQuickRepeat = lastWakeAtMs > 0L && elapsedMs <= WAKE_REPEAT_WINDOW_MS
        val isFirstInBucket = lastGreetedBucket != bucket
        val isLongSilence = lastWakeAtMs > 0L && elapsedMs >= LONG_SILENCE_MS

        lastWakeAtMs = nowMs
        lastGreetedBucket = bucket

        val phraseSet = when {
            isQuickRepeat -> "WAKE_REPEAT"
            isFirstInBucket -> when (bucket) {
                "morning" -> if (phrasesByKey.containsKey("MORNING_GREETING")) "MORNING_GREETING" else "INIT_FIRST_MORNING"
                "evening" -> "EVENING_GREETING"
                "night" -> "NIGHT_GREETING"
                else -> if (isLongSilence) "LONG_SILENCE_RETURN" else "WAKE"
            }
            isLongSilence -> when (bucket) {
                "morning" -> "MORNING_GREETING"
                "evening" -> "EVENING_GREETING"
                "night" -> "NIGHT_GREETING"
                else -> "LONG_SILENCE_RETURN"
            }
            else -> if (random.nextFloat() < 0.35f) "WAKE_SHORT" else "WAKE"
        }

        val fallback = when (bucket) {
            "morning" -> "Доброе утро, слушаю"
            "evening" -> "Добрый вечер, слушаю"
            "night" -> "Доброй ночи, слушаю"
            else -> "Слушаю"
        }

        return respond(
            phraseSet = phraseSet,
            fallbackText = fallback,
            hour = hour,
            allowWakeDrowsy = bucket == "night",
        )
    }

    fun respond(
        phraseSet: String,
        params: Map<String, String> = emptyMap(),
        fallbackText: String? = null,
        hour: Int = TimeBucket.currentHour(),
        allowWakeDrowsy: Boolean = TimeBucket.isNight(hour),
    ): MaksReply {
        selfState.onCommand(phraseSet)
        val isNight = TimeBucket.isNight(hour)
        val targetStyle = selfState.pickStyle(hour)

        val effectiveSet = if (isNight && phrasesByKey.containsKey("${phraseSet}_NIGHT")) {
            "${phraseSet}_NIGHT"
        } else {
            phraseSet
        }

        val rule = composerRules[effectiveSet]
        val coreSetName = rule?.core ?: effectiveSet

        val enrichedParams = buildEnrichedParams(params, hour)
        val coreChosen = pickFromSet(coreSetName, targetStyle, isNight, allowWakeDrowsy)
        val coreText = coreChosen?.text ?: fallbackText ?: DEFAULT_FALLBACKS[phraseSet] ?: ""
        val filledCore = substitute(coreText, enrichedParams)

        val rate = parseSpeechRate(coreChosen?.rate, isNight)
        val pitch = parseSpeechPitch(coreChosen?.pitch, isNight)
        val emotion = coreChosen?.emotion ?: selfState.mood

        return MaksReply(
            rawText = filledCore,
            displayText = SpeechTextCleaner.toDisplayText(filledCore),
            speechChunks = SpeechTextCleaner.toSpeechChunks(filledCore),
            emotion = emotion,
            speechRate = rate,
            speechPitch = pitch,
        )
    }

    private fun buildEnrichedParams(params: Map<String, String>, hour: Int): Map<String, String> {
        val out = LinkedHashMap<String, String>(params.size + 4)
        out.putAll(params)
        if ("level" in out && "value" !in out) {
            out["value"] = out.getValue("level")
        } else if ("value" in out && "level" !in out) {
            out["level"] = out.getValue("value")
        }
        if ("greeting" !in out) {
            out["greeting"] = greetingForHour(hour)
        }
        if ("identity_about" !in out) {
            out["identity_about"] = identityAbout
        }
        if ("identity_can" !in out) {
            out["identity_can"] = identityCan
        }
        return out
    }

    private fun greetingForHour(hour: Int): String = when (TimeBucket.bucketForHour(hour)) {
        "morning" -> "Доброе утро"
        "day" -> "Добрый день"
        "evening" -> "Добрый вечер"
        else -> "Доброй ночи"
    }

    private fun pickFromSet(
        setName: String,
        style: String,
        isNight: Boolean,
        allowDrowsy: Boolean,
    ): PhraseEntry? {
        val rawEntries = phrasesByKey[setName].orEmpty()
        if (rawEntries.isEmpty()) return null

        // Исключаем пунктуационные огрызки вроде голого "?" и фразы, содержащие wake-слово «Макс» на WAKE
        val entries = rawEntries.filter { entry ->
            val cleaned = SpeechTextCleaner.toDisplayText(entry.text)
            if (cleaned.isBlank()) return@filter false
            if (setName.startsWith("WAKE") && cleaned.lowercase().contains("макс")) return@filter false
            true
        }.ifEmpty { rawEntries }

        val filteredByTime = if (isNight) {
            entries.filter { it.night || it.style == "night" || (allowDrowsy && it.drowsy) }
                .ifEmpty { entries }
        } else {
            entries.filter { !it.night && !it.drowsy && it.style != "night" }
                .ifEmpty { entries.filter { !it.drowsy } }
                .ifEmpty { entries }
        }

        val lastForSet = lastPickBySet[setName]
        val nonRepeat = filteredByTime
            .filter { it.text != lastForSet && it.text !in recentTexts }
            .ifEmpty { filteredByTime.filter { it.text != lastForSet } }
            .ifEmpty { filteredByTime }

        val weighted = nonRepeat.map { entry ->
            var w = entry.weight.coerceAtLeast(0.1)
            if (entry.style == style) w *= 1.4
            entry to w
        }
        val total = weighted.sumOf { it.second }
        val chosen = if (total <= 0.0) {
            nonRepeat.first()
        } else {
            var r = random.nextDouble() * total
            var picked = weighted.last().first
            for ((entry, w) in weighted) {
                r -= w
                if (r <= 0.0) {
                    picked = entry
                    break
                }
            }
            picked
        }

        lastPickBySet[setName] = chosen.text
        recentTexts.addLast(chosen.text)
        while (recentTexts.size > RECENT_LIMIT) recentTexts.removeFirst()
        return chosen
    }

    private fun substitute(template: String, params: Map<String, String>): String {
        var result = template
        for ((k, v) in params) {
            result = result.replace("{$k}", v)
        }
        return UNFILLED_PLACEHOLDER.replace(result, "").trim()
    }

    private fun parseSpeechRate(rateStr: String?, isNight: Boolean): Float {
        val base = if (isNight) 0.92f else 1.02f
        if (rateStr.isNullOrBlank()) return base
        val pct = rateStr.replace("%", "").replace("+", "").trim().toFloatOrNull() ?: return base
        return (base * (1f + pct / 100f)).coerceIn(0.75f, 1.35f)
    }

    private fun parseSpeechPitch(pitchStr: String?, isNight: Boolean): Float {
        val base = if (isNight) 0.90f else 0.96f
        if (pitchStr.isNullOrBlank()) return base
        val hz = pitchStr.replace("Hz", "", ignoreCase = true).replace("+", "").trim().toFloatOrNull() ?: return base
        return (base + hz / 150f).coerceIn(0.75f, 1.25f)
    }

    companion object {
        private const val RECENT_LIMIT = 8
        private const val WAKE_REPEAT_WINDOW_MS = 18_000L
        private const val LONG_SILENCE_MS = 45L * 60L * 1000L
        private val UNFILLED_PLACEHOLDER = Regex("""\{[a-zA-Z0-9_]+\}""")

        private val DEFAULT_FALLBACKS = mapOf(
            "WAKE" to "Слушаю",
            "WAKE_SHORT" to "Да?",
            "WAKE_REPEAT" to "Я здесь, слушаю",
            "MORNING_GREETING" to "Доброе утро, слушаю",
            "EVENING_GREETING" to "Добрый вечер, слушаю",
            "NIGHT_GREETING" to "Доброй ночи, слушаю",
            "LONG_SILENCE_RETURN" to "С возвращением, слушаю",
            "PLAY_WAVE" to "Включаю вашу волну",
            "PLAY_WAVE_RUSSIAN" to "Включаю русскую волну",
            "PLAY_WAVE_FOREIGN" to "Включаю зарубежную волну",
            "PLAY_ARTIST" to "Включаю {artist}",
            "PLAY_GENRE" to "Включаю {genre}",
            "PLAY_MOOD" to "Включаю {mood}",
            "PLAY_TRACK" to "Включаю {title}",
            "PLAY_SEARCH_FOUND" to "Включаю {artist} — {title}",
            "PLAY_LOCAL_LIKED" to "Включаю ваши любимые треки",
            "PLAY_LOCAL_LIKED_EMPTY" to "Список любимых треков пока пуст",
            "PLAY_SEARCH_NOT_FOUND" to "Не нашёл в локальной библиотеке: {query}",
            "MUSIC_EMPTY_LIBRARY" to "На устройстве пока не найдено аудиофайлов",
            "LIKE_ADDED" to "Сохранил в любимые: {artist} — {title}",
            "LIKE_ALREADY" to "Уже в любимых: {artist} — {title}",
            "DISLIKE_ADDED" to "Убрал: {artist} — {title}",
            "DISLIKE_ALREADY" to "Этот трек уже убран",
            "NEXT_TRACK" to "Дальше",
            "PREV_TRACK" to "Назад",
            "PAUSE" to "Пауза",
            "RESUME" to "Продолжаю",
            "STOP" to "Остановил",
            "VOLUME_UP" to "Громче",
            "VOLUME_DOWN" to "Тише",
            "VOLUME_SET" to "Громкость {value}",
            "VOLUME_MAX" to "Громкость на максимум",
            "NOW_PLAYING" to "Сейчас играет {artist} — {title}",
            "NO_TRACK_PLAYING" to "Сейчас ничего не играет",
            "HELLO" to "{greeting}, слушаю",
            "THANKS" to "Всегда к вашим услугам",
            "WHO_ARE_YOU" to "{identity_about}",
            "WHAT_CAN_YOU_DO" to "{identity_can}",
            "HOW_ARE_YOU" to "Работаю стабильно, готов к музыке",
            "CANCELLED" to "Хорошо, отменил",
            "NOT_UNDERSTOOD" to "Не совсем понял, повторите музыкальную команду",
        )
    }
}