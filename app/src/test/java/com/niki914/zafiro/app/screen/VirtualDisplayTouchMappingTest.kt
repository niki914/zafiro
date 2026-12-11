package com.niki914.zafiro.app.screen

import org.junit.Assert.assertEquals
import org.junit.Test

class VirtualDisplayTouchMappingTest {

    @Test
    fun portraitFrameScalesDirectly() {
        val (x, y) = mapPointToVirtualDisplay(
            x = 145f,
            y = 322f,
            viewWidthPx = 290f,
            viewHeightPx = 644f,
            virtualWidthPx = 1080f,
            virtualHeightPx = 2400f,
        )

        assertEquals(540f, x, DELTA)
        assertEquals(1200f, y, DELTA)
    }

    @Test
    fun landscapeFrameUnrotatesBeforeScaling() {
        fun map(x: Float, y: Float) = mapPointToVirtualDisplay(
            x = x,
            y = y,
            viewWidthPx = 290f,
            viewHeightPx = 644f,
            virtualWidthPx = 2400f,
            virtualHeightPx = 1080f,
        )

        assertEquals(0f to 0f, map(290f, 0f))
        assertEquals(2400f to 1080f, map(0f, 644f))
        assertEquals(0f to 1080f, map(0f, 0f))
        assertEquals(1200f to 540f, map(145f, 322f))
    }

    private companion object {
        const val DELTA = 0.01f
    }
}
