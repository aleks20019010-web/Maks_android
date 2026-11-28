package com.maks.music.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 3D-анимация сканирования медиатеки внутри центральной области обложки / Ядра Макса.
 */
@Composable
internal fun ScanningOrb3D(
    isScanning: Boolean,
    accent: Color,
    size: Dp = 220.dp,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = isScanning,
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(220)),
        modifier = modifier,
    ) {
        val infinite = rememberInfiniteTransition(label = "orb_3d_scan")

        val yaw by infinite.animateFloat(
            initialValue = -28f,
            targetValue = 28f,
            animationSpec = infiniteRepeatable(
                animation = tween(2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "orb_yaw",
        )
        val pitch by infinite.animateFloat(
            initialValue = 18f,
            targetValue = -18f,
            animationSpec = infiniteRepeatable(
                animation = tween(2900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "orb_pitch",
        )
        val sweepAngle by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(1700, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "radar_sweep_angle",
        )
        val beamProgress by infinite.animateFloat(
            initialValue = 0.15f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(1350, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "scan_beam_y",
        )

        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            Color(0xCC090C18),
                            Color(0xE605060C),
                        )
                    )
                )
                .border(
                    width = 1.5.dp,
                    brush = Brush.sweepGradient(
                        listOf(
                            accent.copy(alpha = 0.85f),
                            MaksColors.VioletAccent.copy(alpha = 0.7f),
                            MaksColors.CyanAccent.copy(alpha = 0.85f),
                            accent.copy(alpha = 0.85f),
                        )
                    ),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        rotationY = yaw
                        rotationX = pitch
                        cameraDistance = 12f * density
                    }
            ) {
                val radius = min(this.size.width, this.size.height) * 0.42f
                val center = this.center

                // Внешняя и внутренняя орбиты с 3D-наклоном
                drawCircle(
                    color = accent.copy(alpha = 0.24f),
                    radius = radius,
                    center = center,
                    style = Stroke(width = 1.6.dp.toPx()),
                )
                drawCircle(
                    color = MaksColors.LavenderGlow.copy(alpha = 0.20f),
                    radius = radius * 0.68f,
                    center = center,
                    style = Stroke(width = 1.2.dp.toPx()),
                )

                // Поперечные «меридианы» для ощущения объёмной сферы/глобуса
                for (i in 0..2) {
                    val phase = (i * 60f) + sweepAngle * 0.25f
                    val rad = phase * (PI / 180.0)
                    val rx = (radius * cos(rad)).toFloat().coerceAtLeast(radius * 0.14f)
                    drawOval(
                        color = MaksColors.CyanAccent.copy(alpha = 0.18f),
                        topLeft = Offset(center.x - rx, center.y - radius),
                        size = androidx.compose.ui.geometry.Size(rx * 2f, radius * 2f),
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }

                // Вращающийся сканирующий сектор
                rotate(degrees = sweepAngle, pivot = center) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.72f to accent.copy(alpha = 0.06f),
                            0.96f to accent.copy(alpha = 0.42f),
                            1.0f to Color.Transparent,
                        ),
                        startAngle = -75f,
                        sweepAngle = 75f,
                        useCenter = true,
                        topLeft = Offset(center.x - radius, center.y - radius),
                        size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f),
                    )
                    val tipRad = (-15.0) * (PI / 180.0)
                    drawLine(
                        color = MaksColors.TextPrimary.copy(alpha = 0.9f),
                        start = center,
                        end = Offset(
                            center.x + (radius * cos(tipRad)).toFloat(),
                            center.y + (radius * sin(tipRad)).toFloat(),
                        ),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                // Горизонтальный лазерный луч сканирования внутри сферы
                val yOffset = (this.size.height * (beamProgress - 0.5f)) * 0.72f
                val beamY = center.y + yOffset
                val span = radius * 0.92f
                drawLine(
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            MaksColors.CyanAccent.copy(alpha = 0.85f),
                            Color.Transparent,
                        )
                    ),
                    start = Offset(center.x - span, beamY),
                    end = Offset(center.x + span, beamY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 22.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xB8080A14))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "СКАНИРОВАНИЕ",
                    color = MaksColors.CyanAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.1.sp,
                )
            }
        }
    }
}