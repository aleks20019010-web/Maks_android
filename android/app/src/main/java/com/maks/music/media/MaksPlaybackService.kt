package com.maks.music.media

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.maks.music.MainActivity
import com.maks.music.MaksApplication
import com.maks.music.R
import com.maks.music.core.memory.MusicMemoryDb

@OptIn(UnstableApi::class)
class MaksPlaybackService : MediaLibraryService() {

    private var mediaLibrarySession: MediaLibrarySession? = null
    private val stereoBalanceProcessor = StereoBalanceAudioProcessor()

    @Volatile
    private var lastAutoDispatchElapsedMs: Long = 0L

    private val libraryCallback = object : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_DISLIKE, Bundle.EMPTY))
                .add(SessionCommand(CMD_LIKE, Bundle.EMPTY))
                .build()

            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(Player.COMMAND_SET_MEDIA_ITEM)
                .add(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .build()

            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(playerCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val app = application as MaksApplication
            when (customCommand.customAction) {
                CMD_DISLIKE -> {
                    app.musicController.dislikeCurrent()
                }
                CMD_LIKE -> {
                    val liked = app.musicController.toggleLikeCurrent()
                    updateCustomLayout(liked)
                    notifyLikedChildrenChanged()
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            val mapped = mediaItems.map { item ->
                val voiceQuery = item.requestMetadata.searchQuery?.trim().orEmpty()
                when {
                    item.mediaId.startsWith(AA_PREFIX) -> item
                    voiceQuery.isNotEmpty() -> MediaItem.Builder()
                        .setMediaId("$AA_SEARCH${Uri.encode(voiceQuery)}")
                        .setMediaMetadata(item.mediaMetadata)
                        .build()
                    else -> item
                }
            }
            return Futures.immediateFuture(mapped)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = buildFolderItem(
                mediaId = NODE_ROOT,
                title = "MaxSound",
                subtitle = null,
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            )
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val app = application as MaksApplication
            val resolved = resolveSingleItem(app, mediaId)
            return if (resolved != null) {
                Futures.immediateFuture(LibraryResult.ofItem(resolved, null))
            } else {
                Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            }
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val app = application as MaksApplication
            val all = buildChildrenList(app, parentId)
            val slice = paginate(all, page, pageSize)
            return Futures.immediateFuture(LibraryResult.ofItemList(slice, params))
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            val app = application as MaksApplication
            val count = searchLocalTracks(app, query).size
            session.notifySearchResultChanged(browser, query, count, params)
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val app = application as MaksApplication
            val found = searchLocalTracks(app, query).map { track ->
                buildTrackItem("$AA_TRACK${track.id}", track)
            }
            val slice = paginate(found, page, pageSize)
            return Futures.immediateFuture(LibraryResult.ofItemList(slice, params))
        }
    }

    override fun onCreate() {
        super.onCreate()
        val app = application as MaksApplication

        // Явно подключаем Media3 MediaNotificationProvider, чтобы система (шторка, экран блокировки,
        // Android Auto и капсула / бар у камеры в HyperOS/MIUI/OneUI) гарантированно получала MediaStyle-уведомление.
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build()
        )

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ) = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(stereoBalanceProcessor))
                .build()
        }

        val exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        val sessionPlayer = object : ForwardingPlayer(exoPlayer) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .add(Player.COMMAND_SET_MEDIA_ITEM)
                    .add(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_SET_MEDIA_ITEM,
                    Player.COMMAND_CHANGE_MEDIA_ITEMS -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun hasNextMediaItem(): Boolean = true
            override fun hasPreviousMediaItem(): Boolean = true

            override fun setMediaItem(mediaItem: MediaItem) {
                if (maybeInterceptAutoMediaId(app, mediaItem.mediaId)) return
                super.setMediaItem(mediaItem)
            }

            override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) {
                if (maybeInterceptAutoMediaId(app, mediaItem.mediaId)) return
                super.setMediaItem(mediaItem, startPositionMs)
            }

            override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) {
                if (maybeInterceptAutoMediaId(app, mediaItem.mediaId)) return
                super.setMediaItem(mediaItem, resetPosition)
            }

            override fun setMediaItems(mediaItems: List<MediaItem>) {
                val firstId = mediaItems.firstOrNull()?.mediaId.orEmpty()
                if (maybeInterceptAutoMediaId(app, firstId)) return
                super.setMediaItems(mediaItems)
            }

            override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) {
                val firstId = mediaItems.firstOrNull()?.mediaId.orEmpty()
                if (maybeInterceptAutoMediaId(app, firstId)) return
                super.setMediaItems(mediaItems, resetPosition)
            }

            override fun setMediaItems(
                mediaItems: List<MediaItem>,
                startIndex: Int,
                startPositionMs: Long,
            ) {
                val chosen = mediaItems.getOrNull(startIndex) ?: mediaItems.firstOrNull()
                if (chosen != null && maybeInterceptAutoMediaId(app, chosen.mediaId)) return
                super.setMediaItems(mediaItems, startIndex, startPositionMs)
            }

            override fun prepare() {
                if (isRecentAutoDispatch() && exoPlayer.mediaItemCount == 0) return
                super.prepare()
            }

            override fun play() {
                if (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.mediaItemCount == 0) {
                    if (isRecentAutoDispatch()) return
                    app.musicController.runAfterSessionRestore {
                        app.musicController.resume()
                    }
                } else {
                    app.musicController.resume()
                }
            }

            override fun pause() {
                app.musicController.pause()
            }

            override fun seekToNext() {
                app.musicController.next(isUserSkip = true)
            }

            override fun seekToNextMediaItem() {
                app.musicController.next(isUserSkip = true)
            }

            override fun seekToPrevious() {
                app.musicController.prev()
            }

            override fun seekToPreviousMediaItem() {
                app.musicController.prev()
            }
        }

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        stereoBalanceProcessor.setBalance(app.musicController.uiState.value.stereoBalance)
        stereoBalanceProcessor.setReplayGainDb(app.musicController.effectiveReplayGainDb())
        stereoBalanceProcessor.onEnergySample = { energy ->
            app.musicController.onAudioEnergySample(energy)
        }
        stereoBalanceProcessor.onAudioBandsSample = { bands ->
            app.musicController.onAudioBandsSample(bands)
        }

        // ВАЖНО: сначала создаём и регистрируем MediaLibrarySession через addSession(session),
        // и только ПОСЛЕ этого привязываем ExoPlayer (который сразу может запустить play()).
        val session = MediaLibrarySession.Builder(this, sessionPlayer, libraryCallback)
            .setSessionActivity(sessionActivityIntent)
            .setCustomLayout(buildCustomButtons(isLiked = app.musicController.uiState.value.isCurrentLiked))
            .build()
        mediaLibrarySession = session
        addSession(session)

        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    runCatching { onUpdateNotification(session, /* startInForegroundRequired = */ true) }
                }
            }
        })

        app.musicController.onLikeStateChanged = { isLiked ->
            updateCustomLayout(isLiked)
            notifyLikedChildrenChanged()
        }
        app.musicController.onStereoBalanceChanged = { balance ->
            stereoBalanceProcessor.setBalance(balance)
        }
        app.musicController.onReplayGainChanged = { db ->
            stereoBalanceProcessor.setReplayGainDb(db)
        }
        app.musicController.bindPlayer(exoPlayer)
    }

    private fun isRecentAutoDispatch(): Boolean =
        SystemClock.elapsedRealtime() - lastAutoDispatchElapsedMs < 1_500L

    private fun maybeInterceptAutoMediaId(app: MaksApplication, mediaId: String): Boolean {
        if (!mediaId.startsWith(AA_PREFIX)) return false
        lastAutoDispatchElapsedMs = SystemClock.elapsedRealtime()
        dispatchAndroidAutoPlay(app, mediaId)
        return true
    }

    private fun dispatchAndroidAutoPlay(app: MaksApplication, mediaId: String) {
        val controller = app.musicController
        runCatching {
            when {
                mediaId.startsWith(AA_WAVE) -> {
                    val presetKey = mediaId.removePrefix(AA_WAVE)
                    val settings = WAVE_PRESETS.firstOrNull { it.key == presetKey }?.settings ?: WaveSettings()
                    controller.playWave(settings)
                }

                mediaId == AA_LIKED_ALL -> {
                    controller.playLocalLiked()
                }

                mediaId.startsWith(AA_LIKED_TRACK) -> {
                    val targetId = mediaId.removePrefix(AA_LIKED_TRACK)
                    val matched = resolveLikedTracks(app)
                    val idx = matched.indexOfFirst { it.id == targetId }
                    if (matched.isNotEmpty() && idx >= 0) {
                        controller.playFromLibrary(matched, idx, label = "Мне нравится")
                    } else {
                        controller.playLocalLiked()
                    }
                }

                mediaId.startsWith(AA_TRACK) -> {
                    val targetId = mediaId.removePrefix(AA_TRACK)
                    val pool = getLocalLibraryPool(app)
                    val idx = pool.indexOfFirst { it.id == targetId }
                    if (pool.isNotEmpty() && idx >= 0) {
                        controller.playFromLibrary(pool, idx, label = "Медиатека")
                    }
                }

                mediaId.startsWith(AA_ARTIST_PLAY) -> {
                    val artist = Uri.decode(mediaId.removePrefix(AA_ARTIST_PLAY))
                    if (artist.isNotBlank()) {
                        controller.playArtist(artist)
                    }
                }

                mediaId.startsWith(AA_ARTIST_TRACK) -> {
                    val rest = mediaId.removePrefix(AA_ARTIST_TRACK)
                    val sep = rest.indexOf("::")
                    if (sep > 0) {
                        val artist = Uri.decode(rest.substring(0, sep))
                        val trackId = rest.substring(sep + 2)
                        val artistTracks = getLocalLibraryPool(app)
                            .filter { it.artist.trim().equals(artist, ignoreCase = true) }
                        val idx = artistTracks.indexOfFirst { it.id == trackId }.coerceAtLeast(0)
                        if (artistTracks.isNotEmpty()) {
                            controller.playFromLibrary(artistTracks, idx, label = artist)
                        }
                    }
                }

                mediaId.startsWith(AA_QUEUE_ITEM) -> {
                    val rest = mediaId.removePrefix(AA_QUEUE_ITEM)
                    val sep = rest.indexOf("::")
                    val rawIdx = if (sep > 0) rest.substring(0, sep).toIntOrNull() ?: -1 else -1
                    val trackId = if (sep > 0) rest.substring(sep + 2) else ""
                    val q = controller.uiState.value.queue
                    val safeIdx = when {
                        rawIdx in q.indices && (trackId.isBlank() || q[rawIdx].id == trackId) -> rawIdx
                        trackId.isNotBlank() -> q.indexOfFirst { it.id == trackId }
                        else -> -1
                    }
                    if (safeIdx in q.indices) {
                        controller.playQueueIndex(safeIdx)
                    }
                }

                mediaId.startsWith(AA_SEARCH) -> {
                    val query = Uri.decode(mediaId.removePrefix(AA_SEARCH)).trim()
                    if (query.isBlank()) {
                        controller.playWave(WaveSettings())
                    } else {
                        app.router.handleCommand("включи $query", silentControls = true)
                    }
                }
            }
        }
    }

    private fun getLocalLibraryPool(app: MaksApplication): List<LocalTrack> {
        val current = app.libraryScanner.allTracks()
        if (current.isNotEmpty()) return current
        val fromUi = app.musicController.uiState.value.allTracks
        if (fromUi.isNotEmpty()) return fromUi
        return runCatching { app.libraryScanner.loadCachedSnapshot() }.getOrDefault(emptyList())
    }

    private fun resolveLikedTracks(app: MaksApplication): List<LocalTrack> {
        val pool = getLocalLibraryPool(app)
        if (pool.isEmpty()) return emptyList()
        val entries = app.musicController.uiState.value.likedEntries
            .ifEmpty { runCatching { app.memoryDb.getLikedEntries() }.getOrDefault(emptyList()) }
        if (entries.isEmpty()) return emptyList()

        val byId = HashMap<String, LocalTrack>(pool.size * 2)
        val byKey = HashMap<String, LocalTrack>(pool.size * 2)
        for (t in pool) {
            byId[t.id] = t
            byId["ya_${t.id}"] = t
            if (t.id.startsWith("ya_")) byId[t.id.removePrefix("ya_")] = t
            val k1 = MusicMemoryDb.likeKey(t.id, t.artist, t.title)
            if (k1.isNotBlank() && k1 !in byKey) byKey[k1] = t
            val k2 = MusicMemoryDb.trackKey(t.title, t.artist)
            if (k2.isNotBlank() && k2 !in byKey) byKey[k2] = t
        }

        val ordered = ArrayList<LocalTrack>(entries.size)
        val seen = HashSet<String>()
        for (entry in entries) {
            val k = MusicMemoryDb.likeKey(entry.trackId, entry.artist, entry.title)
            val hit = (if (entry.trackId.isNotBlank()) byId[entry.trackId] ?: byId["ya_${entry.trackId}"] else null)
                ?: (if (k.isNotBlank()) byKey[k] else null)
            if (hit != null && seen.add(hit.id)) {
                ordered += hit
            }
        }
        return ordered
    }

    private fun buildChildrenList(app: MaksApplication, parentId: String): List<MediaItem> {
        return when {
            parentId == NODE_ROOT -> listOf(
                buildFolderItem(NODE_WAVE, "Моя волна", "Умные подборки в дорогу", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
                buildFolderItem(NODE_LIKED, "Мне нравится", "Любимые треки", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                buildFolderItem(NODE_LIBRARY, "Медиатека", "Локальная музыка", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
                buildFolderItem(NODE_QUEUE, "Очередь", "Текущий список", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
            )

            parentId == NODE_WAVE -> WAVE_PRESETS.map { preset ->
                buildActionPlayableItem(
                    mediaId = "$AA_WAVE${preset.key}",
                    title = preset.title,
                    subtitle = preset.subtitle,
                    mediaType = MediaMetadata.MEDIA_TYPE_RADIO_STATION,
                )
            }

            parentId == NODE_LIKED -> {
                val liked = resolveLikedTracks(app)
                if (liked.isEmpty()) return emptyList()
                buildList(liked.size + 1) {
                    add(
                        buildActionPlayableItem(
                            mediaId = AA_LIKED_ALL,
                            title = "Включить всё любимое",
                            subtitle = "${liked.size} треков",
                            mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
                        )
                    )
                    for (t in liked) {
                        add(buildTrackItem("$AA_LIKED_TRACK${t.id}", t))
                    }
                }
            }

            parentId == NODE_LIBRARY -> {
                val pool = getLocalLibraryPool(app)
                val artistCount = pool.mapNotNull { it.artist.trim().takeIf(String::isNotBlank)?.lowercase() }.toSet().size
                listOf(
                    buildFolderItem(NODE_ALL_TRACKS, "Все треки", "${pool.size} треков", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
                    buildFolderItem(NODE_ARTISTS, "Исполнители", "$artistCount исполнителей", MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS),
                )
            }

            parentId == NODE_ALL_TRACKS -> {
                getLocalLibraryPool(app).map { t -> buildTrackItem("$AA_TRACK${t.id}", t) }
            }

            parentId == NODE_ARTISTS -> {
                val grouped = getLocalLibraryPool(app)
                    .filter { it.artist.isNotBlank() }
                    .groupBy { it.artist.trim().lowercase() }
                grouped.values
                    .map { list -> list.first().artist.trim() to list.size }
                    .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
                    .map { (artist, count) ->
                        buildFolderItem(
                            mediaId = "$NODE_ARTIST_PREFIX${Uri.encode(artist)}",
                            title = artist,
                            subtitle = "$count треков",
                            mediaType = MediaMetadata.MEDIA_TYPE_ARTIST,
                        )
                    }
            }

            parentId.startsWith(NODE_ARTIST_PREFIX) -> {
                val artist = Uri.decode(parentId.removePrefix(NODE_ARTIST_PREFIX))
                val encoded = Uri.encode(artist)
                val artistTracks = getLocalLibraryPool(app)
                    .filter { it.artist.trim().equals(artist, ignoreCase = true) }
                if (artistTracks.isEmpty()) return emptyList()
                buildList(artistTracks.size + 1) {
                    add(
                        buildActionPlayableItem(
                            mediaId = "$AA_ARTIST_PLAY$encoded",
                            title = "Включить всё — $artist",
                            subtitle = "${artistTracks.size} треков",
                            mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
                        )
                    )
                    for (t in artistTracks) {
                        add(buildTrackItem("$AA_ARTIST_TRACK$encoded::${t.id}", t))
                    }
                }
            }

            parentId == NODE_QUEUE -> {
                val q = app.musicController.uiState.value.queue
                val curIdx = app.musicController.uiState.value.currentIndex
                val start = if (curIdx > 5) (curIdx - 5) else 0
                val end = (start + 120).coerceAtMost(q.size)
                if (start >= end) return emptyList()
                (start until end).map { idx ->
                    buildTrackItem("$AA_QUEUE_ITEM$idx::${q[idx].id}", q[idx])
                }
            }

            else -> emptyList()
        }
    }

    private fun resolveSingleItem(app: MaksApplication, mediaId: String): MediaItem? {
        return when {
            mediaId == NODE_ROOT -> buildFolderItem(NODE_ROOT, "MaxSound", null, MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            mediaId == NODE_WAVE -> buildFolderItem(NODE_WAVE, "Моя волна", "Умные подборки в дорогу", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            mediaId == NODE_LIKED -> buildFolderItem(NODE_LIKED, "Мне нравится", "Любимые треки", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
            mediaId == NODE_LIBRARY -> buildFolderItem(NODE_LIBRARY, "Медиатека", "Локальная музыка", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS)
            mediaId == NODE_QUEUE -> buildFolderItem(NODE_QUEUE, "Очередь", "Текущий список", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
            mediaId.startsWith(AA_WAVE) -> {
                val key = mediaId.removePrefix(AA_WAVE)
                val p = WAVE_PRESETS.firstOrNull { it.key == key } ?: return null
                buildActionPlayableItem(mediaId, p.title, p.subtitle, MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            }
            mediaId == AA_LIKED_ALL -> buildActionPlayableItem(AA_LIKED_ALL, "Включить всё любимое", null, MediaMetadata.MEDIA_TYPE_PLAYLIST)
            mediaId.startsWith(AA_TRACK) -> {
                val id = mediaId.removePrefix(AA_TRACK)
                getLocalLibraryPool(app).firstOrNull { it.id == id }?.let { buildTrackItem(mediaId, it) }
            }
            mediaId.startsWith(AA_LIKED_TRACK) -> {
                val id = mediaId.removePrefix(AA_LIKED_TRACK)
                getLocalLibraryPool(app).firstOrNull { it.id == id }?.let { buildTrackItem(mediaId, it) }
            }
            else -> null
        }
    }

    private fun searchLocalTracks(app: MaksApplication, rawQuery: String): List<LocalTrack> {
        val q = rawQuery.lowercase().replace('ё', 'е').trim()
        if (q.isEmpty()) return emptyList()
        val tokens = q.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        return getLocalLibraryPool(app).filter { t ->
            val hay = "${t.artist} ${t.title} ${t.album}".lowercase().replace('ё', 'е')
            tokens.all { tok -> hay.contains(tok) }
        }.take(80)
    }

    private fun paginate(items: List<MediaItem>, page: Int, pageSize: Int): List<MediaItem> {
        if (items.isEmpty()) return emptyList()
        if (page < 0 || pageSize <= 0 || pageSize == Int.MAX_VALUE) return items
        val from = (page.toLong() * pageSize.toLong()).coerceAtMost(items.size.toLong()).toInt()
        if (from >= items.size) return emptyList()
        val to = (from.toLong() + pageSize.toLong()).coerceAtMost(items.size.toLong()).toInt()
        return items.subList(from, to)
    }

    private fun buildFolderItem(
        mediaId: String,
        title: String,
        subtitle: String?,
        mediaType: Int,
    ): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(title)
            .apply { if (!subtitle.isNullOrBlank()) setSubtitle(subtitle) }
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(meta)
            .build()
    }

    private fun buildActionPlayableItem(
        mediaId: String,
        title: String,
        subtitle: String?,
        mediaType: Int,
    ): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(title)
            .apply { if (!subtitle.isNullOrBlank()) setSubtitle(subtitle) }
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(mediaType)
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(meta)
            .build()
    }

    private fun buildTrackItem(mediaId: String, track: LocalTrack): MediaItem {
        val artUri = if (track.albumId > 0L) {
            runCatching { ContentUris.withAppendedId(ALBUM_ART_URI, track.albumId) }.getOrNull()
        } else {
            null
        }
        val meta = MediaMetadata.Builder()
            .setTitle(track.title.ifBlank { "Без названия" })
            .setArtist(track.artist.ifBlank { "Неизвестный исполнитель" })
            .apply {
                if (track.album.isNotBlank()) setAlbumTitle(track.album)
                if (artUri != null) setArtworkUri(artUri)
            }
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(meta)
            .build()
    }

    private fun notifyLikedChildrenChanged() {
        runCatching {
            val app = application as MaksApplication
            val count = app.musicController.uiState.value.likedTrackIds.size
            mediaLibrarySession?.notifyChildrenChanged(NODE_LIKED, count, null)
        }
    }

    private fun updateCustomLayout(isLiked: Boolean) {
        runCatching {
            mediaLibrarySession?.setCustomLayout(buildCustomButtons(isLiked))
        }
    }

    private fun buildCustomButtons(isLiked: Boolean): ImmutableList<CommandButton> {
        val dislikeButton = CommandButton.Builder()
            .setDisplayName("Не нравится")
            .setIconResId(R.drawable.ic_dislike)
            .setSessionCommand(SessionCommand(CMD_DISLIKE, Bundle.EMPTY))
            .setEnabled(true)
            .build()

        val likeButton = CommandButton.Builder()
            .setDisplayName(if (isLiked) "В любимых" else "Нравится")
            .setIconResId(if (isLiked) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline)
            .setSessionCommand(SessionCommand(CMD_LIKE, Bundle.EMPTY))
            .setEnabled(true)
            .build()

        return ImmutableList.of(dislikeButton, likeButton)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra(EXTRA_START_FOREGROUND, false) == true) {
            mediaLibrarySession?.let { session ->
                runCatching { onUpdateNotification(session, /* startInForegroundRequired = */ true) }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onTaskRemoved(rootIntent: Intent?) {
        runCatching {
            (application as MaksApplication).musicController.saveSessionNow(synchronous = true)
        }
        val player = mediaLibrarySession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    fun setStereoBalance(balance: Float) {
        stereoBalanceProcessor.setBalance(balance)
    }

    override fun onDestroy() {
        val app = application as MaksApplication
        stereoBalanceProcessor.onEnergySample = null
        app.musicController.onLikeStateChanged = null
        app.musicController.onStereoBalanceChanged = null
        app.musicController.onReplayGainChanged = null
        app.musicController.unbindPlayer()
        runCatching {
            mediaLibrarySession?.run {
                removeSession(this)
                player.release()
                release()
            }
        }
        mediaLibrarySession = null
        super.onDestroy()
    }

    private data class AutoWavePreset(
        val key: String,
        val title: String,
        val subtitle: String,
        val settings: WaveSettings,
    )

    companion object {
        const val CMD_DISLIKE = "com.maks.music.action.DISLIKE"
        const val CMD_LIKE = "com.maks.music.action.LIKE"
        const val EXTRA_START_FOREGROUND = "com.maks.music.extra.START_FOREGROUND"

        private val ALBUM_ART_URI: Uri = Uri.parse("content://media/external/audio/albumart")

        private const val NODE_ROOT = "root"
        private const val NODE_WAVE = "node_wave"
        private const val NODE_LIKED = "node_liked"
        private const val NODE_LIBRARY = "node_library"
        private const val NODE_ALL_TRACKS = "node_all_tracks"
        private const val NODE_ARTISTS = "node_artists"
        private const val NODE_ARTIST_PREFIX = "node_artist::"
        private const val NODE_QUEUE = "node_queue"

        private const val AA_PREFIX = "aa::"
        private const val AA_WAVE = "aa::wave::"
        private const val AA_LIKED_ALL = "aa::liked::all"
        private const val AA_LIKED_TRACK = "aa::liked::"
        private const val AA_TRACK = "aa::track::"
        private const val AA_ARTIST_PLAY = "aa::artist_play::"
        private const val AA_ARTIST_TRACK = "aa::artist_track::"
        private const val AA_QUEUE_ITEM = "aa::queue::"
        private const val AA_SEARCH = "aa::search::"

        private val WAVE_PRESETS = listOf(
            AutoWavePreset("all", "Моя волна", "Подбор под ваш вкус", WaveSettings()),
            AutoWavePreset("favorites", "Любимое", "Проверенные треки", WaveSettings(character = WaveCharacter.FAVORITES)),
            AutoWavePreset("forgotten", "Давно не слушал", "Забытые хиты", WaveSettings(character = WaveCharacter.FORGOTTEN)),
            AutoWavePreset("new", "Новое", "Свежие открытия", WaveSettings(character = WaveCharacter.NEW)),
            AutoWavePreset("russian", "Только на русском", "Русская волна", WaveSettings(languageFilter = "russian")),
            AutoWavePreset("foreign", "Зарубежная волна", "Иностранные треки", WaveSettings(languageFilter = "not-russian")),
            AutoWavePreset("energetic", "Бодрое", "Энергичный ритм в дорогу", WaveSettings(mood = WaveMood.ENERGETIC)),
            AutoWavePreset("calm", "Спокойное", "Мягкий фон", WaveSettings(mood = WaveMood.CALM)),
            AutoWavePreset("heavy", "Тяжёлый звук", "Рок и драйв", WaveSettings(mood = WaveMood.HEAVY)),
        )
    }
}