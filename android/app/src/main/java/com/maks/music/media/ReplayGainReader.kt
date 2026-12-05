package com.maks.music.media

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.log10
import kotlin.math.pow

/**
 * Быстрый локальный парсер тегов выравнивания громкости (ReplayGain / EBU R128 / Apple SoundCheck).
 * Поддерживает MP3 (ID3v2 TXXX + iTunNORM), FLAC (Vorbis Comment), Ogg/Opus и M4A/MP4.
 * Читает только ограниченный заголовок файла (до 512 КБ) и кэширует результат в SharedPreferences.
 */
class ReplayGainReader(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val memCache = ConcurrentHashMap<String, Float>()

    data class GainTag(
        val gainDb: Float,
        val peak: Float? = null,
    ) {
        /**
         * Безопасное усиление в дБ с защитой от клиппинга по peak-тегу.
         */
        fun safeGainDb(): Float {
            var db = gainDb.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
            val p = peak
            if (p != null && p > 0.01f && p < 10f) {
                val linear = 10.0.pow(db / 20.0)
                val maxLinear = 0.98 / p.toDouble()
                if (linear > maxLinear) {
                    db = (20.0 * log10(maxLinear)).toFloat().coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
                }
            }
            return db
        }
    }

    /**
     * Возвращает безопасную поправку громкости в дБ или null, если в файле нет ReplayGain/R128/iTunNORM тегов.
     */
    fun readGainDb(track: LocalTrack): Float? {
        val key = track.id.trim()
        if (key.isNotEmpty()) {
            memCache[key]?.let { cached ->
                return if (cached <= NO_TAG_SENTINEL + 1f) null else cached
            }
            if (prefs.contains(key)) {
                val saved = prefs.getFloat(key, NO_TAG_SENTINEL)
                memCache[key] = saved
                return if (saved <= NO_TAG_SENTINEL + 1f) null else saved
            }
        }

        val scheme = track.contentUri.scheme.orEmpty().lowercase()
        if (scheme != "content" && scheme != "file") return null

        val header = readBoundedHeader(track.contentUri, MAX_HEADER_BYTES) ?: return null
        val parsed = parseHeader(header)
        val resultDb = parsed?.safeGainDb()

        if (key.isNotEmpty()) {
            val stored = resultDb ?: NO_TAG_SENTINEL
            memCache[key] = stored
            runCatching { prefs.edit().putFloat(key, stored).apply() }
        }
        return resultDb
    }

    private fun readBoundedHeader(uri: Uri, maxBytes: Int): ByteArray? {
        return runCatching {
            val stream: InputStream = if (uri.scheme.equals("file", ignoreCase = true)) {
                val p = uri.path ?: return@runCatching null
                val f = File(p)
                if (!f.exists() || !f.isFile) return@runCatching null
                FileInputStream(f)
            } else {
                context.contentResolver.openInputStream(uri) ?: return@runCatching null
            }
            stream.use { input ->
                val buf = ByteArray(maxBytes)
                var total = 0
                while (total < maxBytes) {
                    val n = input.read(buf, total, maxBytes - total)
                    if (n <= 0) break
                    total += n
                }
                if (total <= 12) null else if (total == maxBytes) buf else buf.copyOf(total)
            }
        }.getOrNull()
    }

    private fun parseHeader(data: ByteArray): GainTag? {
        if (data.size < 12) return null
        // 1. ID3v2 (MP3 / AAC / AIFF / FLAC с ID3-префиксом)
        if (data[0] == 'I'.code.toByte() && data[1] == 'D'.code.toByte() && data[2] == '3'.code.toByte()) {
            parseId3v2(data)?.let { return it }
        }
        // 2. FLAC (fLaC)
        if (data[0] == 'f'.code.toByte() && data[1] == 'L'.code.toByte() &&
            data[2] == 'a'.code.toByte() && data[3] == 'C'.code.toByte()
        ) {
            parseFlac(data)?.let { return it }
        }
        // 3. Ogg (Vorbis / Opus)
        if (data[0] == 'O'.code.toByte() && data[1] == 'g'.code.toByte() &&
            data[2] == 'g'.code.toByte() && data[3] == 'S'.code.toByte()
        ) {
            parseAsciiCommentScan(data)?.let { return it }
        }
        // 4. MP4 / M4A (ftyp at offset 4)
        if (data[4] == 'f'.code.toByte() && data[5] == 't'.code.toByte() &&
            data[6] == 'y'.code.toByte() && data[7] == 'p'.code.toByte()
        ) {
            parseMp4Scan(data)?.let { return it }
        }
        return null
    }

    private fun parseId3v2(data: ByteArray): GainTag? {
        val major = data[3].toInt() and 0xFF
        if (major < 3 || major > 4) return null
        val flags = data[5].toInt() and 0xFF
        val tagSize = readSynchsafeInt(data, 6)
        val end = (10 + tagSize).coerceAtMost(data.size)
        var pos = 10

        // Пропускаем extended header, если есть
        if ((flags and 0x40) != 0 && pos + 4 <= end) {
            val extSize = if (major == 4) readSynchsafeInt(data, pos) else readBeInt(data, pos)
            pos += if (major == 4) extSize.coerceAtLeast(6) else (extSize + 4).coerceAtLeast(4)
        }

        var trackGain: Float? = null
        var albumGain: Float? = null
        var trackPeak: Float? = null
        var soundCheckDb: Float? = null

        while (pos + 10 <= end) {
            val f0 = data[pos].toInt() and 0xFF
            if (f0 == 0) break // padding
            val frameId = String(data, pos, 4, Charsets.ISO_8859_1)
            val frameSize = if (major == 4) readSynchsafeInt(data, pos + 4) else readBeInt(data, pos + 4)
            pos += 10
            if (frameSize <= 0 || pos + frameSize > end) break

            if (frameId == "TXXX" && frameSize > 2) {
                val encoding = data[pos].toInt() and 0xFF
                val (desc, value) = splitEncodedPair(data, pos + 1, frameSize - 1, encoding)
                when (desc.trim().lowercase()) {
                    "replaygain_track_gain" -> parseDbValue(value)?.let { trackGain = it }
                    "replaygain_album_gain" -> parseDbValue(value)?.let { albumGain = it }
                    "replaygain_track_peak" -> value.trim().replace(',', '.').toFloatOrNull()?.let { trackPeak = it }
                    "r128_track_gain" -> value.trim().toIntOrNull()?.let { q -> trackGain = (q / 256.0f) + 5.0f }
                }
            } else if (frameId == "COMM" && frameSize > 5) {
                val encoding = data[pos].toInt() and 0xFF
                // pos+1..pos+3 = language
                val (desc, value) = splitEncodedPair(data, pos + 4, frameSize - 4, encoding)
                if (desc.trim().equals("iTunNORM", ignoreCase = true)) {
                    parseITunNormDb(value)?.let { soundCheckDb = it }
                }
            }
            pos += frameSize
        }

        val gain = trackGain ?: albumGain ?: soundCheckDb ?: return null
        return GainTag(gainDb = gain, peak = trackPeak)
    }

    private fun parseFlac(data: ByteArray): GainTag? {
        var pos = 4
        while (pos + 4 <= data.size) {
            val header = data[pos].toInt() and 0xFF
            val isLast = (header and 0x80) != 0
            val blockType = header and 0x7F
            val len = ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or
                (data[pos + 3].toInt() and 0xFF)
            pos += 4
            if (len < 0 || pos + len > data.size) break
            if (blockType == 4) {
                parseVorbisCommentBlock(data, pos, pos + len)?.let { return it }
            }
            pos += len
            if (isLast) break
        }
        return null
    }

    private fun parseVorbisCommentBlock(data: ByteArray, start: Int, end: Int): GainTag? {
        var pos = start
        if (pos + 4 > end) return null
        val vendorLen = readLeInt(data, pos)
        pos += 4
        if (vendorLen < 0 || pos + vendorLen + 4 > end) return null
        pos += vendorLen
        val count = readLeInt(data, pos).coerceIn(0, 512)
        pos += 4

        var trackGain: Float? = null
        var albumGain: Float? = null
        var trackPeak: Float? = null

        for (i in 0 until count) {
            if (pos + 4 > end) break
            val itemLen = readLeInt(data, pos)
            pos += 4
            if (itemLen < 0 || pos + itemLen > end) break
            val entry = String(data, pos, itemLen, Charsets.UTF_8)
            pos += itemLen
            val eq = entry.indexOf('=')
            if (eq <= 0) continue
            val k = entry.substring(0, eq).trim().lowercase()
            val v = entry.substring(eq + 1).trim()
            when (k) {
                "replaygain_track_gain" -> parseDbValue(v)?.let { trackGain = it }
                "replaygain_album_gain" -> parseDbValue(v)?.let { albumGain = it }
                "replaygain_track_peak" -> v.replace(',', '.').toFloatOrNull()?.let { trackPeak = it }
                "r128_track_gain" -> v.toIntOrNull()?.let { q -> trackGain = (q / 256.0f) + 5.0f }
                "r128_album_gain" -> v.toIntOrNull()?.let { q -> albumGain = (q / 256.0f) + 5.0f }
            }
        }
        val gain = trackGain ?: albumGain ?: return null
        return GainTag(gainDb = gain, peak = trackPeak)
    }

    private fun parseAsciiCommentScan(data: ByteArray): GainTag? {
        val scanLen = data.size.coerceAtMost(96 * 1024)
        val text = String(data, 0, scanLen, Charsets.ISO_8859_1)
        val r128Match = R128_REGEX.find(text)
        val rgTrack = RG_TRACK_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { parseDbValue(it) }
        val rgAlbum = RG_ALBUM_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { parseDbValue(it) }
        val rgPeak = RG_PEAK_REGEX.find(text)?.groupValues?.getOrNull(1)?.replace(',', '.')?.toFloatOrNull()
        val r128Gain = r128Match?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { (it / 256.0f) + 5.0f }
        val gain = rgTrack ?: r128Gain ?: rgAlbum ?: return null
        return GainTag(gainDb = gain, peak = rgPeak)
    }

    private fun parseMp4Scan(data: ByteArray): GainTag? {
        val text = String(data, 0, data.size, Charsets.ISO_8859_1)
        val rgMatch = MP4_RG_REGEX.find(text)?.groupValues?.getOrNull(1)?.let { parseDbValue(it) }
        if (rgMatch != null) return GainTag(gainDb = rgMatch)
        val normIdx = text.indexOf("iTunNORM", ignoreCase = true)
        if (normIdx >= 0) {
            val sliceEnd = (normIdx + 180).coerceAtMost(text.length)
            val slice = text.substring(normIdx, sliceEnd)
            parseITunNormDb(slice)?.let { return GainTag(gainDb = it) }
        }
        return null
    }

    private fun splitEncodedPair(data: ByteArray, offset: Int, len: Int, encoding: Int): Pair<String, String> {
        if (len <= 0) return "" to ""
        return when (encoding) {
            1, 2 -> {
                // UTF-16 / UTF-16BE (двойной нулевой терминатор)
                var sep = -1
                var i = 0
                while (i + 1 < len) {
                    if (data[offset + i].toInt() == 0 && data[offset + i + 1].toInt() == 0) {
                        sep = i
                        break
                    }
                    i += 2
                }
                val cs: Charset = if (encoding == 2) Charsets.UTF_16BE else Charsets.UTF_16
                if (sep < 0) {
                    "" to String(data, offset, len, cs).trim('\u0000', '\uFEFF')
                } else {
                    val left = String(data, offset, sep, cs).trim('\u0000', '\uFEFF')
                    val rightStart = offset + sep + 2
                    val rightLen = (len - sep - 2).coerceAtLeast(0)
                    val right = String(data, rightStart, rightLen, cs).trim('\u0000', '\uFEFF')
                    left to right
                }
            }
            else -> {
                val cs: Charset = if (encoding == 3) Charsets.UTF_8 else Charsets.ISO_8859_1
                var sep = -1
                for (i in 0 until len) {
                    if (data[offset + i].toInt() == 0) {
                        sep = i
                        break
                    }
                }
                if (sep < 0) {
                    "" to String(data, offset, len, cs).trim('\u0000')
                } else {
                    val left = String(data, offset, sep, cs).trim('\u0000')
                    val rightStart = offset + sep + 1
                    val rightLen = (len - sep - 1).coerceAtLeast(0)
                    val right = String(data, rightStart, rightLen, cs).trim('\u0000')
                    left to right
                }
            }
        }
    }

    private fun parseDbValue(raw: String): Float? {
        val m = DB_NUMBER_REGEX.find(raw.replace(',', '.')) ?: return null
        val v = m.value.toFloatOrNull() ?: return null
        if (!v.isFinite() || v < -30f || v > 30f) return null
        return v
    }

    /**
     * Конвертирует Apple SoundCheck (`iTunNORM`: 10 8-символьных hex-чисел) в dB.
     */
    private fun parseITunNormDb(raw: String): Float? {
        val hexMatches = HEX8_REGEX.findAll(raw).take(4).mapNotNull {
            it.value.toLongOrNull(16)
        }.toList()
        if (hexMatches.size < 2) return null
        val v0 = hexMatches[0].coerceAtLeast(1L)
        val v1 = hexMatches[1].coerceAtLeast(1L)
        val ref = maxOf(v0, v1)
        if (ref <= 1L) return null
        val db = (-10.0 * log10(ref.toDouble() / 1000.0)).toFloat()
        if (!db.isFinite() || db < -24f || db > 24f) return null
        return db
    }

    private fun readSynchsafeInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7F) shl 21) or
            ((b[o + 1].toInt() and 0x7F) shl 14) or
            ((b[o + 2].toInt() and 0x7F) shl 7) or
            (b[o + 3].toInt() and 0x7F)

    private fun readBeInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)

    private fun readLeInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    companion object {
        private const val PREFS_NAME = "maks_replaygain_cache_v1"
        private const val NO_TAG_SENTINEL = -999f
        private const val MAX_HEADER_BYTES = 512 * 1024
        private const val MIN_GAIN_DB = -12f
        private const val MAX_GAIN_DB = 6f

        private val DB_NUMBER_REGEX = Regex("""[+-]?\d+(?:\.\d+)?""")
        private val HEX8_REGEX = Regex("""\b[0-9A-Fa-f]{8}\b""")
        private val RG_TRACK_REGEX = Regex("""(?i)REPLAYGAIN_TRACK_GAIN=([+-]?\d+(?:[.,]\d+)?)""")
        private val RG_ALBUM_REGEX = Regex("""(?i)REPLAYGAIN_ALBUM_GAIN=([+-]?\d+(?:[.,]\d+)?)""")
        private val RG_PEAK_REGEX = Regex("""(?i)REPLAYGAIN_TRACK_PEAK=(\d+(?:[.,]\d+)?)""")
        private val R128_REGEX = Regex("""(?i)R128_TRACK_GAIN=([+-]?\d+)""")
        private val MP4_RG_REGEX = Regex("""(?i)replaygain_track_gain.{1,32}?([+-]?\d+(?:[.,]\d+)?)\s*dB""")
    }
}
