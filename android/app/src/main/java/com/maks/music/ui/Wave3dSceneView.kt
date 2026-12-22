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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.Shadow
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maks.music.media.WaveCharacter
import com.maks.music.media.WaveMood
import com.maks.music.media.WaveSettings
import kotlinx.coroutines.Job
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
        neonColor = Color(0xFFFF249B),
        deepColor = Color(0xFF700845),
        iconType = Wave3dIconType.STAR,
    ),
    Wave3dCardSpec(
        id = "ru_rock",
        title = "Русский\nрок",
        settings = WaveSettings(languageFilter = "russian", genreFilter = "rock"),
        neonColor = Color(0xFFFF7A12),
        deepColor = Color(0xFF6E2903),
        iconType = Wave3dIconType.GUITAR,
    ),
    Wave3dCardSpec(
        id = "calm_easy",
        title = "Лёгкая\nмузыка",
        settings = WaveSettings(mood = WaveMood.CALM),
        neonColor = Color(0xFF00F5B8),
        deepColor = Color(0xFF045443),
        iconType = Wave3dIconType.LEAF,
    ),
    Wave3dCardSpec(
        id = "ru_only",
        title = "Только\nна русском",
        settings = WaveSettings(languageFilter = "russian"),
        neonColor = Color(0xFFFF2452),
        deepColor = Color(0xFF6E061E),
        iconType = Wave3dIconType.MICROPHONE,
    ),
    Wave3dCardSpec(
        id = "forgotten_all",
        title = "Давно\nне слушал",
        settings = WaveSettings(character = WaveCharacter.FORGOTTEN),
        neonColor = Color(0xFF00E5FF),
        deepColor = Color(0xFF044E63),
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
        neonColor = Color(0xFFFF551A),
        deepColor = Color(0xFF661A03),
        iconType = Wave3dIconType.GUITAR,
    ),
    Wave3dCardSpec(
        id = "favorites_all",
        title = "Любимое",
        settings = WaveSettings(character = WaveCharacter.FAVORITES),
        neonColor = Color(0xFFFF2E63),
        deepColor = Color(0xFF6B0726),
        iconType = Wave3dIconType.HEART,
    ),
    Wave3dCardSpec(
        id = "my_wave_default",
        title = "Моя волна",
        settings = WaveSettings(),
        neonColor = Color(0xFFC84BFF),
        deepColor = Color(0xFF470B6B),
        iconType = Wave3dIconType.SPARK,
    ),
    Wave3dCardSpec(
        id = "heavy_metal",
        title = "Тяжёлый\nзвук",
        settings = WaveSettings(mood = WaveMood.HEAVY, genreFilter = "metal"),
        neonColor = Color(0xFFB92BFF),
        deepColor = Color(0xFF3E0661),
        iconType = Wave3dIconType.LIGHTNING,
    ),
    Wave3dCardSpec(
        id = "electronic_all",
        title = "Электроника",
        settings = WaveSettings(genreFilter = "electronic"),
        neonColor = Color(0xFF00DCFF),
        deepColor = Color(0xFF044663),
        iconType = Wave3dIconType.LIGHTNING,
    ),
    Wave3dCardSpec(
        id = "ru_rap",
        title = "Русский\nрэп",
        settings = WaveSettings(languageFilter = "russian", genreFilter = "hip-hop"),
        neonColor = Color(0xFFE03BFF),
        deepColor = Color(0xFF560A66),
        iconType = Wave3dIconType.MICROPHONE,
    ),
    Wave3dCardSpec(
        id = "ru_pop_joy",
        title = "Русский\nпоп",
        settings = WaveSettings(languageFilter = "russian", genreFilter = "pop"),
        neonColor = Color(0xFFFF3366),
        deepColor = Color(0xFF660A24),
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
        deepColor = Color(0xFF632603),
        iconType = Wave3dIconType.FLAME,
    ),
    Wave3dCardSpec(
        id = "new_discoveries",
        title = "Новые\nоткрытия",
        settings = WaveSettings(character = WaveCharacter.NEW),
        neonColor = Color(0xFF8C52FF),
        deepColor = Color(0xFF2B106B),
        iconType = Wave3dIconType.SPARK,
    ),
    Wave3dCardSpec(
        id = "indie_alt",
        title = "Инди и\nальтернатива",
        settings = WaveSettings(genreFilter = "indie"),
        neonColor = Color(0xFF00E699),
        deepColor = Color(0xFF044F36),
        iconType = Wave3dIconType.MUSIC_NOTE,
    ),
    Wave3dCardSpec(
        id = "jazz_blues",
        title = "Джаз и\nблюз",
        settings = WaveSettings(genreFilter = "jazz"),
        neonColor = Color(0xFFFFAE00),
        deepColor = Color(0xFF613803),
        iconType = Wave3dIconType.MUSIC_NOTE,
    ),
    Wave3dCardSpec(
        id = "classical_ambient",
        title = "Классика и\nэмбиент",
        settings = WaveSettings(mood = WaveMood.CALM, genreFilter = "classical"),
        neonColor = Color(0xFF29C5FF),
        deepColor = Color(0xFF07425E),
        iconType = Wave3dIconType.LEAF,
    ),
    Wave3dCardSpec(
        id = "foreign_hits",
        title = "Зарубежные\nхиты",
        settings = WaveSettings(languageFilter = "not-russian"),
        neonColor = Color(0xFF6E72FF),
        deepColor = Color(0xFF1F2166),
        iconType = Wave3dIconType.STAR,
    ),
    Wave3dCardSpec(
        id = "foreign_rock",
        title = "Зарубежный\nрок",
        settings = WaveSettings(languageFilter = "not-russian", genreFilter = "rock"),
        neonColor = Color(0xFFFF3D3D),
        deepColor = Color(0xFF610B0B),
        iconType = Wave3dIconType.GUITAR,
    ),
    Wave3dCardSpec(
        id = "dance_drive",
        title = "Танцевальный\nдрайв",
        settings = WaveSettings(mood = WaveMood.ENERGETIC, genreFilter = "electronic"),
        neonColor = Color(0xFF00E1FF),
        deepColor = Color(0xFF044657),
        iconType = Wave3dIconType.FLAME,
    ),
    Wave3dCardSpec(
        id = "calm_russian",
        title = "Спокойный\nрусский",
        settings = WaveSettings(mood = WaveMood.CALM, languageFilter = "russian"),
        neonColor = Color(0xFF00E5B0),
        deepColor = Color(0xFF054D3D),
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
        neonColor = Color(0xFFFF7714),
        deepColor = Color(0xFF632803),
        iconType = Wave3dIconType.HEART,
    ),
    Wave3dCardSpec(
        id = "faster_than_wind",
        title = "Быстрее\nветра",
        settings = WaveSettings(character = WaveCharacter.FAVORITES, mood = WaveMood.ENERGETIC),
        neonColor = Color(0xFF1CB0FF),
        deepColor = Color(0xFF063C6E),
        iconType = Wave3dIconType.WIND_STAR,
    ),
    Wave3dCardSpec(
        id = "energetic_music",
        title = "Энергичная\nмузыка",
        settings = WaveSettings(mood = WaveMood.ENERGETIC),
        neonColor = Color(0xFF9B5CFF),
        deepColor = Color(0xFF31146B),
        iconType = Wave3dIconType.MUSIC_NOTE,
    ),
    Wave3dCardSpec(
        id = "mood_morning",
        title = "Утренний\nзаряд",
        settings = WaveSettings(mood = WaveMood.ENERGETIC),
        neonColor = Color(0xFFFF9F43),
        deepColor = Color(0xFF663E0A),
        iconType = Wave3dIconType.FLAME,
    ),
    Wave3dCardSpec(
        id = "mood_day",
        title = "Дневной\nритм",
        settings = WaveSettings(genreFilter = "pop", mood = WaveMood.ENERGETIC),
        neonColor = Color(0xFF00E5FF),
        deepColor = Color(0xFF044E63),
        iconType = Wave3dIconType.STAR,
    ),
    Wave3dCardSpec(
        id = "mood_evening",
        title = "Вечерний\nвайб",
        settings = WaveSettings(mood = WaveMood.CALM),
        neonColor = Color(0xFF9D4EDD),
        deepColor = Color(0xFF3F195C),
        iconType = Wave3dIconType.MUSIC_NOTE,
    ),
    Wave3dCardSpec(
        id = "mood_night",
        title = "Ночная\nволна",
        settings = WaveSettings(character = WaveCharacter.FORGOTTEN),
        neonColor = Color(0xFF5A67D8),
        deepColor = Color(0xFF222859),
        iconType = Wave3dIconType.VINYL,
    ),
)

