package com.maks.music.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Плавный L/R стерео-баланс для 16-bit PCM в Media3 AudioProcessor цепочке +
 * безопасный расчёт уровня энергии музыки (RMS) без нативного android.media.audiofx.Visualizer.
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
    var onEnergySample: ((Float) -> Unit)? = null

    @Volatile
    private var lastEnergyEmitMs: Long = 0L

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

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val isSupported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT &&
            inputAudioFormat.channelCount == 2 &&
            inputAudioFormat.sampleRate > 0
        return if (isSupported) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val lGain = leftGain
        val rGain = rightGain
        val energyCb = onEnergySample
        val nowMs = System.currentTimeMillis()
        val shouldEmitEnergy = energyCb != null && (nowMs - lastEnergyEmitMs) >= 45L

        val frameBytes = 4 // 2 канала * 2 байта (16-bit PCM)
        val usableBytes = (remaining / frameBytes) * frameBytes
        if (usableBytes <= 0) {
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }

        // Если центр (1.0 / 1.0) — копируем без потерь, но при необходимости замеряем RMS для анимаций
        if (lGain >= 0.999f && rGain >= 0.999f) {
            if (shouldEmitEnergy) {
                emitEnergyFromBuffer(inputBuffer, usableBytes, energyCb!!, nowMs)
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
        var sumSq = 0.0
        var sampledCount = 0
        val sampleStride = (frames / 64).coerceAtLeast(1)

        for (i in 0 until frames) {
            val leftSample = inputBuffer.short.toInt()
            val rightSample = inputBuffer.short.toInt()
            val scaledL = (leftSample * lGain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val scaledR = (rightSample * rGain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out.putShort(scaledL.toShort())
            out.putShort(scaledR.toShort())

            if (shouldEmitEnergy && i % sampleStride == 0) {
                val mono = (scaledL + scaledR) * (0.5 / 32768.0)
                sumSq += mono * mono
                sampledCount++
            }
        }

        // Полностью забираем остаток (если буфер не кратен 4 байтам), чтобы не подвешивать DefaultAudioSink
        while (inputBuffer.hasRemaining()) {
            out.put(inputBuffer.get())
        }
        out.flip()

        if (shouldEmitEnergy && sampledCount > 0) {
            lastEnergyEmitMs = nowMs
            val rms = sqrt(sumSq / sampledCount).toFloat()
            energyCb?.invoke((rms * 2.8f).coerceIn(0f, 1f))
        }
    }

    private fun emitEnergyFromBuffer(
        inputBuffer: ByteBuffer,
        usableBytes: Int,
        energyCb: (Float) -> Unit,
        nowMs: Long,
    ) {
        val frames = usableBytes / 4
        if (frames <= 0) return
        val startPos = inputBuffer.position()
        val prevOrder = inputBuffer.order()
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val sampleStride = (frames / 64).coerceAtLeast(1)
        var sumSq = 0.0
        var count = 0
        var f = 0
        while (f < frames) {
            val bytePos = startPos + f * 4
            val l = inputBuffer.getShort(bytePos).toInt()
            val r = inputBuffer.getShort(bytePos + 2).toInt()
            val mono = (l + r) * (0.5 / 32768.0)
            sumSq += mono * mono
            count++
            f += sampleStride
        }
        inputBuffer.order(prevOrder)
        if (count > 0) {
            lastEnergyEmitMs = nowMs
            val rms = sqrt(sumSq / count).toFloat()
            energyCb((rms * 2.8f).coerceIn(0f, 1f))
        }
    }
}
