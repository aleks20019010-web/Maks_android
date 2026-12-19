package com.maks.music.core.memory

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Environment
import com.maks.music.core.TimeBucket
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

class MusicMemoryDb(private val context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    null,
    DB_VERSION,
) {
    private val appContext = context.applicationContext
    private val writeLock = Any()
    private val backupLock = Any()

    init {
        migrateExternalDbToInternalIfNeeded(appContext)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        runCatching { db.enableWriteAheadLogging() }
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                time_bucket TEXT NOT NULL,
                event_type TEXT NOT NULL,
                track_id TEXT NOT NULL,
                artist TEXT NOT NULL,
                title TEXT NOT NULL,
                duration_sec INTEGER NOT NULL DEFAULT 0,
                extra TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_events_ts ON events(ts)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_events_artist ON events(artist)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS artist_stats (
                artist_key TEXT PRIMARY KEY,
                artist_display TEXT NOT NULL,
                weight REAL NOT NULL DEFAULT 0.0,
                plays INTEGER NOT NULL DEFAULT 0,
                finishes INTEGER NOT NULL DEFAULT 0,
                skips INTEGER NOT NULL DEFAULT 0,
                likes INTEGER NOT NULL DEFAULT 0,
                dislikes INTEGER NOT NULL DEFAULT 0,
                last_ts INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS blacklist_tracks (
                track_id TEXT PRIMARY KEY,
                artist TEXT NOT NULL,
                title TEXT NOT NULL,
                ts INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS blacklist_artists (
                artist_key TEXT PRIMARY KEY,
                artist_display TEXT NOT NULL,
                ts INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS liked_tracks (
                track_key TEXT PRIMARY KEY,
                track_id TEXT NOT NULL,
                artist TEXT NOT NULL,
                title TEXT NOT NULL,
                ts INTEGER NOT NULL
            )
            """.trimIndent()
        )

        createPlaylistsTables(db)
        createTrackMetadataOverridesTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS liked_tracks (
                    track_key TEXT PRIMARY KEY,
                    track_id TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    title TEXT NOT NULL,
                    ts INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
        if (oldVersion < 3) {
            createPlaylistsTables(db)
        }
        if (oldVersion < 4) {
            createTrackMetadataOverridesTable(db)
        }
    }

    private fun createPlaylistsTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlists (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlist_tracks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                playlist_id INTEGER NOT NULL,
                position INTEGER NOT NULL,
                track_id TEXT NOT NULL,
                artist TEXT NOT NULL,
                title TEXT NOT NULL,
                album TEXT NOT NULL DEFAULT '',
                duration_ms INTEGER NOT NULL DEFAULT 0,
                added_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_playlist_tracks_pid ON playlist_tracks(playlist_id, position)")
    }

    private fun createTrackMetadataOverridesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS track_metadata_overrides (
                track_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT NOT NULL DEFAULT '',
                genre TEXT NOT NULL DEFAULT '',
                custom_cover_path TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    data class LikedSeedEntry(
        val artist: String,
        val title: String,
        val trackId: String,
        val ts: Long,
        val source: String,
    )

    fun loadBundledLikedEntries(): List<LikedSeedEntry> {
        return runCatching {
            val raw = context.assets.open(ASSETS_LIKED_TRACKS_PATH)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            val arr = JSONArray(raw)
            val list = ArrayList<LikedSeedEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val artist = obj.optString("artist").trim()
                val title = obj.optString("title").trim()
                val trackId = obj.optString("track_id").trim()
                val ts = obj.optLong("ts", 0L)
                val source = obj.optString("source").trim()
                if (title.isNotEmpty()) {
                    list += LikedSeedEntry(
                        artist = artist,
                        title = title,
                        trackId = trackId,
                        ts = ts,
                        source = source,
                    )
                }
            }
            list
        }.getOrDefault(emptyList())
    }

    fun seedInitialLikesIfNeeded() {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_INITIAL_LIKES_SEEDED_V2, false)) return
        val bundled = loadBundledLikedEntries()
        val now = System.currentTimeMillis()

        val seededOk = synchronized(writeLock) {
            if (prefs.getBoolean(KEY_INITIAL_LIKES_SEEDED_V2, false)) return
            runCatching {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    val seedBaseTs = 1_000L
                    for ((artist, title) in INITIAL_SEED_LIKES) {
                        val key = trackKey(artist, title)
                        if (key.isBlank()) continue
                        val cv = ContentValues().apply {
                            put("track_key", key)
                            put("track_id", "seed_$key")
                            put("artist", artist)
                            put("title", title)
                            put("ts", seedBaseTs)
                        }
                        db.insertWithOnConflict("liked_tracks", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                    for (item in bundled) {
                        val key = likeKey(item.trackId, item.artist, item.title)
                        if (key.isBlank()) continue
                        val storedId = if (item.trackId.isNotBlank()) "ya_${item.trackId}" else "asset_$key"
                        val itemTs = when {
                            item.ts <= 0L -> seedBaseTs
                            item.ts >= now -> now - 86_400_000L
                            else -> item.ts
                        }
                        val cv = ContentValues().apply {
                            put("track_key", key)
                            put("track_id", storedId)
                            put("artist", item.artist)
                            put("title", item.title)
                            put("ts", itemTs)
                        }
                        db.insertWithOnConflict("liked_tracks", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                    db.setTransactionSuccessful()
                    true
                } finally {
                    if (db.inTransaction()) {
                        runCatching { db.endTransaction() }
                    }
                }
            }.getOrDefault(false)
        }
        if (seededOk) {
            prefs.edit().putBoolean(KEY_INITIAL_LIKES_SEEDED_V2, true).apply()
            writeExternalBackupSnapshot()
        }
    }

    fun recordPlay(trackId: String, artist: String, title: String) {
        val now = System.currentTimeMillis()
        synchronized(writeLock) {
            insertEventLocked(now, "play_start", trackId, artist, title, 0, "")
            updateArtistLocked(artist, deltaWeight = +0.15, playInc = 1, ts = now)
        }
    }

    fun recordFinish(trackId: String, artist: String, title: String, durationSec: Int) {
        val now = System.currentTimeMillis()
        synchronized(writeLock) {
            insertEventLocked(now, "play_finish", trackId, artist, title, durationSec, "")
            updateArtistLocked(artist, deltaWeight = +0.55, finishInc = 1, ts = now)
        }
    }

    fun recordSkip(trackId: String, artist: String, title: String, secPlayed: Int, durationSec: Int = 0) {
        val now = System.currentTimeMillis()
        val ratio = if (durationSec > 0) (secPlayed.toFloat() / durationSec.toFloat()).coerceIn(0f, 1f) else 0f
        // Градация скипа как в Яндекс Музыке / Spotify:
        // < 10 сек (или < 12%) — жёсткий реджект (-0.85)
        // < 30 сек (или < 35%) — обычный скип (-0.50)
        // > 55% трека прослушано — мягкий переход, почти нейтрально (-0.12)
        val delta = when {
            secPlayed < 10 || (durationSec > 0 && ratio < 0.12f) -> -0.85
            secPlayed < 30 || (durationSec > 0 && ratio < 0.35f) -> -0.50
            durationSec > 0 && ratio >= 0.55f -> -0.12
            else -> -0.32
        }
        val extraRatio = if (durationSec > 0) "%.2f".format(java.util.Locale.US, ratio) else ""
        synchronized(writeLock) {
            insertEventLocked(now, "skip", trackId, artist, title, secPlayed, extraRatio)
            updateArtistLocked(artist, deltaWeight = delta, skipInc = 1, ts = now)
        }
    }

    fun addLike(trackId: String, artist: String, title: String) {
        val cleanArtist = artist.trim()
        val cleanTitle = title.trim()
        val cleanId = trackId.trim()
        val now = System.currentTimeMillis()
        var wroteLike = false
        synchronized(writeLock) {
            insertEventLocked(now, "like", cleanId, cleanArtist, cleanTitle, 0, "")
            updateArtistLocked(cleanArtist, deltaWeight = +1.50, likeInc = 1, ts = now)
            val key = likeKey(cleanId, cleanArtist, cleanTitle)
            if (key.isNotBlank()) {
                runCatching {
                    val db = writableDatabase
                    val swapped = trackKey(cleanTitle, cleanArtist)
                    if (swapped.isNotBlank() && swapped != key) {
                        db.delete("liked_tracks", "track_key = ?", arrayOf(swapped))
                    }
                    if (cleanId.isNotBlank()) {
                        val altId = if (cleanId.startsWith("ya_")) cleanId.removePrefix("ya_") else "ya_$cleanId"
                        db.delete(
                            "liked_tracks",
                            "(track_id = ? OR track_id = ?) AND track_key != ?",
                            arrayOf(cleanId, altId, key),
                        )
                    }
                    val cv = ContentValues().apply {
                        put("track_key", key)
                        put("track_id", cleanId.ifBlank { "local_$key" })
                        put("artist", cleanArtist)
                        put("title", cleanTitle.ifBlank { key.substringAfter("::", key) })
                        put("ts", now)
                    }
                    db.insertWithOnConflict("liked_tracks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                    if (cleanId.isNotBlank()) {
                        val altId = if (cleanId.startsWith("ya_")) cleanId.removePrefix("ya_") else "ya_$cleanId"
                        db.delete(
                            "blacklist_tracks",
                            "track_id = ? OR track_id = ?",
                            arrayOf(cleanId, altId),
                        )
                    }
                    wroteLike = true
                }
            }
        }
        if (wroteLike) {
            writeExternalBackupSnapshot()
        }
    }

    fun addLikesBatch(items: List<Triple<String, String, String>>): Int {
        if (items.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val added = synchronized(writeLock) {
            runCatching {
                val db = writableDatabase
                var count = 0
                db.beginTransaction()
                try {
                    for ((trackId, artist, title) in items) {
                        val key = trackKey(artist, title)
                        if (key.isBlank()) continue
                        val cv = ContentValues().apply {
                            put("track_key", key)
                            put("track_id", trackId)
                            put("artist", artist)
                            put("title", title)
                            put("ts", now)
                        }
                        val rowId = db.insertWithOnConflict("liked_tracks", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                        if (rowId != -1L) count++
                    }
                    db.setTransactionSuccessful()
                    count
                } finally {
                    if (db.inTransaction()) {
                        runCatching { db.endTransaction() }
                    }
                }
            }.getOrDefault(0)
        }
        if (added > 0) {
            writeExternalBackupSnapshot()
        }
        return added
    }

    private fun deleteLikeLocked(artist: String, title: String, trackId: String): Boolean {
        val cleanArtist = artist.trim()
        val cleanTitle = title.trim()
        val cleanId = trackId.trim()
        val candidateKeys = buildSet {
            likeKey(cleanId, cleanArtist, cleanTitle).takeIf { it.isNotBlank() }?.let { add(it) }
            trackKey(cleanArtist, cleanTitle).takeIf { it.isNotBlank() }?.let { add(it) }
            trackKey(cleanTitle, cleanArtist).takeIf { it.isNotBlank() }?.let { add(it) }
        }
        if (candidateKeys.isEmpty() && cleanId.isEmpty()) return false
        runCatching {
            val db = writableDatabase
            for (k in candidateKeys) {
                db.delete("liked_tracks", "track_key = ?", arrayOf(k))
            }
            if (cleanId.isNotEmpty()) {
                val altId = if (cleanId.startsWith("ya_")) cleanId.removePrefix("ya_") else "ya_$cleanId"
                db.delete("liked_tracks", "track_id = ? OR track_id = ?", arrayOf(cleanId, altId))
            }
        }
        return true
    }

    fun removeLike(artist: String, title: String, trackId: String = "") {
        val attempted = synchronized(writeLock) {
            deleteLikeLocked(artist, title, trackId)
        }
        if (attempted) {
            writeExternalBackupSnapshot()
        }
    }

    fun isLiked(artist: String, title: String, trackId: String = ""): Boolean {
        val cleanId = trackId.trim()
        val key = likeKey(cleanId, artist, title)
        if (key.isBlank() && cleanId.isBlank()) return false
        return runCatching {
            if (key.isNotBlank()) {
                val hitByKey = readableDatabase.rawQuery(
                    "SELECT 1 FROM liked_tracks WHERE track_key = ? LIMIT 1",
                    arrayOf(key),
                ).use { it.moveToFirst() }
                if (hitByKey) return@runCatching true
            }
            if (cleanId.isNotBlank()) {
                val altId = if (cleanId.startsWith("ya_")) cleanId.removePrefix("ya_") else "ya_$cleanId"
                readableDatabase.rawQuery(
                    "SELECT 1 FROM liked_tracks WHERE track_id = ? OR track_id = ? LIMIT 1",
                    arrayOf(cleanId, altId),
                ).use { it.moveToFirst() }
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun isInitialLikesSeeded(): Boolean =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_INITIAL_LIKES_SEEDED_V2, false)

    fun getLikedEntries(): List<LikedSeedEntry> {
        val list = ArrayList<LikedSeedEntry>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT track_key, track_id, artist, title, ts FROM liked_tracks ORDER BY ts DESC, rowid DESC",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val rawKey = c.getString(0).orEmpty()
                    val trackId = c.getString(1).orEmpty().trim()
                    var artist = c.getString(2).orEmpty().trim()
                    var title = c.getString(3).orEmpty().trim()
                    val ts = c.getLong(4)
                    if (title.isBlank() && rawKey.isNotBlank()) {
                        val parts = rawKey.split("::", limit = 2)
                        if (artist.isBlank()) artist = parts.getOrElse(0) { "" }.trim()
                        title = parts.getOrElse(1) { rawKey }.trim()
                    }
                    if (title.isNotBlank()) {
                        list += LikedSeedEntry(
                            artist = artist,
                            title = title,
                            trackId = trackId,
                            ts = ts,
                            source = if (trackId.startsWith("ya_")) "yandex" else "db",
                        )
                    }
                }
            }
        }
        return list
    }

    fun getLikedTrackIds(): Set<String> {
        val result = mutableSetOf<String>()
        runCatching {
            readableDatabase.rawQuery("SELECT track_id FROM liked_tracks", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    if (!id.isNullOrBlank()) result += id
                }
            }
        }
        return result
    }

    fun getLikedTrackKeys(): Set<String> {
        val result = mutableSetOf<String>()
        runCatching {
            readableDatabase.rawQuery("SELECT track_key FROM liked_tracks", null).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0)
                    if (!key.isNullOrBlank()) {
                        result += key
                        val normalized = normalizeKeyString(key)
                        if (normalized.isNotBlank()) result += normalized
                    }
                }
            }
        }
        return result
    }

    fun blacklistTrack(trackId: String, artist: String, title: String) {
        val now = System.currentTimeMillis()
        synchronized(writeLock) {
            insertEventLocked(now, "dislike_track", trackId, artist, title, 0, "")
            updateArtistLocked(artist, deltaWeight = -2.0, dislikeInc = 1, ts = now)
            runCatching {
                val cv = ContentValues().apply {
                    put("track_id", trackId)
                    put("artist", artist)
                    put("title", title)
                    put("ts", now)
                }
                writableDatabase.insertWithOnConflict("blacklist_tracks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            deleteLikeLocked(artist, title, trackId)
        }
        writeExternalBackupSnapshot()
    }

    fun blacklistArtist(artist: String) {
        val clean = artist.trim()
        if (clean.isEmpty()) return
        val key = clean.lowercase()
        val now = System.currentTimeMillis()
        synchronized(writeLock) {
            insertEventLocked(now, "dislike_artist", "", clean, "", 0, "")
            runCatching {
                val cv = ContentValues().apply {
                    put("artist_key", key)
                    put("artist_display", clean)
                    put("ts", now)
                }
                writableDatabase.insertWithOnConflict("blacklist_artists", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
        writeExternalBackupSnapshot()
    }

    fun unblacklistTrack(trackId: String) {
        if (trackId.isBlank()) return
        synchronized(writeLock) {
            runCatching {
                writableDatabase.delete("blacklist_tracks", "track_id = ?", arrayOf(trackId))
            }
        }
        writeExternalBackupSnapshot()
    }

    fun unblacklistArtist(artistKey: String) {
        val cleanKey = artistKey.trim().lowercase()
        if (cleanKey.isBlank()) return
        synchronized(writeLock) {
            runCatching {
                writableDatabase.delete("blacklist_artists", "artist_key = ?", arrayOf(cleanKey))
            }
        }
        writeExternalBackupSnapshot()
    }

    fun getBlacklistedTrackIds(): Set<String> {
        val set = mutableSetOf<String>()
        runCatching {
            readableDatabase.rawQuery("SELECT track_id FROM blacklist_tracks", null).use { c ->
                while (c.moveToNext()) {
                    set += c.getString(0)
                }
            }
        }
        return set
    }

    fun getBlacklistedArtists(): Set<String> {
        val set = mutableSetOf<String>()
        runCatching {
            readableDatabase.rawQuery("SELECT artist_key FROM blacklist_artists", null).use { c ->
                while (c.moveToNext()) {
                    set += c.getString(0)
                }
            }
        }
        return set
    }

    fun getBlacklistedEntries(): List<BlacklistedEntry> {
        val list = mutableListOf<BlacklistedEntry>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT artist_key, artist_display, ts FROM blacklist_artists ORDER BY ts DESC",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0).orEmpty()
                    val display = c.getString(1).orEmpty().ifBlank { key }
                    list += BlacklistedEntry(
                        id = key,
                        artist = display,
                        title = "",
                        isArtist = true,
                        ts = c.getLong(2),
                    )
                }
            }
            readableDatabase.rawQuery(
                "SELECT track_id, artist, title, ts FROM blacklist_tracks ORDER BY ts DESC",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    list += BlacklistedEntry(
                        id = c.getString(0).orEmpty(),
                        artist = c.getString(1).orEmpty(),
                        title = c.getString(2).orEmpty(),
                        isArtist = false,
                        ts = c.getLong(3),
                    )
                }
            }
        }
        return list
    }

    fun getArtistWeights(): Map<String, Double> {
        val map = mutableMapOf<String, Double>()
        runCatching {
            readableDatabase.rawQuery("SELECT artist_key, weight FROM artist_stats", null).use { c ->
                while (c.moveToNext()) {
                    map[c.getString(0)] = c.getDouble(1)
                }
            }
        }
        return map
    }

    fun getHabitScores(bucket: String = TimeBucket.current(), lookbackDays: Int = 21): Map<String, Double> {
        val since = System.currentTimeMillis() - lookbackDays * 86_400_000L
        val scores = mutableMapOf<String, Double>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT artist, event_type, COUNT(*)
                FROM events
                WHERE ts >= ? AND time_bucket = ? AND artist != ''
                GROUP BY artist, event_type
                """.trimIndent(),
                arrayOf(since.toString(), bucket),
            ).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0).trim().lowercase()
                    val type = c.getString(1)
                    val cnt = c.getInt(2)
                    val delta = when (type) {
                        "like" -> cnt * 2.0
                        "play_finish" -> cnt * 1.0
                        "play_start" -> cnt * 0.4
                        "skip" -> cnt * -0.8
                        "dislike_track" -> cnt * -2.5
                        else -> 0.0
                    }
                    scores[key] = (scores[key] ?: 0.0) + delta
                }
            }
        }
        return scores
    }

    fun getTrackPlayStats(): Map<String, Pair<Int, Long>> {
        val map = mutableMapOf<String, Pair<Int, Long>>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT track_id, artist, title,
                       SUM(CASE WHEN event_type = 'play_start' THEN 1 ELSE 0 END),
                       COUNT(*),
                       MAX(ts)
                FROM events
                WHERE event_type IN ('play_start', 'play_finish')
                GROUP BY track_id, artist, title
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val tid = c.getString(0).orEmpty()
                    val artist = c.getString(1).orEmpty()
                    val title = c.getString(2).orEmpty()
                    val starts = c.getInt(3)
                    val totalEvents = c.getInt(4)
                    val plays = if (starts > 0) starts else totalEvents
                    val maxTs = c.getLong(5)
                    if (tid.isNotEmpty()) {
                        val prev = map[tid]
                        map[tid] = if (prev == null) {
                            plays to maxTs
                        } else {
                            (prev.first + plays) to maxOf(prev.second, maxTs)
                        }
                    }
                    val tKey = trackKey(artist, title)
                    if (tKey.isNotEmpty()) {
                        val prevKey = map[tKey]
                        map[tKey] = if (prevKey == null) {
                            plays to maxTs
                        } else {
                            maxOf(prevKey.first, plays) to maxOf(prevKey.second, maxTs)
                        }
                    }
                }
            }
        }
        return map
    }

    fun getTopArtists(limit: Int = 5): List<ArtistSummary> {
        val list = mutableListOf<ArtistSummary>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT artist_display, weight, plays, likes, skips
                FROM artist_stats
                ORDER BY weight DESC, plays DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(limit.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    list += ArtistSummary(
                        artist = c.getString(0),
                        weight = c.getDouble(1),
                        plays = c.getInt(2),
                        likes = c.getInt(3),
                        skips = c.getInt(4),
                    )
                }
            }
        }
        return list
    }

    data class HistoryEvent(
        val type: String,
        val trackId: String,
        val artist: String,
        val title: String,
        val timestampMs: Long,
        val timeBucket: String,
        val durationSec: Int,
        val extra: String,
    )

    data class ArtistStatRecord(
        val artistKey: String,
        val artistDisplay: String,
        val weight: Double,
        val plays: Int,
        val finishes: Int,
        val skips: Int,
        val likes: Int,
        val dislikes: Int,
        val lastTs: Long,
    )

    fun getEventsSince(sinceMs: Long, limit: Int = 1_500): List<HistoryEvent> {
        val result = ArrayList<HistoryEvent>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT event_type, track_id, artist, title, ts, time_bucket, duration_sec, extra
                FROM events
                WHERE ts >= ?
                ORDER BY ts ASC
                LIMIT ?
                """.trimIndent(),
                arrayOf(sinceMs.toString(), limit.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    result += HistoryEvent(
                        type = c.getString(0).orEmpty(),
                        trackId = c.getString(1).orEmpty(),
                        artist = c.getString(2).orEmpty(),
                        title = c.getString(3).orEmpty(),
                        timestampMs = c.getLong(4),
                        timeBucket = c.getString(5).orEmpty(),
                        durationSec = c.getInt(6),
                        extra = c.getString(7).orEmpty(),
                    )
                }
            }
        }
        return result
    }

    fun getArtistStatsMap(): Map<String, ArtistStatRecord> {
        val map = HashMap<String, ArtistStatRecord>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT artist_key, artist_display, weight, plays, finishes, skips, likes, dislikes, last_ts
                FROM artist_stats
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0).orEmpty()
                    if (key.isNotEmpty()) {
                        map[key] = ArtistStatRecord(
                            artistKey = key,
                            artistDisplay = c.getString(1).orEmpty(),
                            weight = c.getDouble(2),
                            plays = c.getInt(3),
                            finishes = c.getInt(4),
                            skips = c.getInt(5),
                            likes = c.getInt(6),
                            dislikes = c.getInt(7),
                            lastTs = c.getLong(8),
                        )
                    }
                }
            }
        }
        return map
    }

    fun exportPreferencesJson(): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put("exportedAtMs", System.currentTimeMillis())

        val likesArr = JSONArray()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT track_key, track_id, artist, title, ts FROM liked_tracks ORDER BY ts DESC",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    likesArr.put(
                        JSONObject().apply {
                            put("trackKey", c.getString(0))
                            put("trackId", c.getString(1))
                            put("artist", c.getString(2))
                            put("title", c.getString(3))
                            put("ts", c.getLong(4))
                        }
                    )
                }
            }
        }
        root.put("likedTracks", likesArr)

        val blTracksArr = JSONArray()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT track_id, artist, title, ts FROM blacklist_tracks ORDER BY ts DESC",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    blTracksArr.put(
                        JSONObject().apply {
                            put("trackId", c.getString(0))
                            put("artist", c.getString(1))
                            put("title", c.getString(2))
                            put("ts", c.getLong(3))
                        }
                    )
                }
            }
        }
        root.put("blacklistedTracks", blTracksArr)

        val blArtistsArr = JSONArray()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT artist_key, artist_display, ts FROM blacklist_artists ORDER BY ts DESC",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    blArtistsArr.put(
                        JSONObject().apply {
                            put("artistKey", c.getString(0))
                            put("artistDisplay", c.getString(1))
                            put("ts", c.getLong(2))
                        }
                    )
                }
            }
        }
        root.put("blacklistedArtists", blArtistsArr)

        val statsArr = JSONArray()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT artist_key, artist_display, weight, plays, finishes, skips, likes, dislikes, last_ts
                FROM artist_stats
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    statsArr.put(
                        JSONObject().apply {
                            put("artistKey", c.getString(0))
                            put("artistDisplay", c.getString(1))
                            put("weight", c.getDouble(2))
                            put("plays", c.getInt(3))
                            put("finishes", c.getInt(4))
                            put("skips", c.getInt(5))
                            put("likes", c.getInt(6))
                            put("dislikes", c.getInt(7))
                            put("lastTs", c.getLong(8))
                        }
                    )
                }
            }
        }
        root.put("artistStats", statsArr)

        val playlistsArr = JSONArray()
        for (pl in getPlaylists()) {
            val tracksArr = JSONArray()
            for (pt in getPlaylistTracks(pl.id)) {
                tracksArr.put(
                    JSONObject().apply {
                        put("trackId", pt.trackId)
                        put("artist", pt.artist)
                        put("title", pt.title)
                        put("album", pt.album)
                        put("durationMs", pt.durationMs)
                    }
                )
            }
            playlistsArr.put(
                JSONObject().apply {
                    put("name", pl.name)
                    put("createdAt", pl.createdAt)
                    put("updatedAt", pl.updatedAt)
                    put("tracks", tracksArr)
                }
            )
        }
        root.put("playlists", playlistsArr)

        return root.toString(2)
    }

    fun importPreferencesJson(rawJson: String): ImportResult {
        val root = JSONObject(rawJson)
        val now = System.currentTimeMillis()
        var importedLikes = 0
        var importedBlTracks = 0
        var importedBlArtists = 0
        var importedStats = 0

        synchronized(writeLock) {
            runCatching {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    root.optJSONArray("likedTracks")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val artist = obj.optString("artist")
                            val title = obj.optString("title")
                            val key = obj.optString("trackKey").ifBlank { trackKey(artist, title) }
                            if (key.isBlank()) continue
                            val cv = ContentValues().apply {
                                put("track_key", key)
                                put("track_id", obj.optString("trackId").ifBlank { "imp_$key" })
                                put("artist", artist)
                                put("title", title)
                                put("ts", obj.optLong("ts", now))
                            }
                            db.insertWithOnConflict("liked_tracks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                            importedLikes++
                        }
                    }

                    root.optJSONArray("blacklistedTracks")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val id = obj.optString("trackId")
                            if (id.isBlank()) continue
                            val cv = ContentValues().apply {
                                put("track_id", id)
                                put("artist", obj.optString("artist"))
                                put("title", obj.optString("title"))
                                put("ts", obj.optLong("ts", now))
                            }
                            db.insertWithOnConflict("blacklist_tracks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                            importedBlTracks++
                        }
                    }

                    root.optJSONArray("blacklistedArtists")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val display = obj.optString("artistDisplay").trim()
                            val key = obj.optString("artistKey").trim().lowercase().ifBlank { display.lowercase() }
                            if (key.isBlank()) continue
                            val cv = ContentValues().apply {
                                put("artist_key", key)
                                put("artist_display", display.ifBlank { key })
                                put("ts", obj.optLong("ts", now))
                            }
                            db.insertWithOnConflict("blacklist_artists", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                            importedBlArtists++
                        }
                    }

                    root.optJSONArray("artistStats")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val display = obj.optString("artistDisplay").trim()
                            val key = obj.optString("artistKey").trim().lowercase().ifBlank { display.lowercase() }
                            if (key.isBlank()) continue
                            val cv = ContentValues().apply {
                                put("artist_key", key)
                                put("artist_display", display.ifBlank { key })
                                put("weight", obj.optDouble("weight", 0.0))
                                put("plays", obj.optInt("plays", 0))
                                put("finishes", obj.optInt("finishes", 0))
                                put("skips", obj.optInt("skips", 0))
                                put("likes", obj.optInt("likes", 0))
                                put("dislikes", obj.optInt("dislikes", 0))
                                put("last_ts", obj.optLong("lastTs", now))
                            }
                            db.insertWithOnConflict("artist_stats", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                            importedStats++
                        }
                    }

                    root.optJSONArray("playlists")?.let { arr ->
                        val existingNames = HashSet<String>()
                        db.rawQuery("SELECT name FROM playlists", null).use { c ->
                            while (c.moveToNext()) {
                                existingNames.add(c.getString(0).orEmpty().trim().lowercase())
                            }
                        }
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val name = obj.optString("name").trim()
                            if (name.isEmpty() || !existingNames.add(name.lowercase())) continue
                            val createdAt = obj.optLong("createdAt", now).takeIf { it > 0L } ?: now
                            val updatedAt = obj.optLong("updatedAt", now).takeIf { it > 0L } ?: now
                            val pCv = ContentValues().apply {
                                put("name", name)
                                put("created_at", createdAt)
                                put("updated_at", updatedAt)
                            }
                            val pid = db.insert("playlists", null, pCv)
                            if (pid > 0L) {
                                val tracksArr = obj.optJSONArray("tracks")
                                if (tracksArr != null) {
                                    for (pos in 0 until tracksArr.length()) {
                                        val tObj = tracksArr.optJSONObject(pos) ?: continue
                                        val tId = tObj.optString("trackId").trim()
                                        val tArtist = tObj.optString("artist").trim()
                                        val tTitle = tObj.optString("title").trim()
                                        if (tId.isBlank() && tTitle.isBlank()) continue
                                        val tCv = ContentValues().apply {
                                            put("playlist_id", pid)
                                            put("position", pos)
                                            put("track_id", tId)
                                            put("artist", tArtist)
                                            put("title", tTitle)
                                            put("album", tObj.optString("album").trim())
                                            put("duration_ms", tObj.optLong("durationMs", 0L).coerceAtLeast(0L))
                                            put("added_at", now)
                                        }
                                        db.insert("playlist_tracks", null, tCv)
                                    }
                                }
                            }
                        }
                    }

                    db.setTransactionSuccessful()
                } finally {
                    if (db.inTransaction()) {
                        runCatching { db.endTransaction() }
                    }
                }
            }
        }
        writeExternalBackupSnapshot()

        return ImportResult(
            likedAdded = importedLikes,
            dislikedTracksAdded = importedBlTracks,
            dislikedArtistsAdded = importedBlArtists,
            statsAdded = importedStats,
        )
    }

    private fun writeExternalBackupSnapshot() {
        synchronized(backupLock) {
            runCatching {
                val payload = exportPreferencesJson()
                val appBackupDir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
                appBackupDir.mkdirs()
                val appTarget = File(appBackupDir, BACKUP_JSON_NAME)
                val appTmp = File(appBackupDir, "$BACKUP_JSON_NAME.tmp")
                appTmp.writeText(payload, Charsets.UTF_8)
                if (!appTmp.renameTo(appTarget)) {
                    appTmp.copyTo(appTarget, overwrite = true)
                    appTmp.delete()
                }

                // Лучшая попытка сохранить копию в Music/Maks только если папка доступна на запись
                val pubDir = externalDirOrNull()
                if (pubDir != null && (pubDir.exists() || pubDir.mkdirs()) && pubDir.canWrite()) {
                    runCatching {
                        val pubTarget = File(pubDir, BACKUP_JSON_NAME)
                        val pubTmp = File(pubDir, "$BACKUP_JSON_NAME.tmp")
                        pubTmp.writeText(payload, Charsets.UTF_8)
                        if (!pubTmp.renameTo(pubTarget)) {
                            pubTmp.copyTo(pubTarget, overwrite = true)
                            pubTmp.delete()
                        }
                    }
                }
            }
        }
    }

    private fun insertEventLocked(
        ts: Long,
        type: String,
        trackId: String,
        artist: String,
        title: String,
        durationSec: Int,
        extra: String,
    ) {
        runCatching {
            val hour = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.HOUR_OF_DAY)
            val cv = ContentValues().apply {
                put("ts", ts)
                put("time_bucket", TimeBucket.bucketForHour(hour))
                put("event_type", type)
                put("track_id", trackId)
                put("artist", artist)
                put("title", title)
                put("duration_sec", durationSec)
                put("extra", extra)
            }
            writableDatabase.insert("events", null, cv)
        }
    }

    private fun updateArtistLocked(
        artist: String,
        deltaWeight: Double,
        playInc: Int = 0,
        finishInc: Int = 0,
        skipInc: Int = 0,
        likeInc: Int = 0,
        dislikeInc: Int = 0,
        ts: Long,
    ) {
        val clean = artist.trim()
        if (clean.isEmpty()) return
        val key = clean.lowercase()
        runCatching {
            val db = writableDatabase

            db.beginTransaction()
            try {
                var curWeight = 0.0
                var curPlays = 0
                var curFinishes = 0
                var curSkips = 0
                var curLikes = 0
                var curDislikes = 0
                var exists = false

                db.rawQuery(
                    "SELECT weight, plays, finishes, skips, likes, dislikes FROM artist_stats WHERE artist_key = ?",
                    arrayOf(key),
                ).use { c ->
                    if (c.moveToFirst()) {
                        exists = true
                        curWeight = c.getDouble(0)
                        curPlays = c.getInt(1)
                        curFinishes = c.getInt(2)
                        curSkips = c.getInt(3)
                        curLikes = c.getInt(4)
                        curDislikes = c.getInt(5)
                    }
                }

                val nextWeight = (curWeight + deltaWeight).coerceIn(-15.0, 30.0)
                val cv = ContentValues().apply {
                    put("artist_key", key)
                    put("artist_display", clean)
                    put("weight", nextWeight)
                    put("plays", curPlays + playInc)
                    put("finishes", curFinishes + finishInc)
                    put("skips", curSkips + skipInc)
                    put("likes", curLikes + likeInc)
                    put("dislikes", curDislikes + dislikeInc)
                    put("last_ts", ts)
                }
                if (exists) {
                    db.update("artist_stats", cv, "artist_key = ?", arrayOf(key))
                } else {
                    db.insert("artist_stats", null, cv)
                }
                db.setTransactionSuccessful()
            } finally {
                if (db.inTransaction()) {
                    runCatching { db.endTransaction() }
                }
            }
        }
    }

    // ─────────────────────────── Пользовательские плейлисты ───────────────────────────

    data class PlaylistTrackSeed(
        val trackId: String,
        val artist: String,
        val title: String,
        val album: String = "",
        val durationMs: Long = 0L,
    )

    data class UserPlaylist(
        val id: Long,
        val name: String,
        val trackCount: Int,
        val totalDurationMs: Long,
        val createdAt: Long,
        val updatedAt: Long,
    )

    data class PlaylistTrackEntry(
        val entryId: Long,
        val playlistId: Long,
        val position: Int,
        val trackId: String,
        val artist: String,
        val title: String,
        val album: String,
        val durationMs: Long,
    )

    data class GenreStatItem(
        val genreKey: String,
        val label: String,
        val sharePercent: Int,
    )

    data class ListeningStatsSnapshot(
        val totalPlays: Int = 0,
        val totalFinishes: Int = 0,
        val totalSkips: Int = 0,
        val totalLikes: Int = 0,
        val totalListeningMinutes: Int = 0,
        val recentTracks7d: Int = 0,
        val peakTimeBucket: String = "",
        val timeBucketCounts: Map<String, Int> = emptyMap(),
        val topArtists: List<ArtistSummary> = emptyList(),
        val topGenres: List<GenreStatItem> = emptyList(),
    )

    fun getPlaylists(): List<UserPlaylist> {
        val list = ArrayList<UserPlaylist>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT p.id, p.name, p.created_at, p.updated_at,
                       COUNT(pt.id) AS cnt,
                       COALESCE(SUM(pt.duration_ms), 0) AS total_dur
                FROM playlists p
                LEFT JOIN playlist_tracks pt ON pt.playlist_id = p.id
                GROUP BY p.id
                ORDER BY p.updated_at DESC, p.id DESC
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    list += UserPlaylist(
                        id = c.getLong(0),
                        name = c.getString(1).orEmpty(),
                        createdAt = c.getLong(2),
                        updatedAt = c.getLong(3),
                        trackCount = c.getInt(4),
                        totalDurationMs = c.getLong(5),
                    )
                }
            }
        }
        return list
    }

    fun getPlaylistTracks(playlistId: Long): List<PlaylistTrackEntry> {
        val list = ArrayList<PlaylistTrackEntry>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT id, playlist_id, position, track_id, artist, title, album, duration_ms
                FROM playlist_tracks
                WHERE playlist_id = ?
                ORDER BY position ASC, id ASC
                """.trimIndent(),
                arrayOf(playlistId.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    list += PlaylistTrackEntry(
                        entryId = c.getLong(0),
                        playlistId = c.getLong(1),
                        position = c.getInt(2),
                        trackId = c.getString(3).orEmpty(),
                        artist = c.getString(4).orEmpty(),
                        title = c.getString(5).orEmpty(),
                        album = c.getString(6).orEmpty(),
                        durationMs = c.getLong(7),
                    )
                }
            }
        }
        return list
    }

    fun getAllPlaylistTracksMap(): Map<Long, List<PlaylistTrackEntry>> {
        val map = LinkedHashMap<Long, MutableList<PlaylistTrackEntry>>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT id, playlist_id, position, track_id, artist, title, album, duration_ms
                FROM playlist_tracks
                ORDER BY playlist_id ASC, position ASC, id ASC
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getLong(1)
                    map.getOrPut(pid) { ArrayList() } += PlaylistTrackEntry(
                        entryId = c.getLong(0),
                        playlistId = pid,
                        position = c.getInt(2),
                        trackId = c.getString(3).orEmpty(),
                        artist = c.getString(4).orEmpty(),
                        title = c.getString(5).orEmpty(),
                        album = c.getString(6).orEmpty(),
                        durationMs = c.getLong(7),
                    )
                }
            }
        }
        return map
    }

    fun createPlaylist(name: String, initialTracks: List<PlaylistTrackSeed> = emptyList()): Long {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return -1L
        val now = System.currentTimeMillis()
        val createdId = synchronized(writeLock) {
            runCatching {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    val cv = ContentValues().apply {
                        put("name", cleanName)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    val pid = db.insert("playlists", null, cv)
                    if (pid > 0L && initialTracks.isNotEmpty()) {
                        insertPlaylistTracksLocked(db, pid, initialTracks, now)
                    }
                    db.setTransactionSuccessful()
                    pid
                } finally {
                    if (db.inTransaction()) runCatching { db.endTransaction() }
                }
            }.getOrDefault(-1L)
        }
        if (createdId > 0L) writeExternalBackupSnapshot()
        return createdId
    }

    fun renamePlaylist(playlistId: Long, newName: String): Boolean {
        val cleanName = newName.trim()
        if (playlistId <= 0L || cleanName.isEmpty()) return false
        val now = System.currentTimeMillis()
        val updated = synchronized(writeLock) {
            runCatching {
                val cv = ContentValues().apply {
                    put("name", cleanName)
                    put("updated_at", now)
                }
                writableDatabase.update("playlists", cv, "id = ?", arrayOf(playlistId.toString())) > 0
            }.getOrDefault(false)
        }
        if (updated) writeExternalBackupSnapshot()
        return updated
    }

    fun deletePlaylist(playlistId: Long): Boolean {
        if (playlistId <= 0L) return false
        val deleted = synchronized(writeLock) {
            runCatching {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    db.delete("playlist_tracks", "playlist_id = ?", arrayOf(playlistId.toString()))
                    val rows = db.delete("playlists", "id = ?", arrayOf(playlistId.toString()))
                    db.setTransactionSuccessful()
                    rows > 0
                } finally {
                    if (db.inTransaction()) runCatching { db.endTransaction() }
                }
            }.getOrDefault(false)
        }
        if (deleted) writeExternalBackupSnapshot()
        return deleted
    }

    fun addTracksToPlaylist(playlistId: Long, items: List<PlaylistTrackSeed>): Int {
        if (playlistId <= 0L || items.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val added = synchronized(writeLock) {
            runCatching {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    val count = insertPlaylistTracksLocked(db, playlistId, items, now)
                    if (count > 0) {
                        val cv = ContentValues().apply { put("updated_at", now) }
                        db.update("playlists", cv, "id = ?", arrayOf(playlistId.toString()))
                    }
                    db.setTransactionSuccessful()
                    count
                } finally {
                    if (db.inTransaction()) runCatching { db.endTransaction() }
                }
            }.getOrDefault(0)
        }
        if (added > 0) writeExternalBackupSnapshot()
        return added
    }

    private fun insertPlaylistTracksLocked(
        db: SQLiteDatabase,
        playlistId: Long,
        items: List<PlaylistTrackSeed>,
        now: Long,
    ): Int {
        val existingIds = HashSet<String>()
        val existingKeys = HashSet<String>()
        var nextPos = 0
        db.rawQuery(
            "SELECT position, track_id, artist, title FROM playlist_tracks WHERE playlist_id = ?",
            arrayOf(playlistId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                nextPos = maxOf(nextPos, c.getInt(0) + 1)
                val tid = c.getString(1).orEmpty().trim()
                if (tid.isNotEmpty()) existingIds += tid
                val k = trackKey(c.getString(2).orEmpty(), c.getString(3).orEmpty())
                if (k.isNotEmpty()) existingKeys += k
            }
        }

        var added = 0
        for (item in items) {
            val cleanId = item.trackId.trim()
            val cleanArtist = item.artist.trim()
            val cleanTitle = item.title.trim()
            val k = trackKey(cleanArtist, cleanTitle)
            if (cleanId.isNotEmpty() && !existingIds.add(cleanId)) continue
            if (k.isNotEmpty() && !existingKeys.add(k)) continue
            val cv = ContentValues().apply {
                put("playlist_id", playlistId)
                put("position", nextPos++)
                put("track_id", cleanId)
                put("artist", cleanArtist)
                put("title", cleanTitle.ifBlank { "Без названия" })
                put("album", item.album.trim())
                put("duration_ms", item.durationMs.coerceAtLeast(0L))
                put("added_at", now)
            }
            if (db.insert("playlist_tracks", null, cv) != -1L) {
                added++
            }
        }
        return added
    }

    fun removeTrackFromPlaylist(playlistId: Long, entryId: Long): Boolean {
        if (playlistId <= 0L || entryId <= 0L) return false
        val now = System.currentTimeMillis()
        val removed = synchronized(writeLock) {
            runCatching {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    val rows = db.delete(
                        "playlist_tracks",
                        "playlist_id = ? AND id = ?",
                        arrayOf(playlistId.toString(), entryId.toString()),
                    )
                    if (rows > 0) {
                        reindexPlaylistPositionsLocked(db, playlistId)
                        val cv = ContentValues().apply { put("updated_at", now) }
                        db.update("playlists", cv, "id = ?", arrayOf(playlistId.toString()))
                    }
                    db.setTransactionSuccessful()
                    rows > 0
                } finally {
                    if (db.inTransaction()) runCatching { db.endTransaction() }
                }
            }.getOrDefault(false)
        }
        if (removed) writeExternalBackupSnapshot()
        return removed
    }

    fun moveTrackInPlaylist(playlistId: Long, fromIndex: Int, toIndex: Int): Boolean {
        if (playlistId <= 0L || fromIndex == toIndex) return false
        val now = System.currentTimeMillis()
        val moved = synchronized(writeLock) {
            runCatching {
                val db = writableDatabase
                db.beginTransaction()
                try {
                    val entryIds = ArrayList<Long>()
                    db.rawQuery(
                        "SELECT id FROM playlist_tracks WHERE playlist_id = ? ORDER BY position ASC, id ASC",
                        arrayOf(playlistId.toString()),
                    ).use { c ->
                        while (c.moveToNext()) entryIds += c.getLong(0)
                    }
                    if (fromIndex !in entryIds.indices || toIndex !in entryIds.indices) {
                        db.setTransactionSuccessful()
                        return@runCatching false
                    }
                    val item = entryIds.removeAt(fromIndex)
                    entryIds.add(toIndex, item)
                    for ((pos, id) in entryIds.withIndex()) {
                        val cv = ContentValues().apply { put("position", pos) }
                        db.update("playlist_tracks", cv, "id = ?", arrayOf(id.toString()))
                    }
                    val pCv = ContentValues().apply { put("updated_at", now) }
                    db.update("playlists", pCv, "id = ?", arrayOf(playlistId.toString()))
                    db.setTransactionSuccessful()
                    true
                } finally {
                    if (db.inTransaction()) runCatching { db.endTransaction() }
                }
            }.getOrDefault(false)
        }
        if (moved) writeExternalBackupSnapshot()
        return moved
    }

    private fun reindexPlaylistPositionsLocked(db: SQLiteDatabase, playlistId: Long) {
        val ids = ArrayList<Long>()
        db.rawQuery(
            "SELECT id FROM playlist_tracks WHERE playlist_id = ? ORDER BY position ASC, id ASC",
            arrayOf(playlistId.toString()),
        ).use { c ->
            while (c.moveToNext()) ids += c.getLong(0)
        }
        for ((idx, id) in ids.withIndex()) {
            val cv = ContentValues().apply { put("position", idx) }
            db.update("playlist_tracks", cv, "id = ?", arrayOf(id.toString()))
        }
    }

    // ─────────────────────────── Статистика и карта вкуса ───────────────────────────

    fun getListeningStatsSnapshot(
        topGenres: List<GenreStatItem> = emptyList(),
        totalLikesOverride: Int? = null,
    ): ListeningStatsSnapshot {
        var totalPlays = 0
        var totalFinishes = 0
        var totalSkips = 0
        var totalSeconds = 0L
        var recentTracks7d = 0
        val bucketCounts = linkedMapOf(
            "morning" to 0,
            "day" to 0,
            "evening" to 0,
            "night" to 0,
        )
        val since7d = System.currentTimeMillis() - 7L * 86_400_000L

        runCatching {
            val db = readableDatabase
            db.rawQuery(
                """
                SELECT event_type, time_bucket, COUNT(*), COALESCE(SUM(duration_sec), 0)
                FROM events
                WHERE event_type IN ('play_start', 'play_finish', 'skip')
                GROUP BY event_type, time_bucket
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val type = c.getString(0).orEmpty()
                    val bucket = c.getString(1).orEmpty().lowercase()
                    val cnt = c.getInt(2)
                    val secSum = c.getLong(3).coerceAtLeast(0L)
                    when (type) {
                        "play_start" -> {
                            totalPlays += cnt
                            if (bucket in bucketCounts) {
                                bucketCounts[bucket] = (bucketCounts[bucket] ?: 0) + cnt
                            }
                        }
                        "play_finish" -> {
                            totalFinishes += cnt
                            totalSeconds += secSum
                        }
                        "skip" -> {
                            totalSkips += cnt
                            totalSeconds += secSum
                        }
                    }
                }
            }
            db.rawQuery(
                "SELECT COUNT(*) FROM events WHERE event_type = 'play_start' AND ts >= ?",
                arrayOf(since7d.toString()),
            ).use { c ->
                if (c.moveToFirst()) recentTracks7d = c.getInt(0)
            }
        }

        val totalLikes = totalLikesOverride ?: runCatching {
            readableDatabase.rawQuery("SELECT COUNT(*) FROM liked_tracks", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        }.getOrDefault(0)

        val peakBucket = bucketCounts.maxByOrNull { it.value }
            ?.takeIf { it.value > 0 }
            ?.key
            .orEmpty()

        return ListeningStatsSnapshot(
            totalPlays = totalPlays,
            totalFinishes = totalFinishes,
            totalSkips = totalSkips,
            totalLikes = totalLikes,
            totalListeningMinutes = (totalSeconds / 60L).toInt(),
            recentTracks7d = recentTracks7d,
            peakTimeBucket = peakBucket,
            timeBucketCounts = bucketCounts,
            topArtists = getTopArtists(limit = 6),
            topGenres = topGenres,
        )
    }

    data class RecentPlayEntry(
        val id: Long,
        val trackId: String,
        val artist: String,
        val title: String,
        val ts: Long,
        val timeBucket: String,
        val eventType: String,
    )

    data class TrackPlayMetric(
        val plays: Int = 0,
        val finishes: Int = 0,
        val skips: Int = 0,
        val lastPlayedAt: Long = 0L,
        val bucketCounts: Map<String, Int> = emptyMap(),
    )

    fun getRecentPlayHistory(limit: Int = 80): List<RecentPlayEntry> {
        val result = ArrayList<RecentPlayEntry>()
        val safeLimit = limit.coerceIn(1, 200)
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT id, track_id, artist, title, ts, time_bucket, event_type
                FROM events
                WHERE event_type IN ('play_start', 'play_finish')
                ORDER BY ts DESC, id DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf((safeLimit * 2).toString()),
            ).use { c ->
                var lastKey = ""
                while (c.moveToNext() && result.size < safeLimit) {
                    val artist = c.getString(2).orEmpty()
                    val title = c.getString(3).orEmpty()
                    if (title.isBlank() && artist.isBlank()) continue
                    val key = likeKey(c.getString(1).orEmpty(), artist, title)
                    if (key.isNotEmpty() && key == lastKey) continue
                    lastKey = key
                    result += RecentPlayEntry(
                        id = c.getLong(0),
                        trackId = c.getString(1).orEmpty(),
                        artist = artist,
                        title = title,
                        ts = c.getLong(4),
                        timeBucket = c.getString(5).orEmpty(),
                        eventType = c.getString(6).orEmpty(),
                    )
                }
            }
        }
        return result
    }

    fun clearPlayHistory(): Int {
        return synchronized(writeLock) {
            runCatching {
                writableDatabase.delete(
                    "events",
                    "event_type IN ('play_start', 'play_finish', 'skip')",
                    null,
                )
            }.getOrDefault(0)
        }
    }

    fun getTrackPlayMetrics(): Map<String, TrackPlayMetric> {
        data class MutableMetric(
            var plays: Int = 0,
            var finishes: Int = 0,
            var skips: Int = 0,
            var lastPlayedAt: Long = 0L,
            val buckets: MutableMap<String, Int> = HashMap(),
        )

        val raw = HashMap<String, MutableMetric>()
        runCatching {
            readableDatabase.rawQuery(
                """
                SELECT track_id, artist, title, event_type, time_bucket, ts
                FROM events
                WHERE event_type IN ('play_start', 'play_finish', 'skip')
                ORDER BY ts DESC
                LIMIT 5000
                """.trimIndent(),
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val trackId = c.getString(0).orEmpty()
                    val artist = c.getString(1).orEmpty()
                    val title = c.getString(2).orEmpty()
                    val key = likeKey(trackId, artist, title)
                    if (key.isEmpty()) continue
                    val type = c.getString(3).orEmpty()
                    val bucket = c.getString(4).orEmpty().lowercase()
                    val ts = c.getLong(5)
                    val m = raw.getOrPut(key) { MutableMetric() }
                    if (ts > m.lastPlayedAt) m.lastPlayedAt = ts
                    when (type) {
                        "play_start" -> {
                            m.plays += 1
                            if (bucket.isNotEmpty()) {
                                m.buckets[bucket] = (m.buckets[bucket] ?: 0) + 1
                            }
                        }
                        "play_finish" -> m.finishes += 1
                        "skip" -> m.skips += 1
                    }
                }
            }
        }
        return raw.mapValues { (_, m) ->
            TrackPlayMetric(
                plays = m.plays,
                finishes = m.finishes,
                skips = m.skips,
                lastPlayedAt = m.lastPlayedAt,
                bucketCounts = m.buckets,
            )
        }
    }

    data class BlacklistedEntry(
        val id: String,
        val artist: String,
        val title: String,
        val isArtist: Boolean,
        val ts: Long = 0L,
    )

    data class ArtistSummary(
        val artist: String,
        val weight: Double,
        val plays: Int,
        val likes: Int,
        val skips: Int,
    )

    data class TrackMetadataOverride(
        val trackId: String,
        val title: String,
        val artist: String,
        val album: String,
        val genre: String,
        val customCoverPath: String,
        val updatedAt: Long,
    )

    fun upsertTrackMetadataOverride(
        trackId: String,
        title: String,
        artist: String,
        album: String,
        genre: String,
        customCoverPath: String,
    ) = synchronized(writeLock) {
        if (trackId.isBlank()) return@synchronized
        val values = ContentValues().apply {
            put("track_id", trackId)
            put("title", title.trim())
            put("artist", artist.trim())
            put("album", album.trim())
            put("genre", genre.trim())
            put("custom_cover_path", customCoverPath.trim())
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            "track_metadata_overrides",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun deleteTrackMetadataOverride(trackId: String) = synchronized(writeLock) {
        if (trackId.isBlank()) return@synchronized
        writableDatabase.delete("track_metadata_overrides", "track_id = ?", arrayOf(trackId))
    }

    fun getAllTrackMetadataOverrides(): Map<String, TrackMetadataOverride> {
        val out = LinkedHashMap<String, TrackMetadataOverride>()
        readableDatabase.rawQuery(
            "SELECT track_id, title, artist, album, genre, custom_cover_path, updated_at FROM track_metadata_overrides",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0).orEmpty()
                if (id.isNotBlank()) {
                    out[id] = TrackMetadataOverride(
                        trackId = id,
                        title = c.getString(1).orEmpty(),
                        artist = c.getString(2).orEmpty(),
                        album = c.getString(3).orEmpty(),
                        genre = c.getString(4).orEmpty(),
                        customCoverPath = c.getString(5).orEmpty(),
                        updatedAt = c.getLong(6),
                    )
                }
            }
        }
        return out
    }

    data class ImportResult(
        val likedAdded: Int,
        val dislikedTracksAdded: Int,
        val dislikedArtistsAdded: Int = 0,
        val statsAdded: Int = 0,
    )

    companion object {
        const val DB_NAME = "maks_memory.db"
        const val DB_VERSION = 4
        private const val PREFS_NAME = "maks_memory_prefs"
        private const val KEY_INITIAL_LIKES_SEEDED_V2 = "initial_likes_seeded_v2"
        private const val BACKUP_JSON_NAME = "maks_memory_backup.json"
        private const val ASSETS_LIKED_TRACKS_PATH = "config/liked_tracks.json"

        private val INITIAL_SEED_LIKES = listOf(
            "Король и Шут" to "Кукла колдуна",
            "Король и Шут" to "Лесник",
            "Сектор Газа" to "Лирика",
            "Сектор Газа" to "Пора домой",
            "Кино" to "Группа крови",
            "Кино" to "Звезда по имени Солнце",
            "ДДТ" to "Осень",
            "ДДТ" to "Что такое осень",
            "Ария" to "Штиль",
            "Ария" to "Беспечный ангел",
            "Наутилус Помпилиус" to "Крылья",
            "Сплин" to "Выхода нет",
            "Би-2" to "Полковнику никто не пишет",
            "Linkin Park" to "Numb",
            "Linkin Park" to "In the End",
            "System of a Down" to "Chop Suey!",
            "Rammstein" to "Du hast",
            "The Prodigy" to "Smack My Bitch Up",
        )

        private fun fastNormalizeKeyPart(raw: String, allowColon: Boolean = false): String {
            if (raw.isEmpty()) return ""
            val sb = StringBuilder(raw.length)
            var lastWasSpace = true
            for (i in 0 until raw.length) {
                val ch = raw[i].lowercaseChar().let { if (it == 'ё') 'е' else it }
                val isValid = (ch in 'a'..'z') ||
                    (ch in 'а'..'я') ||
                    (ch in '0'..'9') ||
                    (allowColon && ch == ':')
                if (isValid) {
                    sb.append(ch)
                    lastWasSpace = false
                } else if (!lastWasSpace) {
                    sb.append(' ')
                    lastWasSpace = true
                }
            }
            if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
                sb.setLength(sb.length - 1)
            }
            return sb.toString()
        }

        private fun normalizeKeyString(raw: String): String =
            fastNormalizeKeyPart(raw, allowColon = true)

        fun trackKey(artist: String, title: String): String {
            val t = fastNormalizeKeyPart(title, allowColon = false)
            if (t.isEmpty()) return ""
            val a = fastNormalizeKeyPart(artist, allowColon = false)
            return "$a::$t"
        }

        fun likeKey(trackId: String, artist: String, title: String): String {
            val primary = trackKey(artist, title)
            if (primary.isNotBlank()) return primary
            val rawTitle = title.trim().lowercase()
            val rawArtist = artist.trim().lowercase()
            if (rawTitle.isNotEmpty()) return "$rawArtist::$rawTitle"
            val cleanId = trackId.trim()
            return if (cleanId.isNotEmpty()) "id::$cleanId" else ""
        }

        private fun externalDirOrNull(): File? = runCatching {
            val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
            File(base, "Maks")
        }.getOrNull()

        /**
         * Живая SQLite БД всегда хранится в приватной внутренней памяти приложения
         * (безопасно для Android 11-15 Scoped Storage / FUSE и WAL-блокировок).
         * Если ранее БД создавалась в Music/Maks/maks_memory.db — однократно копируем её внутрь.
         */
        private fun migrateExternalDbToInternalIfNeeded(context: Context) {
            runCatching {
                val internalFile = context.getDatabasePath(DB_NAME)
                if (internalFile.exists() && internalFile.length() > 0L) return
                val externalDir = externalDirOrNull() ?: return
                val legacyExternal = File(externalDir, DB_NAME)
                if (!legacyExternal.exists() || !legacyExternal.canRead() || legacyExternal.length() <= 0L) return

                internalFile.parentFile?.mkdirs()
                legacyExternal.copyTo(internalFile, overwrite = false)
                File("${legacyExternal.path}-wal").takeIf { it.exists() && it.canRead() }?.copyTo(
                    File("${internalFile.path}-wal"),
                    overwrite = false,
                )
                File("${legacyExternal.path}-shm").takeIf { it.exists() && it.canRead() }?.copyTo(
                    File("${internalFile.path}-shm"),
                    overwrite = false,
                )
            }
        }
    }
}