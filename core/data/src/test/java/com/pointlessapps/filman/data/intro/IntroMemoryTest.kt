package com.pointlessapps.filman.data.intro

import com.pointlessapps.filman.data.intro.IntroMemory.createLearnedEntry
import com.pointlessapps.filman.data.intro.IntroMemory.isIntroButtonVisible
import com.pointlessapps.filman.data.intro.IntroMemory.isIntroSeekCandidate
import com.pointlessapps.filman.data.intro.IntroMemory.isNearLearnedEntry
import com.pointlessapps.filman.data.intro.IntroMemory.learnedToleranceMs
import com.pointlessapps.filman.data.intro.IntroMemory.pickLearnedEntry
import com.pointlessapps.filman.data.intro.IntroMemory.registerLearnedAccept
import com.pointlessapps.filman.data.intro.IntroMemory.registerLearnedMiss
import com.pointlessapps.filman.data.intro.IntroMemory.resolveLearnedSegment
import com.pointlessapps.filman.data.intro.IntroMemory.snapToSubtitleGap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val DURATION = 2_700_000L

class IntroMemoryTest {
    @Test
    fun `accepts a forward jump of 15 s to 3 min early in the episode`() {
        assertTrue(isIntroSeekCandidate(60_000, 120_000, DURATION))
        assertTrue(isIntroSeekCandidate(400_000, 470_000, DURATION))
    }

    @Test
    fun `rejects short, long, backward and late jumps`() {
        assertFalse(isIntroSeekCandidate(60_000, 70_000, DURATION))
        assertFalse(isIntroSeekCandidate(60_000, 300_000, DURATION))
        assertFalse(isIntroSeekCandidate(120_000, 60_000, DURATION))
        assertFalse(isIntroSeekCandidate(2_000_000, 2_060_000, DURATION))
    }

    @Test
    fun `tolerance is 45 s, or 15 percent of the start, capped at 2 min`() {
        assertEquals(45_000L, learnedToleranceMs(0))
        assertEquals(45_000L, learnedToleranceMs(200_000))
        assertEquals(60_000L, learnedToleranceMs(400_000))
        assertEquals(120_000L, learnedToleranceMs(2_000_000))
    }

    @Test
    fun `recognises a seek near an entry`() {
        val entry = createLearnedEntry(100_000, 160_000)
        assertEquals(60_000L, entry.durationMs)
        assertTrue(isNearLearnedEntry(entry, 130_000))
        assertFalse(isNearLearnedEntry(entry, 400_000))
        assertFalse(isNearLearnedEntry(null, 130_000))
    }

    @Test
    fun `forgets an entry after two ignored prompts and resets on accept`() {
        val entry = createLearnedEntry(100_000, 160_000)
        val once = registerLearnedMiss(entry)!!
        assertEquals(1, once.misses)
        assertNull(registerLearnedMiss(once))
        val accepted = registerLearnedAccept(once, 5)!!
        assertEquals(0, accepted.misses)
        assertTrue(accepted.confirmed)
        assertEquals(5L, accepted.updatedAt)
    }

    @Test
    fun `falls back to the latest entry of another season`() {
        val entries = mapOf(
            "1" to LearnedIntroEntry(100, 60_000, updatedAt = 1),
            "2" to LearnedIntroEntry(200, 60_000, updatedAt = 9),
        )
        assertEquals(100L, pickLearnedEntry(entries, 1)!!.startMs)
        assertEquals(200L, pickLearnedEntry(entries, 3)!!.startMs)
        assertNull(pickLearnedEntry(null, 1))
    }

    // Spoken lines, then ~65 s of music (no lines) starting at 98 s, then speech again.
    private val dialogue = listOf(
        DialogueRange(5_000, 8_000),
        DialogueRange(90_000, 98_000),
        DialogueRange(163_000, 166_000),
        DialogueRange(170_000, 174_000),
    )
    private val entry = createLearnedEntry(100_000, 160_000)

    @Test
    fun `snaps to the matching music gap`() {
        assertEquals(DialogueRange(98_000, 162_500), snapToSubtitleGap(dialogue, entry))
    }

