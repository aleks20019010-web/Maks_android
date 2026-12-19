package com.maks.music.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import android.util.Size
import androidx.core.content.ContextCompat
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
    private val genreCachePrefs = context.getSharedPreferences(GENRE_CACHE_PREFS, Context.MODE_PRIVATE)
    private val settingsPrefs = context.getSharedPreferences("maks_settings", Context.MODE_PRIVATE)
    private val indexWriteLock = Any()
    private val snapshotLock = Any()
    private val scanLock = Any()
    private val foldersLock = Any()
    private val coverDecodeSemaphore = Semaphore(2)
    private val thumbDecodeSemaphore = Semaphore(2)

    private val thumbnailCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val coverCache = object : LruCache<String, Bitmap>(10 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val missingThumbIds = java.util.Collections.synchronizedSet(HashSet<String>())
    private val sidecarLrcUris = java.util.concurrent.ConcurrentHashMap<String, Uri>()
    private val sidecarLrcByStem = java.util.concurrent.ConcurrentHashMap<String, Uri>()
    private val customCoverPaths = java.util.concurrent.ConcurrentHashMap<String, String>()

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

    fun findSidecarLrcUri(track: LocalTrack): Uri? {
        val rawStem = track.displayName
            .ifBlank { "${track.artist} - ${track.title}" }
            .substringBeforeLast('.')
            .trim()
            .lowercase()
        if (rawStem.isEmpty()) return null
        val dirNorm = track.folderPath.trim('/').lowercase()
        if (dirNorm.isNotEmpty()) {
            sidecarLrcUris["$dirNorm|$rawStem"]?.let { return it }
        }
        return sidecarLrcByStem[rawStem]
    }

    fun syncCustomCoverPaths(paths: Map<String, String>) {
        customCoverPaths.clear()
        for ((id, path) in paths) {
            if (id.isNotBlank() && path.isNotBlank()) {
                customCoverPaths[id] = path
            }
        }
    }

    fun invalidateTrackArtworkCache(trackId: String) {
        if (trackId.isBlank()) return
        missingThumbIds.remove(trackId)
        coverCache.remove(trackId)
        thumbnailCache.remove(trackId)
    }

    fun saveCustomCoverFile(trackId: String, imageUri: Uri): String? {
        if (trackId.isBlank()) return null
        val rawBytes = runCatching {
            context.contentResolver.openInputStream(imageUri)?.use { inp ->
                readBoundedBytes(inp, 12 * 1024 * 1024)
            }
        }.getOrNull() ?: return null
        if (rawBytes.isEmpty()) return null

        val bmp = decodeSampledByteArray(rawBytes, maxSide = 720, preferRgb565 = false) ?: return null
        val safeKey = trackId.replace(Regex("""[^a-zA-Z0-9._-]"""), "_").take(120)
        val dir = File(context.filesDir, "custom_covers").apply { mkdirs() }
        val outFile = File(dir, "$safeKey.jpg")
        val ok = runCatching {
            outFile.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
        }.getOrDefault(false)
        bmp.recycle()
        if (!ok || !outFile.exists() || outFile.length() <= 0L) return null
        customCoverPaths[trackId] = outFile.absolutePath
        invalidateTrackArtworkCache(trackId)
        return outFile.absolutePath
    }

    fun deleteCustomCoverFile(trackId: String) {
        if (trackId.isBlank()) return
        val existingPath = customCoverPaths.remove(trackId)
        if (!existingPath.isNullOrBlank()) {
            runCatching { File(existingPath).delete() }
        }
        val safeKey = trackId.replace(Regex("""[^a-zA-Z0-9._-]"""), "_").take(120)
        runCatching {
            File(File(context.filesDir, "custom_covers"), "$safeKey.jpg").takeIf { it.exists() }?.delete()
        }
        invalidateTrackArtworkCache(trackId)
    }

    fun replaceTracksSnapshot(updated: List<LocalTrack>) {
        synchronized(scanLock) {
            rebuildIndexes(updated)
        }
    }

    override fun artistIndex(): Map<String, String> = artistsMap
    override fun trackIndex(): Map<String, String> = tracksMap

    fun savedFolderUris(): Set<String> = synchronized(foldersLock) {
        prefs.getStringSet(KEY_FOLDERS, emptySet())?.toSet() ?: emptySet()
    }

    fun hasCustomFolders(): Boolean = collectCustomFolders().isNotEmpty()

    private fun collectCustomFolders(): Set<String> {
        val folders = LinkedHashSet<String>()
        folders.addAll(savedFolderUris())
        val yandexDir = settingsPrefs.getString("yandex_download_dir_uri", "").orEmpty().trim()
        if (yandexDir.isNotBlank()) {
            folders.add(yandexDir)
        }
        return folders
    }

    private fun hasAudioReadPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    fun loadCachedSnapshot(): List<LocalTrack> {
        val current = tracks
        if (current.isNotEmpty()) return current

        val loaded = synchronized(snapshotLock) {
            val file = File(context.filesDir, SNAPSHOT_FILE_NAME)
            if (!file.exists() || !file.isFile || file.length() <= 2L) {
                return@synchronized emptyList()
            }
            runCatching {
                val arr = JSONArray(file.readText(Charsets.UTF_8))
                val parsed = ArrayList<LocalTrack>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val uriStr = obj.optString("uri").trim()
                    if (id.isEmpty() || uriStr.isEmpty()) continue
                    val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
                    parsed += LocalTrack(
                        id = id,
                        contentUri = uri,
                        artist = obj.optString("artist", ""),
                        title = LocalTrack.cleanTrackTitle(obj.optString("title", "Без названия")).ifBlank { "Без названия" },
                        album = obj.optString("album", ""),
                        genre = obj.optString("genre", ""),
                        durationMs = obj.optLong("durationMs", 0L),
                        albumId = obj.optLong("albumId", 0L),
                        displayName = obj.optString("displayName", ""),
                        folderPath = obj.optString("folderPath", ""),
                    )
                }
                parsed
            }.getOrDefault(emptyList())
        }
        val hidden = hiddenTrackIds()
        val visible = if (hidden.isEmpty()) loaded else loaded.filter { it.id !in hidden }
        if (visible.isEmpty()) return tracks

        synchronized(scanLock) {
            if (tracks.isEmpty()) {
                rebuildIndexes(visible)
            }
            return tracks
        }
    }

    private fun saveCachedSnapshot(sourceTracks: List<LocalTrack>) {
        synchronized(snapshotLock) {
            runCatching {
                val arr = JSONArray()
                for (t in sourceTracks) {
                    val obj = JSONObject().apply {
                        put("id", t.id)
                        put("uri", t.contentUri.toString())
                        put("artist", t.artist)
                        put("title", t.title)
                        put("album", t.album)
                        put("genre", t.genre)
                        put("durationMs", t.durationMs)
                        put("albumId", t.albumId)
                        put("displayName", t.displayName)
                        if (t.folderPath.isNotBlank()) put("folderPath", t.folderPath)
                    }
                    arr.put(obj)
                }
                val payload = arr.toString()
                val target = File(context.filesDir, SNAPSHOT_FILE_NAME)
                val tmp = File(context.filesDir, "$SNAPSHOT_FILE_NAME.tmp")
                tmp.writeText(payload, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(payload, Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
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

    private fun buildProgressiveCopy(source: List<LocalTrack>): List<LocalTrack> {
        val hidden = hiddenTrackIds()
        val copy = if (hidden.isEmpty()) {
            source.toMutableList()
        } else {
            source.filterTo(ArrayList(source.size)) { it.id !in hidden }
        }
        propagateKnownArtistAndAlbumGenres(copy)
        copy.sortWith(compareBy<LocalTrack>({ it.artist.lowercase() }, { it.title.lowercase() }, { it.id }))
        return copy
    }

    fun scan(
        exportIndex: Boolean = false,
        onPartialResults: ((List<LocalTrack>) -> Unit)? = null,
    ): List<LocalTrack> = synchronized(scanLock) {
        val previousTracks = tracks
        missingThumbIds.clear()
        coverCache.evictAll()
        val result = mutableListOf<LocalTrack>()
        val seenKeys = HashSet<String>()
        val seenTrackIds = HashSet<String>()
        val indexGenres = loadIndexGenreMap()
        val genreCacheSnapshot = buildMap<String, String> {
            runCatching {
                for ((k, v) in genreCachePrefs.all) {
                    val str = v as? String ?: continue
                    if (str.isNotBlank() && str != NO_GENRE_SENTINEL) {
                        put(k, str)
                    }
                }
            }
        }

        val mediaStoreOk = scanMediaStore(result, seenKeys, seenTrackIds, indexGenres, genreCacheSnapshot)
        val customFolders = collectCustomFolders()

        var lastPartialCount = result.size
        var lastPartialPublishedAtMs = SystemClock.elapsedRealtime()
        if (result.isNotEmpty() && customFolders.isNotEmpty() && onPartialResults != null) {
            val partial = buildProgressiveCopy(result)
            rebuildIndexes(partial)
            onPartialResults(partial)
        }

        val safOutcome = scanCustomFoldersFast(
            folders = customFolders,
            result = result,
            seenKeys = seenKeys,
            seenTrackIds = seenTrackIds,
            indexGenres = indexGenres,
            genreCache = genreCacheSnapshot,
            onProgressBatch = if (onPartialResults != null) {
                {
                    val now = SystemClock.elapsedRealtime()
                    if (result.size - lastPartialCount >= 120 ||
                        (result.size > lastPartialCount && now - lastPartialPublishedAtMs >= 1_200L)
                    ) {
                        lastPartialCount = result.size
                        lastPartialPublishedAtMs = now
                        val partial = buildProgressiveCopy(result)
                        rebuildIndexes(partial)
                        onPartialResults(partial)
                    }
                }
            } else null,
        )

        val hasAudioPerm = hasAudioReadPermission()
        val transientFailure =
            (!mediaStoreOk && hasAudioPerm) ||
            (customFolders.isNotEmpty() && safOutcome.hadAnyRootFailure)
        if (result.isEmpty() && previousTracks.isNotEmpty() &&
            (transientFailure || (!hasAudioPerm && customFolders.isEmpty()))
        ) {
            return@synchronized previousTracks
        }

        val hidden = hiddenTrackIds()
        if (hidden.isNotEmpty()) {
            result.removeAll { it.id in hidden }
        }
        propagateKnownArtistAndAlbumGenres(result)
        result.sortWith(compareBy<LocalTrack>({ it.artist.lowercase() }, { it.title.lowercase() }, { it.id }))
        rebuildIndexes(result)
        saveCachedSnapshot(result)
        if (exportIndex) {
            writeIndexFile(result)
        }
        result
    }

    /**
     * Если у части треков одного альбома или одного артиста тег жанра заполнен,
     * а у других файлов этого же альбома/артиста тег пустой, наследуем достоверный жанр артиста/альбома.
     */
    private fun propagateKnownArtistAndAlbumGenres(list: MutableList<LocalTrack>): Int {
        if (list.isEmpty()) return 0
        val genericArtists = setOf(
            "", "неизвестный артист", "unknown", "unknown artist", "various artists", "локальный файл", "va",
        )
        val albumGenreCounts = HashMap<String, MutableMap<String, Int>>()
        val artistGenreCounts = HashMap<String, MutableMap<String, Int>>()

        for (t in list) {
            val cleanGenre = t.genre.trim()
            if (cleanGenre.isEmpty()) continue
            val canonical = GenreSimilarity.resolveBucket(cleanGenre)?.canonical ?: cleanGenre.lowercase()
            val artistKey = normalizeYo(t.artist.trim().lowercase())
            val albumKey = normalizeYo(t.album.trim().lowercase())

            if (artistKey !in genericArtists) {
                val map = artistGenreCounts.getOrPut(artistKey) { HashMap() }
                map[canonical] = (map[canonical] ?: 0) + 1
                if (albumKey.length >= 2) {
                    val albMap = albumGenreCounts.getOrPut("$artistKey|$albumKey") { HashMap() }
                    albMap[canonical] = (albMap[canonical] ?: 0) + 1
                }
            }
        }

        if (artistGenreCounts.isEmpty() && albumGenreCounts.isEmpty()) return 0

        var updatedCount = 0
        for (i in list.indices) {
            val t = list[i]
            if (t.genre.isNotBlank()) continue
            val artistKey = normalizeYo(t.artist.trim().lowercase())
            if (artistKey in genericArtists) continue
            val albumKey = normalizeYo(t.album.trim().lowercase())

            val byAlbum = if (albumKey.length >= 2) {
                albumGenreCounts["$artistKey|$albumKey"]?.maxByOrNull { it.value }?.key
            } else {
                null
            }
            val inferred = byAlbum ?: artistGenreCounts[artistKey]?.maxByOrNull { it.value }?.key
            if (!inferred.isNullOrBlank()) {
                list[i] = t.copy(genre = inferred)
                updatedCount++
            }
        }
        return updatedCount
    }

    private fun loadIndexGenreMap(): Map<String, String> {
        val map = HashMap<String, String>()
        val candidates = listOf(
            File(context.filesDir, INDEX_FILE_NAME),
            File(
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Maks"),
                INDEX_FILE_NAME,
            ),
        )
        for (f in candidates) {
            if (!f.exists() || !f.isFile) continue
            runCatching {
                val arr = JSONArray(f.readText(Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val genre = EmbeddedCoverParser.normalizeGenreTag(obj.optString("genre"))
                    if (genre.isBlank()) continue
                    val tid = obj.optString("trackId").trim()
                    if (tid.isNotEmpty()) map.putIfAbsent("id:$tid", genre)
                    val artist = normalizeYo(obj.optString("artist").trim().lowercase())
                    val title = normalizeYo(obj.optString("title").trim().lowercase())
                    if (artist.isNotEmpty() && title.isNotEmpty()) {
                        map.putIfAbsent("at:$artist|$title", genre)
                    }
                }
            }
        }
        return map
    }

    private fun lookupGenreFallback(
        trackId: String,
        artist: String,
        title: String,
        displayName: String,
        size: Long,
        indexGenres: Map<String, String>,
        genreCache: Map<String, String>,
        folderHints: List<String>,
    ): String {
        val bracketId = extractBracketId(displayName)
        if (!bracketId.isNullOrBlank()) {
            indexGenres["id:$bracketId"]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        if (artist.isNotBlank() && title.isNotBlank()) {
            val atKey = "at:${normalizeYo(artist.lowercase())}|${normalizeYo(title.lowercase())}"
            indexGenres[atKey]?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val cachedById = genreCache[trackId]
        if (!cachedById.isNullOrBlank() && cachedById != NO_GENRE_SENTINEL) {
            return cachedById
        }
        if (displayName.isNotBlank() && size > 0L) {
            val sigKey = "sig:${displayName.lowercase()}|$size"
            val cachedBySig = genreCache[sigKey]
            if (!cachedBySig.isNullOrBlank() && cachedBySig != NO_GENRE_SENTINEL) {
                return cachedBySig
            }
        }
        for (folder in folderHints) {
            val inferred = GenreSimilarity.inferGenreFromFolderName(folder)
            if (inferred.isNotBlank()) return inferred
        }
        return ""
    }

    private fun loadLegacyMediaStoreGenreMap(): Map<Long, String> {
        val map = HashMap<Long, String>()
        val deadlineMs = SystemClock.elapsedRealtime() + 1_500L
        runCatching {
            val genresUri = MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI
            val genres = mutableListOf<Pair<Long, String>>()
            context.contentResolver.query(
                genresUri,
                arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME),
                null,
                null,
                null,
            )?.use { c ->
                val idIdx = c.getColumnIndex(MediaStore.Audio.Genres._ID)
                val nameIdx = c.getColumnIndex(MediaStore.Audio.Genres.NAME)
                if (idIdx >= 0 && nameIdx >= 0) {
                    while (c.moveToNext() && genres.size < 60) {
                        val gid = c.getLong(idIdx)
                        val gname = EmbeddedCoverParser.normalizeGenreTag(c.getString(nameIdx))
                        if (gname.isNotBlank()) genres += gid to gname
                    }
                }
            }
            for ((gid, gname) in genres) {
                if (SystemClock.elapsedRealtime() >= deadlineMs) break
                runCatching {
                    val membersUri = MediaStore.Audio.Genres.Members.getContentUri("external", gid)
                    context.contentResolver.query(
                        membersUri,
                        arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID),
                        null,
                        null,
                        null,
                    )?.use { mc ->
                        val aIdx = mc.getColumnIndex(MediaStore.Audio.Genres.Members.AUDIO_ID)
                        if (aIdx >= 0) {
                            while (mc.moveToNext()) {
                                val audioId = mc.getLong(aIdx)
                                map.putIfAbsent(audioId, gname)
                            }
                        }
                    }
                }
            }
        }
        return map
    }

    /**
     * Фоновое чтение встроенных тегов жанра (ID3v2 TCON / FLAC / MP4 / Ogg / MediaMetadataRetriever)
     * для треков, у которых MediaStore или SAF не вернул жанр.
     * Результаты кэшируются в SharedPreferences, поэтому последующие запуски мгновенны.
     */
    fun enrichMissingGenres(onBatchUpdated: ((List<LocalTrack>) -> Unit)? = null): List<LocalTrack> {
        val snapshot = tracks
        if (snapshot.isEmpty()) return snapshot

        val pendingIndices = ArrayList<Int>()
        for (i in snapshot.indices) {
            val t = snapshot[i]
            if (t.genre.isNotBlank()) continue
            val cached = genreCachePrefs.getString(t.id, null)
            if (cached == NO_GENRE_SENTINEL) continue
            pendingIndices += i
        }
        if (pendingIndices.isEmpty()) return snapshot

        val updated = snapshot.toMutableList()
        val editor = genreCachePrefs.edit()
        var changedCount = 0
        var processed = 0

        for (idx in pendingIndices) {
            val t = updated[idx]
            val extracted = readTrackGenreTag(t)
            if (extracted.isNotBlank()) {
                updated[idx] = t.copy(genre = extracted)
                editor.putString(t.id, extracted)
                changedCount++
            } else {
                editor.putString(t.id, NO_GENRE_SENTINEL)
            }
            processed++
            if (processed % 40 == 0) {
                editor.apply()
                if (changedCount > 0) {
                    val copyNow = updated.toList()
                    synchronized(scanLock) {
                        if (tracks.size == copyNow.size) {
                            rebuildIndexes(copyNow)
                        }
                    }
                    onBatchUpdated?.invoke(copyNow)
                }
            }
        }
        editor.apply()
        val propagated = propagateKnownArtistAndAlbumGenres(updated)
        if (changedCount > 0 || propagated > 0) {
            val finalCopy = updated.toList()
            synchronized(scanLock) {
                if (tracks.size == finalCopy.size) {
                    rebuildIndexes(finalCopy)
                    saveCachedSnapshot(finalCopy)
                }
            }
            onBatchUpdated?.invoke(finalCopy)
            return finalCopy
        }
        return tracks
    }

    fun extractAndCacheGenreForTrack(track: LocalTrack): String {
        if (track.genre.isNotBlank()) return track.genre
        val cached = genreCachePrefs.getString(track.id, null)
        if (!cached.isNullOrBlank()) {
            return if (cached == NO_GENRE_SENTINEL) "" else cached
        }
        val extracted = readTrackGenreTag(track)
        genreCachePrefs.edit()
            .putString(track.id, extracted.ifBlank { NO_GENRE_SENTINEL })
            .apply()
        if (extracted.isNotBlank()) {
            synchronized(scanLock) {
                val cur = tracks
                val idx = cur.indexOfFirst { it.id == track.id }
                if (idx >= 0 && cur[idx].genre.isBlank()) {
                    val next = cur.toMutableList()
                    next[idx] = cur[idx].copy(genre = extracted)
                    rebuildIndexes(next)
                }
            }
        }
        return extracted
    }

    private fun readTrackGenreTag(track: LocalTrack): String {
        // 1. Сначала быстрый бинарный парсер (ID3v2 TCON / FLAC GENRE / MP4 ©gen / Ogg GENRE) —
        //    работает стабильно на SAF URI, FLAC, OPUS и не создаёт тяжёлый нативный MediaMetadataRetriever.
        val binaryGenre = EmbeddedCoverParser.extractGenreFast(context, track.contentUri)
        if (binaryGenre.isNotBlank()) return binaryGenre

        // 2. Фолбэк через MediaMetadataRetriever (через ParcelFileDescriptor для надёжности на SAF)
        val retriever = MediaMetadataRetriever()
        return try {
            if (setRetrieverDataSource(retriever, track.contentUri)) {
                EmbeddedCoverParser.normalizeGenreTag(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                )
            } else {
                ""
            }
        } catch (_: Throwable) {
            ""
        } finally {
            runCatching { retriever.release() }
        }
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
                if (track.genre.isNotBlank()) put("genre", track.genre)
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

    private data class SafScanOutcome(
        val hadAnyRootFailure: Boolean,
        val visitedAnyRoot: Boolean,
    )

    private fun scanMediaStore(
        result: MutableList<LocalTrack>,
        seenKeys: MutableSet<String>,
        seenTrackIds: MutableSet<String>,
        indexGenres: Map<String, String>,
        genreCache: Map<String, String>,
    ): Boolean {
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

        val relPathOnlyProjection = baseProjection.toMutableList().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Audio.Media.RELATIVE_PATH)
            }
        }.toTypedArray()

        val sortOrder = "${MediaStore.Audio.Media.ARTIST} ASC, ${MediaStore.Audio.Media.TITLE} ASC"
        val cursor = runCatching {
            context.contentResolver.query(collection, fullProjection, null, null, sortOrder)
        }.getOrNull() ?: runCatching {
            // Фолбэк для прошивок (MIUI/EMUI/OneUI), где колонка GENRE вызывает IllegalArgumentException, но RELATIVE_PATH доступна
            context.contentResolver.query(collection, relPathOnlyProjection, null, null, sortOrder)
        }.getOrNull() ?: runCatching {
            context.contentResolver.query(collection, baseProjection, null, null, null)
        }.getOrNull() ?: return false

        return runCatching {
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

                if (idCol < 0) return@use false

                val legacyGenreMap = if (genreCol < 0 && c.count > 0) loadLegacyMediaStoreGenreMap() else emptyMap()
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

                        val rawRelPath = if (relPathCol >= 0 && !c.isNull(relPathCol)) {
                            c.getString(relPathCol).orEmpty().trim().trim('/')
                        } else ""
                        val relPath = rawRelPath.lowercase()
                        val relPathCheck = if (relPath.isNotEmpty()) "$relPath/" else ""
                        if (IGNORED_PATH_HINTS.any { relPathCheck.contains(it) }) return@runCatching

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
                        val rawMsGenre = if (genreCol >= 0 && !c.isNull(genreCol)) c.getString(genreCol).orEmpty() else ""
                        val normalizedMsGenre = EmbeddedCoverParser.normalizeGenreTag(rawMsGenre)
                            .ifBlank { legacyGenreMap[id].orEmpty() }
                        val relFolders = relPath.split('/').filter { it.isNotBlank() }
                        val genre = normalizedMsGenre.ifBlank {
                            lookupGenreFallback(
                                trackId = trackId,
                                artist = artist,
                                title = title,
                                displayName = displayName,
                                size = size,
                                indexGenres = indexGenres,
                                genreCache = genreCache,
                                folderHints = relFolders,
                            )
                        }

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
                            folderPath = rawRelPath.ifBlank { "Внутренняя память" },
                        )
                    }
                }
                true
            }
        }.getOrDefault(false)
    }

    private fun scanCustomFoldersFast(
        folders: Set<String>,
        result: MutableList<LocalTrack>,
        seenKeys: MutableSet<String>,
        seenTrackIds: MutableSet<String>,
        indexGenres: Map<String, String>,
        genreCache: Map<String, String>,
        onProgressBatch: (() -> Unit)? = null,
    ): SafScanOutcome {
        if (folders.isEmpty()) return SafScanOutcome(hadAnyRootFailure = false, visitedAnyRoot = false)

        val visitedDirIds = HashSet<String>()
        var hadAnyRootFailure = false
        var visitedAnyRoot = false
        for (treeUriStr in folders) {
            val ok = runCatching {
                val treeUri = Uri.parse(treeUriStr)
                if (!DocumentsContract.isTreeUri(treeUri)) return@runCatching false
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val rootFolderName = rootDocId.substringAfter(':', rootDocId)
                    .trim('/')
                    .ifBlank { "Выбранная папка" }
                scanDocumentFolderFastRecursive(
                    treeUri = treeUri,
                    parentDocId = rootDocId,
                    parentFolderName = "",
                    grandParentFolderName = "",
                    currentFolderPath = rootFolderName,
                    depth = 0,
                    result = result,
                    seenKeys = seenKeys,
                    seenTrackIds = seenTrackIds,
                    visitedDirIds = visitedDirIds,
                    indexGenres = indexGenres,
                    genreCache = genreCache,
                    onProgressBatch = onProgressBatch,
                )
            }.getOrDefault(false)
            if (ok) visitedAnyRoot = true else hadAnyRootFailure = true
        }
        return SafScanOutcome(hadAnyRootFailure = hadAnyRootFailure, visitedAnyRoot = visitedAnyRoot)
    }

    private fun scanDocumentFolderFastRecursive(
        treeUri: Uri,
        parentDocId: String,
        parentFolderName: String,
        grandParentFolderName: String,
        currentFolderPath: String,
        depth: Int,
        result: MutableList<LocalTrack>,
        seenKeys: MutableSet<String>,
        seenTrackIds: MutableSet<String>,
        visitedDirIds: MutableSet<String>,
        indexGenres: Map<String, String>,
        genreCache: Map<String, String>,
        onProgressBatch: (() -> Unit)?,
    ): Boolean {
        if (depth > 6 || result.size >= MAX_TRACKS) return true
        val dirKey = "${treeUri.authority}|$parentDocId"
        if (!visitedDirIds.add(dirKey)) return true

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

        val querySucceeded = runCatching {
            val cursor = context.contentResolver.query(childrenUri, projection, null, null, null) ?: return@runCatching false
            cursor.use { c ->
                val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                if (idCol < 0) return@use false

                while (c.moveToNext()) {
                    if (result.size >= MAX_TRACKS) break
                    runCatching {
                        val docId = if (!c.isNull(idCol)) c.getString(idCol) else null
                        if (docId.isNullOrBlank()) return@runCatching
                        val name = if (nameCol >= 0 && !c.isNull(nameCol)) c.getString(nameCol).orEmpty() else ""
                        val mime = if (mimeCol >= 0 && !c.isNull(mimeCol)) c.getString(mimeCol).orEmpty() else ""
                        val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (name.isNotBlank() && !name.startsWith(".")) {
                                subDirs += docId to name
                            }
                            return@runCatching
                        }

                        if (name.endsWith(".lrc", ignoreCase = true) && size in 1..262_144L) {
                            val stem = name.substringBeforeLast('.').trim().lowercase()
                            if (stem.isNotEmpty()) {
                                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                                val dirNorm = currentFolderPath.trim('/').lowercase()
                                if (dirNorm.isNotEmpty()) {
                                    sidecarLrcUris["$dirNorm|$stem"] = docUri
                                }
                                sidecarLrcByStem[stem] = docUri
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

                        val resolvedGenre = lookupGenreFallback(
                            trackId = trackId,
                            artist = artist,
                            title = title,
                            displayName = name,
                            size = size,
                            indexGenres = indexGenres,
                            genreCache = genreCache,
                            folderHints = listOfNotNull(
                                parentFolderName.takeIf { it.isNotBlank() },
                                grandParentFolderName.takeIf { it.isNotBlank() },
                            ),
                        )

                        result += LocalTrack(
                            id = trackId,
                            contentUri = docUri,
                            artist = artist,
                            title = title,
                            album = album,
                            genre = resolvedGenre,
                            durationMs = 0L,
                            albumId = 0L,
                            displayName = name,
                            folderPath = currentFolderPath,
                        )
                    }
                }
                true
            }
        }.getOrDefault(false)

        onProgressBatch?.invoke()

        for ((subDocId, subName) in subDirs) {
            if (result.size >= MAX_TRACKS) break
            val nextFolderPath = if (currentFolderPath.isNotBlank()) "$currentFolderPath/$subName" else subName
            scanDocumentFolderFastRecursive(
                treeUri = treeUri,
                parentDocId = subDocId,
                parentFolderName = subName,
                grandParentFolderName = parentFolderName,
                currentFolderPath = nextFolderPath,
                depth = depth + 1,
                result = result,
                seenKeys = seenKeys,
                seenTrackIds = seenTrackIds,
                visitedDirIds = visitedDirIds,
                indexGenres = indexGenres,
                genreCache = genreCache,
                onProgressBatch = onProgressBatch,
            )
        }
        return querySucceeded
    }

    private fun resolveArtistAndTitle(rawArtist: String, rawTitle: String, displayName: String): Pair<String, String> {
        var artist = if (rawArtist.equals("<unknown>", ignoreCase = true)) "" else rawArtist.trimStart('@').trim()
        var title = LocalTrack.cleanTrackTitle(rawTitle)

        val cleanedFile = cleanFileName(displayName)
        if (artist.isBlank() && cleanedFile.isNotBlank()) {
            val sep = listOf(" — ", " - ", " – ").firstOrNull { cleanedFile.contains(it) }
            if (sep != null) {
                val parts = cleanedFile.split(sep, limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                    artist = parts[0].trim()
                    if (title.isBlank() || title.equals(cleanedFile, ignoreCase = true)) {
                        title = LocalTrack.cleanTrackTitle(parts[1])
                    }
                }
            }
        }
        if (title.isBlank()) title = cleanedFile.ifBlank { "Без названия" }
        return artist to LocalTrack.cleanTrackTitle(title).ifBlank { "Без названия" }
    }

    private fun hasAudioExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in AUDIO_EXTENSIONS
    }

    private fun normalizeYo(text: String): String = text.replace('ё', 'е')

    private companion object {
        const val PREFS_NAME = "maks_music_library_prefs"
        const val GENRE_CACHE_PREFS = "maks_track_genres_cache"
        const val NO_GENRE_SENTINEL = "__no_genre__"
        const val KEY_FOLDERS = "saf_folder_uris"
        const val KEY_HIDDEN_TRACK_IDS = "hidden_duplicate_track_ids"
        const val INDEX_FILE_NAME = "local_index.json"
        const val SNAPSHOT_FILE_NAME = "library_snapshot_v1.json"
        const val MAX_TRACKS = 8000
        const val MAX_COVER_BYTES = 12 * 1024 * 1024
        val BRACKET_ID_SUFFIX_REGEX = Regex("""\s*\[[0-9a-zA-Z_-]{3,24}\]\s*$""")
        val AUDIO_EXTENSIONS = setOf("mp3", "flac", "m4a", "ogg", "wav", "opus", "aac", "wma", "alac")
        val FOLDER_COVER_NAMES = listOf(
            "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
            "folder.jpg", "folder.jpeg", "folder.png",
            "front.jpg", "front.png", "album.jpg", "albumart.jpg",
        )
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
        genreTagsMap[clean]?.let { tagHints.addAll(it) }

        val matches = langFiltered.filter { t ->
            if (t.genre.isBlank()) return@filter false
            GenreSimilarity.matchWeight(t, clean) >= 1.0 ||
                tagHints.any { h -> GenreSimilarity.isExactGenreMatch(t.genre, h) }
        }
        return matches.shuffled()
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

        val acquired = runCatching {
            coverDecodeSemaphore.acquire()
            true
        }.getOrDefault(false)
        if (!acquired) return null

        return try {
            coverCache.get(track.id)?.takeIf { !it.isRecycled }?.let { return it }
            val loaded = runCatching { decodeCoverArtBounded(track, maxSide = 512, preferRgb565 = false) }.getOrNull()
            if (loaded != null && !loaded.isRecycled) {
                missingThumbIds.remove(track.id)
                coverCache.put(track.id, loaded)
                loaded
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            coverDecodeSemaphore.release()
        }
    }

    private fun setRetrieverDataSource(retriever: MediaMetadataRetriever, uri: Uri): Boolean {
        if (uri.scheme == "file") {
            val path = uri.path
            if (!path.isNullOrBlank()) {
                val ok = runCatching {
                    retriever.setDataSource(path)
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
        } else {
            // Открытие через ParcelFileDescriptor работает заметно стабильнее на SAF URI и Android 11-15
            val okFd = runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    retriever.setDataSource(pfd.fileDescriptor)
                    true
                } ?: false
            }.getOrDefault(false)
            if (okFd) return true
        }
        return runCatching {
            retriever.setDataSource(context, uri)
            true
        }.getOrDefault(false)
    }

    private fun decodeCoverArtBounded(track: LocalTrack, maxSide: Int, preferRgb565: Boolean): Bitmap? {
        // 0. Пользовательская обложка (если задана в редакторе трека)
        val customPath = customCoverPaths[track.id]
        if (!customPath.isNullOrBlank()) {
            val customFile = File(customPath)
            if (customFile.exists() && customFile.isFile && customFile.canRead()) {
                val customBmp = runCatching {
                    customFile.inputStream().use { inp ->
                        val raw = readBoundedBytes(inp, MAX_COVER_BYTES)
                        if (raw.isNotEmpty()) decodeSampledByteArray(raw, maxSide, preferRgb565) else null
                    }
                }.getOrNull()
                if (customBmp != null && !customBmp.isRecycled) return customBmp
            }
        }

        // 1. Встроенная обложка через MediaMetadataRetriever (ParcelFileDescriptor / file path / content Uri)
        val retriever = MediaMetadataRetriever()
        val embedded = try {
            if (setRetrieverDataSource(retriever, track.contentUri)) {
                val bytes = retriever.embeddedPicture
                if (bytes != null && bytes.isNotEmpty() && bytes.size <= MAX_COVER_BYTES) {
                    decodeSampledByteArray(bytes, maxSide, preferRgb565)
                } else {
                    null
                }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
        if (embedded != null && !embedded.isRecycled) return embedded

        // 2. Прямой бинарный парсер встроенной обложки (ID3v2 APIC/PIC, FLAC PICTURE, MP4 covr, Ogg/Opus)
        val directBytes = runCatching {
            EmbeddedCoverParser.extractCoverBytes(context, track.contentUri, MAX_COVER_BYTES)
        }.getOrNull()
        if (directBytes != null && directBytes.isNotEmpty()) {
            val directBitmap = decodeSampledByteArray(directBytes, maxSide, preferRgb565)
            if (directBitmap != null && !directBitmap.isRecycled) return directBitmap
        }

        // 3. Кэшированная обложка из Яндекс Музыки (по ya_<id> или [trackId] в имени файла)
        val yandexCoverFile = findCachedYandexCoverFile(track)
        if (yandexCoverFile != null) {
            val yaBitmap = runCatching {
                yandexCoverFile.inputStream().use { inp ->
                    val raw = readBoundedBytes(inp, MAX_COVER_BYTES)
                    if (raw.isNotEmpty()) decodeSampledByteArray(raw, maxSide, preferRgb565) else null
                }
            }.getOrNull()
            if (yaBitmap != null && !yaBitmap.isRecycled) return yaBitmap
        }

        // 4. MediaStore / ContentResolver thumbnail (Android 10+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && track.contentUri.scheme == "content") {
            val thumb = runCatching {
                context.contentResolver.loadThumbnail(
                    track.contentUri,
                    Size(maxSide, maxSide),
                    null,
                )
            }.getOrNull()
            if (thumb != null && !thumb.isRecycled) return thumb
        }

        // 5. MediaStore albumart по albumId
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

        // 6. Внешняя обложка рядом с файлом (cover.jpg / folder.jpg / front.jpg) для file:// треков
        if (track.contentUri.scheme == "file") {
            val parentDir = track.contentUri.path?.let { File(it).parentFile }
            if (parentDir != null && parentDir.isDirectory) {
                for (coverName in FOLDER_COVER_NAMES) {
                    val f = File(parentDir, coverName)
                    if (f.exists() && f.isFile && f.length() in 1024L..MAX_COVER_BYTES.toLong()) {
                        val folderBmp = runCatching {
                            f.inputStream().use { inp ->
                                val raw = readBoundedBytes(inp, MAX_COVER_BYTES)
                                if (raw.isNotEmpty()) decodeSampledByteArray(raw, maxSide, preferRgb565) else null
                            }
                        }.getOrNull()
                        if (folderBmp != null && !folderBmp.isRecycled) return folderBmp
                    }
                }
            }
        }

        return null
    }

    private fun findCachedYandexCoverFile(track: LocalTrack): File? {
        val coversDir = File(File(context.cacheDir, "yandex_cache"), "covers")
        if (!coversDir.exists() || !coversDir.isDirectory) return null
        val candidates = buildList {
            if (track.id.startsWith("ya_")) {
                add(track.id.removePrefix("ya_"))
            }
            extractBracketId(track.displayName)?.let { add(it) }
        }.filter { it.isNotBlank() }.distinct()

        for (cid in candidates) {
            val safe = cid.replace(Regex("[^a-zA-Z0-9_.-]+"), "_")
            val file = File(coversDir, "$safe.jpg")
            if (file.exists() && file.isFile && file.length() > 1024L) {
                return file
            }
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
        val cleanBytes = EmbeddedCoverParser.stripToImageMagic(bytes) ?: bytes
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(cleanBytes, 0, cleanBytes.size, boundsOpts)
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
        val decoded = BitmapFactory.decodeByteArray(cleanBytes, 0, cleanBytes.size, decodeOpts) ?: return@runCatching null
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
            thumbDecodeSemaphore.acquire()
            true
        }.getOrDefault(false)
        if (!acquired) return null

        return try {
            thumbnailCache.get(track.id)?.takeIf { !it.isRecycled }?.let { return it }
            var completedCleanly = false
            val thumb = try {
                val decoded = decodeCoverArtBounded(track, maxSide = 128, preferRgb565 = true)
                completedCleanly = true
                decoded
            } catch (_: Throwable) {
                null
            }
            if (thumb == null || thumb.isRecycled) {
                if (completedCleanly && !Thread.currentThread().isInterrupted) {
                    missingThumbIds.add(track.id)
                }
                null
            } else {
                missingThumbIds.remove(track.id)
                thumbnailCache.put(track.id, thumb)
                thumb
            }
        } catch (_: Throwable) {
            null
        } finally {
            thumbDecodeSemaphore.release()
        }
    }

    private fun cleanFileName(name: String): String {
        val base = name.substringBeforeLast('.')
        val stripped = LocalTrack.cleanTrackTitle(base)
            .replace(BRACKET_ID_SUFFIX_REGEX, "")
            .replace('_', ' ')
            .trim()
        return LocalTrack.cleanTrackTitle(stripped)
    }

    // ── ПОИСК И ЧИСТКА ДУБЛИКАТОВ ──────────────────────────────────────────

    data class DuplicateTrackItem(
        val track: LocalTrack,
        val fileSizeBytes: Long,
        val formatLabel: String,
        val bitrateKbps: Int,
        val folderLabel: String,
        val qualityScore: Int,
        val isRecommendedKeep: Boolean,
    )

    data class DuplicateGroup(
        val key: String,
        val title: String,
        val artist: String,
        val reason: String,
        val items: List<DuplicateTrackItem>,
    ) {
        val reclaimableBytes: Long
            get() = items.filterNot { it.isRecommendedKeep }.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }
    }

    data class DeleteTracksResult(
        val deletedIds: List<String>,
        val pendingMediaStoreIds: List<String>,
        val pendingMediaStoreUris: List<Uri>,
        val failedCount: Int,
    )

    fun hiddenTrackIds(): Set<String> = synchronized(foldersLock) {
        prefs.getStringSet(KEY_HIDDEN_TRACK_IDS, emptySet())?.toSet() ?: emptySet()
    }

    fun hiddenTracksCount(): Int = hiddenTrackIds().size

    fun hideTracks(trackIds: Collection<String>): Int {
        val clean = trackIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (clean.isEmpty()) return 0
        val addedCount: Int
        synchronized(foldersLock) {
            val current = (prefs.getStringSet(KEY_HIDDEN_TRACK_IDS, emptySet()) ?: emptySet()).toMutableSet()
            val before = current.size
            current.addAll(clean)
            addedCount = (current.size - before).coerceAtLeast(0)
            prefs.edit().putStringSet(KEY_HIDDEN_TRACK_IDS, HashSet(current)).commit()
        }
        removeTracksFromMemory(clean)
        return addedCount.coerceAtLeast(clean.size)
    }

    fun unhideAllTracks(): Int {
        val prevCount: Int
        synchronized(foldersLock) {
            val current = prefs.getStringSet(KEY_HIDDEN_TRACK_IDS, emptySet()) ?: emptySet()
            prevCount = current.size
            if (prevCount > 0) {
                prefs.edit().remove(KEY_HIDDEN_TRACK_IDS).commit()
            }
        }
        return prevCount
    }

    fun removeTracksFromMemory(trackIds: Collection<String>): List<LocalTrack> {
        val removeSet = trackIds.toSet()
        if (removeSet.isEmpty()) return tracks
        return synchronized(scanLock) {
            val updated = tracks.filterNot { it.id in removeSet }
            if (updated.size != tracks.size) {
                rebuildIndexes(updated)
                saveCachedSnapshot(updated)
            }
            updated
        }
    }

    fun findDuplicateGroups(source: List<LocalTrack> = tracks): List<DuplicateGroup> {
        val localOnly = source.filter { t ->
            val scheme = t.contentUri.scheme.orEmpty().lowercase()
            scheme == "content" || scheme == "file"
        }
        if (localOnly.size < 2) return emptyList()

        val genericArtists = setOf(
            "", "неизвестный артист", "неизвестный исполнитель",
            "unknown", "unknown artist", "various artists", "локальный файл", "va",
        )
        val versionTokens = listOf(
            "instrumental" to "instrumental",
            "инструментал" to "instrumental",
            "karaoke" to "karaoke",
            "караоке" to "karaoke",
            "minus" to "instrumental",
            "минус" to "instrumental",
            "acoustic" to "acoustic",
            "акустик" to "acoustic",
            "unplugged" to "acoustic",
            "remix" to "remix",
            "ремикс" to "remix",
            "rmx" to "remix",
            "bootleg" to "remix",
            "mashup" to "remix",
            "slowed" to "slowed",
            "sped up" to "spedup",
            "nightcore" to "nightcore",
            "live" to "live",
            "лайв" to "live",
            "концерт" to "live",
            "cover" to "cover",
            "кавер" to "cover",
            "demo" to "demo",
            "демо" to "demo",
            "extended" to "extended",
            "radio edit" to "radio",
            "orchestral" to "orchestral",
            "piano" to "piano",
            "8d" to "8d",
        )
        val versionPatterns = versionTokens.map { (needle, tag) ->
            Regex("""(?<![\p{L}\p{N}])${Regex.escape(needle)}(?![\p{L}\p{N}])""") to tag
        }
        val copySuffixRegex = Regex("""(?i)(\s*[\(\[]\s*\d{1,2}\s*[\)\]]|\s*[-_ ]?(copy|копия)\s*\d*)+$""")
        val nonAlnumRegex = Regex("""[^\p{L}\p{N}]+""")

        fun extractVersionTag(rawTitle: String, rawName: String): String {
            val low = normalizeYo("$rawTitle $rawName".lowercase())
            val found = sortedSetOf<String>()
            for ((pattern, tag) in versionPatterns) {
                if (pattern.containsMatchIn(low)) {
                    found += tag
                }
            }
            return found.joinToString("+")
        }

        fun normalizeDupText(raw: String): String {
            var s = normalizeYo(raw.lowercase().trim())
            s = s.replace(BRACKET_ID_SUFFIX_REGEX, "")
            s = s.replace(copySuffixRegex, "")
            s = s.replace(nonAlnumRegex, " ").trim()
            return s
        }

        data class Prepared(
            val track: LocalTrack,
            val normArtist: String,
            val normTitle: String,
            val versionTag: String,
            val hasRealArtist: Boolean,
        )

        val prepared = localOnly.mapNotNull { t ->
            val rawTitle = t.title.ifBlank { cleanFileName(t.displayName) }
            val normTitle = normalizeDupText(rawTitle)
            if (normTitle.length < 2) return@mapNotNull null
            val normArtist = normalizeDupText(t.artist)
            val hasRealArtist = normArtist.length >= 2 && normArtist !in genericArtists
            val version = extractVersionTag(rawTitle, t.displayName)
            Prepared(t, normArtist, normTitle, version, hasRealArtist)
        }

        val rawClusters = ArrayList<Pair<String, List<LocalTrack>>>()
        val assignedIds = HashSet<String>()

        fun splitByDuration(list: List<Prepared>, maxDiffMs: Long): List<List<Prepared>> {
            if (list.size < 2) return emptyList()
            val sorted = list.sortedBy { it.track.durationMs }
            val buckets = ArrayList<MutableList<Prepared>>()
            for (item in sorted) {
                val dur = item.track.durationMs
                val target = buckets.firstOrNull { bucket ->
                    val ref = bucket.firstOrNull { it.track.durationMs > 0L }?.track?.durationMs ?: 0L
                    dur <= 0L || ref <= 0L || kotlin.math.abs(dur - ref) <= maxDiffMs
                }
                if (target != null) {
                    target += item
                } else {
                    buckets += mutableListOf(item)
                }
            }
            return buckets.filter { it.size >= 2 }
        }

        // 1) Совпадение по артисту + названию + версии (±15 сек)
        val byArtistTitle = prepared
            .filter { it.hasRealArtist }
            .groupBy { "${it.normArtist}::${it.normTitle}::${it.versionTag}" }
        for ((_, bucket) in byArtistTitle) {
            if (bucket.size < 2) continue
            for (sub in splitByDuration(bucket, maxDiffMs = 15_000L)) {
                val list = sub.map { it.track }
                list.forEach { assignedIds += it.id }
                rawClusters += "Одинаковый артист и название" to list
            }
        }

        // 2) Совпадение по названию + длительности (±3 сек), если у копии пустой тег артиста
        val byTitle = prepared.groupBy { "${it.normTitle}::${it.versionTag}" }
        for ((_, bucket) in byTitle) {
            if (bucket.size < 2) continue
            val hasUnassignedUnknownArtist = bucket.any { !it.hasRealArtist && it.track.id !in assignedIds }
            if (!hasUnassignedUnknownArtist) continue
            val candidates = bucket.filter { it.track.id !in assignedIds && it.track.durationMs > 0L }
            for (sub in splitByDuration(candidates, maxDiffMs = 3_000L)) {
                if (sub.none { !it.hasRealArtist }) continue
                val list = sub.map { it.track }
                list.forEach { assignedIds += it.id }
                rawClusters += "Одинаковое название и длина" to list
            }
        }

        if (rawClusters.isEmpty()) return emptyList()

        val groups = ArrayList<DuplicateGroup>(rawClusters.size)
        for ((idx, pair) in rawClusters.withIndex()) {
            val (reason, cluster) = pair
            val enriched = cluster.map { track ->
                val meta = queryFileMetaForDuplicate(track)
                val ext = meta.fileName.substringAfterLast('.', "").lowercase()
                val format = when (ext) {
                    "flac", "wav", "alac", "m4a", "opus", "aac", "ogg", "mp3", "wma" -> ext.uppercase()
                    else -> "AUDIO"
                }
                val bitrate = if (meta.sizeBytes > 0L && track.durationMs >= 5_000L) {
                    ((meta.sizeBytes * 8L) / track.durationMs).toInt().coerceIn(16, 5000)
                } else {
                    0
                }
                val formatBonus = when (format) {
                    "FLAC", "ALAC", "WAV" -> 400
                    "M4A", "OPUS", "AAC" -> 180
                    "MP3", "OGG" -> 120
                    else -> 60
                }
                val bitrateBonus = bitrate.coerceAtMost(1411) / 2
                val normArtist = normalizeYo(track.artist.trim().lowercase())
                val tagBonus =
                    (if (normArtist.length >= 2 && normArtist !in genericArtists) 40 else 0) +
                    (if (track.album.isNotBlank()) 25 else 0) +
                    (if (track.genre.isNotBlank()) 15 else 0) +
                    (if (track.albumId > 0L) 20 else 0)
                val baseName = meta.fileName.substringBeforeLast('.')
                val cleanNameBonus = if (!copySuffixRegex.containsMatchIn(baseName)) 30 else 0
                val score = formatBonus + bitrateBonus + tagBonus + cleanNameBonus
                DuplicateTrackItem(
                    track = track,
                    fileSizeBytes = meta.sizeBytes,
                    formatLabel = format,
                    bitrateKbps = bitrate,
                    folderLabel = meta.folderLabel,
                    qualityScore = score,
                    isRecommendedKeep = false,
                )
            }.sortedWith(
                compareByDescending<DuplicateTrackItem> { it.qualityScore }
                    .thenByDescending { it.fileSizeBytes }
                    .thenBy { it.track.displayName.length }
            ).mapIndexed { i, item ->
                item.copy(isRecommendedKeep = i == 0)
            }

            val best = enriched.first().track
            groups += DuplicateGroup(
                key = "dup_${idx}_${best.id}",
                title = best.title.ifBlank { cleanFileName(best.displayName) },
                artist = best.artist.ifBlank { "Неизвестный исполнитель" },
                reason = reason,
                items = enriched,
            )
        }

        return groups.sortedWith(
            compareByDescending<DuplicateGroup> { it.reclaimableBytes }
                .thenByDescending { it.items.size }
                .thenBy { it.artist.lowercase() }
        )
    }

    private data class DupFileMeta(
        val fileName: String,
        val sizeBytes: Long,
        val folderLabel: String,
    )

    private fun queryFileMetaForDuplicate(track: LocalTrack): DupFileMeta {
        val uri = track.contentUri
        var fileName = track.displayName
        var sizeBytes = 0L
        var folderLabel = ""

        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path.orEmpty()
            if (path.isNotBlank()) {
                val f = File(path)
                if (fileName.isBlank()) fileName = f.name
                sizeBytes = runCatching { if (f.exists()) f.length() else 0L }.getOrDefault(0L)
                folderLabel = f.parentFile?.name.orEmpty()
            }
            return DupFileMeta(fileName, sizeBytes, folderLabel.ifBlank { "Память" })
        }

        val isMediaStore = uri.authority == MediaStore.AUTHORITY || uri.toString().startsWith("content://media/")
        if (isMediaStore) {
            val cols = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, MediaStore.MediaColumns.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, MediaStore.MediaColumns.DATA)
            }
            runCatching {
                context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (nIdx >= 0 && fileName.isBlank()) fileName = c.getString(nIdx).orEmpty()
                        if (sIdx >= 0 && !c.isNull(sIdx)) sizeBytes = c.getLong(sIdx).coerceAtLeast(0L)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val rIdx = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                            if (rIdx >= 0) folderLabel = c.getString(rIdx).orEmpty().trimEnd('/')
                        } else {
                            @Suppress("DEPRECATION")
                            val dIdx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                            if (dIdx >= 0) {
                                val p = c.getString(dIdx).orEmpty()
                                if (p.isNotBlank()) folderLabel = File(p).parentFile?.name.orEmpty()
                            }
                        }
                    }
                }
            }
        } else {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null,
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (nIdx >= 0 && fileName.isBlank()) fileName = c.getString(nIdx).orEmpty()
                        if (sIdx >= 0 && !c.isNull(sIdx)) sizeBytes = c.getLong(sIdx).coerceAtLeast(0L)
                    }
                }
            }
            val decodedDoc = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull().orEmpty()
            if (decodedDoc.contains(':')) {
                val rel = decodedDoc.substringAfter(':').substringBeforeLast('/', "")
                if (rel.isNotBlank()) folderLabel = rel
            }
        }

        return DupFileMeta(
            fileName = fileName,
            sizeBytes = sizeBytes,
            folderLabel = folderLabel.ifBlank { if (isMediaStore) "MediaStore" else "Папка SAF" },
        )
    }

    fun deleteTrackFiles(targets: List<LocalTrack>): DeleteTracksResult {
        if (targets.isEmpty()) return DeleteTracksResult(emptyList(), emptyList(), emptyList(), 0)
        val deletedIds = ArrayList<String>()
        val pendingIds = ArrayList<String>()
        val pendingUris = ArrayList<Uri>()
        var failed = 0

        for (track in targets) {
            val uri = track.contentUri
            val isMediaStore = uri.authority == MediaStore.AUTHORITY || uri.toString().startsWith("content://media/")
            when {
                uri.scheme.equals("file", ignoreCase = true) -> {
                    val ok = runCatching {
                        val p = uri.path
                        !p.isNullOrBlank() && File(p).let { !it.exists() || it.delete() }
                    }.getOrDefault(false)
                    if (ok) deletedIds += track.id else failed++
                }
                isMediaStore && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    pendingIds += track.id
                    pendingUris += uri
                }
                isMediaStore -> {
                    val rows = runCatching { context.contentResolver.delete(uri, null, null) }.getOrDefault(0)
                    if (rows > 0) deletedIds += track.id else failed++
                }
                else -> {
                    val ok = runCatching {
                        DocumentsContract.deleteDocument(context.contentResolver, uri)
                    }.getOrElse {
                        runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
                    }
                    if (ok) deletedIds += track.id else failed++
                }
            }
        }

        if (deletedIds.isNotEmpty()) {
            removeTracksFromMemory(deletedIds)
        }
        return DeleteTracksResult(deletedIds, pendingIds, pendingUris, failed)
    }
}