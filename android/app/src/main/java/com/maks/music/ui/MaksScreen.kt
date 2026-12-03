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
    val contrastMode: Float = 0f, // >0: светлая обложка (глубокие тёмные просветы), <0: тёмная обложка (яркие светлые переливы)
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
    secondary = Color(0xFF00C2FF),
    tertiary = Color(0xFFFF3DA8),
    coreHighlight = Color(0xFFCC7BFF),
    brightnessScale = 1.04f,
    contrastMode = -0.35f,
)

/**
 * AGSL GPU-шейдер динамической космической туманности (Android 13+):
 * - C∞-гладкие перетекающие облака без решёточных углов, ломаных линий и "червей";
 * - чёткое заметное плавное перемещение цветовых потоков по экрану;
 * - мягкое смешивание оттенков в местах соприкосновения облаков без превращения в грязно-бурый фон;
 * - истинный контраст: глубокие тёмные разломы для светлых обложек и яркие светящиеся переливы для тёмных.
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
    uniform float iContrastMode;
    uniform float3 c1;
    uniform float3 c2;
    uniform float3 c3;
    uniform float3 cCore;

    float2 curvedFlowWarp(float2 p, float t, float warpAmt) {
        float wx = sin(p.y * 1.65 + t * 0.72 + 0.75 * cos(p.x * 1.25 - t * 0.44));
        float wy = cos(p.x * 1.55 - t * 0.64 + 0.75 * sin(p.y * 1.32 + t * 0.51));
        float2 r = float2(p.x * 0.80 - p.y * 0.60, p.x * 0.60 + p.y * 0.80);
        float wx2 = cos(r.y * 2.35 - t * 0.88) * 0.42;
        float wy2 = sin(r.x * 2.25 + t * 0.82) * 0.42;
        return p + (float2(wx, wy) + float2(wx2, wy2)) * (warpAmt * 0.24);
    }

    float orbPlume(float2 q, float2 center, float invRadiusSq) {
        float2 d = q - center;
        return exp(-dot(d, d) * invRadiusSq);
    }

    // Смешивание двух оттенков без провала в пыльный серый/бурый тон на границе
    float3 mixVivid(float3 a, float3 b, float t) {
        float minA = min(min(a.r, a.g), a.b);
        float maxA = max(max(a.r, a.g), a.b);
        float minB = min(min(b.r, b.g), b.b);
        float maxB = max(max(b.r, b.g), b.b);

        float3 m = mix(a, b, t);
        float minM = min(min(m.r, m.g), m.b);
        float maxM = max(max(m.r, m.g), m.b);
        float curChroma = maxM - minM;

        float targetChroma = max(mix(maxA - minA, maxB - minB, t), 0.001);
        float oppFactor = 1.0 - clamp(curChroma / targetChroma, 0.0, 1.0);
        float tCrisp = mix(t, smoothstep(0.36, 0.64, t), oppFactor * 0.85);

        float3 m2 = mix(a, b, tCrisp);
        float targetMin = mix(minA, minB, tCrisp);
        float targetMax = mix(maxA, maxB, tCrisp);
        float min2 = min(min(m2.r, m2.g), m2.b);

        float3 clean = max(m2 - float3(max(min2 - targetMin, 0.0) * 0.86), float3(0.0));
        float cleanMax = max(max(clean.r, clean.g), clean.b);
        if (cleanMax > 0.001) {
            clean *= clamp(targetMax / cleanMax, 0.92, 2.40);
        }
        return clean;
    }

    half4 main(float2 fragCoord) {
        float2 res = max(iResolution, float2(1.0));
        float2 uv = fragCoord / res;
        float aspect = res.x / res.y;

        float2 coverOrigin = float2(0.50, 0.225);
        float2 p = float2((uv.x - coverOrigin.x) * aspect, uv.y - coverOrigin.y);
        float dist = length(p);

        float t = iTime * 0.62;
        float warpAmt = 0.82 + iMid * 0.34;
        float breath = 1.0 - iBass * 0.08;
        float2 q = curvedFlowWarp(p * breath + iFlow * 0.28, t, warpAmt);

        // 1. Первичный цветовой поток c1 (крупные плавно движущиеся облака)
        float2 c1A = float2(0.36 * cos(t * 0.54 + 0.4), 0.22 * sin(t * 0.41 - 0.3));
        float2 c1B = float2(-0.34 * sin(t * 0.46 + 1.5), 0.28 * cos(t * 0.50 + 1.1));
        float wave1 = 0.5 + 0.5 * sin(q.x * 2.15 - q.y * 1.45 + t * 0.76 + iFlow.x * 1.2);
        float m1 = clamp(
            orbPlume(q, c1A, 2.75) * 0.95 +
            orbPlume(q, c1B, 3.05) * 0.84 +
            smoothstep(0.46, 0.96, wave1) * 0.40,
            0.0,
            1.0
        );

        // 2. Вторичный цветовой поток c2 (независимая орбита и противофаза)
        float2 c2A = float2(0.40 * sin(t * 0.48 + 2.2), -0.18 * cos(t * 0.39 + 0.9));
        float2 c2B = float2(-0.30 * cos(t * 0.57 + 0.6), 0.32 * sin(t * 0.44 - 1.7));
        float wave2 = 0.5 + 0.5 * cos(q.x * 1.85 + q.y * 2.10 - t * 0.68 - iFlow.y * 1.1);
        float m2 = clamp(
            orbPlume(q, c2A, 2.85) * 0.95 +
            orbPlume(q, c2B, 3.15) * 0.84 +
            smoothstep(0.48, 0.96, wave2) * 0.38,
            0.0,
            1.0
        );

        // 3. Контрастный поток c3 (тёмный глубинный на светлых обложках / яркий неоновый на тёмных)
        float2 c3A = float2(0.38 * cos(t * 0.51 + 3.8), -0.20 * sin(t * 0.45 + 2.4));
        float2 c3B = float2(-0.36 * sin(t * 0.42 - 1.1), 0.24 * cos(t * 0.56 + 2.9));
        float wave3 = 0.5 + 0.5 * sin(q.x * 2.40 + q.y * 1.75 + t * 0.84 - iFlow.x * 0.9);
        float m3 = clamp(
            orbPlume(q, c3A, 2.70) * 0.92 +
            orbPlume(q, c3B, 3.05) * 0.80 +
            smoothstep(0.48, 0.97, wave3) * 0.42,
            0.0,
            1.0
        );

        // Чистое смешивание c1 и c2 без серой дымки на границе облаков
        float w1 = pow(m1, 1.42);
        float w2 = pow(m2, 1.42);
        float ratio12 = w2 / max(w1 + w2, 0.001);
        float3 cloudHue = mixVivid(c1, c2, smoothstep(0.16, 0.84, ratio12));
        float cloudEnergy = clamp(max(w1, w2) + min(w1, w2) * 0.22, 0.0, 1.0);
        cloudEnergy = pow(cloudEnergy, 1.14);

        float lightCoverAmt = clamp(iContrastMode, 0.0, 1.0);
        float darkCoverAmt = clamp(-iContrastMode, 0.0, 1.0);

        // Для светлых обложек: m3 вырезает глубокие чистые тёмные русла между яркими облаками
        float shadowChannel = pow(m3, 1.28) * (0.24 + 0.62 * lightCoverAmt);
        float sculptedCloud = cloudEnergy * (1.0 - shadowChannel * 0.82);

        // Глубокий чистый космический фон без мутного подъёма чёрного
        float3 spaceVoid = float3(0.004, 0.003, 0.012);
        float3 deepChannel = c3 * (pow(m3, 1.35) * (0.28 + 0.22 * lightCoverAmt));
        float3 nebula = spaceVoid + deepChannel * (1.0 - smoothstep(0.15, 0.72, sculptedCloud));

        // Насыщенные сочные облака c1/c2 поверх чистого тёмного космоса без бурых переходов
        float cloudMask = smoothstep(0.10, 0.86, sculptedCloud);
        nebula = mixVivid(nebula, cloudHue * (0.94 + 0.18 * sculptedCloud), cloudMask);

        // Для тёмных и средних обложек: яркий неоновый контрастный слой c3 без белёсой пыли
        float darkRibbonFactor = max(darkCoverAmt, (1.0 - lightCoverAmt) * 0.35);
        if (darkRibbonFactor > 0.02) {
            float brightPlume = pow(m3, 1.24) * darkRibbonFactor;
            float ribbon = smoothstep(0.58, 0.98, 0.5 + 0.5 * sin(q.x * 2.8 - q.y * 2.2 + t * 0.95));
            float3 brightTint = mixVivid(c3, cCore, ribbon * 0.16);
            float neonAdd = clamp(brightPlume * 0.72 + ribbon * darkCoverAmt * 0.20, 0.0, 0.88);
            nebula = max(nebula, brightTint * neonAdd) + brightTint * (neonAdd * 0.26 * (1.0 - nebula));
        }

        // Чистое гало вокруг обложки трека
        float coverAura = exp(-dist * (2.30 - iBass * 0.32));
        float3 auraTint = mixVivid(c1, mixVivid(c2, c3, darkCoverAmt * 0.42), 0.5 + 0.5 * sin(t * 0.75 + p.x * 2.0));
        nebula += auraTint * (coverAura * (0.32 + iBass * 0.16 + iAccent * 0.22) * (1.0 - lightCoverAmt * 0.22));

        // Повышение чистоты цвета и удаление остаточной серой дымки ("пыльности")
        float luma = dot(nebula, float3(0.299, 0.587, 0.114));
        nebula = max(mix(float3(luma), nebula, 1.44), float3(0.0));
        float minChan = min(min(nebula.r, nebula.g), nebula.b);
        float maxChan = max(max(nebula.r, nebula.g), nebula.b);
        nebula = max(nebula - float3(minChan * 0.28 * (1.0 - maxChan * 0.50)), float3(0.0));

        float peak = max(max(nebula.r, nebula.g), nebula.b);
        if (peak > 0.94) {
            float softPeak = 0.94 + (peak - 0.94) / (1.0 + (peak - 0.94) * 2.4);
            nebula *= softPeak / peak;
        }

        // Лёгкая защита читаемости статус-бара и названия трека без замутнения всего экрана
        float guardFloor = mix(0.90, 0.78, lightCoverAmt);
        float statusGuard = guardFloor + (1.0 - guardFloor) * smoothstep(0.015, 0.095, uv.y);
        float titleBandDist = abs(uv.y - 0.41);
        float titleGuard = (guardFloor + 0.04) + (0.96 - guardFloor) * smoothstep(0.015, 0.095, titleBandDist);

        // Плавный уход нижней части экрана в чёрный фон карусели и навигации
        float bottomFade = smoothstep(0.95, 0.57, uv.y);
        float accentPulse = 1.0 + iAccent * 0.18 + iHigh * 0.08;

        float3 finalRgb = nebula * (statusGuard * titleGuard * bottomFade * iIntensity * accentPulse);
        finalRgb = max(finalRgb, float3(0.004, 0.003, 0.012) * bottomFade);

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
 * сохраняет подлинный цветовой характер, убирает мутность и поднимает чистоту цвета до сочного неона.
 */
