package com.maks.music.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

data class AudioBandEnergy(
    val overall: Float = 0f,
    val bass: Float = 0f,
    val mid: Float = 0f,
    val high: Float = 0f,
    val accent: Float = 0f,
) {
    companion object {
        val ZERO = AudioBandEnergy()
    }
}

/**
 * Плавный L/R стерео-баланс для 16-bit PCM в Media3 AudioProcessor цепочке +
 * безопасный расчёт общей энергии и 3 полос частот (bass/mid/high + accent)
 * без нативного android.media.audiofx.Visualizer.
 * balance в диапазоне [-1f..1f]:
 *  -1f -> L = 1.0, R = 0.0
 *   0f -> L = 1.0, R = 1.0
 *  +1f -> L = 0.0, R = 1.0
 */
class StereoBalanceAudioProcessor : BaseAudioProcessor() {

    @Volatile
    private var balance: Float = 0f

    @Volatile
    private var leftGain: Float = 1f

    @Volatile
    private var rightGain: Float = 1f

    @Volatile
    private var replayGainDb: Float = 0f

    @Volatile
    private var targetReplayGainLinear: Float = 1f

    private var currentReplayGainLinear: Float = 1f

    @Volatile
    var onEnergySample: ((Float) -> Unit)? = null

    @Volatile
    var onAudioBandsSample: ((AudioBandEnergy) -> Unit)? = null

    @Volatile
    private var lastEnergyEmitMs: Long = 0L

    private var sampleRateHz: Float = 44100f
    private var lpState: Double = 0.0
    private var hpPrevIn: Double = 0.0
    private var hpState: Double = 0.0
    private var slowEnergyEnv: Double = 0.0

    fun setBalance(newBalance: Float) {
        val clamped = newBalance.coerceIn(-1f, 1f)
        balance = clamped
        if (clamped <= 0f) {
            leftGain = 1f
            rightGain = (1f + clamped).coerceIn(0f, 1f)
        } else {
            leftGain = (1f - clamped).coerceIn(0f, 1f)
            rightGain = 1f
        }
    }

    fun getBalance(): Float = balance

    fun setReplayGainDb(db: Float) {
        val clamped = if (db.isFinite()) db.coerceIn(-12f, 6f) else 0f
        replayGainDb = clamped
        targetReplayGainLinear = if (abs(clamped) < 0.05f) {
            1f
        } else {
            10.0.pow(clamped / 20.0).toFloat().coerceIn(0.2f, 2.2f)
        }
    }

    fun getReplayGainDb(): Float = replayGainDb

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val isSupported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT &&
            inputAudioFormat.channelCount == 2 &&
            inputAudioFormat.sampleRate > 0
        if (isSupported) {
            sampleRateHz = inputAudioFormat.sampleRate.toFloat()
            lpState = 0.0
            hpPrevIn = 0.0
            hpState = 0.0
            slowEnergyEnv = 0.0
        }
        return if (isSupported) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val lGain = leftGain
        val rGain = rightGain
        val targetRg = targetReplayGainLinear
        val energyCb = onEnergySample
        val bandsCb = onAudioBandsSample
        val nowMs = System.currentTimeMillis()
        val shouldEmitEnergy = (energyCb != null || bandsCb != null) && (nowMs - lastEnergyEmitMs) >= 40L

        val frameBytes = 4 // 2 канала * 2 байта (16-bit PCM)
        val usableBytes = (remaining / frameBytes) * frameBytes
        if (usableBytes <= 0) {
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }

        // Если центр (1.0 / 1.0) и ReplayGain == 1.0 — копируем без потерь, замеряя энергию по необходимости
        val isUnityRg = abs(targetRg - 1f) < 0.001f && abs(currentReplayGainLinear - 1f) < 0.001f
        if (lGain >= 0.999f && rGain >= 0.999f && isUnityRg) {
            currentReplayGainLinear = 1f
            if (shouldEmitEnergy) {
                emitEnergyFromBuffer(inputBuffer, usableBytes, energyCb, bandsCb, nowMs)
            }
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val out = replaceOutputBuffer(remaining)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        out.order(ByteOrder.LITTLE_ENDIAN)

        val frames = usableBytes / frameBytes
        val sampleStride = (frames / 96).coerceAtLeast(1)
        val dtEff = sampleStride / sampleRateHz.coerceAtLeast(8000f)
        val lpAlpha = (dtEff / (dtEff + 0.00085)).coerceIn(0.02, 0.75)   // ~190 Hz
        val hpAlpha = (0.000075 / (dtEff + 0.000075)).coerceIn(0.08, 0.92) // ~2.1 kHz

        var sumSq = 0.0
        var sumBassSq = 0.0
        var sumMidSq = 0.0
        var sumHighSq = 0.0
        var sampledCount = 0
        var rg = currentReplayGainLinear
        val rgStep = (1.0f / (sampleRateHz * 0.025f).coerceAtLeast(160f))

        for (i in 0 until frames) {
            if (rg != targetRg) {
                rg += (targetRg - rg) * rgStep
                if (abs(targetRg - rg) < 0.0005f) rg = targetRg
            }
            val leftSample = inputBuffer.short.toFloat() * (lGain * rg)
            val rightSample = inputBuffer.short.toFloat() * (rGain * rg)
            val scaledL = softLimitPcm16(leftSample)
            val scaledR = softLimitPcm16(rightSample)
            out.putShort(scaledL.toShort())
            out.putShort(scaledR.toShort())

            if (shouldEmitEnergy && i % sampleStride == 0) {
                val mono = (scaledL + scaledR) * (0.5 / 32768.0)
                lpState += lpAlpha * (mono - lpState)
                hpState = hpAlpha * (hpState + mono - hpPrevIn)
                hpPrevIn = mono
                val mid = mono - lpState - hpState

                sumSq += mono * mono
                sumBassSq += lpState * lpState
                sumMidSq += mid * mid
                sumHighSq += hpState * hpState
                sampledCount++
            }
        }

        currentReplayGainLinear = rg

        // Полностью забираем остаток (если буфер не кратен 4 байтам), чтобы не подвешивать DefaultAudioSink
        while (inputBuffer.hasRemaining()) {
            out.put(inputBuffer.get())
        }
        out.flip()

        if (shouldEmitEnergy && sampledCount > 0) {
            emitComputedBands(
                sumSq = sumSq,
                sumBassSq = sumBassSq,
                sumMidSq = sumMidSq,
                sumHighSq = sumHighSq,
                count = sampledCount,
                energyCb = energyCb,
                bandsCb = bandsCb,
                nowMs = nowMs,
            )
        }
    }

