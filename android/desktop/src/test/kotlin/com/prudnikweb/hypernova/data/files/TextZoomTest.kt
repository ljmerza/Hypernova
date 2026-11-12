package com.prudnikweb.hypernova.data.files

import kotlin.test.Test
import kotlin.test.assertEquals

class TextZoomTest {
    @Test
    fun clampTextZoomKeepsTheRange() {
        assertEquals(0.7f, TextZoomMin)
        assertEquals(2f, TextZoomMax)
        assertEquals(1f, clampTextZoom(1f))
        assertEquals(1.37f, clampTextZoom(1.37f))
        assertEquals(0.7f, clampTextZoom(0.7f))
        assertEquals(2f, clampTextZoom(2f))
        assertEquals(0.7f, clampTextZoom(0.69f))
        assertEquals(0.7f, clampTextZoom(0f))
        assertEquals(0.7f, clampTextZoom(-3f))
        assertEquals(2f, clampTextZoom(2.01f))
        assertEquals(2f, clampTextZoom(50f))
        assertEquals(1f, clampTextZoom(Float.NaN))
        assertEquals(1f, clampTextZoom(Float.POSITIVE_INFINITY))
        assertEquals(1f, clampTextZoom(Float.NEGATIVE_INFINITY))
    }
}
