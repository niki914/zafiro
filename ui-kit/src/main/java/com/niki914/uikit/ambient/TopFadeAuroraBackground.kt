package com.niki914.uikit.ambient

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// WHY: anchor gradient to constant top [0, fadeHeight] and hard-clip with DstIn so growing containers do not stretch the aurora.
@Composable
fun TopFadeAuroraOverlay(
    colors: List<Color>,
    modifier: Modifier = Modifier,
    fadeHeight: Dp = 112.dp,
    maxAlpha: Float = 0.86f,
    animate: Boolean = true,
) {
    if (colors.isEmpty()) return

    val c0 by animateColorAsState(
        targetValue = colors[0],
        animationSpec = tween(durationMillis = COLOR_TRANSITION_MS),
        label = "aurora_c0",
    )
    val c1 by animateColorAsState(
        targetValue = colors.getOrElse(1) { colors[0] },
        animationSpec = tween(durationMillis = COLOR_TRANSITION_MS),
        label = "aurora_c1",
    )
    val c2 by animateColorAsState(
        targetValue = colors.getOrElse(2) { colors[0] },
        animationSpec = tween(durationMillis = COLOR_TRANSITION_MS),
        label = "aurora_c2",
    )
    val c3 by animateColorAsState(
        targetValue = colors.getOrElse(3) { colors.getOrElse(1) { colors[0] } },
        animationSpec = tween(durationMillis = COLOR_TRANSITION_MS),
        label = "aurora_c3",
    )

    // WHY: coprime periods prevent synchronized loops; pausing animation preserves phase.
    var phaseA by remember { mutableFloatStateOf(0f) }
    var phaseB by remember { mutableFloatStateOf(0f) }
    var phaseC by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(animate) {
        if (!animate) return@LaunchedEffect
        var lastFrameNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos != 0L) {
                    val deltaMs = ((frameNanos - lastFrameNanos) / 1_000_000f).coerceIn(0f, 100f)
                    phaseA = (phaseA + deltaMs * (TWO_PI / 4_200f)) % TWO_PI
                    phaseB = (phaseB + deltaMs * (TWO_PI / 6_100f)) % TWO_PI
                    phaseC = (phaseC + deltaMs * (TWO_PI / 7_900f)) % TWO_PI
                }
                lastFrameNanos = frameNanos
            }
        }
    }

    Box(
        modifier = modifier.drawWithCache {
            val fadePx = fadeHeight.toPx().coerceAtLeast(1f)
            val layerPaint = Paint()
            val fadeMaskBrush = Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = maxAlpha),
                0.25f to Color.White.copy(alpha = maxAlpha * 0.88f),
                0.50f to Color.White.copy(alpha = maxAlpha * 0.55f),
                0.75f to Color.White.copy(alpha = maxAlpha * 0.18f),
                0.89f to Color.White.copy(alpha = maxAlpha * 0.05f),
                1.00f to Color.Transparent,
                startY = 0f,
                endY = fadePx,
            )

            onDrawBehind {
                val width = size.width
                if (width <= 0f || size.height <= 0f) return@onDrawBehind
                val clipHeight = fadePx.coerceAtMost(size.height)

                clipRect(left = 0f, top = 0f, right = width, bottom = clipHeight) {
                    drawIntoCanvas { canvas ->
                        val bounds = Rect(0f, 0f, width, clipHeight)
                        canvas.saveLayer(bounds, layerPaint)

                        drawRect(
                            color = c0.copy(alpha = 0.62f),
                            size = Size(width, fadePx),
                        )

                        val radius1 = width * (0.60f * (1f + 0.12f * sin(phaseC))) 
                        val center1 = Offset(
                            x = width * (0.26f + 0.25f * cos(phaseA)),
                            y = fadePx * (0.26f + 0.24f * sin(phaseA)),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(c1.copy(alpha = 0.90f), Color.Transparent),
                                center = center1,
                                radius = radius1,
                            ),
                            radius = radius1,
                            center = center1,
                        )

                        val radius2 = width * (0.56f * (1f + 0.12f * cos(phaseA + 0.8f)))
                        val center2 = Offset(
                            x = width * (0.74f + 0.24f * cos(phaseB + 1.2f)),
                            y = fadePx * (0.32f + 0.26f * sin(phaseB + 0.6f)),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(c2.copy(alpha = 0.85f), Color.Transparent),
                                center = center2,
                                radius = radius2,
                            ),
                            radius = radius2,
                            center = center2,
                        )

                        val radius3 = width * (0.52f * (1f + 0.12f * sin(phaseB + 1.7f)))
                        val center3 = Offset(
                            x = width * (0.50f + 0.30f * sin(phaseC)),
                            y = fadePx * (0.18f + 0.22f * cos(phaseC)),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(c3.copy(alpha = 0.78f), Color.Transparent),
                                center = center3,
                                radius = radius3,
                            ),
                            radius = radius3,
                            center = center3,
                        )

                        drawRect(
                            brush = fadeMaskBrush,
                            size = Size(width, fadePx),
                            blendMode = BlendMode.DstIn,
                        )

                        canvas.restore()
                    }
                }
            }
        },
    )
}

private const val COLOR_TRANSITION_MS = 650
private const val TWO_PI = (2.0 * PI).toFloat()