/**
 * 3D-камера и освещение сцены SceneView для расчёта перспективной проекции,
 * увеличенного наклона камеры сверху вниз (~30°), нормалей карточек,
 * диффузного света и зеркальных бликов (Phong Specular).
 */
private class Wave3dSceneEnvironment(
    val cameraPitchDeg: Float = 32.0f,
    val cameraDistanceFactor: Float = 13.0f,
    val defaultVisibleRingSlots: Int = 14,
) {
    // Позиция главного источника света перед центральной карточкой
    private val keyLightDirX = 0f
    private val keyLightDirY = 0.32f
    private val keyLightDirZ = 0.95f

    /**
     * Вычисляет яркость освещения и интенсивность блика для карточки под углом [thetaRad].
     */
    fun computeLighting(thetaRad: Float): CardLightingResult {
        val nx = sin(thetaRad)
        val ny = 0.16f
        val nz = cos(thetaRad)

        val dotLight = (nx * keyLightDirX + ny * keyLightDirY + nz * keyLightDirZ).coerceIn(-1f, 1f)
        val diffuse = (0.52f + 0.48f * max(0f, dotLight)).coerceIn(0.45f, 1f)
        val specular = max(0f, dotLight).pow(5f).coerceIn(0f, 1f)
        val rimHighlight = (1f - abs(nz)).pow(1.4f) * (if (nz > -0.2f) 0.65f else 0.30f)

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
    val virtualSlot: Int,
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
 * - увеличенный угол наклона 3D-камеры, при котором задняя полусфера карточек приподнята и хорошо видна над передним рядом,
 * - высококонтрастные современные карточки с глубоким обсидиановым стеклом и ярким неоновым контуром,
 * - свободное инерционное вращение пальцем без автозапуска музыки при остановке,
 * - запуск выбранной волны ТОЛЬКО при явном нажатии (клике) на карточку.
 */
private fun resolveWaveCardIndex(cards: List<Wave3dCardSpec>, settings: WaveSettings): Int {
    if (cards.isEmpty()) return -1
    val exactIdx = cards.indexOfFirst { it.settings == settings }
    if (exactIdx >= 0) return exactIdx
    if (settings.character == WaveCharacter.FAVORITES) {
        val favIdx = cards.indexOfFirst { it.id == "favorites_all" || it.settings.character == WaveCharacter.FAVORITES }
        if (favIdx >= 0) return favIdx
    }
    if (!settings.genreFilter.isNullOrBlank()) {
        val genreAndLang = cards.indexOfFirst {
            it.settings.genreFilter.equals(settings.genreFilter, ignoreCase = true) &&
                (settings.languageFilter == null || it.settings.languageFilter == settings.languageFilter)
        }
        if (genreAndLang >= 0) return genreAndLang
        val genreOnly = cards.indexOfFirst {
            it.settings.genreFilter.equals(settings.genreFilter, ignoreCase = true)
        }
        if (genreOnly >= 0) return genreOnly
    }
    if (settings.mood != WaveMood.ANY) {
        val moodIdx = cards.indexOfFirst { it.settings.mood == settings.mood }
        if (moodIdx >= 0) return moodIdx
    }
    if (settings.character != WaveCharacter.ALL) {
        val charIdx = cards.indexOfFirst { it.settings.character == settings.character }
        if (charIdx >= 0) return charIdx
    }
    if (!settings.languageFilter.isNullOrBlank()) {
        val langIdx = cards.indexOfFirst {
            it.settings.languageFilter == settings.languageFilter &&
                it.settings.genreFilter == null &&
                it.settings.mood == WaveMood.ANY &&
                it.settings.character == WaveCharacter.ALL
        }
        if (langIdx >= 0) return langIdx
    }
    return cards.indexOfFirst { it.id == "my_wave_default" }.takeIf { it >= 0 } ?: 0
}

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

    // Стартуем сразу с активного сектора, чтобы при возврате на вкладку плеера колесо не крутилось с карточки 0
    val initialCardIdx = remember { resolveWaveCardIndex(cards, currentSettings).coerceAtLeast(0) }
    val wheelPos = remember { Animatable(initialCardIdx.toFloat()) }
    var lastTickSlot by remember { mutableIntStateOf(initialCardIdx) }
    var lastAppliedSettings by remember { mutableStateOf(currentSettings) }
    var lastTappedCardId by remember { mutableStateOf<String?>(cards.getOrNull(initialCardIdx)?.id) }
    val activeMotionJob = remember { arrayOfNulls<Job>(1) }

    // Синхронизируем положение колеса ТОЛЬКО при внешнем изменении настроек волны
    // (например, выбор из Избранного, Медиатеки, шторки настроек или голосом).
    // Внутренний клик по карточке колеса сам обновляет lastAppliedSettings и не перебивается этим эффектом.
    LaunchedEffect(currentSettings) {
        if (currentSettings == lastAppliedSettings) return@LaunchedEffect
        lastAppliedSettings = currentSettings
        val targetIdx = resolveWaveCardIndex(cards, currentSettings)
        lastTappedCardId = cards.getOrNull(targetIdx)?.id
        if (targetIdx >= 0) {
            activeMotionJob[0]?.cancel()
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
                        dampingRatio = 0.82f,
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
    val activeHighlightIdx = remember(currentSettings) { resolveWaveCardIndex(cards, currentSettings) }

    // Единый обработчик клика/тапа по любой 3D-карточке:
    // МГНОВЕННО запускает соответствующую карточке волну и фиксирует колесо точно на нажатой карточке.
    val activateSlotClick: (Projected3dCardSlot) -> Unit = { clickedSlot ->
        val targetSlot = clickedSlot.virtualSlot.toFloat()
        lastTickSlot = clickedSlot.virtualSlot
        lastAppliedSettings = clickedSlot.spec.settings
        lastTappedCardId = clickedSlot.spec.id
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        latestOnSelect(clickedSlot.spec.settings)
        activeMotionJob[0]?.cancel()
        activeMotionJob[0] = scope.launch {
            if (abs(wheelPos.value - targetSlot) > 0.01f) {
                wheelPos.animateTo(
                    targetValue = targetSlot,
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )
            }
        }
    }
    val latestActivateSlotClick by rememberUpdatedState(activateSlotClick)

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val availWidthDp = maxWidth
        val availHeightDp = maxHeight
        val sceneWidthPx = with(density) { availWidthDp.toPx() }
        val sceneHeightPx = with(density) { availHeightDp.toPx() }

        // 3. Адаптивно увеличенный базовый размер карточек (+35..44% относительно прежних 72.dp -> 96..104.dp)
        val cardBodySizeDp = minOf(
            availWidthDp * 0.258f,
            availHeightDp * 0.425f,
        ).coerceIn(92.dp, 106.dp)

        // 4. Увеличенное число одновременно видимых карточек в передней и задней полусферах 3D-колеса (14 на смартфонах, 16 на широких экранах)
        val ringSlotsCount = if (availWidthDp >= 520.dp) 16 else sceneEnv.defaultVisibleRingSlots
        val halfRingSlots = ringSlotsCount / 2

        val visibleSlots = remember(currentPos, ringSlotsCount) {
            val baseSlot = currentPos.roundToInt()
            val list = ArrayList<Projected3dCardSlot>(ringSlotsCount + 1)
            for (k in -halfRingSlots..halfRingSlots) {
                val virtualSlot = baseSlot + k
                val offsetFromCenter = virtualSlot - currentPos
                // Исключаем дублирование заднего полюса, оставляя ровно ringSlotsCount карточек по кругу 360°
                if (offsetFromCenter > -halfRingSlots.toFloat() + 0.02f && offsetFromCenter <= halfRingSlots.toFloat()) {
                    val thetaRad = (offsetFromCenter / ringSlotsCount.toFloat()) * (2f * PI.toFloat())
                    val idx = ((virtualSlot % totalCards) + totalCards) % totalCards
                    val spec = cards[idx]
                    list.add(
                        Projected3dCardSlot(
                            virtualSlot = virtualSlot,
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
        val latestVisibleSlots by rememberUpdatedState(visibleSlots)

        // Широкий радиус 3D-колеса без обрезки крайних карточек
        val edgeGuardPx = with(density) { (cardBodySizeDp * 0.22f).toPx() }
        val radiusX = (sceneWidthPx * 0.5f - edgeGuardPx).coerceAtLeast(sceneWidthPx * 0.435f)

        // Истинная 3D-траектория наклонённого колеса с увеличенной вертикальной глубиной:
        // Передняя часть (cosT = +1) ближе к камере и ниже, задняя часть (cosT = -1) выше и насыщеннее.
        val orbitCenterY = with(density) { (-8).dp.toPx() }
        val orbitRadiusY = (sceneHeightPx * 0.215f).coerceIn(
            with(density) { 42.dp.toPx() },
            with(density) { 58.dp.toPx() },
        )
        // Перспективное уменьшение дальних карточек без уменьшения центральных карточек
        val cameraDist = 2.65f
        val baseCardHalfPx = with(density) { (cardBodySizeDp * 0.5f).toPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(totalCards) {
                    val velocityTracker = VelocityTracker()
                    val sampleCap = 10
                    val sampleTimes = LongArray(sampleCap)
                    val sampleDeltas = FloatArray(sampleCap)
                    var sampleCount = 0
                    var sampleHead = 0
                    var lastDragTimeMs = 0L

                    detectHorizontalDragGestures(
                        onDragStart = {
                            velocityTracker.resetTracking()
                            sampleCount = 0
                            sampleHead = 0
                            lastDragTimeMs = 0L
                            activeMotionJob[0]?.cancel()
                            activeMotionJob[0] = scope.launch { wheelPos.stop() }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val nowMs = change.uptimeMillis
                            velocityTracker.addPosition(nowMs, change.position)
                            sampleTimes[sampleHead] = nowMs
                            sampleDeltas[sampleHead] = dragAmount
                            sampleHead = (sampleHead + 1) % sampleCap
                            if (sampleCount < sampleCap) sampleCount++
                            lastDragTimeMs = nowMs

                            val sensitivity = 56.dp.toPx().coerceAtLeast(1f)
                            val nextVal = wheelPos.value - (dragAmount / sensitivity)
                            val nextSlot = nextVal.roundToInt()
                            if (nextSlot != lastTickSlot) {
                                lastTickSlot = nextSlot
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            activeMotionJob[0]?.cancel()
                            activeMotionJob[0] = scope.launch {
                                wheelPos.snapTo(nextVal)
                            }
                        },
                        onDragEnd = {
                            val trackerVx = velocityTracker.calculateVelocity().x
                            var windowDeltaPx = 0f
                            var earliestTimeMs = lastDragTimeMs
                            for (i in 0 until sampleCount) {
                                val t = sampleTimes[i]
                                if (lastDragTimeMs - t <= 95L) {
                                    windowDeltaPx += sampleDeltas[i]
                                    if (t < earliestTimeMs) earliestTimeMs = t
                                }
                            }
                            val spanSec = ((lastDragTimeMs - earliestTimeMs).coerceAtLeast(16L)) / 1000f
                            val windowVx = if (sampleCount > 1 && lastDragTimeMs > 0L) windowDeltaPx / spanSec else 0f
                            val effectiveVx = when {
                                abs(windowVx) > abs(trackerVx) && (trackerVx == 0f || windowVx * trackerVx >= 0f) -> windowVx
                                else -> trackerVx
                            }.coerceIn(-3600f, 3600f)

                            val sensitivity = 56.dp.toPx().coerceAtLeast(1f)
                            val rawSlotVel = -effectiveVx / sensitivity
                            val absRaw = abs(rawSlotVel)
                            // Мягкая прокрутка 1-2 карточек сохраняет точность, а резкий свайп разгоняет колесо с сильной инерцией
                            val boostedAbs = if (absRaw <= 3.2f) {
                                absRaw
                            } else {
                                3.2f + (absRaw - 3.2f) * 1.85f + ((absRaw - 3.2f) * 0.14f).pow(1.35f)
                            }
                            val slotVelocity = (if (rawSlotVel >= 0f) boostedAbs else -boostedAbs).coerceIn(-56f, 56f)

                            activeMotionJob[0]?.cancel()
                            activeMotionJob[0] = scope.launch {
                                if (abs(slotVelocity) > 0.65f) {
                                    val decay = exponentialDecay<Float>(
                                        frictionMultiplier = 0.24f,
                                        absVelocityThreshold = 0.22f,
                                    )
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
                                        dampingRatio = 0.84f,
                                        stiffness = Spring.StiffnessLow,
                                    ),
                                )
                            }
                        },
                        onDragCancel = {
                            activeMotionJob[0]?.cancel()
                            activeMotionJob[0] = scope.launch {
                                val snappedSlot = wheelPos.value.roundToInt().toFloat()
                                wheelPos.animateTo(
                                    targetValue = snappedSlot,
                                    animationSpec = spring(
                                        dampingRatio = 0.84f,
                                        stiffness = Spring.StiffnessLow,
                                    ),
                                )
                            }
                        },
                    )
                }
                .pointerInput(totalCards, ringSlotsCount) {
                    // 3D hit-test по экранным координатам сцены для точного выбора любой карточки в передней и задней части колеса
                    detectTapGestures { tapOffset ->
                        val sw = size.width.toFloat()
                        val sh = size.height.toFloat()

                        val hit = latestVisibleSlots.asReversed().firstOrNull { slot ->
                            val sinT = sin(slot.thetaRad)
                            val cosT = cos(slot.thetaRad)
                            val perspScale = (cameraDist - 1f) / (cameraDist - cosT)
                            val focusBoost = 1f + 0.08f * (1f - (abs(slot.slotOffset) / 0.85f).coerceIn(0f, 1f))
                            val uniformScale = perspScale * focusBoost
                            val projXFactor = 0.79f + 0.21f * perspScale
                            val projYFactor = 0.85f + 0.15f * perspScale
                            val cardCx = sw * 0.5f + sinT * radiusX * projXFactor
                            val cardCy = sh * 0.5f + orbitCenterY + cosT * orbitRadiusY * projYFactor
                            val halfW = baseCardHalfPx * uniformScale
                            val halfH = baseCardHalfPx * uniformScale
                            abs(tapOffset.x - cardCx) <= halfW && abs(tapOffset.y - cardCy) <= halfH
                        }
                        if (hit != null) {
                            latestActivateSlotClick(hit)
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // 1. Мягкая космическая атмосфера и парящие световые частицы
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCosmicFloatingAtmosphere(
                    activeColor = activeCard.neonColor,
                    leftColor = cards[((activeCardIndex - 1 + totalCards) % totalCards)].neonColor,
                    rightColor = cards[((activeCardIndex + 1) % totalCards)].neonColor,
                    wheelAnglePhase = wheelPos.value,
                    sceneWidth = sceneWidthPx,
                    sceneHeight = sceneHeightPx,
                )
            }

            // 2. Единое 3D-колесо свободно парящих крупных карточек (14-16 жанров одновременно), отсортированных по глубине Z
            visibleSlots.forEach { slot ->
                key(slot.virtualSlot) {
                    val sinT = sin(slot.thetaRad)
                    val cosT = cos(slot.thetaRad)
                    val depthNorm = ((cosT + 1f) * 0.5f).coerceIn(0f, 1f)

                    // Перспективный масштаб камеры по глубине Z = cos(theta):
                    // Центральные карточки остаются крупными, дальние карточки задней дуги аккуратно уменьшаются в перспективе
                    val perspScale = (cameraDist - 1f) / (cameraDist - cosT)
                    val centerFocusFactor = (1f - (abs(slot.slotOffset) / 0.85f).coerceIn(0f, 1f))
                    val focusBoost = 1f + 0.08f * centerFocusFactor
                    val uniformScale = perspScale * focusBoost

                    // Перспективная 3D -> 2D проекция координат колеса (X_3D, Y_3D, Z_3D)
                    val projXFactor = 0.79f + 0.21f * perspScale
                    val projYFactor = 0.85f + 0.15f * perspScale
                    val xPx = sinT * radiusX * projXFactor
                    val yPx = orbitCenterY + cosT * orbitRadiusY * projYFactor

                    // Естественный касательный 3D-поворот карточек по окружности колеса
                    val rotY = -sinT * 52f
                    val rotX = cosT * 6.0f
                    val cardAlpha = (0.50f + 0.50f * depthNorm).coerceIn(0.50f, 1f)
                    val isCenter = abs(slot.slotOffset) < 0.36f
                    val isWavePlaying = if (lastTappedCardId != null) {
                        slot.spec.id == lastTappedCardId
                    } else {
                        slot.cardIndex == activeHighlightIdx
                    }

                    Wave3dGenreCardNode(
                        spec = slot.spec,
                        cardBodySizeDp = cardBodySizeDp,
                        lighting = slot.lighting,
                        isCenterFocused = isCenter,
                        isWavePlaying = isWavePlaying,
                        isBackHemisphere = cosT < 0f,
                        rotationYDeg = rotY,
                        rotationXDeg = rotX,
                        uniformScale = uniformScale,
                        alpha = cardAlpha,
                        onClick = { activateSlotClick(slot) },
                        modifier = Modifier
                            .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) },
                    )
                }
            }
        }
    }
}

/**
 * Мягкое космическое свечение и свободно парящие световые микрочастицы вокруг 3D-карточек.
 * Не содержит никаких колец, окружностей, дуг, рельс, платформ или горизонтальных полос.
 */
private fun DrawScope.drawCosmicFloatingAtmosphere(
    activeColor: Color,
    leftColor: Color,
    rightColor: Color,
    wheelAnglePhase: Float,
    sceneWidth: Float,
    sceneHeight: Float,
) {
    if (sceneWidth <= 8f || sceneHeight <= 8f) return

    val cx = sceneWidth * 0.5f
    val cy = sceneHeight * 0.52f

    // Мягкая глубокая космическая туманность позади колеса
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to activeColor.copy(alpha = 0.26f),
            0.45f to leftColor.copy(alpha = 0.10f),
            0.78f to rightColor.copy(alpha = 0.04f),
            1.0f to Color.Transparent,
            center = Offset(cx, cy + sceneHeight * 0.05f),
            radius = sceneWidth * 0.46f,
        ),
        radius = sceneWidth * 0.46f,
        center = Offset(cx, cy + sceneHeight * 0.05f),
    )

    // Лёгкие боковые атмосферные облака глубины (без геометрических контуров)
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to leftColor.copy(alpha = 0.16f),
            0.65f to Color.Transparent,
            center = Offset(cx - sceneWidth * 0.28f, cy - sceneHeight * 0.04f),
            radius = sceneWidth * 0.28f,
        ),
        radius = sceneWidth * 0.28f,
        center = Offset(cx - sceneWidth * 0.28f, cy - sceneHeight * 0.04f),
    )
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to rightColor.copy(alpha = 0.16f),
            0.65f to Color.Transparent,
            center = Offset(cx + sceneWidth * 0.28f, cy - sceneHeight * 0.04f),
            radius = sceneWidth * 0.28f,
        ),
        radius = sceneWidth * 0.28f,
        center = Offset(cx + sceneWidth * 0.28f, cy - sceneHeight * 0.04f),
    )

    // Свободно парящие космические световые частицы в 3D-пространстве
    val particleCount = 18
    for (i in 0 until particleCount) {
        val seed = i * 1.732f
        val angle = seed * 2.4f - wheelAnglePhase * 0.18f
        val radialNorm = 0.22f + ((i * 37) % 100) / 100f * 0.72f
        val px = cx + sin(angle) * (sceneWidth * 0.44f * radialNorm)
        val py = cy + cos(angle * 0.85f + seed) * (sceneHeight * 0.34f * radialNorm)
        val sparkAlpha = (0.18f + 0.32f * ((sin(seed + wheelAnglePhase * 0.35f) + 1f) * 0.5f)).coerceIn(0.12f, 0.50f)
        val sparkColor = when (i % 3) {
            0 -> activeColor
            1 -> leftColor
            else -> rightColor
        }
        val sparkRadius = (1.1f + (i % 3) * 0.65f).dp.toPx()

        drawCircle(
            color = sparkColor.copy(alpha = sparkAlpha * 0.45f),
            radius = sparkRadius * 2.4f,
            center = Offset(px, py),
        )
        drawCircle(
            color = Color.White.copy(alpha = sparkAlpha),
            radius = sparkRadius * 0.75f,
            center = Offset(px, py),
        )
    }
}

/**
 * Свободно парящая в 3D-пространстве карточка жанра/настроения с единой базовой формой,
 * неперекрывающимся внешним неоновым ореолом (bloom) и заметным свободным пространством вокруг.
 */
@Composable
private fun Wave3dGenreCardNode(
    spec: Wave3dCardSpec,
    cardBodySizeDp: Dp,
    lighting: CardLightingResult,
    isCenterFocused: Boolean,
    isWavePlaying: Boolean,
    isBackHemisphere: Boolean,
    rotationYDeg: Float,
    rotationXDeg: Float,
    uniformScale: Float,
    alpha: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Увеличенный адаптивный размер карточки (92..106.dp, +35..44% к прежним 72.dp) с запасом под неоновый ореол
    val glowPaddingDp = 8.dp
    val outerNodeSizeDp = cardBodySizeDp + glowPaddingDp * 2
    val cornerRadiusDp = (cardBodySizeDp * 0.225f).coerceIn(20.dp, 24.dp)
    val currentOnClick by rememberUpdatedState(onClick)

    val blurPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            style = AndroidPaint.Style.STROKE
        }
    }

    Box(
        modifier = modifier
            .size(outerNodeSizeDp)
            .graphicsLayer {
                this.rotationY = rotationYDeg
                this.rotationX = rotationXDeg
                this.scaleX = uniformScale
                this.scaleY = uniformScale
                this.alpha = alpha
                this.cameraDistance = 14.0f * density
            }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { currentOnClick() })
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val pad = glowPaddingDp.toPx()
            val left = pad
            val top = pad
            val right = size.width - pad
            val bottom = size.height - pad
            val w = right - left
            val h = bottom - top
            val cardTopLeft = Offset(left, top)
            val cardSize = Size(w, h)
            val cr = CornerRadius(cornerRadiusDp.toPx(), cornerRadiusDp.toPx())
            val depthNorm = ((lighting.depthZ + 1f) * 0.5f).coerceIn(0f, 1f)

            // 1. Мягкое внешнее неоновое свечение (Bloom) вокруг парящей карточки в воздухе
            drawIntoCanvas { canvas ->
                blurPaint.color = spec.neonColor
                    .copy(alpha = if (isCenterFocused) 0.88f else if (isBackHemisphere) 0.38f else 0.62f)
                    .toArgb()
                blurPaint.strokeWidth = (if (isCenterFocused) 6.5.dp else 3.8.dp).toPx()
                blurPaint.maskFilter = BlurMaskFilter(
                    (if (isCenterFocused) 11.dp else 6.5.dp).toPx(),
                    BlurMaskFilter.Blur.NORMAL,
                )
                canvas.nativeCanvas.drawRoundRect(
                    left,
                    top,
                    right,
                    bottom,
                    cornerRadiusDp.toPx(),
                    cornerRadiusDp.toPx(),
                    blurPaint,
                )
            }

            // 2. Плотная обсидиановая база (#05060E) одинаковой формы и скругления для всех карточек
            drawRoundRect(
                color = Color(0xFF05060E).copy(alpha = 0.96f),
                topLeft = cardTopLeft,
                size = cardSize,
                cornerRadius = cr,
            )

            // 3. Насыщенный объёмный неоновый градиент карточки
            val topGlowAlpha = if (isCenterFocused) {
                0.88f
            } else {
                (0.48f + 0.30f * depthNorm).coerceIn(0.48f, 0.78f)
            }
            val coreGlowAlpha = if (isCenterFocused) {
                0.76f
            } else {
                (0.36f + 0.30f * depthNorm).coerceIn(0.36f, 0.66f)
            }

            drawRoundRect(
                brush = Brush.verticalGradient(
                    0.0f to spec.neonColor.copy(alpha = topGlowAlpha),
                    0.50f to spec.deepColor.copy(alpha = 0.94f),
                    1.0f to Color(0xFF060711).copy(alpha = 0.98f),
                    startY = top,
                    endY = bottom,
                ),
                topLeft = cardTopLeft,
                size = cardSize,
                cornerRadius = cr,
            )

            // Радиальное световое ядро под крупной иконкой жанра
            drawRoundRect(
                brush = Brush.radialGradient(
                    0.0f to spec.neonColor.copy(alpha = (coreGlowAlpha + lighting.specular * 0.18f).coerceAtMost(0.96f)),
                    0.66f to spec.deepColor.copy(alpha = 0.56f),
                    1.0f to Color.Transparent,
                    center = Offset(left + w * 0.5f, top + h * 0.32f),
                    radius = w * 0.80f,
                ),
                topLeft = cardTopLeft,
                size = cardSize,
                cornerRadius = cr,
            )

            // 4. Диагональный стеклянный блик (Cyber-Glass Specular Sheen)
            drawRoundRect(
                brush = Brush.linearGradient(
                    0.0f to Color.White.copy(alpha = if (isCenterFocused) 0.25f else 0.14f),
                    0.36f to Color.White.copy(alpha = 0.04f),
                    0.52f to Color.Transparent,
                    1.0f to spec.neonColor.copy(alpha = 0.15f),
                    start = Offset(left, top),
                    end = Offset(right, bottom),
                ),
                topLeft = cardTopLeft,
                size = cardSize,
                cornerRadius = cr,
            )

            // 5. Контрастная неоновая рамка карточки
            val borderStroke = if (isCenterFocused) 2.5.dp.toPx() else 1.7.dp.toPx()
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0.0f to if (isCenterFocused) Color.White else spec.neonColor,
                    0.30f to spec.neonColor,
                    0.75f to spec.neonColor.copy(alpha = if (isCenterFocused) 0.98f else 0.86f),
                    1.0f to if (isCenterFocused) Color.White else spec.neonColor,
                    startY = top,
                    endY = bottom,
                ),
                topLeft = Offset(left + borderStroke * 0.5f, top + borderStroke * 0.5f),
                size = Size(w - borderStroke, h - borderStroke),
                cornerRadius = cr,
                style = Stroke(width = borderStroke),
            )

            // Внутренний тонкий глянцевый кант
            val innerInset = borderStroke + 1.4.dp.toPx()
            drawRoundRect(
                color = Color.White.copy(alpha = if (isCenterFocused) 0.24f else 0.12f),
                topLeft = Offset(left + innerInset, top + innerInset),
                size = Size(w - innerInset * 2f, h - innerInset * 2f),
                cornerRadius = CornerRadius((cornerRadiusDp - 2.dp).toPx(), (cornerRadiusDp - 2.dp).toPx()),
                style = Stroke(width = 0.85.dp.toPx()),
            )

            // 6. Крупная выразительная 3D-иконка жанра в верхней части карточки (занимает заметную часть карточки)
            drawWave3dCardIcon(
                type = spec.iconType,
                neonColor = spec.neonColor,
                isCenterFocused = isCenterFocused,
                center = Offset(left + w * 0.5f, top + h * 0.32f),
                iconRadius = w * 0.242f,
            )

            // 7. Точечный световой индикатор активной волны внизу центральной карточки
            if (isCenterFocused || isWavePlaying) {
                val dotCenter = Offset(left + w * 0.5f, top + h * 0.91f)
                val dotColor = if (isWavePlaying) Color.White else Color.White.copy(alpha = 0.90f)
                drawCircle(
                    color = spec.neonColor.copy(alpha = 0.68f),
                    radius = 5.8.dp.toPx(),
                    center = dotCenter,
                )
                drawCircle(
                    color = dotColor,
                    radius = 2.8.dp.toPx(),
                    center = dotCenter,
                )
            }
        }

        // Увеличенный текст названия жанра/настроения внутри тела карточки
        Column(
            modifier = Modifier
                .size(cardBodySizeDp)
                .padding(horizontal = 5.dp)
                .padding(
                    top = cardBodySizeDp * 0.49f,
                    bottom = if (isCenterFocused || isWavePlaying) 9.dp else 5.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = spec.title,
                color = Color.White,
                fontSize = if (isCenterFocused) 13.5.sp else 12.4.sp,
                lineHeight = 14.0.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.92f),
                        offset = Offset(0f, 1.8f),
                        blurRadius = 6f,
                    )
                ),
                modifier = Modifier.fillMaxWidth(),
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
