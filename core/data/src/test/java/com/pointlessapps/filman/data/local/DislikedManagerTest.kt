package com.pointlessapps.filman.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DislikedManagerTest {
    @Test
    fun `an episode is hidden together with its series`() {
        assertEquals(
            DislikedManager.keyOf("show_456"),
            DislikedManager.keyOf("show_456_1_2"),
        )
    }

    @Test
    fun `movies keep their own key`() {
        assertEquals("movie_12", DislikedManager.keyOf("movie_12"))
    }

    @Test
    fun `unparsable urls are used as they are`() {
        assertEquals("not-a-media-ref", DislikedManager.keyOf("not-a-media-ref"))
    }

    @Test
    fun `state exposes the keys of its items`() {
        val state = DislikedState(
            items = listOf(
                com.pointlessapps.filman.data.model.MovieItem(url = "movie_1", titlePl = "A", posterUrl = ""),
                com.pointlessapps.filman.data.model.MovieItem(url = "show_2", titlePl = "B", posterUrl = ""),
            ),
            updatedAt = 1L,
        )
        assertEquals(setOf("movie_1", "show_2"), state.keys)
        assertTrue(DislikedState().keys.isEmpty())
    }
}
