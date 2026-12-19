package com.maks.music.media

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset

data class LyricLine(
    val timeMs: Long, // -1L для обычного текста без таймингов
    val text: String,
)

object LyricsExtractor {

    private val LRC_TAG_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private const val LYRICS_CACHE_DIR = "lyrics_cache"

    fun extract(
        context: Context,
        uri: Uri,
        trackId: String = "",
        displayName: String = "",
        sidecarUri: Uri? = null,
    ): List<LyricLine> {
        if (trackId.isNotBlank()) {
            loadCustomLyrics(context, trackId)?.let { custom ->
                if (custom.isNotEmpty()) return custom
            }
        }
        if (sidecarUri != null) {
            val indexedSidecar = runCatching { readTextFromUri(context, sidecarUri) }.getOrNull()
            if (!indexedSidecar.isNullOrBlank()) {
                val parsed = parseLyrics(indexedSidecar)
                if (parsed.isNotEmpty()) return parsed
            }
        }
        val sidecar = runCatching { readSidecarLrc(context, uri, displayName) }.getOrNull()
        if (!sidecar.isNullOrBlank()) {
            val parsed = parseLyrics(sidecar)
            if (parsed.isNotEmpty()) return parsed
        }
        val raw = runCatching { readRawLyrics(context, uri) }.getOrNull() ?: return emptyList()
        return parseLyrics(raw)
    }

