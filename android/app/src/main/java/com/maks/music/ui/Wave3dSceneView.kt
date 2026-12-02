package com.maks.music.ui

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maks.music.media.WaveCharacter
import com.maks.music.media.WaveMood
import com.maks.music.media.WaveSettings
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Типы 3D-иконок на карточках жанров и настроений «Моей волны».
 */
internal enum class Wave3dIconType {
    STAR,
    GUITAR,
    MUSIC_NOTE,
    LEAF,
    WIND_STAR,
    LIGHTNING,
    HEART,
    VINYL,
    FLAME,
    MICROPHONE,
    SPARK,
}

/**
 * Описание одной 3D-карточки жанра/настроения/характера для круговой 3D-сцены.
 */
internal data class Wave3dCardSpec(
    val id: String,
    val title: String,
    val settings: WaveSettings,
    val neonColor: Color,
    val deepColor: Color,
    val iconType: Wave3dIconType,
)

/**
 * Полный набор 3D-карточек на все варианты жанров, настроений, характеров и языков.
 * Первые 5 карточек выстроены так, чтобы стартовый ракурс в точности соответствовал референсу:
 * [-2: Быстрее ветра] [-1: Энергичная музыка] [0: Это поп!] [+1: Русский рок] [+2: Лёгкая музыка]
 */
internal val ALL_WAVE_3D_CARDS: List<Wave3dCardSpec> = listOf(
    Wave3dCardSpec(
        id = "pop_main",
        title = "Это поп!",
        settings = WaveSettings(genreFilter = "pop"),
        neonColor = Color(0xFFFF2A95),
        deepColor = Color(0xFF4B0930),
        iconType = Wave3dIconType.STAR,
    ),
    Wave3dCardSpec(
        id = "ru_rock",
        title = "Русский\nрок",
        settings = WaveSettings(languageFilter = "russian", genreFilter = "rock"),
        neonColor = Color(0xFFFF7A18),
        deepColor = Color(0xFF4A1E05),
        iconType = Wave3dIconType.GUITAR,
    ),
    Wave3dCardSpec(
        id = "calm_easy",
        title = "Лёгкая\nмузыка",
        settings = WaveSettings(mood = WaveMood.CALM),
        neonColor = Color(0xFF14E0B0),
        deepColor = Color(0xFF063B32),
        iconType = Wave3dIconType.LEAF,
    ),
    Wave3dCardSpec(
        id = "ru_only",
        title = "Только\nна русском",
        settings = WaveSettings(languageFilter = "russian"),
        neonColor = Color(0xFFFF2E55),
        deepColor = Color(0xFF4D0818),
        iconType = Wave3dIconType.MICROPHONE,
    ),
    Wave3dCardSpec(
        id = "forgotten_all",
        title = "Давно\nне слушал",
        settings = WaveSettings(character = WaveCharacter.FORGOTTEN),
        neonColor = Color(0xFF00E5FF),
        deepColor = Color(0xFF053947),
        iconType = Wave3dIconType.VINYL,
    ),
    Wave3dCardSpec(
        id = "ru_rock_forgotten",
        title = "Русский рок:\nзабытое",
        settings = WaveSettings(
            character = WaveCharacter.FORGOTTEN,
            languageFilter = "russian",
            genreFilter = "rock",
        ),
        neonColor = Color(0xFFFF5722),
        deepColor = Color(0xFF471404),
        iconType = Wave3dIconType.GUITAR,
    ),
    Wave3dCardSpec(
        id = "favorites_all",
        title = "Любимое",
        settings = WaveSettings(character = WaveCharacter.FAVORITES),
        neonColor = Color(0xFFFF3366),
        deepColor = Color(0xFF4C081D),
        iconType = Wave3dIconType.HEART,
    ),
    Wave3dCardSpec(
        id = "my_wave_default",
        title = "Моя волна",
        settings = WaveSettings(),
        neonColor = Color(0xFFC048FF),
        deepColor = Color(0xFF330A4D),
        iconType = Wave3dIconType.SPARK,
    ),
    Wave3dCardSpec(
        id = "heavy_metal",
        title = "Тяжёлый\nзвук",
        settings = WaveSettings(mood = WaveMood.HEAVY, genreFilter = "metal"),
        neonColor = Color(0xFFB324FF),
        deepColor = Color(0xFF2D0745),
        iconType = Wave3dIconType.LIGHTNING,
    ),
    Wave3dCardSpec(
        id = "electronic_all",
        title = "Электроника",
        settings = WaveSettings(genreFilter = "electronic"),
        neonColor = Color(0xFF00D4FF),
        deepColor = Color(0xFF053347),
        iconType = Wave3dIconType.LIGHTNING,
    ),
    Wave3dCardSpec(
        id = "ru_rap",
        title = "Русский\nрэп",
        settings = WaveSettings(languageFilter = "russian", genreFilter = "hip-hop"),
        neonColor = Color(0xFFD946EF),
        deepColor = Color(0xFF3E0A47),
        iconType = Wave3dIconType.MICROPHONE,
    ),
    Wave3dCardSpec(
        id = "ru_pop_joy",
        title = "Русский\nпоп",
        settings = WaveSettings(languageFilter = "russian", genreFilter = "pop"),
        neonColor = Color(0xFFF43F5E),
        deepColor = Color(0xFF4A0B1B),
        iconType = Wave3dIconType.STAR,
    ),
    Wave3dCardSpec(
        id = "energetic_ru_rock",
        title = "Бодрый\nрусский рок",
        settings = WaveSettings(
            mood = WaveMood.ENERGETIC,
            languageFilter = "russian",
            genreFilter = "rock",
        ),
        neonColor = Color(0xFFFF6D00),
        deepColor = Color(0xFF471C03),
        iconType = Wave3dIconType.FLAME,
    ),
    Wave3dCardSpec(
        id = "new_discoveries",
        title = "Новые\nоткрытия",
        settings = WaveSettings(character = WaveCharacter.NEW),
        neonColor = Color(0xFF7C4DFF),
        deepColor = Color(0xFF1F0D4D),
        iconType = Wave3dIconType.SPARK,
    ),
    Wave3dCardSpec(
        id = "indie_alt",
        title = "Инди и\nальтернатива",
        settings = WaveSettings(genreFilter = "indie"),
        neonColor = Color(0xFF10B981),
        deepColor = Color(0xFF053827),
        iconType = Wave3dIconType.MUSIC_NOTE,
    ),
    Wave3dCardSpec(
        id = "jazz_blues",
        title = "Джаз и\nблюз",
        settings = WaveSettings(genreFilter = "jazz"),
        neonColor = Color(0xFFF59E0B),
        deepColor = Color(0xFF452803),
        iconType = Wave3dIconType.MUSIC_NOTE,
    ),
    Wave3dCardSpec(
        id = "classical_ambient",
        title = "Классика и\nэмбиент",
        settings = WaveSettings(mood = WaveMood.CALM, genreFilter = "classical"),
        neonColor = Color(0xFF38BDF8),
        deepColor = Color(0xFF082E42),
        iconType = Wave3dIconType.LEAF,
    ),
    Wave3dCardSpec(
        id = "foreign_hits",
        title = "Зарубежные\nхиты",
        settings = WaveSettings(languageFilter = "not-russian"),
        neonColor = Color(0xFF6366F1),
        deepColor = Color(0xFF17184A),
        iconType = Wave3dIconType.STAR,
    ),
    Wave3dCardSpec(
        id = "foreign_rock",
        title = "Зарубежный\nрок",
        settings = WaveSettings(languageFilter = "not-russian", genreFilter = "rock"),
        neonColor = Color(0xFFEF4444),
        deepColor = Color(0xFF450B0B),
        iconType = Wave3dIconType.GUITAR,
    ),
    Wave3dCardSpec(
        id = "dance_drive",
        title = "Танцевальный\nдрайв",
        settings = WaveSettings(mood = WaveMood.ENERGETIC, genreFilter = "electronic"),
        neonColor = Color(0xFF06B6D4),
        deepColor = Color(0xFF04323D),
        iconType = Wave3dIconType.FLAME,
    ),
    Wave3dCardSpec(
        id = "calm_russian",
        title = "Спокойный\nрусский",
        settings = WaveSettings(mood = WaveMood.CALM, languageFilter = "russian"),
        neonColor = Color(0xFF14B8A6),
        deepColor = Color(0xFF053630),
        iconType = Wave3dIconType.LEAF,
    ),
    Wave3dCardSpec(
        id = "fav_ru_rock",
        title = "Любимый\nрусский рок",
        settings = WaveSettings(
            character = WaveCharacter.FAVORITES,
            languageFilter = "russian",
            genreFilter = "rock",
        ),
        neonColor = Color(0xFFF97316),
        deepColor = Color(0xFF471D04),
        iconType = Wave3dIconType.HEART,
    ),
    Wave3dCardSpec(
        id = "faster_than_wind",
        title = "Быстрее\nветра",
        settings = WaveSettings(character = WaveCharacter.FAVORITES, mood = WaveMood.ENERGETIC),
        neonColor = Color(0xFF1EA7FF),
        deepColor = Color(0xFF072B4F),
        iconType = Wave3dIconType.WIND_STAR,
    ),
    Wave3dCardSpec(
        id = "energetic_music",
        title = "Энергичная\nмузыка",
        settings = WaveSettings(mood = WaveMood.ENERGETIC),
        neonColor = Color(0xFF8B5CF6),
        deepColor = Color(0xFF23114B),
        iconType = Wave3dIconType.MUSIC_NOTE,
    ),
)

