package com.pointlessapps.filman.data.intro

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** A stretch of spoken dialogue in the video time domain (subtitle offset and fps scale already applied). */
data class DialogueRange(val startMs: Long, val endMs: Long)

/** The jump the user made to skip an intro, remembered for the other episodes of the show. */
@Serializable
data class LearnedIntroEntry(
    val startMs: Long,
    val durationMs: Long,
    val misses: Int = 0,
    val confirmed: Boolean = false,
    val updatedAt: Long = 0L,
)

/**
 * Fallback for episodes no service knows: remember the jump the user made to skip an intro and offer
 * the same jump near the same timestamp in the next episodes. The web twin lives in
 * web/src/data/api/introMemory.js; keep both in lockstep.
 */
object IntroMemory {
    const val LEARN_MIN_JUMP_MS = 15_000L
    const val LEARN_MAX_JUMP_MS = 180_000L

    /** The intro must have started in the first part of the episode, never near the credits. */
    const val LEARN_MAX_START_FRACTION = 0.5
    const val MAX_LEARNED_MISSES = 2
    const val SHOW_LEAD_MS = 10_000L

    /** The skip button appears this long before an intro reported by a service or snapped to subtitles. */
    const val SERVICE_SHOW_LEAD_MS = 5_000L
    const val SNAP_LENGTH_TOLERANCE_MS = 10_000L
    const val SNAP_END_LEAD_MS = 500L
    const val ALIGN_EDGE_TOLERANCE_MS = 8_000L
    private const val MIN_TOLERANCE_MS = 45_000L
    private const val MAX_TOLERANCE_MS = 120_000L
    private const val TOLERANCE_FRACTION = 0.15
    private const val MIN_SNAP_FRACTION = 0.6

    /** A forward seek that looks like skipping an intro: 15 s to 3 min, starting in the first half. */
    fun isIntroSeekCandidate(fromMs: Long, toMs: Long, durationMs: Long): Boolean {
        val jump = toMs - fromMs
        if (jump < LEARN_MIN_JUMP_MS || jump > LEARN_MAX_JUMP_MS) return false
        if (fromMs < 0) return false
        if (durationMs > 0 && fromMs > durationMs * LEARN_MAX_START_FRACTION) return false
        return true
    }

    /** How far the intro may drift from the remembered start: 45 s, or 15% of the start, at most 2 min. */
    fun learnedToleranceMs(startMs: Long): Long =
        min(MAX_TOLERANCE_MS, max(MIN_TOLERANCE_MS, (startMs * TOLERANCE_FRACTION).roundToLong()))

    fun createLearnedEntry(
        fromMs: Long,
        toMs: Long,
        now: Long = System.currentTimeMillis(),
    ) = LearnedIntroEntry(
        startMs = max(0L, fromMs),
        durationMs = toMs - fromMs,
        misses = 0,
        confirmed = false,
        updatedAt = now,
    )

    /** Whether a seek is close enough to a remembered entry to count as a correction of it. */
    fun isNearLearnedEntry(entry: LearnedIntroEntry?, fromMs: Long): Boolean =
        entry != null && abs(fromMs - entry.startMs) <= learnedToleranceMs(entry.startMs)

    /** Stretches between spoken lines (and before the first one), in effective playback time. */
    fun dialogueGaps(dialogue: List<DialogueRange>?): List<DialogueRange> {
        if (dialogue.isNullOrEmpty()) return emptyList()
        val gaps = mutableListOf<DialogueRange>()
        var previousEnd = 0L
        for (range in dialogue.sortedBy { it.startMs }) {
            if (range.startMs > previousEnd) gaps += DialogueRange(previousEnd, range.startMs)
            previousEnd = max(previousEnd, range.endMs)
        }
        return gaps
    }

    /**
     * Looks for a stretch without spoken lines (music over the title sequence) that starts near the
     * remembered start and is about as long as the remembered duration. Returns its bounds or null.
     */
    fun snapToSubtitleGap(dialogue: List<DialogueRange>?, entry: LearnedIntroEntry): DialogueRange? {
        val tolerance = learnedToleranceMs(entry.startMs)
        var best: DialogueRange? = null
        var bestError = Long.MAX_VALUE
        for (gap in dialogueGaps(dialogue)) {
            val length = gap.endMs - gap.startMs
            if (length < entry.durationMs * MIN_SNAP_FRACTION) continue
            if (abs(gap.startMs - entry.startMs) > tolerance) continue
            val lengthError = abs(length - entry.durationMs)
            if (lengthError > SNAP_LENGTH_TOLERANCE_MS) continue
            if (best == null || lengthError < bestError) {
                best = DialogueRange(gap.startMs, gap.endMs - SNAP_END_LEAD_MS)
                bestError = lengthError
            }
        }
        return best
    }

