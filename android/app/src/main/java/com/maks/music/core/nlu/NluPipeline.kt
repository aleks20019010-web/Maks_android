package com.maks.music.core.nlu

/**
 * Порт brain/nlu/pipeline.py: текст → Decision.
 * Не говорит и не запускает плеер — только преобразует фразу в типизированное решение.
 */
class NluPipeline(
    val normalizer: TextNormalizer,
    val intentResolver: MusicIntentResolver,
    val entityExtractor: MusicEntityExtractor,
    val decisionEngine: MusicDecisionEngine,
) {
    fun process(rawText: String, allowBareSearch: Boolean = false): Decision {
        val normalized = normalizer.normalize(rawText)
        if (normalized.isEmpty()) {
            val emptyCmd = Command(
                intent = MusicIntent.UNKNOWN,
                normalizedText = "",
                originalText = rawText,
                confidence = 0.0,
            )
            return Decision(emptyCmd, DecisionAction.FALLBACK, "empty normalized text", 0.0)
        }

        val (resolvedIntent, resolvedConfidence) = intentResolver.resolve(normalized)
        var intent = resolvedIntent
        var confidence = resolvedConfidence
        var extractedEntity: Entity? = null

        if (intent == MusicIntent.MUSIC_PLAY || intent == MusicIntent.MUSIC_WAVE || intent == MusicIntent.MUSIC_LOCAL_LIKED) {
            extractedEntity = entityExtractor.extract(normalized, intent)
        } else if (intent == MusicIntent.UNKNOWN && normalized.length >= 2 && normalized.any { it.isLetterOrDigit() }) {
            // Запрос без слова «включи» («Король и Шут», «Горшка», «рок», «Шторм»):
            // 1) если узнали артиста/алиас/трек/жанр/настроение — запускаем всегда (и голосом, и текстом);
            // 2) при явном текстовом вводе (allowBareSearch = true) — отправляем в play_search (локально + Яндекс).
            val probed = entityExtractor.extract(normalized, MusicIntent.MUSIC_PLAY)
            if (probed.state == EntityState.FOUND) {
                intent = MusicIntent.MUSIC_PLAY
                confidence = maxOf(confidence, probed.matchConfidence * 0.90)
                extractedEntity = probed
            } else if (allowBareSearch && probed.state != EntityState.ABSENT) {
                intent = MusicIntent.MUSIC_PLAY
                confidence = 0.72
                extractedEntity = probed
            }
        }

        val command = Command(
            intent = intent,
            confidence = confidence,
            normalizedText = normalized,
            originalText = rawText,
            entity = extractedEntity,
        )

        return decisionEngine.resolve(command)
    }
}