    fun decodeTextBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val utf8 = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        if (!utf8.contains('\uFFFD')) return utf8
        val win1251 = runCatching {
            String(bytes, Charset.forName("windows-1251")).removePrefix("\uFEFF")
        }.getOrNull()
        return if (!win1251.isNullOrBlank()) win1251 else utf8
    }

    fun readTextFromUri(context: Context, uri: Uri, maxBytes: Int = 512 * 1024): String? {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(8192)
            val out = ByteArrayOutputStream()
            var total = 0
            while (total < maxBytes) {
                val toRead = minOf(buffer.size, maxBytes - total)
                val read = input.read(buffer, 0, toRead)
                if (read <= 0) break
                out.write(buffer, 0, read)
                total += read
            }
            out.toByteArray()
        } ?: return null
        return decodeTextBytes(bytes)
    }

    fun loadCustomLyrics(context: Context, trackId: String): List<LyricLine>? {
        if (trackId.isBlank()) return null
        val file = File(File(context.filesDir, LYRICS_CACHE_DIR), safeCacheKey(trackId) + ".lrc")
        if (!file.exists() || !file.canRead()) return null
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return parseLyrics(raw)
    }

    fun saveCustomLyrics(context: Context, trackId: String, rawText: String): List<LyricLine> {
        val parsed = parseLyrics(rawText)
        if (trackId.isBlank() || parsed.isEmpty()) return parsed
        runCatching {
            val dir = File(context.filesDir, LYRICS_CACHE_DIR).apply { mkdirs() }
            File(dir, safeCacheKey(trackId) + ".lrc").writeText(rawText, Charsets.UTF_8)
        }
        return parsed
    }

    fun clearCustomLyrics(context: Context, trackId: String) {
        if (trackId.isBlank()) return
        runCatching {
            val file = File(File(context.filesDir, LYRICS_CACHE_DIR), safeCacheKey(trackId) + ".lrc")
            if (file.exists()) file.delete()
        }
    }

    private fun safeCacheKey(trackId: String): String =
        trackId.replace(Regex("""[^a-zA-Z0-9._-]"""), "_").take(120)

    private fun readSidecarLrc(context: Context, audioUri: Uri, displayName: String): String? {
        if (audioUri.scheme.equals("file", ignoreCase = true)) {
            val audioFile = audioUri.path?.let(::File) ?: return null
            val stem = audioFile.nameWithoutExtension
            val parent = audioFile.parentFile ?: return null
            val lrcFile = listOf("$stem.lrc", "$stem.LRC", "$stem.txt")
                .map { File(parent, it) }
                .firstOrNull { it.exists() && it.isFile && it.canRead() && it.length() in 1..262_144L }
                ?: return null
            return decodeTextBytes(lrcFile.readBytes())
        }
        if (audioUri.scheme.equals("content", ignoreCase = true) && DocumentsContract.isDocumentUri(context, audioUri)) {
            val doc = DocumentFile.fromSingleUri(context, audioUri) ?: return null
            val parent = doc.parentFile ?: return null
            val baseName = (doc.name ?: displayName).substringBeforeLast('.')
            if (baseName.isBlank()) return null
            val targetName = "$baseName.lrc"
            val lrcDoc = parent.findFile(targetName) ?: parent.findFile("$baseName.LRC") ?: return null
            if (!lrcDoc.isFile || !lrcDoc.canRead()) return null
            return readTextFromUri(context, lrcDoc.uri, maxBytes = 262_144)
        }
        return null
    }

    fun parseLyrics(raw: String): List<LyricLine> {
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val synced = mutableListOf<LyricLine>()
        val plain = mutableListOf<LyricLine>()

        for (line in lines) {
            val matches = LRC_TAG_REGEX.findAll(line).toList()
            if (matches.isNotEmpty()) {
                val text = LRC_TAG_REGEX.replace(line, "").trim()
                if (text.isEmpty()) continue
                for (m in matches) {
                    val min = m.groupValues[1].toLongOrNull() ?: 0L
                    val sec = m.groupValues[2].toLongOrNull() ?: 0L
                    val fracStr = m.groupValues[3]
                    val ms = when (fracStr.length) {
                        0 -> 0L
                        1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                        else -> (fracStr.take(3).toLongOrNull() ?: 0L)
                    }
                    synced += LyricLine(timeMs = (min * 60_000L) + (sec * 1_000L) + ms, text = text)
                }
            } else {
                val trimmed = line.trim()
                if (trimmed.isNotEmpty() && !trimmed.startsWith("[")) {
                    plain += LyricLine(timeMs = -1L, text = trimmed)
                }
            }
        }

        return if (synced.isNotEmpty()) {
            synced.sortedBy { it.timeMs }
        } else {
            plain
        }
    }

    private fun readRawLyrics(context: Context, uri: Uri): String? {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            // Читаем заголовок (до 1 МБ достаточно для ID3v2 / FLAC Vorbis / M4A metadata)
            val buffer = ByteArray(16 * 1024)
            val out = ByteArrayOutputStream()
            var total = 0
            val maxRead = 1024 * 1024
            while (total < maxRead) {
                val toRead = minOf(buffer.size, maxRead - total)
                val read = input.read(buffer, 0, toRead)
                if (read <= 0) break
                out.write(buffer, 0, read)
                total += read
            }
            out.toByteArray()
        } ?: return null

        if (bytes.size < 16) return null

        // 1. MP3 ID3v2 (USLT)
        if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) {
            parseId3v2Uslt(bytes)?.let { return it }
        }

        // 2. FLAC Vorbis Comment (LYRICS= / UNSYNCEDLYRICS=)
        if (bytes[0] == 'f'.code.toByte() && bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'a'.code.toByte() && bytes[3] == 'C'.code.toByte()
        ) {
            parseFlacLyrics(bytes)?.let { return it }
        }

        // 3. M4A / MP4 (©lyr)
        parseMp4Lyrics(bytes)?.let { return it }

        // 4. OGG / прочие теги с LYRICS=
        if (containsLyricsMarker(bytes)) {
            parseVorbisScan(bytes)?.let { return it }
        }

        return null
    }

    private fun containsLyricsMarker(data: ByteArray): Boolean {
        val markers = arrayOf(
            "LYRICS=".toByteArray(Charsets.ISO_8859_1),
            "UNSYNCEDLYRICS=".toByteArray(Charsets.ISO_8859_1),
            "lyrics=".toByteArray(Charsets.ISO_8859_1),
        )
        for (marker in markers) {
            if (marker.isEmpty() || data.size < marker.size) continue
            for (i in 0..data.size - marker.size) {
                var match = true
                for (j in marker.indices) {
                    if (data[i + j] != marker[j]) {
                        match = false
                        break
                    }
                }
                if (match) return true
            }
        }
        return false
    }

    private fun parseId3v2Uslt(data: ByteArray): String? {
        val version = data[3].toInt() and 0xFF
        val tagSize = syncSafeInt(data, 6)
        val limit = minOf(data.size, 10 + tagSize)
        var pos = 10

        while (pos + 10 <= limit) {
            val frameId = String(data, pos, 4, Charsets.ISO_8859_1)
            if (frameId[0] == '\u0000') break
            val frameSize = if (version >= 4) syncSafeInt(data, pos + 4) else bigEndianInt(data, pos + 4)
            if (frameSize <= 0 || pos + 10 + frameSize > data.size) break

            if (frameId == "USLT") {
                val contentStart = pos + 10
                val encoding = data[contentStart].toInt() and 0xFF
                var textStart = contentStart + 4
                val frameEnd = contentStart + frameSize
                if (textStart >= frameEnd) return null

                val charset: Charset = when (encoding) {
                    1 -> Charsets.UTF_16
                    2 -> Charsets.UTF_16BE
                    3 -> Charsets.UTF_8
                    else -> Charsets.ISO_8859_1
                }

                if (encoding == 1 || encoding == 2) {
                    var scan = textStart
                    var foundTerm = false
                    while (scan + 1 < frameEnd) {
                        if (data[scan] == 0.toByte() && data[scan + 1] == 0.toByte()) {
                            textStart = scan + 2
                            foundTerm = true
                            break
                        }
                        scan += 2
                    }
                    if (!foundTerm && (frameEnd - textStart) >= 2 &&
                        data[frameEnd - 2] == 0.toByte() && data[frameEnd - 1] == 0.toByte()
                    ) {
                        // Завершающий нулевой символ уже в конце
                    }
                } else {
                    while (textStart < frameEnd) {
                        if (data[textStart] == 0.toByte()) {
                            textStart += 1
                            break
                        }
                        textStart += 1
                    }
                }

                if (textStart < frameEnd) {
                    val decoded = String(data, textStart, frameEnd - textStart, charset)
                        .trim('\u0000', '\uFEFF', ' ', '\n', '\r')
                    if (decoded.isNotBlank()) return decoded
                }
            }
            pos += 10 + frameSize
        }
        return null
    }

    private fun parseFlacLyrics(data: ByteArray): String? {
        var pos = 4
        while (pos + 4 <= data.size) {
            val header = data[pos].toInt() and 0xFF
            val isLast = (header and 0x80) != 0
            val blockType = header and 0x7F
            val length = ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or
                (data[pos + 3].toInt() and 0xFF)
            pos += 4
            if (pos + length > data.size) break

            if (blockType == 4) { // VORBIS_COMMENT
                parseVorbisCommentBlock(data, pos, pos + length)?.let { return it }
            }
            pos += length
            if (isLast) break
        }
        return null
    }

    private fun parseVorbisCommentBlock(data: ByteArray, start: Int, end: Int): String? {
        var p = start
        if (p + 4 > end) return null
        val vendorLen = littleEndianInt(data, p)
        if (vendorLen < 0 || p + 4 + vendorLen > end) return null
        p += 4 + vendorLen
        if (p + 4 > end) return null
        val count = littleEndianInt(data, p)
        if (count < 0 || count > 10_000) return null
        p += 4
        for (i in 0 until count) {
            if (p + 4 > end) break
            val len = littleEndianInt(data, p)
            p += 4
            if (len <= 0 || p + len > end) break
            val entry = String(data, p, len, Charsets.UTF_8)
            p += len
            val eqIdx = entry.indexOf('=')
            if (eqIdx > 0) {
                val key = entry.substring(0, eqIdx).uppercase()
                if (key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "SYNCEDLYRICS") {
                    val value = entry.substring(eqIdx + 1).trim()
                    if (value.isNotBlank()) return value
                }
            }
        }
        return null
    }

    private fun parseVorbisScan(data: ByteArray): String? {
        val text = String(data, Charsets.UTF_8)
        val markers = listOf("LYRICS=", "UNSYNCEDLYRICS=", "lyrics=")
        for (marker in markers) {
            val idx = text.indexOf(marker)
            if (idx >= 0) {
                val start = idx + marker.length
                val end = text.indexOf('\u0000', start).let { if (it > start) it else minOf(text.length, start + 32_768) }
                val candidate = text.substring(start, end).trim()
                if (candidate.length > 10) return candidate
            }
        }
        return null
    }

    private fun parseMp4Lyrics(data: ByteArray): String? {
        for (i in 0 until data.size - 24) {
            if (data[i] == 0xA9.toByte() &&
                data[i + 1] == 'l'.code.toByte() &&
                data[i + 2] == 'y'.code.toByte() &&
                data[i + 3] == 'r'.code.toByte()
            ) {
                val dataAtomPos = i + 4
                if (dataAtomPos + 16 < data.size &&
                    data[dataAtomPos + 4] == 'd'.code.toByte() &&
                    data[dataAtomPos + 5] == 'a'.code.toByte() &&
                    data[dataAtomPos + 6] == 't'.code.toByte() &&
                    data[dataAtomPos + 7] == 'a'.code.toByte()
                ) {
                    val atomSize = bigEndianInt(data, dataAtomPos)
                    val textStart = dataAtomPos + 16
                    val textLen = atomSize - 16
                    if (textLen > 0 && textStart + textLen <= data.size) {
                        val lyrics = String(data, textStart, textLen, Charsets.UTF_8).trim()
                        if (lyrics.isNotBlank()) return lyrics
                    }
                }
            }
        }
        return null
    }

    private fun syncSafeInt(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0x7F) shl 21) or
            ((b[offset + 1].toInt() and 0x7F) shl 14) or
            ((b[offset + 2].toInt() and 0x7F) shl 7) or
            (b[offset + 3].toInt() and 0x7F)

    private fun bigEndianInt(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 24) or
            ((b[offset + 1].toInt() and 0xFF) shl 16) or
            ((b[offset + 2].toInt() and 0xFF) shl 8) or
            (b[offset + 3].toInt() and 0xFF)

    private fun littleEndianInt(b: ByteArray, offset: Int): Int =
        (b[offset].toInt() and 0xFF) or
            ((b[offset + 1].toInt() and 0xFF) shl 8) or
            ((b[offset + 2].toInt() and 0xFF) shl 16) or
            ((b[offset + 3].toInt() and 0xFF) shl 24)
}