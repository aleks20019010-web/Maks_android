package com.maks.music.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.maks.music.MaksBanner
import com.maks.music.media.AudioBandEnergy
import com.maks.music.media.PlayerUiState
import com.maks.music.voice.VoiceEngineState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private enum class MainTab(val label: String, val icon: ImageVector) {
    PLAYER("Плеер", Icons.Rounded.MusicNote),
    EQ("EQ Studio", Icons.Rounded.Tune),
    LIKED("Мне нравится", Icons.Rounded.Favorite),
    LIBRARY("Медиатека", Icons.Rounded.LibraryMusic),
    QUEUE("Очередь", Icons.AutoMirrored.Rounded.QueueMusic),
}

private enum class PlayerViewMode {
    PLAYER,
    MAKS_CORE,
}

private data class AmbientPalette(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val coreHighlight: Color,
    val brightnessScale: Float = 1.0f,
)

private val SpecularGlassBorder = Brush.verticalGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.22f),
        Color.White.copy(alpha = 0.08f),
        Color.White.copy(alpha = 0.03f),
    )
)

/**
 * Гармоничная космическая резервная палитра на случай отсутствия обложки.
 */
private val FallbackCosmicPalette = AmbientPalette(
    primary = Color(0xFF9E2BFF),
    secondary = Color(0xFF0099FF),
    tertiary = Color(0xFFFF1E9C),
    coreHighlight = Color(0xFFF4E4FF),
    brightnessScale = 1.04f,
)

/**
 * AGSL GPU-шейдер органической объёмной космической туманности (Android 13+):
 * - C∞-гладкие аналитические волновые поля без решёточных ячеек floor(p), полностью исключающие
 *   появление ломаных линий, полигональных углов и резких границ;
 * - плавное взаимное перетекание и смешивание оттенков в местах соприкосновения разных цветов;
 * - глубокие тёмные космические просветы для высокого контраста и сочности даже на светлых обложках;
 * - когерентное инерционное течение и многополосная реакция на бас / середину / высокие / акценты.
 */
private const val COSMIC_LIGHTNING_NETWORK_AGSL = """
    uniform float2 iResolution;
    uniform float iTime;
    uniform float iIntensity;
    uniform float iBass;
    uniform float iMid;
    uniform float iHigh;
    uniform float iAccent;
    uniform float2 iFlow;
    uniform float3 c1;
    uniform float3 c2;
    uniform float3 c3;
    uniform float3 cCore;

    // C∞-непрерывная плавная волновая функция без углов и кубической сетки
    float smoothWave(float3 p) {
        float a = sin(p.x * 1.15 + 0.62 * cos(p.y * 0.94 - p.z * 0.72));
        float b = cos(p.y * 1.12 - 0.58 * sin(p.x * 0.88 + p.z * 0.81));
        float c = sin((p.x * 0.74 + p.y * 0.67) + 0.52 * cos(p.z * 1.08 - p.x * 0.61));
        return 0.5 + 0.16667 * (a + b + c);
    }

    // Многослойная изогнутая турбулентность с поворотом под несоизмеримыми углами
    float curvedFbm(float3 p) {
        float v = 0.0;
        float amp = 0.52;
        float3 q = p;
        for (int i = 0; i < 4; i++) {
            v += amp * smoothWave(q);
            float nx = q.x * 1.48 - q.y * 1.11 + 1.42;
            float ny = q.x * 1.11 + q.y * 1.48 - 0.97;
            float nz = q.z * 1.29 + 0.34 * sin(q.x * 0.75) + 1.85;
            q = float3(nx, ny, nz);
            amp *= 0.49;
        }
        return clamp(v, 0.0, 1.0);
    }

    // Плавное вихревое искривление потока (S-образные органические рукава без заломов)
    float2 curvedDomainWarp(float2 p, float zTime, float warpAmt) {
        float wx = sin(p.y * 1.38 + zTime * 0.74 + 0.85 * cos(p.x * 1.12 - zTime * 0.45));
        float wy = cos(p.x * 1.32 - zTime * 0.66 + 0.85 * sin(p.y * 1.18 + zTime * 0.52));
        float2 curl1 = float2(wx, wy);

        float2 r = float2(p.x * 0.80 - p.y * 0.60, p.x * 0.60 + p.y * 0.80);
        float wx2 = cos(r.y * 2.25 - zTime * 0.92 + 0.55 * sin(r.x * 1.75));
        float wy2 = sin(r.x * 2.18 + zTime * 0.86 + 0.55 * cos(r.y * 1.82));
        float2 curl2 = float2(wx2 * 0.44, wy2 * 0.44);

        return p + (curl1 + curl2) * (warpAmt * 0.42);
    }

    half4 main(float2 fragCoord) {
        float2 res = max(iResolution, float2(1.0));
        float2 uv = fragCoord / res;
        float aspect = res.x / res.y;

        // Центр энергетического поля вокруг обложки трека
        float2 coverOrigin = float2(0.50, 0.225);
        float2 p = float2((uv.x - coverOrigin.x) * aspect, uv.y - coverOrigin.y);
        float dist = length(p);

        float morphT = iTime * 0.24;
        float warpAmt = 1.05 + iMid * 0.38;
        float breathScale = 1.0 - iBass * 0.09;

        // Тёмные космические разломы (сохраняют глубину космоса и контраст даже на светлых обложках)
        float2 voidWarp = curvedDomainWarp(p * 1.02 + iFlow * 0.30, morphT * 0.42 + 2.1, warpAmt * 0.85);
        float voidField = curvedFbm(float3(voidWarp, morphT * 0.36 + 1.4));
        float cosmosContrast = smoothstep(0.24, 0.72, voidField);

        // Поле 1 (Primary c1): изогнутые плазменные потоки
        float2 w1 = curvedDomainWarp(p * (1.18 * breathScale) + iFlow * 0.52, morphT * 0.58 + 0.8, warpAmt);
        float f1 = curvedFbm(float3(w1 + iFlow * 0.16, morphT * 0.48 + 0.4));
        float wMask1 = smoothstep(0.32, 0.76, f1) * (0.42 + 0.58 * cosmosContrast);

        // Поле 2 (Secondary c2): встречная волна со сдвинутой фазой и углом
        float2 rotP2 = float2(p.x * 0.78 - p.y * 0.62, p.x * 0.62 + p.y * 0.78);
        float2 w2 = curvedDomainWarp(rotP2 * 1.28 - iFlow * 0.70 + float2(2.1, -1.5), morphT * 0.66 + 4.9, warpAmt * 1.06);
        float f2 = curvedFbm(float3(w2 - iFlow * 0.18, morphT * 0.54 + 3.1));
        float wMask2 = smoothstep(0.34, 0.77, f2) * (0.42 + 0.58 * cosmosContrast);

        // Поле 3 (Tertiary c3 — контрастный глубинный слой: тёмный на светлых обложках / сочный на тёмных)
        float2 rotP3 = float2(p.x * 0.88 + p.y * 0.47, -p.x * 0.47 + p.y * 0.88);
        float2 w3 = curvedDomainWarp(rotP3 * 1.04 + iFlow * 0.34 + float2(-2.0, 2.5), morphT * 0.44 + 7.8, warpAmt * 0.88);
        float f3 = curvedFbm(float3(w3 + iFlow * 0.11, morphT * 0.38 + 6.2));
        float wMask3 = smoothstep(0.26, 0.74, f3);

        // Мягкое взаимное смешивание оттенков на стыках облаков (без резких швов и ступенек)
        float overlap12 = smoothstep(0.08, 0.55, wMask1 * wMask2);
        float overlap13 = smoothstep(0.08, 0.55, wMask1 * wMask3);
        float overlap23 = smoothstep(0.08, 0.55, wMask2 * wMask3);

        float3 softC1 = mix(c1, mix(c2, c3, 0.35), overlap12 * 0.34 + overlap13 * 0.24);
        float3 softC2 = mix(c2, mix(c1, c3, 0.35), overlap12 * 0.34 + overlap23 * 0.24);
        float3 softC3 = mix(c3, mix(c1, c2, 0.50), (overlap13 + overlap23) * 0.22);

        float weightSum = wMask1 + wMask2 + wMask3 * 0.85 + 0.001;
        float3 blendedHue = (softC1 * wMask1 + softC2 * wMask2 + softC3 * (wMask3 * 0.85)) / weightSum;

        // Общая плотность туманности с сохранением тёмных глубин космоса вокруг
        float maxCloud = max(wMask1, wMask2);
        float gasDensity = clamp(maxCloud * 0.82 + (wMask1 * 0.38 + wMask2 * 0.34 + wMask3 * 0.28) * 0.62, 0.0, 1.0);
        float smoothDensity = pow(smoothstep(0.08, 0.94, gasDensity), 1.08);

        // Насыщенная основа поверх глубокого чёрно-индигового космоса
        float3 spaceVoid = float3(0.010, 0.008, 0.026);
        float3 depthTone = c3 * (pow(wMask3, 1.25) * 0.44);
        float3 nebula = spaceVoid + depthTone * (0.45 + 0.55 * (1.0 - maxCloud));
        nebula = mix(nebula, blendedHue * (0.76 + 0.32 * smoothDensity) + depthTone * 0.24, smoothDensity * 0.90);

        // Мягкое сияние вокруг обложки трека с градиентным переливом
        float coverAura = exp(-dist * (2.35 - iBass * 0.34));
        float3 auraTint = mix(softC1, softC2, smoothstep(-0.45, 0.45, p.x));
        nebula += auraTint * (coverAura * (0.28 + iBass * 0.14 + iAccent * 0.20));

        // Плавные изогнутые внутренние энергетические волокна без острых изломов
        float2 veinWarp = curvedDomainWarp(p * 1.42 + iFlow * 0.72, morphT * 0.70 + 9.4, 1.26 + iMid * 0.28);
        float veinScalar = curvedFbm(float3(veinWarp, morphT * 0.56 + 2.4));
        float veinLife = smoothstep(0.28, 0.74, smoothWave(float3(p * 0.95 + iFlow * 0.32, morphT * 0.42 + 8.1)));
        float veinZone = clamp(maxCloud * 1.1 + wMask3 * 0.35, 0.0, 1.0) * veinLife;
        float veinDiff = veinScalar - 0.50;
        float veinCore = exp(-(veinDiff * veinDiff) * 210.0) * veinZone;
        float veinHalo = exp(-(veinDiff * veinDiff) * 34.0) * veinZone;

        float3 veinColor = mix(blendedHue, cCore, 0.32);
        float veinBoost = 0.38 + iHigh * 0.22 + iAccent * 0.30;
        nebula += veinColor * (veinCore * veinBoost + veinHalo * veinBoost * 0.46);

        // Тонкое плавное мерцание космической пыли без резкой пиксельной сетки
        float dustWave = smoothWave(float3(p * 11.5 + iFlow * 1.1, morphT * 0.85))
                       * smoothWave(float3(p * 17.3 - iFlow * 0.9, morphT * 1.05 + 3.1));
        float dustMask = smoothstep(0.62, 0.94, dustWave) * veinZone * (0.14 + iHigh * 0.36);
        nebula += mix(cCore, softC1, 0.30) * dustMask;

        // Мягкое сохранение чистой насыщенности без пересвета в плоский белый/жёлтый
        float luma = dot(nebula, float3(0.299, 0.587, 0.114));
        nebula = max(mix(float3(luma), nebula, 1.22), float3(0.0));
        float peak = max(max(nebula.r, nebula.g), nebula.b);
        if (peak > 0.82) {
            float softPeak = 0.82 + (peak - 0.82) / (1.0 + (peak - 0.82) * 2.4);
            nebula *= softPeak / peak;
        }

        // Защита читаемости статус-бара (верх) и названия трека/времени (середина)
        float statusGuard = 0.72 + 0.28 * smoothstep(0.02, 0.13, uv.y);
        float titleBandDist = abs(uv.y - 0.41);
        float titleGuard = 0.68 + 0.32 * smoothstep(0.025, 0.125, titleBandDist);

        // Плавный переход нижней части экрана в глубокий чёрный цвет
        float bottomFade = smoothstep(0.95, 0.57, uv.y);
        float accentPulse = 1.0 + iAccent * 0.20 + iHigh * 0.08;

        float3 finalRgb = nebula * (statusGuard * titleGuard * bottomFade * iIntensity * accentPulse);
        finalRgb = max(finalRgb, float3(0.005, 0.004, 0.014) * bottomFade);

        return half4(clamp(finalRgb, 0.0, 1.0), 1.0);
    }
"""

