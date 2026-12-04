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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        val availW = maxWidth
        val availH = maxHeight
        val isCompactHeight = availH < 660.dp

        // 1. Увеличенная обложка (+38..48% относительно прежнего размера) с адаптацией под экран
        val artworkSizeDp = minOf(
            availW * 0.72f,
            (availH * 0.315f).coerceIn(208.dp, 278.dp),
        )

        // 2. Адаптивно увеличенные кнопки управления, гармонирующие с крупной обложкой
        val playOrbSize = (availH * 0.096f).coerceIn(76.dp, 84.dp)
        val playIconSize = (playOrbSize * 0.475f).coerceIn(36.dp, 40.dp)
        val skipBtnSize = (availH * 0.068f).coerceIn(52.dp, 58.dp)
        val skipIconSize = (skipBtnSize * 0.50f).coerceIn(26.dp, 29.dp)
        val sideBtnSize = (availH * 0.058f).coerceIn(46.dp, 50.dp)
        val sideIconSize = (sideBtnSize * 0.46f).coerceIn(21.dp, 23.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = if (isCompactHeight) 4.dp else 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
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

            Spacer(Modifier.height(if (isCompactHeight) 2.dp else 4.dp))

            // 2. Верхний блок плеера: увеличенная обложка + название трека + ползунок + крупные кнопки управления
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 3.dp else 5.dp),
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
                            .height(artworkSizeDp),
                    )
                } else {
                    CircularArtworkDial(
                        progress = sliderFraction,
                        isPlaying = player.isPlaying,
                        accent = accent,
                        coverArt = player.coverArt,
                        trackKey = player.currentTrack?.id ?: player.currentTrack?.title,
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
                            .size(artworkSizeDp)
                            .aspectRatio(1f),
                    )
                }

                // Название трека + Кликабельный Артист сразу под обложкой (без перекрытия)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = player.currentTrack?.title ?: "Включите Мою волну",
                        color = MaksColors.TextPrimary,
                        fontSize = 21.sp,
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
                                color = MaksColors.LavenderGlow.copy(alpha = 0.94f),
                                fontSize = 13.5.sp,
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
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = if (curTrack != null) "Локальный файл" else "Нажмите Play или выберите волну ниже",
                            color = MaksColors.TextMuted,
                            fontSize = 13.5.sp,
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
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = when {
                                !hasAudioPermission -> "Нет доступа к музыке"
                                player.isScanning -> "Сканирую медиатеку..."
                                else -> "Треки не найдены"
                            },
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

                // Компактный ползунок перемотки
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
                        Text(formatTime(shownPosMs), color = MaksColors.TextMuted, fontSize = 11.5.sp)
                        Text(formatTime(player.durationMs), color = MaksColors.TextMuted, fontSize = 11.5.sp)
                    }
                }

                // Увеличенные кнопки управления воспроизведением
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
                        size = sideBtnSize,
                        iconSize = sideIconSize,
                        active = false,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onDislike()
                        },
                    )
                    HardwareCircleButton(
                        icon = Icons.Rounded.SkipPrevious,
                        contentDescription = "Предыдущий",
                        size = skipBtnSize,
                        iconSize = skipIconSize,
                        active = false,
                        onClick = onPrev,
                    )
                    PlayPauseGlowOrb(
                        isPlaying = player.isPlaying,
                        accent = accent,
                        size = playOrbSize,
                        iconSize = playIconSize,
                        onClick = onTogglePlayPause,
                    )
                    HardwareCircleButton(
                        icon = Icons.Rounded.SkipNext,
                        contentDescription = "Следующий",
                        size = skipBtnSize,
                        iconSize = skipIconSize,
                        active = false,
                        onClick = onNext,
                    )
                    AnimatedLikeButton(
                        isLiked = player.isCurrentLiked,
                        size = sideBtnSize,
                        iconSize = sideIconSize,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleLike()
                        },
                    )
                }
            }

            // Минимальный контролируемый отступ, объединяющий блок управления и 3D-карусель в единую композицию без пустоты
            Spacer(Modifier.height(if (isCompactHeight) 2.dp else 4.dp))

            // 3. Расширенная область 3D-карусели жанров «Моей волны» (занимает свободное вертикальное пространство)
            Wave3dCarouselScene(
                currentSettings = player.waveSettings,
                onSelectSettings = { newSettings ->
                    onApplyWaveSettings(newSettings)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .heightIn(min = 212.dp, max = 330.dp),
            )

            Spacer(Modifier.height(if (isCompactHeight) 2.dp else 4.dp))

            // 4. Сохранённые нижние панели: плашка «Далее: …» + сдвоенная панель «Моя волна | Избранное»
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
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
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
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        if (ringProgress.value > 0.01f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val p = ringProgress.value
                val radius = (this.size.minDimension * 0.22f) + (this.size.minDimension * 0.30f * p)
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
                .size(size)
                .clip(CircleShape)
                .background(MaksColors.SpaceSurface)
                .border(1.dp, if (isLiked) MaksColors.LikeRose.copy(alpha = 0.45f) else MaksColors.SpaceBorder, CircleShape),
        ) {
            Icon(
                imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "Нравится",
                tint = if (isLiked) MaksColors.LikeRose else MaksColors.TextSecondary,
                modifier = Modifier
                    .size(iconSize)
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
    trackKey: String?,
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
        targetValue = if (isPlaying) 1.0f else 0.92f,
        animationSpec = spring(
            dampingRatio = 0.65f,
            stiffness = Spring.StiffnessLow,
        ),
        label = "artwork_breathing_scale",
    )

    // Плавное появление новой увеличенной обложки при смене трека
    val trackAppearScale = remember { Animatable(1f) }
    val trackAppearAlpha = remember { Animatable(1f) }
    LaunchedEffect(trackKey, coverArt) {
        launch {
            trackAppearScale.snapTo(0.86f)
            trackAppearScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
        launch {
            trackAppearAlpha.snapTo(0.28f)
            trackAppearAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 320),
            )
        }
    }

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

            val outerTickR = minDim * 0.490f
            val innerTickR = minDim * 0.468f
            val ringR = minDim * 0.436f

            drawCircle(
                brush = Brush.radialGradient(
                    0.50f to accent.copy(alpha = 0.26f * glowAlpha),
                    0.78f to MaksColors.VioletAccent.copy(alpha = 0.14f * glowAlpha),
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
                .scale(artworkScale * trackAppearScale.value)
                .graphicsLayer { alpha = trackAppearAlpha.value }
                .fillMaxSize(0.80f)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0xFF14182B), Color(0xFF0A0C16))
                    )
                )
                .border(1.2.dp, GlassSpecularBorder, CircleShape)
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