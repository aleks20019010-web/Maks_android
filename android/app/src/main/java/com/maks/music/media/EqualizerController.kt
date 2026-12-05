package com.maks.music.media

import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import kotlin.math.abs

/**
 * Студийный 10-полосный аудиопроцессор EQ Studio:
 *   - 10 ISO-октавных полос: 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Hz
 *   - Честный bypass на ровной кривой (0 дБ) — звук идёт в обход DSP без потерь
 *   - Автоматический Pre-amp (компенсация пиков), убирающий цифровой клиппинг и «песок»
 *   - 32-битный float-процессор DynamicsProcessing + мягкий лимитер на Android 9+ (API 28+)
 *   - Плавная миграция сохранённых 5-полосных кривых в 10 полос.
 */
class EqualizerController {

    data class EqPreset(
        val id: String,
        val label: String,
        /** Уровни в дБ (-12..+12) для 10 полос: 31..16k Hz */
        val bandsDb: List<Float>,
    )

    data class CustomEqPreset(
        val id: String,
        val name: String,
        val bandsDb: List<Float>,
    )

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var legacyEqualizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var attachedAudioSessionId: Int = 0

    @Volatile
    var eqEnabled: Boolean = true
        private set

    @Volatile
    var currentPresetIndex: Int = 0
        private set

    @Volatile
    var activeCustomPresetId: String? = null
        private set

    @Volatile
    var currentBandsDb: List<Float> = FLAT_BANDS
        private set

    @Volatile
    var bassBoostEnabled: Boolean = false
        private set

    @Volatile
    var stereoBalance: Float = 0f
        private set

    fun restoreState(
        enabled: Boolean,
        presetIndex: Int,
        bandsDb: List<Float>,
        bassBoost: Boolean,
        balance: Float,
        customPresetId: String? = null,
    ) {
        eqEnabled = enabled
        val safePreset = when {
            !customPresetId.isNullOrBlank() -> -1
            presetIndex < 0 -> -1
            presetIndex in PRESETS.indices -> presetIndex
            else -> 0
        }
        val normalizedBands = if (safePreset >= 0) {
            PRESETS[safePreset].bandsDb
        } else {
            normalizeBandList(bandsDb)
        }
        currentPresetIndex = safePreset
        activeCustomPresetId = if (safePreset < 0) customPresetId?.takeIf { it.isNotBlank() } else null
        currentBandsDb = normalizedBands
        bassBoostEnabled = bassBoost
        stereoBalance = balance.coerceIn(-1f, 1f)
        pushBandsToHardware()
        setBassBoostEnabled(bassBoostEnabled)
    }

    fun attachToAudioSession(audioSessionId: Int) {
        if (audioSessionId == 0) return
        if (audioSessionId == attachedAudioSessionId &&
            (dynamicsProcessing != null || legacyEqualizer != null)
        ) {
            pushBandsToHardware()
            setBassBoostEnabled(bassBoostEnabled)
            return
        }
        release()
        attachedAudioSessionId = audioSessionId

        val attachedModern = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val config = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    /* channelCount = */ 2,
                    /* preEqInUse = */ true,
                    /* preEqBandCount = */ BAND_FREQS_HZ.size,
                    /* mbcInUse = */ false,
                    /* mbcBandCount = */ 0,
                    /* postEqInUse = */ false,
                    /* postEqBandCount = */ 0,
                    /* limiterInUse = */ true,
                ).build()

