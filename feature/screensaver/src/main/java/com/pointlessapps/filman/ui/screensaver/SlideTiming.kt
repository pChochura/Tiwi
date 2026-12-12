package com.pointlessapps.filman.ui.screensaver

/** How long a slide stays on screen. */
internal object SlideTiming {
    /** A very popular title stays at least this many times longer than a regular one. */
    const val HOT_FACTOR = 2

    /** Upper bound of a slide that plays a trailer. */
    const val MAX_TRAILER_SLIDE_MS = 45_000L

    /**
     * @param baseMs duration of a regular slide
     * @param isHot a very popular title
     * @param trailerMs length of the trailer, when one plays on the slide
     */
    fun durationMs(baseMs: Long, isHot: Boolean, trailerMs: Long?): Long {
        val minimum = if (isHot) baseMs * HOT_FACTOR else baseMs
        val trailer = trailerMs?.takeIf { it > 0 }?.coerceAtMost(MAX_TRAILER_SLIDE_MS) ?: 0L
        return maxOf(minimum, trailer)
    }
}
