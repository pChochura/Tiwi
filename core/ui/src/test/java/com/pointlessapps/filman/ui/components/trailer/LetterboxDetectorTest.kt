package com.pointlessapps.filman.ui.components.trailer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LetterboxDetectorTest {
    private val black = 0xFF000000.toInt()
    private val bright = 0xFF8080A0.toInt()

    /** A [width]x[height] frame whose picture sits inside the given bars. */
    private fun frame(width: Int, height: Int, top: Int = 0, bottom: Int = 0, left: Int = 0, right: Int = 0) =
        IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            if (y < top || y >= height - bottom || x < left || x >= width - right) black else bright
        }

    @Test
    fun `no bars in a full frame`() {
        assertEquals(Letterbox.NONE, LetterboxDetector.detect(frame(160, 90), 160, 90))
    }

    @Test
    fun `finds a cinemascope letterbox`() {
        val result = LetterboxDetector.detect(frame(160, 90, top = 12, bottom = 12), 160, 90)!!

        assertEquals(24f / 90f, result.vertical, 0.001f)
        assertEquals(0f, result.horizontal, 0f)
        assertEquals(90f / 66f, result.scale, 0.001f)
    }

    @Test
    fun `finds a pillarbox`() {
        val result = LetterboxDetector.detect(frame(160, 90, left = 20, right = 20), 160, 90)!!

        assertEquals(0.25f, result.horizontal, 0.001f)
    }

    @Test
    fun `slightly uneven bars use the smaller one`() {
        val result = LetterboxDetector.detect(frame(160, 90, top = 11, bottom = 13), 160, 90)!!

        assertEquals(22f / 90f, result.vertical, 0.001f)
    }

    @Test
    fun `a dark area on one side is not a letterbox`() {
        val result = LetterboxDetector.detect(frame(160, 90, top = 20), 160, 90)!!

        assertEquals(0f, result.vertical, 0f)
    }

    @Test
    fun `a dark frame is unknown`() {
        assertNull(LetterboxDetector.detect(IntArray(160 * 90) { black }, 160, 90))
    }

    @Test
    fun `thin noise lines are ignored`() {
        val result = LetterboxDetector.detect(frame(160, 90, top = 1, bottom = 1), 160, 90)!!

        assertEquals(Letterbox.NONE, result)
    }

    @Test
    fun `scale is capped`() {
        assertEquals(Letterbox.MAX_SCALE, Letterbox(0.5f, 0f).scale, 0f)
    }
}