                dynamicsProcessing = DynamicsProcessing(0, audioSessionId, config).apply {
                    setLimiterAllChannelsTo(
                        DynamicsProcessing.Limiter(
                            /* inUse = */ true,
                            /* enabled = */ true,
                            /* linkGroup = */ 0,
                            /* attackTime = */ 1.5f,
                            /* releaseTime = */ 60f,
                            /* ratio = */ 4.0f,
                            /* threshold = */ -0.8f,
                            /* postGain = */ 0f,
                        )
                    )
                }
                true
            }.getOrDefault(false)
        } else {
            false
        }

        if (!attachedModern) {
            runCatching {
                legacyEqualizer = Equalizer(0, audioSessionId)
            }
        }

        pushBandsToHardware()

        runCatching {
            bassBoost = BassBoost(0, audioSessionId).apply {
                enabled = bassBoostEnabled
                if (strengthSupported) {
                    setStrength(if (bassBoostEnabled) BASS_BOOST_STRENGTH else 0)
                }
            }
        }
    }

    fun setEqEnabled(enabled: Boolean) {
        eqEnabled = enabled
        pushBandsToHardware()
    }

    fun applyPreset(index: Int): EqPreset {
        val safeIdx = index.coerceIn(0, PRESETS.lastIndex)
        currentPresetIndex = safeIdx
        activeCustomPresetId = null
        val preset = PRESETS[safeIdx]
        currentBandsDb = preset.bandsDb
        pushBandsToHardware()
        return preset
    }

    fun applyCustomPreset(preset: CustomEqPreset) {
        currentPresetIndex = -1
        activeCustomPresetId = preset.id
        currentBandsDb = normalizeBandList(preset.bandsDb)
        pushBandsToHardware()
    }

    fun markActiveCustomPreset(id: String?) {
        activeCustomPresetId = id?.takeIf { it.isNotBlank() }
        if (activeCustomPresetId != null) {
            currentPresetIndex = -1
        }
    }

    fun setBandGainDb(bandIndex: Int, db: Float) {
        if (bandIndex !in 0 until BAND_COUNT) return
        val clamped = db.coerceIn(-12f, 12f)
        val updated = normalizeBandList(currentBandsDb).toMutableList()
        updated[bandIndex] = clamped
        currentBandsDb = updated
        currentPresetIndex = -1
        activeCustomPresetId = null
        pushBandsToHardware()
    }

    fun setBassBoostEnabled(enabled: Boolean) {
        bassBoostEnabled = enabled
        runCatching {
            bassBoost?.let { bb ->
                bb.enabled = enabled
                if (bb.strengthSupported) {
                    bb.setStrength(if (enabled) BASS_BOOST_STRENGTH else 0)
                }
            }
        }
    }

    fun setStereoBalance(balance: Float) {
        stereoBalance = balance.coerceIn(-1f, 1f)
    }

    private fun isFlatCurve(): Boolean =
        currentBandsDb.all { abs(it) < 0.05f }

    /**
     * Вычитающая компенсация пиков (Auto Pre-amp):
     * если пользователь поднимает полосы в плюс, вся кривая сдвигается вниз,
     * чтобы пиковый уровень не превышал 0 dB и не возникал цифровой «песок».
     */
    private fun compensatedBandsDb(): List<Float> {
        val bands = normalizeBandList(currentBandsDb)
        val maxBoost = bands.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        if (maxBoost <= 0.1f) return bands
        return bands.map { (it - maxBoost * 0.85f).coerceIn(-12f, 6f) }
    }

    private fun pushBandsToHardware() {
        val shouldBeActive = eqEnabled && !isFlatCurve()
        val effectiveBands = compensatedBandsDb()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val dp = dynamicsProcessing
            if (dp != null) {
                runCatching {
                    dp.enabled = shouldBeActive
                    if (shouldBeActive) {
                        for (i in BAND_FREQS_HZ.indices) {
                            val gain = effectiveBands.getOrElse(i) { 0f }
                            dp.setPreEqBandAllChannelsTo(
                                i,
                                DynamicsProcessing.EqBand(
                                    /* enabled = */ true,
                                    /* cutoffFrequency = */ BAND_FREQS_HZ[i],
                                    /* gain = */ gain,
                                )
                            )
                        }
                    }
                }
                return
            }
        }

        val eq = legacyEqualizer ?: return
        runCatching {
            eq.enabled = shouldBeActive
            if (!shouldBeActive) return@runCatching

            val bands = eq.numberOfBands.toInt()
            if (bands <= 0) return@runCatching
            val range = eq.bandLevelRange
            val minLv = range[0].toInt()
            val maxLv = range[1].toInt()
            val span = (maxLv - minLv) / 2f
            val center = (maxLv + minLv) / 2f

            for (b in 0 until bands) {
                val normPos = if (bands > 1) b.toFloat() / (bands - 1) else 0f
                val curvePos = normPos * (effectiveBands.size - 1)
                val lo = curvePos.toInt().coerceIn(0, effectiveBands.lastIndex)
                val hi = (lo + 1).coerceIn(0, effectiveBands.lastIndex)
                val frac = curvePos - lo
                val db = effectiveBands[lo] + (effectiveBands[hi] - effectiveBands[lo]) * frac
                val normGain = (db / 12f).coerceIn(-1f, 1f)
                val level = (center + normGain * span).toInt().coerceIn(minLv, maxLv).toShort()
                eq.setBandLevel(b.toShort(), level)
            }
        }
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { dynamicsProcessing?.release() }
            dynamicsProcessing = null
        }
        runCatching { legacyEqualizer?.release() }
        runCatching { bassBoost?.release() }
        legacyEqualizer = null
        bassBoost = null
        attachedAudioSessionId = 0
    }

    companion object {
        private const val BASS_BOOST_STRENGTH: Short = 420
        const val BAND_COUNT = 10

        private val BAND_FREQS_HZ = floatArrayOf(
            31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
        )
        val BAND_LABELS = listOf(
            "31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
        )
        val FLAT_BANDS = List(BAND_COUNT) { 0f }

        /**
         * Приводит список полос к 10 значениям.
         * Если передана старая 5-полосная кривая — плавно интерполирует её на 10 полос.
         */
        fun normalizeBandList(raw: List<Float>): List<Float> {
            if (raw.size == BAND_COUNT) {
                return raw.map { it.coerceIn(-12f, 12f) }
            }
            if (raw.size == 5) {
                return List(BAND_COUNT) { i ->
                    val pos = (i.toFloat() / (BAND_COUNT - 1)) * 4f
                    val lo = pos.toInt().coerceIn(0, 4)
                    val hi = (lo + 1).coerceIn(0, 4)
                    val frac = pos - lo
                    (raw[lo] + (raw[hi] - raw[lo]) * frac).coerceIn(-12f, 12f)
                }
            }
            return List(BAND_COUNT) { i -> raw.getOrElse(i) { 0f }.coerceIn(-12f, 12f) }
        }

        val PRESETS = listOf(
            EqPreset("flat", "Ровный", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
            EqPreset("deep", "Глубокий", listOf(5.0f, 4.5f, 3.0f, 1.5f, 0f, -1.0f, -0.5f, 0.5f, 1.5f, 2.0f)),
            EqPreset("vocal", "Вокал", listOf(-2.0f, -1.5f, -0.5f, 0.5f, 2.0f, 3.5f, 3.0f, 2.0f, 1.0f, 0.5f)),
            EqPreset("electronic", "Электро", listOf(4.5f, 4.0f, 2.0f, 0.5f, -1.5f, -1.0f, 0.5f, 2.0f, 3.0f, 3.5f)),
            EqPreset("rock", "Рок", listOf(4.0f, 3.5f, 2.0f, 0.5f, -1.5f, -2.0f, 0.5f, 2.0f, 3.0f, 2.5f)),
            EqPreset("classic", "Классика", listOf(2.0f, 1.5f, 1.0f, 0.5f, 0f, 0f, 0.5f, 1.5f, 2.0f, 2.5f)),
            EqPreset("club", "Клуб", listOf(4.5f, 4.0f, 3.0f, 1.5f, 0.5f, 0f, 1.0f, 1.5f, 1.5f, 1.0f)),
            EqPreset("hiphop", "Хип-хоп", listOf(5.5f, 4.5f, 2.5f, 0.5f, -1.0f, -0.5f, 0.5f, 1.5f, 2.0f, 1.5f)),
            EqPreset("acoustic", "Акустика", listOf(1.5f, 1.0f, 0.5f, 0.5f, 1.5f, 1.0f, 1.5f, 2.0f, 1.5f, 1.0f)),
        )
    }
}