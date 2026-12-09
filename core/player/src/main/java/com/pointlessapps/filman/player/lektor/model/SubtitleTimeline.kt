package com.pointlessapps.filman.player.lektor.model

/**
 * Manages transformed subtitle cues taking into account timing shift (offsetMs) and FPS scaling.
 *
 * Effective cue display window:
 * [startMs * fpsScale + offsetMs, endMs * fpsScale + offsetMs]
 */
data class SubtitleTimeline(
    val cues: List<SubtitleCue> = emptyList(),
    val offsetMs: Int = 0,
    val fpsScale: Double = 1.0,
) {
    // Cues ordered by start time, so lookups are a binary search instead of a full scan.
    private val sortedCues: List<SubtitleCue> by lazy(LazyThreadSafetyMode.NONE) {
        var sorted = true
        for (i in 1 until cues.size) {
            if (cues[i].startMs < cues[i - 1].startMs) {
                sorted = false
                break
            }
        }
        if (sorted) cues else cues.sortedBy { it.startMs }
    }

    private val maxDurationMs: Long by lazy(LazyThreadSafetyMode.NONE) {
        cues.maxOfOrNull { (it.endMs - it.startMs).coerceAtLeast(0L) } ?: 0L
    }

    private fun toCueTime(positionMs: Long): Long =
        ((positionMs - offsetMs).toDouble() / fpsScale.coerceAtLeast(0.001)).toLong()

    /** Index of the first cue starting after [cueTime], i.e. the count of cues starting at or before it. */
    private fun upperBound(cueTime: Long): Int {
        var low = 0
        var high = sortedCues.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sortedCues[mid].startMs <= cueTime) low = mid + 1 else high = mid
        }
        return low
    }

    /**
     * Finds active cues at the given playback position in milliseconds.
     */
    fun activeCuesAt(positionMs: Long): List<SubtitleCue> {
        if (cues.isEmpty()) return emptyList()
        // Reverse transform positionMs to original cue time domain:
        // cueTime = (positionMs - offsetMs) / fpsScale
        val targetCueTime = toCueTime(positionMs)
        var result: ArrayList<SubtitleCue>? = null
        var i = upperBound(targetCueTime) - 1
        while (i >= 0) {
            val cue = sortedCues[i]
            if (cue.startMs < targetCueTime - maxDurationMs) break
            if (targetCueTime <= cue.endMs) {
                if (result == null) result = ArrayList(2)
                result.add(cue)
            }
            i--
        }
        return result?.also { it.reverse() } ?: emptyList()
    }

    /**
     * Earliest playback position (in the video time domain) after [positionMs] at which the set of
     * active cues changes, or null when nothing changes anymore.
     */
    fun nextChangeAfter(positionMs: Long): Long? {
        if (cues.isEmpty()) return null
        val targetCueTime = toCueTime(positionMs)
        var next = Long.MAX_VALUE
        val nextStartIndex = upperBound(targetCueTime)
        if (nextStartIndex < sortedCues.size) next = sortedCues[nextStartIndex].startMs
        var i = nextStartIndex - 1
        while (i >= 0) {
            val cue = sortedCues[i]
            if (cue.startMs < targetCueTime - maxDurationMs) break
            if (targetCueTime <= cue.endMs) next = minOf(next, cue.endMs + 1)
            i--
        }
        if (next == Long.MAX_VALUE) return null
        return (next * fpsScale.coerceAtLeast(0.001)).toLong() + offsetMs + 1
    }

    /**
     * Converts a cue's display start time in video domain.
     */
    fun displayStartMs(cue: SubtitleCue): Long {
        return (cue.startMs * fpsScale).toLong() + offsetMs
    }

    /**
     * Converts a cue's display end time in video domain.
     */
    fun displayEndMs(cue: SubtitleCue): Long {
        return (cue.endMs * fpsScale).toLong() + offsetMs
    }

    fun isDialogueCue(cue: SubtitleCue): Boolean {
        val clean = cue.text
            .replace(HTML_TAG_REGEX, "")
            .replace(STYLE_TAG_REGEX, "")
            .replace(BRACKETED_REGEX, "")
            .replace(MUSIC_SYMBOLS_REGEX, "")
            .trim()
        if (clean.isBlank()) return false
        return !METADATA_OR_CREDITS_REGEX.containsMatchIn(cue.text)
    }

    /**
     * Returns the display end time of the last spoken dialogue cue, or null if none is found
     * within a plausible end-of-media window (>= 70% of duration).
     */
    fun lastDialogueEndMs(durationMs: Long): Long? {
        if (cues.isEmpty() || durationMs <= 30_000L) return null

        val lastCue = cues.asReversed().firstOrNull { isDialogueCue(it) } ?: return null
        val effectiveEndMs = displayEndMs(lastCue)

        val minWindow = (durationMs * 0.70).toLong()
        if (effectiveEndMs !in minWindow..durationMs) {
            return null
        }

        return effectiveEndMs
    }

    /**
     * Estimates when dialogue finishes and end credits start.
     * Returns null if dialogue end cannot be reliably determined.
     */
    fun detectDialogueEndMs(durationMs: Long): Long? {
        val effectiveEndMs = lastDialogueEndMs(durationMs) ?: return null
        if (effectiveEndMs > (durationMs * 0.995).toLong()) {
            return null
        }
        return (effectiveEndMs + 2_000L).coerceAtMost(durationMs - 1_000L)
    }

    /**
     * Checks if spoken dialogue is actively occurring at the given position.
     */
    fun hasSpokenDialogueAt(positionMs: Long): Boolean {
        return activeCuesAt(positionMs).any { isDialogueCue(it) }
    }

    companion object {
        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private val STYLE_TAG_REGEX = Regex("\\{[^}]+\\}")
        private val BRACKETED_REGEX = Regex("[\\[(][^\\])]*[\\])]")
        private val MUSIC_SYMBOLS_REGEX = Regex("[♪♫#*]")
        private val METADATA_OR_CREDITS_REGEX = Regex(
            "(?i)(?:napisy|tłumaczenie|tlumaczenie|synchro|korekta|redakcja|wersja\\s+polska|dystrybucja|transkrypcja|dialogi|opensubtitles|subtitles\\s+by|translated\\s+by|sync(?:ed)?\\s+by|ripped\\s+by|encoded\\s+by|created\\s+by|addic7ed|podnapisi|yify|hatak|grupahatak|animesub|tvseries|dvdrip|web-dl|bluray|x264|x265|1080p|720p|https?://|www\\.|\\.com|\\.org|\\.pl|\\.net)",
        )
    }

    /**
     * Returns an updated timeline with a modified time shift in milliseconds.
     */
    fun withOffset(newOffsetMs: Int): SubtitleTimeline = copy(offsetMs = newOffsetMs)

    /**
     * Returns an updated timeline with a modified FPS scaling ratio (e.g. 25.0 / 23.976).
     */
    fun withFpsScale(newFpsScale: Double): SubtitleTimeline = copy(fpsScale = newFpsScale)
}