private fun hsvToComposeColor(hueDeg: Float, sat: Float, value: Float): Color {
    val h = ((hueDeg % 360f) + 360f) % 360f
    val s = sat.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)
    return Color(AndroidColor.HSVToColor(floatArrayOf(h, s, v)))
}

private fun circularHueDistanceDeg(h1: Float, h2: Float): Float {
    val diff = abs(h1 - h2) % 360f
    return if (diff > 180f) 360f - diff else diff
}

/**
 * Очищает оттенок обложки для космической туманности:
 * сохраняет подлинный цветовой характер, убирает мутность и приподнимает насыщенность,
 * не допуская выбеливания светлых жёлтых и розовых тонов.
 */
private fun purifyNebulaHsv(hueDeg: Float, rawSat: Float, rawVal: Float, maxVal: Float = 0.92f): FloatArray {
    var h = ((hueDeg % 360f) + 360f) % 360f
    // Отводим любые грязные коричнево-болотные оттенки в чистый неоновый янтарь или изумруд
    if (h in 38f..74f && rawSat < 0.76f) {
        h = if (h < 54f) 32f else 138f
    }
    val cleanSat = (rawSat * 1.24f).coerceIn(0.86f, 1.0f)
    val cleanVal = (rawVal * 1.06f).coerceIn(0.74f, maxVal)
    return floatArrayOf(h, cleanSat, cleanVal)
}

/**
 * Подбирает глубокий тёмный контрастный цвет (если обложка светлая) или яркий светящийся акцент (если обложка тёмная).
 */
private fun pickContrastCompanionHue(dominantHue: Float): Float {
    val h = ((dominantHue % 360f) + 360f) % 360f
    return when {
        h < 78f || h >= 310f -> 236f // тёплые жёлтые/оранжевые/розовые/красные -> глубокий сапфирово-индиговый контраст
        h < 185f -> 278f             // зелёные/бирюзовые -> глубокий космический аметист
        else -> 322f                 // синие/фиолетовые -> глубокий неоновый маджента-акцент
    }
}

/**
 * Извлекает 2–3 чистых ярких неоновых цвета из обложки трека:
 * - использует 24 узких цветовых сектора (15°), чтобы синий, фиолетовый и розовый не смешивались в бурый оттенок;
 * - выделяет доминирующий цвет + до двух контрастных неоновых цветов обложки;
 * - для тёмных или монохромных обложек подбирает насыщенную космическую палитру.
 */