    private fun emitEnergyFromBuffer(
        inputBuffer: ByteBuffer,
        usableBytes: Int,
        energyCb: ((Float) -> Unit)?,
        bandsCb: ((AudioBandEnergy) -> Unit)?,
        nowMs: Long,
    ) {
        val frames = usableBytes / 4
        if (frames <= 0) return
        val startPos = inputBuffer.position()
        val prevOrder = inputBuffer.order()
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val sampleStride = (frames / 96).coerceAtLeast(1)
        val dtEff = sampleStride / sampleRateHz.coerceAtLeast(8000f)
        val lpAlpha = (dtEff / (dtEff + 0.00085)).coerceIn(0.02, 0.75)
        val hpAlpha = (0.000075 / (dtEff + 0.000075)).coerceIn(0.08, 0.92)

        var sumSq = 0.0
        var sumBassSq = 0.0
        var sumMidSq = 0.0
        var sumHighSq = 0.0
        var count = 0
        var f = 0
        while (f < frames) {
            val bytePos = startPos + f * 4
            val l = inputBuffer.getShort(bytePos).toInt()
            val r = inputBuffer.getShort(bytePos + 2).toInt()
            val mono = (l + r) * (0.5 / 32768.0)

            lpState += lpAlpha * (mono - lpState)
            hpState = hpAlpha * (hpState + mono - hpPrevIn)
            hpPrevIn = mono
            val mid = mono - lpState - hpState

            sumSq += mono * mono
            sumBassSq += lpState * lpState
            sumMidSq += mid * mid
            sumHighSq += hpState * hpState
            count++
            f += sampleStride
        }
        inputBuffer.order(prevOrder)
        if (count > 0) {
            emitComputedBands(
                sumSq = sumSq,
                sumBassSq = sumBassSq,
                sumMidSq = sumMidSq,
                sumHighSq = sumHighSq,
                count = count,
                energyCb = energyCb,
                bandsCb = bandsCb,
                nowMs = nowMs,
            )
        }
    }

    private fun emitComputedBands(
        sumSq: Double,
        sumBassSq: Double,
        sumMidSq: Double,
        sumHighSq: Double,
        count: Int,
        energyCb: ((Float) -> Unit)?,
        bandsCb: ((AudioBandEnergy) -> Unit)?,
        nowMs: Long,
    ) {
        lastEnergyEmitMs = nowMs
        val inv = 1.0 / count
        val rmsOverall = sqrt(sumSq * inv).toFloat()
        val overall = (rmsOverall * 2.8f).coerceIn(0f, 1f)
        energyCb?.invoke(overall)

        if (bandsCb != null) {
            val bass = (sqrt(sumBassSq * inv).toFloat() * 3.4f).coerceIn(0f, 1f)
            val mid = (sqrt(sumMidSq * inv).toFloat() * 3.6f).coerceIn(0f, 1f)
            val high = (sqrt(sumHighSq * inv).toFloat() * 4.8f).coerceIn(0f, 1f)

            val instFocus = overall * 0.55 + bass * 0.45
            val envRate = if (instFocus > slowEnergyEnv) 0.14 else 0.04
            slowEnergyEnv += (instFocus - slowEnergyEnv) * envRate
            val accentDelta = (instFocus - slowEnergyEnv).coerceAtLeast(0.0)
            val accent = (accentDelta * 3.8).toFloat().coerceIn(0f, 1f)

            bandsCb(
                AudioBandEnergy(
                    overall = overall,
                    bass = bass,
                    mid = mid,
                    high = high,
                    accent = accent,
                )
            )
        }
    }

    private fun softLimitPcm16(sample: Float): Int {
        val knee = 29500f
        val absVal = abs(sample)
        if (absVal <= knee) return sample.toInt()
        val headroom = 32767f - knee
        val over = (absVal - knee) / headroom
        val limited = knee + headroom * tanh(over.toDouble()).toFloat()
        val signed = if (sample >= 0f) limited else -limited
        return signed.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
    }
}
