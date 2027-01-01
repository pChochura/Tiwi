package com.pointlessapps.filman.data.intro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Mirrors web/test/creditsStart.test.js. */
class CreditsStartTest {
    private val duration = 4_099_000L

    private fun resolve(
        startMs: Long,
        dialogue: List<DialogueRange>?,
        source: IntroSource = IntroSource.THE_INTRO_DB,
        confidence: Double? = 0.94,
    ) = CreditsStart.resolve(
        CreditsSegment(startMs, null, source, confidence),
        duration,
        dialogue,
        dialogue?.maxOf { it.endMs },
    )

    @Test
    fun `without subtitles the reported start is used, an impossible one is not`() {
        assertEquals(4_026_810L, resolve(4_026_810, null))
        assertNull(resolve(duration - 500, null))
        assertNull(CreditsStart.resolve(null, duration, null, null))
    }

    @Test
    fun `waits for the last lines when the credits are reported slightly early`() {
        val dialogue = listOf(DialogueRange(4_020_000, 4_024_000), DialogueRange(4_026_000, 4_029_000))
        assertEquals(4_029_000L, resolve(4_023_000, dialogue))
    }

    @Test
    fun `lyrics over the credits do not move an agreed start`() {
        val lyrics = (0 until 15).map { DialogueRange(3_900_000L + it * 12_000, 3_908_000L + it * 12_000) }
        assertEquals(3_899_000L, resolve(3_899_000, lyrics))
    }

    @Test
    fun `a start far before the last line needs several viewers to agree`() {
        val dialogue = listOf(DialogueRange(3_799_000, 3_800_000), DialogueRange(4_010_000, 4_020_000))
        assertEquals(3_800_000L, resolve(3_800_000, dialogue))
        assertNull(resolve(3_800_000, dialogue, confidence = 0.6))
        assertNull(resolve(3_800_000, dialogue, source = IntroSource.SKIP_DB))
        assertEquals(3_950_000L, resolve(3_950_000, dialogue, source = IntroSource.SKIP_DB))
    }

    @Test
    fun `recommendations start at the credits, after the last line, or near the end`() {
        assertEquals(4_026_810L, CreditsStart.recommendationsStartMs(4_026_810, 4_090_000, duration))
        assertEquals(4_022_000L, CreditsStart.recommendationsStartMs(null, 4_020_000, duration))
        assertEquals(5_760_000L, CreditsStart.recommendationsStartMs(null, null, 6_000_000))
        assertEquals(1_080_000L, CreditsStart.recommendationsStartMs(null, null, 1_200_000))
        assertEquals(50_000L, CreditsStart.recommendationsStartMs(null, null, 100_000))
    }
}
