package com.pointlessapps.filman.player.lektor.controller

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object WavDurationEstimator {
    fun getDurationMs(audio: ByteArray): Long {
        if (audio.size < 44) return 0L
        if (!audio.sliceArray(0..3).contentEquals(byteArrayOf(0x52, 0x49, 0x46, 0x46))) return 0L
        if (!audio.sliceArray(8..11).contentEquals(byteArrayOf(0x57, 0x41, 0x56, 0x45))) return 0L

        val header = ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN)
        val byteRate = header.getInt(28).toLong()
        val dataSize = header.getInt(40).toLong() and 0xffffffffL
        if (byteRate <= 0L) return 0L
        return dataSize * 1000L / byteRate
    }
}
