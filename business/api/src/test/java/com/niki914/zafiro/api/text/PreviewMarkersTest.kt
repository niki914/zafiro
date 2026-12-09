package com.niki914.zafiro.api.text

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewMarkersTest {

    @Test
    fun strip_removesMarkerRunsAndKeepsTheWords() {
        assertEquals("核心原理：在内核", PreviewMarkers.strip("核心原理：**在内核"))
    }

    @Test
    fun strip_keepsMinusAndPipe() {
        assertEquals("a-b | c", PreviewMarkers.strip("a-b | c"))
    }
}