private fun extractAmbientPalette(coverArt: Bitmap?, modeLabel: String): AmbientPalette {
    val fallback = when {
        modeLabel.contains("лайк", ignoreCase = true) || modeLabel.contains("Избранное", ignoreCase = true) ->
            AmbientPalette(
                primary = Color(0xFFFF1F7D),
                secondary = Color(0xFF942BFF),
                tertiary = Color(0xFF009EFF),
                coreHighlight = Color(0xFFFFD8F0),
                brightnessScale = 1.04f,
            )
        else -> FallbackCosmicPalette
    }

    if (coverArt == null || coverArt.isRecycled) return fallback

    return runCatching {
        val sampleSize = 32
        val small = Bitmap.createScaledBitmap(coverArt, sampleSize, sampleSize, true)
        try {
            val hsv = FloatArray(3)
            val bucketCount = 24 // 15° на сектор — сохраняет чистые оттенки без смешивания в грязь
            val bucketWeight = FloatArray(bucketCount)
            val bucketCosH = FloatArray(bucketCount)
            val bucketSinH = FloatArray(bucketCount)
            val bucketSatSum = FloatArray(bucketCount)
            val bucketValSum = FloatArray(bucketCount)

            var totalPixels = 0
            var totalValSum = 0f
            var brightPixelCount = 0
            var highLightPixelCount = 0
            var totalChromaticWeight = 0f
            var faintCosH = 0f
            var faintSinH = 0f
            var faintWeight = 0f

            for (y in 0 until small.height) {
                val ny = (y / (small.height - 1f).coerceAtLeast(1f)) - 0.5f
                for (x in 0 until small.width) {
                    val nx = (x / (small.width - 1f).coerceAtLeast(1f)) - 0.5f
                    val centerFactor = (1.18f - sqrt(nx * nx + ny * ny)).coerceIn(0.60f, 1.18f)

                    val pixel = small.getPixel(x, y)
                    if (AndroidColor.alpha(pixel) < 40) continue
                    AndroidColor.colorToHSV(pixel, hsv)

                    val h = hsv[0]
                    val s = hsv[1]
                    val v = hsv[2]
                    val hRad = (h * (PI / 180.0)).toFloat()

                    totalPixels++
                    totalValSum += v
                    if (v > 0.30f) brightPixelCount++
                    if (v > 0.68f) highLightPixelCount++

                    if (s > 0.05f && v > 0.08f) {
                        val fw = s * v
                        faintCosH += cos(hRad) * fw
                        faintSinH += sin(hRad) * fw
                        faintWeight += fw
                    }

                    // Отсекаем серые/почти чёрные пиксели, сохраняя даже небольшие яркие акценты
                    if (v > 0.14f && s > 0.16f) {
                        val vibrancy = s.pow(1.35f) * v.pow(0.95f) * (0.4f + 0.6f * s * v)
                        val weight = vibrancy * centerFactor
                        val b = ((h / 15f).toInt()).coerceIn(0, bucketCount - 1)
                        bucketWeight[b] += weight
                        bucketCosH[b] += cos(hRad) * weight
                        bucketSinH[b] += sin(hRad) * weight
                        bucketSatSum[b] += s * weight
                        bucketValSum[b] += v * weight
                        totalChromaticWeight += weight
                    }
                }
            }

            if (totalPixels == 0) return@runCatching fallback

            val avgVal = totalValSum / totalPixels
            val brightRatio = brightPixelCount.toFloat() / totalPixels.toFloat()
            val highLightRatio = highLightPixelCount.toFloat() / totalPixels.toFloat()
            val isDarkOrMutedCover =
                (avgVal < 0.24f && brightRatio < 0.15f) || totalChromaticWeight < (totalPixels * 0.018f)
            val isLightCover = avgVal > 0.48f || highLightRatio > 0.28f

            if (isDarkOrMutedCover) {
                val baseCoolHue = if (faintWeight > 0.22f) {
                    val rawH = (atan2(faintSinH, faintCosH) * (180.0 / PI)).toFloat()
                    ((rawH % 360f) + 360f) % 360f
                } else {
                    228f
                }
                val accentHue = pickContrastCompanionHue(baseCoolHue)
                return@runCatching AmbientPalette(
                    // Для тёмных обложек подмешиваем яркие светящиеся акценты на тёмной основе
                    primary = hsvToComposeColor(baseCoolHue, 0.90f, 0.96f),
                    secondary = hsvToComposeColor(accentHue, 0.92f, 0.94f),
                    tertiary = hsvToComposeColor((baseCoolHue + 28f) % 360f, 0.88f, 0.42f),
                    coreHighlight = hsvToComposeColor(baseCoolHue, 0.24f, 1.0f),
                    brightnessScale = 0.98f,
                )
            }

            val smoothedWeight = FloatArray(bucketCount) { i ->
                val prev = (i - 1 + bucketCount) % bucketCount
                val next = (i + 1) % bucketCount
                bucketWeight[i] + 0.18f * (bucketWeight[prev] + bucketWeight[next])
            }

            val rankedBuckets = (0 until bucketCount)
                .filter { bucketWeight[it] > 0.001f }
                .sortedByDescending { smoothedWeight[it] }

            if (rankedBuckets.isEmpty()) return@runCatching fallback

            val maxColorVal = if (isLightCover) 0.82f else 0.96f
            fun extractCleanBucketHsv(b: Int): FloatArray {
                val w = bucketWeight[b].coerceAtLeast(1e-4f)
                val rawHue = (atan2(bucketSinH[b], bucketCosH[b]) * (180.0 / PI)).toFloat()
                val rawSat = bucketSatSum[b] / w
                val rawVal = bucketValSum[b] / w
                return purifyNebulaHsv(rawHue, rawSat, rawVal, maxVal = maxColorVal)
            }

            val domBucket = rankedBuckets.first()
            val hsv1 = extractCleanBucketHsv(domBucket)
            val h1 = hsv1[0]
            val s1 = hsv1[1]
            val v1 = if (isLightCover) hsv1[2].coerceAtMost(0.82f) else hsv1[2]

            val secondBucket = rankedBuckets.drop(1).firstOrNull { b ->
                val candHsv = extractCleanBucketHsv(b)
                val hueDist = circularHueDistanceDeg(h1, candHsv[0])
                val share = bucketWeight[b] / totalChromaticWeight
                (hueDist >= 28f && share >= 0.085f) || (hueDist >= 50f && share >= 0.055f)
            }

            val hsv2 = if (secondBucket != null) {
                extractCleanBucketHsv(secondBucket).also {
                    if (isLightCover) it[2] = it[2].coerceAtMost(0.78f)
                }
            } else {
                floatArrayOf(
                    (h1 + if (isLightCover) -34f + 360f else 38f) % 360f,
                    0.92f,
                    if (isLightCover) 0.74f else 0.94f,
                )
            }

            val thirdBucket = rankedBuckets.drop(1).firstOrNull { b ->
                if (b == secondBucket) return@firstOrNull false
                val candHsv = extractCleanBucketHsv(b)
                val dist1 = circularHueDistanceDeg(h1, candHsv[0])
                val dist2 = circularHueDistanceDeg(hsv2[0], candHsv[0])
                val share = bucketWeight[b] / totalChromaticWeight
                dist1 >= 26f && dist2 >= 26f && share >= 0.050f
            }

            // Контрастная балансировка: для светлых обложек c3 принудительно углубляется в тёмный контрастный тон,
            // для тёмных — наоборот добавляет светящийся контрастный акцент.
            val hsv3 = if (isLightCover) {
                val darkContrastHue = if (thirdBucket != null) {
                    val h3 = extractCleanBucketHsv(thirdBucket)[0]
                    if (circularHueDistanceDeg(h1, h3) >= 75f) h3 else pickContrastCompanionHue(h1)
                } else {
                    pickContrastCompanionHue(h1)
                }
                floatArrayOf(darkContrastHue, 0.88f, 0.30f)
            } else if (thirdBucket != null) {
                extractCleanBucketHsv(thirdBucket).also {
                    it[1] = it[1].coerceIn(0.86f, 1.0f)
                    it[2] = it[2].coerceIn(0.38f, 0.72f)
                }
            } else {
                floatArrayOf(
                    pickContrastCompanionHue(h1),
                    0.90f,
                    if (avgVal < 0.34f) 0.84f else 0.44f,
                )
            }

            val brightnessScale = when {
                isLightCover -> 0.82f
                avgVal < 0.30f -> 1.02f
                else -> 0.94f
            }

            AmbientPalette(
                primary = hsvToComposeColor(h1, s1, v1),
                secondary = hsvToComposeColor(hsv2[0], hsv2[1], hsv2[2]),
                tertiary = hsvToComposeColor(hsv3[0], hsv3[1], hsv3[2]),
                coreHighlight = hsvToComposeColor(h1, (s1 * 0.28f).coerceIn(0.16f, 0.36f), 0.98f),
                brightnessScale = brightnessScale,
            )
        } finally {
            if (small !== coverArt && !small.isRecycled) {
                small.recycle()
            }
        }
    }.getOrDefault(fallback)
}