private fun purifyNebulaHsv(hueDeg: Float, rawSat: Float, rawVal: Float, maxVal: Float = 0.98f): FloatArray {
    var h = ((hueDeg % 360f) + 360f) % 360f
    // Отводим любые грязные коричнево-болотные оттенки в чистый неоновый янтарь или изумруд
    if (h in 36f..76f && rawSat < 0.80f) {
        h = if (h < 54f) 30f else 142f
    }
    val cleanSat = (rawSat * 1.38f).coerceIn(0.93f, 1.0f)
    val cleanVal = (rawVal * 1.10f).coerceIn(0.84f, maxVal)
    return floatArrayOf(h, cleanSat, cleanVal)
}

/**
 * Подбирает глубокий тёмный контрастный цвет (если обложка светлая) или яркий неоновый акцент (если обложка тёмная).
 */
private fun pickContrastCompanionHue(dominantHue: Float): Float {
    val h = ((dominantHue % 360f) + 360f) % 360f
    return when {
        h < 78f || h >= 310f -> 236f // тёплые жёлтые/оранжевые/розовые/красные -> глубокий сапфирово-индиговый контраст
        h < 185f -> 278f             // зелёные/бирюзовые -> глубокий космический аметист
        else -> 322f                 // синие/фиолетовые -> яркий неоновый маджента-акцент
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
                coreHighlight = Color(0xFFFF8AE0),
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
            var darkPixelCount = 0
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
                    if (v > 0.64f) highLightPixelCount++
                    if (v < 0.24f) darkPixelCount++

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
            val darkRatio = darkPixelCount.toFloat() / totalPixels.toFloat()

            val isVeryDarkOrMonochrome =
                (avgVal < 0.22f && brightRatio < 0.14f) || totalChromaticWeight < (totalPixels * 0.018f)
            val isLightCover = !isVeryDarkOrMonochrome && (avgVal >= 0.42f || highLightRatio >= 0.24f)
            val isDarkCover = isVeryDarkOrMonochrome || (!isLightCover && (avgVal <= 0.34f || darkRatio >= 0.52f))

            if (isVeryDarkOrMonochrome) {
                val baseCoolHue = if (faintWeight > 0.22f) {
                    val rawH = (atan2(faintSinH, faintCosH) * (180.0 / PI)).toFloat()
                    ((rawH % 360f) + 360f) % 360f
                } else {
                    228f
                }
                val accentHue = pickContrastCompanionHue(baseCoolHue)
                return@runCatching AmbientPalette(
                    // Для тёмной обложки: глубокий основной оттенок + чистые неоновые переливы без белёсой пыли
                    primary = hsvToComposeColor(baseCoolHue, 0.96f, 0.90f),
                    secondary = hsvToComposeColor(accentHue, 0.94f, 1.0f),
                    tertiary = hsvToComposeColor((accentHue + 34f) % 360f, 0.90f, 1.0f),
                    coreHighlight = hsvToComposeColor(accentHue, 0.56f, 1.0f),
                    brightnessScale = 1.06f,
                    contrastMode = -0.95f,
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

            fun extractCleanBucketHsv(b: Int): FloatArray {
                val w = bucketWeight[b].coerceAtLeast(1e-4f)
                val rawHue = (atan2(bucketSinH[b], bucketCosH[b]) * (180.0 / PI)).toFloat()
                val rawSat = bucketSatSum[b] / w
                val rawVal = bucketValSum[b] / w
                return purifyNebulaHsv(rawHue, rawSat, rawVal, maxVal = 1.0f)
            }

            val domBucket = rankedBuckets.first()
            val hsv1 = extractCleanBucketHsv(domBucket)
            val h1 = hsv1[0]
            val s1 = hsv1[1]
            val v1 = hsv1[2].coerceIn(0.90f, 1.0f)

            val secondBucket = rankedBuckets.drop(1).firstOrNull { b ->
                val candHsv = extractCleanBucketHsv(b)
                val hueDist = circularHueDistanceDeg(h1, candHsv[0])
                val share = bucketWeight[b] / totalChromaticWeight
                (hueDist >= 28f && share >= 0.075f) || (hueDist >= 50f && share >= 0.045f)
            }

            val hsv2 = if (secondBucket != null) {
                extractCleanBucketHsv(secondBucket).also {
                    if (isDarkCover) {
                        it[1] = it[1].coerceIn(0.90f, 1.0f)
                        it[2] = it[2].coerceIn(0.94f, 1.0f)
                    }
                }
            } else {
                floatArrayOf(
                    (h1 + if (isDarkCover) 44f else 34f) % 360f,
                    0.95f,
                    if (isDarkCover) 1.0f else 0.96f,
                )
            }

            val thirdBucket = rankedBuckets.drop(1).firstOrNull { b ->
                if (b == secondBucket) return@firstOrNull false
                val candHsv = extractCleanBucketHsv(b)
                val dist1 = circularHueDistanceDeg(h1, candHsv[0])
                val dist2 = circularHueDistanceDeg(hsv2[0], candHsv[0])
                val share = bucketWeight[b] / totalChromaticWeight
                dist1 >= 26f && dist2 >= 26f && share >= 0.045f
            }

            // Контрастная балансировка с максимальной чистотой оттенка:
            // - светлая обложка -> глубокий чистый тёмный c3, вырезающий тёмные космические русла
            // - тёмная обложка -> яркий сочный неоновый c3, создающий живые светлые переливы
            val hsv3 = when {
                isLightCover -> {
                    val darkHue = if (thirdBucket != null) {
                        val h3 = extractCleanBucketHsv(thirdBucket)[0]
                        if (circularHueDistanceDeg(h1, h3) >= 70f) h3 else pickContrastCompanionHue(h1)
                    } else {
                        pickContrastCompanionHue(h1)
                    }
                    floatArrayOf(darkHue, 0.96f, 0.28f)
                }
                isDarkCover -> {
                    val brightHue = if (thirdBucket != null) {
                        extractCleanBucketHsv(thirdBucket)[0]
                    } else {
                        pickContrastCompanionHue(h1)
                    }
                    floatArrayOf(brightHue, 0.88f, 1.0f)
                }
                thirdBucket != null -> extractCleanBucketHsv(thirdBucket).also {
                    it[1] = it[1].coerceIn(0.92f, 1.0f)
                    it[2] = it[2].coerceIn(0.68f, 0.94f)
                }
                else -> floatArrayOf(pickContrastCompanionHue(h1), 0.94f, 0.82f)
            }

            val contrastMode = when {
                isLightCover -> 0.92f
                isDarkCover -> -0.92f
                else -> 0.0f
            }

            val brightnessScale = when {
                isLightCover -> 0.98f
                isDarkCover -> 1.06f
                else -> 1.02f
            }

            AmbientPalette(
                primary = hsvToComposeColor(h1, s1, v1),
                secondary = hsvToComposeColor(hsv2[0], hsv2[1], hsv2[2]),
                tertiary = hsvToComposeColor(hsv3[0], hsv3[1], hsv3[2]),
                coreHighlight = hsvToComposeColor(
                    if (isDarkCover) hsv3[0] else h1,
                    0.56f,
                    1.0f,
                ),
                brightnessScale = brightnessScale,
                contrastMode = contrastMode,
            )
        } finally {
            if (small !== coverArt && !small.isRecycled) {
                small.recycle()
            }
        }
    }.getOrDefault(fallback)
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
    val clouds: List<Volumetric3dNebulaLobe>,
    val particles: List<Volumetric3dParticle>,
)

private fun buildVolumetric3dCosmicScene(): Volumetric3dCosmicScene {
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
        clouds = clouds,
        particles = particles,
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

    // Мягкие частицы звёздной пыли без штриховых "червей" вокруг обложки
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

@Composable
private fun LiveMeshGradientBackground(
    palette: AmbientPalette,
    isPlaying: Boolean,
    audioBands: AudioBandEnergy,
    modifier: Modifier = Modifier,
) {
    // Плавный переход к новой чистой палитре при смене трека без сброса фазы движения
    val c1 by animateColorAsState(palette.primary, tween(1400), label = "nebula_c1")
    val c2 by animateColorAsState(palette.secondary, tween(1400), label = "nebula_c2")
    val c3 by animateColorAsState(palette.tertiary, tween(1400), label = "nebula_c3")
    val coreHighlight by animateColorAsState(palette.coreHighlight, tween(1400), label = "nebula_core")
    val brightnessScale by animateFloatAsState(palette.brightnessScale, tween(1400), label = "nebula_bright")
    val contrastMode by animateFloatAsState(palette.contrastMode, tween(1400), label = "nebula_contrast")

    val playIntensity by animateFloatAsState(
        targetValue = if (isPlaying) 1.06f else 0.88f,
        animationSpec = tween(1100),
        label = "nebula_intensity",
    )
    val effectiveIntensity = (playIntensity * brightnessScale).coerceIn(0.74f, 1.18f)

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

                    // Заметное плавное движение и перетекание цветов в музыке + спокойный дрейф на паузе
                    val morphSpeed = if (latestIsPlaying) {
                        0.78f + smoothMid * 0.85f + smoothBass * 0.45f + smoothAccent * 0.36f
                    } else {
                        0.28f
                    }
                    timeSec += dt * morphSpeed

                    // Когерентное инерционное направление течения: плавно меняет курс без резких разворотов
                    targetFlowAngle += dt * (0.14f + 0.08f * sin(timeSec * 0.32f))
                    val targetDx = cos(targetFlowAngle)
                    val targetDy = sin(targetFlowAngle)
                    val steer = (dt * 0.85f).coerceAtMost(1f)
                    flowDirX += (targetDx - flowDirX) * steer
                    flowDirY += (targetDy - flowDirY) * steer

                    val driftSpeed = if (latestIsPlaying) {
                        0.24f + smoothBass * 0.28f + smoothAccent * 0.16f
                    } else {
                        0.09f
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
            agslShader.setFloatUniform("iContrastMode", contrastMode)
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