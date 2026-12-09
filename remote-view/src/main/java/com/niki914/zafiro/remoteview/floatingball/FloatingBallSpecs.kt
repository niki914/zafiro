package com.niki914.zafiro.remoteview.floatingball

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// WHY: avoids splitting UTF-16 surrogate pairs when truncating preview text.
internal fun String.clampPreview(maxChars: Int = FloatingBallTokens.previewMaxChars): String {
    if (length <= maxChars) return this
    val end = if (Character.isHighSurrogate(this[maxChars - 1])) maxChars - 1 else maxChars
    return substring(0, end)
}

enum class DockSide {
    Left,
    Right;

    val isLeft: Boolean get() = this == Left
    val isRight: Boolean get() = this == Right
}

enum class FloatingBallState {
    Collapsed,
    Expanded;

    val isCollapsed: Boolean get() = this == Collapsed
    val isExpanded: Boolean get() = this == Expanded
}

object FloatingBallTokens {

    const val buttonDiameter = 50
    const val cardPadding = 8
    const val cardCornerRadius = 25

    const val previewMaxLines = 2

    // WHY: separate from AgentState's 500-char cap; bounds two-line card layout cost.
    const val previewMaxChars = 100

    const val expandedWidth = 3 * buttonDiameter + 4 * cardPadding
    const val expandedHeight = 118
    const val collapsedWidth = buttonDiameter
    const val collapsedHeight = buttonDiameter

    const val previewHeight = expandedHeight - buttonDiameter - 2 * cardPadding

    const val rightAnchorX = expandedWidth - cardPadding - buttonDiameter
    const val leftAnchorX = cardPadding
    const val anchorY = expandedHeight - cardPadding - buttonDiameter

    const val snapThreshold = 30

    const val submergedOffset = 8

    const val escapeSnapDistance = 31

    const val submergedAlpha = 0.6f

    val buttonDiameterDp: Dp get() = buttonDiameter.dp
    val cardPaddingDp: Dp get() = cardPadding.dp
    val buttonStepDp: Dp get() = buttonDiameterDp + cardPaddingDp
    val cardCornerRadiusDp: Dp get() = cardCornerRadius.dp
    val expandedWidthDp: Dp get() = expandedWidth.dp
    val expandedHeightDp: Dp get() = expandedHeight.dp
    val collapsedWidthDp: Dp get() = collapsedWidth.dp
    val collapsedHeightDp: Dp get() = collapsedHeight.dp
    val previewHeightDp: Dp get() = previewHeight.dp
    val rightAnchorXDp: Dp get() = rightAnchorX.dp
    val leftAnchorXDp: Dp get() = leftAnchorX.dp
    val anchorYDp: Dp get() = anchorY.dp
    val snapThresholdDp: Dp get() = snapThreshold.dp
    val submergedOffsetDp: Dp get() = submergedOffset.dp
    val escapeSnapDistanceDp: Dp get() = escapeSnapDistance.dp
}

data class CardStackOffsets(
    val jumpX: Dp,
    val stopX: Dp,
    val minimizeX: Dp,
    val jumpZIndex: Float,
    val stopZIndex: Float,
    val minimizeZIndex: Float,
)

object FloatingBallGeometry {

    fun resolveDockSide(currentXPx: Float, cardWidthPx: Int, screenWidthPx: Int): DockSide {
        val centerX = currentXPx + cardWidthPx / 2f
        return if (centerX < screenWidthPx / 2f) DockSide.Left else DockSide.Right
    }

    // WHY: button order is invariant [Jump, Stop, Minimize]; the dock-side anchor sits on top (zIndex=3) while others fan out.
    fun computeCardStackOffsets(dockSide: DockSide, progress: Float): CardStackOffsets {
        val p = progress.coerceIn(0f, 1f)
        val step = FloatingBallTokens.buttonStepDp
        val jumpX = 0.dp
        val stopX = step * p
        val minimizeX = step * (2f * p)

        val (jumpZ, stopZ, minimizeZ) = if (dockSide.isRight) {
            Triple(1f, 2f, 3f)
        } else {
            Triple(3f, 2f, 1f)
        }

        return CardStackOffsets(
            jumpX = jumpX,
            stopX = stopX,
            minimizeX = minimizeX,
            jumpZIndex = jumpZ,
            stopZIndex = stopZ,
            minimizeZIndex = minimizeZ,
        )
    }

    fun calculateStableDockX(
        dockSide: DockSide,
        screenWidthPx: Int,
        ballWidthPx: Int,
        escapeDistancePx: Int
    ): Int {
        return if (dockSide.isRight) {
            screenWidthPx - ballWidthPx - escapeDistancePx
        } else {
            escapeDistancePx
        }
    }
}