    /**
     * Aligns a service timestamp to the playing stream. The (already aligned) subtitle timeline is the
     * reference: nobody speaks during the intro, so when the segment runs up to 8 s into the lines next to
     * the matching gap, the whole segment moves into the gap. A segment that already fits is left alone:
     * silence around the intro belongs to the scenes, not to the intro.
     */
    fun alignSegmentToSubtitles(segment: IntroSegment, dialogue: List<DialogueRange>?): IntroSegment {
        val length = segment.endMs - segment.startMs
        var best: DialogueRange? = null
        var bestOverlap = Long.MIN_VALUE
        for (gap in dialogueGaps(dialogue)) {
            if (gap.endMs - gap.startMs < length * MIN_SNAP_FRACTION) continue
            val overlap = min(gap.endMs, segment.endMs) - max(gap.startMs, segment.startMs)
            if (overlap < length * MIN_SNAP_FRACTION) continue
            if (overlap > bestOverlap) {
                best = gap
                bestOverlap = overlap
            }
        }
        if (best == null) return segment
        val gapStartMs = best.startMs
        val gapEndMs = best.endMs - SNAP_END_LEAD_MS
        val early = gapStartMs - segment.startMs
        val late = segment.endMs - gapEndMs
        var startMs = segment.startMs
        var endMs = segment.endMs
        if (early in 1..ALIGN_EDGE_TOLERANCE_MS) {
            startMs = gapStartMs
            if (late <= 0) endMs = min(segment.endMs + early, gapEndMs)
        }
        if (late in 1..ALIGN_EDGE_TOLERANCE_MS) {
            endMs = gapEndMs
            if (early <= 0) startMs = max(segment.startMs - late, gapStartMs)
        }
        if (endMs - startMs < IntroParsers.MIN_INTRO_MS) return segment
        if (startMs == segment.startMs && endMs == segment.endMs) return segment
        return segment.copy(startMs = startMs, endMs = endMs)
    }

    /**
     * Turns a remembered entry into the segment to offer in this episode. With a subtitle timeline the
     * bounds snap to the matching gap; otherwise the raw remembered jump is used and the button only
     * appears shortly before the remembered start.
     */
    fun resolveLearnedSegment(
        entry: LearnedIntroEntry?,
        dialogue: List<DialogueRange>?,
        durationMs: Long = 0,
    ): IntroSegment? {
        if (entry == null ||
            entry.durationMs < IntroParsers.MIN_INTRO_MS ||
            entry.durationMs > IntroParsers.MAX_INTRO_MS
        ) {
            return null
        }
        val snapped = snapToSubtitleGap(dialogue, entry)
        val startMs = snapped?.startMs ?: entry.startMs
        val endMs = snapped?.endMs ?: (entry.startMs + entry.durationMs)
        if (durationMs > 0 && endMs > durationMs) return null
        return IntroSegment(
            startMs = startMs,
            endMs = endMs,
            source = IntroSource.LEARNED,
            confidence = null,
            snapped = snapped != null,
        )
    }

    /** Whether the skip button is shown at [positionMs] for [segment]. */
    fun isIntroButtonVisible(segment: IntroSegment?, positionMs: Long): Boolean {
        if (segment == null) return false
        val lead = if (segment.source == IntroSource.LEARNED && !segment.snapped) SHOW_LEAD_MS else SERVICE_SHOW_LEAD_MS
        return positionMs >= segment.startMs - lead && positionMs < segment.endMs - 2_000L
    }

    /** Entry after the user ignored the prompt; null once it has been ignored too often. */
    fun registerLearnedMiss(entry: LearnedIntroEntry?): LearnedIntroEntry? {
        if (entry == null) return null
        val misses = entry.misses + 1
        return if (misses >= MAX_LEARNED_MISSES) null else entry.copy(misses = misses)
    }

    fun registerLearnedAccept(
        entry: LearnedIntroEntry?,
        now: Long = System.currentTimeMillis(),
    ): LearnedIntroEntry? =
        entry?.copy(misses = 0, confirmed = true, updatedAt = now)

    /** The entry for [season], or the most recently used entry of another season of the same show. */
    fun pickLearnedEntry(showEntries: Map<String, LearnedIntroEntry>?, season: Int?): LearnedIntroEntry? {
        if (showEntries.isNullOrEmpty()) return null
        season?.let { showEntries[it.toString()] }?.let { return it }
        return showEntries.values.maxByOrNull { it.updatedAt }
    }
}
