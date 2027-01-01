// WHY: 保护虚拟屏展开态双轴等比居中限幅、最大尺寸预留胶囊道、胶囊按窗口位置选边、四角缩放严格锁定对角不动、最大宽锁定水平拖动与关闭重开尺寸位置恢复
package com.niki914.zafiro.app.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualDisplayOverlayGeometryTest {

    private fun phoneSpec(): OverlayLayoutSpec = computeExpandedLayoutSpec(
        screenWidthPx = 1080,
        screenHeightPx = 2400,
        safeInsetLeftPx = 0,
        safeInsetTopPx = 110,
        safeInsetRightPx = 0,
        safeInsetBottomPx = 70,
        outerMarginHorizontalPx = 44,
        outerMarginVerticalPx = 66,
        gutterPx = 28,
        chromeHeightPx = 165,
        minCardWidthPx = 473,
        capsuleWidthPx = 114,
        capsuleGapPx = 24,
        vdWidth = 1080,
        vdHeight = 2400,
    )

    @Test
    fun maximizedCardFitsSafeHeightWithoutDistortingAspectRatio() {
        val spec = phoneSpec()
        val maxRect = spec.maxCardRect
        val contentHeight = maxRect.height - spec.chromeHeightPx
        val actualAspect = contentHeight.toFloat() / maxRect.width.toFloat()

        assertTrue(maxRect.bottom <= spec.safeRect.bottom)
        assertEquals(spec.aspect, actualAspect, 0.02f)
    }

    @Test
    fun maximizedCardCentersCardPlusCapsuleLaneInSafeRect() {
        val spec = phoneSpec()
        val maxRect = spec.maxCardRect
        val lanePx = spec.capsuleGapPx + spec.capsuleWidthPx

        assertEquals(
            spec.safeRect.left + (spec.safeRect.width - (maxRect.width + lanePx)) / 2,
            maxRect.left,
        )
        assertTrue(maxRect.right + lanePx <= spec.safeRect.right)
    }

    @Test
    fun capsulePrefersCenterFacingSide() {
        val spec = phoneSpec()

        assertEquals(CapsuleSide.Right, resolveCapsuleSide(OverlayRectPx(200, 400, 300, 700), spec))
        assertEquals(CapsuleSide.Left, resolveCapsuleSide(OverlayRectPx(580, 400, 300, 700), spec))
    }

    @Test
    fun capsuleSpaceIsMeasuredToPhysicalScreenEdgeNotSafeRect() {
        val spec = phoneSpec()

        assertEquals(CapsuleSide.Left, resolveCapsuleSide(OverlayRectPx(150, 400, 800, 700), spec))
    }

    @Test
    fun capsuleHiddenWhenNeitherSideHasLaneSpace() {
        val spec = phoneSpec()

        assertEquals(CapsuleSide.None, resolveCapsuleSide(OverlayRectPx(80, 400, 920, 700), spec))
    }

    @Test
    fun cornerResizeStrictlyPinsOppositeCornerForAllFourCorners() {
        val spec = phoneSpec()
        val anchor = OverlayRectPx(
            left = 260,
            top = 600,
            width = 540,
            height = (540 * spec.aspect).toInt() + spec.chromeHeightPx,
        )

        val topRight = resizeCardFromCorner(anchor, ResizeCorner.TopRight, totalDx = -140f, totalDy = 300f, spec = spec)
        assertEquals(anchor.left, topRight.left)
        assertEquals(anchor.bottom, topRight.bottom)
        assertTrue(topRight.width < anchor.width)

        val topLeft = resizeCardFromCorner(anchor, ResizeCorner.TopLeft, totalDx = -160f, totalDy = -360f, spec = spec)
        assertEquals(anchor.right, topLeft.right)
        assertEquals(anchor.bottom, topLeft.bottom)
        assertTrue(topLeft.width > anchor.width)

        val bottomRight = resizeCardFromCorner(anchor, ResizeCorner.BottomRight, totalDx = 160f, totalDy = 360f, spec = spec)
        assertEquals(anchor.left, bottomRight.left)
        assertEquals(anchor.top, bottomRight.top)
        assertTrue(bottomRight.width > anchor.width)

        val bottomLeft = resizeCardFromCorner(anchor, ResizeCorner.BottomLeft, totalDx = 140f, totalDy = -300f, spec = spec)
        assertEquals(anchor.right, bottomLeft.right)
        assertEquals(anchor.top, bottomLeft.top)
        assertTrue(bottomLeft.width < anchor.width)
    }

    @Test
    fun dragAtMaxWidthLocksHorizontalCenter() {
        val spec = phoneSpec()
        val dragged = clampDraggedCardPosition(
            anchorRect = spec.maxCardRect,
            totalDx = 150f,
            totalDy = 40f,
            spec = spec,
        )

        assertEquals(spec.maxCardRect.left, dragged.left)
    }

    @Test
    fun restoreSavedCardRectPreservesValidCustomPositionAndSize() {
        val spec = phoneSpec()
        val custom = OverlayRectPx(
            left = spec.safeRect.left + 30,
            top = spec.safeRect.top + 80,
            width = 560,
            height = (560 * spec.aspect).toInt() + spec.chromeHeightPx,
        )

        assertEquals(custom, restoreSavedCardRect(custom, spec))
        assertEquals(spec.maxCardRect, restoreSavedCardRect(null, spec))
    }
}
