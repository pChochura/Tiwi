package com.pointlessapps.filman.player.lektor.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleTimelineTest {

    @Test
    fun `detectDialogueEndMs filters trailing credit cues and returns accurate credit start`() {
        val cues = listOf(
            SubtitleCue(index = 1, startMs = 10_000, endMs = 15_000, text = "Cześć, jak się masz?"),
            SubtitleCue(
                index = 2,
                startMs = 2_400_000,
                endMs = 2_500_000,
                text = "To koniec naszej przygody.",
            ),
            SubtitleCue(
                index = 3,
                startMs = 2_510_000,
                endMs = 2_520_000,
                text = "Tłumaczenie: Jan Kowalski",
            ),
            SubtitleCue(
                index = 4,
                startMs = 2_525_000,
                endMs = 2_530_000,
                text = "Napisy pobrano z opensubtitles.org",
            ),
        )
        val durationMs = 2_700_000L // 45 minutes
        val timeline = SubtitleTimeline(cues = cues)

        val detectedStart = timeline.detectDialogueEndMs(durationMs)
        // Last dialogue cue ends at 2_500_000. Buffer is +2000ms -> 2_502_000.
        assertEquals(2_502_000L, detectedStart)
        assertEquals(2_500_000L, timeline.lastDialogueEndMs(durationMs))
    }

    @Test
    fun `lastDialogueEndMs returns end time even near very end of video`() {
        val cues = listOf(
            SubtitleCue(index = 1, startMs = 2_680_000, endMs = 2_695_000, text = "Do zobaczenia!"),
        )
        val durationMs = 2_700_000L
        val timeline = SubtitleTimeline(cues = cues)

        assertEquals(2_695_000L, timeline.lastDialogueEndMs(durationMs))
    }

    @Test
    fun `detectDialogueEndMs returns null if last dialogue cue is too early`() {
        val cues = listOf(
            SubtitleCue(index = 1, startMs = 10_000, endMs = 15_000, text = "Tylko początek filmu"),
            SubtitleCue(index = 2, startMs = 500_000, endMs = 600_000, text = "I potem cisza"),
        )
        val durationMs = 2_700_000L // 600k is ~22%, way below 70%
        val timeline = SubtitleTimeline(cues = cues)

        assertNull(timeline.detectDialogueEndMs(durationMs))
    }

    @Test
    fun `hasSpokenDialogueAt distinguishes dialogue from metadata`() {
        val cues = listOf(
            SubtitleCue(index = 1, startMs = 10_000, endMs = 20_000, text = "Ważna kwestia aktora"),
            SubtitleCue(index = 2, startMs = 30_000, endMs = 40_000, text = "Napisy: Grupa Hatak"),
        )
        val timeline = SubtitleTimeline(cues = cues)

        assertTrue(timeline.hasSpokenDialogueAt(15_000))
        assertFalse(timeline.hasSpokenDialogueAt(25_000))
        assertFalse(timeline.hasSpokenDialogueAt(35_000)) // metadata cue ignored as spoken dialogue
    }

    private fun cue(index: Int, start: Long, end: Long) =
        SubtitleCue(index = index, startMs = start, endMs = end, text = "Line $index")

    @Test
    fun `activeCuesAt matches a linear scan including overlaps and unsorted input`() {
        val cues = listOf(
            cue(1, 1_000, 3_000),
            cue(2, 2_000, 2_500),
            cue(3, 10_000, 20_000),
            cue(4, 11_000, 12_000),
            cue(0, 500, 600),
        )
        val timeline = SubtitleTimeline(cues = cues, offsetMs = 250, fpsScale = 1.0)
        for (position in 0L..25_000L step 37L) {
            val target = position - 250
            val expected = cues.filter { target in it.startMs..it.endMs }.map { it.index }
            assertEquals(
                "position=$position",
                expected.sorted(),
                timeline.activeCuesAt(position).map { it.index }.sorted(),
            )
        }
    }

    @Test
    fun `nextChangeAfter returns next cue boundary or null`() {
        val timeline = SubtitleTimeline(cues = listOf(cue(1, 1_000, 2_000), cue(2, 5_000, 6_000)))
        val firstStart = timeline.nextChangeAfter(0)!!
        assertTrue(firstStart in 1_000L..1_010L)
        assertEquals(1, timeline.activeCuesAt(firstStart).size)
        val atStart = timeline.nextChangeAfter(1_000)!!
        assertTrue(atStart in 2_001L..2_010L)
        assertTrue(timeline.activeCuesAt(atStart).isEmpty())
        val afterEnd = timeline.nextChangeAfter(6_002)
        assertNull(afterEnd)
    }
}
