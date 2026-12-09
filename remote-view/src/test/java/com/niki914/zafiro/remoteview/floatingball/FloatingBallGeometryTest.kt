package com.niki914.zafiro.remoteview.floatingball

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingBallGeometryTest {

    @Test
    fun resolveDockSide_picksCloserEdge() {
        val screenWidth = 1080
        val cardWidth = 150

        assertEquals(
            DockSide.Left,
            FloatingBallGeometry.resolveDockSide(
                currentXPx = 100f,
                cardWidthPx = cardWidth,
                screenWidthPx = screenWidth
            ),
        )
        assertEquals(
            DockSide.Right,
            FloatingBallGeometry.resolveDockSide(
                currentXPx = 800f,
                cardWidthPx = cardWidth,
                screenWidthPx = screenWidth
            ),
        )
    }

    @Test
    fun computeCardStackOffsets_collapsed_stacksAtOriginWithCorrectZIndex() {
        val rightStack = FloatingBallGeometry.computeCardStackOffsets(DockSide.Right, progress = 0f)
        assertEquals(0f, rightStack.jumpX.value, 0.001f)
        assertEquals(0f, rightStack.stopX.value, 0.001f)
        assertEquals(0f, rightStack.minimizeX.value, 0.001f)
        assertEquals(3f, rightStack.minimizeZIndex, 0.001f)
        assertEquals(2f, rightStack.stopZIndex, 0.001f)
        assertEquals(1f, rightStack.jumpZIndex, 0.001f)

        val leftStack = FloatingBallGeometry.computeCardStackOffsets(DockSide.Left, progress = 0f)
        assertEquals(0f, leftStack.jumpX.value, 0.001f)
        assertEquals(0f, leftStack.stopX.value, 0.001f)
        assertEquals(0f, leftStack.minimizeX.value, 0.001f)
        assertEquals(3f, leftStack.jumpZIndex, 0.001f)
        assertEquals(2f, leftStack.stopZIndex, 0.001f)
        assertEquals(1f, leftStack.minimizeZIndex, 0.001f)
    }

    @Test
    fun computeCardStackOffsets_expanded_spreadsAcrossContentWidth() {
        val expanded = FloatingBallGeometry.computeCardStackOffsets(DockSide.Right, progress = 1f)
        assertEquals(0f, expanded.jumpX.value, 0.001f)
        assertEquals(FloatingBallTokens.buttonStepDp.value, expanded.stopX.value, 0.001f)
        assertEquals(FloatingBallTokens.buttonStepDp.value * 2f, expanded.minimizeX.value, 0.001f)

        val innerContentWidth =
            FloatingBallTokens.expandedWidthDp.value - 2 * FloatingBallTokens.cardPaddingDp.value
        val rightEdge = expanded.minimizeX.value + FloatingBallTokens.buttonDiameterDp.value
        assertEquals(innerContentWidth, rightEdge, 0.001f)
    }

    @Test
    fun computeCardStackOffsets_halfProgress_cardsSpreadUniformly() {
        val half = FloatingBallGeometry.computeCardStackOffsets(DockSide.Right, progress = 0.5f)
        assertEquals(0f, half.jumpX.value, 0.001f)
        assertEquals(FloatingBallTokens.buttonStepDp.value * 0.5f, half.stopX.value, 0.001f)
        assertEquals(FloatingBallTokens.buttonStepDp.value, half.minimizeX.value, 0.001f)

        val gap1 = half.stopX.value - half.jumpX.value
        val gap2 = half.minimizeX.value - half.stopX.value
        assertEquals(gap1, gap2, 0.001f)
    }

    @Test
    fun computeCardStackOffsets_clampsProgressOutOfBounds() {
        val clampedLower =
            FloatingBallGeometry.computeCardStackOffsets(DockSide.Right, progress = -0.5f)
        assertEquals(0f, clampedLower.stopX.value, 0.001f)

        val clampedUpper =
            FloatingBallGeometry.computeCardStackOffsets(DockSide.Right, progress = 1.5f)
        assertEquals(FloatingBallTokens.buttonStepDp.value, clampedUpper.stopX.value, 0.001f)
    }

    @Test
    fun calculateStableDockX_placesBallAtSafeDistanceOutsideSnapThreshold() {
        val screenWidth = 1080
        val ballWidth = 150
        val escapeDistance = 93

        val rightDockX = FloatingBallGeometry.calculateStableDockX(
            dockSide = DockSide.Right,
            screenWidthPx = screenWidth,
            ballWidthPx = ballWidth,
            escapeDistancePx = escapeDistance,
        )
        assertEquals(screenWidth - ballWidth - escapeDistance, rightDockX)

        val leftDockX = FloatingBallGeometry.calculateStableDockX(
            dockSide = DockSide.Left,
            screenWidthPx = screenWidth,
            ballWidthPx = ballWidth,
            escapeDistancePx = escapeDistance,
        )
        assertEquals(escapeDistance, leftDockX)
    }
}
