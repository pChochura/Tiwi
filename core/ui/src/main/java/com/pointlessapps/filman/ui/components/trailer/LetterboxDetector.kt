package com.pointlessapps.filman.ui.components.trailer

import kotlin.math.abs

/**
 * Black bars baked into a video frame, as the share of the frame they take: [vertical] is the top
 * and bottom bars together (letterbox), [horizontal] the left and right ones (pillarbox).
 */
data class Letterbox(val vertical: Float, val horizontal: Float) {
    /** Zoom that pushes the bars out of a view showing the whole frame. */
    val scale: Float
        get() = maxOf(1f / (1f - vertical), 1f / (1f - horizontal)).coerceAtMost(MAX_SCALE)

    companion object {
        val NONE = Letterbox(0f, 0f)

        /** Larger bars are a dark scene rather than a letterbox, and are not cropped. */
        const val MAX_SCALE = 1.6f
    }
}

/**
 * Finds black bars in a small ARGB copy of a frame. Pure, so it can be tested without a player.
 */
internal object LetterboxDetector {
    /** Brightest pixel a bar row may contain (0–255), allowing for compression noise. */
    private const val BAR_MAX_LUMA = 28

    /** Bars smaller than this share of the frame are left alone. */
    private const val MIN_BAR_SHARE = 0.02f

    /** Bars on opposite sides may differ by this share of the frame (encoders are not exact). */
    private const val MAX_ASYMMETRY = 0.04f

    /**
     * Returns null when the frame is too dark to tell, for example a black title card, so the
     * caller keeps its previous estimate.
     */
    fun detect(pixels: IntArray, width: Int, height: Int): Letterbox? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val rowDark = BooleanArray(height) { y -> isDarkLine(pixels, start = y * width, step = 1, count = width) }
        val columnDark = BooleanArray(width) { x -> isDarkLine(pixels, start = x, step = width, count = height) }

        val top = rowDark.leadingTrue()
        val bottom = rowDark.reversedArray().leadingTrue()
        val left = columnDark.leadingTrue()
        val right = columnDark.reversedArray().leadingTrue()
        // A frame with too little picture left is a dark scene, not a letterbox.
        if (top + bottom > height * 0.6f || left + right > width * 0.6f) return null

        return Letterbox(
            vertical = bars(top, bottom, height),
            horizontal = bars(left, right, width),
        )
    }

    private fun bars(start: Int, end: Int, size: Int): Float {
        val first = start.toFloat() / size
        val second = end.toFloat() / size
        if (minOf(first, second) < MIN_BAR_SHARE) return 0f
        if (abs(first - second) > MAX_ASYMMETRY) return 0f
        return 2 * minOf(first, second)
    }

    private fun isDarkLine(pixels: IntArray, start: Int, step: Int, count: Int): Boolean {
        var index = start
        repeat(count) {
            if (luma(pixels[index]) > BAR_MAX_LUMA) return false
            index += step
        }
        return true
    }

    private fun luma(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    private fun BooleanArray.leadingTrue(): Int {
        var count = 0
        while (count < size && this[count]) count++
        return count
    }
}
