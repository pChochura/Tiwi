package com.pointlessapps.filman.ui.screensaver

import com.pointlessapps.filman.data.model.MovieItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerPlanTest {
    private val slides = (0 until 30).map { MovieItem(url = "movie_$it", titlePl = "T$it", posterUrl = "p") }

    private fun indicesOf(urls: Set<String>) =
        slides.indices.filter { slides[it].url in urls }

    @Test
    fun `regular titles play a trailer every sixth slide`() {
        assertEquals(listOf(1, 7, 13, 19, 25), indicesOf(TrailerPlan.urls(slides, emptySet())))
    }

    @Test
    fun `hot titles play a trailer sooner but never back to back`() {
        val hot = setOf("movie_0", "movie_1", "movie_2", "movie_3", "movie_10")
        val picked = indicesOf(TrailerPlan.urls(slides, hot))

        assertEquals(listOf(0, 3, 9, 15, 21, 27), picked)
        assertTrue(picked.zipWithNext().all { (a, b) -> b - a >= TrailerPlan.HOT_GAP })
    }

    @Test
    fun `at most a third of the slides play a trailer`() {
        val allHot = slides.mapTo(HashSet()) { it.url }

        assertEquals(10, TrailerPlan.urls(slides, allHot).size)
    }

    @Test
    fun `empty list plans nothing`() {
        assertTrue(TrailerPlan.urls(emptyList(), emptySet()).isEmpty())
    }
}
