package com.maks.music.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maks.music.media.LyricLine
import com.maks.music.media.PlayerUiState
import com.maks.music.media.WaveCharacter
import com.maks.music.media.WaveMood
import com.maks.music.media.WaveSettings
import com.maks.music.voice.VoiceEngineState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val GlassSpecularBorder = Brush.verticalGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.22f),
        Color.White.copy(alpha = 0.08f),
        Color.White.copy(alpha = 0.03f),
    )
)

private enum class WaveGlyphType {
    RUSSIAN_P,
    JOY_FLAME,
    WIND_RUNNER,
    POP_STAR,
    ROCK_LIGHTNING,
    HEART_GEM,
    VINYL_TIME,
    SPARK_WAVE,
}

private data class YandexWavePreset(
    val title: String,
    val settings: WaveSettings,
    val domeTopColor: Color,
    val domeCoreColor: Color,
    val glyphLightColor: Color,
    val glyphDeepColor: Color,
    val glyphType: WaveGlyphType,
)

private val YANDEX_WAVE_PRESETS = listOf(
    YandexWavePreset(
        title = "Только на русском",
        settings = WaveSettings(languageFilter = "russian"),
        domeTopColor = Color(0xFFFF2A6D),
        domeCoreColor = Color(0xFF8A0832),
        glyphLightColor = Color(0xFFFF6E9C),
        glyphDeepColor = Color(0xFFD81159),
        glyphType = WaveGlyphType.RUSSIAN_P,
    ),
    YandexWavePreset(
        title = "Радостно на душе",
        settings = WaveSettings(mood = WaveMood.ENERGETIC),
        domeTopColor = Color(0xFFFF7B29),
        domeCoreColor = Color(0xFF9C2D06),
        glyphLightColor = Color(0xFFFFB56B),
        glyphDeepColor = Color(0xFFF25C05),
        glyphType = WaveGlyphType.JOY_FLAME,
    ),
    YandexWavePreset(
        title = "Бежать быстрее ветра",
        settings = WaveSettings(character = WaveCharacter.ALL, mood = WaveMood.ENERGETIC),
        domeTopColor = Color(0xFF5378B5),
        domeCoreColor = Color(0xFF1F3054),
        glyphLightColor = Color(0xFF9EC1FF),
        glyphDeepColor = Color(0xFF476BA8),
        glyphType = WaveGlyphType.WIND_RUNNER,
    ),
    YandexWavePreset(
        title = "Энергичная музыка\nна русском",
        settings = WaveSettings(mood = WaveMood.ENERGETIC, languageFilter = "russian"),
        domeTopColor = Color(0xFF4A6FA5),
        domeCoreColor = Color(0xFF1C2D4A),
        glyphLightColor = Color(0xFF8BB3F4),
        glyphDeepColor = Color(0xFF3B5D94),
        glyphType = WaveGlyphType.RUSSIAN_P,
    ),
    YandexWavePreset(
        title = "Это поп!",
        settings = WaveSettings(genreFilter = "pop"),
        domeTopColor = Color(0xFFE01E84),
        domeCoreColor = Color(0xFF6B093B),
        glyphLightColor = Color(0xFFFF66B5),
        glyphDeepColor = Color(0xFFC81070),
        glyphType = WaveGlyphType.POP_STAR,
    ),
    YandexWavePreset(
        title = "Радостная русская\nпоп-музыка",
        settings = WaveSettings(mood = WaveMood.ENERGETIC, languageFilter = "russian", genreFilter = "pop"),
        domeTopColor = Color(0xFFF07818),
        domeCoreColor = Color(0xFF873905),
        glyphLightColor = Color(0xFFFFB266),
        glyphDeepColor = Color(0xFFE0630A),
        glyphType = WaveGlyphType.JOY_FLAME,
    ),
    YandexWavePreset(
        title = "Русский рок",
        settings = WaveSettings(languageFilter = "russian", genreFilter = "rock"),
        domeTopColor = Color(0xFFE53935),
        domeCoreColor = Color(0xFF6E0E10),
        glyphLightColor = Color(0xFFFF8A80),
        glyphDeepColor = Color(0xFFC62828),
        glyphType = WaveGlyphType.ROCK_LIGHTNING,
    ),
    YandexWavePreset(
        title = "Давно не слушал",
        settings = WaveSettings(character = WaveCharacter.FORGOTTEN),
        domeTopColor = Color(0xFF00ACC1),
        domeCoreColor = Color(0xFF064652),
        glyphLightColor = Color(0xFF84FFFF),
        glyphDeepColor = Color(0xFF00838F),
        glyphType = WaveGlyphType.VINYL_TIME,
    ),
    YandexWavePreset(
        title = "Русский рок:\nдавно не слушал",
        settings = WaveSettings(character = WaveCharacter.FORGOTTEN, languageFilter = "russian", genreFilter = "rock"),
        domeTopColor = Color(0xFFD85A1A),
        domeCoreColor = Color(0xFF632104),
        glyphLightColor = Color(0xFFFFAB73),
        glyphDeepColor = Color(0xFFBF430B),
        glyphType = WaveGlyphType.ROCK_LIGHTNING,
    ),
    YandexWavePreset(
        title = "Любимое",
        settings = WaveSettings(character = WaveCharacter.FAVORITES),
        domeTopColor = Color(0xFFFF3366),
        domeCoreColor = Color(0xFF7A0B2B),
        glyphLightColor = Color(0xFFFF85A2),
        glyphDeepColor = Color(0xFFD81B60),
        glyphType = WaveGlyphType.HEART_GEM,
    ),
    YandexWavePreset(
        title = "Спокойно на душе",
        settings = WaveSettings(mood = WaveMood.CALM),
        domeTopColor = Color(0xFF26A69A),
        domeCoreColor = Color(0xFF0B423D),
        glyphLightColor = Color(0xFF80CBC4),
        glyphDeepColor = Color(0xFF00796B),
        glyphType = WaveGlyphType.SPARK_WAVE,
    ),
    YandexWavePreset(
        title = "Тяжёлый звук",
        settings = WaveSettings(mood = WaveMood.HEAVY, genreFilter = "metal"),
        domeTopColor = Color(0xFF8E24AA),
        domeCoreColor = Color(0xFF380947),
        glyphLightColor = Color(0xFFEA80FC),
        glyphDeepColor = Color(0xFF6A1B9A),
        glyphType = WaveGlyphType.ROCK_LIGHTNING,
    ),
    YandexWavePreset(
        title = "Электронный драйв",
        settings = WaveSettings(mood = WaveMood.ENERGETIC, genreFilter = "electronic"),
        domeTopColor = Color(0xFF00B0FF),
        domeCoreColor = Color(0xFF053B66),
        glyphLightColor = Color(0xFF80D8FF),
        glyphDeepColor = Color(0xFF0077C2),
        glyphType = WaveGlyphType.WIND_RUNNER,
    ),
    YandexWavePreset(
        title = "Русский рэп",
        settings = WaveSettings(languageFilter = "russian", genreFilter = "hip-hop"),
        domeTopColor = Color(0xFFAB47BC),
        domeCoreColor = Color(0xFF42124B),
        glyphLightColor = Color(0xFFE1BEE7),
        glyphDeepColor = Color(0xFF7B1FA2),
        glyphType = WaveGlyphType.RUSSIAN_P,
    ),
    YandexWavePreset(
        title = "Новые открытия",
        settings = WaveSettings(character = WaveCharacter.NEW),
        domeTopColor = Color(0xFF7C4DFF),
        domeCoreColor = Color(0xFF2B1270),
        glyphLightColor = Color(0xFFB388FF),
        glyphDeepColor = Color(0xFF5E35B1),
        glyphType = WaveGlyphType.POP_STAR,
    ),
    YandexWavePreset(
        title = "Моя волна",
        settings = WaveSettings(),
        domeTopColor = Color(0xFF9C27B0),
        domeCoreColor = Color(0xFF3D0C4E),
        glyphLightColor = Color(0xFFEA80FC),
        glyphDeepColor = Color(0xFF7B1FA2),
        glyphType = WaveGlyphType.SPARK_WAVE,
    ),
)