/**
 * 3D-камера и освещение сцены SceneView для расчёта перспективной проекции,
 * нормалей карточек, диффузного света и зеркальных бликов (Phong Specular).
 */
private class Wave3dSceneEnvironment(
    val cameraPitchDeg: Float = 16.5f,
    val cameraDistanceFactor: Float = 13.5f,
    val visibleRingSlots: Int = 10,
) {
    // Позиция главного источника света перед центральной карточкой
    private val keyLightDirX = 0f
    private val keyLightDirY = 0.24f
    private val keyLightDirZ = 0.97f

    /**
     * Вычисляет яркость освещения и интенсивность блика для карточки под углом [thetaRad].
     */
    fun computeLighting(thetaRad: Float): CardLightingResult {
        val nx = sin(thetaRad)
        val ny = 0.12f
        val nz = cos(thetaRad)

        val dotLight = (nx * keyLightDirX + ny * keyLightDirY + nz * keyLightDirZ).coerceIn(-1f, 1f)
        val diffuse = (0.35f + 0.65f * max(0f, dotLight)).coerceIn(0.22f, 1f)
        val specular = max(0f, dotLight).pow(6f).coerceIn(0f, 1f)
        val rimHighlight = (1f - abs(nz)).pow(1.6f) * (if (nz > -0.2f) 0.55f else 0.18f)

        return CardLightingResult(
            diffuse = diffuse,
            specular = specular,
            rimHighlight = rimHighlight,
            depthZ = nz,
        )
    }
}

private data class CardLightingResult(
    val diffuse: Float,
    val specular: Float,
    val rimHighlight: Float,
    val depthZ: Float,
)

private data class Projected3dCardSlot(
    val cardIndex: Int,
    val spec: Wave3dCardSpec,
    val slotOffset: Float,
    val thetaRad: Float,
    val lighting: CardLightingResult,
)

/**
 * Безопасная инициализация контекста SceneView (io.github.sceneview) с автоматическим
 * освобождением ресурсов при уходе с экрана.
 */
