package com.maks.music.media

import android.content.Context
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/**
 * Прямой бинарный парсер встроенных обложек и тегов жанра для MP3 (ID3v2.2/2.3/2.4),
 * FLAC (METADATA_BLOCK_PICTURE / VORBIS_COMMENT), MP4/M4A (covr / ©gen / gnre) и Ogg/Opus.
 * Используется как надёжный фолбэк, когда Android MediaMetadataRetriever возвращает null
 * на SAF URI, нестандартных APIC-фреймах, FLAC/Opus или обложках с лишними байтами перед заголовком.
 */
object EmbeddedCoverParser {

    private const val MAX_HEADER_SCAN_BYTES = 16 * 1024 * 1024
    private const val MAX_OGG_SCAN_BYTES = 2 * 1024 * 1024

    // Стандартная таблица ID3v1 / Winamp жанров (0..191)
    private val ID3V1_GENRES = arrayOf(
        "blues", "classic rock", "country", "dance", "disco", "funk", "grunge", "hip-hop",
        "jazz", "metal", "new age", "oldies", "other", "pop", "r&b", "rap",
        "reggae", "rock", "techno", "industrial", "alternative", "ska", "death metal", "pranks",
        "soundtrack", "euro-techno", "ambient", "trip-hop", "vocal", "jazz+funk", "fusion", "trance",
        "classical", "instrumental", "acid", "house", "game", "sound clip", "gospel", "noise",
        "alternative rock", "bass", "soul", "punk", "space", "meditative", "instrumental pop", "instrumental rock",
        "ethnic", "gothic", "darkwave", "techno-industrial", "electronic", "pop-folk", "eurodance", "dream",
        "southern rock", "comedy", "cult", "gangsta", "top 40", "christian rap", "pop/funk", "jungle",
        "native american", "cabaret", "new wave", "psychedelic", "rave", "showtunes", "trailer", "lo-fi",
        "tribal", "acid punk", "acid jazz", "polka", "retro", "musical", "rock & roll", "hard rock",
        "folk", "folk-rock", "national folk", "swing", "fast fusion", "bebop", "latin", "revival",
        "celtic", "bluegrass", "avantgarde", "gothic rock", "progressive rock", "psychedelic rock", "symphonic rock", "slow rock",
        "big band", "chorus", "easy listening", "acoustic", "humour", "speech", "chanson", "opera",
        "chamber music", "sonata", "symphony", "booty bass", "primus", "porn groove", "satire", "slow jam",
        "club", "tango", "samba", "folklore", "ballad", "power ballad", "rhythmic soul", "freestyle",
        "duet", "punk rock", "drum solo", "a capella", "euro-house", "dance hall", "goa", "drum & bass",
        "club-house", "hardcore", "terror", "indie", "britpop", "negerpunk", "polsk punk", "beat",
        "christian gangsta rap", "heavy metal", "black metal", "crossover", "contemporary christian", "christian rock", "merengue", "salsa",
        "thrash metal", "anime", "jpop", "synthpop", "abstract", "art rock", "baroque", "bhangra",
        "big beat", "breakbeat", "chillout", "downtempo", "dub", "ebm", "eclectic", "electro",
        "electroclash", "emo", "experimental", "garage", "global", "idm", "illbient", "industro-goth",
        "jam band", "krautrock", "leftfield", "lounge", "math rock", "new romantic", "nu-breakz", "post-punk",
        "post-rock", "psytrance", "shoegaze", "space rock", "trop rock", "world music", "neoclassical", "audiobook",
        "audio theatre", "neue deutsche welle", "podcast", "indie rock", "g-funk", "dubstep", "garage rock", "psychedelic",
    )

    private val PAREN_GENRE_CODE_REGEX = Regex("""\((\d{1,3})\)""")
    private val PURE_NUMBER_REGEX = Regex("""^\d{1,3}$""")