private fun Modifier.fadingEdgeMarquee(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.horizontalGradient(
                0.0f to Color.Transparent,
                0.04f to Color.Black,
                0.92f to Color.Black,
                1.0f to Color.Transparent,
            ),
            blendMode = BlendMode.DstIn,
        )
    }

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun NowPlayingTab(
    player: PlayerUiState,
    accent: Color,
    avatarMode: AvatarMode,
    avatarAudioLevel: Float,
    voiceState: VoiceEngineState,
    alwaysListening: Boolean,
    ttsSpeaking: Boolean,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    onPickMusicFolder: () -> Unit,
    onToggleAlwaysListening: () -> Unit,
    onShutdownApp: () -> Unit,
    onOpenEq: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    onSwitchToCore: () -> Unit,
    onPushToTalk: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleLike: () -> Unit,
    onLikeOnly: () -> Unit,
    onDislike: () -> Unit,
    onToggleShuffle: () -> Unit = {},
    onCycleRepeat: () -> Unit = {},
    onStartWave: (String?) -> Unit,
    onApplyWaveSettings: (WaveSettings) -> Unit = { onStartWave(it.languageFilter) },
    onPlayLiked: () -> Unit,
    onPlayArtist: (String) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var showLyrics by remember { mutableStateOf(false) }
    var showWaveSheet by remember { mutableStateOf(false) }

    LaunchedEffect(player.currentTrack?.id) {
        if (player.currentLyrics.isEmpty()) showLyrics = false
    }

    val durMs = player.durationMs.coerceAtLeast(1L)
    val sliderFraction = if (isDragging) {
        dragFraction
    } else {
        (player.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
    }
    val shownPosMs = if (isDragging) (dragFraction * durMs).toLong() else player.positionMs

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // 1. Верхняя панель
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            PlayerCoreModeSwitch(
                isCoreActive = false,
                onSelectPlayer = {},
                onSelectCore = onSwitchToCore,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = MaksColors.TextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
                if (player.currentLyrics.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showLyrics = !showLyrics
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Notes,
                            contentDescription = "Текст песни",
                            tint = if (showLyrics) accent else MaksColors.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                IconButton(onClick = onOpenEq, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = "EQ Studio",
                        tint = if (player.eqEnabled && (player.eqPresetIndex != 0 || player.bassBoostEnabled)) {
                            MaksColors.LavenderGlow
                        } else {
                            MaksColors.TextSecondary
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onToggleAlwaysListening, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (alwaysListening) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        contentDescription = "Голосовой режим",
                        tint = if (alwaysListening) MaksColors.CyanAccent else MaksColors.TextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onShutdownApp, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.PowerSettingsNew,
                        contentDescription = "Выключить Макса",
                        tint = MaksColors.LikeRose,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // 2. Верхний блок плеера: обложка + название трека + ползунок + кнопки управления (сдвинуты вверх, без визуализатора)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showLyrics && player.currentLyrics.isNotEmpty()) {
                SyncedLyricsPanel(
                    lyrics = player.currentLyrics,
                    positionMs = shownPosMs,
                    accent = accent,
                    onSeekTo = { ms ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSeekTo(ms)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(186.dp),
                )
            } else {
                CircularArtworkDial(
                    progress = sliderFraction,
                    isPlaying = player.isPlaying,
                    accent = accent,
                    coverArt = player.coverArt,
                    trackTitle = player.currentTrack?.title,
                    avatarMode = avatarMode,
                    avatarAudioLevel = avatarAudioLevel,
                    onTapOrb = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPushToTalk()
                    },
                    onDoubleTapLike = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLikeOnly()
                    },
                    onSwipeNext = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onNext()
                    },
                    onSwipePrev = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPrev()
                    },
                    modifier = Modifier
                        .widthIn(max = 192.dp)
                        .fillMaxWidth(0.54f)
                        .aspectRatio(1f),
                )
            }

            // Название трека + Кликабельный Артист сразу под обложкой
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = player.currentTrack?.title ?: "Включите Мою волну",
                    color = MaksColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .fillMaxWidth()
                        .fadingEdgeMarquee()
                        .basicMarquee(
                            iterations = Int.MAX_VALUE,
                            initialDelayMillis = 2200,
                            velocity = 34.dp,
                        ),
                )
                Spacer(Modifier.height(2.dp))
                val curTrack = player.currentTrack
                if (curTrack != null && curTrack.artist.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .fadingEdgeMarquee()
                            .basicMarquee(
                                iterations = Int.MAX_VALUE,
                                initialDelayMillis = 2800,
                                velocity = 30.dp,
                            ),
                    ) {
                        Text(
                            text = curTrack.artist,
                            color = MaksColors.LavenderGlow.copy(alpha = 0.92f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onPlayArtist(curTrack.artist)
                                }
                                .padding(horizontal = 4.dp),
                        )
                        if (curTrack.album.isNotBlank()) {
                            Text(
                                text = "· ${curTrack.album}",
                                color = MaksColors.TextMuted,
                                fontSize = 13.sp,
                                maxLines = 1,
                            )
                        }
                    }
                } else {
                    Text(
                        text = if (curTrack != null) "Локальный файл" else "Нажмите Play или выберите волну ниже",
                        color = MaksColors.TextMuted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!hasAudioPermission || player.libraryCount == 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaksColors.SpaceSurface.copy(alpha = 0.85f))
                        .border(1.dp, GlassSpecularBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (!hasAudioPermission) "Нет доступа к музыке" else "Треки не найдены",
                        color = MaksColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!hasAudioPermission) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaksColors.VioletAccent)
                                .clickable { onRequestAudioPermission() }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text("Разрешить", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaksColors.SpaceSurfaceElevated)
                            .border(1.dp, GlassSpecularBorder, RoundedCornerShape(10.dp))
                            .clickable { onPickMusicFolder() }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text("Папка", color = MaksColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Компактный ползунок перемотки (визуализатор убран)
            Column(
                modifier = Modifier.fillMaxWidth(),
            ) {
                SlimNeonSeekBar(
                    fraction = sliderFraction,
                    accent = accent,
                    onDragFraction = { frac ->
                        isDragging = true
                        dragFraction = frac
                    },
                    onCommitFraction = { frac ->
                        isDragging = false
                        onSeekTo((frac * durMs).toLong())
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(formatTime(shownPosMs), color = MaksColors.TextMuted, fontSize = 11.sp)
                    Text(formatTime(player.durationMs), color = MaksColors.TextMuted, fontSize = 11.sp)
                }
            }

            // Кнопки управления воспроизведением сдвинуты вверх сразу под ползунок
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HardwareCircleButton(
                    icon = Icons.Rounded.ThumbDownOffAlt,
                    contentDescription = "Не нравится",
                    size = 44.dp,
                    iconSize = 20.dp,
                    active = false,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onDislike()
                    },
                )
                HardwareCircleButton(
                    icon = Icons.Rounded.SkipPrevious,
                    contentDescription = "Предыдущий",
                    size = 48.dp,
                    iconSize = 24.dp,
                    active = false,
                    onClick = onPrev,
                )
                PlayPauseGlowOrb(
                    isPlaying = player.isPlaying,
                    accent = accent,
                    onClick = onTogglePlayPause,
                )
                HardwareCircleButton(
                    icon = Icons.Rounded.SkipNext,
                    contentDescription = "Следующий",
                    size = 48.dp,
                    iconSize = 24.dp,
                    active = false,
                    onClick = onNext,
                )
                AnimatedLikeButton(
                    isLiked = player.isCurrentLiked,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleLike()
                    },
                )
            }
        }

        // 3. Бесконечная карусель выбора «Моей волны» в стиле Яндекс Музыки (между кнопками управления и нижней панелью)
        InfiniteYandexWaveCarousel(
            currentSettings = player.waveSettings,
            onSelectPreset = { preset ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onApplyWaveSettings(preset.settings)
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp),
        )

        // 4. Плашка «Далее: …» + нижняя сдвоенная панель «Моя волна | Избранное»
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val nextTrack = player.queue.getOrNull(player.currentIndex + 1)
            if (nextTrack != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaksColors.SpaceSurface.copy(alpha = 0.62f))
                        .border(1.dp, GlassSpecularBorder, RoundedCornerShape(12.dp))
                        .clickable { onOpenQueue() }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Далее:",
                        color = MaksColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "${nextTrack.artist.ifBlank { "Локальный файл" }} — ${nextTrack.title}",
                        color = MaksColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaksColors.SpaceSurface.copy(alpha = 0.85f))
                    .border(1.dp, GlassSpecularBorder, RoundedCornerShape(18.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showWaveSheet = true
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaksColors.LavenderGlow,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = player.waveSettings.displayLabel(),
                        color = MaksColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(22.dp)
                        .background(Color.White.copy(alpha = 0.12f))
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPlayLiked()
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = MaksColors.LikeRose,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Избранное",
                        color = MaksColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (showWaveSheet) {
        WaveSettingsBottomSheet(
            initialSettings = player.waveSettings,
            accent = accent,
            onDismiss = { showWaveSheet = false },
            onApply = { newSettings ->
                showWaveSheet = false
                onApplyWaveSettings(newSettings)
            },
        )
    }
}

@Composable
private fun InfiniteYandexWaveCarousel(
    currentSettings: WaveSettings,
    onSelectPreset: (YandexWavePreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val presets = YANDEX_WAVE_PRESETS
    val count = presets.size
    val startIndex = remember {
        val mid = Int.MAX_VALUE / 2
        mid - (mid % count)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = startIndex)

    LazyRow(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy((-6).dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        items(
            count = Int.MAX_VALUE,
            key = { it },
        ) { globalIndex ->
            val preset = presets[globalIndex % count]
            val isSelected = currentSettings == preset.settings

            // Вычисляем положение элемента относительно центра экрана для дуги как в Яндекс Музыке
            val normDistance by remember(globalIndex) {
                derivedStateOf {
                    val layoutInfo = listState.layoutInfo
                    val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == globalIndex }
                    if (itemInfo == null || layoutInfo.viewportEndOffset <= 0) {
                        0.6f
                    } else {
                        val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) * 0.5f
                        val itemCenter = itemInfo.offset + itemInfo.size * 0.5f
                        val halfSpan = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(1) * 0.52f
                        (abs(itemCenter - viewportCenter) / halfSpan).coerceIn(0f, 1.25f)
                    }
                }
            }

            val arcDropDp = (normDistance * normDistance * 16f).coerceIn(0f, 22f)
            val cardScale = (1.05f - normDistance * 0.13f).coerceIn(0.86f, 1.05f)
            val cardAlpha = (1.0f - normDistance * 0.25f).coerceIn(0.68f, 1.0f)

            YandexWaveOrbCard(
                preset = preset,
                isSelected = isSelected,
                modifier = Modifier
                    .width(126.dp)
                    .height(144.dp)
                    .graphicsLayer {
                        translationY = arcDropDp.dp.toPx()
                        scaleX = cardScale
                        scaleY = cardScale
                        alpha = cardAlpha
                    }
                    .clickable { onSelectPreset(preset) },
            )
        }
    }
}

@Composable
private fun YandexWaveOrbCard(
    preset: YandexWavePreset,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.TopCenter,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas

            val sphereRadius = w * 0.52f
            val sphereCenter = Offset(w * 0.5f, h * 0.67f)

            // Внешнее мягкое свечение сферы
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to preset.domeTopColor.copy(alpha = if (isSelected) 0.50f else 0.30f),
                    0.68f to preset.domeCoreColor.copy(alpha = 0.16f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.5f, h * 0.54f),
                    radius = sphereRadius * 1.18f,
                ),
                radius = sphereRadius * 1.18f,
                center = Offset(w * 0.5f, h * 0.54f),
            )

            // Тело 3D-купола волны (яркая верхушка, переходящая в глубокую тень снизу)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to preset.domeTopColor.copy(alpha = 0.96f),
                    0.48f to preset.domeCoreColor.copy(alpha = 0.94f),
                    0.85f to Color(0xFF07080F).copy(alpha = 0.96f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.48f, h * 0.43f),
                    radius = sphereRadius * 1.08f,
                ),
                radius = sphereRadius,
                center = sphereCenter,
            )

            // Внутренний блик на макушке сферы
            drawCircle(
                brush = Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = if (isSelected) 0.48f else 0.24f),
                    0.32f to preset.domeTopColor.copy(alpha = 0.22f),
                    0.75f to Color.Transparent,
                    startY = sphereCenter.y - sphereRadius,
                    endY = sphereCenter.y + sphereRadius * 0.5f,
                ),
                radius = sphereRadius * 0.98f,
                center = sphereCenter,
                style = Stroke(width = if (isSelected) 2.2.dp.toPx() else 1.1.dp.toPx()),
            )

            //Затемнение самого низа сферы, чтобы она плавно растворялась в фоне как в Яндекс Музыке
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.62f to Color.Transparent,
                    0.88f to Color.Black.copy(alpha = 0.72f),
                    1.0f to Color.Black,
                ),
                topLeft = Offset(0f, 0f),
                size = Size(w, h),
            )

            // Объёмная 3D-эмблема на вершине сферы
            drawWavePresetGlyph(
                type = preset.glyphType,
                lightColor = preset.glyphLightColor,
                deepColor = preset.glyphDeepColor,
                center = Offset(w * 0.5f, h * 0.22f),
                glyphRadius = w * 0.19f,
            )
        }

        // Текст пресета внутри верхней половины светящейся сферы
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 56.dp, start = 8.dp, end = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = preset.title,
                color = Color.White,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (isSelected) {
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
        }
    }
}