    @Test
    fun `does not snap when the gap length differs by more than 10 s`() {
        val tooLong = listOf(DialogueRange(90_000, 98_000), DialogueRange(190_000, 195_000))
        assertNull(snapToSubtitleGap(tooLong, entry))
    }

    @Test
    fun `does not snap to a gap far from the remembered start`() {
        val farAway = listOf(
            DialogueRange(1_000, 2_000),
            DialogueRange(800_000, 810_000),
            DialogueRange(865_000, 870_000),
        )
        assertNull(snapToSubtitleGap(farAway, entry))
    }

    @Test
    fun `no dialogue means no snapping`() {
        assertNull(snapToSubtitleGap(null, entry))
        assertNull(snapToSubtitleGap(emptyList(), entry))
    }

    @Test
    fun `resolves to the raw remembered range without subtitles`() {
        val raw = resolveLearnedSegment(entry, null, DURATION)!!
        assertEquals(listOf(100_000L, 160_000L), listOf(raw.startMs, raw.endMs))
        assertFalse(raw.snapped)
        assertEquals(IntroSource.LEARNED, raw.source)
        assertTrue(resolveLearnedSegment(entry, dialogue, DURATION)!!.snapped)
        assertNull(resolveLearnedSegment(entry, null, 150_000))
        assertNull(resolveLearnedSegment(null, null, DURATION))
        assertNotNull(resolveLearnedSegment(entry, null, 0))
    }

    @Test
    fun `shows service segments from their start until just before the end`() {
        val seg = IntroSegment(60_000, 120_000, IntroSource.INTRO_DB)
        assertFalse(isIntroButtonVisible(seg, 58_000))
        assertTrue(isIntroButtonVisible(seg, 59_500))
        assertTrue(isIntroButtonVisible(seg, 100_000))
        assertFalse(isIntroButtonVisible(seg, 118_500))
        assertFalse(isIntroButtonVisible(null, 100_000))
    }

    @Test
    fun `shows an unsnapped remembered intro only shortly before the remembered start`() {
        val seg = IntroSegment(100_000, 160_000, IntroSource.LEARNED, snapped = false)
        assertFalse(isIntroButtonVisible(seg, 80_000))
        assertTrue(isIntroButtonVisible(seg, 90_500))
        assertFalse(isIntroButtonVisible(seg.copy(snapped = true), 90_500))
    }
}

class IntroMemoryManagerTest {
    @Test
    fun `saves per season, picks across seasons and clears a show`() {
        val manager = IntroMemoryManager()
        val first = createLearnedEntry(100_000, 160_000, now = 1)
        manager.save("show", 1, first)
        assertEquals(first, manager.get("show", 1))
        assertEquals(first, manager.get("show", 2))
        assertNull(manager.get("other", 1))

        manager.save("show", 1, null)
        assertTrue(manager.memoryFlow.value.isEmpty())

        manager.save("show", 1, first)
        manager.clear("show")
        assertNull(manager.get("show", 1))
    }

    @Test
    fun `aligns both edges of a service segment onto the gap that holds the intro`() {
        // Cold open speech until 40 s, then music until 104 s, then speech.
        val dialogue = listOf(
            DialogueRange(30_000, 40_000),
            DialogueRange(104_000, 108_000),
            DialogueRange(112_000, 115_000),
        )
        val seg = IntroSegment(43_000, 100_500, IntroSource.THE_INTRO_DB)
        val aligned = IntroMemory.alignSegmentToSubtitles(seg, dialogue)
        assertEquals(40_000L, aligned.startMs)
        assertEquals(103_500L, aligned.endMs)
        assertEquals(IntroSource.THE_INTRO_DB, aligned.source)

        val farStart = IntroMemory.alignSegmentToSubtitles(IntroSegment(52_000, 100_500, IntroSource.INTRO_DB), dialogue)
        assertEquals(52_000L, farStart.startMs)
        assertEquals(103_500L, farStart.endMs)
    }

    @Test
    fun `leaves a service segment untouched without a usable timeline`() {
        val seg = IntroSegment(43_000, 100_500, IntroSource.INTRO_DB)
        assertEquals(seg, IntroMemory.alignSegmentToSubtitles(seg, null))
        assertEquals(seg, IntroMemory.alignSegmentToSubtitles(seg, listOf(DialogueRange(1_000, 2_000))))
    }
}
