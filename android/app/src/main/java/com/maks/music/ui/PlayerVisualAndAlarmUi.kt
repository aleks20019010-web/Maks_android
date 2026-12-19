package com.maks.music.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AlarmOff
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.maks.music.core.MaksSettingsState
import com.maks.music.core.PlayerVisualStyle
import com.maks.music.media.AudioBandEnergy
import com.maks.music.media.LocalTrack
import com.maks.music.media.MusicAlarmScheduler
import com.maks.music.media.PlayerUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val VisualSheetBorder = Brush.verticalGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.22f),
        Color.White.copy(alpha = 0.08f),
        Color.White.copy(alpha = 0.03f),
    )
)

/**
 * Вращающийся виниловый диск с микроканавками, центральной этикеткой и тонармом.
 */
@Composable
internal fun VinylDiscArtworkContent(
    isPlaying: Boolean,
    coverArt: Bitmap?,
    trackTitle: String?,
    accent: Color,
    avatarMode: AvatarMode,
    avatarAudioLevel: Float,
    showTonearm: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    var spinVelocity by remember { mutableFloatStateOf(if (isPlaying) 1f else 0f) }
    val latestPlaying by rememberUpdatedState(isPlaying)

    LaunchedEffect(Unit) {
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val targetVel = if (latestPlaying) 1f else 0f
                    val rate = if (targetVel > spinVelocity) 3.4f else 2.2f
                    spinVelocity += (targetVel - spinVelocity) * (dt * rate).coerceAtMost(1f)
                    if (spinVelocity > 0.004f) {
                        rotationDeg = (rotationDeg + dt * 32f * spinVelocity) % 360f
                    }
                }
                lastNs = ns
            }
        }
    }

    val tonearmAngle by animateFloatAsState(
        targetValue = if (isPlaying) 18f else -8f,
        animationSpec = tween(durationMillis = 480),
        label = "vinyl_tonearm_angle",
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        // Тёмный глянцевый диск с канавками и бликами
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = rotationDeg },
        ) {
            val minDim = size.minDimension
            if (minDim <= 8f) return@Canvas
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val discR = minDim * 0.495f

            // Основная виниловая масса
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color(0xFF0A0B12),
                    0.55f to Color(0xFF131521),
                    0.82f to Color(0xFF0D0E16),
                    0.96f to Color(0xFF1D2033),
                    1.0f to Color(0xFF08090F),
                    center = center,
                    radius = discR,
                ),
                radius = discR,
                center = center,
            )

            // Диагональные световые блики пластинки
            for (angleBase in listOf(-48f, 132f)) {
                drawArc(
                    brush = Brush.sweepGradient(
                        0f to Color.Transparent,
                        0.15f to Color.White.copy(alpha = 0.09f),
                        0.32f to Color.Transparent,
                        1f to Color.Transparent,
                        center = center,
                    ),
                    startAngle = angleBase,
                    sweepAngle = 56f,
                    useCenter = true,
                    topLeft = Offset(center.x - discR, center.y - discR),
                    size = Size(discR * 2f, discR * 2f),
                )
            }

            // Концентрические дорожки
            val ringSteps = 14
            for (i in 1..ringSteps) {
                val frac = 0.52f + (i.toFloat() / ringSteps) * 0.43f
                val r = discR * frac
                drawCircle(
                    color = if (i % 3 == 0) accent.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f),
                    radius = r,
                    center = center,
                    style = Stroke(width = if (i == ringSteps) 1.6.dp.toPx() else 0.7.dp.toPx()),
                )
            }
        }

        // Центральная вращающаяся этикетка с обложкой
        Box(
            modifier = Modifier
                .fillMaxSize(0.46f)
                .graphicsLayer { rotationZ = rotationDeg }
                .clip(CircleShape)
                .background(Color(0xFF14182B))
                .border(1.5.dp, accent.copy(alpha = 0.65f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (coverArt != null && !coverArt.isRecycled) {
                Image(
                    bitmap = coverArt.asImageBitmap(),
                    contentDescription = trackTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                PlasmaAvatar(
                    mode = avatarMode,
                    audioLevel = avatarAudioLevel,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Отверстие шпинделя в центре пластинки
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0A0B12))
                    .border(2.dp, Color.White.copy(alpha = 0.42f), CircleShape),
            )
        }

        // Тонарм проигрывателя в правом верхнем углу
        if (showTonearm) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val minDim = size.minDimension
                if (minDim <= 24f) return@Canvas
                val pivot = Offset(size.width * 0.87f, size.height * 0.14f)
                val armLength = minDim * 0.42f

                drawCircle(
                    color = Color(0xFF282E4A),
                    radius = 9.dp.toPx(),
                    center = pivot,
                )
                drawCircle(
                    color = accent.copy(alpha = 0.85f),
                    radius = 4.dp.toPx(),
                    center = pivot,
                )

                rotate(degrees = tonearmAngle, pivot = pivot) {
                    val elbow = Offset(pivot.x - armLength * 0.12f, pivot.y + armLength * 0.68f)
                    val tip = Offset(elbow.x - armLength * 0.24f, elbow.y + armLength * 0.24f)

                    drawLine(
                        color = Color(0xFFD5DCF5),
                        start = pivot,
                        end = elbow,
                        strokeWidth = 3.2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = Color(0xFFAEB9DB),
                        start = elbow,
                        end = tip,
                        strokeWidth = 2.8.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = accent,
                        radius = 3.6.dp.toPx(),
                        center = tip,
                    )
                }
            }
        }
    }
}

