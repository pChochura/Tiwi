package com.pointlessapps.filman.ui.screensaver

import org.junit.Assert.assertEquals
import org.junit.Test

class SlideTimingTest {
    @Test
    fun `regular slide uses the base duration`() {
        assertEquals(10_000L, SlideTiming.durationMs(10_000L, isHot = false, trailerMs = null))
    }

    @Test
    fun `regular slide follows its trailer`() {
        assertEquals(30_000L, SlideTiming.durationMs(10_000L, isHot = false, trailerMs = 30_000L))
        assertEquals(45_000L, SlideTiming.durationMs(10_000L, isHot = false, trailerMs = 90_000L))
    }

    @Test
    fun `hot slide without trailer is twice as long`() {
        assertEquals(20_000L, SlideTiming.durationMs(10_000L, isHot = true, trailerMs = null))
    }

    @Test
    fun `hot slide follows a longer trailer`() {
        assertEquals(35_000L, SlideTiming.durationMs(10_000L, isHot = true, trailerMs = 35_000L))
    }

    @Test
    fun `trailer length is capped`() {
        assertEquals(45_000L, SlideTiming.durationMs(10_000L, isHot = true, trailerMs = 150_000L))
    }

    @Test
    fun `short trailer does not shorten the extended slide`() {
        assertEquals(20_000L, SlideTiming.durationMs(10_000L, isHot = true, trailerMs = 12_000L))
    }

    @Test
    fun `unknown trailer length is ignored`() {
        assertEquals(20_000L, SlideTiming.durationMs(10_000L, isHot = true, trailerMs = 0L))
    }
}
