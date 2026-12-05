package com.maks.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.maks.music.MainActivity
import com.maks.music.MaksApplication
import com.maks.music.R
import com.maks.music.media.PlayerUiState
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * Виджет MaxSound для главного экрана:
 * обложка, название, исполнитель, режим волны, переключение треков, пауза/пуск и лайк.
 * Поддерживает стандартный (4×2) и компактный (4×1) размер при изменении высоты.
 */
class MaksMusicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isEmpty()) return
        val app = context.applicationContext as? MaksApplication
        val state = app?.musicController?.uiState?.value
        updateWidgets(context, appWidgetManager, appWidgetIds, state)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val app = context.applicationContext as? MaksApplication
        val state = app?.musicController?.uiState?.value
        updateWidgets(context, appWidgetManager, intArrayOf(appWidgetId), state)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        synchronized(cacheLock) {
            lastSignature = null
            cachedRoundedCover = null
            cachedSourceIdentity = 0
            cachedCoverTrackId = ""
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action !in CONTROL_ACTIONS) return

        val app = context.applicationContext as? MaksApplication ?: return
        val controller = app.musicController
        if (controller.uiState.value.currentTrack != null) {
            runControlAction(app, action)
            refreshAll(app, controller.uiState.value)
        } else {
            val pendingResult = goAsync()
            controller.runAfterSessionRestore {
                try {
                    runControlAction(app, action)
                    refreshAll(app, controller.uiState.value)
                } finally {
                    runCatching { pendingResult.finish() }
                }
            }
        }
    }

    private fun runControlAction(app: MaksApplication, action: String) {
        val controller = app.musicController
        runCatching {
            when (action) {
                ACTION_PLAY_PAUSE -> controller.togglePlayPause()
                ACTION_NEXT -> controller.next(isUserSkip = true)
                ACTION_PREV -> controller.prev()
                ACTION_LIKE -> {
                    if (controller.uiState.value.currentTrack != null) {
                        controller.toggleLikeCurrent()
                    }
                }
            }
        }
    }

    private data class WidgetSignature(
        val trackId: String,
        val title: String,
        val artist: String,
        val modeLabel: String,
        val isPlaying: Boolean,
        val isLiked: Boolean,
        val coverIdentity: Int,
    )

    private data class WidgetDisplayData(
        val trackId: String,
        val title: String,
        val artist: String,
        val modeLabel: String,
        val isPlaying: Boolean,
        val isLiked: Boolean,
        val coverBitmap: Bitmap?,
    )

    companion object {
        const val ACTION_PLAY_PAUSE = "com.maks.music.widget.ACTION_PLAY_PAUSE"
        const val ACTION_NEXT = "com.maks.music.widget.ACTION_NEXT"
        const val ACTION_PREV = "com.maks.music.widget.ACTION_PREV"
        const val ACTION_LIKE = "com.maks.music.widget.ACTION_LIKE"

        private val CONTROL_ACTIONS = setOf(
            ACTION_PLAY_PAUSE,
            ACTION_NEXT,
            ACTION_PREV,
            ACTION_LIKE,
        )

        private const val PREFS_NAME = "maks_widget_cache"
        private const val KEY_TRACK_ID = "track_id"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTIST = "artist"
        private const val KEY_MODE = "mode"
        private const val KEY_LIKED = "liked"
        private const val COVER_CACHE_FILE = "widget_cover_v1.png"

        private const val COVER_SIZE_PX = 192
        private const val COVER_RADIUS_PX = 36f
        private const val COMPACT_HEIGHT_THRESHOLD_DP = 105
        private const val HIDE_PREV_WIDTH_THRESHOLD_DP = 250

        private const val REQ_OPEN_APP = 100
        private const val REQ_PLAY_PAUSE = 101
        private const val REQ_NEXT = 102
        private const val REQ_PREV = 103
        private const val REQ_LIKE = 104

        private val cacheLock = Any()
        private var lastSignature: WidgetSignature? = null
        private var cachedRoundedCover: Bitmap? = null
        private var cachedSourceIdentity: Int = 0
        private var cachedCoverTrackId: String = ""
        private var lastSavedDiskTrackId: String = ""
        private var lastSavedDiskIdentity: Int = 0

        private val coverIoExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "maks-widget-cover").apply { isDaemon = true }
        }

        /**
         * Вызывается из потока PlayerUiState: игнорирует тики прогресса и пропускает IPC,
         * если на рабочем столе нет ни одного виджета.
         */
        fun updateIfChanged(context: Context, state: PlayerUiState) {
            val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(context, MaksMusicWidgetProvider::class.java))
            }.getOrNull()
            if (ids == null || ids.isEmpty()) return

            val track = state.currentTrack
            val sig = WidgetSignature(
                trackId = track?.id.orEmpty(),
                title = track?.title.orEmpty(),
                artist = track?.artist.orEmpty(),
                modeLabel = state.modeLabel,
                isPlaying = state.isPlaying,
                isLiked = state.isCurrentLiked,
                coverIdentity = state.coverArt?.let { System.identityHashCode(it) } ?: 0,
            )

            synchronized(cacheLock) {
                if (sig == lastSignature) return
                lastSignature = sig
            }

            updateWidgets(context, manager, ids, state)
        }

        /**
         * Принудительно обновляет все экземпляры виджета (например, при нажатии кнопки или выходе).
         */
        fun refreshAll(context: Context, state: PlayerUiState?) {
            val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(context, MaksMusicWidgetProvider::class.java))
            }.getOrNull()
            if (ids == null || ids.isEmpty()) return

            if (state != null) {
                val track = state.currentTrack
                synchronized(cacheLock) {
                    lastSignature = WidgetSignature(
                        trackId = track?.id.orEmpty(),
                        title = track?.title.orEmpty(),
                        artist = track?.artist.orEmpty(),
                        modeLabel = state.modeLabel,
                        isPlaying = state.isPlaying,
                        isLiked = state.isCurrentLiked,
                        coverIdentity = state.coverArt?.let { System.identityHashCode(it) } ?: 0,
                    )
                }
            }
            updateWidgets(context, manager, ids, state)
        }

        private fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            state: PlayerUiState?,
        ) {
            val data = resolveDisplayData(context, state)
            for (widgetId in appWidgetIds) {
                runCatching {
                    val options = manager.getAppWidgetOptions(widgetId)
                    val views = buildRemoteViews(context, options, data)
                    manager.updateAppWidget(widgetId, views)
                }
            }
        }

        private fun resolveDisplayData(context: Context, state: PlayerUiState?): WidgetDisplayData {
            val track = state?.currentTrack
            if (track != null) {
                val title = track.title.ifBlank { context.getString(R.string.app_name) }
                val artist = track.artist.ifBlank { "Неизвестный исполнитель" }
                val mode = state.modeLabel.ifBlank { context.getString(R.string.widget_default_mode) }
                saveTextCache(context, track.id, title, artist, mode, state.isCurrentLiked)
                val rounded = resolveRoundedCover(context, track.id, state.coverArt)
                return WidgetDisplayData(
                    trackId = track.id,
                    title = title,
                    artist = artist,
                    modeLabel = mode,
                    isPlaying = state.isPlaying,
                    isLiked = state.isCurrentLiked,
                    coverBitmap = rounded,
                )
            }

            // Холодный старт (после перезагрузки до восстановления сессии): показываем последний кэш
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val cachedId = prefs.getString(KEY_TRACK_ID, "").orEmpty()
            val cachedTitle = prefs.getString(KEY_TITLE, "").orEmpty()
            val cachedArtist = prefs.getString(KEY_ARTIST, "").orEmpty()
            val cachedMode = prefs.getString(KEY_MODE, "").orEmpty()
                .ifBlank { context.getString(R.string.widget_default_mode) }
            val cachedLiked = prefs.getBoolean(KEY_LIKED, false)
            val diskCover = if (cachedId.isNotBlank()) readDiskCover(context) else null

            return WidgetDisplayData(
                trackId = cachedId,
                title = cachedTitle.ifBlank { context.getString(R.string.app_name) },
                artist = cachedArtist.ifBlank { context.getString(R.string.widget_default_subtitle) },
                modeLabel = cachedMode,
                isPlaying = false,
                isLiked = cachedLiked,
                coverBitmap = diskCover,
            )
        }

        private fun saveTextCache(
            context: Context,
            trackId: String,
            title: String,
            artist: String,
            mode: String,
            isLiked: Boolean,
        ) {
            runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_TRACK_ID, trackId)
                    .putString(KEY_TITLE, title)
                    .putString(KEY_ARTIST, artist)
                    .putString(KEY_MODE, mode)
                    .putBoolean(KEY_LIKED, isLiked)
                    .apply()
            }
        }

        private fun resolveRoundedCover(context: Context, trackId: String, source: Bitmap?): Bitmap? {
            if (source == null || source.isRecycled || source.width <= 0 || source.height <= 0) {
                synchronized(cacheLock) {
                    if (cachedCoverTrackId != trackId) {
                        cachedRoundedCover = null
                        cachedSourceIdentity = 0
                        cachedCoverTrackId = trackId
                    }
                }
                return null
            }

            val idHash = System.identityHashCode(source)
            synchronized(cacheLock) {
                val cached = cachedRoundedCover
                if (cached != null && !cached.isRecycled &&
                    cachedSourceIdentity == idHash && cachedCoverTrackId == trackId
                ) {
                    return cached
                }
            }

            val rounded = runCatching { createRoundedSquareBitmap(source, COVER_SIZE_PX, COVER_RADIUS_PX) }
                .getOrNull() ?: return null

            var shouldWriteDisk = false
            synchronized(cacheLock) {
                cachedRoundedCover = rounded
                cachedSourceIdentity = idHash
                cachedCoverTrackId = trackId
                if (lastSavedDiskTrackId != trackId || lastSavedDiskIdentity != idHash) {
                    lastSavedDiskTrackId = trackId
                    lastSavedDiskIdentity = idHash
                    shouldWriteDisk = true
                }
            }

            if (shouldWriteDisk) {
                val appContext = context.applicationContext
                coverIoExecutor.execute {
                    runCatching {
                        val tmp = File(appContext.cacheDir, "$COVER_CACHE_FILE.tmp")
                        val dst = File(appContext.cacheDir, COVER_CACHE_FILE)
                        FileOutputStream(tmp).use { out ->
                            rounded.compress(Bitmap.CompressFormat.PNG, 92, out)
                        }
                        if (!tmp.renameTo(dst)) {
                            tmp.copyTo(dst, overwrite = true)
                            tmp.delete()
                        }
                    }
                }
            }
            return rounded
        }

        private fun readDiskCover(context: Context): Bitmap? {
            return runCatching {
                val file = File(context.cacheDir, COVER_CACHE_FILE)
                if (!file.exists() || file.length() <= 0L) return@runCatching null
                BitmapFactory.decodeFile(file.absolutePath)
            }.getOrNull()
        }

        private fun createRoundedSquareBitmap(source: Bitmap, sizePx: Int, radiusPx: Float): Bitmap {
            val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)

            val scale = maxOf(
                sizePx.toFloat() / source.width.toFloat(),
                sizePx.toFloat() / source.height.toFloat(),
            )
            val dx = (sizePx - source.width * scale) * 0.5f
            val dy = (sizePx - source.height * scale) * 0.5f
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate(dx, dy)
            }
            shader.setLocalMatrix(matrix)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.shader = shader
            }
            canvas.drawRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), radiusPx, radiusPx, paint)
            return out
        }

        private fun buildRemoteViews(
            context: Context,
            options: Bundle?,
            data: WidgetDisplayData,
        ): RemoteViews {
            val minHeightDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
            val minWidthDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
            val isCompact = minHeightDp in 1 until COMPACT_HEIGHT_THRESHOLD_DP

            val layoutId = if (isCompact) {
                R.layout.widget_maks_music_compact
            } else {
                R.layout.widget_maks_music
            }
            val views = RemoteViews(context.packageName, layoutId)

            if (!isCompact) {
                views.setTextViewText(R.id.widget_mode, data.modeLabel)
            } else {
                val hidePrev = minWidthDp in 1 until HIDE_PREV_WIDTH_THRESHOLD_DP
                views.setViewVisibility(R.id.widget_btn_prev, if (hidePrev) View.GONE else View.VISIBLE)
            }

            views.setTextViewText(R.id.widget_title, data.title)
            views.setTextViewText(R.id.widget_artist, data.artist)

            if (data.coverBitmap != null && !data.coverBitmap.isRecycled) {
                views.setImageViewBitmap(R.id.widget_cover, data.coverBitmap)
            } else {
                views.setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_placeholder)
            }

            views.setImageViewResource(
                R.id.widget_btn_play_pause,
                if (data.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
            )
            views.setImageViewResource(
                R.id.widget_btn_like,
                if (data.isLiked) R.drawable.ic_widget_heart_filled else R.drawable.ic_widget_heart_outline,
            )

            val openAppIntent = createOpenAppPendingIntent(context)
            views.setOnClickPendingIntent(R.id.widget_root, openAppIntent)
            views.setOnClickPendingIntent(R.id.widget_cover, openAppIntent)
            views.setOnClickPendingIntent(R.id.widget_info_area, openAppIntent)

            views.setOnClickPendingIntent(
                R.id.widget_btn_prev,
                createActionPendingIntent(context, ACTION_PREV, REQ_PREV),
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_play_pause,
                createActionPendingIntent(context, ACTION_PLAY_PAUSE, REQ_PLAY_PAUSE),
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_next,
                createActionPendingIntent(context, ACTION_NEXT, REQ_NEXT),
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_like,
                createActionPendingIntent(context, ACTION_LIKE, REQ_LIKE),
            )

            return views
        }

        private fun createOpenAppPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                REQ_OPEN_APP,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun createActionPendingIntent(
            context: Context,
            action: String,
            requestCode: Int,
        ): PendingIntent {
            val intent = Intent(context, MaksMusicWidgetProvider::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
