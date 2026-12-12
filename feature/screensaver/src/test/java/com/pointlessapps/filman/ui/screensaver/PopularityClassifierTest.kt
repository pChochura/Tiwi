package com.pointlessapps.filman.ui.screensaver

import com.pointlessapps.filman.data.model.MovieItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PopularityClassifierTest {
    private fun item(id: Int, popularity: Double?) =
        MovieItem(url = "movie_$id", titlePl = "T$id", posterUrl = "p", popularity = popularity)

    @Test
    fun `empty list has no hot titles`() {
        assertTrue(PopularityClassifier.hotKeys(emptyList()).isEmpty())
    }

    @Test
    fun `only the top share is hot`() {
        val items = (1..20).map { item(it, 100.0 + it) }

        assertEquals(setOf("movie_20", "movie_19"), PopularityClassifier.hotKeys(items))
    }

    @Test
    fun `titles under the floor are never hot`() {
        val items = listOf(item(1, 50.0), item(2, 10.0))

        assertTrue(PopularityClassifier.hotKeys(items).isEmpty())
    }

    @Test
    fun `missing popularity is ignored`() {
        val items = listOf(item(1, null), item(2, 500.0))

        assertEquals(setOf("movie_2"), PopularityClassifier.hotKeys(items))
    }

    @Test
    fun `at least one title qualifies in a small list`() {
        val items = listOf(item(1, 300.0), item(2, 200.0), item(3, 150.0))

        assertEquals(setOf("movie_1"), PopularityClassifier.hotKeys(items))
    }
}
