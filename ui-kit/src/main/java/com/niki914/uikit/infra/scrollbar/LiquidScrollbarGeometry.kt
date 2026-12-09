package com.niki914.uikit.infra.scrollbar

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max

object LiquidScrollbarDefaults {
    val NormalWidth: Dp = 3.5.dp
    val ActiveWidth: Dp = 5.0.dp
    val EndMargin: Dp = 3.0.dp
    val MinThumbLength: Dp = 18.0.dp
    val MinBaseThumbLength: Dp = 36.0.dp
    const val MaxBaseThumbRatio: Float = 0.65f
    const val OverscrollCompressionRatio: Float = 0.38f
    const val RubberBandDamping: Float = 0.52f
}

data class ThumbGeometry(
    val topPx: Float,
    val lengthPx: Float,
    val isVisible: Boolean,
)

fun calculateThumbGeometry(
    viewportHeightPx: Float,
    contentHeightPx: Float,
    scrollOffsetPx: Float,
    maxScrollPx: Float,
    overscrollOffsetPx: Float,
    trackHeightPx: Float,
    density: Density,
): ThumbGeometry {
    if (trackHeightPx <= 0f) {
        return ThumbGeometry(topPx = 0f, lengthPx = 0f, isVisible = false)
    }

    val minLengthPx = with(density) { LiquidScrollbarDefaults.MinThumbLength.toPx() }
    val minBaseLengthPx = with(density) { LiquidScrollbarDefaults.MinBaseThumbLength.toPx() }
    val maxBaseLengthPx = trackHeightPx * LiquidScrollbarDefaults.MaxBaseThumbRatio

    val needsScroll = contentHeightPx > viewportHeightPx + 1f
    if (!needsScroll && abs(overscrollOffsetPx) < 0.5f) {
        return ThumbGeometry(topPx = 0f, lengthPx = 0f, isVisible = false)
    }

    val ratio = if (contentHeightPx > 0f) (viewportHeightPx / contentHeightPx).coerceIn(0f, 1f) else 1f
    val baseLengthPx = (trackHeightPx * ratio).coerceIn(minBaseLengthPx, maxBaseLengthPx)

    return when {
        overscrollOffsetPx > 0.5f -> {
            val compression = overscrollOffsetPx * LiquidScrollbarDefaults.OverscrollCompressionRatio
            val length = max(minLengthPx, baseLengthPx - compression)
            ThumbGeometry(topPx = 0f, lengthPx = length, isVisible = true)
        }
        overscrollOffsetPx < -0.5f -> {
            val compression = abs(overscrollOffsetPx) * LiquidScrollbarDefaults.OverscrollCompressionRatio
            val length = max(minLengthPx, baseLengthPx - compression)
            val top = trackHeightPx - length
            ThumbGeometry(topPx = top, lengthPx = length, isVisible = true)
        }
        else -> {
            val progress = if (maxScrollPx > 0f) (scrollOffsetPx / maxScrollPx).coerceIn(0f, 1f) else 0f
            val top = progress * (trackHeightPx - baseLengthPx)
            ThumbGeometry(topPx = top, lengthPx = baseLengthPx, isVisible = true)
        }
    }
}
