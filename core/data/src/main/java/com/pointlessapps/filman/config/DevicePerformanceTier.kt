package com.pointlessapps.filman.config

import android.app.ActivityManager
import android.content.Context

/**
 * Coarse device class used to scale buffers, decoded video size and image memory.
 * Derived once from RAM and the platform low-RAM flag, which is what Android TV devices expose.
 */
enum class DevicePerformanceTier {
    LOW,
    MEDIUM,
    HIGH,
    ;

    val isLow: Boolean get() = this == LOW

    companion object {
        @Volatile
        private var cached: DevicePerformanceTier? = null

        fun of(context: Context): DevicePerformanceTier =
            cached ?: synchronized(this) {
                cached ?: runCatching { compute(context.applicationContext) }
                    .getOrDefault(MEDIUM)
                    .also { cached = it }
            }

        private fun compute(context: Context): DevicePerformanceTier {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return MEDIUM
            val memoryInfo = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
            return classify(
                isLowRamDevice = manager.isLowRamDevice,
                totalRamBytes = memoryInfo.totalMem,
                memoryClassMb = manager.memoryClass,
            )
        }

        internal fun classify(
            isLowRamDevice: Boolean,
            totalRamBytes: Long,
            memoryClassMb: Int,
        ): DevicePerformanceTier = when {
            isLowRamDevice || totalRamBytes in 1 until LOW_RAM_BYTES || memoryClassMb < LOW_MEMORY_CLASS_MB -> LOW
            totalRamBytes in 1 until MEDIUM_RAM_BYTES -> MEDIUM
            else -> HIGH
        }

        private const val LOW_RAM_BYTES = 1_700L * 1024 * 1024
        private const val MEDIUM_RAM_BYTES = 3_000L * 1024 * 1024
        private const val LOW_MEMORY_CLASS_MB = 96
    }
}
