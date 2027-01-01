package com.niki914.zafiro.app.screen

import kotlin.math.roundToInt

internal data class OverlayRectPx(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
) {
    val right: Int get() = left + width
    val bottom: Int get() = top + height

}

internal data class OverlayLayoutSpec(
    val safeRect: OverlayRectPx,
    val aspect: Float,
    val chromeHeightPx: Int,
    val minCardWidthPx: Int,
    val maxCardRect: OverlayRectPx,
    val gutterPx: Int,
    val screenWidthPx: Int,
    val capsuleWidthPx: Int,
    val capsuleGapPx: Int,
) {
    fun isAtMaxWidth(rect: OverlayRectPx): Boolean = rect.width >= maxCardRect.width
}

internal enum class CapsuleSide { Left, Right, None }

internal data class CapsulePlacement(
    val side: CapsuleSide,
    val laneSide: CapsuleSide,
)

internal fun resolveCapsuleSide(card: OverlayRectPx, spec: OverlayLayoutSpec): CapsuleSide {
    if (spec.capsuleWidthPx <= 0) return CapsuleSide.None
    val needPx = spec.capsuleGapPx + spec.capsuleWidthPx
    val rightFit = spec.screenWidthPx - card.right >= needPx
    val leftFit = card.left >= needPx
    val winAtLeft = card.left + card.width / 2f < spec.screenWidthPx / 2f
    return if (winAtLeft) {
        when {
            rightFit -> CapsuleSide.Right
            leftFit -> CapsuleSide.Left
            else -> CapsuleSide.None
        }
    } else {
        when {
            leftFit -> CapsuleSide.Left
            rightFit -> CapsuleSide.Right
            else -> CapsuleSide.None
        }
    }
}

internal fun resolveCapsulePlacement(card: OverlayRectPx, spec: OverlayLayoutSpec): CapsulePlacement {
    val side = resolveCapsuleSide(card, spec)
    if (side != CapsuleSide.None) return CapsulePlacement(side, side)
    val laneSide = if (card.left + card.width / 2f < spec.screenWidthPx / 2f) {
        CapsuleSide.Right
    } else {
        CapsuleSide.Left
    }
    return CapsulePlacement(CapsuleSide.None, laneSide)
}

internal fun capsuleLeftInsetPx(spec: OverlayLayoutSpec, placement: CapsulePlacement): Int {
    val lanePx = maxOf(spec.gutterPx, spec.capsuleGapPx + spec.capsuleWidthPx)
    return if (placement.laneSide == CapsuleSide.Left) lanePx else spec.gutterPx
}

internal fun expandedWindowRect(
    card: OverlayRectPx,
    spec: OverlayLayoutSpec,
    placement: CapsulePlacement,
): OverlayRectPx {
    val lanePx = maxOf(spec.gutterPx, spec.capsuleGapPx + spec.capsuleWidthPx)
    val leftInsetPx = if (placement.laneSide == CapsuleSide.Left) lanePx else spec.gutterPx
    val rightInsetPx = if (placement.laneSide == CapsuleSide.Left) spec.gutterPx else lanePx
    return OverlayRectPx(
        left = card.left - leftInsetPx,
        top = card.top - spec.gutterPx,
        width = card.width + leftInsetPx + rightInsetPx,
        height = card.height + spec.gutterPx * 2,
    )
}

internal fun computeExpandedLayoutSpec(
    screenWidthPx: Int,
    screenHeightPx: Int,
    safeInsetLeftPx: Int,
    safeInsetTopPx: Int,
    safeInsetRightPx: Int,
    safeInsetBottomPx: Int,
    outerMarginHorizontalPx: Int,
    outerMarginVerticalPx: Int,
    gutterPx: Int,
    chromeHeightPx: Int,
    minCardWidthPx: Int,
    capsuleWidthPx: Int,
    capsuleGapPx: Int,
    vdWidth: Int,
    vdHeight: Int,
): OverlayLayoutSpec {
    val aspect = when {
        vdWidth <= 0 || vdHeight <= 0 -> {
            maxOf(screenHeightPx, screenWidthPx).toFloat() /
                minOf(screenHeightPx, screenWidthPx).coerceAtLeast(1).toFloat()
        }

        vdWidth >= vdHeight -> vdWidth.toFloat() / vdHeight.toFloat()
        else -> vdHeight.toFloat() / vdWidth.toFloat()
    }

    val safeLeft = safeInsetLeftPx + outerMarginHorizontalPx
    val safeTop = safeInsetTopPx + outerMarginVerticalPx
    val safeRight = (screenWidthPx - safeInsetRightPx - outerMarginHorizontalPx).coerceAtLeast(safeLeft + 1)
    val safeBottom = (screenHeightPx - safeInsetBottomPx - outerMarginVerticalPx).coerceAtLeast(safeTop + 1)
    val safeRect = OverlayRectPx(
        left = safeLeft,
        top = safeTop,
        width = safeRight - safeLeft,
        height = safeBottom - safeTop,
    )

    val maxContentHeight = (safeRect.height - chromeHeightPx).coerceAtLeast(1)
    val widthFromHeight = (maxContentHeight / aspect).toInt()
    val lanePx = if (capsuleWidthPx > 0) capsuleGapPx + capsuleWidthPx else 0
    val availForCardWidth = (safeRect.width - lanePx).coerceAtLeast(1)
    val maxWidth = minOf(availForCardWidth, widthFromHeight).coerceAtLeast(1)
    val maxHeight = ((maxWidth * aspect).roundToInt() + chromeHeightPx)
        .coerceAtMost(safeRect.height)
    val centeredLeft = safeRect.left + (safeRect.width - (maxWidth + lanePx)) / 2
    val centeredTop = safeRect.top + (safeRect.height - maxHeight) / 2
    val maxCardRect = OverlayRectPx(
        left = centeredLeft,
        top = centeredTop,
        width = maxWidth,
        height = maxHeight,
    )

    return OverlayLayoutSpec(
        safeRect = safeRect,
        aspect = aspect,
        chromeHeightPx = chromeHeightPx,
        minCardWidthPx = minCardWidthPx.coerceAtMost(maxWidth),
        maxCardRect = maxCardRect,
        gutterPx = gutterPx,
        screenWidthPx = screenWidthPx,
        capsuleWidthPx = capsuleWidthPx,
        capsuleGapPx = capsuleGapPx,
    )
}

