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
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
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
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Виджет MaxSound для главного экрана:
 * динамический размытый фон из обложки, сбалансированная двухрядная компоновка (4×2 / 5×2 / 3×2),
 * компактный режим (4×1 / 5×1), живая полоса прогресса (через lightweight partial update),
 * управление воспроизведением, лайк и дизлайк.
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
            lastProgressSignature = null
            cachedRoundedCover = null
            cachedBackdrop = null
            cachedBadgeColor = DEFAULT_BADGE_COLOR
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
                ACTION_DISLIKE -> {
                    if (controller.uiState.value.currentTrack != null) {
                        controller.dislikeCurrent()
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

    private data class ProgressSignature(
        val trackId: String,
        val posBucketSec: Long,
        val durSec: Long,
    )

    private data class CoverArtAssets(
        val roundedCover: Bitmap?,
        val backdrop: Bitmap?,
        val badgeColor: Int,
    )

    private data class WidgetDisplayData(
        val trackId: String,
        val title: String,
        val artist: String,
        val modeLabel: String,
        val isPlaying: Boolean,
        val isLiked: Boolean,
        val positionMs: Long,
        val durationMs: Long,
        val coverBitmap: Bitmap?,
        val backdropBitmap: Bitmap?,
        val badgeColor: Int,
    )

    companion object {
        const val ACTION_PLAY_PAUSE = "com.maks.music.widget.ACTION_PLAY_PAUSE"
        const val ACTION_NEXT = "com.maks.music.widget.ACTION_NEXT"
        const val ACTION_PREV = "com.maks.music.widget.ACTION_PREV"
        const val ACTION_LIKE = "com.maks.music.widget.ACTION_LIKE"
        const val ACTION_DISLIKE = "com.maks.music.widget.ACTION_DISLIKE"

        private val CONTROL_ACTIONS = setOf(
            ACTION_PLAY_PAUSE,
            ACTION_NEXT,
            ACTION_PREV,
            ACTION_LIKE,
            ACTION_DISLIKE,
        )

        private const val PREFS_NAME = "maks_widget_cache"
        private const val KEY_TRACK_ID = "track_id"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTIST = "artist"
        private const val KEY_MODE = "mode"
        private const val KEY_LIKED = "liked"
        private const val KEY_POS_MS = "pos_ms"
        private const val KEY_DUR_MS = "dur_ms"
        private const val KEY_BADGE_COLOR = "badge_color"
        private const val COVER_CACHE_FILE = "widget_cover_v2.png"
        private const val BACKDROP_CACHE_FILE = "widget_backdrop_v2.jpg"

        private const val DEFAULT_BADGE_COLOR = 0xFFE2D4FF.toInt()
        private const val DEFAULT_GLOW_COLOR = 0xFF7C3AED.toInt()

        private const val COVER_SIZE_PX = 192
        private const val COVER_RADIUS_PX = 34f
        private const val BACKDROP_W_PX = 192
        private const val BACKDROP_H_PX = 112
        private const val PROGRESS_MAX = 1000
        private const val PROGRESS_STEP_SEC = 3L

        private const val COMPACT_HEIGHT_THRESHOLD_DP = 105
        private const val HIDE_TIMES_HEIGHT_THRESHOLD_DP = 136
        private const val HIDE_DISLIKE_WIDTH_THRESHOLD_DP = 228
        private const val COMPACT_HIDE_PREV_WIDTH_DP = 270
        private const val COMPACT_HIDE_LIKE_WIDTH_DP = 215

        private const val REQ_OPEN_APP = 100
        private const val REQ_PLAY_PAUSE = 101
        private const val REQ_NEXT = 102
        private const val REQ_PREV = 103
        private const val REQ_LIKE = 104
        private const val REQ_DISLIKE = 105

        private val cacheLock = Any()
        private var lastSignature: WidgetSignature? = null
        private var lastProgressSignature: ProgressSignature? = null
        private var cachedRoundedCover: Bitmap? = null
        private var cachedBackdrop: Bitmap? = null
        private var cachedBadgeColor: Int = DEFAULT_BADGE_COLOR
        private var cachedSourceIdentity: Int = 0
        private var cachedCoverTrackId: String = ""
        private var lastSavedDiskTrackId: String = ""
        private var lastSavedDiskIdentity: Int = 0

        private val coverIoExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "maks-widget-cover").apply { isDaemon = true }
        }

        /**
         * Вызывается из потока PlayerUiState:
         * - пропускает IPC, если на рабочем столе нет ни одного виджета;
         * - делает полное обновление (с обложкой и фоном) только при смене трека/состояния;
         * - обновляет прогресс-бар раз в 3 сек через лёгкий partiallyUpdateAppWidget без пересылки битмапов.
         */
        fun updateIfChanged(context: Context, state: PlayerUiState) {
            val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(context, MaksMusicWidgetProvider::class.java))
            }.getOrNull()
            if (ids == null || ids.isEmpty()) return

            val track = state.currentTrack
            val trackId = track?.id.orEmpty()
            val effectiveDur = maxOf(state.durationMs, track?.durationMs ?: 0L, 0L)
            val safePos = state.positionMs.coerceIn(0L, effectiveDur.coerceAtLeast(0L))

            val sig = WidgetSignature(
                trackId = trackId,
                title = track?.title.orEmpty(),
                artist = track?.artist.orEmpty(),
                modeLabel = state.modeLabel,
                isPlaying = state.isPlaying,
                isLiked = state.isCurrentLiked,
                coverIdentity = state.coverArt?.let { System.identityHashCode(it) } ?: 0,
            )
            val progSig = ProgressSignature(
                trackId = trackId,
                posBucketSec = (safePos / 1000L) / PROGRESS_STEP_SEC,
                durSec = effectiveDur / 1000L,
            )

            var needFull = false
            var needProgressOnly = false
            synchronized(cacheLock) {
                if (sig != lastSignature) {
                    lastSignature = sig
                    lastProgressSignature = progSig
                    needFull = true
                } else if (progSig != lastProgressSignature && track != null) {
                    lastProgressSignature = progSig
                    needProgressOnly = true
                }
            }

            if (needFull) {
                updateWidgets(context, manager, ids, state)
            } else if (needProgressOnly) {
                updateProgressOnly(context, manager, ids, safePos, effectiveDur)
            }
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
                val effectiveDur = maxOf(state.durationMs, track?.durationMs ?: 0L, 0L)
                val safePos = state.positionMs.coerceIn(0L, effectiveDur.coerceAtLeast(0L))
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
                    lastProgressSignature = ProgressSignature(
                        trackId = track?.id.orEmpty(),
                        posBucketSec = (safePos / 1000L) / PROGRESS_STEP_SEC,
                        durSec = effectiveDur / 1000L,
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

        private fun updateProgressOnly(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            positionMs: Long,
            durationMs: Long,
        ) {
            val progress = computeProgress(positionMs, durationMs)
            val elapsedText = formatTimeMs(positionMs)
            val totalText = formatTimeMs(durationMs)
            for (widgetId in appWidgetIds) {
                runCatching {
                    val options = manager.getAppWidgetOptions(widgetId)
                    val minHeightDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
                    val isCompact = minHeightDp in 1 until COMPACT_HEIGHT_THRESHOLD_DP
                    val layoutId = if (isCompact) {
                        R.layout.widget_maks_music_compact
                    } else {
                        R.layout.widget_maks_music
                    }
                    val partial = RemoteViews(context.packageName, layoutId)
                    partial.setProgressBar(R.id.widget_progress, PROGRESS_MAX, progress, false)
                    if (!isCompact) {
                        val hideTimes = (minHeightDp in 1 until HIDE_TIMES_HEIGHT_THRESHOLD_DP) || durationMs <= 0L
                        val timeVis = if (hideTimes) View.GONE else View.VISIBLE
                        partial.setViewVisibility(R.id.widget_time_elapsed, timeVis)
                        partial.setViewVisibility(R.id.widget_time_total, timeVis)
                        if (!hideTimes) {
                            partial.setTextViewText(R.id.widget_time_elapsed, elapsedText)
                            partial.setTextViewText(R.id.widget_time_total, totalText)
                        }
                    }
                    manager.partiallyUpdateAppWidget(widgetId, partial)
                }
            }
        }

        private fun resolveDisplayData(context: Context, state: PlayerUiState?): WidgetDisplayData {
            val track = state?.currentTrack
            if (track != null) {
                val title = track.title.ifBlank { context.getString(R.string.app_name) }
                val artist = track.artist.ifBlank { "Неизвестный исполнитель" }
                val mode = state.modeLabel.ifBlank { context.getString(R.string.widget_default_mode) }
                val durationMs = maxOf(state.durationMs, track.durationMs, 0L)
                val positionMs = state.positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
                val artAssets = resolveCoverAssets(context, track.id, state.coverArt)
                saveTextCache(
                    context = context,
                    trackId = track.id,
                    title = title,
                    artist = artist,
                    mode = mode,
                    isLiked = state.isCurrentLiked,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    badgeColor = artAssets.badgeColor,
                )
                return WidgetDisplayData(
                    trackId = track.id,
                    title = title,
                    artist = artist,
                    modeLabel = mode,
                    isPlaying = state.isPlaying,
                    isLiked = state.isCurrentLiked,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    coverBitmap = artAssets.roundedCover,
                    backdropBitmap = artAssets.backdrop,
                    badgeColor = artAssets.badgeColor,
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
            val cachedDur = prefs.getLong(KEY_DUR_MS, 0L).coerceAtLeast(0L)
            val cachedPos = prefs.getLong(KEY_POS_MS, 0L).coerceIn(0L, cachedDur.coerceAtLeast(0L))
            val cachedColor = prefs.getInt(KEY_BADGE_COLOR, DEFAULT_BADGE_COLOR)
            val diskCover = if (cachedId.isNotBlank()) readDiskBitmap(context, COVER_CACHE_FILE) else null
            val diskBackdrop = if (cachedId.isNotBlank()) readDiskBitmap(context, BACKDROP_CACHE_FILE) else null

            return WidgetDisplayData(
                trackId = cachedId,
                title = cachedTitle.ifBlank { context.getString(R.string.app_name) },
                artist = cachedArtist.ifBlank { context.getString(R.string.widget_default_subtitle) },
                modeLabel = cachedMode,
                isPlaying = false,
                isLiked = cachedLiked,
                positionMs = cachedPos,
                durationMs = cachedDur,
                coverBitmap = diskCover,
                backdropBitmap = diskBackdrop,
                badgeColor = cachedColor,
            )
        }

        private fun saveTextCache(
            context: Context,
            trackId: String,
            title: String,
            artist: String,
            mode: String,
            isLiked: Boolean,
            positionMs: Long,
            durationMs: Long,
            badgeColor: Int,
        ) {
            runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_TRACK_ID, trackId)
                    .putString(KEY_TITLE, title)
                    .putString(KEY_ARTIST, artist)
                    .putString(KEY_MODE, mode)
                    .putBoolean(KEY_LIKED, isLiked)
                    .putLong(KEY_POS_MS, positionMs)
                    .putLong(KEY_DUR_MS, durationMs)
                    .putInt(KEY_BADGE_COLOR, badgeColor)
                    .apply()
            }
        }

        private fun resolveCoverAssets(context: Context, trackId: String, source: Bitmap?): CoverArtAssets {
            if (source == null || source.isRecycled || source.width <= 0 || source.height <= 0) {
                synchronized(cacheLock) {
                    if (cachedCoverTrackId != trackId) {
                        cachedRoundedCover = null
                        cachedBackdrop = null
                        cachedBadgeColor = DEFAULT_BADGE_COLOR
                        cachedSourceIdentity = 0
                        cachedCoverTrackId = trackId
                    }
                }
                return CoverArtAssets(null, null, DEFAULT_BADGE_COLOR)
            }

            val idHash = System.identityHashCode(source)
            synchronized(cacheLock) {
                val cachedCov = cachedRoundedCover
                val cachedBg = cachedBackdrop
                if (cachedCov != null && !cachedCov.isRecycled &&
                    cachedBg != null && !cachedBg.isRecycled &&
                    cachedSourceIdentity == idHash && cachedCoverTrackId == trackId
                ) {
                    return CoverArtAssets(cachedCov, cachedBg, cachedBadgeColor)
                }
            }

            val rounded = runCatching {
                createRoundedSquareBitmap(source, COVER_SIZE_PX, COVER_RADIUS_PX)
            }.getOrNull()
            val (glowColor, badgeColor) = runCatching {
                extractAccentColors(source)
            }.getOrDefault(DEFAULT_GLOW_COLOR to DEFAULT_BADGE_COLOR)
            val backdrop = runCatching {
                createAmbientBackdropBitmap(source, BACKDROP_W_PX, BACKDROP_H_PX, glowColor)
            }.getOrNull()

            var shouldWriteDisk = false
            synchronized(cacheLock) {
                cachedRoundedCover = rounded
                cachedBackdrop = backdrop
                cachedBadgeColor = badgeColor
                cachedSourceIdentity = idHash
                cachedCoverTrackId = trackId
                if (lastSavedDiskTrackId != trackId || lastSavedDiskIdentity != idHash) {
                    lastSavedDiskTrackId = trackId
                    lastSavedDiskIdentity = idHash
                    shouldWriteDisk = true
                }
            }

            if (shouldWriteDisk && (rounded != null || backdrop != null)) {
                val appContext = context.applicationContext
                coverIoExecutor.execute {
                    if (rounded != null && !rounded.isRecycled) {
                        writeBitmapAtomically(appContext, COVER_CACHE_FILE, rounded, Bitmap.CompressFormat.PNG, 92)
                    }
                    if (backdrop != null && !backdrop.isRecycled) {
                        writeBitmapAtomically(appContext, BACKDROP_CACHE_FILE, backdrop, Bitmap.CompressFormat.JPEG, 86)
                    }
                }
            }
            return CoverArtAssets(rounded, backdrop, badgeColor)
        }

        private fun writeBitmapAtomically(
            context: Context,
            fileName: String,
            bitmap: Bitmap,
            format: Bitmap.CompressFormat,
            quality: Int,
        ) {
            runCatching {
                val tmp = File(context.cacheDir, "$fileName.tmp")
                val dst = File(context.cacheDir, fileName)
                FileOutputStream(tmp).use { out ->
                    bitmap.compress(format, quality, out)
                }
                if (!tmp.renameTo(dst)) {
                    tmp.copyTo(dst, overwrite = true)
                    tmp.delete()
                }
            }
        }

        private fun readDiskBitmap(context: Context, fileName: String): Bitmap? {
            return runCatching {
                val file = File(context.cacheDir, fileName)
                if (!file.exists() || file.length() <= 0L) return@runCatching null
                BitmapFactory.decodeFile(file.absolutePath)
            }.getOrNull()
        }

        /**
         * Создаёт скруглённую квадратную обложку с тонкой стеклянной окантовкой,
         * чтобы даже тёмные обложки чётко отделялись от фона.
         */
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

            val bounds = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.shader = shader
            }
            canvas.drawRoundRect(bounds, radiusPx, radiusPx, paint)

            val strokeW = 2f
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                color = 0x42FFFFFF
            }
            val inset = strokeW * 0.5f
            canvas.drawRoundRect(
                RectF(inset, inset, sizePx - inset, sizePx - inset),
                radiusPx - inset,
                radiusPx - inset,
                strokePaint,
            )
            return out
        }

        /**
         * Извлекает выразительный акцентный цвет из обложки для мягкого свечения фона
         * и контрастной пастельной подсветки бейджа режима.
         */
        private fun extractAccentColors(source: Bitmap): Pair<Int, Int> {
            val sample = Bitmap.createScaledBitmap(source, 16, 16, true)
            val pixels = IntArray(256)
            sample.getPixels(pixels, 0, 16, 0, 0, 16, 16)
            if (sample !== source) sample.recycle()

            val hsv = FloatArray(3)
            var bestScore = -1f
            var bestHue = 266f
            var bestSat = 0.55f

            for (px in pixels) {
                if (Color.alpha(px) < 128) continue
                Color.colorToHSV(px, hsv)
                val sat = hsv[1]
                val v = hsv[2]
                if (v < 0.14f) continue
                val vibrancy = sat * sat * (1f - abs(v - 0.58f))
                if (vibrancy > bestScore) {
                    bestScore = vibrancy
                    bestHue = hsv[0]
                    bestSat = sat
                }
            }

            if (bestScore < 0.03f) {
                return DEFAULT_GLOW_COLOR to DEFAULT_BADGE_COLOR
            }

            val glow = Color.HSVToColor(floatArrayOf(bestHue, bestSat.coerceIn(0.45f, 0.85f), 0.72f))
            val badge = Color.HSVToColor(floatArrayOf(bestHue, bestSat.coerceIn(0.28f, 0.52f), 0.98f))
            return glow to badge
        }

        /**
         * Создаёт бархатный размытый фон (RGB_565 ~43 КБ для мгновенного IPC)
         * с усиленной насыщенностью, мягким радиальным свечением и тёмной подложкой для читаемости текста.
         */
        private fun createAmbientBackdropBitmap(
            source: Bitmap,
            outW: Int,
            outH: Int,
            glowColor: Int,
        ): Bitmap {
            // Многоступенчатое сглаживание без RenderScript — идеально гладкий цветовой градиент
            val tiny = Bitmap.createScaledBitmap(source, 14, 10, true)
            val mid = Bitmap.createScaledBitmap(tiny, 42, 26, true)
            if (tiny !== source) tiny.recycle()

            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.RGB_565)
            val canvas = Canvas(out)
            canvas.drawColor(0xFF0C0C18.toInt())

            val satMatrix = ColorMatrix().apply { setSaturation(1.48f) }
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(satMatrix)
            }
            // Лёгкий зум-кроп, чтобы убрать тёмные/белые рамки некоторых обложек
            val srcRect = Rect(2, 1, mid.width - 2, mid.height - 1)
            val dstRect = RectF(0f, 0f, outW.toFloat(), outH.toFloat())
            canvas.drawBitmap(mid, srcRect, dstRect, bgPaint)
            if (mid !== source) mid.recycle()

            // Атмосферное радиальное свечение в тон обложки за верхней левой зоной
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    outW * 0.22f,
                    outH * 0.30f,
                    outW * 0.72f,
                    intArrayOf(
                        Color.argb(105, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)),
                        Color.argb(28, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(dstRect, glowPaint)

            // Читаемый многоступенчатый тёмный скрам (гарантирует контраст текста даже на белой обложке)
            val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    0f,
                    0f,
                    outH.toFloat(),
                    intArrayOf(
                        0x94090A14.toInt(),
                        0x820B0C18.toInt(),
                        0xC8070811.toInt(),
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(dstRect, scrimPaint)

            return out
        }

        private fun computeProgress(positionMs: Long, durationMs: Long): Int {
            if (durationMs <= 0L) return 0
            return ((positionMs.coerceIn(0L, durationMs) * PROGRESS_MAX) / durationMs)
                .toInt()
                .coerceIn(0, PROGRESS_MAX)
        }

        private fun formatTimeMs(ms: Long): String {
            if (ms <= 0L) return "0:00"
            val totalSec = ms / 1000L
            val mins = totalSec / 60L
            val secs = totalSec % 60L
            return String.format(Locale.US, "%d:%02d", mins, secs)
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

            if (data.backdropBitmap != null && !data.backdropBitmap.isRecycled) {
                views.setViewVisibility(R.id.widget_backdrop, View.VISIBLE)
                views.setImageViewBitmap(R.id.widget_backdrop, data.backdropBitmap)
            } else {
                views.setViewVisibility(R.id.widget_backdrop, View.GONE)
            }

            val progress = computeProgress(data.positionMs, data.durationMs)
            views.setProgressBar(R.id.widget_progress, PROGRESS_MAX, progress, false)

            if (!isCompact) {
                views.setTextViewText(R.id.widget_mode, data.modeLabel)
                views.setTextColor(R.id.widget_mode, data.badgeColor)

                val hideDislike = minWidthDp in 1 until HIDE_DISLIKE_WIDTH_THRESHOLD_DP
                views.setViewVisibility(
                    R.id.widget_btn_dislike_wrap,
                    if (hideDislike) View.GONE else View.VISIBLE,
                )

                val hideTimes = (minHeightDp in 1 until HIDE_TIMES_HEIGHT_THRESHOLD_DP) || data.durationMs <= 0L
                val timeVis = if (hideTimes) View.GONE else View.VISIBLE
                views.setViewVisibility(R.id.widget_time_elapsed, timeVis)
                views.setViewVisibility(R.id.widget_time_total, timeVis)
                if (!hideTimes) {
                    views.setTextViewText(R.id.widget_time_elapsed, formatTimeMs(data.positionMs))
                    views.setTextViewText(R.id.widget_time_total, formatTimeMs(data.durationMs))
                }

                views.setOnClickPendingIntent(
                    R.id.widget_btn_dislike,
                    createActionPendingIntent(context, ACTION_DISLIKE, REQ_DISLIKE),
                )
            } else {
                val hidePrev = minWidthDp in 1 until COMPACT_HIDE_PREV_WIDTH_DP
                val hideLike = minWidthDp in 1 until COMPACT_HIDE_LIKE_WIDTH_DP
                views.setViewVisibility(R.id.widget_btn_prev, if (hidePrev) View.GONE else View.VISIBLE)
                views.setViewVisibility(R.id.widget_btn_like, if (hideLike) View.GONE else View.VISIBLE)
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
            views.setInt(
                R.id.widget_btn_like,
                "setBackgroundResource",
                if (data.isLiked) R.drawable.widget_btn_like_active else R.drawable.widget_btn_ghost,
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
