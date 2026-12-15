package com.pointlessapps.filman.data.intro

/** What a [PlaybackVerdict] was based on. */
enum class FinishBasis { END, CREDITS, DIALOGUE, PERCENTAGE }

data class PlaybackVerdict(val finished: Boolean, val basis: FinishBasis)

/**
 * Decides whether the viewer has finished an episode or movie when playback is saved. The web twin
 * lives in web/src/data/api/watchCompletion.js; keep both in lockstep.
 *
 * In order of preference:
 *   1. the credits start reported by the services: finished from 30 s before the credits;
 *   2. the end of the last spoken subtitle line: finished from 30 s before it;
 *   3. the plain share of the runtime (95%).
 * Within 15 s of the end the video always counts as finished.
 */
object WatchCompletion {
    const val FINISH_PROXIMITY_MS = 30_000L
    const val END_REACHED_MS = 15_000L
    const val FALLBACK_FINISH_FRACTION = 0.95

    /** A credits start earlier than this before the last spoken line is not trusted (wrong release or bad data). */
    const val CREDITS_TRUST_MARGIN_MS = 120_000L

    /** Whether a service's credits start can be believed for this stream. Shared with the next-episode button. */
    fun isCreditsStartTrusted(creditsStartMs: Long?, durationMs: Long, lastDialogueEndMs: Long?): Boolean {
        if (creditsStartMs == null || creditsStartMs <= 0 || durationMs <= 0) return false
        if (creditsStartMs >= durationMs - 1_000L) return false
        if (lastDialogueEndMs != null && creditsStartMs < lastDialogueEndMs - CREDITS_TRUST_MARGIN_MS) return false
        return true
    }

    /**
     * @param lastDialogueEndMs `SubtitleTimeline.lastDialogueEndMs(durationMs)`, null without subtitles.
     * @return null when the runtime is unknown.
     */
    fun resolvePlaybackFinished(
        positionMs: Long,
        durationMs: Long,
        creditsStartMs: Long? = null,
        lastDialogueEndMs: Long? = null,
    ): PlaybackVerdict? {
        if (durationMs <= 0) return null
        if (positionMs >= durationMs - END_REACHED_MS) return PlaybackVerdict(true, FinishBasis.END)

        if (isCreditsStartTrusted(creditsStartMs, durationMs, lastDialogueEndMs)) {
            return PlaybackVerdict(positionMs >= creditsStartMs!! - FINISH_PROXIMITY_MS, FinishBasis.CREDITS)
        }
        if (lastDialogueEndMs != null) {
            return PlaybackVerdict(positionMs >= lastDialogueEndMs - FINISH_PROXIMITY_MS, FinishBasis.DIALOGUE)
        }
        return PlaybackVerdict(
            positionMs.toDouble() / durationMs >= FALLBACK_FINISH_FRACTION,
            FinishBasis.PERCENTAGE,
        )
    }
}
