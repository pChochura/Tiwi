package com.pointlessapps.filman.player.lektor.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavDurationEstimatorTest {
    @Test
    fun `reads RIFF WAV duration from header`() {
        val wav = ByteArray(44).apply {
            System.arraycopy("RIFF".toByteArray(), 0, this, 0, 4)
            System.arraycopy("WAVE".toByteArray(), 0, this, 8, 4)
            val header = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
            header.putInt(28, 44100)
            header.putInt(40, 88200)
        }

        assertEquals(2000L, WavDurationEstimator.getDurationMs(wav))
    }

    @Test
    fun `rejects non WAV data`() {
        assertTrue(WavDurationEstimator.getDurationMs(ByteArray(44)) <= 0L)
    }
}
