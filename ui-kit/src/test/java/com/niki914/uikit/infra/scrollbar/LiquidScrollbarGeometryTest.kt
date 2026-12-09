package com.niki914.uikit.infra.scrollbar

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidScrollbarGeometryTest {

    private val density = Density(density = 2.0f)
    private val viewportHeightPx = 1000f
    private val trackHeightPx = 800f

    @Test
    fun `hidden when content fits within viewport without overscroll`() {
        val geometry = calculateThumbGeometry(
            viewportHeightPx = viewportHeightPx,
            contentHeightPx = 800f,
            scrollOffsetPx = 0f,
            maxScrollPx = 0f,
            overscrollOffsetPx = 0f,
            trackHeightPx = trackHeightPx,
            density = density,
        )

        assertFalse(geometry.isVisible)
    }

    @Test
    fun `in-bounds scroll correctly positions thumb between bounds`() {
        val contentHeightPx = 2000f
        val maxScrollPx = 1000f
        val expectedBaseLen = 400f

        val topGeometry = calculateThumbGeometry(
            viewportHeightPx = viewportHeightPx,
            contentHeightPx = contentHeightPx,
            scrollOffsetPx = 0f,
            maxScrollPx = maxScrollPx,
            overscrollOffsetPx = 0f,
            trackHeightPx = trackHeightPx,
            density = density,
        )
        assertTrue(topGeometry.isVisible)
        assertEquals(0f, topGeometry.topPx, 0.01f)
        assertEquals(expectedBaseLen, topGeometry.lengthPx, 0.01f)

        val midGeometry = calculateThumbGeometry(
            viewportHeightPx = viewportHeightPx,
            contentHeightPx = contentHeightPx,
            scrollOffsetPx = 500f,
            maxScrollPx = maxScrollPx,
            overscrollOffsetPx = 0f,
            trackHeightPx = trackHeightPx,
            density = density,
        )
        val expectedMidTop = 0.5f * (trackHeightPx - expectedBaseLen)
        assertEquals(expectedMidTop, midGeometry.topPx, 0.01f)
        assertEquals(expectedBaseLen, midGeometry.lengthPx, 0.01f)

        val bottomGeometry = calculateThumbGeometry(
            viewportHeightPx = viewportHeightPx,
            contentHeightPx = contentHeightPx,
            scrollOffsetPx = 1000f,
            maxScrollPx = maxScrollPx,
            overscrollOffsetPx = 0f,
            trackHeightPx = trackHeightPx,
            density = density,
        )
        val expectedBottomTop = trackHeightPx - expectedBaseLen
        assertEquals(expectedBottomTop, bottomGeometry.topPx, 0.01f)
        assertEquals(expectedBaseLen, bottomGeometry.lengthPx, 0.01f)
    }

    @Test
    fun `top overscroll pins top to zero and compresses bottom end upward`() {
        val contentHeightPx = 2000f
        val maxScrollPx = 1000f
        val baseLengthPx = 400f
        val overscrollPx = 100f

        val geometry = calculateThumbGeometry(
            viewportHeightPx = viewportHeightPx,
            contentHeightPx = contentHeightPx,
            scrollOffsetPx = 0f,
            maxScrollPx = maxScrollPx,
            overscrollOffsetPx = overscrollPx,
            trackHeightPx = trackHeightPx,
            density = density,
        )

        assertTrue(geometry.isVisible)
        assertEquals(0f, geometry.topPx, 0.01f)
        val expectedLen = baseLengthPx - overscrollPx * 0.38f
        assertEquals(expectedLen, geometry.lengthPx, 0.01f)
    }

    @Test
    fun `top overscroll clamps at min thumb length under extreme stretch`() {
        val contentHeightPx = 2000f
        val minLenPx = 18f * 2f
        val extremeOverscrollPx = 2000f

        val geometry = calculateThumbGeometry(
            viewportHeightPx = viewportHeightPx,
            contentHeightPx = contentHeightPx,
            scrollOffsetPx = 0f,
            maxScrollPx = 1000f,
            overscrollOffsetPx = extremeOverscrollPx,
            trackHeightPx = trackHeightPx,
            density = density,
        )

        assertEquals(0f, geometry.topPx, 0.01f)
        assertEquals(minLenPx, geometry.lengthPx, 0.01f)
    }

    @Test
    fun `bottom overscroll pins bottom to track edge and compresses top end downward`() {
        val contentHeightPx = 2000f
        val maxScrollPx = 1000f
        val baseLengthPx = 400f
        val overscrollPx = -100f

        val geometry = calculateThumbGeometry(
            viewportHeightPx = viewportHeightPx,
            contentHeightPx = contentHeightPx,
            scrollOffsetPx = maxScrollPx,
            maxScrollPx = maxScrollPx,
            overscrollOffsetPx = overscrollPx,
            trackHeightPx = trackHeightPx,
            density = density,
        )

        assertTrue(geometry.isVisible)
        val expectedLen = baseLengthPx - 100f * 0.38f
        assertEquals(expectedLen, geometry.lengthPx, 0.01f)
        val expectedTop = trackHeightPx - expectedLen
        assertEquals(expectedTop, geometry.topPx, 0.01f)
    }
}
