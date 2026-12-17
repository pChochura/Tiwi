package com.pointlessapps.filman.data.onboarding

import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingCatalogTest {

    private fun item(url: String, isTv: Boolean = false) = MovieItem(
        url = url,
        titlePl = url,
        posterUrl = "https://img/$url.jpg",
        isTvShow = isTv,
    )

    @Test
    fun `dedupes titles across rows and drops empty rows`() {
        val rows = OnboardingCatalog.dedupeRows(
            listOf(
                OnboardingRow("a", listOf(item("movie_1"), item("movie_2"))),
                OnboardingRow("b", listOf(item("movie_2"), item("movie_1"))),
                OnboardingRow("c", listOf(item("movie_3"))),
            ),
        )
        assertEquals(listOf("a", "c"), rows.map { it.id })
        assertEquals(listOf("movie_3"), rows[1].items.map { it.url })
    }

    @Test
    fun `collage interleaves rows`() {
        val rows = listOf(
            OnboardingRow("a", listOf(item("movie_1"), item("movie_2"))),
            OnboardingRow("b", listOf(item("movie_3"))),
        )
        assertEquals(
            listOf("https://img/movie_1.jpg", "https://img/movie_3.jpg", "https://img/movie_2.jpg"),
            OnboardingCatalog.collagePosters(rows, limit = 3),
        )
    }

    @Test
    fun `selection saves backdated watched entries and new favorites`() {
        val progressManager = mockk<ProgressManager>(relaxed = true)
        val favoritesManager = mockk<FavoritesManager>(relaxed = true)
        every { favoritesManager.isFavorite("movie_10") } returns true
        every { favoritesManager.isFavorite("movie_11") } returns false
        val saved = mutableListOf<ProgressItem>()
        val slot = slot<ProgressItem>()
        every { progressManager.saveProgress(capture(slot)) } answers { saved += slot.captured }

        val now = 1_800_000_000_000L
        OnboardingCatalog.applySelection(
            progressManager,
            favoritesManager,
            watched = listOf(item("movie_10"), item("show_20", isTv = true)),
            liked = listOf(item("movie_10"), item("movie_11")),
            now = now,
        )

        assertEquals(2, saved.size)
        saved.forEach {
            assertTrue(it is ProgressItem.Watched)
            assertEquals(1f, it.progressPercentage)
            assertEquals(now - OnboardingCatalog.BACKDATE_MS, it.timestamp)
        }
        verify(exactly = 1) { favoritesManager.addFavorite(match { it.url == "movie_11" }) }
        verify(exactly = 0) { favoritesManager.addFavorite(match { it.url == "movie_10" }) }
    }
}
