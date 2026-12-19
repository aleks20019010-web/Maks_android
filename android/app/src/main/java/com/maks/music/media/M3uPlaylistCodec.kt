package com.maks.music.media

import com.maks.music.core.memory.MusicMemoryDb
import java.net.URLDecoder

data class M3uEntry(
    val location: String,
    val titleHint: String = "",
    val durationSec: Int = -1,
)

object M3uPlaylistCodec {

    fun parseM3u(rawText: String): List<M3uEntry> {
        val cleaned = rawText.removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        val lines = cleaned.split('\n')
        val entries = ArrayList<M3uEntry>()
        var pendingHint = ""
        var pendingDur = -1

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val payload = line.substringAfter(':', "").trim()
                val commaIdx = payload.indexOf(',')
                if (commaIdx >= 0) {
                    pendingDur = payload.substring(0, commaIdx).trim().toIntOrNull() ?: -1
                    pendingHint = payload.substring(commaIdx + 1).trim()
                } else {
                    pendingDur = payload.toIntOrNull() ?: -1
                    pendingHint = ""
                }
                continue
            }
            if (line.startsWith("#")) {
                continue
            }
            entries += M3uEntry(
                location = line,
                titleHint = pendingHint,
                durationSec = pendingDur,
            )
            pendingHint = ""
            pendingDur = -1
        }
        return entries
    }

    fun matchLibraryTracks(entries: List<M3uEntry>, library: List<LocalTrack>): List<LocalTrack> {
        if (entries.isEmpty() || library.isEmpty()) return emptyList()

        val byId = HashMap<String, LocalTrack>(library.size)
        val byUri = HashMap<String, LocalTrack>(library.size)
        val byRelPath = HashMap<String, LocalTrack>(library.size)
        val byFileName = HashMap<String, LocalTrack>(library.size)
        val byStem = HashMap<String, LocalTrack>(library.size)
        val byTrackKey = HashMap<String, LocalTrack>(library.size)
        val byTitleOnly = HashMap<String, MutableList<LocalTrack>>(library.size)

        for (t in library) {
            byId[t.id] = t
            byUri[t.contentUri.toString()] = t
            val fileName = t.displayName.trim().lowercase()
            if (fileName.isNotEmpty()) {
                byFileName.putIfAbsent(fileName, t)
                val stem = stripExtension(fileName)
                if (stem.isNotEmpty()) byStem.putIfAbsent(stem, t)
                val folder = t.folderPath.trim('/').lowercase().replace('\\', '/')
                if (folder.isNotEmpty()) {
                    byRelPath.putIfAbsent("$folder/$fileName", t)
                }
            }
            val tk = MusicMemoryDb.trackKey(t.artist, t.title)
            if (tk.isNotEmpty()) byTrackKey.putIfAbsent(tk, t)
            val normTitle = normalizePart(t.title)
            if (normTitle.isNotEmpty()) {
                byTitleOnly.getOrPut(normTitle) { ArrayList(2) }.add(t)
            }
        }

        val matched = ArrayList<LocalTrack>(entries.size)
        val seenIds = HashSet<String>(entries.size)

        for (entry in entries) {
            val found = findSingleMatch(
                entry = entry,
                byId = byId,
                byUri = byUri,
                byRelPath = byRelPath,
                byFileName = byFileName,
                byStem = byStem,
                byTrackKey = byTrackKey,
                byTitleOnly = byTitleOnly,
            )
            if (found != null && seenIds.add(found.id)) {
                matched += found
            }
        }
        return matched
    }

    private fun findSingleMatch(
        entry: M3uEntry,
        byId: Map<String, LocalTrack>,
        byUri: Map<String, LocalTrack>,
        byRelPath: Map<String, LocalTrack>,
        byFileName: Map<String, LocalTrack>,
        byStem: Map<String, LocalTrack>,
        byTrackKey: Map<String, LocalTrack>,
        byTitleOnly: Map<String, List<LocalTrack>>,
    ): LocalTrack? {
        val rawLoc = entry.location.trim()
        byId[rawLoc]?.let { return it }
        byUri[rawLoc]?.let { return it }

        val decodedLoc = runCatching { URLDecoder.decode(rawLoc, "UTF-8") }.getOrDefault(rawLoc)
        val normalizedPath = decodedLoc
            .removePrefix("file://")
            .replace('\\', '/')
            .trim()
            .lowercase()

        // 1. Относительный путь (если хвост пути совпадает с folderPath/displayName)
        if (normalizedPath.isNotEmpty()) {
            for ((rel, track) in byRelPath) {
                if (normalizedPath.endsWith(rel)) return track
            }
            val fileName = normalizedPath.substringAfterLast('/')
            if (fileName.isNotEmpty()) {
                byFileName[fileName]?.let { return it }
                val stem = stripExtension(fileName)
                if (stem.isNotEmpty()) {
                    byStem[stem]?.let { return it }
                    matchArtistTitleString(stem, byTrackKey, byTitleOnly)?.let { return it }
                }
            }
        }

        // 2. Метаданные #EXTINF:sec,Artist - Title
        if (entry.titleHint.isNotBlank()) {
            matchArtistTitleString(entry.titleHint, byTrackKey, byTitleOnly)?.let { return it }
        }

        return null
    }

    private fun matchArtistTitleString(
        rawHint: String,
        byTrackKey: Map<String, LocalTrack>,
        byTitleOnly: Map<String, List<LocalTrack>>,
    ): LocalTrack? {
        val trimmed = LocalTrack.cleanTrackTitle(rawHint).trim()
        if (trimmed.isEmpty()) return null

        val separators = listOf(" — ", " – ", " - ")
        for (sep in separators) {
            val idx = trimmed.indexOf(sep)
            if (idx > 0) {
                val left = trimmed.substring(0, idx).trim()
                val right = trimmed.substring(idx + sep.length).trim()
                val directKey = MusicMemoryDb.trackKey(left, right)
                byTrackKey[directKey]?.let { return it }
                val swappedKey = MusicMemoryDb.trackKey(right, left)
                byTrackKey[swappedKey]?.let { return it }
            }
        }

        val norm = normalizePart(trimmed)
        val candidates = byTitleOnly[norm]
        if (candidates != null && candidates.size == 1) {
            return candidates.first()
        }
        return null
    }

    fun serializeM3u8(playlistName: String, tracks: List<LocalTrack>): String {
        val sb = StringBuilder(tracks.size * 96 + 64)
        sb.append("#EXTM3U\n")
        val safeName = playlistName.replace('\n', ' ').replace('\r', ' ').trim()
        if (safeName.isNotEmpty()) {
            sb.append("#PLAYLIST:").append(safeName).append('\n')
        }
        for (track in tracks) {
            val durSec = (track.durationMs / 1000L).toInt().coerceAtLeast(0)
            val label = if (track.artist.isNotBlank()) {
                "${track.artist} - ${track.title}"
            } else {
                track.title
            }.replace('\n', ' ').replace('\r', ' ').trim()
            sb.append("#EXTINF:").append(durSec).append(',').append(label).append('\n')
            val filePart = track.displayName.trim().ifEmpty { track.contentUri.toString() }
            val folder = track.folderPath.trim('/')
            val location = if (folder.isNotEmpty() &&
                folder != "Внутренняя память" &&
                !filePart.contains("://")
            ) {
                "$folder/$filePart"
            } else {
                filePart
            }
            sb.append(location).append('\n')
        }
        return sb.toString()
    }

    fun derivePlaylistName(rawFileName: String?): String {
        if (rawFileName.isNullOrBlank()) return "Импорт M3U"
        val clean = rawFileName.substringAfterLast('/').substringAfterLast('\\').trim()
        val noExt = clean.replace(Regex("""\.(m3u8?|txt)$""", RegexOption.IGNORE_CASE), "").trim()
        return noExt.ifEmpty { "Импорт M3U" }
    }

    private fun stripExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    private fun normalizePart(raw: String): String =
        MusicMemoryDb.trackKey("", raw).removePrefix("::")
}