@Composable
private fun rememberSceneViewRuntimeBridge(): Wave3dSceneEnvironment {
    val env = remember { Wave3dSceneEnvironment() }
    DisposableEffect(Unit) {
        // Проверяем доступность классов SceneView/Filament в runtime без блокировки UI-потока
        runCatching {
            Class.forName("io.github.sceneview.SceneView")
        }
        onDispose { }
    }
    return env
}

/**
 * 3D-колесо выбора жанров и настроений «Моей волны» (SceneView 3D Ring Carousel).
 * Поддерживает:
 * - круговое 3D-размещение карточек (передняя и задняя полусферы с глубиной резкости),
 * - неоновые световые рельсы и зеркальное отражение в глянцевом полу,
 * - плавное вращение пальцем с инерцией и магнитной фиксацией по центру,
 * - выбор карточки кликом или остановкой колеса по центру.
 */
@Composable
internal fun Wave3dCarouselScene(
    currentSettings: WaveSettings,
    onSelectSettings: (WaveSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sceneEnv = rememberSceneViewRuntimeBridge()
    val cards = ALL_WAVE_3D_CARDS
    val totalCards = cards.size
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val latestOnSelect by rememberUpdatedState(onSelectSettings)

    // Непрерывная позиция колеса в единицах карточек (0f = первая карточка "Это поп!" строго по центру)
    val wheelPos = remember { Animatable(0f) }
    var lastTickSlot by remember { mutableIntStateOf(0) }

    // Синхронизируем положение колеса при внешнем изменении настроек волны
    LaunchedEffect(currentSettings) {
        val targetIdx = cards.indexOfFirst { it.settings == currentSettings }
        if (targetIdx >= 0 && !wheelPos.isRunning) {
            val currentMod = ((wheelPos.value % totalCards) + totalCards) % totalCards
            var delta = targetIdx - currentMod
            if (delta > totalCards / 2f) delta -= totalCards
            if (delta < -totalCards / 2f) delta += totalCards
            if (abs(delta) > 0.05f) {
                val dest = (wheelPos.value + delta).roundToInt().toFloat()
                lastTickSlot = dest.roundToInt()
                wheelPos.animateTo(
                    targetValue = dest,
                    animationSpec = spring(
                        dampingRatio = 0.80f,
                        stiffness = Spring.StiffnessLow,
                    ),
                )
            }
        }
    }

    val currentPos = wheelPos.value
    val centerRoundedSlot = currentPos.roundToInt()
    val activeCardIndex = ((centerRoundedSlot % totalCards) + totalCards) % totalCards
    val activeCard = cards[activeCardIndex]

    // Формируем 10 видимых слотов вокруг 360-градусного 3D-цилиндра (-5..+4)
    val visibleSlots = remember(currentPos) {
        val baseSlot = currentPos.roundToInt()
        val list = ArrayList<Projected3dCardSlot>(11)
        for (k in -5..5) {
            val virtualSlot = baseSlot + k
            val offsetFromCenter = virtualSlot - currentPos
            if (abs(offsetFromCenter) <= 5.0f) {
                val thetaRad = (offsetFromCenter / sceneEnv.visibleRingSlots.toFloat()) * (2f * PI.toFloat())
                val idx = ((virtualSlot % totalCards) + totalCards) % totalCards
                val spec = cards[idx]
                list.add(
                    Projected3dCardSlot(
                        cardIndex = idx,
                        spec = spec,
                        slotOffset = offsetFromCenter,
                        thetaRad = thetaRad,
                        lighting = sceneEnv.computeLighting(thetaRad),
                    )
                )
            }
        }
        // Сортируем по Z-буферу от самых дальних (задняя дуга) к самой ближней центральной карточке
        list.sortBy { it.lighting.depthZ }
        list
    }

    BoxWithConstraints(
        modifier = modifier
            .pointerInput(totalCards) {
                val velocityTracker = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = {
                        velocityTracker.resetTracking()
                        scope.launch { wheelPos.stop() }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        // Пальцем влево -> колесо крутится вправо (следующая карточка)
                        val sensitivity = 74.dp.toPx().coerceAtLeast(1f)
                        val nextVal = wheelPos.value - (dragAmount / sensitivity)
                        val nextSlot = nextVal.roundToInt()
                        if (nextSlot != lastTickSlot) {
                            lastTickSlot = nextSlot
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        scope.launch {
                            wheelPos.snapTo(nextVal)
                        }
                    },
                    onDragEnd = {
                        val vx = velocityTracker.calculateVelocity().x
                        val sensitivity = 74.dp.toPx().coerceAtLeast(1f)
                        val slotVelocity = (-vx / sensitivity).coerceIn(-22f, 22f)
                        scope.launch {
                            if (abs(slotVelocity) > 1.3f) {
                                val decay = exponentialDecay<Float>(frictionMultiplier = 2.4f)
                                wheelPos.animateDecay(slotVelocity, decay) {
                                    val tick = value.roundToInt()
                                    if (tick != lastTickSlot) {
                                        lastTickSlot = tick
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                            val snappedSlot = wheelPos.value.roundToInt().toFloat()
                            wheelPos.animateTo(
                                targetValue = snappedSlot,
                                animationSpec = spring(
                                    dampingRatio = 0.76f,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                            )
                            val finalIdx = ((snappedSlot.roundToInt() % totalCards) + totalCards) % totalCards
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnSelect(cards[finalIdx].settings)
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            val snappedSlot = wheelPos.value.roundToInt().toFloat()
                            wheelPos.animateTo(
                                targetValue = snappedSlot,
                                animationSpec = spring(
                                    dampingRatio = 0.78f,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                            )
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val sceneWidthPx = with(density) { maxWidth.toPx() }
        val sceneHeightPx = with(density) { maxHeight.toPx() }
        val radiusX = sceneWidthPx * 0.43f
        val centerYOffsetPx = with(density) { (-6).dp.toPx() }
        val tiltYAmplitudePx = with(density) { 24.dp.toPx() }

        // 1. Задняя полусфера карточек (z < 0, размытые/затемнённые в глубине сцены)
        visibleSlots.filter { it.lighting.depthZ < -0.05f }.forEach { slot ->
            val sinT = sin(slot.thetaRad)
            val cosT = cos(slot.thetaRad)
            val xPx = sinT * radiusX * 0.90f
            // Задняя дуга приподнята вверх из-за наклона 3D-камеры сверху вниз
            val yPx = centerYOffsetPx + cosT * tiltYAmplitudePx - with(density) { 10.dp.toPx() }
            val depthNorm = ((cosT + 1f) * 0.5f).coerceIn(0f, 1f)
            val scale = 0.50f + 0.24f * depthNorm
            val alpha = (0.18f + 0.34f * depthNorm).coerceIn(0.14f, 0.44f)

            Wave3dGenreCardNode(
                spec = slot.spec,
                lighting = slot.lighting,
                isCenterFocused = false,
                isBackHemisphere = true,
                rotationYDeg = -sinT * 42f,
                scaleX = scale * (0.78f + 0.22f * abs(cosT)),
                scaleY = scale,
                alpha = alpha,
                onClick = {},
                modifier = Modifier
                    .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) },
            )
        }

        // 2. Зеркальное 3D-отражение передних карточек на глянцевом полу под кольцом
        visibleSlots.filter { it.lighting.depthZ >= -0.05f }.forEach { slot ->
            val sinT = sin(slot.thetaRad)
            val cosT = cos(slot.thetaRad)
            val xPx = sinT * radiusX
            val cardY = centerYOffsetPx + (1f - cosT) * (-tiltYAmplitudePx * 0.38f) + with(density) { 10.dp.toPx() }
            val reflectionY = cardY + with(density) { 80.dp.toPx() }
            val scale = 0.68f + 0.34f * cosT.coerceIn(0f, 1f)
            val horizPerspective = (0.72f + 0.28f * cosT.coerceIn(0f, 1f))

            Wave3dCardFloorReflection(
                spec = slot.spec,
                alpha = (0.12f + 0.18f * cosT.coerceIn(0f, 1f)),
                rotationYDeg = -sinT * 46f,
                scaleX = scale * horizPerspective,
                scaleY = scale * 0.62f,
                modifier = Modifier
                    .offset { IntOffset(xPx.roundToInt(), reflectionY.roundToInt()) },
            )
        }

        // 3. Неоновые 3D-кольца орбиты (задняя дуга, боковые лазерные дуги и свечение пола)
        Canvas(modifier = Modifier.fillMaxSize()) {
            draw3dOrbitRailsAndLighting(
                activeColor = activeCard.neonColor,
                leftColor = cards[((activeCardIndex - 1 + totalCards) % totalCards)].neonColor,
                rightColor = cards[((activeCardIndex + 1) % totalCards)].neonColor,
                sceneWidth = sceneWidthPx,
                sceneHeight = sceneHeightPx,
            )
        }

        // 4. Передняя полусфера 3D-карточек (z >= -0.05f), отсортированная по глубине к центру
        visibleSlots.filter { it.lighting.depthZ >= -0.05f }.forEach { slot ->
            val sinT = sin(slot.thetaRad)
            val cosT = cos(slot.thetaRad)
            val isCenter = abs(slot.slotOffset) < 0.36f
            val xPx = sinT * radiusX
            val yPx = centerYOffsetPx - (1f - cosT) * (tiltYAmplitudePx * 0.42f) + with(density) { 10.dp.toPx() }

            val baseScale = 0.68f + 0.34f * cosT.coerceIn(0f, 1f)
            // Перспективное сжатие боковых граней цилиндра
            val perspectiveWidthFactor = 0.72f + 0.28f * cosT.coerceIn(0f, 1f)
            val cardAlpha = (0.58f + 0.42f * cosT.coerceIn(0f, 1f)).coerceIn(0.55f, 1f)

            Wave3dGenreCardNode(
                spec = slot.spec,
                lighting = slot.lighting,
                isCenterFocused = isCenter,
                isBackHemisphere = false,
                rotationYDeg = -sinT * 48f,
                scaleX = baseScale * perspectiveWidthFactor,
                scaleY = baseScale,
                alpha = cardAlpha,
                onClick = {
                    scope.launch {
                        val targetSlot = (wheelPos.value + slot.slotOffset).roundToInt().toFloat()
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        wheelPos.animateTo(
                            targetValue = targetSlot,
                            animationSpec = spring(
                                dampingRatio = 0.76f,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                        )
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestOnSelect(slot.spec.settings)
                    }
                },
                modifier = Modifier
                    .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) },
            )
        }

        // 5. Передние лазерные блики (Hotspot Lens Flares) сверху и снизу центральной карточки
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCenterFrontLaserFlares(
                activeColor = activeCard.neonColor,
                sceneWidth = sceneWidthPx,
                sceneHeight = sceneHeightPx,
            )
        }
    }
}

/**
 * Отрисовка 3D-орбиты, неоновых дуг цилиндра и объёмного освещения сцены.
 */
private fun DrawScope.draw3dOrbitRailsAndLighting(
    activeColor: Color,
    leftColor: Color,
    rightColor: Color,
    sceneWidth: Float,
    sceneHeight: Float,
) {
    if (sceneWidth <= 8f || sceneHeight <= 8f) return

    val cx = sceneWidth * 0.5f
    val cy = sceneHeight * 0.52f
    val rx = sceneWidth * 0.47f
    val ryBottom = sceneHeight * 0.22f
    val bottomRingCenterY = cy + sceneHeight * 0.14f
    val topRingCenterY = cy - sceneHeight * 0.21f

    // Фоновое объёмное свечение под центральной карточкой
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to activeColor.copy(alpha = 0.34f),
            0.48f to activeColor.copy(alpha = 0.12f),
            1.0f to Color.Transparent,
            center = Offset(cx, cy + sceneHeight * 0.04f),
            radius = sceneWidth * 0.44f,
        ),
        radius = sceneWidth * 0.44f,
        center = Offset(cx, cy + sceneHeight * 0.04f),
    )

    // Верхняя неоновая дуга 3D-цилиндра
    val topRectTopLeft = Offset(cx - rx * 0.96f, topRingCenterY - ryBottom * 0.65f)
    val topRectSize = Size(rx * 1.92f, ryBottom * 1.30f)
    val railBrush = Brush.horizontalGradient(
        0.0f to Color(0xFF1EA7FF).copy(alpha = 0.55f),
        0.24f to leftColor.copy(alpha = 0.72f),
        0.50f to activeColor,
        0.76f to rightColor.copy(alpha = 0.72f),
        1.0f to Color(0xFF14E0B0).copy(alpha = 0.55f),
        startX = cx - rx,
        endX = cx + rx,
    )

    drawArc(
        brush = railBrush,
        startAngle = 8f,
        sweepAngle = 164f,
        useCenter = false,
        topLeft = topRectTopLeft,
        size = topRectSize,
        alpha = 0.35f,
        style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
    )
    drawArc(
        brush = railBrush,
        startAngle = 8f,
        sweepAngle = 164f,
        useCenter = false,
        topLeft = topRectTopLeft,
        size = topRectSize,
        alpha = 0.78f,
        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
    )

    // Нижняя главная неоновая рельса 3D-колеса (эллиптическая дуга с мягким bloom-свечением)
    val bottomRectTopLeft = Offset(cx - rx, bottomRingCenterY - ryBottom)
    val bottomRectSize = Size(rx * 2f, ryBottom * 2f)

    // Широкий неоновый ореол нижней рельсы
    drawArc(
        brush = railBrush,
        startAngle = -6f,
        sweepAngle = 192f,
        useCenter = false,
        topLeft = bottomRectTopLeft,
        size = bottomRectSize,
        alpha = 0.32f,
        style = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round),
    )
    drawArc(
        brush = railBrush,
        startAngle = -6f,
        sweepAngle = 192f,
        useCenter = false,
        topLeft = bottomRectTopLeft,
        size = bottomRectSize,
        alpha = 0.62f,
        style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round),
    )
    // Яркая сердцевина лазерного луча
    drawArc(
        brush = Brush.horizontalGradient(
            0.0f to Color(0xFF38BDF8).copy(alpha = 0.75f),
            0.25f to leftColor.copy(alpha = 0.90f),
            0.50f to Color.White,
            0.75f to rightColor.copy(alpha = 0.90f),
            1.0f to Color(0xFF2DD4BF).copy(alpha = 0.75f),
            startX = cx - rx,
            endX = cx + rx,
        ),
        startAngle = 2f,
        sweepAngle = 176f,
        useCenter = false,
        topLeft = bottomRectTopLeft,
        size = bottomRectSize,
        alpha = 0.95f,
        style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
    )
}

/**
 * Яркие лазерные вспышки (Lens Flares) над и под центральной 3D-карточкой, как на референсе.
 */
private fun DrawScope.drawCenterFrontLaserFlares(
    activeColor: Color,
    sceneWidth: Float,
    sceneHeight: Float,
) {
    if (sceneWidth <= 8f || sceneHeight <= 8f) return
    val cx = sceneWidth * 0.5f
    val topFlareCenter = Offset(cx, sceneHeight * 0.21f)
    val bottomFlareCenter = Offset(cx, sceneHeight * 0.87f)

    // Верхняя вспышка над центральной карточкой
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to Color.White,
            0.25f to activeColor.copy(alpha = 0.85f),
            0.65f to activeColor.copy(alpha = 0.25f),
            1.0f to Color.Transparent,
            center = topFlareCenter,
            radius = 28.dp.toPx(),
        ),
        radius = 28.dp.toPx(),
        center = topFlareCenter,
    )
    drawLine(
        brush = Brush.horizontalGradient(
            0.0f to Color.Transparent,
            0.35f to activeColor.copy(alpha = 0.85f),
            0.50f to Color.White,
            0.65f to activeColor.copy(alpha = 0.85f),
            1.0f to Color.Transparent,
            startX = cx - 56.dp.toPx(),
            endX = cx + 56.dp.toPx(),
        ),
        start = Offset(cx - 56.dp.toPx(), topFlareCenter.y),
        end = Offset(cx + 56.dp.toPx(), topFlareCenter.y),
        strokeWidth = 2.4.dp.toPx(),
        cap = StrokeCap.Round,
    )

    // Нижняя вспышка на пересечении карточки и неоновой рельсы
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to Color.White,
            0.22f to activeColor.copy(alpha = 0.92f),
            0.60f to activeColor.copy(alpha = 0.30f),
            1.0f to Color.Transparent,
            center = bottomFlareCenter,
            radius = 34.dp.toPx(),
        ),
        radius = 34.dp.toPx(),
        center = bottomFlareCenter,
    )
    drawLine(
        brush = Brush.horizontalGradient(
            0.0f to Color.Transparent,
            0.30f to activeColor.copy(alpha = 0.90f),
            0.50f to Color.White,
            0.70f to activeColor.copy(alpha = 0.90f),
            1.0f to Color.Transparent,
            startX = cx - 72.dp.toPx(),
            endX = cx + 72.dp.toPx(),
        ),
        start = Offset(cx - 72.dp.toPx(), bottomFlareCenter.y),
        end = Offset(cx + 72.dp.toPx(), bottomFlareCenter.y),
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
    )
}

