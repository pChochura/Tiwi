package com.pointlessapps.filman.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MovieCreditsTest {
    private val duration = 6_000_000L

    @Test
    fun `dialogue is not checked before the credits window`() {
        val notAsked = { error("must not parse cues mid-film") }
        assertFalse(isInMovieCredits(1_000_000, duration, null, notAsked))
        assertFalse(isInMovieCredits(5_000_000, duration, 5_500_000, notAsked))
    }

    @Test
    fun `credits start at the detected point or near the end`() {
        assertTrue(isInMovieCredits(5_500_000, duration, 5_500_000) { false })
        assertTrue(isInMovieCredits(5_760_000, duration, null) { false })
    }

    @Test
    fun `dialogue inside the window delays the credits`() {
        assertFalse(isInMovieCredits(5_900_000, duration, null) { true })
        assertFalse(isInMovieCredits(5_900_000, duration, 5_500_000) { true })
    }
}