/**
 * Непрерывное 3D-поле плазменной турбулентности (без аллокаций, без скачков по индексам).
 */
private fun smoothPlasmaField3D(x: Float, y: Float, z: Float, t: Float): Float {
    val n1 = sin(x * 2.4f + z * 1.7f + t * 0.65f) * cos(y * 2.2f - z * 1.5f - t * 0.54f)
    val n2 = sin(x * 4.5f - y * 3.8f + z * 2.9f - t * 0.92f) * 0.45f
    val n3 = cos(y * 5.6f + z * 4.1f - x * 2.9f + t * 0.76f) * 0.22f
    return (n1 + n2 + n3) * 0.56f
}

/**
 * Мягкая органически изогнутая внутренняя энергетическая прожилка внутри облаков туманности.
 * Движется и изгибается непрерывно во времени (без floor(cycle) скачков и резких спиц).
 */
private class VolumetricNebulaVein(
    val id: Int,
    val centerX: Float,
    val centerY: Float,
    val baseAngleRad: Float,
    val baseDepthZ: Float,
    val arcLength3D: Float,
    val curvature: Float,
    val lifeSpeed: Float,
    val lifePhaseOffset: Float,
    val colorSlot: Int,
    val nodeCount: Int = 18,
) {
    val nodeX = FloatArray(nodeCount)
    val nodeY = FloatArray(nodeCount)
    val nodeZ = FloatArray(nodeCount)
    val scrX = FloatArray(nodeCount)
    val scrY = FloatArray(nodeCount)
    val fullSpinePath = Path()
    val softHeartPath = Path()
    var currentMeanZ: Float = baseDepthZ
    var currentLifeAlpha: Float = 0f
    var currentMeanScale: Float = 1f
}

private class Volumetric3dNebulaLobe(
    val baseX: Float,
    val baseY: Float,
    val baseZ: Float,
    val radiusNorm: Float,
    val phase: Float,
    val colorSlot: Int,
)

private class Volumetric3dParticle(
    val baseAngleRad: Float,
    val baseRadius3D: Float,
    val baseDepthZ: Float,
    val speed: Float,
    val phase: Float,
    val sizeDp: Float,
    val colorSlot: Int,
)

private class Volumetric3dCosmicScene(
    val veins: List<VolumetricNebulaVein>,
    val clouds: List<Volumetric3dNebulaLobe>,
    val particles: List<Volumetric3dParticle>,
) {
    val sortedIndices = IntArray(veins.size) { it }
}

private fun buildVolumetric3dCosmicScene(): Volumetric3dCosmicScene {
    // 6 мягких органических внутренних прожилок, плавно скользящих внутри газовых облаков
    val veins = listOf(
        VolumetricNebulaVein(
            id = 0, centerX = -0.20f, centerY = -0.04f, baseAngleRad = -0.58f,
            baseDepthZ = -0.22f, arcLength3D = 0.72f, curvature = 0.24f,
            lifeSpeed = 0.26f, lifePhaseOffset = 0.1f, colorSlot = 0,
        ),
        VolumetricNebulaVein(
            id = 1, centerX = 0.22f, centerY = -0.02f, baseAngleRad = 2.48f,
            baseDepthZ = 0.08f, arcLength3D = 0.68f, curvature = -0.22f,
            lifeSpeed = 0.23f, lifePhaseOffset = 1.6f, colorSlot = 1,
        ),
        VolumetricNebulaVein(
            id = 2, centerX = 0.00f, centerY = -0.14f, baseAngleRad = 0.18f,
            baseDepthZ = -0.10f, arcLength3D = 0.78f, curvature = 0.26f,
            lifeSpeed = 0.21f, lifePhaseOffset = 2.9f, colorSlot = 0,
        ),
        VolumetricNebulaVein(
            id = 3, centerX = -0.16f, centerY = 0.15f, baseAngleRad = -0.28f,
            baseDepthZ = 0.34f, arcLength3D = 0.64f, curvature = -0.20f,
            lifeSpeed = 0.19f, lifePhaseOffset = 4.2f, colorSlot = 2,
        ),
        VolumetricNebulaVein(
            id = 4, centerX = 0.18f, centerY = 0.14f, baseAngleRad = 2.86f,
            baseDepthZ = 0.42f, arcLength3D = 0.66f, curvature = 0.21f,
            lifeSpeed = 0.24f, lifePhaseOffset = 5.3f, colorSlot = 1,
        ),
        VolumetricNebulaVein(
            id = 5, centerX = 0.02f, centerY = 0.04f, baseAngleRad = -1.12f,
            baseDepthZ = 0.62f, arcLength3D = 0.74f, curvature = -0.25f,
            lifeSpeed = 0.18f, lifePhaseOffset = 3.7f, colorSlot = 2,
        ),
    )

    // Многослойные газовые доли для pre-Android 13 fallback и мягкой глубины
    val clouds = listOf(
        Volumetric3dNebulaLobe(-0.28f, -0.10f, 0.55f, 0.62f, 0.2f, 0),
        Volumetric3dNebulaLobe(0.28f, -0.06f, 0.35f, 0.58f, 1.5f, 1),
        Volumetric3dNebulaLobe(0.02f, -0.18f, 0.75f, 0.68f, 2.8f, 2),
        Volumetric3dNebulaLobe(-0.24f, 0.16f, 0.20f, 0.52f, 4.1f, 1),
        Volumetric3dNebulaLobe(0.26f, 0.14f, 0.12f, 0.54f, 5.2f, 0),
        Volumetric3dNebulaLobe(0.00f, 0.06f, 0.48f, 0.64f, 3.6f, 2),
    )

    val particles = (0 until 24).map { i ->
        val golden = i * 2.399963f
        val r3D = 0.14f + ((i * 37) % 100) / 100f * 0.58f
        val zDepth = -0.45f + ((i * 53) % 100) / 100f * 1.25f
        Volumetric3dParticle(
            baseAngleRad = golden,
            baseRadius3D = r3D,
            baseDepthZ = zDepth,
            speed = 0.016f + (i % 5) * 0.004f,
            phase = i * 0.83f,
            sizeDp = 1.1f + (i % 3) * 0.5f,
            colorSlot = i % 3,
        )
    }

    return Volumetric3dCosmicScene(
        veins = veins,
        clouds = clouds,
        particles = particles,
    )
}

/**
 * Гладкая кривая Безье без резких углов.
 */
private fun buildSmoothSplinePath(
    path: Path,
    xs: FloatArray,
    ys: FloatArray,
    startIdx: Int,
    endIdxInclusive: Int,
) {
    path.reset()
    if (endIdxInclusive <= startIdx) return
    path.moveTo(xs[startIdx], ys[startIdx])
    if (endIdxInclusive == startIdx + 1) {
        path.lineTo(xs[endIdxInclusive], ys[endIdxInclusive])
        return
    }
    for (i in startIdx until endIdxInclusive - 1) {
        val midX = (xs[i] + xs[i + 1]) * 0.5f
        val midY = (ys[i] + ys[i + 1]) * 0.5f
        path.quadraticTo(xs[i], ys[i], midX, midY)
    }
    val penultimate = endIdxInclusive - 1
    path.quadraticTo(
        xs[penultimate],
        ys[penultimate],
        xs[endIdxInclusive],
        ys[endIdxInclusive],
    )
}

