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
 * AGSL GPU-шейдер трёхмерной космической плазменной среды (Android 13+):
 * - рендерит 3 параллакс-слоя глубины Z (глубокая туманность, средний слой плазмы, ближний ореол);
 * - использует непрерывный 3D-шум noise3d(float3(x, y, z)) для плавного изменения формы энергетических облаков и глубинных 3D-прожилок во времени;
 * - ослабляет яркость в зоне текста названия трека, кнопок управления и нижней части экрана.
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

    float hash31(float3 p) {
        p = fract(p * float3(127.1, 311.7, 74.7));
        p += dot(p, p.yzx + 34.53);
        return fract((p.x + p.y) * p.z);
    }

    float noise3d(float3 p) {
        float3 i = floor(p);
        float3 f = fract(p);
        float3 u = f * f * (3.0 - 2.0 * f);

        float n000 = hash31(i + float3(0.0, 0.0, 0.0));
        float n100 = hash31(i + float3(1.0, 0.0, 0.0));
        float n010 = hash31(i + float3(0.0, 1.0, 0.0));
        float n110 = hash31(i + float3(1.0, 1.0, 0.0));
        float n001 = hash31(i + float3(0.0, 0.0, 1.0));
        float n101 = hash31(i + float3(1.0, 0.0, 1.0));
        float n011 = hash31(i + float3(0.0, 1.0, 1.0));
        float n111 = hash31(i + float3(1.0, 1.0, 1.0));

        float nx00 = mix(n000, n100, u.x);
        float nx10 = mix(n010, n110, u.x);
        float nx01 = mix(n001, n101, u.x);
        float nx11 = mix(n011, n111, u.x);

        float nxy0 = mix(nx00, nx10, u.y);
        float nxy1 = mix(nx01, nx11, u.y);

        return mix(nxy0, nxy1, u.z);
    }

    float fbm3d(float3 p) {
        float v = 0.0;
        float a = 0.54;
        for (int i = 0; i < 3; i++) {
            v += a * noise3d(p);
            p = float3(
                p.x * 1.62 - p.y * 1.15 + 1.3,
                p.x * 1.15 + p.y * 1.62 - 0.9,
                p.z * 1.48 + 2.1
            );
            a *= 0.48;
        }
        return v;
    }

    float ridge3d(float3 p) {
        float acc = 0.0;
        float weight = 1.0;
        float amp = 0.58;
        for (int i = 0; i < 3; i++) {
            float n = noise3d(p);
            float r = 1.0 - abs(n * 2.0 - 1.0);
            r = r * r * weight;
            weight = clamp(r * 1.75, 0.0, 1.0);
            acc += r * amp;
            p = float3(
                p.x * 1.74 + p.y * 1.24 - 1.7,
                -p.x * 1.24 + p.y * 1.74 + 1.1,
                p.z * 1.55 + 0.85
            );
            amp *= 0.50;
        }
        return acc;
    }

    half4 main(float2 fragCoord) {
        float2 res = max(iResolution, float2(1.0));
        float2 uv = fragCoord / res;
        float aspect = res.x / res.y;

        // Центр 3D-излучения — область обложки текущего трека
        float2 coverOrigin = float2(0.50, 0.22);
        float2 p = float2((uv.x - coverOrigin.x) * aspect, uv.y - coverOrigin.y);
        float dist = length(p);

        // Спокойное плавное течение времени в 3D-среде
        float t = iTime * 0.24;

        // Слой 1 (Глубокий Z = 1.25): объёмные космические туманности
        float3 posDeep = float3(p * 1.75 + iFlow * 0.14, t * 0.55 + 1.25);
        float nebDeep = fbm3d(posDeep);
        float3 posMid = float3(p * 2.35 - iFlow * 0.20 + float2(nebDeep * 0.45), t * 0.72 + 0.45);
        float nebMid = fbm3d(posMid);

        float cloudDeepMask = smoothstep(0.26, 0.84, nebDeep);
        float cloudMidMask = smoothstep(0.30, 0.88, nebMid);

        // Многоцветная контрастная палитра туманности (не заливает сцену одним цветом)
        float3 nebulaCol = mix(c3 * 0.42, c2 * 0.82, clamp(nebDeep * 1.2, 0.0, 1.0));
        nebulaCol = mix(nebulaCol, c1 * 0.90, clamp(cloudMidMask * 0.85, 0.0, 1.0));

        float coverHalo = exp(-dist * (2.25 - iEnergy * 0.28));
        float3 baseSpace = float3(0.006, 0.008, 0.018);
        float3 color = baseSpace + nebulaCol * (cloudDeepMask * 0.42 + cloudMidMask * 0.34 + coverHalo * 0.38);

        // Слой 2 и 3: Глубинные 3D-энергетические потоки внутри туманности (плавно меняют форму по оси Z)
        float3 veinPosBack = float3(p * 2.40 + float2(nebDeep * 0.70, nebMid * 0.65), t * 0.68 + 0.95);
        float3 veinPosFront = float3(
            float2(p.x * 2.05 - p.y * 0.95, p.x * 0.95 + p.y * 2.05) + float2(-nebMid * 0.60, nebDeep * 0.60),
            -t * 0.62 + 0.25
        );

        float rBack = ridge3d(veinPosBack);
        float rFront = ridge3d(veinPosFront);

        // Плавная модуляция появления и растворения глубинных потоков в 3D
        float lifeBack = smoothstep(0.36, 0.74, noise3d(float3(p * 1.1, t * 0.42 + 3.7)));
        float lifeFront = smoothstep(0.38, 0.76, noise3d(float3(p * 1.3 + 2.1, -t * 0.38 + 7.1)));

        float deepHalo = pow(clamp(rBack, 0.0, 1.0), 2.8) * lifeBack * 0.26;
        float deepFilament = pow(clamp(rBack, 0.0, 1.0), 6.2) * lifeBack * 0.48;
        float midHalo = pow(clamp(rFront, 0.0, 1.0), 2.5) * lifeFront * 0.30;
        float midFilament = pow(clamp(rFront, 0.0, 1.0), 5.8) * lifeFront * 0.62;
        float intertwineGlow = pow(clamp(rBack * rFront * 1.32, 0.0, 1.0), 4.6) * (lifeBack * lifeFront) * 0.75;

        color += c3 * deepHalo + mix(c2, cCore, 0.32) * deepFilament;
        color += mix(c1, c2, 0.5) * midHalo + mix(c1, cCore, 0.48) * midFilament;
        color += cCore * intertwineGlow;

        // Защита читаемости текста названия трека (uv.y ~ 0.36..0.44) и кнопок управления (uv.y ~ 0.48..0.58)
        float titleBandDist = abs(uv.y - 0.39);
        float titleGuard = 0.62 + 0.38 * smoothstep(0.02, 0.09, titleBandDist);

        // Постоянный вертикальный градиент затемнения нижней части экрана
        float topMidMask = smoothstep(0.84, 0.22, uv.y);
        float bottomDarkMask = smoothstep(0.94, 0.48, uv.y);
        float verticalEnvelope = clamp(topMidMask * 0.68 + bottomDarkMask * 0.32, 0.0, 1.0) * bottomDarkMask;

        color *= verticalEnvelope * titleGuard * iIntensity;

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
 * Очищает слишком тусклые, грязные или болотно-серые оттенки обложки,
 * сохраняя благородную энергетическую чистоту и контрастность цвета.
 */
private fun purifyEnergyHsv(hueDeg: Float, rawSat: Float, rawVal: Float): FloatArray {
    var h = ((hueDeg % 360f) + 360f) % 360f
    // Если оттенок попадает в «грязную» жёлто-зелёно-коричневую зону с низкой яркостью (42°..78°),
    // мягко сдвигаем его к чистому янтарно-золотому (36°..42°) или изумрудно-бирюзовому
    if (h in 44f..76f && rawVal < 0.72f) {
        h = if (h < 60f) 38f else 82f
    }
    val cleanSat = rawSat.coerceIn(0.64f, 0.96f)
    val cleanVal = rawVal.coerceIn(0.74f, 0.98f)
    return floatArrayOf(h, cleanSat, cleanVal)
}

/**
 * Автоматически анализирует обложку текущего трека и строит гармоничную многослойную 3D-палитру:
 * - извлекает доминирующие цвета обложки;
 * - корректирует слишком тусклые и грязные оттенки;
 * - не перекрашивает всю сцену в один плоский цвет, а формирует контрастное сочетание
 *   основного разряда (primary), переплетающегося компаньона (secondary), глубинной туманности (tertiary)
 *   и тонкого emissive-ядра (coreHighlight);
 * - для тёмных обложек возвращает сдержанные холодные оттенки с мягкими световыми акцентами.
 */
private fun extractAmbientPalette(coverArt: Bitmap?, modeLabel: String): AmbientPalette {
    val fallback = when {
        modeLabel.contains("лайк", ignoreCase = true) || modeLabel.contains("Избранное", ignoreCase = true) ->
            AmbientPalette(
                primary = Color(0xFFE02B68),
                secondary = Color(0xFF9E248C),
                tertiary = Color(0xFF4D1A6E),
                coreHighlight = Color(0xFFFFCEE0),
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

                    // Отсекаем грязно-серые и слишком тёмные пиксели при выборе энергетических цветов
                    if (v > 0.16f && s > 0.15f) {
                        val clarityBoost = (s * v).pow(0.65f)
                        val weight = s.pow(1.20f) * v * clarityBoost * centerFactor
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

            if (isDarkOrMutedCover) {
                val baseCoolHue = if (faintWeight > 0.25f) {
                    val rawH = (atan2(faintSinH, faintCosH) * (180.0 / PI)).toFloat()
                    ((rawH % 360f) + 360f) % 360f
                } else {
                    218f
                }
                return@runCatching AmbientPalette(
                    primary = hsvToComposeColor(baseCoolHue, 0.46f, 0.60f),
                    secondary = hsvToComposeColor(baseCoolHue + 22f, 0.50f, 0.46f),
                    tertiary = hsvToComposeColor(baseCoolHue - 24f, 0.42f, 0.34f),
                    coreHighlight = hsvToComposeColor(baseCoolHue, 0.20f, 0.88f),
                    brightnessScale = 0.64f,
                )
            }

            val smoothedWeight = FloatArray(bucketCount) { i ->
                val prev = (i - 1 + bucketCount) % bucketCount
                val next = (i + 1) % bucketCount
                bucketWeight[i] + 0.26f * (bucketWeight[prev] + bucketWeight[next])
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
                return purifyEnergyHsv(rawHue, rawSat, rawVal)
            }

            val domBucket = rankedBuckets.first()
            val hsv1 = extractCleanBucketHsv(domBucket)
            val h1 = hsv1[0]
            val s1 = hsv1[1]
            val v1 = hsv1[2]

            // Ищем второй реальный оттенок обложки (>= 12% веса) или строим гармоничный близкий оттенок (+24°),
            // чтобы сцена имела объём и глубину и не сливалась в один плоский цвет
            val secondBucket = rankedBuckets.drop(1).firstOrNull { b ->
                val candHsv = extractCleanBucketHsv(b)
                val hueDist = circularHueDistanceDeg(h1, candHsv[0])
                hueDist >= 22f && (bucketWeight[b] / totalChromaticWeight) >= 0.12f
            }

            val hsv2 = if (secondBucket != null) {
                extractCleanBucketHsv(secondBucket)
            } else {
                floatArrayOf(
                    (h1 + 24f) % 360f,
                    (s1 * 1.02f).coerceIn(0.62f, 0.96f),
                    (v1 * 0.86f).coerceIn(0.60f, 0.92f),
                )
            }

            // Третий глубокий оттенок для дальнего слоя туманности и глубоких Z-разрядов
            val thirdBucket = rankedBuckets.drop(1).firstOrNull { b ->
                if (b == secondBucket) return@firstOrNull false
                val candHsv = extractCleanBucketHsv(b)
                val dist1 = circularHueDistanceDeg(h1, candHsv[0])
                val dist2 = circularHueDistanceDeg(hsv2[0], candHsv[0])
                dist1 >= 20f && dist2 >= 18f && (bucketWeight[b] / totalChromaticWeight) >= 0.08f
            }

            val hsv3 = if (thirdBucket != null) {
                extractCleanBucketHsv(thirdBucket).also {
                    it[2] = (it[2] * 0.74f).coerceIn(0.42f, 0.78f)
                }
            } else {
                floatArrayOf(
                    (h1 - 26f + 360f) % 360f,
                    (s1 * 0.94f).coerceIn(0.56f, 0.92f),
                    (v1 * 0.64f).coerceIn(0.38f, 0.74f),
                )
            }

            val brightnessScale = when {
                avgVal < 0.30f -> 0.76f
                avgVal > 0.76f -> 0.86f
                else -> 0.92f
            }

            AmbientPalette(
                primary = hsvToComposeColor(h1, s1, v1),
                secondary = hsvToComposeColor(hsv2[0], hsv2[1], hsv2[2]),
                tertiary = hsvToComposeColor(hsv3[0], hsv3[1], hsv3[2]),
                coreHighlight = hsvToComposeColor(h1, (s1 * 0.30f).coerceIn(0.14f, 0.38f), 1.0f),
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
 * Непрерывное гладкое 3D-поле процедурного плазменного шума (без аллокаций, O(1)).
 * Возвращает значение в диапазоне [-1f, +1f], плавно меняющееся по координатам (x, y, z) и времени t.
 */
private fun smoothPlasmaField3D(x: Float, y: Float, z: Float, t: Float): Float {
    val n1 = sin(x * 2.7f + z * 1.9f + t * 0.75f) * cos(y * 2.5f - z * 1.6f - t * 0.62f)
    val n2 = sin(x * 5.1f - y * 4.3f + z * 3.4f - t * 1.05f) * 0.48f
    val n3 = cos(y * 6.4f + z * 4.8f - x * 3.2f + t * 0.88f) * 0.24f
    return (n1 + n2 + n3) * 0.58f
}

/**
 * Процедурное 3D-ответвление (вторичная энергетическая ветвь), которое плавно вырастает из основного
 * 3D-разряда, изгибается в трёхмерном пространстве и постепенно растворяется.
 */
private class Volumetric3dSubBranch(
    val anchorNodeIdx: Int,
    val sideSign: Float,
    val pitchZ: Float,
    val reach3D: Float,
    val appearPhase: Float,
    val disappearPhase: Float,
    val seedOffset: Float,
    val pointCount: Int = 7,
) {
    val scrX = FloatArray(pointCount)
    val scrY = FloatArray(pointCount)
    val path = Path()
}

/**
 * Полноценный трёхмерный энергетический разряд в пространстве (X, Y, Z):
 * - имеет собственный слой глубины baseDepthZ и амплитуду 3D-изгиба по оси Z;
 * - постоянно перемещается в пространстве и меняет форму за счёт 3D-поля плазмы;
 * - переплетается с соседними разрядами по спиральной 3D-траектории (helixPartnerGroup);
 * - плавно появляется из туманности и постепенно растворяется по жизненному циклу.
 */
private class Volumetric3dDischarge(
    val id: Int,
    val baseAngleRad: Float,
    val angularDriftSpan: Float,
    val baseDepthZ: Float,
    val depthSpanZ: Float,
    val reach3D: Float,
    val cycleSpeed: Float,
    val initialPhase: Float,
    val colorSlot: Int,
    val helixGroup: Int,
    val helixPhaseOffset: Float,
    val isExpressivePrimary: Boolean,
    val nodeCount: Int = 17,
) {
    val nodeX = FloatArray(nodeCount)
    val nodeY = FloatArray(nodeCount)
    val nodeZ = FloatArray(nodeCount)
    val scrX = FloatArray(nodeCount)
    val scrY = FloatArray(nodeCount)
    val scrScale = FloatArray(nodeCount)

    var currentMeanZ: Float = baseDepthZ
    var currentLifeAlpha: Float = 0f
    var currentMeanScale: Float = 1f

    val fullSpinePath = Path()
    val activeHeartPath = Path()

    val subBranches: Array<Volumetric3dSubBranch> = arrayOf(
        Volumetric3dSubBranch(
            anchorNodeIdx = 4,
            sideSign = if (id % 2 == 0) 1f else -1f,
            pitchZ = -0.22f,
            reach3D = reach3D * 0.42f,
            appearPhase = 0.08f,
            disappearPhase = 0.72f,
            seedOffset = id * 3.1f + 1.2f,
        ),
        Volumetric3dSubBranch(
            anchorNodeIdx = 8,
            sideSign = if (id % 2 == 0) -1f else 1f,
            pitchZ = 0.24f,
            reach3D = reach3D * 0.36f,
            appearPhase = 0.22f,
            disappearPhase = 0.88f,
            seedOffset = id * 4.7f + 2.9f,
        ),
        Volumetric3dSubBranch(
            anchorNodeIdx = 11,
            sideSign = if (id % 3 == 0) 1f else -1f,
            pitchZ = -0.16f,
            reach3D = reach3D * 0.28f,
            appearPhase = 0.36f,
            disappearPhase = 0.96f,
            seedOffset = id * 5.9f + 4.4f,
        ),
    )
}

/**
 * Объёмное 3D-облако плазмы, медленно дрейфующее вокруг энергетических разрядов в глубине сцены.
 */
private class Volumetric3dNebulaCloud(
    val baseX: Float,
    val baseY: Float,
    val baseZ: Float,
    val radiusNorm: Float,
    val speed: Float,
    val phase: Float,
    val colorSlot: Int,
)

/**
 * Трёхмерная светящаяся микрочастица энергии (X, Y, Z), движущаяся вдоль силовых линий в 3D.
 */
private class Volumetric3dParticle(
    val baseAngleRad: Float,
    val baseRadius3D: Float,
    val baseDepthZ: Float,
    val speed: Float,
    val phase: Float,
    val sizeDp: Float,
    val colorSlot: Int,
)

/**
 * Предварительно аллоцированная 3D-сцена энергетической среды (ноль аллокаций в кадре).
 */
private class Volumetric3dCosmicScene(
    val discharges: List<Volumetric3dDischarge>,
    val clouds: List<Volumetric3dNebulaCloud>,
    val particles: List<Volumetric3dParticle>,
) {
    val sortedIndices = IntArray(discharges.size) { it }
}

private fun buildVolumetric3dCosmicScene(): Volumetric3dCosmicScene {
    // 10 живых 3D-разрядов в 3 слоях глубины Z:
    // Z < 0 — ближе к камере (передний объёмный слой),
    // Z ~ 0..0.4 — средний слой с переплетающимися парами потоков,
    // Z > 0.45 — глубокий слой внутри космической туманности.
    val specs = listOf(
        // Группа 1: Переплетающаяся пара слева-сверху (средний и ближний план)
        Volumetric3dDischarge(
            id = 0, baseAngleRad = -2.58f, angularDriftSpan = 0.38f,
            baseDepthZ = -0.36f, depthSpanZ = 0.42f, reach3D = 0.72f,
            cycleSpeed = 0.068f, initialPhase = 0.05f, colorSlot = 0,
            helixGroup = 1, helixPhaseOffset = 0f, isExpressivePrimary = true,
        ),
        Volumetric3dDischarge(
            id = 1, baseAngleRad = -2.46f, angularDriftSpan = 0.36f,
            baseDepthZ = 0.06f, depthSpanZ = 0.44f, reach3D = 0.68f,
            cycleSpeed = 0.068f, initialPhase = 0.22f, colorSlot = 1,
            helixGroup = 1, helixPhaseOffset = PI.toFloat(), isExpressivePrimary = true,
        ),
        // Группа 2: Переплетающаяся пара справа-сверху
        Volumetric3dDischarge(
            id = 2, baseAngleRad = -0.56f, angularDriftSpan = 0.40f,
            baseDepthZ = -0.42f, depthSpanZ = 0.45f, reach3D = 0.74f,
            cycleSpeed = 0.062f, initialPhase = 0.40f, colorSlot = 0,
            helixGroup = 2, helixPhaseOffset = 0f, isExpressivePrimary = true,
        ),
        Volumetric3dDischarge(
            id = 3, baseAngleRad = -0.44f, angularDriftSpan = 0.38f,
            baseDepthZ = 0.04f, depthSpanZ = 0.42f, reach3D = 0.66f,
            cycleSpeed = 0.062f, initialPhase = 0.58f, colorSlot = 1,
            helixGroup = 2, helixPhaseOffset = PI.toFloat(), isExpressivePrimary = true,
        ),
        // Группа 3: Переплетающиеся потоки в верхней короне над обложкой
        Volumetric3dDischarge(
            id = 4, baseAngleRad = -1.82f, angularDriftSpan = 0.44f,
            baseDepthZ = -0.18f, depthSpanZ = 0.38f, reach3D = 0.62f,
            cycleSpeed = 0.074f, initialPhase = 0.73f, colorSlot = 0,
            helixGroup = 3, helixPhaseOffset = 0.5f, isExpressivePrimary = true,
        ),
        Volumetric3dDischarge(
            id = 5, baseAngleRad = -1.28f, angularDriftSpan = 0.42f,
            baseDepthZ = 0.22f, depthSpanZ = 0.36f, reach3D = 0.60f,
            cycleSpeed = 0.058f, initialPhase = 0.14f, colorSlot = 1,
            helixGroup = 3, helixPhaseOffset = 3.6f, isExpressivePrimary = false,
        ),
        // Боковые объёмные потоки среднего и ближнего плана (левый и правый)
        Volumetric3dDischarge(
            id = 6, baseAngleRad = 2.86f, angularDriftSpan = 0.34f,
            baseDepthZ = -0.28f, depthSpanZ = 0.40f, reach3D = 0.65f,
            cycleSpeed = 0.055f, initialPhase = 0.85f, colorSlot = 1,
            helixGroup = 0, helixPhaseOffset = 1.1f, isExpressivePrimary = true,
        ),
        Volumetric3dDischarge(
            id = 7, baseAngleRad = 0.26f, angularDriftSpan = 0.34f,
            baseDepthZ = -0.22f, depthSpanZ = 0.40f, reach3D = 0.64f,
            cycleSpeed = 0.060f, initialPhase = 0.49f, colorSlot = 0,
            helixGroup = 0, helixPhaseOffset = 2.4f, isExpressivePrimary = true,
        ),
        // Глубокие фоновые 3D-разряды внутри туманности (Z > 0.55)
        Volumetric3dDischarge(
            id = 8, baseAngleRad = -2.18f, angularDriftSpan = 0.48f,
            baseDepthZ = 0.68f, depthSpanZ = 0.35f, reach3D = 0.82f,
            cycleSpeed = 0.046f, initialPhase = 0.31f, colorSlot = 2,
            helixGroup = 0, helixPhaseOffset = 0.8f, isExpressivePrimary = false,
        ),
        Volumetric3dDischarge(
            id = 9, baseAngleRad = -0.92f, angularDriftSpan = 0.48f,
            baseDepthZ = 0.76f, depthSpanZ = 0.35f, reach3D = 0.84f,
            cycleSpeed = 0.044f, initialPhase = 0.67f, colorSlot = 2,
            helixGroup = 0, helixPhaseOffset = 4.2f, isExpressivePrimary = false,
        ),
    )

    val clouds = listOf(
        Volumetric3dNebulaCloud(-0.22f, -0.08f, 0.65f, 0.52f, 0.18f, 0.0f, 0),
        Volumetric3dNebulaCloud(0.24f, -0.06f, 0.45f, 0.48f, 0.21f, 1.7f, 1),
        Volumetric3dNebulaCloud(0.02f, -0.16f, 0.85f, 0.58f, 0.15f, 3.1f, 2),
        Volumetric3dNebulaCloud(-0.28f, 0.14f, 0.25f, 0.42f, 0.23f, 4.4f, 1),
        Volumetric3dNebulaCloud(0.26f, 0.12f, 0.15f, 0.44f, 0.20f, 5.6f, 0),
    )

    val particles = (0 until 30).map { i ->
        val golden = i * 2.399963f
        val r3D = 0.10f + ((i * 37) % 100) / 100f * 0.56f
        val zDepth = -0.55f + ((i * 53) % 100) / 100f * 1.35f
        Volumetric3dParticle(
            baseAngleRad = golden,
            baseRadius3D = r3D,
            baseDepthZ = zDepth,
            speed = 0.022f + (i % 5) * 0.006f,
            phase = i * 0.83f,
            sizeDp = 1.15f + (i % 3) * 0.55f,
            colorSlot = i % 3,
        )
    }

    return Volumetric3dCosmicScene(
        discharges = specs,
        clouds = clouds,
        particles = particles,
    )
}

/**
 * Строит гладкую кривую Безье по контрольным точкам без острых углов и переломов.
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

/**
 * Коэффициент защиты читаемости элементов интерфейса по вертикальной координате экрана yNorm (0..1):
 * - верхняя область и ореол вокруг обложки (0.00..0.32) — полная выразительность;
 * - полоса текста названия трека и артиста (0.34..0.44) — мягкое приглушение ярких ядер;
 * - область кнопок управления и 3D-карусели жанров (0.46..0.76) — умеренный фоновый уровень;
 * - нижняя часть экрана (0.76..1.00) — глубокое затухание в темноту.
 */
private fun computeUiReadabilityAttenuation(yNorm: Float): Float {
    val bottomFade = (1f - ((yNorm - 0.44f) / 0.44f).coerceIn(0f, 1f)).pow(1.45f)
    val titleDist = abs(yNorm - 0.39f)
    val titleGuard = if (titleDist < 0.065f) {
        val t = (titleDist / 0.065f).coerceIn(0f, 1f)
        0.52f + 0.48f * (t * t * (3f - 2f * t))
    } else {
        1f
    }
    return (bottomFade * titleGuard).coerceIn(0f, 1f)
}

/**
 * Отрисовка объёмной 3D-среды энергетических разрядов, переплетающихся потоков плазмы,
 * туманностей и 3D-микрочастиц с перспективной проекцией камеры и сортировкой по глубине Z.
 */
private fun DrawScope.drawVolumetric3dLightningEnvironment(
    scene: Volumetric3dCosmicScene,
    c1: Color,
    c2: Color,
    c3: Color,
    coreHighlight: Color,
    timeSec: Float,
    intensity: Float,
    smoothEnergy: Float,
    includeNebulaFallback: Boolean,
    highPerformanceTier: Boolean,
) {
    val w = size.width
    val h = size.height
    val span = min(w, h) * 0.96f
    // Центр 3D-пространства энергии — позади обложки текущего трека
    val originX = w * 0.50f
    val originY = h * 0.22f
    val cameraFocal = 1.85f
    val cameraOffsetZ = 2.25f

    if (includeNebulaFallback) {
        drawRect(Color(0xFF020308))
    }

    // 1. Объёмные энергетические облака, медленно перемещающиеся вокруг разрядов в 3D-пространстве
    for (cIdx in scene.clouds.indices) {
        val cloud = scene.clouds[cIdx]
        val cx3D = cloud.baseX + 0.14f * cos(timeSec * cloud.speed + cloud.phase)
        val cy3D = cloud.baseY + 0.09f * sin(timeSec * (cloud.speed * 0.85f) + cloud.phase)
        val cz3D = cloud.baseZ + 0.22f * sin(timeSec * (cloud.speed * 0.65f) + cloud.phase * 1.3f)

        val persp = (cameraFocal / (cameraOffsetZ + cz3D).coerceAtLeast(0.65f)).coerceIn(0.45f, 1.45f)
        val sx = originX + cx3D * span * persp
        val sy = originY + cy3D * span * persp
        val sr = (w * cloud.radiusNorm * persp).coerceAtLeast(12f)

        val cloudColor = when (cloud.colorSlot) {
            0 -> c1
            1 -> c2
            else -> c3
        }
        val depthFade = ((1.35f - cz3D) / 1.85f).coerceIn(0.28f, 1f)
        val baseCloudAlpha = if (includeNebulaFallback) 0.34f else 0.16f
        val cloudAlpha = (baseCloudAlpha * intensity * depthFade).coerceIn(0f, 0.65f)

        drawCircle(
            brush = Brush.radialGradient(
                0.0f to cloudColor.copy(alpha = cloudAlpha),
                0.52f to cloudColor.copy(alpha = cloudAlpha * 0.38f),
                1.0f to Color.Transparent,
                center = Offset(sx, sy),
                radius = sr,
            ),
            radius = sr,
            center = Offset(sx, sy),
            blendMode = BlendMode.Screen,
        )
    }

    // 2. Вычисляем 3D-геометрию (X, Y, Z) и жизненный цикл каждого энергетического разряда
    val discharges = scene.discharges
    for (dIdx in discharges.indices) {
        val d = discharges[dIdx]

        // Непрерывная фаза жизненного цикла [0..1): разряд плавно рождается, движется в 3D и растворяется
        val rawCycle = timeSec * d.cycleSpeed + d.initialPhase
        val cycleIndex = kotlin.math.floor(rawCycle)
        val lifePhase = (rawCycle - cycleIndex).coerceIn(0f, 1f)

        // Гладкая колоколообразная кривая появления и растворения (0 на краях цикла, 1 в середине)
        val sinLife = sin(lifePhase * PI.toFloat()).coerceIn(0f, 1f)
        val lifeEnvelope = sinLife.pow(1.55f)
        d.currentLifeAlpha = lifeEnvelope

        // Плавное угловое и глубинное перемещение всего разряда в течение его жизни
        val cycleSeed = cycleIndex * 1.73f + d.id * 2.41f
        val slowAngleDrift = (lifePhase - 0.5f) * d.angularDriftSpan +
            0.16f * sin(timeSec * 0.22f + cycleSeed)
        val currentAngle = d.baseAngleRad + slowAngleDrift

        val dirX = cos(currentAngle)
        val dirY = sin(currentAngle)
        val perpX = -dirY
        val perpY = dirX

        val depthCycleShift = 0.22f * cos(timeSec * 0.19f + cycleSeed) + (lifePhase - 0.5f) * 0.26f
        val baseZ = (d.baseDepthZ + depthCycleShift).coerceIn(-0.78f, 1.25f)

        var sumZ = 0f
        var sumScale = 0f
        val nCount = d.nodeCount

        for (i in 0 until nCount) {
            val u = i.toFloat() / (nCount - 1).toFloat()
            // Плавный рост разряда из источника в начале жизни и уход от источника в конце
            val startU = ((lifePhase - 0.68f) / 0.32f).coerceIn(0f, 1f) * 0.26f
            val endU = (0.34f + (lifePhase / 0.42f).coerceIn(0f, 1f) * 0.66f).coerceIn(0.34f, 1f)
            val effU = startU + u * (endU - startU)

            val radialDist = (0.07f + effU * d.reach3D) * (1f + smoothEnergy * 0.08f)

            // Базовая 3D-позиция вдоль направления потока
            var x3D = dirX * radialDist
            var y3D = dirY * radialDist
            var z3D = baseZ + sin(effU * PI.toFloat() + d.helixPhaseOffset) * d.depthSpanZ

            // Спиральное 3D-переплетение для парных потоков (helixGroup > 0)
            if (d.helixGroup > 0) {
                val helixAngle = effU * 5.2f - timeSec * 0.68f + d.helixPhaseOffset
                val helixRadius = 0.055f * sin(effU * PI.toFloat())
                x3D += perpX * cos(helixAngle) * helixRadius
                y3D += perpY * cos(helixAngle) * helixRadius
                z3D += sin(helixAngle) * (helixRadius * 2.4f)
            }

            // Процедурный 3D-изгиб в непрерывном поле плазменного шума
            val envelopeBend = sin(u * PI.toFloat()).pow(0.75f)
            val noiseLat = smoothPlasmaField3D(
                x = x3D * 1.8f + d.id * 1.3f,
                y = y3D * 1.8f + cycleIndex * 0.7f,
                z = z3D * 1.4f,
                t = timeSec * 0.65f,
            )
            val noiseZ = smoothPlasmaField3D(
                x = z3D * 1.7f - d.id * 0.9f,
                y = x3D * 1.6f,
                z = y3D * 1.6f,
                t = -timeSec * 0.58f + 2.1f,
            )
            // Тонкая высокочастотная природная фактура молнии (без резких скачков)
            val fineRipple = sin(effU * 19.0f - timeSec * 1.45f + d.id * 2.7f) *
                cos(effU * 13.0f + timeSec * 1.12f) * 0.018f * envelopeBend

            val lateralOffset = (noiseLat * 0.135f * envelopeBend) + fineRipple
            x3D += perpX * lateralOffset
            y3D += perpY * lateralOffset
            z3D = (z3D + noiseZ * 0.22f * envelopeBend).coerceIn(-0.82f, 1.35f)

            d.nodeX[i] = x3D
            d.nodeY[i] = y3D
            d.nodeZ[i] = z3D

            // Перспективная 3D -> 2D проекция
            val perspScale = (cameraFocal / (cameraOffsetZ + z3D).coerceAtLeast(0.55f)).coerceIn(0.46f, 1.52f)
            d.scrX[i] = originX + x3D * span * perspScale
            d.scrY[i] = originY + y3D * span * perspScale
            d.scrScale[i] = perspScale

            sumZ += z3D
            sumScale += perspScale
        }

        d.currentMeanZ = sumZ / nCount.toFloat()
        d.currentMeanScale = sumScale / nCount.toFloat()
    }

    // 3. Сортируем 3D-разряды по глубине Z (от самых глубоких в туманности к самым ближним к камере)
    val sorted = scene.sortedIndices
    for (i in 1 until sorted.size) {
        val keyIdx = sorted[i]
        val keyZ = discharges[keyIdx].currentMeanZ
        var j = i - 1
        while (j >= 0 && discharges[sorted[j]].currentMeanZ < keyZ) {
            sorted[j + 1] = sorted[j]
            j--
        }
        sorted[j + 1] = keyIdx
    }

    // 4. Отрисовка 3D-разрядов и их процедурных ответвлений по слоям глубины Z
    for (orderIdx in sorted.indices) {
        val d = discharges[sorted[orderIdx]]
        val lifeAlpha = d.currentLifeAlpha
        if (lifeAlpha <= 0.02f) continue

        // На пониженном уровне производительности пропускаем дальние фоновые разряды
        if (!highPerformanceTier && !d.isExpressivePrimary && d.currentMeanZ > 0.5f) continue

        val baseColor = when (d.colorSlot) {
            0 -> c1
            1 -> c2
            else -> c3
        }

        // Атмосферное ослабление по глубине Z (дальние разряды мягче и глубже в туманности)
        val depthBrightness = ((1.35f - d.currentMeanZ) / 1.95f).coerceIn(0.32f, 1.0f)
        val midIdx = d.nodeCount / 2
        val midYNorm = (d.scrY[midIdx] / h.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val uiGuard = computeUiReadabilityAttenuation(midYNorm)

        val primaryMultiplier = if (d.isExpressivePrimary) 1.0f else 0.56f
        val dischargeAlpha = (intensity * lifeAlpha * depthBrightness * uiGuard * primaryMultiplier *
            (0.84f + smoothEnergy * 0.22f)).coerceIn(0f, 0.92f)
        if (dischargeAlpha <= 0.02f) continue

        val pScale = d.currentMeanScale

        // Строим гладкую 3D-кривую всего разряда
        buildSmoothSplinePath(d.fullSpinePath, d.scrX, d.scrY, 0, d.nodeCount - 1)

        // Вычисляем плавно перемещающееся энергетическое ядро вдоль разряда (неравномерная яркость)
        val rawCycle = timeSec * d.cycleSpeed + d.initialPhase
        val lifePhase = (rawCycle - kotlin.math.floor(rawCycle)).coerceIn(0f, 1f)
        val heartCenterIdx = (3 + (lifePhase * (d.nodeCount - 7)).toInt()).coerceIn(3, d.nodeCount - 4)
        val heartStart = (heartCenterIdx - 3).coerceAtLeast(1)
        val heartEnd = (heartCenterIdx + 3).coerceAtMost(d.nodeCount - 2)
        buildSmoothSplinePath(d.activeHeartPath, d.scrX, d.scrY, heartStart, heartEnd)

        // Слой А: Мягкий светящийся emissive-ореол вокруг 3D-разряда (масштабируется перспективой Z)
        val haloWidthPx = (6.2f * pScale).coerceIn(3.0f, 9.2f).dp.toPx()
        drawPath(
            path = d.fullSpinePath,
            color = baseColor.copy(alpha = (dischargeAlpha * 0.18f).coerceIn(0f, 1f)),
            style = Stroke(width = haloWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )

        // Слой Б: Основное энергетическое тело разряда (тонкое и изящное, не превращается в толстую трубу)
        val bodyWidthPx = (1.55f * pScale).coerceIn(0.8f, 2.25f).dp.toPx()
        drawPath(
            path = d.fullSpinePath,
            color = baseColor.copy(alpha = (dischargeAlpha * 0.52f).coerceIn(0f, 1f)),
            style = Stroke(width = bodyWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )

        // Слой В: Выразительный центральный участок и тонкое яркое ядро (только на активном участке)
        val heartWidthPx = (1.85f * pScale).coerceIn(0.95f, 2.6f).dp.toPx()
        drawPath(
            path = d.activeHeartPath,
            color = baseColor.copy(alpha = (dischargeAlpha * 0.68f).coerceIn(0f, 1f)),
            style = Stroke(width = heartWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Screen,
        )
        if (d.isExpressivePrimary) {
            val coreWidthPx = (0.78f * pScale).coerceIn(0.45f, 1.15f).dp.toPx()
            drawPath(
                path = d.activeHeartPath,
                color = coreHighlight.copy(alpha = (dischargeAlpha * 0.72f).coerceIn(0f, 1f)),
                style = Stroke(width = coreWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.Screen,
            )
        }

        // Слой Г: Вторичные 3D-ответвления (плавно вырастают, изгибаются в 3D и растворяются, заметно тоньше основных)
        val maxSubBranches = if (highPerformanceTier) d.subBranches.size else 2
        for (sbIdx in 0 until maxSubBranches) {
            val sb = d.subBranches[sbIdx]
            if (lifePhase < sb.appearPhase || lifePhase > sb.disappearPhase) continue

            val sbSpan = (sb.disappearPhase - sb.appearPhase).coerceAtLeast(0.1f)
            val sbProgress = ((lifePhase - sb.appearPhase) / sbSpan).coerceIn(0f, 1f)
            // Плавное появление и растворение вторичной ветви
            val sbEnvelope = sin(sbProgress * PI.toFloat()).pow(1.35f)
            val sbAlpha = (dischargeAlpha * sbEnvelope * 0.46f).coerceIn(0f, 0.55f)
            if (sbAlpha <= 0.02f) continue

            // Постепенный рост длины ветви из узла основного разряда
            val growthFactor = (0.30f + 0.70f * sin(sbProgress * (PI.toFloat() * 0.75f))).coerceIn(0.25f, 1f)

            val aIdx = sb.anchorNodeIdx.coerceIn(1, d.nodeCount - 2)
            val ax = d.nodeX[aIdx]
            val ay = d.nodeY[aIdx]
            val az = d.nodeZ[aIdx]

            val tx = d.nodeX[aIdx + 1] - d.nodeX[aIdx - 1]
            val ty = d.nodeY[aIdx + 1] - d.nodeY[aIdx - 1]
            val baseBranchAngle = atan2(ty, tx) + sb.sideSign * (0.52f + 0.14f * sin(timeSec * 0.45f + sb.seedOffset))
            val bDirX = cos(baseBranchAngle)
            val bDirY = sin(baseBranchAngle)
            val bPerpX = -bDirY
            val bPerpY = bDirX

            for (k in 0 until sb.pointCount) {
                val fu = (k.toFloat() / (sb.pointCount - 1).toFloat()) * growthFactor
                val dist3D = fu * sb.reach3D
                val bend = smoothPlasmaField3D(
                    x = (ax + bDirX * dist3D) * 2.4f + sb.seedOffset,
                    y = (ay + bDirY * dist3D) * 2.4f,
                    z = az + fu * sb.pitchZ,
                    t = timeSec * 0.78f,
                ) * 0.068f * fu

                val bx = ax + bDirX * dist3D + bPerpX * bend
                val by = ay + bDirY * dist3D + bPerpY * bend
                val bz = (az + fu * sb.pitchZ + bend * 0.8f).coerceIn(-0.82f, 1.35f)

                val bPersp = (cameraFocal / (cameraOffsetZ + bz).coerceAtLeast(0.55f)).coerceIn(0.45f, 1.50f)
                sb.scrX[k] = originX + bx * span * bPersp
                sb.scrY[k] = originY + by * span * bPersp
            }

            buildSmoothSplinePath(sb.path, sb.scrX, sb.scrY, 0, sb.pointCount - 1)

            // Мягкий тонкий ореол и едва заметное изящное ядро вторичной ветви
            val sbHaloPx = (2.8f * pScale).coerceIn(1.5f, 4.2f).dp.toPx()
            val sbCorePx = (0.75f * pScale).coerceIn(0.4f, 1.1f).dp.toPx()
            drawPath(
                path = sb.path,
                color = baseColor.copy(alpha = (sbAlpha * 0.28f).coerceIn(0f, 1f)),
                style = Stroke(width = sbHaloPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.Screen,
            )
            drawPath(
                path = sb.path,
                color = mixColor(baseColor, coreHighlight, 0.35f).copy(alpha = sbAlpha),
                style = Stroke(width = sbCorePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.Screen,
            )
        }
    }

    // 5. Трёхмерные частицы энергии (X, Y, Z), плавно дрейфующие вокруг разрядов с перспективой глубины
    val particleLimit = if (highPerformanceTier) scene.particles.size else (scene.particles.size * 2) / 3
    for (pIdx in 0 until particleLimit) {
        val pt = scene.particles[pIdx]
        val cycle = ((pt.baseRadius3D + timeSec * pt.speed) % 0.64f) + 0.06f
        val angle = pt.baseAngleRad + 0.22f * sin(timeSec * 0.28f + pt.phase)
        val z3D = (pt.baseDepthZ + 0.32f * cos(timeSec * 0.24f + pt.phase)).coerceIn(-0.75f, 1.25f)

        val persp = (cameraFocal / (cameraOffsetZ + z3D).coerceAtLeast(0.55f)).coerceIn(0.46f, 1.48f)
        val px = originX + cos(angle) * (span * cycle) * persp
        val py = originY + sin(angle) * (span * cycle * 0.88f) * persp

        val yNorm = (py / h.coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (yNorm > 0.74f) continue

        val uiAtten = computeUiReadabilityAttenuation(yNorm)
        val lifeEnv = sin(((cycle - 0.06f) / 0.64f).coerceIn(0f, 1f) * PI.toFloat())
        val depthFade = ((1.35f - z3D) / 1.95f).coerceIn(0.30f, 1f)
        val slowPulse = 0.55f + 0.45f * sin(timeSec * 0.95f + pt.phase)
        val pAlpha = (intensity * lifeEnv * depthFade * slowPulse * uiAtten * 0.68f).coerceIn(0f, 0.78f)
        if (pAlpha <= 0.03f) continue

        val pColor = when (pt.colorSlot) {
            0 -> c1
            1 -> c2
            else -> c3
        }
        val rPx = (pt.sizeDp * persp).coerceIn(0.7f, 2.8f).dp.toPx()

        drawCircle(
            color = pColor.copy(alpha = pAlpha * 0.42f),
            radius = rPx * 2.4f,
            center = Offset(px, py),
            blendMode = BlendMode.Screen,
        )
        drawCircle(
            color = coreHighlight.copy(alpha = pAlpha * 0.88f),
            radius = rPx * 0.72f,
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
    musicEnergy: Float,
    modifier: Modifier = Modifier,
) {
    // Плавный переход к новой гармоничной палитре при смене трека
    val c1 by animateColorAsState(palette.primary, tween(1500), label = "cosmic3d_c1")
    val c2 by animateColorAsState(palette.secondary, tween(1500), label = "cosmic3d_c2")
    val c3 by animateColorAsState(palette.tertiary, tween(1500), label = "cosmic3d_c3")
    val coreHighlight by animateColorAsState(palette.coreHighlight, tween(1500), label = "cosmic3d_core")
    val brightnessScale by animateFloatAsState(palette.brightnessScale, tween(1500), label = "cosmic3d_bright")

    val playIntensity by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.58f,
        animationSpec = tween(1000),
        label = "cosmic3d_intensity",
    )
    val effectiveIntensity = (playIntensity * brightnessScale).coerceIn(0.32f, 0.96f)

    // При сворачивании приложения полностью приостанавливаем анимационный цикл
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
    var highPerformanceTier by remember { mutableStateOf(true) }

    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestEnergy by rememberUpdatedState(if (isPlaying) musicEnergy.coerceIn(0f, 1f) else 0f)

    // При остановке воспроизведения или сворачивании экрана приостанавливаем цикл
    val shouldAnimate = isAppVisible && isPlaying
    LaunchedEffect(shouldAnimate) {
        if (!shouldAnimate) return@LaunchedEffect
        var lastNanos = 0L
        var smoothedFrameMs = 16.6f
        while (shouldAnimate) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val rawDt = (frameNanos - lastNanos) / 1_000_000_000f
                    val frameMs = rawDt * 1000f
                    smoothedFrameMs = smoothedFrameMs * 0.92f + frameMs.coerceIn(8f, 60f) * 0.08f
                    // Автоматическая адаптация детализации при снижении FPS устройства
                    highPerformanceTier = smoothedFrameMs < 24.5f

                    val dt = rawDt.coerceIn(0f, 0.05f)
                    val k = if (latestEnergy > smoothEnergy) 3.2f else 1.4f
                    smoothEnergy += (latestEnergy - smoothEnergy) * (dt * k).coerceAtMost(1f)

                    val flowSpeed = if (latestIsPlaying) (0.36f + smoothEnergy * 0.54f) else 0f
                    timeSec += dt * flowSpeed
                    driftAngle += dt * (0.11f + smoothEnergy * 0.28f)
                    flowX += cos(driftAngle) * dt * (0.09f + smoothEnergy * 0.22f)
                    flowY += sin(driftAngle) * dt * (0.09f + smoothEnergy * 0.22f)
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
            agslShader.setFloatUniform("iEnergy", smoothEnergy)
            agslShader.setFloatUniform("iFlow", flowX, flowY)
            agslShader.setFloatUniform("c1", c1.red, c1.green, c1.blue)
            agslShader.setFloatUniform("c2", c2.red, c2.green, c2.blue)
            agslShader.setFloatUniform("c3", c3.red, c3.green, c3.blue)
            agslShader.setFloatUniform("cCore", coreHighlight.red, coreHighlight.green, coreHighlight.blue)
            drawRect(brush = ShaderBrush(agslShader))
        }

        // Объёмная 3D-среда постоянно движущихся, ветвящихся и переплетающихся по глубине Z энергетических разрядов
        drawVolumetric3dLightningEnvironment(
            scene = volumetricScene,
            c1 = c1,
            c2 = c2,
            c3 = c3,
            coreHighlight = coreHighlight,
            timeSec = timeSec,
            intensity = effectiveIntensity,
            smoothEnergy = smoothEnergy,
            includeNebulaFallback = !hasGpuShader,
            highPerformanceTier = highPerformanceTier,
        )

        // Постоянный градиент глубокого затемнения нижней части экрана и мягкой защиты читаемости интерфейса
        drawRect(
            brush = Brush.verticalGradient(
                0.00f to Color.Black.copy(alpha = 0.06f),
                0.34f to Color.Black.copy(alpha = 0.14f),
                0.42f to Color.Black.copy(alpha = 0.28f),
                0.56f to Color.Black.copy(alpha = 0.54f),
                0.70f to Color.Black.copy(alpha = 0.85f),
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