internal enum class ResizeCorner { TopLeft, TopRight, BottomLeft, BottomRight }

internal fun resizeCardFromCorner(
    anchorRect: OverlayRectPx,
    corner: ResizeCorner,
    totalDx: Float,
    totalDy: Float,
    spec: OverlayLayoutSpec,
): OverlayRectPx {
    val signX = if (corner == ResizeCorner.TopRight || corner == ResizeCorner.BottomRight) 1 else -1
    val signY = if (corner == ResizeCorner.BottomLeft || corner == ResizeCorner.BottomRight) 1 else -1
    val anchorX = if (signX > 0) anchorRect.left else anchorRect.right
    val anchorY = if (signY > 0) anchorRect.top else anchorRect.bottom

    val availWidth = (if (signX > 0) spec.safeRect.right - anchorX else anchorX - spec.safeRect.left)
        .coerceAtLeast(1)
    val availHeight = (if (signY > 0) spec.safeRect.bottom - anchorY else anchorY - spec.safeRect.top)
        .coerceAtLeast(spec.chromeHeightPx + 1)
    val maxWidthFromHeight = ((availHeight - spec.chromeHeightPx) / spec.aspect).toInt().coerceAtLeast(1)
    val effectiveMinWidth = spec.minCardWidthPx.coerceAtMost(anchorRect.width)
    val maxReachableWidth = minOf(spec.maxCardRect.width, availWidth, maxWidthFromHeight)
        .coerceAtLeast(effectiveMinWidth)

    val deltaWidth = (signX * totalDx + signY * totalDy / spec.aspect) * 0.5f
    val targetWidth = (anchorRect.width + deltaWidth)
        .roundToInt()
        .coerceIn(effectiveMinWidth, maxReachableWidth)
    val targetHeight = ((targetWidth * spec.aspect).roundToInt() + spec.chromeHeightPx)
        .coerceAtMost(availHeight)

    val left = if (signX > 0) anchorX else anchorX - targetWidth
    val top = if (signY > 0) anchorY else anchorY - targetHeight

    return OverlayRectPx(
        left = left,
        top = top,
        width = targetWidth,
        height = targetHeight,
    )
}

internal fun restoreSavedCardRect(
    saved: OverlayRectPx?,
    spec: OverlayLayoutSpec,
): OverlayRectPx {
    if (saved == null) return spec.maxCardRect
    val clampedWidth = saved.width.coerceIn(spec.minCardWidthPx, spec.maxCardRect.width)
    val clampedHeight = if (clampedWidth == saved.width && saved.height <= spec.maxCardRect.height) {
        saved.height
    } else {
        ((clampedWidth * spec.aspect).roundToInt() + spec.chromeHeightPx)
            .coerceAtMost(spec.maxCardRect.height)
    }
    return clampCardPosition(
        rect = OverlayRectPx(
            left = saved.left,
            top = saved.top,
            width = clampedWidth,
            height = clampedHeight,
        ),
        safeRect = spec.safeRect,
    )
}

internal fun clampCardPosition(
    rect: OverlayRectPx,
    safeRect: OverlayRectPx,
): OverlayRectPx {
    val maxLeft = (safeRect.right - rect.width).coerceAtLeast(safeRect.left)
    val maxTop = (safeRect.bottom - rect.height).coerceAtLeast(safeRect.top)
    return rect.copy(
        left = rect.left.coerceIn(safeRect.left, maxLeft),
        top = rect.top.coerceIn(safeRect.top, maxTop),
    )
}

internal fun clampDraggedCardPosition(
    anchorRect: OverlayRectPx,
    totalDx: Float,
    totalDy: Float,
    spec: OverlayLayoutSpec,
): OverlayRectPx {
    val nextLeft = if (spec.isAtMaxWidth(anchorRect)) {
        spec.maxCardRect.left
    } else {
        anchorRect.left + totalDx.roundToInt()
    }
    val nextTop = anchorRect.top + totalDy.roundToInt()
    return clampCardPosition(
        rect = anchorRect.copy(left = nextLeft, top = nextTop),
        safeRect = spec.safeRect,
    )
}

internal fun lerpRect(
    start: OverlayRectPx,
    end: OverlayRectPx,
    fraction: Float,
): OverlayRectPx {
    val t = fraction.coerceIn(0f, 1f)
    return OverlayRectPx(
        left = (start.left + (end.left - start.left) * t).roundToInt(),
        top = (start.top + (end.top - start.top) * t).roundToInt(),
        width = (start.width + (end.width - start.width) * t).roundToInt(),
        height = (start.height + (end.height - start.height) * t).roundToInt(),
    )
}
