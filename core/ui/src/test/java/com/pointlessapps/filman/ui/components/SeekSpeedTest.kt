package com.pointlessapps.filman.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekSpeedTest {
    @Test
    fun `scrub speed grows with the hold time`() {
        assertEquals(30_000L, scrubSpeedMsPerSecond(0))
        assertEquals(60_000L, scrubSpeedMsPerSecond(1_500))
        assertEquals(120_000L, scrubSpeedMsPerSecond(3_000))
        assertEquals(300_000L, scrubSpeedMsPerSecond(6_000))
        assertTrue(scrubSpeedMsPerSecond(6_000) > scrubSpeedMsPerSecond(500))
    }
}
