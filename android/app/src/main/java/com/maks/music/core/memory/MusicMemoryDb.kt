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

    data class ImportResult(
        val likedAdded: Int,
        val dislikedTracksAdded: Int,
        val dislikedArtistsAdded: Int = 0,
        val statsAdded: Int = 0,
    )

    companion object {
        const val DB_NAME = "maks_memory.db"
        const val DB_VERSION = 2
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