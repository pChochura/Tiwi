package com.pointlessapps.filman.data.intro

/**
 * The one place that decides where the end credits start. The result is a fixed time, never a question
 * about the line spoken right now, so nothing that depends on it can flicker between subtitles. The web
 * twin lives in web/src/data/api/creditsStart.js; keep both in lockstep.
 */
object CreditsStart {
    /** Credits starting earlier than this before the last spoken line are not trusted (wrong release or bad data). */
    const val TRUST_MARGIN_MS = 120_000L

    /** TheIntroDB is matched to the runtime; from this confidence on several viewers agreed (one alone gives 0.6). */
    const val AGREED_CONFIDENCE = 0.65

    /** A reported start may move this far to let the last lines before the credits finish. */
    const val ALIGN_TOLERANCE_MS = 15_000L
    private const val QUIET_MS = 10_000L

    private const val MOVIE_DIALOGUE_DELAY_MS = 2_000L
    private const val MOVIE_FALLBACK_REMAINING_MS = 120_000L
    private const val MOVIE_FALLBACK_FRACTION = 0.96

    /**
     * The credits start reported by a service, adjusted to the playing stream, or null when it cannot be
     * believed. Lines after an agreed start are lyrics or a post-credits scene, so they do not refute it.
     *
     * @param lastDialogueEndMs null when the subtitles are missing or unusable; [dialogue] is ignored then.
     */
    fun resolve(
        credits: CreditsSegment?,
        durationMs: Long,
        dialogue: List<DialogueRange>?,
        lastDialogueEndMs: Long?,
    ): Long? {
        val reported = credits?.startMs ?: return null
        if (reported <= 0 || reported >= durationMs - 1_000L) return null
        if (lastDialogueEndMs == null) return reported
        val startMs = afterLastLines(reported, dialogue.orEmpty())
        val isAgreed = credits.source == IntroSource.THE_INTRO_DB &&
            (credits.confidence ?: 0.0) >= AGREED_CONFIDENCE
        if (!isAgreed && startMs < lastDialogueEndMs - TRUST_MARGIN_MS) return null
        return startMs.coerceAtMost(durationMs - 1_000L)
    }

    /** End of the lines running at [startMs] when a quiet stretch follows soon, otherwise [startMs]. */
    private fun afterLastLines(startMs: Long, dialogue: List<DialogueRange>): Long {
        var quietFrom = startMs
        for (range in dialogue.sortedBy { it.startMs }) {
            if (range.endMs <= quietFrom) continue
            if (range.startMs >= quietFrom + QUIET_MS) break
            quietFrom = range.endMs
            if (quietFrom - startMs > ALIGN_TOLERANCE_MS) return startMs
        }
        return quietFrom
    }

    /**
     * When the recommendations replace the credits of a title without a next episode.
     *
     * @param creditsStartMs the result of [resolve].
     */
    fun recommendationsStartMs(creditsStartMs: Long?, lastDialogueEndMs: Long?, durationMs: Long): Long = when {
        creditsStartMs != null -> creditsStartMs
        lastDialogueEndMs != null -> (lastDialogueEndMs + MOVIE_DIALOGUE_DELAY_MS).coerceAtMost(durationMs - 1_000L)
        else -> minOf(durationMs - MOVIE_FALLBACK_REMAINING_MS, (durationMs * MOVIE_FALLBACK_FRACTION).toLong())
            .coerceAtLeast(durationMs / 2)
    }
}