private fun computeUiReadabilityAttenuation(yNorm: Float): Float {
    val statusGuard = 0.72f + 0.28f * ((yNorm - 0.02f) / 0.11f).coerceIn(0f, 1f)
    val bottomFade = (1f - ((yNorm - 0.54f) / 0.38f).coerceIn(0f, 1f)).pow(1.45f)
    val titleDist = abs(yNorm - 0.41f)
    val titleGuard = if (titleDist < 0.095f) {
        val t = (titleDist / 0.095f).coerceIn(0f, 1f)
        0.64f + 0.36f * (t * t * (3f - 2f * t))
    } else {
        1f
    }
    return (statusGuard * bottomFade * titleGuard).coerceIn(0f, 1f)
}

/**
 * Отрисовка объёмных 3D-прожилок и частиц поверх туманности (и полных облаков на Android < 13).
 * Все координаты меняются строго непрерывно без скачков, с общим инерционным потоком.
 */
private fun DrawScope.drawVolumetric3dNebulaEnvironment(
    scene: Volumetric3dCosmicScene,
    c1: Color,
    c2: Color,
    c3: Color,
    coreHighlight: Color,
    timeSec: Float,
    flowX: Float,
    flowY: Float,
    intensity: Float,
    bass: Float,
    mid: Float,
    high: Float,
    accent: Float,
    includeNebulaFallback: Boolean,
    highPerformanceTier: Boolean,
) {
    val w = size.width
    val h = size.height
    val span = min(w, h) * 0.96f
    val originX = w * 0.50f
    val originY = h * 0.225f
    val cameraFocal = 1.85f
    val cameraOffsetZ = 2.25f

    if (includeNebulaFallback) {
        drawRect(Color(0xFF03020A))
        // Независимые крупные газовые облака для каждого из 3 чистых цветов на Android < 13
        for (cIdx in scene.clouds.indices) {
            val cloud = scene.clouds[cIdx]
            val parallax = 0.06f + (1.0f - ((cloud.baseZ + 0.3f) / 1.2f).coerceIn(0.2f, 1f)) * 0.08f
            val cx3D = cloud.baseX + 0.14f * cos(timeSec * 0.22f + cloud.phase) + sin(flowX * 0.7f + cloud.phase) * parallax
            val cy3D = cloud.baseY + 0.10f * sin(timeSec * 0.18f + cloud.phase) + sin(flowY * 0.7f + cloud.phase) * parallax
            val cz3D = cloud.baseZ + 0.20f * sin(timeSec * 0.15f + cloud.phase * 1.2f)

            val persp = (cameraFocal / (cameraOffsetZ + cz3D).coerceAtLeast(0.65f)).coerceIn(0.45f, 1.45f)
            val sx = originX + cx3D * span * persp
            val sy = originY + cy3D * span * persp
            val sr = (w * cloud.radiusNorm * persp * (1f + bass * 0.10f)).coerceAtLeast(16f)

            val cloudColor = when (cloud.colorSlot) {
                0 -> c1
                1 -> c2
                else -> c3
            }
            val depthFade = ((1.35f - cz3D) / 1.85f).coerceIn(0.32f, 1f)
            val yNorm = (sy / h.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val uiGuard = computeUiReadabilityAttenuation(yNorm)
            val cloudAlpha = ((0.46f + bass * 0.10f + accent * 0.14f) * intensity * depthFade * uiGuard).coerceIn(0f, 0.76f)
            if (cloudAlpha <= 0.015f) continue

            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to cloudColor.copy(alpha = cloudAlpha),
                    0.46f to cloudColor.copy(alpha = cloudAlpha * 0.45f),
                    1.0f to Color.Transparent,
                    center = Offset(sx, sy),
                    radius = sr,
                ),
                radius = sr,
                center = Offset(sx, sy),
                blendMode = BlendMode.Screen,
            )
        }
    }

    // 1. Вычисляем плавные изогнутые внутренние энергетические прожилки в 3D (строго непрерывно по timeSec)
    val veins = scene.veins
    val morphRate = 0.55f + mid * 0.50f
    for (vIdx in veins.indices) {
        val v = veins[vIdx]
        val lifeWave = 0.5f + 0.5f * sin(timeSec * v.lifeSpeed + v.lifePhaseOffset)
        v.currentLifeAlpha = lifeWave.pow(1.65f)

        val liveAngle = v.baseAngleRad + 0.28f * sin(timeSec * 0.16f + v.lifePhaseOffset)
        val dirX = cos(liveAngle)
        val dirY = sin(liveAngle)
        val perpX = -dirY
        val perpY = dirX

        val driftX = 0.08f * sin(flowX * 0.45f + v.lifePhaseOffset)
        val driftY = 0.06f * cos(flowY * 0.45f + v.lifePhaseOffset)
        val baseZ = (v.baseDepthZ + 0.24f * sin(timeSec * 0.19f + v.lifePhaseOffset)).coerceIn(-0.72f, 1.25f)

        var sumZ = 0f
        var sumScale = 0f
        val nCount = v.nodeCount
        for (i in 0 until nCount) {
            val u = i.toFloat() / (nCount - 1).toFloat()
            val centered = u - 0.5f
            val along = centered * v.arcLength3D * (1f + bass * 0.08f)
            // Плавная дуга без острых спиц
            val arcOffset = sin(u * PI.toFloat()) * v.curvature

            val fieldLat = smoothPlasmaField3D(
                x = (v.centerX + dirX * along) * 1.4f + v.id * 1.3f,
                y = (v.centerY + dirY * along) * 1.4f,
                z = baseZ + u * 0.4f,
                t = timeSec * morphRate,
            ) * (0.14f + mid * 0.06f) * sin(u * PI.toFloat())

            val fieldZ = smoothPlasmaField3D(
                x = baseZ * 1.5f + u,
                y = (v.centerX + dirX * along) * 1.3f,
                z = (v.centerY + dirY * along) * 1.3f,
                t = -timeSec * (morphRate * 0.85f) + 2.7f,
            ) * 0.22f * sin(u * PI.toFloat())

            val x3D = v.centerX + driftX + dirX * along + perpX * (arcOffset + fieldLat)
            val y3D = v.centerY + driftY + dirY * along + perpY * (arcOffset + fieldLat)
            val z3D = (baseZ + cos(u * PI.toFloat()) * 0.18f + fieldZ).coerceIn(-0.78f, 1.32f)

            v.nodeX[i] = x3D
            v.nodeY[i] = y3D
            v.nodeZ[i] = z3D

            val perspScale = (cameraFocal / (cameraOffsetZ + z3D).coerceAtLeast(0.55f)).coerceIn(0.46f, 1.48f)
            v.scrX[i] = originX + x3D * span * perspScale
            v.scrY[i] = originY + y3D * span * perspScale

            sumZ += z3D
            sumScale += perspScale
        }
        v.currentMeanZ = sumZ / nCount.toFloat()
        v.currentMeanScale = sumScale / nCount.toFloat()
    }

    val sorted = scene.sortedIndices
    for (i in 1 until sorted.size) {
        val keyIdx = sorted[i]
        val keyZ = veins[keyIdx].currentMeanZ
        var j = i - 1
        while (j >= 0 && veins[sorted[j]].currentMeanZ < keyZ) {
            sorted[j + 1] = sorted[j]
            j--
        }
        sorted[j + 1] = keyIdx
    }

    for (orderIdx in sorted.indices) {
        val v = veins[sorted[orderIdx]]
        val lifeAlpha = v.currentLifeAlpha
        if (lifeAlpha <= 0.03f) continue
        if (!highPerformanceTier && v.currentMeanZ > 0.45f) continue

        val baseColor = when (v.colorSlot) {
            0 -> c1
            1 -> c2
            else -> c3
        }

        val depthBrightness = ((1.35f - v.currentMeanZ) / 1.90f).coerceIn(0.35f, 1.0f)
        val midYNorm = (v.scrY[v.nodeCount / 2] / h.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val uiGuard = computeUiReadabilityAttenuation(midYNorm)

        // Умеренная деликатная яркость прожилок, чтобы они мягко жили внутри облаков и не спорили с UI
        val veinAlpha = (intensity * lifeAlpha * depthBrightness * uiGuard *
            (0.34f + high * 0.14f + accent * 0.24f)).coerceIn(0f, 0.56f)
        if (veinAlpha <= 0.02f) continue

        val pScale = v.currentMeanScale
        buildSmoothSplinePath(v.fullSpinePath, v.scrX, v.scrY, 0, v.nodeCount - 1)

        // Непрерывный сдвиг активного участка сияния без пошагового дёрганья
        val travelNorm = 0.22f + 0.56f * (0.5f + 0.5f * sin(timeSec * 0.48f + v.lifePhaseOffset))
        val spanNodes = v.nodeCount - 1
        val heartStart = (travelNorm * spanNodes - 3.0f).toInt().coerceIn(1, spanNodes - 5)
        val heartEnd = (heartStart + 5).coerceAtMost(spanNodes - 1)
        buildSmoothSplinePath(v.softHeartPath, v.scrX, v.scrY, heartStart, heartEnd)

        val wideHaloPx = (11.0f * pScale).coerceIn(5.0f, 16.0f).dp.toPx()
        drawPath(
            path = v.fullSpinePath,
            color = baseColor.copy(alpha = (veinAlpha * 0.24f).coerceIn(0f, 1f)),
            style = Stroke(width = wideHaloPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )

        val softBodyPx = (3.0f * pScale).coerceIn(1.5f, 4.4f).dp.toPx()
        drawPath(
            path = v.softHeartPath,
            color = mixColor(baseColor, coreHighlight, 0.35f).copy(alpha = (veinAlpha * 0.52f).coerceIn(0f, 1f)),
            style = Stroke(width = softBodyPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )
    }

    // 2. Тонкие светящиеся частицы космической пыли внутри туманности
    val particleLimit = if (highPerformanceTier) scene.particles.size else (scene.particles.size * 2) / 3
    for (pIdx in 0 until particleLimit) {
        val pt = scene.particles[pIdx]
        val cycle = ((pt.baseRadius3D + timeSec * pt.speed) % 0.64f) + 0.08f
        val angle = pt.baseAngleRad + 0.18f * sin(timeSec * 0.22f + pt.phase)
        val z3D = (pt.baseDepthZ + 0.28f * cos(timeSec * 0.20f + pt.phase)).coerceIn(-0.72f, 1.25f)

        val persp = (cameraFocal / (cameraOffsetZ + z3D).coerceAtLeast(0.55f)).coerceIn(0.46f, 1.48f)
        val px = originX + cos(angle) * (span * cycle) * persp
        val py = originY + sin(angle) * (span * cycle * 0.88f) * persp

        val yNorm = (py / h.coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (yNorm > 0.72f) continue

        val uiAtten = computeUiReadabilityAttenuation(yNorm)
        val lifeEnv = sin(((cycle - 0.08f) / 0.64f).coerceIn(0f, 1f) * PI.toFloat())
        val depthFade = ((1.35f - z3D) / 1.95f).coerceIn(0.30f, 1f)
        val slowPulse = 0.52f + 0.48f * sin(timeSec * 0.75f + pt.phase)
        val pAlpha = (intensity * lifeEnv * depthFade * slowPulse * uiAtten *
            (0.36f + high * 0.32f + accent * 0.18f)).coerceIn(0f, 0.72f)
        if (pAlpha <= 0.025f) continue

        val pColor = when (pt.colorSlot) {
            0 -> c1
            1 -> c2
            else -> c3
        }
        val rPx = (pt.sizeDp * persp).coerceIn(0.7f, 2.4f).dp.toPx()

        drawCircle(
            color = pColor.copy(alpha = pAlpha * 0.45f),
            radius = rPx * 2.3f,
            center = Offset(px, py),
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            color = coreHighlight.copy(alpha = pAlpha * 0.82f),
            radius = rPx * 0.70f,
            center = Offset(px, py),
            blendMode = BlendMode.Screen,
        )
    }
}

private fun mixColor(a: Color, b: Color, fraction: Float): Color {
    val t = fraction.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * t,
        green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t,
        alpha = a.alpha + (b.alpha - a.alpha) * t,
    )
}

@Composable
private fun LiveMeshGradientBackground(
    palette: AmbientPalette,
    isPlaying: Boolean,
    audioBands: AudioBandEnergy,
    modifier: Modifier = Modifier,
) {
    // Плавный переход к новой чистой палитре при смене трека без сброса фазы движения
    val c1 by animateColorAsState(palette.primary, tween(1600), label = "nebula_c1")
    val c2 by animateColorAsState(palette.secondary, tween(1600), label = "nebula_c2")
    val c3 by animateColorAsState(palette.tertiary, tween(1600), label = "nebula_c3")
    val coreHighlight by animateColorAsState(palette.coreHighlight, tween(1600), label = "nebula_core")
    val brightnessScale by animateFloatAsState(palette.brightnessScale, tween(1600), label = "nebula_bright")

    val playIntensity by animateFloatAsState(
        targetValue = if (isPlaying) 1.06f else 0.86f,
        animationSpec = tween(1100),
        label = "nebula_intensity",
    )
    val effectiveIntensity = (playIntensity * brightnessScale).coerceIn(0.68f, 1.18f)

    // Полностью останавливаем цикл при сворачивании приложения
    val lifecycleOwner = LocalLifecycleOwner.current
    var isAppVisible by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> isAppVisible = true
                Lifecycle.Event.ON_STOP -> isAppVisible = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var timeSec by remember { mutableFloatStateOf(12f) }
    var smoothBass by remember { mutableFloatStateOf(0f) }
    var smoothMid by remember { mutableFloatStateOf(0f) }
    var smoothHigh by remember { mutableFloatStateOf(0f) }
    var smoothAccent by remember { mutableFloatStateOf(0f) }
    var targetFlowAngle by remember { mutableFloatStateOf(0.42f) }
    var flowDirX by remember { mutableFloatStateOf(cos(0.42f)) }
    var flowDirY by remember { mutableFloatStateOf(sin(0.42f)) }
    var flowX by remember { mutableFloatStateOf(0f) }
    var flowY by remember { mutableFloatStateOf(0f) }
    var highPerformanceTier by remember { mutableStateOf(true) }

    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestBands by rememberUpdatedState(if (isPlaying) audioBands else AudioBandEnergy.ZERO)

    // При паузе оставляем очень спокойный медленный дрейф, а при сворачивании останавливаем цикл полностью
    LaunchedEffect(isAppVisible) {
        if (!isAppVisible) return@LaunchedEffect
        var lastNanos = 0L
        var smoothedFrameMs = 16.6f
        while (isAppVisible) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val rawDt = (frameNanos - lastNanos) / 1_000_000_000f
                    val frameMs = rawDt * 1000f
                    smoothedFrameMs = smoothedFrameMs * 0.92f + frameMs.coerceIn(8f, 60f) * 0.08f
                    highPerformanceTier = smoothedFrameMs < 24.5f

                    val dt = rawDt.coerceIn(0f, 0.05f)
                    val targetB = latestBands

                    val kBass = if (targetB.bass > smoothBass) 5.5f else 1.8f
                    val kMid = if (targetB.mid > smoothMid) 4.8f else 1.9f
                    val kHigh = if (targetB.high > smoothHigh) 5.2f else 2.2f
                    val kAcc = if (targetB.accent > smoothAccent) 8.5f else 2.4f

                    smoothBass += (targetB.bass - smoothBass) * (dt * kBass).coerceAtMost(1f)
                    smoothMid += (targetB.mid - smoothMid) * (dt * kMid).coerceAtMost(1f)
                    smoothHigh += (targetB.high - smoothHigh) * (dt * kHigh).coerceAtMost(1f)
                    smoothAccent += (targetB.accent - smoothAccent) * (dt * kAcc).coerceAtMost(1f)

                    // На паузе движение замедляется до созерцательного темпа, в музыке реагирует на бас и середину
                    val morphSpeed = if (latestIsPlaying) {
                        0.32f + smoothMid * 0.48f + smoothBass * 0.24f + smoothAccent * 0.22f
                    } else {
                        0.11f
                    }
                    timeSec += dt * morphSpeed

                    // Когерентное инерционное направление течения: плавно меняет курс без резких разворотов
                    targetFlowAngle += dt * (0.045f + 0.035f * sin(timeSec * 0.23f))
                    val targetDx = cos(targetFlowAngle)
                    val targetDy = sin(targetFlowAngle)
                    val steer = (dt * 0.65f).coerceAtMost(1f)
                    flowDirX += (targetDx - flowDirX) * steer
                    flowDirY += (targetDy - flowDirY) * steer

                    val driftSpeed = if (latestIsPlaying) {
                        0.085f + smoothBass * 0.16f + smoothAccent * 0.09f
                    } else {
                        0.028f
                    }
                    flowX += flowDirX * dt * driftSpeed
                    flowY += flowDirY * dt * driftSpeed
                }
                lastNanos = frameNanos
            }
        }
    }

    val agslShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        remember { runCatching { RuntimeShader(COSMIC_LIGHTNING_NETWORK_AGSL) }.getOrNull() }
    } else {
        null
    }

    val volumetricScene = remember { buildVolumetric3dCosmicScene() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 4f || h <= 4f) return@Canvas

        val hasGpuShader = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslShader != null
        if (hasGpuShader && agslShader != null) {
            agslShader.setFloatUniform("iResolution", w, h)
            agslShader.setFloatUniform("iTime", timeSec)
            agslShader.setFloatUniform("iIntensity", effectiveIntensity)
            agslShader.setFloatUniform("iBass", smoothBass)
            agslShader.setFloatUniform("iMid", smoothMid)
            agslShader.setFloatUniform("iHigh", smoothHigh)
            agslShader.setFloatUniform("iAccent", smoothAccent)
            agslShader.setFloatUniform("iFlow", flowX, flowY)
            agslShader.setFloatUniform("c1", c1.red, c1.green, c1.blue)
            agslShader.setFloatUniform("c2", c2.red, c2.green, c2.blue)
            agslShader.setFloatUniform("c3", c3.red, c3.green, c3.blue)
            agslShader.setFloatUniform("cCore", coreHighlight.red, coreHighlight.green, coreHighlight.blue)
            drawRect(brush = ShaderBrush(agslShader))
        }

        drawVolumetric3dNebulaEnvironment(
            scene = volumetricScene,
            c1 = c1,
            c2 = c2,
            c3 = c3,
            coreHighlight = coreHighlight,
            timeSec = timeSec,
            flowX = flowX,
            flowY = flowY,
            intensity = effectiveIntensity,
            bass = smoothBass,
            mid = smoothMid,
            high = smoothHigh,
            accent = smoothAccent,
            includeNebulaFallback = !hasGpuShader,
            highPerformanceTier = highPerformanceTier,
        )

        // Чистое плавное слияние нижней кромки в чёрный цвет под каруселью и навигацией без тройного затемнения
        drawRect(
            brush = Brush.verticalGradient(
                0.00f to Color.Transparent,
                0.64f to Color.Transparent,
                0.80f to Color.Black.copy(alpha = 0.58f),
                0.92f to Color.Black.copy(alpha = 0.94f),
                1.00f to Color.Black,
            )
        )
    }
}