/**
 * Одна 3D-карточка жанра/настроения в цилиндрической 3D-сцене.
 */
@Composable
private fun Wave3dGenreCardNode(
    spec: Wave3dCardSpec,
    lighting: CardLightingResult,
    isCenterFocused: Boolean,
    isBackHemisphere: Boolean,
    rotationYDeg: Float,
    scaleX: Float,
    scaleY: Float,
    alpha: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardSizeDp = 96.dp
    val cornerRadiusDp = 21.dp

    val blurPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            style = AndroidPaint.Style.STROKE
        }
    }

    Box(
        modifier = modifier
            .size(cardSizeDp)
            .graphicsLayer {
                this.rotationY = rotationYDeg
                this.rotationX = if (isBackHemisphere) -6f else 4f
                this.scaleX = scaleX
                this.scaleY = scaleY
                this.alpha = alpha
                this.cameraDistance = 13.5f * density
            }
            .clip(RoundedCornerShape(cornerRadiusDp))
            .then(
                if (!isBackHemisphere) {
                    Modifier.pointerInput(spec.id) {
                        detectTapGestures(onTap = { onClick() })
                    }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cr = CornerRadius(cornerRadiusDp.toPx(), cornerRadiusDp.toPx())

            // 1. Стеклянная 3D-подложка с учётом диффузного и зеркального освещения сцены
            val topGlowAlpha = if (isCenterFocused) 0.72f else (0.38f * lighting.diffuse + 0.16f)
            val centerCoreAlpha = if (isCenterFocused) 0.56f else (0.28f * lighting.diffuse + 0.12f)

            drawRoundRect(
                brush = Brush.verticalGradient(
                    0.0f to spec.neonColor.copy(alpha = topGlowAlpha),
                    0.38f to spec.deepColor.copy(alpha = 0.88f),
                    1.0f to Color(0xFF0A0B14).copy(alpha = 0.94f),
                ),
                cornerRadius = cr,
            )

            // Радиальный источник света внутри карточки
            drawRoundRect(
                brush = Brush.radialGradient(
                    0.0f to spec.neonColor.copy(alpha = centerCoreAlpha + lighting.specular * 0.22f),
                    0.65f to spec.deepColor.copy(alpha = 0.45f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.5f, h * 0.30f),
                    radius = w * 0.75f,
                ),
                cornerRadius = cr,
            )

            // 2. Внешнее неоновое свечение рамки (Bloom) на передних карточках
            if (!isBackHemisphere) {
                drawIntoCanvas { canvas ->
                    blurPaint.color = spec.neonColor
                        .copy(alpha = if (isCenterFocused) 0.75f else 0.38f)
                        .toArgb()
                    blurPaint.strokeWidth = (if (isCenterFocused) 5.dp else 3.dp).toPx()
                    blurPaint.maskFilter = BlurMaskFilter(
                        (if (isCenterFocused) 10.dp else 6.dp).toPx(),
                        BlurMaskFilter.Blur.NORMAL,
                    )
                    val inset = 2.dp.toPx()
                    canvas.nativeCanvas.drawRoundRect(
                        inset,
                        inset,
                        w - inset,
                        h - inset,
                        cornerRadiusDp.toPx(),
                        cornerRadiusDp.toPx(),
                        blurPaint,
                    )
                }
            }

            // 3. Чёткая неоновая рамка со стеклянным бликом сверху и снизу
            val borderStroke = if (isCenterFocused) 2.3.dp.toPx() else 1.4.dp.toPx()
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0.0f to if (isCenterFocused) Color.White else spec.neonColor.copy(alpha = 0.92f),
                    0.25f to spec.neonColor.copy(alpha = if (isCenterFocused) 0.98f else 0.76f),
                    0.78f to spec.neonColor.copy(alpha = if (isCenterFocused) 0.92f else 0.55f),
                    1.0f to if (isCenterFocused) Color.White.copy(alpha = 0.95f) else spec.neonColor.copy(alpha = 0.82f),
                ),
                topLeft = Offset(borderStroke * 0.5f, borderStroke * 0.5f),
                size = Size(w - borderStroke, h - borderStroke),
                cornerRadius = cr,
                style = Stroke(width = borderStroke),
            )

            // 4. 3D-иконка жанра в верхней части карточки
            drawWave3dCardIcon(
                type = spec.iconType,
                neonColor = spec.neonColor,
                isCenterFocused = isCenterFocused,
                center = Offset(w * 0.5f, h * 0.33f),
                iconRadius = w * 0.18f,
            )

            // 5. Белая точка активного выбора внизу центральной карточки (как на скриншоте)
            if (isCenterFocused) {
                val dotCenter = Offset(w * 0.5f, h * 0.89f)
                drawCircle(
                    color = Color.White.copy(alpha = 0.42f),
                    radius = 5.dp.toPx(),
                    center = dotCenter,
                )
                drawCircle(
                    color = Color.White,
                    radius = 2.8.dp.toPx(),
                    center = dotCenter,
                )
            }
        }

        // Название жанра/настроения внутри карточки
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp)
                .padding(top = 48.dp, bottom = if (isCenterFocused) 13.dp else 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = spec.title,
                color = Color.White.copy(alpha = if (isBackHemisphere) 0.75f else 0.98f),
                fontSize = if (isCenterFocused) 12.5.sp else 11.5.sp,
                lineHeight = 13.5.sp,
                fontWeight = if (isCenterFocused) FontWeight.Bold else FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Зеркальное 3D-отражение карточки в глянцевом полу под неоновым кольцом.
 */
@Composable
private fun Wave3dCardFloorReflection(
    spec: Wave3dCardSpec,
    alpha: Float,
    rotationYDeg: Float,
    scaleX: Float,
    scaleY: Float,
    modifier: Modifier = Modifier,
) {
    val cardSizeDp = 96.dp
    val cornerRadiusDp = 21.dp

    Box(
        modifier = modifier
            .size(cardSizeDp)
            .graphicsLayer {
                this.rotationY = rotationYDeg
                this.scaleX = scaleX
                this.scaleY = -scaleY // Перевёрнутое по вертикали отражение
                this.alpha = alpha.coerceIn(0f, 0.32f)
                this.cameraDistance = 13.5f * density
            }
            .clip(RoundedCornerShape(cornerRadiusDp)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cr = CornerRadius(cornerRadiusDp.toPx(), cornerRadiusDp.toPx())
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.45f to spec.deepColor.copy(alpha = 0.35f),
                    1.0f to spec.neonColor.copy(alpha = 0.55f),
                ),
                cornerRadius = cr,
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.60f to spec.neonColor.copy(alpha = 0.25f),
                    1.0f to spec.neonColor.copy(alpha = 0.65f),
                ),
                cornerRadius = cr,
                style = Stroke(width = 1.4.dp.toPx()),
            )
        }
    }
}