    /**
     * Нормализует сырую строку жанра из MediaStore / ID3v2 TCON / Vorbis / MP4:
     * переводит числовые коды ID3v1 вида "(13)", "13", "(17)Rock" в читаемые названия жанров.
     */
    fun normalizeGenreTag(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = raw
            .replace('\u0000', ',')
            .replace("((", "(")
            .replace("))", ")")
            .trim()
        if (cleaned.isEmpty() || cleaned.equals("<unknown>", ignoreCase = true) || cleaned.equals("unknown", ignoreCase = true)) {
            return ""
        }

        val parts = mutableListOf<String>()

        // Сначала раскрываем все коды вида (13) или (52)
        var remainder = PAREN_GENRE_CODE_REGEX.replace(cleaned) { match ->
            val code = match.groupValues[1].toIntOrNull()
            if (code != null && code in ID3V1_GENRES.indices) {
                parts += ID3V1_GENRES[code]
                ","
            } else {
                ","
            }
        }

        // Разбираем оставшиеся сегменты
        for (seg in remainder.split(Regex("""[,;/|\n\r]+"""))) {
            val s = seg.trim()
            if (s.isEmpty()) continue
            if (PURE_NUMBER_REGEX.matches(s)) {
                val code = s.toIntOrNull()
                if (code != null && code in ID3V1_GENRES.indices) {
                    parts += ID3V1_GENRES[code]
                }
            } else if (!s.equals("rx", ignoreCase = true) && !s.equals("cr", ignoreCase = true)) {
                parts += s.lowercase()
            }
        }

        return parts
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it != "other" && it != "unknown" && it != "<unknown>" && it != "genre" }
            .distinct()
            .joinToString(", ")
    }

    /**
     * Находит начало валидного изображения (JPEG / PNG / WebP / GIF / BMP) в массиве байт.
     * Исправляет битые APIC-фреймы с лишними нулевыми/служебными байтами перед заголовком картинки.
     */
    fun stripToImageMagic(bytes: ByteArray): ByteArray? {
        if (bytes.size < 12) return null
        val scanLimit = minOf(bytes.size - 12, 256)
        for (i in 0..scanLimit) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            val b3 = bytes[i + 3].toInt() and 0xFF

            // JPEG: FF D8 FF
            if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) {
                return if (i == 0) bytes else bytes.copyOfRange(i, bytes.size)
            }
            // PNG: 89 50 4E 47
            if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) {
                return if (i == 0) bytes else bytes.copyOfRange(i, bytes.size)
            }
            // WebP: RIFF .... WEBP
            if (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 && i + 11 < bytes.size) {
                if (bytes[i + 8].toInt() == 'W'.code &&
                    bytes[i + 9].toInt() == 'E'.code &&
                    bytes[i + 10].toInt() == 'B'.code &&
                    bytes[i + 11].toInt() == 'P'.code
                ) {
                    return if (i == 0) bytes else bytes.copyOfRange(i, bytes.size)
                }
            }
            // GIF: GIF8
            if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38) {
                return if (i == 0) bytes else bytes.copyOfRange(i, bytes.size)
            }
            // BMP: BM
            if (b0 == 0x42 && b1 == 0x4D && i == 0) {
                return bytes
            }
        }
        return null
    }

    /**
     * Извлекает сырые байты встроенной обложки из аудиофайла по его Uri.
     */
    fun extractCoverBytes(context: Context, uri: Uri, maxBytes: Int = 12 * 1024 * 1024): ByteArray? {
        return runCatching {
            val magic = readPrefix(context, uri, 12) ?: return@runCatching null
            when {
                isId3v2(magic) -> openStream(context, uri)?.use { parseId3v2Cover(it, maxBytes) }
                isFlac(magic) -> openStream(context, uri)?.use { parseFlacCover(it, maxBytes) }
                isOgg(magic) -> openStream(context, uri)?.use { parseOggCover(it, maxBytes) }
                isMp4(magic) -> extractMp4Cover(context, uri, maxBytes)
                else -> null
            }?.let { stripToImageMagic(it) }
        }.getOrNull()
    }

    /**
     * Быстрое бинарное чтение тега жанра (ID3v2 TCON / FLAC GENRE / Ogg GENRE / MP4 ©gen, gnre)
     * как фолбэк, когда MediaMetadataRetriever не смог вернуть METADATA_KEY_GENRE.
     */
    fun extractGenreFast(context: Context, uri: Uri): String {
        return runCatching {
            val magic = readPrefix(context, uri, 12) ?: return@runCatching ""
            val raw = when {
                isId3v2(magic) -> openStream(context, uri)?.use { parseId3v2Genre(it) }.orEmpty()
                isFlac(magic) -> openStream(context, uri)?.use { parseFlacGenre(it) }.orEmpty()
                isOgg(magic) -> openStream(context, uri)?.use { parseOggGenre(it) }.orEmpty()
                isMp4(magic) -> extractMp4Genre(context, uri)
                else -> ""
            }
            normalizeGenreTag(raw)
        }.getOrDefault("")
    }

    private fun openStream(context: Context, uri: Uri): InputStream? {
        if (uri.scheme == "file") {
            val path = uri.path ?: return null
            val f = File(path)
            return if (f.exists() && f.isFile) FileInputStream(f) else null
        }
        return context.contentResolver.openInputStream(uri)
    }

    private fun readPrefix(context: Context, uri: Uri, count: Int): ByteArray? {
        return openStream(context, uri)?.use { inp ->
            val buf = ByteArray(count)
            val n = readFully(inp, buf, 0, count)
            if (n >= 4) buf.copyOf(n) else null
        }
    }

    private fun isId3v2(b: ByteArray): Boolean =
        b.size >= 10 && b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte()

    private fun isFlac(b: ByteArray): Boolean =
        b.size >= 4 && b[0] == 'f'.code.toByte() && b[1] == 'L'.code.toByte() && b[2] == 'a'.code.toByte() && b[3] == 'C'.code.toByte()

    private fun isOgg(b: ByteArray): Boolean =
        b.size >= 4 && b[0] == 'O'.code.toByte() && b[1] == 'g'.code.toByte() && b[2] == 'g'.code.toByte() && b[3] == 'S'.code.toByte()

    private fun isMp4(b: ByteArray): Boolean =
        b.size >= 8 && b[4] == 'f'.code.toByte() && b[5] == 't'.code.toByte() && b[6] == 'y'.code.toByte() && b[7] == 'p'.code.toByte()

    // ==================== ID3v2 (v2.2 / v2.3 / v2.4) ====================

    private fun parseId3v2Cover(inp: InputStream, maxBytes: Int): ByteArray? {
        val header = ByteArray(10)
        if (readFully(inp, header, 0, 10) < 10) return null
        val versionMajor = header[3].toInt() and 0xFF
        val flags = header[5].toInt() and 0xFF
        val tagSize = readSyncSafeInt(header, 6)
        if (tagSize <= 0 || tagSize > MAX_HEADER_SCAN_BYTES) return null

        val rawTag = ByteArray(tagSize)
        val read = readFully(inp, rawTag, 0, tagSize)
        if (read < 10) return null

        val globalUnsync = (flags and 0x80) != 0
        val tagData = if (globalUnsync && versionMajor < 4) {
            removeUnsynchronization(rawTag, 0, read)
        } else {
            rawTag.copyOf(read)
        }

        var pos = 0
        // Пропускаем Extended Header, если есть
        if ((flags and 0x40) != 0 && pos + 4 <= tagData.size) {
            val extSize = if (versionMajor == 4) readSyncSafeInt(tagData, pos) else readIntBE(tagData, pos)
            pos += if (versionMajor == 4) extSize.coerceAtLeast(4) else (4 + extSize).coerceAtLeast(4)
        }

        var fallbackCover: ByteArray? = null

        if (versionMajor == 2) {
            // ID3v2.2: 3-byte frame ID + 3-byte size
            while (pos + 6 <= tagData.size) {
                if (tagData[pos].toInt() == 0) break
                val frameId = String(tagData, pos, 3, Charsets.ISO_8859_1)
                val frameSize = ((tagData[pos + 3].toInt() and 0xFF) shl 16) or
                    ((tagData[pos + 4].toInt() and 0xFF) shl 8) or
                    (tagData[pos + 5].toInt() and 0xFF)
                pos += 6
                if (frameSize <= 0 || pos + frameSize > tagData.size) break
                if (frameId == "PIC" && frameSize <= maxBytes) {
                    val (picType, img) = parseId3v22Pic(tagData, pos, frameSize)
                    if (img != null) {
                        if (picType == 3) return img
                        if (fallbackCover == null) fallbackCover = img
                    }
                }
                pos += frameSize
            }
        } else {
            // ID3v2.3 / ID3v2.4: 4-byte frame ID + 4-byte size + 2-byte flags
            while (pos + 10 <= tagData.size) {
                if (tagData[pos].toInt() == 0) break
                val frameId = String(tagData, pos, 4, Charsets.ISO_8859_1)
                val rawFrameSize = if (versionMajor == 4) {
                    readSyncSafeInt(tagData, pos + 4)
                } else {
                    readIntBE(tagData, pos + 4)
                }
                val frameFlags2 = tagData[pos + 9].toInt() and 0xFF
                pos += 10
                if (rawFrameSize <= 0) break
                val safeSize = minOf(rawFrameSize, tagData.size - pos)
                if (safeSize <= 0) break

                if (frameId == "APIC" && safeSize <= maxBytes) {
                    val frameUnsync = versionMajor == 4 && ((frameFlags2 and 0x02) != 0 || globalUnsync)
                    val hasDataLen = versionMajor == 4 && (frameFlags2 and 0x01) != 0
                    val payloadOffset = if (hasDataLen && safeSize > 4) pos + 4 else pos
                    val payloadLen = if (hasDataLen && safeSize > 4) safeSize - 4 else safeSize
                    val frameBytes = if (frameUnsync) {
                        removeUnsynchronization(tagData, payloadOffset, payloadLen)
                    } else {
                        tagData.copyOfRange(payloadOffset, payloadOffset + payloadLen)
                    }
                    val (picType, img) = parseId3v23Apic(frameBytes)
                    if (img != null) {
                        if (picType == 3) return img
                        if (fallbackCover == null) fallbackCover = img
                    }
                }
                pos += safeSize
            }
        }

        return fallbackCover
    }

    private fun parseId3v22Pic(data: ByteArray, offset: Int, length: Int): Pair<Int, ByteArray?> {
        if (length < 8) return -1 to null
        val end = offset + length
        val encoding = data[offset].toInt() and 0xFF
        // offset+1..offset+3 = image format ("JPG"/"PNG")
        val picType = data[offset + 4].toInt() and 0xFF
        val imgStart = skipEncodedString(data, offset + 5, end, encoding)
        if (imgStart >= end) return picType to null
        return picType to data.copyOfRange(imgStart, end)
    }

    private fun parseId3v23Apic(frame: ByteArray): Pair<Int, ByteArray?> {
        if (frame.size < 8) return -1 to null
        val encoding = frame[0].toInt() and 0xFF
        var p = 1
        // MIME type (null-terminated ISO-8859-1)
        while (p < frame.size && frame[p].toInt() != 0) p++
        if (p + 2 >= frame.size) return -1 to null
        p++ // skip null
        val picType = frame[p].toInt() and 0xFF
        p++
        val imgStart = skipEncodedString(frame, p, frame.size, encoding)
        if (imgStart >= frame.size) {
            // Иногда описание повреждено — ищем сигнатуру JPEG/PNG напрямую
            return picType to stripToImageMagic(frame.copyOfRange(p.coerceAtMost(frame.size), frame.size))
        }
        return picType to frame.copyOfRange(imgStart, frame.size)
    }

    private fun skipEncodedString(data: ByteArray, start: Int, end: Int, encoding: Int): Int {
        var p = start
        if (encoding == 1 || encoding == 2) {
            // UTF-16: double-null terminated (00 00 aligned to 2 bytes)
            while (p + 1 < end) {
                if (data[p].toInt() == 0 && data[p + 1].toInt() == 0) {
                    return p + 2
                }
                p += 2
            }
            return end
        } else {
            while (p < end && data[p].toInt() != 0) p++
            return (p + 1).coerceAtMost(end)
        }
    }

    private fun parseId3v2Genre(inp: InputStream): String {
        val header = ByteArray(10)
        if (readFully(inp, header, 0, 10) < 10) return ""
        val versionMajor = header[3].toInt() and 0xFF
        val flags = header[5].toInt() and 0xFF
        val tagSize = readSyncSafeInt(header, 6).coerceAtMost(2 * 1024 * 1024)
        if (tagSize <= 0) return ""

        val rawTag = ByteArray(tagSize)
        val read = readFully(inp, rawTag, 0, tagSize)
        if (read < 10) return ""

        val tagData = if ((flags and 0x80) != 0 && versionMajor < 4) {
            removeUnsynchronization(rawTag, 0, read)
        } else {
            rawTag.copyOf(read)
        }

        var pos = 0
        if ((flags and 0x40) != 0 && pos + 4 <= tagData.size) {
            val extSize = if (versionMajor == 4) readSyncSafeInt(tagData, pos) else readIntBE(tagData, pos)
            pos += if (versionMajor == 4) extSize.coerceAtLeast(4) else (4 + extSize).coerceAtLeast(4)
        }

        if (versionMajor == 2) {
            while (pos + 6 <= tagData.size) {
                if (tagData[pos].toInt() == 0) break
                val frameId = String(tagData, pos, 3, Charsets.ISO_8859_1)
                val frameSize = ((tagData[pos + 3].toInt() and 0xFF) shl 16) or
                    ((tagData[pos + 4].toInt() and 0xFF) shl 8) or
                    (tagData[pos + 5].toInt() and 0xFF)
                pos += 6
                if (frameSize <= 0 || pos + frameSize > tagData.size) break
                if (frameId == "TCO") {
                    return decodeId3Text(tagData, pos, frameSize)
                }
                pos += frameSize
            }
        } else {
            while (pos + 10 <= tagData.size) {
                if (tagData[pos].toInt() == 0) break
                val frameId = String(tagData, pos, 4, Charsets.ISO_8859_1)
                val frameSize = if (versionMajor == 4) readSyncSafeInt(tagData, pos + 4) else readIntBE(tagData, pos + 4)
                pos += 10
                if (frameSize <= 0 || pos + frameSize > tagData.size) break
                if (frameId == "TCON") {
                    return decodeId3Text(tagData, pos, frameSize)
                }
                pos += frameSize
            }
        }
        return ""
    }

    private fun decodeId3Text(data: ByteArray, offset: Int, length: Int): String {
        if (length <= 1) return ""
        val encoding = data[offset].toInt() and 0xFF
        val start = offset + 1
        val len = length - 1
        val charset: Charset = when (encoding) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        return runCatching { String(data, start, len, charset) }.getOrDefault("")
            .replace('\u0000', ',')
            .trim()
    }

    private fun removeUnsynchronization(src: ByteArray, offset: Int, length: Int): ByteArray {
        val out = ByteArrayOutputStream(length)
        val end = minOf(src.size, offset + length)
        var i = offset
        while (i < end) {
            val b = src[i]
            out.write(b.toInt() and 0xFF)
            if ((b.toInt() and 0xFF) == 0xFF && i + 1 < end && src[i + 1].toInt() == 0) {
                i += 2
            } else {
                i++
            }
        }
        return out.toByteArray()
    }

    // ==================== FLAC ====================

    private fun parseFlacCover(inp: InputStream, maxBytes: Int): ByteArray? {
        val sig = ByteArray(4)
        if (readFully(inp, sig, 0, 4) < 4) return null
        var fallback: ByteArray? = null
        val blockHeader = ByteArray(4)

        while (readFully(inp, blockHeader, 0, 4) == 4) {
            val isLast = (blockHeader[0].toInt() and 0x80) != 0
            val blockType = blockHeader[0].toInt() and 0x7F
            val blockLen = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                ((blockHeader[2].toInt() and 0xFF) shl 8) or
                (blockHeader[3].toInt() and 0xFF)

            if (blockType == 6 && blockLen in 32..maxBytes) {
                val payload = ByteArray(blockLen)
                if (readFully(inp, payload, 0, blockLen) == blockLen) {
                    val (picType, img) = parseFlacPictureBlock(payload)
                    if (img != null) {
                        if (picType == 3) return img
                        if (fallback == null) fallback = img
                    }
                }
            } else if (blockType == 4 && blockLen in 8..maxBytes && fallback == null) {
                val payload = ByteArray(blockLen)
                if (readFully(inp, payload, 0, blockLen) == blockLen) {
                    val b64 = findVorbisCommentValue(payload, "METADATA_BLOCK_PICTURE")
                    if (!b64.isNullOrBlank()) {
                        val decoded = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                        if (decoded != null) {
                            val (picType, img) = parseFlacPictureBlock(decoded)
                            if (img != null) {
                                if (picType == 3) return img
                                fallback = img
                            }
                        }
                    }
                }
            } else {
                if (!skipExact(inp, blockLen.toLong())) break
            }
            if (isLast) break
        }
        return fallback
    }

    private fun parseFlacGenre(inp: InputStream): String {
        val sig = ByteArray(4)
        if (readFully(inp, sig, 0, 4) < 4) return ""
        val blockHeader = ByteArray(4)
        while (readFully(inp, blockHeader, 0, 4) == 4) {
            val isLast = (blockHeader[0].toInt() and 0x80) != 0
            val blockType = blockHeader[0].toInt() and 0x7F
            val blockLen = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                ((blockHeader[2].toInt() and 0xFF) shl 8) or
                (blockHeader[3].toInt() and 0xFF)
            if (blockType == 4 && blockLen in 8..(2 * 1024 * 1024)) {
                val payload = ByteArray(blockLen)
                if (readFully(inp, payload, 0, blockLen) == blockLen) {
                    val genres = findAllVorbisCommentValues(payload, "GENRE")
                    if (genres.isNotEmpty()) return genres.joinToString(", ")
                }
                break
            } else {
                if (!skipExact(inp, blockLen.toLong())) break
            }
            if (isLast) break
        }
        return ""
    }

    private fun parseFlacPictureBlock(data: ByteArray): Pair<Int, ByteArray?> {
        if (data.size < 32) return -1 to null
        var p = 0
        val picType = readIntBE(data, p); p += 4
        val mimeLen = readIntBE(data, p); p += 4
        if (mimeLen < 0 || p + mimeLen + 4 > data.size) return picType to null
        p += mimeLen
        val descLen = readIntBE(data, p); p += 4
        if (descLen < 0 || p + descLen + 20 > data.size) return picType to null
        p += descLen
        p += 16 // width, height, depth, indexed colors
        val imgLen = readIntBE(data, p); p += 4
        if (imgLen <= 0 || p + imgLen > data.size) return picType to null
        return picType to data.copyOfRange(p, p + imgLen)
    }

    private fun findVorbisCommentValue(data: ByteArray, key: String): String? =
        findAllVorbisCommentValues(data, key).firstOrNull()

    private fun findAllVorbisCommentValues(data: ByteArray, key: String): List<String> {
        if (data.size < 8) return emptyList()
        var p = 0
        val vendorLen = readIntLE(data, p); p += 4
        if (vendorLen < 0 || p + vendorLen + 4 > data.size) return emptyList()
        p += vendorLen
        val count = readIntLE(data, p); p += 4
        if (count <= 0 || count > 4096) return emptyList()

        val prefix = "$key="
        val results = mutableListOf<String>()
        for (i in 0 until count) {
            if (p + 4 > data.size) break
            val len = readIntLE(data, p); p += 4
            if (len < 0 || p + len > data.size) break
            if (len > prefix.length) {
                val head = String(data, p, minOf(len, prefix.length + 2), Charsets.UTF_8)
                if (head.startsWith(prefix, ignoreCase = true)) {
                    results += String(data, p + prefix.length, len - prefix.length, Charsets.UTF_8).trim()
                }
            }
            p += len
        }
        return results
    }

    // ==================== Ogg / Opus ====================

    private fun parseOggCover(inp: InputStream, maxBytes: Int): ByteArray? {
        val commentPayload = readOggVorbisCommentPayload(inp, maxBytes.coerceAtMost(MAX_OGG_SCAN_BYTES)) ?: return null
        val b64 = findVorbisCommentValue(commentPayload, "METADATA_BLOCK_PICTURE") ?: return null
        val decoded = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return null
        return parseFlacPictureBlock(decoded).second
    }

    private fun parseOggGenre(inp: InputStream): String {
        val commentPayload = readOggVorbisCommentPayload(inp, 512 * 1024) ?: return ""
        return findAllVorbisCommentValues(commentPayload, "GENRE").joinToString(", ")
    }

    private fun readOggVorbisCommentPayload(inp: InputStream, maxScan: Int): ByteArray? {
        val buf = ByteArray(maxScan)
        val n = readFully(inp, buf, 0, maxScan)
        if (n < 32) return null

        // Собираем полезную нагрузку Ogg-пакетов со 2-й страницы (Vorbis comment / OpusTags)
        val out = ByteArrayOutputStream()
        var pos = 0
        var pageIndex = 0
        while (pos + 27 < n) {
            if (buf[pos] != 'O'.code.toByte() || buf[pos + 1] != 'g'.code.toByte() ||
                buf[pos + 2] != 'g'.code.toByte() || buf[pos + 3] != 'S'.code.toByte()
            ) {
                pos++
                continue
            }
            val segCount = buf[pos + 26].toInt() and 0xFF
            val headerEnd = pos + 27 + segCount
            if (headerEnd > n) break
            var payloadLen = 0
            for (s in 0 until segCount) {
                payloadLen += buf[pos + 27 + s].toInt() and 0xFF
            }
            val pageEnd = minOf(n, headerEnd + payloadLen)
            if (pageIndex >= 1) {
                out.write(buf, headerEnd, pageEnd - headerEnd)
                if (pageIndex >= 16) break
            }
            pageIndex++
            pos = pageEnd
        }

        val combined = out.toByteArray()
        // Ищем маркер OpusTags (8 байт) или \x03vorbis (7 байт)
        val opusIdx = indexOfBytes(combined, "OpusTags".toByteArray(Charsets.US_ASCII))
        if (opusIdx >= 0 && opusIdx + 8 < combined.size) {
            return combined.copyOfRange(opusIdx + 8, combined.size)
        }
        val vorbisMarker = byteArrayOf(0x03, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
        val vorbisIdx = indexOfBytes(combined, vorbisMarker)
        if (vorbisIdx >= 0 && vorbisIdx + 7 < combined.size) {
            return combined.copyOfRange(vorbisIdx + 7, combined.size)
        }
        return null
    }

    // ==================== MP4 / M4A ====================

    private fun extractMp4Cover(context: Context, uri: Uri, maxBytes: Int): ByteArray? {
        return withSeekableChannel(context, uri) { channel, fileSize ->
            val ilstRange = findMp4IlstAtom(channel, 0L, fileSize) ?: return@withSeekableChannel null
            val covrRange = findAtom(channel, ilstRange.first, ilstRange.second, "covr") ?: return@withSeekableChannel null
            val dataRange = findAtom(channel, covrRange.first, covrRange.second, "data") ?: return@withSeekableChannel null
            val payloadStart = dataRange.first + 8L // skip 4-byte type + 4-byte locale
            val payloadLen = (dataRange.second - payloadStart).toInt()
            if (payloadLen <= 16 || payloadLen > maxBytes) return@withSeekableChannel null
            readChannelBytes(channel, payloadStart, payloadLen)
        }
    }

    private fun extractMp4Genre(context: Context, uri: Uri): String {
        return withSeekableChannel(context, uri) { channel, fileSize ->
            val ilstRange = findMp4IlstAtom(channel, 0L, fileSize) ?: return@withSeekableChannel ""
            // Сначала ©gen (текстовый жанр)
            val cgenTag = String(byteArrayOf(0xA9.toByte(), 'g'.code.toByte(), 'e'.code.toByte(), 'n'.code.toByte()), Charsets.ISO_8859_1)
            findAtom(channel, ilstRange.first, ilstRange.second, cgenTag)?.let { genRange ->
                findAtom(channel, genRange.first, genRange.second, "data")?.let { dataRange ->
                    val start = dataRange.first + 8L
                    val len = (dataRange.second - start).toInt()
                    if (len in 1..256) {
                        val bytes = readChannelBytes(channel, start, len)
                        val text = String(bytes, Charsets.UTF_8).trim()
                        if (text.isNotEmpty()) return@withSeekableChannel text
                    }
                }
            }
            // Затем gnre (ID3v1 + 1)
            findAtom(channel, ilstRange.first, ilstRange.second, "gnre")?.let { gnreRange ->
                findAtom(channel, gnreRange.first, gnreRange.second, "data")?.let { dataRange ->
                    val start = dataRange.first + 8L
                    val len = (dataRange.second - start).toInt()
                    if (len >= 2) {
                        val bytes = readChannelBytes(channel, start, 2)
                        val code = (((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)) - 1
                        if (code in ID3V1_GENRES.indices) return@withSeekableChannel ID3V1_GENRES[code]
                    }
                }
            }
            ""
        }.orEmpty()
    }

    private fun <T> withSeekableChannel(context: Context, uri: Uri, block: (FileChannel, Long) -> T?): T? {
        if (uri.scheme == "file") {
            val path = uri.path ?: return null
            val f = File(path)
            if (!f.exists() || !f.isFile) return null
            return runCatching {
                RandomAccessFile(f, "r").use { raf ->
                    block(raf.channel, raf.length())
                }
            }.getOrNull()
        }
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    val ch = fis.channel
                    block(ch, ch.size())
                }
            }
        }.getOrNull()
    }

    private fun findMp4IlstAtom(channel: FileChannel, start: Long, end: Long): Pair<Long, Long>? {
        val moov = findAtom(channel, start, end, "moov") ?: return null
        val udta = findAtom(channel, moov.first, moov.second, "udta") ?: return null
        val meta = findAtom(channel, udta.first, udta.second, "meta") ?: return null
        // meta — FullBox (4 байта version+flags перед дочерними атомами)
        val metaChildrenStart = meta.first + 4L
        if (metaChildrenStart >= meta.second) return null
        return findAtom(channel, metaChildrenStart, meta.second, "ilst")
    }

    private fun findAtom(channel: FileChannel, start: Long, end: Long, targetName: String): Pair<Long, Long>? {
        var pos = start
        val hdr = ByteBuffer.allocate(8)
        val ext = ByteBuffer.allocate(8)
        while (pos + 8L <= end) {
            hdr.clear()
            val n = channel.read(hdr, pos)
            if (n < 8) break
            hdr.flip()
            var size = (hdr.int.toLong() and 0xFFFFFFFFL)
            val nameBytes = ByteArray(4)
            hdr.get(nameBytes)
            val name = String(nameBytes, Charsets.ISO_8859_1)
            var headerLen = 8L
            if (size == 1L) {
                ext.clear()
                if (channel.read(ext, pos + 8L) < 8) break
                ext.flip()
                size = ext.long
                headerLen = 16L
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < headerLen) break
            val atomEnd = (pos + size).coerceAtMost(end)
            if (name == targetName) {
                return (pos + headerLen) to atomEnd
            }
            pos = atomEnd
        }
        return null
    }

    private fun readChannelBytes(channel: FileChannel, offset: Long, length: Int): ByteArray {
        val bb = ByteBuffer.allocate(length)
        var pos = offset
        while (bb.hasRemaining()) {
            val n = channel.read(bb, pos)
            if (n <= 0) break
            pos += n
        }
        return bb.array()
    }

    // ==================== Byte helpers ====================

    private fun readFully(inp: InputStream, buf: ByteArray, offset: Int, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = inp.read(buf, offset + total, length - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipExact(inp: InputStream, bytes: Long): Boolean {
        var remaining = bytes
        val scratch = ByteArray(4096)
        while (remaining > 0L) {
            val skipped = inp.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val n = inp.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (n <= 0) return false
                remaining -= n
            }
        }
        return true
    }

    private fun readSyncSafeInt(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0x7F) shl 21) or
            ((b[off + 1].toInt() and 0x7F) shl 14) or
            ((b[off + 2].toInt() and 0x7F) shl 7) or
            (b[off + 3].toInt() and 0x7F)

    private fun readIntBE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun readIntLE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
