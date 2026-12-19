package com.maks.music.core.memory

/**
 * Политика оценки скипов:
 *   1. Если пользователь пропускает одного артиста 3 раза в окне 8 минут → APPRAISAL_SKIP_3X.
 *   2. Если пользователь делает 3 любых скипа за 1 минуту → NEXT_OFTEN.
 * Счётчики автоматически сбрасываются по истечении короткого временного окна,
 * чтобы утренние и вечерние пропуски не суммировались как «подряд».
 */
class AppraisalPolicy(
    private val skipThreshold: Int = 3,
    private val windowMs: Long = DEFAULT_SKIP_WINDOW_MS,
    private val cooldownMs: Long = 10 * 60 * 1000L,
    private val globalSkipThreshold: Int = 3,
    private val globalWindowMs: Long = 60 * 1000L,
    private val globalCooldownMs: Long = cooldownMs,
) {
    data class AppraisalDecision(
        val shouldReact: Boolean,
        val phraseSet: String? = null,
        val artistKey: String = "",
        val artistDisplay: String = "",
    )

    private val skipTimestamps = HashMap<String, ArrayDeque<Long>>()
    private val lastReactionAt = HashMap<String, Long>()

    private val globalSkipTimestamps = ArrayDeque<Long>()
    private var lastGlobalReactionAt: Long? = null

    @Synchronized
    fun resetAll() {
        skipTimestamps.clear()
        globalSkipTimestamps.clear()
    }

    @Synchronized
    fun onTrackFinishedOrLiked(artist: String) {
        val key = normalizeKey(artist)
        if (key.isNotEmpty()) skipTimestamps.remove(key)
        globalSkipTimestamps.clear()
    }

    @Synchronized
    fun onTrackDisliked(artist: String) {
        val key = normalizeKey(artist)
        if (key.isNotEmpty()) skipTimestamps.remove(key)
    }

    @Synchronized
    fun onTrackSkipped(artist: String, nowMs: Long = System.currentTimeMillis()): AppraisalDecision {
        val key = normalizeKey(artist)

        // Очищаем устаревшие скипы у всех артистов старше окна (8 мин)
        val iter = skipTimestamps.entries.iterator()
        while (iter.hasNext()) {
            val deque = iter.next().value
            while (deque.isNotEmpty() && (nowMs - deque.first()) > windowMs) {
                deque.removeFirst()
            }
            if (deque.isEmpty()) iter.remove()
        }

        // Обновляем общий счётчик скипов (3 любых скипа за 60 сек)
        while (globalSkipTimestamps.isNotEmpty() && (nowMs - globalSkipTimestamps.first()) > globalWindowMs) {
            globalSkipTimestamps.removeFirst()
        }
        globalSkipTimestamps.addLast(nowMs)

        // 1. Проверка 3 скипов одного артиста в коротком окне (приоритетнее общей реакции)
        if (key.isNotEmpty()) {
            val queue = skipTimestamps.getOrPut(key) { ArrayDeque() }
            queue.addLast(nowMs)
            while (queue.isNotEmpty() && (nowMs - queue.first()) > windowMs) {
                queue.removeFirst()
            }

            if (queue.size >= skipThreshold) {
                val last = lastReactionAt[key]
                if (last == null || (nowMs - last) >= cooldownMs) {
                    lastReactionAt[key] = nowMs
                    lastGlobalReactionAt = nowMs
                    queue.clear()
                    globalSkipTimestamps.clear()
                    return AppraisalDecision(
                        shouldReact = true,
                        phraseSet = "APPRAISAL_SKIP_3X",
                        artistKey = key,
                        artistDisplay = artist.trim(),
                    )
                }
            }
        }

        // 2. Проверка 3 любых скипов за минуту → NEXT_OFTEN
        if (globalSkipTimestamps.size >= globalSkipThreshold) {
            val lastGlobal = lastGlobalReactionAt
            if (lastGlobal == null || (nowMs - lastGlobal) >= globalCooldownMs) {
                lastGlobalReactionAt = nowMs
                globalSkipTimestamps.clear()
                return AppraisalDecision(
                    shouldReact = true,
                    phraseSet = "NEXT_OFTEN",
                    artistKey = key,
                    artistDisplay = artist.trim(),
                )
            }
        }

        return AppraisalDecision(shouldReact = false, artistKey = key, artistDisplay = artist.trim())
    }

    private fun normalizeKey(artist: String): String = artist.trim().lowercase()

    companion object {
        const val DEFAULT_SKIP_WINDOW_MS = 8 * 60 * 1000L
    }
}