/**
 * Радиальный живой спектр вокруг обложки в стиле «Спектр».
 */
@Composable
internal fun SpectrumRadialHaloOverlay(
    isPlaying: Boolean,
    audioBands: AudioBandEnergy,
    energy: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    var phase by remember { mutableFloatStateOf(0f) }
    val latestPlaying by rememberUpdatedState(isPlaying)
    val latestBands by rememberUpdatedState(audioBands)
    var smoothBass by remember { mutableFloatStateOf(0f) }
    var smoothMid by remember { mutableFloatStateOf(0f) }
    var smoothHigh by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val b = if (latestPlaying) latestBands else AudioBandEnergy.ZERO
                    smoothBass += (b.bass - smoothBass) * (dt * 9f).coerceAtMost(1f)
                    smoothMid += (b.mid - smoothMid) * (dt * 8f).coerceAtMost(1f)
                    smoothHigh += (b.high - smoothHigh) * (dt * 10f).coerceAtMost(1f)
                    phase += dt * if (latestPlaying) (3.2f + smoothMid * 2.5f) else 0.7f
                }
                lastNs = ns
            }
        }
    }

    Canvas(modifier = modifier) {
        val minDim = size.minDimension
        if (minDim <= 20f) return@Canvas
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val baseR = minDim * 0.415f
        val maxSpike = minDim * 0.082f
        val bars = 48

        for (i in 0 until bars) {
            val angle = (-90f + (i.toFloat() / bars) * 360f) * (PI.toFloat() / 180f)
            val wave1 = abs(sin(phase + i * 0.42f))
            val wave2 = abs(cos(phase * 0.75f - i * 0.27f))
            val bandEnergy = when (i % 3) {
                0 -> smoothBass
                1 -> smoothMid
                else -> smoothHigh
            }
            val activeBoost = if (isPlaying) {
                (0.24f + bandEnergy * 0.78f + energy * 0.25f) * (0.45f + 0.55f * (wave1 * 0.65f + wave2 * 0.35f))
            } else {
                0.14f + 0.08f * wave1
            }.coerceIn(0.10f, 1.15f)

            val len = maxSpike * activeBoost
            val rIn = baseR
            val rOut = baseR + len
            val sx = cx + cos(angle) * rIn
            val sy = cy + sin(angle) * rIn
            val ex = cx + cos(angle) * rOut
            val ey = cy + sin(angle) * rOut

            val barColor = when (i % 3) {
                0 -> accent
                1 -> MaksColors.LavenderGlow
                else -> MaksColors.CyanAccent
            }
            drawLine(
                color = barColor.copy(alpha = if (isPlaying) 0.85f else 0.40f),
                start = Offset(sx, sy),
                end = Offset(ex, ey),
                strokeWidth = 2.4.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

/**
 * Полноэкранный режим визуализации: живой спектр, винил/обложка, активная строка текста и транспорт.
 */
@Composable
internal fun FullscreenVisualizerDialog(
    player: PlayerUiState,
    visualStyle: PlayerVisualStyle,
    audioBands: AudioBandEnergy,
    musicEnergy: Float,
    accent: Color,
    avatarMode: AvatarMode,
    avatarAudioLevel: Float,
    onSelectVisualStyle: (PlayerVisualStyle) -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onToggleLike: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val activeLyric = remember(player.currentLyrics, player.positionMs) {
        val lyrics = player.currentLyrics
        if (lyrics.isEmpty()) null
        else if (lyrics.any { it.timeMs >= 0L }) {
            lyrics.lastOrNull { it.timeMs in 0L..player.positionMs }?.text
        } else {
            null
        }
    }

    var phase by remember { mutableFloatStateOf(0f) }
    var smoothBass by remember { mutableFloatStateOf(0f) }
    var smoothMid by remember { mutableFloatStateOf(0f) }
    var smoothHigh by remember { mutableFloatStateOf(0f) }
    val latestPlaying by rememberUpdatedState(player.isPlaying)
    val latestBands by rememberUpdatedState(audioBands)

    LaunchedEffect(Unit) {
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val b = if (latestPlaying) latestBands else AudioBandEnergy.ZERO
                    smoothBass += (b.bass - smoothBass) * (dt * 10f).coerceAtMost(1f)
                    smoothMid += (b.mid - smoothMid) * (dt * 9f).coerceAtMost(1f)
                    smoothHigh += (b.high - smoothHigh) * (dt * 11f).coerceAtMost(1f)
                    phase += dt * if (latestPlaying) (3.8f + smoothMid * 2.2f) else 0.7f
                }
                lastNs = ns
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF070913),
                            accent.copy(alpha = 0.20f),
                            Color(0xFF05060D),
                        )
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Фоновый полноэкранный живой спектр
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 140.dp, start = 16.dp, end = 16.dp),
            ) {
                val w = size.width
                val h = size.height
                if (w <= 8f || h <= 8f) return@Canvas
                val barCount = 44
                val gap = 4.dp.toPx()
                val barW = ((w - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)

                for (i in 0 until barCount) {
                    val norm = i.toFloat() / (barCount - 1)
                    val bandVal = when {
                        norm < 0.34f -> smoothBass
                        norm < 0.68f -> smoothMid
                        else -> smoothHigh
                    }
                    val osc = abs(sin(phase + i * 0.34f)) * 0.65f + abs(cos(phase * 0.7f - i * 0.21f)) * 0.35f
                    val amp = if (player.isPlaying) {
                        (0.14f + bandVal * 0.85f + musicEnergy * 0.22f) * (0.35f + 0.65f * osc)
                    } else {
                        0.08f + 0.06f * osc
                    }.coerceIn(0.06f, 1.0f)

                    val bh = h * amp
                    val x = i * (barW + gap)
                    val top = h - bh
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(MaksColors.CyanAccent, MaksColors.LavenderGlow, accent.copy(alpha = 0.45f)),
                            startY = top,
                            endY = h,
                        ),
                        topLeft = Offset(x, top),
                        size = Size(barW, bh),
                        cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Верхняя панель: переключение стиля + закрыть
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xB8121526))
                            .border(1.dp, VisualSheetBorder, RoundedCornerShape(14.dp))
                            .padding(4.dp),
                    ) {
                        PlayerVisualStyle.entries.forEach { st ->
                            val selected = st == visualStyle
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) accent.copy(alpha = 0.28f) else Color.Transparent)
                                    .clickable { onSelectVisualStyle(st) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = st.label,
                                    color = if (selected) Color.White else MaksColors.TextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xB8121526))
                            .border(1.dp, VisualSheetBorder, CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Свернуть визуализатор",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                // Центр: крупный винил / спектр / обложка + инфо
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.76f)
                            .aspectRatio(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (visualStyle == PlayerVisualStyle.SPECTRUM) {
                            SpectrumRadialHaloOverlay(
                                isPlaying = player.isPlaying,
                                audioBands = audioBands,
                                energy = musicEnergy,
                                accent = accent,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        if (visualStyle == PlayerVisualStyle.VINYL) {
                            VinylDiscArtworkContent(
                                isPlaying = player.isPlaying,
                                coverArt = player.coverArt,
                                trackTitle = player.currentTrack?.title,
                                accent = accent,
                                avatarMode = avatarMode,
                                avatarAudioLevel = avatarAudioLevel,
                                showTonearm = true,
                                modifier = Modifier.fillMaxSize(0.95f),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize(0.80f)
                                    .clip(CircleShape)
                                    .background(Color(0xFF14182B))
                                    .border(2.dp, accent.copy(alpha = 0.72f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (player.coverArt != null && !player.coverArt.isRecycled) {
                                    Image(
                                        bitmap = player.coverArt.asImageBitmap(),
                                        contentDescription = player.currentTrack?.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    PlasmaAvatar(
                                        mode = avatarMode,
                                        audioLevel = avatarAudioLevel,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = player.currentTrack?.title ?: "Включите музыку",
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = player.currentTrack?.artist?.ifBlank { "Локальный файл" } ?: player.modeLabel,
                            color = MaksColors.LavenderGlow,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (!activeLyric.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x88101322))
                                .border(1.dp, VisualSheetBorder, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = activeLyric,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Нижний транспорт
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val durMs = player.durationMs.coerceAtLeast(1L)
                    val frac = (player.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable {
                                val nextMs = ((frac + 0.10f).coerceAtMost(0.98f) * durMs).toLong()
                                onSeekTo(nextMs)
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .height(6.dp)
                                .background(Brush.horizontalGradient(listOf(MaksColors.VioletAccent, accent))),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(formatTime(player.positionMs), color = MaksColors.TextMuted, fontSize = 11.sp)
                        Text(formatTime(player.durationMs), color = MaksColors.TextMuted, fontSize = 11.sp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onPrev, modifier = Modifier.size(54.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = "Предыдущий",
                                tint = Color.White,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.25f))
                                .border(2.dp, accent, CircleShape)
                                .clickable { onTogglePlayPause() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (player.isPlaying) "Пауза" else "Играть",
                                tint = Color.White,
                                modifier = Modifier.size(38.dp),
                            )
                        }
                        IconButton(onClick = onNext, modifier = Modifier.size(54.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = "Следующий",
                                tint = Color.White,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        IconButton(onClick = onToggleLike, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = if (player.isCurrentLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = "Лайк",
                                tint = if (player.isCurrentLiked) MaksColors.LikeRose else Color.White,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Шторка настройки музыкального будильника Макса.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MusicAlarmBottomSheet(
    settings: MaksSettingsState,
    canScheduleExact: Boolean,
    accent: Color,
    onSave: (enabled: Boolean, hour: Int, minute: Int, daysMask: Int, source: String, fadeInSec: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var enabled by remember(settings.alarmEnabled) { mutableStateOf(settings.alarmEnabled) }
    var hour by remember(settings.alarmHour) { mutableIntStateOf(settings.alarmHour) }
    var minute by remember(settings.alarmMinute) { mutableIntStateOf(settings.alarmMinute) }
    var daysMask by remember(settings.alarmDaysMask) { mutableIntStateOf(settings.alarmDaysMask) }
    var source by remember(settings.alarmSource) { mutableStateOf(settings.alarmSource) }
    var fadeInSec by remember(settings.alarmFadeInSec) { mutableIntStateOf(settings.alarmFadeInSec) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121526),
        contentColor = MaksColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (enabled) Icons.Rounded.Alarm else Icons.Rounded.AlarmOff,
                        contentDescription = null,
                        tint = if (enabled) accent else MaksColors.TextMuted,
                        modifier = Modifier.size(24.dp),
                    )
                    Column {
                        Text(
                            text = "Музыкальный будильник",
                            color = MaksColors.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = MusicAlarmScheduler.formatDaysSummary(daysMask),
                            color = MaksColors.TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = accent,
                    ),
                )
            }

            // Выбор времени ЧЧ : ММ
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaksColors.SpaceSurface.copy(alpha = 0.72f))
                    .border(1.dp, VisualSheetBorder, RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                TimeStepUnit(
                    value = String.format(Locale.US, "%02d", hour),
                    label = "часы",
                    onDecrement = { hour = (hour + 23) % 24 },
                    onIncrement = { hour = (hour + 1) % 24 },
                )
                Text(
                    text = ":",
                    color = accent,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                TimeStepUnit(
                    value = String.format(Locale.US, "%02d", minute),
                    label = "минуты",
                    onDecrement = { minute = (minute + 55) % 60 },
                    onIncrement = { minute = (minute + 5) % 60 },
                )
            }

            // Быстрые пресеты времени
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(6 to 30, 7 to 0, 7 to 30, 8 to 0, 9 to 0).forEach { (h, m) ->
                    val active = hour == h && minute == m
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) accent.copy(alpha = 0.24f) else MaksColors.SpaceSurfaceElevated)
                            .border(
                                1.dp,
                                if (active) accent.copy(alpha = 0.75f) else MaksColors.SpaceBorder,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                hour = h
                                minute = m
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = MusicAlarmScheduler.formatAlarmTime(h, m),
                            color = if (active) Color.White else MaksColors.TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Дни недели
            Text(
                text = "Дни срабатывания",
                color = MaksColors.TextSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val dayLabels = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
                dayLabels.forEachIndexed { idx, label ->
                    val selected = (daysMask and (1 shl idx)) != 0
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (selected) accent.copy(alpha = 0.26f) else MaksColors.SpaceSurfaceElevated)
                            .border(
                                1.dp,
                                if (selected) accent else MaksColors.SpaceBorder,
                                CircleShape,
                            )
                            .clickable {
                                daysMask = daysMask xor (1 shl idx)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color.White else MaksColors.TextMuted,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }

            // Источник пробуждения
            Text(
                text = "Что включить утром",
                color = MaksColors.TextSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "wave" to "Моя волна",
                    "liked" to "Мне нравится",
                    "last" to "Последний трек",
                ).forEach { (key, title) ->
                    val selected = source == key
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) accent.copy(alpha = 0.25f) else MaksColors.SpaceSurfaceElevated)
                            .border(
                                1.dp,
                                if (selected) accent else MaksColors.SpaceBorder,
                                RoundedCornerShape(12.dp),
                            )
                            .clickable { source = key }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = title,
                            color = if (selected) Color.White else MaksColors.TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }

            // Плавное нарастание громкости
            Text(
                text = "Плавное нарастание звука",
                color = MaksColors.TextSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(15, 30, 45, 60).forEach { sec ->
                    val selected = fadeInSec == sec
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) accent.copy(alpha = 0.25f) else MaksColors.SpaceSurfaceElevated)
                            .border(
                                1.dp,
                                if (selected) accent else MaksColors.SpaceBorder,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable { fadeInSec = sec }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${sec}с",
                            color = if (selected) Color.White else MaksColors.TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !canScheduleExact) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x33FFB74D))
                        .border(1.dp, Color(0x66FFB74D), RoundedCornerShape(12.dp))
                        .clickable {
                            runCatching {
                                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Для точного запуска будильника разрешите «Будильники и напоминания»",
                        color = Color(0xFFFFE0B2),
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Открыть",
                        color = Color(0xFFFFCC80),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaksColors.SpaceSurfaceElevated)
                        .border(1.dp, MaksColors.SpaceBorder, RoundedCornerShape(14.dp))
                        .clickable { onDismiss() }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Закрыть", color = MaksColors.TextSecondary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                }
                Box(
                    modifier = Modifier
                        .weight(1.4f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(accent.copy(alpha = 0.30f))
                        .border(1.dp, accent, RoundedCornerShape(14.dp))
                        .clickable {
                            onSave(enabled, hour, minute, daysMask, source, fadeInSec)
                            onDismiss()
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (enabled) "Сохранить будильник" else "Сохранить (выкл.)",
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun TimeStepUnit(
    value: String,
    label: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(
                onClick = onDecrement,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaksColors.SpaceSurfaceElevated),
            ) {
                Icon(Icons.Rounded.Remove, contentDescription = "Меньше", tint = MaksColors.TextPrimary, modifier = Modifier.size(18.dp))
            }
            Text(
                text = value,
                color = Color.White,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
            )
            IconButton(
                onClick = onIncrement,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaksColors.SpaceSurfaceElevated),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Больше", tint = MaksColors.TextPrimary, modifier = Modifier.size(18.dp))
            }
        }
        Text(text = label, color = MaksColors.TextMuted, fontSize = 11.sp)
    }
}

/**
 * Диалог редактирования тегов трека (название, артист, альбом, жанр) и обложки.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrackMetadataEditorDialog(
    track: LocalTrack,
    existingCoverBitmap: Bitmap?,
    hasOverride: Boolean,
    accent: Color,
    onSave: (title: String, artist: String, album: String, genre: String, pickedCoverUri: Uri?, removeCustomCover: Boolean) -> Unit,
    onResetOverride: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var title by remember(track.id, track.title) { mutableStateOf(track.title) }
    var artist by remember(track.id, track.artist) { mutableStateOf(track.artist) }
    var album by remember(track.id, track.album) { mutableStateOf(track.album) }
    var genre by remember(track.id, track.genre) { mutableStateOf(track.genre) }
    var pickedCoverUri by remember(track.id) { mutableStateOf<Uri?>(null) }
    var removeCustomCover by remember(track.id) { mutableStateOf(false) }

    val pickedPreview by produceState<Bitmap?>(initialValue = null, key1 = pickedCoverUri) {
        val uri = pickedCoverUri
        value = if (uri == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { inp ->
                        BitmapFactory.decodeStream(inp)
                    }
                }.getOrNull()
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            pickedCoverUri = uri
            removeCustomCover = false
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = accent,
        unfocusedBorderColor = MaksColors.SpaceBorder,
        focusedTextColor = MaksColors.TextPrimary,
        unfocusedTextColor = MaksColors.TextPrimary,
        focusedLabelColor = accent,
        unfocusedLabelColor = MaksColors.TextMuted,
        cursorColor = accent,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF13172B),
        titleContentColor = MaksColors.TextPrimary,
        title = {
            Text(
                text = "Теги и обложка",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Превью и кнопки обложки
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val shownBmp = when {
                        removeCustomCover -> null
                        pickedPreview != null && !pickedPreview!!.isRecycled -> pickedPreview
                        existingCoverBitmap != null && !existingCoverBitmap.isRecycled -> existingCoverBitmap
                        else -> null
                    }
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaksColors.SpaceSurfaceElevated)
                            .border(1.dp, VisualSheetBorder, RoundedCornerShape(14.dp))
                            .clickable { imagePicker.launch("image/*") },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (shownBmp != null) {
                            Image(
                                bitmap = shownBmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = MaksColors.TextMuted,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(accent.copy(alpha = 0.20f))
                                .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                                .clickable { imagePicker.launch("image/*") }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Rounded.Image, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Text("Выбрать обложку", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        if (pickedCoverUri != null || hasOverride) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        pickedCoverUri = null
                                        removeCustomCover = true
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaksColors.TextMuted, modifier = Modifier.size(14.dp))
                                Text("Убрать свою обложку", color = MaksColors.TextMuted, fontSize = 11.5.sp)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    label = { Text("Название трека") },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    singleLine = true,
                    label = { Text("Исполнитель") },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it },
                    singleLine = true,
                    label = { Text("Альбом") },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = genre,
                    onValueChange = { genre = it },
                    singleLine = true,
                    label = { Text("Жанр") },
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("Рок", "Поп", "Рэп", "Электроника", "Метал", "Инди").forEach { g ->
                        val active = genre.equals(g, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (active) accent.copy(alpha = 0.24f) else MaksColors.SpaceSurfaceElevated)
                                .border(
                                    1.dp,
                                    if (active) accent else MaksColors.SpaceBorder,
                                    RoundedCornerShape(9.dp),
                                )
                                .clickable { genre = g }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) {
                            Text(g, color = if (active) Color.White else MaksColors.TextSecondary, fontSize = 11.5.sp)
                        }
                    }
                }

                if (hasOverride) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaksColors.SpaceSurfaceElevated)
                            .clickable {
                                onResetOverride()
                                onDismiss()
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.Restore, contentDescription = null, tint = MaksColors.TextSecondary, modifier = Modifier.size(16.dp))
                        Text("Сбросить к исходным тегам файла", color = MaksColors.TextSecondary, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(title, artist, album, genre, pickedCoverUri, removeCustomCover)
                    onDismiss()
                },
            ) {
                Text("Сохранить", color = accent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = MaksColors.TextMuted)
            }
        },
    )
}

internal fun visualStyleIcon(style: PlayerVisualStyle) = when (style) {
    PlayerVisualStyle.CLASSIC -> Icons.Rounded.AutoAwesome
    PlayerVisualStyle.VINYL -> Icons.Rounded.Album
    PlayerVisualStyle.SPECTRUM -> Icons.Rounded.GraphicEq
}
