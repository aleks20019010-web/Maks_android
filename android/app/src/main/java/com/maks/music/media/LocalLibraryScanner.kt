package com.maks.music.media

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import com.maks.music.core.AssetProvider
import com.maks.music.core.Phonetic
import com.maks.music.core.nlu.LocalCatalogLookup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Semaphore

class LocalLibraryScanner(
    private val context: Context,
    assets: AssetProvider,
) : LocalCatalogLookup {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val settingsPrefs = context.getSharedPreferences("maks_settings", Context.MODE_PRIVATE)
    private val indexWriteLock = Any()
    private val scanLock = Any()
    private val foldersLock = Any()
    private val coverDecodeSemaphore = Semaphore(2)

    private val thumbnailCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val coverCache = object : LruCache<String, Bitmap>(10 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val missingThumbIds = java.util.Collections.synchronizedSet(HashSet<String>())

    @Volatile
    private var tracks: List<LocalTrack> = emptyList()

    @Volatile
    private var artistsMap: Map<String, String> = emptyMap()

    @Volatile
    private var tracksMap: Map<String, String> = emptyMap()

    private val genreTagsMap: Map<String, List<String>> = runCatching {
        val raw = assets.readText("config/genre_tags.json") ?: return@runCatching emptyMap()
        Json.parseToJsonElement(raw).jsonObject.mapValues { (_, v) ->
            v.jsonArray.map { it.jsonPrimitive.content.lowercase() }
        }.mapKeys { it.key.lowercase() }
    }.getOrDefault(emptyMap())

    private val artistSynonymGroups: Map<String, Set<String>> = runCatching {
        val raw = assets.readText("config/aliases.json") ?: return@runCatching emptyMap()
        val obj = Json.parseToJsonElement(raw).jsonObject
        val byCanonical = LinkedHashMap<String, MutableSet<String>>()
        for ((k, v) in obj) {
            val alias = normalizeYo(k.lowercase().trim())
            val canonical = runCatching {
                v.jsonObject["artist_name"]?.jsonPrimitive?.content
            }.getOrNull() ?: runCatching {
                v.jsonPrimitive.content
            }.getOrNull() ?: continue
            val canonLow = normalizeYo(canonical.lowercase().trim())
            if (canonLow.isEmpty()) continue
            val bucket = byCanonical.getOrPut(canonLow) { linkedSetOf(canonLow) }
            if (alias.length >= 3) bucket.add(alias)
        }
        buildMap<String, Set<String>> {
            for ((canonLow, group) in byCanonical) {
                put(canonLow, group)
                for (alias in group) {
                    putIfAbsent(alias, group)
                }
            }
        }
    }.getOrDefault(emptyMap())

    fun allTracks(): List<LocalTrack> = tracks

    override fun artistIndex(): Map<String, String> = artistsMap
    override fun trackIndex(): Map<String, String> = tracksMap

    fun savedFolderUris(): Set<String> = synchronized(foldersLock) {
        prefs.getStringSet(KEY_FOLDERS, emptySet())?.toSet() ?: emptySet()
    }

    fun addMusicFolder(treeUri: Uri): Boolean {
        val validTree = runCatching { DocumentsContract.isTreeUri(treeUri) }.getOrDefault(false)
        if (!validTree) return false
        synchronized(foldersLock) {
            val current = (prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet()).toMutableSet()
            current.add(treeUri.toString())
            // commit() гарантирует, что следующий IO-скан сразу увидит добавленную папку
            prefs.edit().putStringSet(KEY_FOLDERS, HashSet(current)).commit()
        }
        return true
    }

    private fun minDurationMs(): Long =
        settingsPrefs.getInt("ignore_short_tracks_sec", 30)
            .coerceAtLeast(0) * 1000L

    fun scan(exportIndex: Boolean = false): List<LocalTrack> = synchronized(scanLock) {
        missingThumbIds.clear()
        coverCache.evictAll()
        val result = mutableListOf<LocalTrack>()
        val seenKeys = HashSet<String>()
        val seenTrackIds = HashSet<String>()

        scanMediaStore(result, seenKeys, seenTrackIds)
        scanCustomFoldersFast(result, seenKeys, seenTrackIds)

        result.sortWith(compareBy<LocalTrack>({ it.artist.lowercase() }, { it.title.lowercase() }, { it.id }))
        rebuildIndexes(result)
        if (exportIndex) {
            writeIndexFile(result)
        }
        result
    }

    fun writeIndexFile(sourceTracks: List<LocalTrack> = tracks) {
        synchronized(indexWriteLock) {
            val payload = buildIndexJson(sourceTracks)
            runCatching {
                File(context.filesDir, INDEX_FILE_NAME).writeText(payload, Charsets.UTF_8)
            }
            runCatching {
                val publicDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                    "Maks",
                )
                publicDir.mkdirs()
                File(publicDir, INDEX_FILE_NAME).writeText(payload, Charsets.UTF_8)
            }
        }
    }

    private fun buildIndexJson(sourceTracks: List<LocalTrack>): String {
        val arr = JSONArray()
        for (track in sourceTracks) {
            val extractedId = extractBracketId(track.displayName)
                ?: track.id.takeIf { it.isNotBlank() }
                ?: "local_${md5("${track.artist}|${track.title}|${track.displayName}").take(12)}"
            val obj = JSONObject().apply {
                put("trackId", extractedId)
                put("artist", track.artist)
                put("title", track.title)
                put("album", track.album)
                put("fileName", track.displayName)
                put("docUri", track.contentUri.toString())
                put("sizeBytes", 0L)
            }
            arr.put(obj)
        }
        return arr.toString(2)
    }

    private fun extractBracketId(fileName: String): String? {
        val open = fileName.lastIndexOf('[')
        val close = fileName.lastIndexOf(']')
        if (open >= 0 && close > open + 1) {
            return fileName.substring(open + 1, close).trim().takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun scanMediaStore(
        result: MutableList<LocalTrack>,
        seenKeys: MutableSet<String>,
        seenTrackIds: MutableSet<String>,
    ) {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val baseProjection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.IS_MUSIC,
            MediaStore.Audio.Media.IS_RINGTONE,
            MediaStore.Audio.Media.IS_ALARM,
            MediaStore.Audio.Media.IS_NOTIFICATION,
        )

        val fullProjection = baseProjection.toMutableList().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Audio.Media.RELATIVE_PATH)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.Audio.Media.GENRE)
            }
        }.toTypedArray()

        val sortOrder = "${MediaStore.Audio.Media.ARTIST} ASC, ${MediaStore.Audio.Media.TITLE} ASC"
        val cursor = runCatching {
            context.contentResolver.query(collection, fullProjection, null, null, sortOrder)
        }.getOrNull() ?: runCatching {
            // Фолбэк для прошивок (MIUI/EMUI/OneUI), где колонка GENRE или RELATIVE_PATH вызывает IllegalArgumentException
            context.contentResolver.query(collection, baseProjection, null, null, null)
        }.getOrNull() ?: return

        runCatching {
            cursor.use { c ->
                val idCol = c.getColumnIndex(MediaStore.Audio.Media._ID)
                val artistCol = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val titleCol = c.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val albumCol = c.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
                val durCol = c.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val nameCol = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val sizeCol = c.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val isMusicCol = c.getColumnIndex(MediaStore.Audio.Media.IS_MUSIC)
                val isRingtoneCol = c.getColumnIndex(MediaStore.Audio.Media.IS_RINGTONE)
                val isAlarmCol = c.getColumnIndex(MediaStore.Audio.Media.IS_ALARM)
                val isNotifCol = c.getColumnIndex(MediaStore.Audio.Media.IS_NOTIFICATION)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                } else -1
                val genreCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    c.getColumnIndex(MediaStore.Audio.Media.GENRE)
                } else -1

                if (idCol < 0) return@use

                val minDur = minDurationMs()

                while (c.moveToNext()) {
                    if (result.size >= MAX_TRACKS) break
                    runCatching {
                        val isRingtone = isRingtoneCol >= 0 && !c.isNull(isRingtoneCol) && c.getInt(isRingtoneCol) != 0
                        val isAlarm = isAlarmCol >= 0 && !c.isNull(isAlarmCol) && c.getInt(isAlarmCol) != 0
                        val isNotif = isNotifCol >= 0 && !c.isNull(isNotifCol) && c.getInt(isNotifCol) != 0
                        if (isRingtone || isAlarm || isNotif) return@runCatching

                        val displayName = if (nameCol >= 0 && !c.isNull(nameCol)) c.getString(nameCol).orEmpty() else ""
                        if (displayName.contains("_tts", ignoreCase = true)) return@runCatching

                        val relPath = if (relPathCol >= 0 && !c.isNull(relPathCol)) c.getString(relPathCol).orEmpty().lowercase() else ""
                        if (IGNORED_PATH_HINTS.any { relPath.contains(it) }) return@runCatching

                        val duration = if (durCol >= 0 && !c.isNull(durCol)) c.getLong(durCol) else 0L
                        val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L
                        val isMusic = isMusicCol < 0 || c.isNull(isMusicCol) || c.getInt(isMusicCol) != 0
                        if (minDur > 0L && duration in 1L until minDur) return@runCatching
                        if (!isMusic && !hasAudioExtension(displayName)) return@runCatching

                        val id = c.getLong(idCol)
                        val trackId = id.toString()
                        val rawArtist = if (artistCol >= 0 && !c.isNull(artistCol)) c.getString(artistCol).orEmpty().trim() else ""
                        val rawTitle = if (titleCol >= 0 && !c.isNull(titleCol)) c.getString(titleCol).orEmpty().trim() else ""
                        val (artist, title) = resolveArtistAndTitle(rawArtist, rawTitle, displayName)

                        val album = if (albumCol >= 0 && !c.isNull(albumCol)) c.getString(albumCol).orEmpty().trim() else ""
                        val albumId = if (albumIdCol >= 0 && !c.isNull(albumIdCol)) c.getLong(albumIdCol) else 0L
                        val genre = if (genreCol >= 0 && !c.isNull(genreCol)) c.getString(genreCol).orEmpty().trim().lowercase() else ""

                        val uri = ContentUris.withAppendedId(collection, id)
                        val nameLow = displayName.lowercase()
                        val dedupeKey = "ms|$nameLow|${duration / 1000L}"
                        if (nameLow.isNotBlank() && !seenKeys.add(dedupeKey)) return@runCatching
                        if (!seenTrackIds.add(trackId)) return@runCatching

                        // Запоминаем сигнатуру файла, чтобы SAF-скан той же папки не создавал дубликаты
                        if (nameLow.isNotBlank()) {
                            if (size > 0L) seenKeys.add("file|$nameLow|$size")
                            seenKeys.add("msname|$nameLow")
                        }

                        result += LocalTrack(
                            id = trackId,
                            contentUri = uri,
                            artist = artist,
                            title = title,
                            album = album,
                            genre = genre,
                            durationMs = duration,
                            albumId = albumId,
                            displayName = displayName,
                        )
                    }
                }
            }
        }
    }

    private fun scanCustomFoldersFast(
        result: MutableList<LocalTrack>,
        seenKeys: MutableSet<String>,
        seenTrackIds: MutableSet<String>,
    ) {
        val folders = LinkedHashSet<String>()
        folders.addAll(savedFolderUris())
        val yandexDir = settingsPrefs.getString("yandex_download_dir_uri", "").orEmpty().trim()
        if (yandexDir.isNotBlank()) {
            folders.add(yandexDir)
        }
        if (folders.isEmpty()) return

        val visitedDirIds = HashSet<String>()
        for (treeUriStr in folders) {
            runCatching {
                val treeUri = Uri.parse(treeUriStr)
                if (!DocumentsContract.isTreeUri(treeUri)) return@runCatching
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                scanDocumentFolderFastRecursive(
                    treeUri = treeUri,
                    parentDocId = rootDocId,
                    parentFolderName = "",
                    grandParentFolderName = "",
                    depth = 0,
                    result = result,
                    seenKeys = seenKeys,
                    seenTrackIds = seenTrackIds,
                    visitedDirIds = visitedDirIds,
                )
            }
        }
    }

    private fun scanDocumentFolderFastRecursive(
        treeUri: Uri,
        parentDocId: String,
        parentFolderName: String,
        grandParentFolderName: String,
        depth: Int,
        result: MutableList<LocalTrack>,
        seenKeys: MutableSet<String>,
        seenTrackIds: MutableSet<String>,
        visitedDirIds: MutableSet<String>,
    ) {
        if (depth > 6 || result.size >= MAX_TRACKS) return
        val dirKey = "${treeUri.authority}|$parentDocId"
        if (!visitedDirIds.add(dirKey)) return

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )

        // Собираем подпапки и СРАЗУ закрываем Cursor, чтобы не держать открытыми
        // вложенные CursorWindow (предотвращает CursorWindowAllocationException / краш SAF)
        val subDirs = mutableListOf<Pair<String, String>>()

        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                if (idCol < 0) return@use

                while (cursor.moveToNext()) {
                    if (result.size >= MAX_TRACKS) break
                    runCatching {
                        val docId = if (!cursor.isNull(idCol)) cursor.getString(idCol) else null
                        if (docId.isNullOrBlank()) return@runCatching
                        val name = if (nameCol >= 0 && !cursor.isNull(nameCol)) cursor.getString(nameCol).orEmpty() else ""
                        val mime = if (mimeCol >= 0 && !cursor.isNull(mimeCol)) cursor.getString(mimeCol).orEmpty() else ""
                        val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (name.isNotBlank() && !name.startsWith(".")) {
                                subDirs += docId to name
                            }
                            return@runCatching
                        }

                        val isAudio = mime.startsWith("audio/") || hasAudioExtension(name)
                        if (!isAudio || name.contains("_tts", ignoreCase = true)) return@runCatching

                        val nameLow = name.lowercase()
                        // Не дублируем файлы, уже корректно проиндексированные MediaStore (с тегами и длительностью)
                        if (size > 0L && "file|$nameLow|$size" in seenKeys) return@runCatching
                        if (size <= 0L && "msname|$nameLow" in seenKeys) return@runCatching

                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val dedupeKey = if (size > 0L) "file|$nameLow|$size" else "saf|$nameLow|$docId"
                        if (!seenKeys.add(dedupeKey)) return@runCatching

                        val trackId = "saf_${md5(docUri.toString()).take(16)}"
                        if (!seenTrackIds.add(trackId)) return@runCatching

                        val (parsedArtist, title) = resolveArtistAndTitle("", "", name)
                        val cleanParent = parentFolderName.takeIf { it.isNotBlank() && it.lowercase() !in GENERIC_FOLDER_NAMES }.orEmpty()
                        val cleanGrandParent = grandParentFolderName.takeIf { it.isNotBlank() && it.lowercase() !in GENERIC_FOLDER_NAMES }.orEmpty()
                        val artist = when {
                            parsedArtist.isNotBlank() -> parsedArtist
                            cleanGrandParent.isNotBlank() -> cleanGrandParent
                            cleanParent.isNotBlank() -> cleanParent
                            else -> ""
                        }
                        val album = if (cleanParent.isNotBlank() && !cleanParent.equals(artist, ignoreCase = true)) {
                            cleanParent
                        } else {
                            ""
                        }

                        result += LocalTrack(
                            id = trackId,
                            contentUri = docUri,
                            artist = artist,
                            title = title,
                            album = album,
                            genre = "",
                            durationMs = 0L,
                            albumId = 0L,
                            displayName = name,
                        )
                    }
                }
            }
        }

        for ((subDocId, subName) in subDirs) {
            if (result.size >= MAX_TRACKS) break
            scanDocumentFolderFastRecursive(
                treeUri = treeUri,
                parentDocId = subDocId,
                parentFolderName = subName,
                grandParentFolderName = parentFolderName,
                depth = depth + 1,
                result = result,
                seenKeys = seenKeys,
                seenTrackIds = seenTrackIds,
                visitedDirIds = visitedDirIds,
            )
        }
    }

    private fun resolveArtistAndTitle(rawArtist: String, rawTitle: String, displayName: String): Pair<String, String> {
        var artist = if (rawArtist.equals("<unknown>", ignoreCase = true)) "" else rawArtist.trimStart('@').trim()
        var title = rawTitle.trim()

        val cleanedFile = cleanFileName(displayName)
        if (artist.isBlank() && cleanedFile.isNotBlank()) {
            val sep = listOf(" — ", " - ", " – ").firstOrNull { cleanedFile.contains(it) }
            if (sep != null) {
                val parts = cleanedFile.split(sep, limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                    artist = parts[0].trim()
                    if (title.isBlank() || title.equals(cleanedFile, ignoreCase = true)) {
                        title = parts[1].trim()
                    }
                }
            }
        }
        if (title.isBlank()) title = cleanedFile.ifBlank { "Без названия" }
        return artist to title
    }

    private fun hasAudioExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in AUDIO_EXTENSIONS
    }

    private fun normalizeYo(text: String): String = text.replace('ё', 'е')

    private companion object {
        const val PREFS_NAME = "maks_music_library_prefs"
        const val KEY_FOLDERS = "saf_folder_uris"
        const val INDEX_FILE_NAME = "local_index.json"
        const val MAX_TRACKS = 8000
        const val MAX_COVER_BYTES = 4 * 1024 * 1024
        val BRACKET_ID_SUFFIX_REGEX = Regex("""\s*\[[0-9a-zA-Z_-]{3,24}\]\s*$""")
        val AUDIO_EXTENSIONS = setOf("mp3", "flac", "m4a", "ogg", "wav", "opus", "aac", "wma", "alac")
        val GENERIC_FOLDER_NAMES = setOf(
            "music", "музыка", "download", "downloads", "загрузки",
            "audio", "аудио", "maks", "yandex_cache", "yandex", "primary", "0", "без альбома",
        )
        val IGNORED_PATH_HINTS = listOf(
            "ringtones/", "notifications/", "alarms/",
            "whatsapp voice notes/", "telegram audio/", "call recordings/",
            "recordings/", "voice recorder/"
        )
    }

    private fun rebuildIndexes(list: List<LocalTrack>) {
        val aMap = LinkedHashMap<String, String>()
        val tMap = LinkedHashMap<String, String>()

        for (t in list) {
            if (t.artist.isNotBlank()) {
                val al = normalizeYo(t.artist.lowercase())
                aMap.putIfAbsent(al, t.artist)
                if (t.phonArtist.isNotBlank()) aMap.putIfAbsent(t.phonArtist, t.artist)
            }
            if (t.title.length >= 3) {
                val tl = normalizeYo(t.title.lowercase())
                val full = t.label
                tMap.putIfAbsent(tl, full)
                if (t.phonTitle.length >= 3) tMap.putIfAbsent(t.phonTitle, full)
                if (t.artist.isNotBlank()) {
                    val artistTitle = normalizeYo("${t.artist} ${t.title}".lowercase())
                    tMap.putIfAbsent(artistTitle, full)
                    val phonArtistTitle = Phonetic.phon(artistTitle)
                    if (phonArtistTitle.length >= 4) tMap.putIfAbsent(phonArtistTitle, full)
                }
            }
        }

        tracks = list
        artistsMap = aMap
        tracksMap = tMap
    }

    fun findByArtist(artistQuery: String, blacklistedTrackIds: Set<String>): List<LocalTrack> {
        val qLow = normalizeYo(artistQuery.lowercase().trim())
        val qPhon = Phonetic.phon(qLow)
        val exact = tracks.filter {
            val tArtistNorm = normalizeYo(it.artist.lowercase().trim())
            it.id !in blacklistedTrackIds && (
                tArtistNorm == qLow ||
                it.phonArtist == qPhon ||
                (qLow.length >= 3 && tArtistNorm.contains(qLow))
            )
        }
        if (exact.isNotEmpty()) return exact.shuffled()

        val synonyms = artistSynonymGroups[qLow]
        if (!synonyms.isNullOrEmpty()) {
            val synPhons = synonyms.map { Phonetic.phon(it) }.toSet()
            val synMatches = tracks.filter { t ->
                val tArtistNorm = normalizeYo(t.artist.lowercase().trim())
                t.id !in blacklistedTrackIds && tArtistNorm.isNotBlank() && (
                    tArtistNorm in synonyms ||
                    t.phonArtist in synPhons ||
                    synonyms.any { s -> s.length >= 4 && tArtistNorm.contains(s) }
                )
            }
            if (synMatches.isNotEmpty()) return synMatches.shuffled()
        }

        return tracks.filter { t ->
            val tArtistNorm = normalizeYo(t.artist.lowercase().trim())
            t.id !in blacklistedTrackIds && tArtistNorm.isNotBlank() &&
                maxOf(
                    Phonetic.tokenSetRatio(qLow, tArtistNorm),
                    Phonetic.ratio(qPhon, t.phonArtist)
                ) >= 0.78
        }.shuffled()
    }

    fun findByGenre(
        genreIdOrName: String,
        blacklistedTrackIds: Set<String>,
        language: String? = null,
    ): List<LocalTrack> {
        val clean = normalizeYo(genreIdOrName.lowercase().removePrefix("genre:").trim())
        val effectiveLang = language ?: if (clean.startsWith("rus") || clean == "shanson") "russian" else null

        val langFiltered = tracks.filter { t ->
            t.id !in blacklistedTrackIds && when (effectiveLang) {
                "russian" -> t.isRussian
                "not-russian" -> !t.isRussian
                else -> true
            }
        }
        if (langFiltered.isEmpty()) return emptyList()

        val tagHints = mutableSetOf(clean)
        if (clean == "electro") {
            tagHints.addAll(listOf("electronic", "electronics", "edm", "dance", "house", "techno", "trance", "dnb", "dubstep"))
        } else if (clean == "rusrock") {
            tagHints.addAll(listOf("rusrock", "rock", "punk", "postpunk", "alternative", "hardrock", "folkrock", "indie", "рок", "панк"))
        } else if (clean == "rusestrada") {
            tagHints.addAll(listOf("rusestrada", "estrada", "pop", "ruspop", "эстрада"))
        }
        genreTagsMap[clean]?.let { tagHints.addAll(it) }
        for ((alias, tags) in genreTagsMap) {
            if (clean in tags || alias == clean) {
                tagHints.addAll(tags)
            }
        }

        val matches = langFiltered.filter { t ->
            val gLow = normalizeYo(t.genre.lowercase())
            val aLow = normalizeYo(t.album.lowercase())
            tagHints.any { h -> gLow.contains(h) || aLow.contains(h) } ||
                GenreSimilarity.matchWeight(t, clean) >= 1.0
        }
        if (matches.isNotEmpty()) return matches.shuffled()

        if (effectiveLang == "russian" && (clean.startsWith("rus") || clean == "shanson")) {
            return langFiltered.shuffled()
        }
        return emptyList()
    }

    fun findByMood(
        moodName: String,
        blacklistedTrackIds: Set<String>,
        language: String? = null,
    ): List<LocalTrack> {
        val m = normalizeYo(moodName.lowercase())
        val genreHints = when {
            "энерг" in m || "бодр" in m || "агресс" in m -> listOf("rock", "metal", "punk", "dnb", "dance", "hard", "electro")
            "спокой" in m || "расслаб" in m || "мечтат" in m -> listOf("classical", "jazz", "ambient", "indie", "acoustic", "newage", "chill", "lofi")
            "груст" in m || "мрач" in m || "сентим" in m -> listOf("blues", "post", "ballad", "indie", "rock", "dark")
            "радост" in m || "весел" in m -> listOf("pop", "dance", "ska", "funk", "disco")
            else -> emptyList()
        }
        val langFiltered = tracks.filter { t ->
            t.id !in blacklistedTrackIds && when (language) {
                "russian" -> t.isRussian
                "not-russian" -> !t.isRussian
                else -> true
            }
        }
        if (genreHints.isEmpty() || langFiltered.isEmpty()) return emptyList()
        return langFiltered.filter { t ->
            val hay = normalizeYo("${t.genre} ${t.album} ${t.title}".lowercase())
            genreHints.any { h -> hay.contains(h) }
        }.shuffled()
    }

    fun searchLocal(
        query: String,
        blacklistedTrackIds: Set<String>,
        language: String? = null,
    ): List<LocalTrack> {
        val qLow = Phonetic.cleanKey(query)
        if (qLow.isEmpty()) return emptyList()
        val qPhon = Phonetic.phon(qLow)

        val eligible = tracks.filter { t ->
            t.id !in blacklistedTrackIds && when (language) {
                "russian" -> t.isRussian
                "not-russian" -> !t.isRussian
                else -> true
            }
        }
        if (eligible.isEmpty()) return emptyList()

        // Быстрый проход на точные и подстроковые совпадения без тяжёлого Левенштейна
        val fastHits = mutableListOf<Pair<LocalTrack, Double>>()
        for (t in eligible) {
            val tTitle = Phonetic.cleanKey(t.title)
            val tArtist = Phonetic.cleanKey(t.artist)
            val combined = "$tArtist $tTitle".trim()
            when {
                tTitle == qLow || tArtist == qLow || combined == qLow -> fastHits += t to 1.0
                combined.contains(qLow) || t.phonTitle == qPhon || t.phonArtist == qPhon -> fastHits += t to 0.94
            }
        }
        if (fastHits.isNotEmpty()) {
            return fastHits.sortedByDescending { it.second }.map { it.first }
        }

        return eligible.asSequence()
            .mapNotNull { t ->
                val combined = Phonetic.cleanKey("${t.artist} ${t.title}")
                val score = maxOf(
                    Phonetic.tokenSetRatio(qLow, combined),
                    Phonetic.ratio(qPhon, t.phonArtist),
                    Phonetic.ratio(qPhon, t.phonTitle),
                )
                if (score >= 0.70) t to score else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .toList()
    }

    fun loadCoverArt(track: LocalTrack): Bitmap? {
        coverCache.get(track.id)?.takeIf { !it.isRecycled }?.let { return it }
        if (track.id in missingThumbIds) return null

        val acquired = runCatching {
            coverDecodeSemaphore.acquire()
            true
        }.getOrDefault(false)
        if (!acquired) return null

        return try {
            coverCache.get(track.id)?.takeIf { !it.isRecycled }?.let { return it }
            val loaded = runCatching { decodeCoverArtBounded(track, maxSide = 512, preferRgb565 = false) }.getOrNull()
            if (loaded == null || loaded.isRecycled) {
                missingThumbIds.add(track.id)
                null
            } else {
                coverCache.put(track.id, loaded)
                loaded
            }
        } catch (_: Throwable) {
            missingThumbIds.add(track.id)
            null
        } finally {
            coverDecodeSemaphore.release()
        }
    }

    private fun decodeCoverArtBounded(track: LocalTrack, maxSide: Int, preferRgb565: Boolean): Bitmap? {
        val retriever = MediaMetadataRetriever()
        val embedded = try {
            retriever.setDataSource(context, track.contentUri)
            val bytes = retriever.embeddedPicture
            if (bytes != null && bytes.size <= MAX_COVER_BYTES) {
                decodeSampledByteArray(bytes, maxSide, preferRgb565)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
        if (embedded != null && !embedded.isRecycled) return embedded

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val thumb = runCatching {
                context.contentResolver.loadThumbnail(
                    track.contentUri,
                    Size(maxSide, maxSide),
                    null,
                )
            }.getOrNull()
            if (thumb != null && !thumb.isRecycled) return thumb
        }

        if (track.albumId > 0L) {
            val albumArtUri = ContentUris.withAppendedId(
                Uri.parse("content://media/external/audio/albumart"),
                track.albumId,
            )
            val streamBitmap = runCatching {
                context.contentResolver.openInputStream(albumArtUri)?.use { input ->
                    val rawBytes = readBoundedBytes(input, MAX_COVER_BYTES)
                    if (rawBytes.isNotEmpty()) decodeSampledByteArray(rawBytes, maxSide, preferRgb565) else null
                }
            }.getOrNull()
            if (streamBitmap != null && !streamBitmap.isRecycled) return streamBitmap
        }

        return null
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val buf = ByteArray(16 * 1024)
        val out = ByteArrayOutputStream()
        var total = 0
        while (total < maxBytes) {
            val toRead = minOf(buf.size, maxBytes - total)
            val n = input.read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun decodeSampledByteArray(bytes: ByteArray, maxSide: Int, preferRgb565: Boolean): Bitmap? = runCatching {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return@runCatching null

        var inSampleSize = 1
        while (boundsOpts.outWidth / inSampleSize > maxSide * 2 ||
            boundsOpts.outHeight / inSampleSize > maxSide * 2
        ) {
            inSampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            if (preferRgb565) {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return@runCatching null
        if (decoded.width <= maxSide && decoded.height <= maxSide) return@runCatching decoded

        val ratio = minOf(maxSide.toFloat() / decoded.width, maxSide.toFloat() / decoded.height)
        Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * ratio).toInt().coerceAtLeast(1),
            (decoded.height * ratio).toInt().coerceAtLeast(1),
            true,
        ).also { if (it !== decoded) decoded.recycle() }
    }.getOrNull()

    fun loadCachedThumbnail(track: LocalTrack): Bitmap? {
        thumbnailCache.get(track.id)?.takeIf { !it.isRecycled }?.let { return it }
        if (track.id in missingThumbIds) return null

        val acquired = runCatching {
            coverDecodeSemaphore.acquire()
            true
        }.getOrDefault(false)
        if (!acquired) return null

        return try {
            thumbnailCache.get(track.id)?.takeIf { !it.isRecycled }?.let { return it }
            val thumb = runCatching { decodeCoverArtBounded(track, maxSide = 128, preferRgb565 = true) }.getOrNull()
            if (thumb == null || thumb.isRecycled) {
                missingThumbIds.add(track.id)
                null
            } else {
                thumbnailCache.put(track.id, thumb)
                thumb
            }
        } catch (_: Throwable) {
            missingThumbIds.add(track.id)
            null
        } finally {
            coverDecodeSemaphore.release()
        }
    }

    private fun cleanFileName(name: String): String =
        name.substringBeforeLast('.')
            .replace(BRACKET_ID_SUFFIX_REGEX, "")
            .replace('_', ' ')
            .trim()
}