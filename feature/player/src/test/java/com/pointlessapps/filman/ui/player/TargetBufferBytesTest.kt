package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.config.DevicePerformanceTier
import org.junit.Assert.assertEquals
import org.junit.Test

class TargetBufferBytesTest {
    private val mb = 1024 * 1024

    @Test
    fun `uses the tier budget when the heap is large enough`() {
        assertEquals(24 * mb, targetBufferBytes(DevicePerformanceTier.LOW, 256L * mb))
        assertEquals(96 * mb, targetBufferBytes(DevicePerformanceTier.MEDIUM, 384L * mb))
        assertEquals(192 * mb, targetBufferBytes(DevicePerformanceTier.HIGH, 1024L * mb))
    }

    @Test
    fun `never takes more than a third of the heap`() {
        assertEquals(64 * mb, targetBufferBytes(DevicePerformanceTier.HIGH, 192L * mb))
    }
}
