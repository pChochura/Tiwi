package com.pointlessapps.filman.config

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build

/** What the hardware video decoders of this device can handle. */
object DeviceVideoCapabilities {
    private const val FULL_HD_HEIGHT = 1080

    /** Checked from the largest down. */
    private val largerSizes = listOf(3840 to 2160, 2560 to 1440)
    private val videoMimeTypes = setOf("video/avc", "video/hevc", "video/x-vnd.on2.vp9", "video/av01")

    /** Unlimited when the decoders cannot be inspected, so an unknown device keeps every source. */
    private val maxDecodableHeight: Int by lazy {
        runCatching(::computeMaxDecodableHeight).getOrDefault(Int.MAX_VALUE)
    }

    /** False when a video of this [height] would need a software decoder, which cannot keep up. */
    fun canDecode(height: Int): Boolean = height <= FULL_HD_HEIGHT || height <= maxDecodableHeight

    private fun computeMaxDecodableHeight(): Int {
        val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && isHardware(it) }
            .flatMap { codec ->
                codec.supportedTypes
                    .filter { it.lowercase() in videoMimeTypes }
                    .mapNotNull { codec.getCapabilitiesForType(it).videoCapabilities }
            }
        if (decoders.isEmpty()) return Int.MAX_VALUE
        return largerSizes
            .firstOrNull { (width, height) -> decoders.any { it.isSizeSupported(width, height) } }
            ?.second
            ?: FULL_HD_HEIGHT
    }

    private fun isHardware(codec: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            codec.isHardwareAccelerated
        } else {
            val name = codec.name.lowercase()
            !name.startsWith("omx.google.") && !name.startsWith("c2.android.")
        }
}
