package com.pointlessapps.filman.config

import org.junit.Assert.assertEquals
import org.junit.Test

class DevicePerformanceTierTest {
    private val gb = 1024L * 1024 * 1024

    @Test
    fun `low ram flag always wins`() {
        assertEquals(
            DevicePerformanceTier.LOW,
            DevicePerformanceTier.classify(true, 4 * gb, 256),
        )
    }

    @Test
    fun `one gigabyte tv is low`() {
        assertEquals(
            DevicePerformanceTier.LOW,
            DevicePerformanceTier.classify(false, 1 * gb, 192),
        )
    }

    @Test
    fun `two gigabyte tv is medium and four gigabytes is high`() {
        assertEquals(
            DevicePerformanceTier.MEDIUM,
            DevicePerformanceTier.classify(false, 2 * gb, 192),
        )
        assertEquals(
            DevicePerformanceTier.HIGH,
            DevicePerformanceTier.classify(false, 4 * gb, 256),
        )
    }

    @Test
    fun `unknown total memory falls back to memory class`() {
        assertEquals(DevicePerformanceTier.LOW, DevicePerformanceTier.classify(false, 0, 64))
        assertEquals(DevicePerformanceTier.HIGH, DevicePerformanceTier.classify(false, 0, 256))
    }
}