private fun DrawScope.drawWavePresetGlyph(
    type: WaveGlyphType,
    lightColor: Color,
    deepColor: Color,
    center: Offset,
    glyphRadius: Float,
) {
    val r = glyphRadius
    val cx = center.x
    val cy = center.y

    val fillBrush = Brush.linearGradient(
        colors = listOf(lightColor, deepColor),
        start = Offset(cx - r, cy - r),
        end = Offset(cx + r, cy + r),
    )
    val rimBrush = Brush.linearGradient(
        colors = listOf(Color.White.copy(alpha = 0.72f), lightColor.copy(alpha = 0.25f)),
        start = Offset(cx - r, cy - r),
        end = Offset(cx + r, cy + r),
    )

    // Мягкий ореол позади 3D-фигурки
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to lightColor.copy(alpha = 0.45f),
            1.0f to Color.Transparent,
            center = center,
            radius = r * 1.45f,
        ),
        radius = r * 1.45f,
        center = center,
    )

    val path = Path()
    when (type) {
        WaveGlyphType.RUSSIAN_P -> {
            // Стилизованная объёмная буква «Р» как в Яндекс Музыке
            path.moveTo(cx - r * 0.65f, cy + r * 0.90f)
            path.lineTo(cx - r * 0.50f, cy - r * 0.85f)
            path.lineTo(cx + r * 0.25f, cy - r * 0.85f)
            path.cubicTo(
                cx + r * 0.95f, cy - r * 0.85f,
                cx + r * 0.95f, cy + r * 0.18f,
                cx + r * 0.20f, cy + r * 0.20f,
            )
            path.lineTo(cx - r * 0.12f, cy + r * 0.20f)
            path.lineTo(cx - r * 0.08f, cy + r * 0.90f)
            path.close()
        }

        WaveGlyphType.JOY_FLAME -> {
            // Солнечный всплеск / пламя («Радостно на душе»)
            path.moveTo(cx - r * 0.75f, cy + r * 0.75f)
            path.lineTo(cx - r * 0.35f, cy + r * 0.15f)
            path.lineTo(cx - r * 0.70f, cy - r * 0.25f)
            path.lineTo(cx - r * 0.15f, cy - r * 0.15f)
            path.lineTo(cx - r * 0.05f, cy - r * 0.95f)
            path.lineTo(cx + r * 0.32f, cy - r * 0.25f)
            path.lineTo(cx + r * 0.82f, cy - r * 0.80f)
            path.cubicTo(
                cx + r * 0.95f, cy + r * 0.10f,
                cx + r * 0.72f, cy + r * 0.75f,
                cx + r * 0.45f, cy + r * 0.78f,
            )
            path.close()
        }

        WaveGlyphType.WIND_RUNNER -> {
            // Силуэт стремительного движения («Бежать быстрее ветра»)
            path.moveTo(cx - r * 0.85f, cy - r * 0.45f)
            path.lineTo(cx + r * 0.15f, cy - r * 0.22f)
            path.lineTo(cx + r * 0.75f, cy - r * 0.72f)
            path.lineTo(cx + r * 0.38f, cy + r * 0.05f)
            path.lineTo(cx + r * 0.85f, cy + r * 0.78f)
            path.lineTo(cx + r * 0.10f, cy + r * 0.42f)
            path.lineTo(cx - r * 0.48f, cy + r * 0.88f)
            path.lineTo(cx - r * 0.18f, cy + r * 0.10f)
            path.close()
        }

        WaveGlyphType.POP_STAR -> {
            // 4-лучевая асимметричная поп-звезда («Это поп!»)
            path.moveTo(cx, cy - r * 0.95f)
            path.quadraticTo(cx + r * 0.22f, cy - r * 0.22f, cx + r * 0.92f, cy - r * 0.35f)
            path.quadraticTo(cx + r * 0.32f, cy + r * 0.15f, cx + r * 0.75f, cy + r * 0.85f)
            path.quadraticTo(cx + r * 0.05f, cy + r * 0.38f, cx - r * 0.68f, cy + r * 0.82f)
            path.quadraticTo(cx - r * 0.28f, cy + r * 0.10f, cx - r * 0.88f, cy - r * 0.42f)
            path.quadraticTo(cx - r * 0.20f, cy - r * 0.25f, cx, cy - r * 0.95f)
            path.close()
        }

        WaveGlyphType.ROCK_LIGHTNING -> {
            // Острая рок-молния («Русский рок», «Тяжёлый звук»)
            path.moveTo(cx + r * 0.22f, cy - r * 0.98f)
            path.lineTo(cx - r * 0.68f, cy + r * 0.08f)
            path.lineTo(cx - r * 0.06f, cy + r * 0.08f)
            path.lineTo(cx - r * 0.32f, cy + r * 0.96f)
            path.lineTo(cx + r * 0.72f, cy - r * 0.14f)
            path.lineTo(cx + r * 0.08f, cy - r * 0.14f)
            path.close()
        }

        WaveGlyphType.HEART_GEM -> {
            // Объёмное сердце («Любимое»)
            path.moveTo(cx, cy + r * 0.86f)
            path.cubicTo(
                cx - r * 1.05f, cy + r * 0.18f,
                cx - r * 0.92f, cy - r * 0.85f,
                cx, cy - r * 0.28f,
            )
            path.cubicTo(
                cx + r * 0.92f, cy - r * 0.85f,
                cx + r * 1.05f, cy + r * 0.18f,
                cx, cy + r * 0.86f,
            )
            path.close()
        }

        WaveGlyphType.VINYL_TIME -> {
            // Динамичная спираль времени («Давно не слушал»)
            path.moveTo(cx - r * 0.78f, cy + r * 0.55f)
            path.cubicTo(
                cx - r * 0.95f, cy - r * 0.55f,
                cx + r * 0.15f, cy - r * 1.05f,
                cx + r * 0.78f, cy - r * 0.35f,
            )
            path.cubicTo(
                cx + r * 1.02f, cy + r * 0.42f,
                cx + r * 0.18f, cy + r * 0.98f,
                cx - r * 0.45f, cy + r * 0.72f,
            )
            path.close()
        }

        WaveGlyphType.SPARK_WAVE -> {
            // Сияющая искра «Моей волны»
            path.moveTo(cx, cy - r * 0.98f)
            path.quadraticTo(cx + r * 0.16f, cy - r * 0.16f, cx + r * 0.96f, cy)
            path.quadraticTo(cx + r * 0.16f, cy + r * 0.16f, cx, cy + r * 0.98f)
            path.quadraticTo(cx - r * 0.16f, cy + r * 0.16f, cx - r * 0.96f, cy)
            path.quadraticTo(cx - r * 0.16f, cy - r * 0.16f, cx, cy - r * 0.98f)
            path.close()
        }
    }

    drawPath(path = path, brush = fillBrush, style = Fill)
    drawPath(
        path = path,
        brush = rimBrush,
        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

@Composable
private fun SyncedLyricsPanel(
    lyrics: List<LyricLine>,
    positionMs: Long,
    accent: Color,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val hasTimings = remember(lyrics) { lyrics.any { it.timeMs >= 0L } }

    val activeIndex = remember(lyrics, positionMs, hasTimings) {
        if (!hasTimings) -1
        else lyrics.indexOfLast { it.timeMs in 0L..positionMs }
    }

    LaunchedEffect(activeIndex) {
        if (activeIndex >= 0) {
            listState.animateScrollToItem((activeIndex - 1).coerceAtLeast(0))
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(MaksColors.SpaceSurface.copy(alpha = 0.78f))
            .border(1.dp, GlassSpecularBorder, RoundedCornerShape(24.dp)),
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(lyrics) { idx, line ->
                val isCurrent = idx == activeIndex
                Text(
                    text = line.text,
                    color = when {
                        isCurrent -> Color.White
                        hasTimings && idx < activeIndex -> MaksColors.TextMuted.copy(alpha = 0.55f)
                        else -> MaksColors.TextSecondary.copy(alpha = 0.80f)
                    },
                    fontSize = if (isCurrent) 17.sp else 14.sp,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isCurrent) accent.copy(alpha = 0.14f) else Color.Transparent)
                        .clickable(enabled = line.timeMs >= 0L) { onSeekTo(line.timeMs) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WaveSettingsBottomSheet(
    initialSettings: WaveSettings,
    accent: Color,
    onDismiss: () -> Unit,
    onApply: (WaveSettings) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var character by remember(initialSettings) { mutableStateOf(initialSettings.character) }
    var mood by remember(initialSettings) { mutableStateOf(initialSettings.mood) }
    var lang by remember(initialSettings) { mutableStateOf(initialSettings.languageFilter) }
    var genre by remember(initialSettings) { mutableStateOf(initialSettings.genreFilter) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF121526),
        contentColor = MaksColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Настройка «Моей волны»",
                color = MaksColors.TextPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Характер", color = MaksColors.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WaveCharacter.entries.forEach { item ->
                        WaveChoiceChip(
                            label = item.label,
                            selected = character == item,
                            accent = accent,
                            onClick = { character = item },
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Настроение", color = MaksColors.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WaveMood.entries.forEach { item ->
                        WaveChoiceChip(
                            label = item.label,
                            selected = mood == item,
                            accent = accent,
                            onClick = { mood = item },
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Язык", color = MaksColors.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(null to "Любой", "russian" to "Русский", "not-russian" to "Зарубежный").forEach { (code, label) ->
                        WaveChoiceChip(
                            label = label,
                            selected = lang == code,
                            accent = accent,
                            onClick = { lang = code },
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Жанр", color = MaksColors.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        null to "Любой",
                        "rock" to "Рок",
                        "electronic" to "Электроника",
                        "pop" to "Поп",
                        "hip-hop" to "Рэп",
                        "metal" to "Метал",
                        "indie" to "Инди",
                        "jazz" to "Джаз",
                        "classical" to "Классика",
                    ).forEach { (slug, gLabel) ->
                        WaveChoiceChip(
                            label = gLabel,
                            selected = genre == slug,
                            accent = accent,
                            onClick = { genre = slug },
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(MaksColors.VioletAccent, accent)))
                    .clickable {
                        onApply(WaveSettings(character = character, mood = mood, languageFilter = lang, genreFilter = genre))
                    }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Запустить волну",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun WaveChoiceChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else MaksColors.SpaceSurface)
            .border(
                1.dp,
                if (selected) accent else MaksColors.SpaceBorder,
                RoundedCornerShape(12.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else MaksColors.TextMuted,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun AnimatedLikeButton(
    isLiked: Boolean,
    onClick: () -> Unit,
) {
    val heartScale = remember { Animatable(1f) }
    val ringProgress = remember { Animatable(0f) }

    LaunchedEffect(isLiked) {
        if (isLiked) {
            launch {
                heartScale.snapTo(1f)
                heartScale.animateTo(1.28f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium))
                heartScale.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessLow))
            }
            launch {
                ringProgress.snapTo(0.05f)
                ringProgress.animateTo(1f, tween(420))
                ringProgress.snapTo(0f)
            }
        }
    }

    Box(
        modifier = Modifier.size(44.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (ringProgress.value > 0.01f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val p = ringProgress.value
                val radius = (size.minDimension * 0.22f) + (size.minDimension * 0.30f * p)
                drawCircle(
                    color = MaksColors.LikeRose.copy(alpha = (1f - p) * 0.65f),
                    radius = radius,
                    style = Stroke(width = (2.5.dp.toPx() * (1f - p * 0.5f))),
                )
            }
        }
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaksColors.SpaceSurface)
                .border(1.dp, if (isLiked) MaksColors.LikeRose.copy(alpha = 0.45f) else MaksColors.SpaceBorder, CircleShape),
        ) {
            Icon(
                imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "Нравится",
                tint = if (isLiked) MaksColors.LikeRose else MaksColors.TextSecondary,
                modifier = Modifier
                    .size(20.dp)
                    .scale(heartScale.value),
            )
        }
    }
}

@Composable
private fun CircularArtworkDial(
    progress: Float,
    isPlaying: Boolean,
    accent: Color,
    coverArt: Bitmap?,
    trackTitle: String?,
    avatarMode: AvatarMode,
    avatarAudioLevel: Float,
    onTapOrb: () -> Unit,
    onDoubleTapLike: () -> Unit,
    onSwipeNext: () -> Unit,
    onSwipePrev: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestNext by rememberUpdatedState(onSwipeNext)
    val latestPrev by rememberUpdatedState(onSwipePrev)
    val latestDoubleTap by rememberUpdatedState(onDoubleTapLike)
    val latestTapOrb by rememberUpdatedState(onTapOrb)

    var rawDragX by remember { mutableFloatStateOf(0f) }
    var showLikeBurst by remember { mutableStateOf(false) }

    LaunchedEffect(showLikeBurst) {
        if (showLikeBurst) {
            delay(650L)
            showLikeBurst = false
        }
    }

    val artworkScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.88f,
        animationSpec = spring(
            dampingRatio = 0.65f,
            stiffness = Spring.StiffnessLow,
        ),
        label = "artwork_breathing_scale",
    )

    val glowAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.35f,
        animationSpec = tween(420),
        label = "artwork_glow_alpha",
    )

    val animatedOffsetX by animateFloatAsState(
        targetValue = rawDragX.coerceIn(-120f, 120f),
        animationSpec = tween(durationMillis = if (rawDragX == 0f) 220 else 0),
        label = "artwork_swipe_offset",
    )

    Box(
        modifier = modifier.pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart = { rawDragX = 0f },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    rawDragX += dragAmount
                },
                onDragEnd = {
                    val thresholdPx = 56.dp.toPx()
                    when {
                        rawDragX <= -thresholdPx -> latestNext()
                        rawDragX >= thresholdPx -> latestPrev()
                    }
                    rawDragX = 0f
                },
                onDragCancel = { rawDragX = 0f },
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = size.minDimension
            if (minDim <= 8f) return@Canvas

            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val center = Offset(cx, cy)

            val outerTickR = minDim * 0.485f
            val innerTickR = minDim * 0.462f
            val ringR = minDim * 0.422f

            drawCircle(
                brush = Brush.radialGradient(
                    0.50f to accent.copy(alpha = 0.24f * glowAlpha),
                    0.78f to MaksColors.VioletAccent.copy(alpha = 0.12f * glowAlpha),
                    1.0f to Color.Transparent,
                    center = center,
                    radius = minDim * 0.498f,
                ),
                radius = minDim * 0.498f,
                center = center,
            )

            val ticks = 60
            for (i in 0 until ticks) {
                val deg = -90f + (i.toFloat() / ticks) * 360f
                val rad = deg * (PI.toFloat() / 180f)
                val isMajor = i % 5 == 0
                val rIn = if (isMajor) innerTickR - 2.dp.toPx() else innerTickR
                drawLine(
                    color = if (isMajor) Color(0x36FFFFFF) else Color(0x18FFFFFF),
                    start = Offset(cx + cos(rad) * rIn, cy + sin(rad) * rIn),
                    end = Offset(cx + cos(rad) * outerTickR, cy + sin(rad) * outerTickR),
                    strokeWidth = if (isMajor) 1.3.dp.toPx() else 0.9.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            drawCircle(
                color = Color(0xFF1A1E32),
                radius = ringR,
                center = center,
                style = Stroke(width = 3.dp.toPx()),
            )

            val sweep = (progress.coerceIn(0f, 1f) * 360f).coerceAtLeast(if (progress > 0f) 4f else 0f)
            if (sweep > 0.5f) {
                val arcTopLeft = Offset(cx - ringR, cy - ringR)
                val arcSize = Size(ringR * 2f, ringR * 2f)
                val arcBrush = Brush.linearGradient(
                    colors = listOf(MaksColors.LavenderGlow, MaksColors.VioletAccent, accent),
                    start = Offset(cx - ringR, cy - ringR),
                    end = Offset(cx + ringR, cy + ringR),
                )
                drawArc(
                    brush = arcBrush,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    alpha = 0.34f * glowAlpha,
                    style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    brush = arcBrush,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round),
                )

                val tipRad = (-90f + sweep) * (PI.toFloat() / 180f)
                val tipPos = Offset(cx + cos(tipRad) * ringR, cy + sin(tipRad) * ringR)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.72f), Color.Transparent),
                        center = tipPos,
                        radius = 12.dp.toPx(),
                    ),
                    radius = 12.dp.toPx(),
                    center = tipPos,
                )
                drawCircle(
                    color = Color.White,
                    radius = 3.8.dp.toPx(),
                    center = tipPos,
                )
            }
        }

        Box(
            modifier = Modifier
                .offset { IntOffset((animatedOffsetX * 0.45f).roundToInt(), 0) }
                .scale(artworkScale)
                .fillMaxSize(0.75f)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0xFF14182B), Color(0xFF0A0C16))
                    )
                )
                .border(1.dp, GlassSpecularBorder, CircleShape)
                .pointerInput(coverArt != null) {
                    detectTapGestures(
                        onDoubleTap = {
                            showLikeBurst = true
                            latestDoubleTap()
                        },
                        onTap = {
                            if (coverArt == null) latestTapOrb()
                        },
                    )
                },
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

            AnimatedVisibility(
                visible = showLikeBurst,
                enter = scaleIn(initialScale = 0.4f, animationSpec = tween(180)) + fadeIn(tween(150)),
                exit = scaleOut(targetScale = 1.25f, animationSpec = tween(260)) + fadeOut(tween(240)),
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color(0x880B0D18)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = MaksColors.LikeRose,
                        modifier = Modifier.size(40.dp),
                    )
                }
            }
        }

        if (coverArt != null && !coverArt.isRecycled) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(14.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color(0xE00A0C16))
                    .border(1.dp, GlassSpecularBorder, CircleShape)
                    .clickable { onTapOrb() },
                contentAlignment = Alignment.Center,
            ) {
                PlasmaAvatar(
                    mode = avatarMode,
                    audioLevel = avatarAudioLevel,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun SlimNeonSeekBar(
    fraction: Float,
    accent: Color,
    onDragFraction: (Float) -> Unit,
    onCommitFraction: (Float) -> Unit,
) {
    val latestDrag by rememberUpdatedState(onDragFraction)
    val latestCommit by rememberUpdatedState(onCommitFraction)
    var currentDrag by remember { mutableFloatStateOf(fraction) }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) {
                        val f = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        latestCommit(f)
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = { latestCommit(currentDrag) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (size.width > 0) {
                            currentDrag = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            latestDrag(currentDrag)
                        }
                    },
                )
            },
    ) {
        val w = size.width
        val h = size.height
        if (w <= 4f || h <= 4f) return@Canvas

        val cy = h * 0.5f
        val pad = 7.dp.toPx()
        val startX = pad
        val endX = w - pad
        val span = (endX - startX).coerceAtLeast(1f)
        val thumbX = startX + fraction.coerceIn(0f, 1f) * span

        drawLine(
            color = Color(0xFF1F2338),
            start = Offset(startX, cy),
            end = Offset(endX, cy),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round,
        )

        if (thumbX > startX) {
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(MaksColors.VioletAccent, MaksColors.LavenderGlow, accent),
                    startX = startX,
                    endX = thumbX.coerceAtLeast(startX + 1f),
                ),
                start = Offset(startX, cy),
                end = Offset(thumbX, cy),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }

        val glowR = 11.dp.toPx()
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(MaksColors.LavenderGlow.copy(alpha = 0.65f), Color.Transparent),
                center = Offset(thumbX, cy),
                radius = glowR,
            ),
            radius = glowR,
            center = Offset(thumbX, cy),
        )
        drawCircle(
            color = Color.White,
            radius = 4.2.dp.toPx(),
            center = Offset(thumbX, cy),
        )
    }
}