@Composable
fun MaksScreen(
    viewModel: MaksViewModel,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    onPickMusicFolder: () -> Unit,
    onPushToTalk: () -> Unit,
    onToggleAlwaysListening: (Boolean) -> Unit,
    onShutdownApp: () -> Unit,
) {
    val player by viewModel.playerState.collectAsState()
    val banner by viewModel.banner.collectAsState()
    val voiceState by viewModel.voiceState.collectAsState()
    val micLevel by viewModel.micLevel.collectAsState()
    val musicEnergy by viewModel.musicEnergy.collectAsState()
    val audioBands by viewModel.audioBands.collectAsState()
    val ttsSpeaking by viewModel.isTtsSpeaking.collectAsState()
    val emotion by viewModel.lastEmotion.collectAsState()

    val palette = remember(player.coverArt, player.modeLabel) {
        extractAmbientPalette(player.coverArt, player.modeLabel)
    }
    val accent by animateColorAsState(palette.primary, tween(1400), label = "ambient_accent")

    val alwaysListening = voiceState == VoiceEngineState.LISTENING_WAKE ||
        voiceState == VoiceEngineState.LISTENING_COMMAND

    val avatarMode = when {
        ttsSpeaking -> AvatarMode.SPEAKING
        voiceState == VoiceEngineState.LISTENING_COMMAND -> AvatarMode.LISTENING
        voiceState == VoiceEngineState.ERROR -> AvatarMode.ERROR
        player.isPlaying -> AvatarMode.MUSIC
        emotion == "happy" || emotion == "good" -> AvatarMode.HAPPY
        else -> AvatarMode.IDLE
    }

    val avatarAudioLevel = when {
        ttsSpeaking -> 0.72f
        voiceState == VoiceEngineState.LISTENING_COMMAND -> micLevel
        player.isPlaying -> if (musicEnergy > 0.02f) musicEnergy else 0.42f
        else -> 0.08f
    }

    var activeTab by remember { mutableStateOf(MainTab.PLAYER) }
    var playerViewMode by remember { mutableStateOf(PlayerViewMode.PLAYER) }
    var showSettingsScreen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        LiveMeshGradientBackground(
            palette = palette,
            isPlaying = player.isPlaying || ttsSpeaking,
            audioBands = audioBands,
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                when (activeTab) {
                    MainTab.PLAYER -> {
                        if (playerViewMode == PlayerViewMode.PLAYER) {
                            NowPlayingTab(
                                player = player,
                                accent = accent,
                                avatarMode = avatarMode,
                                avatarAudioLevel = avatarAudioLevel,
                                voiceState = voiceState,
                                alwaysListening = alwaysListening,
                                ttsSpeaking = ttsSpeaking,
                                hasAudioPermission = hasAudioPermission,
                                onRequestAudioPermission = onRequestAudioPermission,
                                onPickMusicFolder = onPickMusicFolder,
                                onToggleAlwaysListening = { onToggleAlwaysListening(!alwaysListening) },
                                onShutdownApp = onShutdownApp,
                                onOpenEq = { activeTab = MainTab.EQ },
                                onOpenSettings = { showSettingsScreen = true },
                                onOpenQueue = { activeTab = MainTab.QUEUE },
                                onSwitchToCore = { playerViewMode = PlayerViewMode.MAKS_CORE },
                                onPushToTalk = onPushToTalk,
                                onTogglePlayPause = { viewModel.togglePlayPause() },
                                onNext = { viewModel.nextTrack() },
                                onPrev = { viewModel.prevTrack() },
                                onSeekTo = { viewModel.seekTo(it) },
                                onToggleLike = { viewModel.toggleLike() },
                                onLikeOnly = {
                                    if (!player.isCurrentLiked) viewModel.toggleLike()
                                },
                                onDislike = { viewModel.dislike() },
                                onToggleShuffle = { viewModel.toggleShuffle() },
                                onCycleRepeat = { viewModel.cycleRepeatMode() },
                                onStartWave = { langFilter -> viewModel.playWave(langFilter) },
                                onApplyWaveSettings = viewModel::playWaveWithSettings,
                                onPlayLiked = { viewModel.playLiked() },
                                onPlayArtist = { artist -> viewModel.playArtist(artist) },
                            )
                        } else {
                            MaksCoreTab(
                                player = player,
                                accent = accent,
                                avatarMode = avatarMode,
                                avatarAudioLevel = avatarAudioLevel,
                                voiceState = voiceState,
                                alwaysListening = alwaysListening,
                                ttsSpeaking = ttsSpeaking,
                                onSwitchToPlayer = { playerViewMode = PlayerViewMode.PLAYER },
                                onPushToTalk = onPushToTalk,
                                onToggleAlwaysListening = { onToggleAlwaysListening(!alwaysListening) },
                                onShutdownApp = onShutdownApp,
                                onSubmitCommand = { cmd -> viewModel.submitCommand(cmd) },
                                onOpenSettings = { showSettingsScreen = true },
                            )
                        }
                    }

                    MainTab.EQ -> EqStudioTab(
                        player = player,
                        accent = accent,
                        onToggleEqEnabled = { viewModel.setEqEnabled(it) },
                        onBandGainChange = { idx, db -> viewModel.setEqBandDb(idx, db) },
                        onSelectPreset = { viewModel.selectEqPreset(it) },
                        onToggleBassBoost = { viewModel.setBassBoostEnabled(it) },
                        onBalanceChange = { viewModel.setStereoBalance(it) },
                        onSelectSleepTimer = { viewModel.setSleepTimer(it) },
                        onSelectCrossfade = viewModel::setCrossfadeSec,
                    )

                    MainTab.LIKED -> LikedTracksTab(
                        player = player,
                        accent = accent,
                        onPlayShuffled = {
                            viewModel.playLiked()
                            activeTab = MainTab.PLAYER
                            playerViewMode = PlayerViewMode.PLAYER
                        },
                        onPlayEntry = { entry ->
                            runCatching {
                                val method = viewModel.javaClass.methods.firstOrNull { it.name == "playLikedEntry" }
                                method?.invoke(viewModel, entry) ?: viewModel.playLiked()
                            }
                            activeTab = MainTab.PLAYER
                            playerViewMode = PlayerViewMode.PLAYER
                        },
                    )

                    MainTab.LIBRARY -> LibraryTab(
                        player = player,
                        accent = accent,
                        hasAudioPermission = hasAudioPermission,
                        loadThumbnail = viewModel::loadTrackThumbnail,
                        onRequestAudioPermission = onRequestAudioPermission,
                        onPickMusicFolder = onPickMusicFolder,
                        onRefresh = { viewModel.refreshLibrary() },
                        onPlayWave = {
                            viewModel.playWave()
                            activeTab = MainTab.PLAYER
                            playerViewMode = PlayerViewMode.PLAYER
                        },
                        onPlayLiked = {
                            viewModel.playLiked()
                            activeTab = MainTab.PLAYER
                            playerViewMode = PlayerViewMode.PLAYER
                        },
                        onPlayArtist = { artist ->
                            viewModel.playArtist(artist)
                            activeTab = MainTab.PLAYER
                            playerViewMode = PlayerViewMode.PLAYER
                        },
                        onPlayTrack = { tracks, index, label ->
                            viewModel.playFromLibrary(tracks, index, label)
                            activeTab = MainTab.PLAYER
                            playerViewMode = PlayerViewMode.PLAYER
                        },
                        onToggleLikeTrack = { viewModel.toggleLikeTrack(it) },
                    )

                    MainTab.QUEUE -> QueueTab(
                        player = player,
                        accent = accent,
                        loadThumbnail = viewModel::loadTrackThumbnail,
                        onPlayQueueIndex = { idx -> viewModel.playQueueIndex(idx) },
                        onRebuildWave = { viewModel.playWave() },
                        onOpenEq = { activeTab = MainTab.EQ },
                    )
                }

                if (showSettingsScreen) {
                    MaksSettingsScreen(
                        viewModel = viewModel,
                        alwaysListening = alwaysListening,
                        onToggleAlwaysListening = onToggleAlwaysListening,
                        onOpenEq = { activeTab = MainTab.EQ },
                        onClose = { showSettingsScreen = false },
                    )
                }

                MaksBannerOverlay(
                    banner = banner,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    onConfirmYes = {
                        viewModel.submitCommand("да")
                        viewModel.dismissBanner()
                    },
                    onConfirmNo = {
                        viewModel.submitCommand("нет")
                        viewModel.dismissBanner()
                    },
                    onDismiss = { viewModel.dismissBanner() },
                )
            }

            val showMiniPlayer = !isImeVisible &&
                (activeTab != MainTab.PLAYER || playerViewMode == PlayerViewMode.MAKS_CORE) &&
                player.currentTrack != null
            if (showMiniPlayer) {
                MiniPlayerBar(
                    player = player,
                    accent = accent,
                    onClick = {
                        activeTab = MainTab.PLAYER
                        playerViewMode = PlayerViewMode.PLAYER
                    },
                    onTogglePlayPause = { viewModel.togglePlayPause() },
                    onNext = { viewModel.nextTrack() },
                )
            }

            if (!isImeVisible) {
                BottomNavBar(
                    activeTab = activeTab,
                    onSelect = { tab ->
                        if (tab == MainTab.PLAYER && activeTab == MainTab.PLAYER && playerViewMode == PlayerViewMode.MAKS_CORE) {
                            playerViewMode = PlayerViewMode.PLAYER
                        }
                        activeTab = tab
                    },
                )
            }
        }
    }
}

