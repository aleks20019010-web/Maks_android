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
    val brightnessScale: Float = 0.92f,
)

private val SpecularGlassBorder = Brush.verticalGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.22f),
        Color.White.copy(alpha = 0.08f),
        Color.White.copy(alpha = 0.03f),
    )
)

/**
 * Спокойная резервная космическая палитра на случай отсутствия обложки или ошибки чтения.
 */
private val FallbackCosmicPalette = AmbientPalette(
    primary = Color(0xFF7248B8),
    secondary = Color(0xFF2E5B9E),
    tertiary = Color(0xFF4B2D82),
    coreHighlight = Color(0xFFD9C8FF),
    brightnessScale = 0.78f,
)

/**
 * AGSL GPU-шейдер космической энергетической сети:
 * - тёмная космическая основа;
 * - мягкие объёмные туманности и облака света вокруг обложки (uv ~ (0.50, 0.23));
 * - фрактальные разветвлённые электрические молнии и прожилки (multi-octave ridged FBM);
 * - плавно бегущие энергетические импульсы от обложки трека к краям экрана;
 * - независимое глубокое затемнение нижней части экрана.
 */
private const val COSMIC_LIGHTNING_NETWORK_AGSL = """
    uniform float2 iResolution;
    uniform float iTime;
    uniform float iIntensity;
    uniform float iEnergy;
    uniform float2 iFlow;
    uniform float3 c1;
    uniform float3 c2;
    uniform float3 c3;
    uniform float3 cCore;

    float hash21(float2 p) {
        p = fract(p * float2(127.1, 311.7));
        p += dot(p, p + 34.53);
        return fract(p.x * p.y);
    }

    float noise2d(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        float2 u = f * f * (3.0 - 2.0 * f);
        float a = hash21(i);
        float b = hash21(i + float2(1.0, 0.0));
        float c = hash21(i + float2(0.0, 1.0));
        float d = hash21(i + float2(1.0, 1.0));
        return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
    }

    float fbmNebula(float2 p) {
        float v = 0.0;
        float a = 0.52;
        for (int i = 0; i < 4; i++) {
            v += a * noise2d(p);
            p = float2(p.x * 1.62 - p.y * 1.18, p.x * 1.18 + p.y * 1.62) + float2(1.7, 3.1);
            a *= 0.50;
        }
        return v;
    }

    float ridgedLightning(float2 p, float t) {
        float acc = 0.0;
        float weight = 1.0;
        float amp = 0.56;
        for (int i = 0; i < 4; i++) {
            float n = noise2d(p + float2(t * 0.14, -t * 0.11));
            float ridge = 1.0 - abs(n * 2.0 - 1.0);
            ridge = ridge * ridge * weight;
            weight = clamp(ridge * 1.85, 0.0, 1.0);
            acc += ridge * amp;
            p = float2(p.x * 1.78 + p.y * 1.32, -p.x * 1.32 + p.y * 1.78) + float2(2.3, -1.9);
            amp *= 0.52;
        }
        return acc;
    }

    half4 main(float2 fragCoord) {
        float2 res = max(iResolution, float2(1.0));
        float2 uv = fragCoord / res;
        float aspect = res.x / res.y;

        // Центр излучения энергии — область обложки текущего трека (0.50, 0.23)
        float2 coverOrigin = float2(0.50, 0.23);
        float2 p = float2((uv.x - coverOrigin.x) * aspect, uv.y - coverOrigin.y);
        float dist = length(p);
        float angle = atan(p.y, p.x);

        float t = iTime * 0.36;

        // Медленное расходящееся от обложки энергетическое искажение координат
        float2 radialDir = p / max(dist, 0.001);
        float2 q = p * 2.35 - radialDir * (t * 0.34) + iFlow * 0.25;
        float warp1 = fbmNebula(q + float2(t * 0.16, -t * 0.12));
        float warp2 = fbmNebula(q * 1.35 + float2(-t * 0.14, t * 0.18) + warp1 * 1.15);

        // 1. Мягкие космические туманности и облака света в оттенках обложки
        float cloudMask = smoothstep(0.24, 0.86, warp2);
        float3 nebulaCol = mix(c3 * 0.45, c2, clamp(warp1 * 1.25, 0.0, 1.0));
        nebulaCol = mix(nebulaCol, c1, clamp(warp2 * 1.15, 0.0, 1.0));

        // Ореол излучения вокруг обложки трека
        float coverHalo = exp(-dist * (2.15 - iEnergy * 0.35));
        float3 baseSpace = float3(0.008, 0.010, 0.022);
        float3 color = baseSpace + nebulaCol * (cloudMask * 0.52 + coverHalo * 0.46);

        // 2. Разветвлённые энергетические молнии и прожилки (две пересекающиеся фрактальные сети)
        float2 lCoord1 = p * 3.15 + float2(warp1 * 0.95, warp2 * 0.95) - radialDir * (t * 0.45);
        float2 lCoord2 = float2(p.x * 2.75 - p.y * 1.45, p.x * 1.45 + p.y * 2.75) + float2(-warp2 * 0.85, warp1 * 0.80);

        float r1 = ridgedLightning(lCoord1, t);
        float r2 = ridgedLightning(lCoord2, -t * 0.85);

        // Неодинаковая яркость вдоль ветвей и бегущие от обложки импульсы
        float pulseWave = 0.55 + 0.45 * sin(dist * 9.5 - iTime * 1.55 + warp1 * 4.2 + angle * 2.0);
        float pulseBoost = pow(clamp(pulseWave, 0.0, 1.0), 2.4) * (0.75 + iEnergy * 0.45);

        float mainVeins = pow(clamp(r1, 0.0, 1.0), 5.2);
        float fineBranches = pow(clamp(r2, 0.0, 1.0), 6.4);
        float intersections = pow(clamp(r1 * r2 * 1.35, 0.0, 1.0), 4.2);

        // Мягкое свечение вокруг линий + яркое ядро разрядов
        float veinGlow = pow(clamp(r1, 0.0, 1.0), 2.4) * 0.34 + pow(clamp(r2, 0.0, 1.0), 2.8) * 0.24;
        float3 filamentCol = mix(c1, c2, clamp(warp1, 0.0, 1.0));

        color += filamentCol * veinGlow * (0.75 + coverHalo * 0.45);
        color += mix(c1, cCore, 0.55) * mainVeins * (0.85 + pulseBoost * 0.85);
        color += mix(c2, cCore, 0.45) * fineBranches * (0.62 + pulseBoost * 0.65);
        color += cCore * intersections * (1.15 + pulseBoost * 0.90);

        // 3. Небольшие светящиеся микрочастицы в узлах энергетической сети
        float2 sparkGrid = p * 18.0 + float2(warp1 * 2.2, -t * 0.45);
        float sparkNoise = hash21(floor(sparkGrid));
        float2 sparkCell = fract(sparkGrid) - 0.5;
        float sparkDist = length(sparkCell);
        float sparkPoint = smoothstep(0.18, 0.02, sparkDist) * step(0.965, sparkNoise);
        float sparkTwinkle = 0.4 + 0.6 * sin(iTime * 1.8 + sparkNoise * 40.0);
        color += mix(c1, cCore, 0.7) * sparkPoint * sparkTwinkle * 0.85;

        // 4. Постоянный вертикальный градиент затемнения нижней части экрана (независимо от яркости обложки):
        // верхняя часть (0.0..0.42) — яркая, центр (0.42..0.64) — умеренный, нижняя треть — глубокий тёмный, самый низ — почти чёрный.
        float topMiddleMask = smoothstep(0.86, 0.24, uv.y);
        float bottomDarkMask = smoothstep(0.95, 0.52, uv.y);
        float verticalEnvelope = clamp(topMiddleMask * 0.68 + bottomDarkMask * 0.32, 0.0, 1.0) * bottomDarkMask;

        color *= verticalEnvelope * iIntensity;

        return half4(clamp(color, 0.0, 1.0), 1.0);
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
 * Автоматически анализирует обложку текущего трека и подбирает основные и близкие цвета:
 * - извлекает доминирующие оттенки обложки без добавления случайных цветов, отсутствующих в обложке;
 * - для монохромных/однотонных обложек (например, чисто оранжевой, синей, красной или фиолетовой)
 *   строит близкие оттенки для глубины;
 * - для тёмных обложек возвращает сдержанные холодные оттенки с небольшими световыми акцентами;
 * - при ошибке или отсутствии обложки использует спокойную резервную палитру.
 */
private fun extractAmbientPalette(coverArt: Bitmap?, modeLabel: String): AmbientPalette {
    val fallback = when {
        modeLabel.contains("лайк", ignoreCase = true) || modeLabel.contains("Избранное", ignoreCase = true) ->
            AmbientPalette(
                primary = Color(0xFFD82B62),
                secondary = Color(0xFF9C1F6E),
                tertiary = Color(0xFF5D195E),
                coreHighlight = Color(0xFFFFC2D8),
                brightnessScale = 0.84f,
            )
        else -> FallbackCosmicPalette
    }

    if (coverArt == null || coverArt.isRecycled) return fallback

    return runCatching {
        val sampleSize = 24
        val small = Bitmap.createScaledBitmap(coverArt, sampleSize, sampleSize, true)
        try {
            val hsv = FloatArray(3)
            val bucketCount = 12
            val bucketWeight = FloatArray(bucketCount)
            val bucketCosH = FloatArray(bucketCount)
            val bucketSinH = FloatArray(bucketCount)
            val bucketSatSum = FloatArray(bucketCount)
            val bucketValSum = FloatArray(bucketCount)

            var totalPixels = 0
            var totalValSum = 0f
            var brightPixelCount = 0
            var totalChromaticWeight = 0f
            var faintCosH = 0f
            var faintSinH = 0f
            var faintWeight = 0f

            for (y in 0 until small.height) {
                val ny = (y / (small.height - 1f).coerceAtLeast(1f)) - 0.5f
                for (x in 0 until small.width) {
                    val nx = (x / (small.width - 1f).coerceAtLeast(1f)) - 0.5f
                    val centerFactor = (1.15f - sqrt(nx * nx + ny * ny)).coerceIn(0.55f, 1.15f)

                    val pixel = small.getPixel(x, y)
                    if (AndroidColor.alpha(pixel) < 40) continue
                    AndroidColor.colorToHSV(pixel, hsv)

                    val h = hsv[0]
                    val s = hsv[1]
                    val v = hsv[2]
                    val hRad = (h * (PI / 180.0)).toFloat()

                    totalPixels++
                    totalValSum += v
                    if (v > 0.34f) brightPixelCount++

                    if (s > 0.05f && v > 0.08f) {
                        val fw = s * v
                        faintCosH += cos(hRad) * fw
                        faintSinH += sin(hRad) * fw
                        faintWeight += fw
                    }

                    // Учитываем только реально присутствующие в обложке хроматические пиксели
                    if (v > 0.14f && s > 0.14f) {
                        val weight = s.pow(1.15f) * v * centerFactor
                        val b = ((h / 30f).toInt()).coerceIn(0, bucketCount - 1)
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
            val isDarkOrMutedCover =
                (avgVal < 0.23f && brightRatio < 0.12f) || totalChromaticWeight < (totalPixels * 0.022f)

            // Тёмная или почти монохромная обложка — сдержанные холодные оттенки с небольшими световыми акцентами
            if (isDarkOrMutedCover) {
                val baseCoolHue = if (faintWeight > 0.25f) {
                    val rawH = (atan2(faintSinH, faintCosH) * (180.0 / PI)).toFloat()
                    ((rawH % 360f) + 360f) % 360f
                } else {
                    216f // сдержанный холодный сапфирово-стальной тон
                }
                return@runCatching AmbientPalette(
                    primary = hsvToComposeColor(baseCoolHue, 0.44f, 0.56f),
                    secondary = hsvToComposeColor(baseCoolHue + 16f, 0.48f, 0.42f),
                    tertiary = hsvToComposeColor(baseCoolHue - 16f, 0.38f, 0.32f),
                    coreHighlight = hsvToComposeColor(baseCoolHue, 0.22f, 0.84f),
                    brightnessScale = 0.62f,
                )
            }

            // Находим кластеры доминирующих оттенков обложки
            val smoothedWeight = FloatArray(bucketCount) { i ->
                val prev = (i - 1 + bucketCount) % bucketCount
                val next = (i + 1) % bucketCount
                bucketWeight[i] + 0.28f * (bucketWeight[prev] + bucketWeight[next])
            }

            val rankedBuckets = (0 until bucketCount)
                .filter { bucketWeight[it] > 0.001f }
                .sortedByDescending { smoothedWeight[it] }

            if (rankedBuckets.isEmpty()) return@runCatching fallback

            fun extractBucketHsv(b: Int): FloatArray {
                val w = bucketWeight[b].coerceAtLeast(1e-4f)
                val rawHue = (atan2(bucketSinH[b], bucketCosH[b]) * (180.0 / PI)).toFloat()
                val hue = ((rawHue % 360f) + 360f) % 360f
                val sat = (bucketSatSum[b] / w).coerceIn(0.58f, 0.96f)
                val value = (bucketValSum[b] / w).coerceIn(0.68f, 0.98f)
                return floatArrayOf(hue, sat, value)
            }

            val domBucket = rankedBuckets.first()
            val hsv1 = extractBucketHsv(domBucket)
            val h1 = hsv1[0]
            val s1 = hsv1[1]
            val v1 = hsv1[2]

            // Ищем второй оттенок обложки ТОЛЬКО если он реально заметно представлен в обложке (>= 13% веса)
            val secondBucket = rankedBuckets.drop(1).firstOrNull { b ->
                val candHsv = extractBucketHsv(b)
                val hueDist = circularHueDistanceDeg(h1, candHsv[0])
                hueDist >= 24f && (bucketWeight[b] / totalChromaticWeight) >= 0.13f
            }

            val hsv2 = if (secondBucket != null) {
                extractBucketHsv(secondBucket)
            } else {
                // Если обложка в одной гамме — берём близкий оттенок того же цвета для глубины, без случайных цветов
                floatArrayOf(
                    (h1 + 16f) % 360f,
                    (s1 * 1.04f).coerceIn(0.56f, 0.98f),
                    (v1 * 0.85f).coerceIn(0.52f, 0.90f),
                )
            }

            // Ищем третий оттенок обложки ТОЛЬКО если он реально есть в обложке (>= 8% веса), иначе глубокий близкий тон
            val thirdBucket = rankedBuckets.drop(1).firstOrNull { b ->
                if (b == secondBucket) return@firstOrNull false
                val candHsv = extractBucketHsv(b)
                val dist1 = circularHueDistanceDeg(h1, candHsv[0])
                val dist2 = circularHueDistanceDeg(hsv2[0], candHsv[0])
                dist1 >= 20f && dist2 >= 20f && (bucketWeight[b] / totalChromaticWeight) >= 0.08f
            }

            val hsv3 = if (thirdBucket != null) {
                extractBucketHsv(thirdBucket).also {
                    it[2] = (it[2] * 0.78f).coerceIn(0.42f, 0.82f)
                }
            } else {
                floatArrayOf(
                    (h1 - 18f + 360f) % 360f,
                    (s1 * 0.94f).coerceIn(0.50f, 0.94f),
                    (v1 * 0.68f).coerceIn(0.40f, 0.78f),
                )
            }

            val brightnessScale = when {
                avgVal < 0.30f -> 0.76f
                avgVal > 0.76f -> 0.88f // не даём очень светлой обложке пересвечивать фон
                else -> 0.94f
            }

            AmbientPalette(
                primary = hsvToComposeColor(h1, s1, v1),
                secondary = hsvToComposeColor(hsv2[0], hsv2[1], hsv2[2]),
                tertiary = hsvToComposeColor(hsv3[0], hsv3[1], hsv3[2]),
                coreHighlight = hsvToComposeColor(h1, (s1 * 0.38f).coerceIn(0.16f, 0.45f), 1.0f),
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
 * Предварительно сгенерированная структура разветвлённой энергетической молнии (без аллокаций в кадре).
 */
private class PrecomputedLightningBranch(
    val baseAngleRad: Float,
    val maxReachNorm: Float,
    val colorSlot: Int,
    val phaseOffset: Float,
    val trunkRelX: FloatArray,
    val trunkRelY: FloatArray,
    val fork1StartIdx: Int,
    val fork1RelX: FloatArray,
    val fork1RelY: FloatArray,
    val fork2StartIdx: Int,
    val fork2RelX: FloatArray,
    val fork2RelY: FloatArray,
    val trunkPath: Path = Path(),
    val fork1Path: Path = Path(),
    val fork2Path: Path = Path(),
    val surgePath: Path = Path(),
)

private class PrecomputedCosmicParticle(
    val angleRad: Float,
    val baseRadiusNorm: Float,
    val speed: Float,
    val phase: Float,
    val sizeDp: Float,
    val colorSlot: Int,
)

private fun buildPrecomputedLightningNetwork(): List<PrecomputedLightningBranch> {
    // 8 главных разветвлённых энергетических потоков, расходящихся от обложки трека (0.50, 0.23)
    // преимущественно в верхнюю и центральную части экрана
    val anglesDeg = floatArrayOf(-152f, -124f, -62f, -26f, 14f, 44f, 138f, 168f)
    val reaches = floatArrayOf(0.56f, 0.52f, 0.50f, 0.58f, 0.54f, 0.48f, 0.48f, 0.55f)

    fun pseudoRand(seed: Int): Float {
        val x = sin(seed * 12.9898f + 78.233f) * 43758.5453f
        return x - kotlin.math.floor(x)
    }

    return anglesDeg.indices.map { idx ->
        val angleRad = (anglesDeg[idx] * (PI / 180.0)).toFloat()
        val reach = reaches[idx]
        val dirX = cos(angleRad)
        val dirY = sin(angleRad)
        val perpX = -dirY
        val perpY = dirX

        val trunkPoints = 13
        val trunkX = FloatArray(trunkPoints)
        val trunkY = FloatArray(trunkPoints)
        var lateral = 0f
        for (i in 0 until trunkPoints) {
            val f = i.toFloat() / (trunkPoints - 1).toFloat()
            if (i > 0 && i < trunkPoints - 1) {
                val jitter = (pseudoRand(idx * 101 + i * 17) - 0.5f) * 0.11f
                lateral = (lateral * 0.68f + jitter).coerceIn(-0.14f, 0.14f)
            } else if (i == 0) {
                lateral = 0f
            }
            val dist = f * reach
            trunkX[i] = dirX * dist + perpX * lateral
            trunkY[i] = dirY * dist + perpY * lateral
        }

        // Первое боковое ответвление
        val f1Start = 4 + (idx % 2)
        val f1Angle = angleRad + (if (idx % 2 == 0) 0.46f else -0.44f)
        val f1DirX = cos(f1Angle)
        val f1DirY = sin(f1Angle)
        val f1PerpX = -f1DirY
        val f1PerpY = f1DirX
        val f1Points = 7
        val f1X = FloatArray(f1Points)
        val f1Y = FloatArray(f1Points)
        var f1Lat = 0f
        for (i in 0 until f1Points) {
            val f = i.toFloat() / (f1Points - 1).toFloat()
            if (i > 0) {
                f1Lat += (pseudoRand(idx * 211 + i * 29) - 0.5f) * 0.045f
            }
            val d = f * (reach * 0.42f)
            f1X[i] = trunkX[f1Start] + f1DirX * d + f1PerpX * f1Lat
            f1Y[i] = trunkY[f1Start] + f1DirY * d + f1PerpY * f1Lat
        }

        // Второе тонкое боковое ответвление
        val f2Start = 7 + (idx % 3)
        val f2Angle = angleRad + (if (idx % 2 == 0) -0.52f else 0.50f)
        val f2DirX = cos(f2Angle)
        val f2DirY = sin(f2Angle)
        val f2PerpX = -f2DirY
        val f2PerpY = f2DirX
        val f2Points = 6
        val f2X = FloatArray(f2Points)
        val f2Y = FloatArray(f2Points)
        var f2Lat = 0f
        for (i in 0 until f2Points) {
            val f = i.toFloat() / (f2Points - 1).toFloat()
            if (i > 0) {
                f2Lat += (pseudoRand(idx * 307 + i * 41) - 0.5f) * 0.038f
            }
            val d = f * (reach * 0.32f)
            f2X[i] = trunkX[f2Start] + f2DirX * d + f2PerpX * f2Lat
            f2Y[i] = trunkY[f2Start] + f2DirY * d + f2PerpY * f2Lat
        }

        PrecomputedLightningBranch(
            baseAngleRad = angleRad,
            maxReachNorm = reach,
            colorSlot = idx % 3,
            phaseOffset = idx * 1.15f,
            trunkRelX = trunkX,
            trunkRelY = trunkY,
            fork1StartIdx = f1Start,
            fork1RelX = f1X,
            fork1RelY = f1Y,
            fork2StartIdx = f2Start,
            fork2RelX = f2X,
            fork2RelY = f2Y,
        )
    }
}

private fun buildPrecomputedCosmicParticles(): List<PrecomputedCosmicParticle> {
    val count = 28
    return (0 until count).map { i ->
        val goldenAngle = i * 2.399963f
        val radiusNorm = 0.08f + ((i * 37) % 100) / 100f * 0.46f
        PrecomputedCosmicParticle(
            angleRad = goldenAngle,
            baseRadiusNorm = radiusNorm,
            speed = 0.025f + (i % 5) * 0.008f,
            phase = i * 0.91f,
            sizeDp = 1.2f + (i % 3) * 0.65f,
            colorSlot = i % 3,
        )
    }
}

/**
 * Отрисовка разветвлённой сети энергетических молний, микрочастиц и вспышек,
 * распространяющихся по экрану от обложки текущего трека, поверх космических туманностей.
 */
private fun DrawScope.drawBranchedLightningAndParticles(
    branches: List<PrecomputedLightningBranch>,
    particles: List<PrecomputedCosmicParticle>,
    c1: Color,
    c2: Color,
    c3: Color,
    coreHighlight: Color,
    timeSec: Float,
    intensity: Float,
    smoothEnergy: Float,
    includeNebulaFallback: Boolean,
) {
    val w = size.width
    val h = size.height
    val scaleSpan = min(w, h) * 1.12f
    // Центр излучения энергии — обложка текущего трека
    val originX = w * 0.50f
    val originY = h * 0.23f

    if (includeNebulaFallback) {
        drawRect(Color(0xFF020308))
        val drift1 = Offset(
            originX + w * 0.14f * cos(timeSec * 0.25f),
            originY + h * 0.05f * sin(timeSec * 0.22f),
        )
        val drift2 = Offset(
            originX - w * 0.18f * sin(timeSec * 0.20f + 1.1f),
            originY + h * 0.12f * cos(timeSec * 0.18f + 0.7f),
        )
        val drift3 = Offset(
            originX + w * 0.20f * sin(timeSec * 0.17f + 2.4f),
            originY - h * 0.04f * cos(timeSec * 0.21f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to c1.copy(alpha = (0.48f * intensity).coerceIn(0f, 1f)),
                0.48f to c2.copy(alpha = (0.22f * intensity).coerceIn(0f, 1f)),
                1.0f to Color.Transparent,
                center = drift1,
                radius = w * 0.72f,
            ),
            radius = w * 0.72f,
            center = drift1,
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to c2.copy(alpha = (0.42f * intensity).coerceIn(0f, 1f)),
                0.52f to c3.copy(alpha = (0.18f * intensity).coerceIn(0f, 1f)),
                1.0f to Color.Transparent,
                center = drift2,
                radius = w * 0.65f,
            ),
            radius = w * 0.65f,
            center = drift2,
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to c3.copy(alpha = (0.36f * intensity).coerceIn(0f, 1f)),
                0.55f to Color.Transparent,
                center = drift3,
                radius = w * 0.58f,
            ),
            radius = w * 0.58f,
            center = drift3,
            blendMode = BlendMode.Screen,
        )
    }

    // Мягкий энергетический ореол непосредственно вокруг обложки трека
    val haloRadius = w * (0.44f + smoothEnergy * 0.06f)
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to c1.copy(alpha = (0.30f * intensity).coerceIn(0f, 1f)),
            0.45f to c2.copy(alpha = (0.14f * intensity).coerceIn(0f, 1f)),
            1.0f to Color.Transparent,
            center = Offset(originX, originY),
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = Offset(originX, originY),
        blendMode = BlendMode.Screen,
    )

    // Отрисовка разветвлённых молний и энергетических прожилок
    for (bIdx in branches.indices) {
        val branch = branches[bIdx]
        val branchColor = when (branch.colorSlot) {
            0 -> c1
            1 -> c2
            else -> c3
        }

        // Медленное плавное изменение интенсивности ветви (без резкого мигания)
        val slowBreath = 0.58f + 0.42f * sin(timeSec * 0.62f + branch.phaseOffset)
        val branchAlpha = (intensity * (0.42f + 0.40f * slowBreath + smoothEnergy * 0.18f)).coerceIn(0.15f, 0.95f)

        val dirX = cos(branch.baseAngleRad)
        val dirY = sin(branch.baseAngleRad)
        val perpX = -dirY
        val perpY = dirX

        // Собираем главный ствол молнии с медленным органическим волновым смещением
        branch.trunkPath.reset()
        val nTrunk = branch.trunkRelX.size
        var surgeNodeX = originX
        var surgeNodeY = originY
        val pulseNormalized = ((timeSec * 0.28f + branch.phaseOffset * 0.35f) % 1.0f + 1.0f) % 1.0f
        val surgeCenterIdx = (1 + (pulseNormalized * (nTrunk - 3)).toInt()).coerceIn(1, nTrunk - 2)

        branch.surgePath.reset()

        for (i in 0 until nTrunk) {
            val f = i.toFloat() / (nTrunk - 1).toFloat()
            val sway = sin(timeSec * 0.85f + branch.phaseOffset + i * 0.65f) * (0.014f * f)
            val px = originX + (branch.trunkRelX[i] + perpX * sway) * scaleSpan
            val py = originY + (branch.trunkRelY[i] + perpY * sway) * scaleSpan
            if (i == 0) {
                branch.trunkPath.moveTo(px, py)
            } else {
                branch.trunkPath.lineTo(px, py)
            }
            if (i == surgeCenterIdx - 1) {
                branch.surgePath.moveTo(px, py)
            } else if (i == surgeCenterIdx || i == surgeCenterIdx + 1) {
                branch.surgePath.lineTo(px, py)
                if (i == surgeCenterIdx) {
                    surgeNodeX = px
                    surgeNodeY = py
                }
            }
        }

        // Собираем первое ответвление
        branch.fork1Path.reset()
        val anchor1Sway = sin(timeSec * 0.85f + branch.phaseOffset + branch.fork1StartIdx * 0.65f) *
            (0.014f * (branch.fork1StartIdx.toFloat() / (nTrunk - 1).toFloat()))
        for (i in branch.fork1RelX.indices) {
            val f = i.toFloat() / (branch.fork1RelX.size - 1).toFloat()
            val forkSway = anchor1Sway + cos(timeSec * 1.05f + branch.phaseOffset + i * 0.8f) * (0.010f * f)
            val px = originX + (branch.fork1RelX[i] + perpX * forkSway) * scaleSpan
            val py = originY + (branch.fork1RelY[i] + perpY * forkSway) * scaleSpan
            if (i == 0) branch.fork1Path.moveTo(px, py) else branch.fork1Path.lineTo(px, py)
        }

        // Собираем второе тонкое ответвление
        branch.fork2Path.reset()
        val anchor2Sway = sin(timeSec * 0.85f + branch.phaseOffset + branch.fork2StartIdx * 0.65f) *
            (0.014f * (branch.fork2StartIdx.toFloat() / (nTrunk - 1).toFloat()))
        for (i in branch.fork2RelX.indices) {
            val f = i.toFloat() / (branch.fork2RelX.size - 1).toFloat()
            val forkSway = anchor2Sway + sin(timeSec * 1.15f + branch.phaseOffset + i * 0.9f) * (0.009f * f)
            val px = originX + (branch.fork2RelX[i] + perpX * forkSway) * scaleSpan
            val py = originY + (branch.fork2RelY[i] + perpY * forkSway) * scaleSpan
            if (i == 0) branch.fork2Path.moveTo(px, py) else branch.fork2Path.lineTo(px, py)
        }

        // 1) Мягкое широкое свечение вокруг линий молнии
        drawPath(
            path = branch.trunkPath,
            color = branchColor.copy(alpha = (branchAlpha * 0.20f).coerceIn(0f, 1f)),
            style = Stroke(width = 8.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )
        drawPath(
            path = branch.fork1Path,
            color = branchColor.copy(alpha = (branchAlpha * 0.15f).coerceIn(0f, 1f)),
            style = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )

        // 2) Основное тело энергетической прожилки и боковых ветвей
        drawPath(
            path = branch.trunkPath,
            color = branchColor.copy(alpha = (branchAlpha * 0.52f).coerceIn(0f, 1f)),
            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )
        drawPath(
            path = branch.fork1Path,
            color = branchColor.copy(alpha = (branchAlpha * 0.42f).coerceIn(0f, 1f)),
            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )
        drawPath(
            path = branch.fork2Path,
            color = branchColor.copy(alpha = (branchAlpha * 0.34f).coerceIn(0f, 1f)),
            style = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )

        // 3) Тонкая яркая сердцевина молнии
        drawPath(
            path = branch.trunkPath,
            color = coreHighlight.copy(alpha = (branchAlpha * 0.46f).coerceIn(0f, 1f)),
            style = Stroke(width = 0.85.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )

        // 4) Отдельный участок с плавной короткой вспышкой (бегущий энергетический импульс)
        val surgeEnvelope = sin(pulseNormalized * PI.toFloat()).coerceIn(0f, 1f)
        val surgeAlpha = (branchAlpha * surgeEnvelope * 0.82f).coerceIn(0f, 1f)
        if (surgeAlpha > 0.05f) {
            drawPath(
                path = branch.surgePath,
                color = coreHighlight.copy(alpha = surgeAlpha),
                style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.Screen,
            )
            // Светящийся узел пересечения на пике импульса
            drawCircle(
                color = branchColor.copy(alpha = surgeAlpha * 0.55f),
                radius = 5.5.dp.toPx(),
                center = Offset(surgeNodeX, surgeNodeY),
                blendMode = BlendMode.Screen,
            )
            drawCircle(
                color = coreHighlight.copy(alpha = surgeAlpha * 0.90f),
                radius = 1.8.dp.toPx(),
                center = Offset(surgeNodeX, surgeNodeY),
                blendMode = BlendMode.Screen,
            )
        }
    }

    // Небольшие светящиеся частицы, медленно расходящиеся в пространстве от обложки
    for (pIdx in particles.indices) {
        val pt = particles[pIdx]
        val radialCycle = ((pt.baseRadiusNorm + timeSec * pt.speed) % 0.56f) + 0.06f
        val angle = pt.angleRad + sin(timeSec * 0.32f + pt.phase) * 0.14f
        val px = originX + cos(angle) * (scaleSpan * radialCycle)
        val py = originY + sin(angle) * (scaleSpan * radialCycle * 0.88f)
        if (py > h * 0.72f) continue // частицы плавно растворяются выше нижней тёмной зоны

        val distFade = sin(((radialCycle - 0.06f) / 0.56f).coerceIn(0f, 1f) * PI.toFloat())
        val twinkle = 0.50f + 0.50f * sin(timeSec * 1.45f + pt.phase)
        val pAlpha = (intensity * distFade * twinkle * 0.72f).coerceIn(0f, 0.85f)
        if (pAlpha <= 0.04f) continue

        val pColor = when (pt.colorSlot) {
            0 -> c1
            1 -> c2
            else -> c3
        }
        val rPx = pt.sizeDp.dp.toPx()

        drawCircle(
            color = pColor.copy(alpha = pAlpha * 0.48f),
            radius = rPx * 2.5f,
            center = Offset(px, py),
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            color = coreHighlight.copy(alpha = pAlpha),
            radius = rPx * 0.75f,
            center = Offset(px, py),
            blendMode = BlendMode.Screen,
        )
    }
}

@Composable
private fun LiveMeshGradientBackground(
    palette: AmbientPalette,
    isPlaying: Boolean,
    musicEnergy: Float,
    modifier: Modifier = Modifier,
) {
    // Плавный переход к новой палитре при смене композиции без резких скачков
    val c1 by animateColorAsState(palette.primary, tween(1400), label = "cosmic_c1")
    val c2 by animateColorAsState(palette.secondary, tween(1400), label = "cosmic_c2")
    val c3 by animateColorAsState(palette.tertiary, tween(1400), label = "cosmic_c3")
    val coreHighlight by animateColorAsState(palette.coreHighlight, tween(1400), label = "cosmic_core")
    val brightnessScale by animateFloatAsState(palette.brightnessScale, tween(1400), label = "cosmic_bright")

    // При остановке плеера снижаем яркость и интенсивность анимации
    val playIntensity by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.56f,
        animationSpec = tween(900),
        label = "cosmic_intensity",
    )
    val effectiveIntensity = (playIntensity * brightnessScale).coerceIn(0.32f, 1.0f)

    // Отслеживаем сворачивание приложения для остановки анимационного цикла в фоне (экономия батареи)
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

    var timeSec by remember { mutableFloatStateOf(0f) }
    var smoothEnergy by remember { mutableFloatStateOf(0f) }
    var driftAngle by remember { mutableFloatStateOf(0f) }
    var flowX by remember { mutableFloatStateOf(0f) }
    var flowY by remember { mutableFloatStateOf(0f) }

    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestEnergy by rememberUpdatedState(if (isPlaying) musicEnergy.coerceIn(0f, 1f) else 0f)

    LaunchedEffect(isAppVisible) {
        if (!isAppVisible) return@LaunchedEffect
        var lastNanos = 0L
        while (isAppVisible) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)

                    val k = if (latestEnergy > smoothEnergy) 3.6f else 1.5f
                    smoothEnergy += (latestEnergy - smoothEnergy) * (dt * k).coerceAtMost(1f)

                    // Спокойное медленное движение потоков, снижающееся при паузе
                    val flowSpeed = if (latestIsPlaying) (0.38f + smoothEnergy * 0.72f) else 0.11f
                    timeSec += dt * flowSpeed
                    driftAngle += dt * (0.12f + smoothEnergy * 0.35f)
                    flowX += cos(driftAngle) * dt * (0.10f + smoothEnergy * 0.28f)
                    flowY += sin(driftAngle) * dt * (0.10f + smoothEnergy * 0.28f)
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

    val precomputedBranches = remember { buildPrecomputedLightningNetwork() }
    val precomputedParticles = remember { buildPrecomputedCosmicParticles() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 4f || h <= 4f) return@Canvas

        val hasGpuShader = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslShader != null
        if (hasGpuShader && agslShader != null) {
            agslShader.setFloatUniform("iResolution", w, h)
            agslShader.setFloatUniform("iTime", timeSec)
            agslShader.setFloatUniform("iIntensity", effectiveIntensity)
            agslShader.setFloatUniform("iEnergy", smoothEnergy)
            agslShader.setFloatUniform("iFlow", flowX, flowY)
            agslShader.setFloatUniform("c1", c1.red, c1.green, c1.blue)
            agslShader.setFloatUniform("c2", c2.red, c2.green, c2.blue)
            agslShader.setFloatUniform("c3", c3.red, c3.green, c3.blue)
            agslShader.setFloatUniform("cCore", coreHighlight.red, coreHighlight.green, coreHighlight.blue)
            drawRect(brush = ShaderBrush(agslShader))
        }

        // Разветвлённые ветви энергетических молний, прожилки и частицы, расходящиеся от обложки
        drawBranchedLightningAndParticles(
            branches = precomputedBranches,
            particles = precomputedParticles,
            c1 = c1,
            c2 = c2,
            c3 = c3,
            coreHighlight = coreHighlight,
            timeSec = timeSec,
            intensity = effectiveIntensity,
            smoothEnergy = smoothEnergy,
            includeNebulaFallback = !hasGpuShader,
        )

        // Постоянный вертикальный градиент глубокого затемнения нижней части экрана
        // (независимый от яркости обложки: верх яркий, центр умеренный, нижняя треть глубокая тёмная, самый низ почти чёрный)
        drawRect(
            brush = Brush.verticalGradient(
                0.00f to Color.Black.copy(alpha = 0.06f),
                0.38f to Color.Black.copy(alpha = 0.14f),
                0.56f to Color.Black.copy(alpha = 0.50f),
                0.70f to Color.Black.copy(alpha = 0.84f),
                0.85f to Color.Black.copy(alpha = 0.96f),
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
            musicEnergy = musicEnergy,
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