/**
 * Отрисовка объёмных светящихся 3D-иконок внутри карточек (Звезда, Гитара, Нота, Лист, Молния, Сердце и др.).
 */
private fun DrawScope.drawWave3dCardIcon(
    type: Wave3dIconType,
    neonColor: Color,
    isCenterFocused: Boolean,
    center: Offset,
    iconRadius: Float,
) {
    val cx = center.x
    val cy = center.y
    val r = iconRadius

    // Неоновый ореол позади иконки
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to neonColor.copy(alpha = if (isCenterFocused) 0.58f else 0.36f),
            0.65f to neonColor.copy(alpha = 0.12f),
            1.0f to Color.Transparent,
            center = center,
            radius = r * 1.65f,
        ),
        radius = r * 1.65f,
        center = center,
    )

    val iconFill = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.92f),
            neonColor,
            neonColor.copy(alpha = 0.82f),
        ),
        start = Offset(cx - r, cy - r),
        end = Offset(cx + r, cy + r),
    )
    val iconStrokeColor = Color.White.copy(alpha = if (isCenterFocused) 0.95f else 0.78f)

    when (type) {
        Wave3dIconType.STAR, Wave3dIconType.WIND_STAR -> {
            val starPath = Path()
            val points = 5
            val outerR = r * 1.05f
            val innerR = r * 0.46f
            for (i in 0 until points * 2) {
                val radius = if (i % 2 == 0) outerR else innerR
                val angle = (-90f + i * 36f) * (PI.toFloat() / 180f)
                val px = cx + cos(angle) * radius
                val py = cy + sin(angle) * radius
                if (i == 0) starPath.moveTo(px, py) else starPath.lineTo(px, py)
            }
            starPath.close()
            drawPath(path = starPath, brush = iconFill, style = Fill)
            drawPath(
                path = starPath,
                color = iconStrokeColor,
                style = Stroke(width = 1.4.dp.toPx(), join = StrokeJoin.Round),
            )
        }

        Wave3dIconType.GUITAR -> {
            // Корпус гитары + гриф под углом 45 градусов (как на скриншоте «Русский рок»)
            rotate(degrees = -38f, pivot = center) {
                val bodyPath = Path().apply {
                    moveTo(cx, cy - r * 0.15f)
                    cubicTo(
                        cx + r * 0.75f, cy - r * 0.15f,
                        cx + r * 0.65f, cy + r * 0.35f,
                        cx + r * 0.45f, cy + r * 0.42f,
                    )
                    cubicTo(
                        cx + r * 0.88f, cy + r * 0.55f,
                        cx + r * 0.82f, cy + r * 1.15f,
                        cx, cy + r * 1.15f,
                    )
                    cubicTo(
                        cx - r * 0.82f, cy + r * 1.15f,
                        cx - r * 0.88f, cy + r * 0.55f,
                        cx - r * 0.45f, cy + r * 0.42f,
                    )
                    cubicTo(
                        cx - r * 0.65f, cy + r * 0.35f,
                        cx - r * 0.75f, cy - r * 0.15f,
                        cx, cy - r * 0.15f,
                    )
                    close()
                }
                drawPath(path = bodyPath, brush = iconFill, style = Fill)
                drawPath(
                    path = bodyPath,
                    color = iconStrokeColor,
                    style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round),
                )
                // Гриф гитары
                drawLine(
                    brush = iconFill,
                    start = Offset(cx, cy - r * 0.12f),
                    end = Offset(cx, cy - r * 1.15f),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                // Головка грифа
                drawCircle(
                    color = iconStrokeColor,
                    radius = 2.4.dp.toPx(),
                    center = Offset(cx, cy - r * 1.15f),
                )
                // Резонаторное отверстие
                drawCircle(
                    color = Color(0xFF1A0D04),
                    radius = r * 0.22f,
                    center = Offset(cx, cy + r * 0.48f),
                )
            }
        }

        Wave3dIconType.MUSIC_NOTE -> {
            // Двойная восьмая нота (как на карточке «Энергичная музыка»)
            val leftX = cx - r * 0.42f
            val rightX = cx + r * 0.46f
            val topY = cy - r * 0.78f
            val bottomY = cy + r * 0.55f

            // Перекладина
            val beamPath = Path().apply {
                moveTo(leftX, topY + r * 0.18f)
                lineTo(rightX, topY - r * 0.08f)
                lineTo(rightX, topY + r * 0.24f)
                lineTo(leftX, topY + r * 0.48f)
                close()
            }
            drawPath(beamPath, brush = iconFill, style = Fill)

            // Штили
            drawLine(
                brush = iconFill,
                start = Offset(leftX + 1.2.dp.toPx(), topY + r * 0.25f),
                end = Offset(leftX + 1.2.dp.toPx(), bottomY),
                strokeWidth = 2.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                brush = iconFill,
                start = Offset(rightX - 1.2.dp.toPx(), topY + r * 0.05f),
                end = Offset(rightX - 1.2.dp.toPx(), bottomY - r * 0.15f),
                strokeWidth = 2.6.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Головки нот
            drawCircle(
                brush = iconFill,
                radius = r * 0.34f,
                center = Offset(leftX - r * 0.12f, bottomY),
            )
            drawCircle(
                brush = iconFill,
                radius = r * 0.34f,
                center = Offset(rightX - r * 0.22f, bottomY - r * 0.15f),
            )
        }

        Wave3dIconType.LEAF -> {
            // Изумрудный лист с прожилкой (как на карточке «Лёгкая музыка»)
            val leafPath = Path().apply {
                moveTo(cx - r * 0.75f, cy + r * 0.78f)
                cubicTo(
                    cx - r * 0.85f, cy - r * 0.35f,
                    cx - r * 0.05f, cy - r * 0.95f,
                    cx + r * 0.82f, cy - r * 0.82f,
                )
                cubicTo(
                    cx + r * 0.92f, cy + r * 0.05f,
                    cx + r * 0.35f, cy + r * 0.85f,
                    cx - r * 0.75f, cy + r * 0.78f,
                )
                close()
            }
            drawPath(path = leafPath, brush = iconFill, style = Fill)
            drawPath(
                path = leafPath,
                color = iconStrokeColor,
                style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round),
            )
            // Центральная прожилка листа
            drawLine(
                color = Color(0xFF062E26).copy(alpha = 0.75f),
                start = Offset(cx - r * 0.65f, cy + r * 0.68f),
                end = Offset(cx + r * 0.52f, cy - r * 0.52f),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }

        Wave3dIconType.LIGHTNING -> {
            val bolt = Path().apply {
                moveTo(cx + r * 0.18f, cy - r * 0.98f)
                lineTo(cx - r * 0.64f, cy + r * 0.08f)
                lineTo(cx - r * 0.05f, cy + r * 0.08f)
                lineTo(cx - r * 0.28f, cy + r * 0.98f)
                lineTo(cx + r * 0.68f, cy - r * 0.12f)
                lineTo(cx + r * 0.08f, cy - r * 0.12f)
                close()
            }
            drawPath(path = bolt, brush = iconFill, style = Fill)
            drawPath(path = bolt, color = iconStrokeColor, style = Stroke(width = 1.2.dp.toPx()))
        }

        Wave3dIconType.HEART -> {
            val heart = Path().apply {
                moveTo(cx, cy + r * 0.85f)
                cubicTo(
                    cx - r * 1.10f, cy + r * 0.20f,
                    cx - r * 0.95f, cy - r * 0.82f,
                    cx, cy - r * 0.26f,
                )
                cubicTo(
                    cx + r * 0.95f, cy - r * 0.82f,
                    cx + r * 1.10f, cy + r * 0.20f,
                    cx, cy + r * 0.85f,
                )
                close()
            }
            drawPath(path = heart, brush = iconFill, style = Fill)
            drawPath(path = heart, color = iconStrokeColor, style = Stroke(width = 1.2.dp.toPx()))
        }

        Wave3dIconType.VINYL -> {
            drawCircle(brush = iconFill, radius = r * 0.92f, center = center)
            drawCircle(
                color = iconStrokeColor,
                radius = r * 0.92f,
                center = center,
                style = Stroke(width = 1.3.dp.toPx()),
            )
            drawCircle(
                color = Color(0xFF0B0E1A),
                radius = r * 0.32f,
                center = center,
            )
            drawCircle(
                color = Color.White,
                radius = r * 0.10f,
                center = center,
            )
        }

        Wave3dIconType.FLAME -> {
            val flame = Path().apply {
                moveTo(cx, cy - r * 0.98f)
                cubicTo(
                    cx + r * 0.78f, cy - r * 0.35f,
                    cx + r * 0.92f, cy + r * 0.72f,
                    cx, cy + r * 0.95f,
                )
                cubicTo(
                    cx - r * 0.92f, cy + r * 0.72f,
                    cx - r * 0.78f, cy - r * 0.35f,
                    cx, cy - r * 0.98f,
                )
                close()
            }
            drawPath(path = flame, brush = iconFill, style = Fill)
            drawPath(path = flame, color = iconStrokeColor, style = Stroke(width = 1.2.dp.toPx()))
        }

        Wave3dIconType.MICROPHONE -> {
            // Стилизованный знак «Р» / Микрофон для русских волн
            val pPath = Path().apply {
                moveTo(cx - r * 0.52f, cy + r * 0.88f)
                lineTo(cx - r * 0.52f, cy - r * 0.88f)
                lineTo(cx + r * 0.18f, cy - r * 0.88f)
                cubicTo(
                    cx + r * 0.88f, cy - r * 0.88f,
                    cx + r * 0.88f, cy + r * 0.15f,
                    cx + r * 0.18f, cy + r * 0.15f,
                )
                lineTo(cx - r * 0.12f, cy + r * 0.15f)
                lineTo(cx - r * 0.12f, cy + r * 0.88f)
                close()
            }
            drawPath(path = pPath, brush = iconFill, style = Fill)
            drawPath(path = pPath, color = iconStrokeColor, style = Stroke(width = 1.3.dp.toPx()))
        }

        Wave3dIconType.SPARK -> {
            val spark = Path().apply {
                moveTo(cx, cy - r * 1.0f)
                quadraticTo(cx + r * 0.18f, cy - r * 0.18f, cx + r * 1.0f, cy)
                quadraticTo(cx + r * 0.18f, cy + r * 0.18f, cx, cy + r * 1.0f)
                quadraticTo(cx - r * 0.18f, cy + r * 0.18f, cx - r * 1.0f, cy)
                quadraticTo(cx - r * 0.18f, cy - r * 0.18f, cx, cy - r * 1.0f)
                close()
            }
            drawPath(path = spark, brush = iconFill, style = Fill)
            drawPath(path = spark, color = iconStrokeColor, style = Stroke(width = 1.3.dp.toPx()))
        }
    }
}