@Composable
private fun MaksBannerOverlay(
    banner: MaksBanner?,
    modifier: Modifier = Modifier,
    onConfirmYes: () -> Unit,
    onConfirmNo: () -> Unit,
    onDismiss: () -> Unit,
) {
    AnimatedVisibility(
        visible = banner != null,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
        modifier = modifier,
    ) {
        banner?.let { b ->
            MaksReplyToast(
                banner = b,
                onConfirmYes = onConfirmYes,
                onConfirmNo = onConfirmNo,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun MiniPlayerBar(
    player: PlayerUiState,
    accent: Color,
    onClick: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
) {
    val track = player.currentTrack ?: return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaksColors.SpaceSurface.copy(alpha = 0.88f))
            .border(1.dp, SpecularGlassBorder, RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaksColors.VioletAccent.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = player.coverArt
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = MaksColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist.ifBlank { "Локальный файл" },
                color = MaksColors.TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = "Пауза / Играть",
                tint = MaksColors.TextPrimary,
            )
        }
        IconButton(onClick = onNext, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = Icons.Rounded.SkipNext,
                contentDescription = "Дальше",
                tint = MaksColors.TextPrimary,
            )
        }
    }
}

@Composable
private fun BottomNavBar(
    activeTab: MainTab,
    onSelect: (MainTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xE8080911))
            .border(1.dp, SpecularGlassBorder, RoundedCornerShape(0.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MainTab.entries.forEach { tab ->
            val selected = activeTab == tab
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onSelect(tab) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tab.label,
                    tint = if (selected) MaksColors.LavenderGlow else MaksColors.TextMuted,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = tab.label,
                    color = if (selected) MaksColors.TextPrimary else MaksColors.TextMuted,
                    fontSize = 10.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}