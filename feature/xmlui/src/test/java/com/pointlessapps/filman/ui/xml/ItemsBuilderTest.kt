package com.pointlessapps.filman.ui.xml

import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.details.MovieDetailsState
import com.pointlessapps.filman.ui.details.WatchButtonState
import com.pointlessapps.filman.ui.base.SharedState
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.xml.common.Overlay
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.overlayFor
import com.pointlessapps.filman.ui.xml.details.DetailsTexts
import com.pointlessapps.filman.ui.xml.details.buildDetailsItems
import com.pointlessapps.filman.ui.xml.details.watchButtonText
import com.pointlessapps.filman.ui.xml.home.HomeInput
import com.pointlessapps.filman.ui.xml.home.HomeTexts
import com.pointlessapps.filman.ui.xml.home.buildHomeItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemsBuilderTest {

    private fun movie(id: Int) = MovieItem(url = "movie_$id", titlePl = "M$id", posterUrl = "p$id")

    private val homeTexts = HomeTexts(
        continueWatching = "Continue",
        newEpisodes = "New",
        watchlist = "Later",
        jumpBackIn = "Jump",
        tvShowsBadge = "TV",
        nextEpisode = { "$it - next" },
        sectionTitles = listOf("Trending"),
        generatedTitles = emptyList(),
    )

    private fun homeInput(
        featured: List<MovieItem> = emptyList(),
        progress: List<ProgressItem> = emptyList(),
        sections: List<MoviesSection> = emptyList(),
        hasError: Boolean = false,
        pinned: List<ScreenItem.Prompt> = emptyList(),
        inline: List<Pair<Int, ScreenItem.Prompt>> = emptyList(),
    ) = HomeInput(
        hasError = hasError,
        isShowingStaleData = false,
        featuredItems = featured,
        progressItems = progress,
        newEpisodes = emptyList(),
        watchlist = emptyList(),
        jumpBackInItems = emptyList(),
        moviesSections = sections,
        generatedRows = emptyList(),
        isGeneratingRow = false,
        generatorDone = true,
        progressMap = emptyMap(),
        topPaddingPx = 100,
        pinnedPrompts = pinned,
        inlinePrompts = inline,
    )

    private fun prompt(id: String) = ScreenItem.Prompt(
        id = id,
        title = id,
        subtitle = null,
        description = null,
        imageUrl = null,
        backgroundUrls = emptyList(),
        centered = false,
        primaryLabel = "ok",
        primaryIconRes = null,
        secondaryLabel = null,
        secondaryIconRes = null,
        isBusy = false,
    )

    @Test
    fun `pinned prompts sit right after the hero, before continue watching`() {
        val progress = ProgressItem.InProgress(0.5f, "movie_9", "movie_9", 100L, titlePl = "P")
        val items = buildHomeItems(
            homeInput(featured = listOf(movie(1)), progress = listOf(progress), pinned = listOf(prompt("surprise"))),
            homeTexts,
        )
        assertTrue(items[0] is ScreenItem.Featured)
        assertEquals("prompt_surprise", items[1].key)
        assertEquals("Continue", (items[2] as ScreenItem.Header).title)
    }

    @Test
    fun `inline prompts follow the row with their index`() {
        val section = MoviesSection(title = 1, movies = (1..3).map { MoviesGridItem.Single(movie(it)) }, hasMore = false)
        val items = buildHomeItems(
            homeInput(sections = listOf(section), inline = listOf(0 to prompt("think"), 5 to prompt("never"))),
            homeTexts,
        )
        assertEquals("prompt_think", items.last().key)
        assertTrue(items.none { it.key == "prompt_never" })
    }

    @Test
    fun `error replaces all home content`() {
        assertEquals(listOf(ScreenItem.Error), buildHomeItems(homeInput(hasError = true), homeTexts))
    }

    @Test
    fun `no featured items adds a top spacer`() {
        val items = buildHomeItems(homeInput(), homeTexts)
        assertEquals(ScreenItem.TopSpacer(100), items.first())
    }

    @Test
    fun `featured then continue watching header and landscape row`() {
        val progress = ProgressItem.InProgress(0.5f, "movie_9", "movie_9", 100L, titlePl = "P")
        val items = buildHomeItems(homeInput(featured = listOf(movie(1)), progress = listOf(progress)), homeTexts)
        assertTrue(items[0] is ScreenItem.Featured)
        assertEquals("Continue", (items[1] as ScreenItem.Header).title)
        val row = items[2] as ScreenItem.Row
        assertEquals(Overlay.PROGRESS, row.cards.single().overlay)
        assertEquals("continue_movie_9", row.cards.single().focusKey)
    }

    @Test
    fun `full grid row with more pages drops the last card for the show more tile`() {
        val section = MoviesSection(
            title = 1,
            movies = (1..10).map { MoviesGridItem.Single(movie(it)) },
            hasMore = true,
        )
        val items = buildHomeItems(homeInput(sections = listOf(section)), homeTexts)
        assertEquals(9, items.count { it is ScreenItem.GridCard })
        val showMore = items.last() as ScreenItem.ShowMore
        assertEquals(1, showMore.sectionTitleRes)
        assertEquals("recommended_movie_9", showMore.lastCardFocusKey)
    }

    @Test
    fun `overlay thresholds match MediaCard`() {
        assertEquals(Overlay.NONE, overlayFor(null).first)
        assertEquals(Overlay.NONE, overlayFor(0f).first)
        assertEquals(Overlay.PROGRESS, overlayFor(0.3f).first)
        assertEquals(Overlay.WATCHED, overlayFor(0.99f).first)
        assertEquals(Overlay.WATCHED, overlayFor(0.1f, isFinished = true).first)
    }

    private val detailsTexts = DetailsTexts(
        watchNow = "Watch",
        unavailable = "Unavailable",
        loading = "Loading",
        watchAgain = "Again",
        continueWatching = "Continue",
        watchNextEpisode = { s, e -> "Next S${s}E$e" },
        continueEpisode = { s, e -> "Continue S${s}E$e" },
        season = { "Season $it" },
        collection = "Collection",
        recommended = "Recommended",
        similar = "Similar",
        themes = "Themes",
        directorAndWriters = "Crew",
        cast = "Cast",
    )

    @Test
    fun `watch button text follows the button state`() {
        assertEquals("Watch", watchButtonText(WatchButtonState.Default("u"), detailsTexts))
        assertEquals("Unavailable", watchButtonText(WatchButtonState.Unavailable, detailsTexts))
        assertEquals("Next S2E3", watchButtonText(WatchButtonState.WatchNextEpisode("2", "3", "u"), detailsTexts))
        assertEquals("Continue S1E4", watchButtonText(WatchButtonState.ContinueEpisode("1", "4", "u"), detailsTexts))
    }

    @Test
    fun `details error shows only the error item`() {
        val state = MovieDetailsState(shared = SharedState(errorMessage = TextValue.DynamicString("x")))
        assertEquals(listOf(ScreenItem.Error), buildDetailsItems(state, detailsTexts, descriptionExpanded = false))
    }

    @Test
    fun `details recommendations become a poster row`() {
        val state = MovieDetailsState(tmdbRecommendations = listOf(movie(1), movie(2)))
        val items = buildDetailsItems(state, detailsTexts, descriptionExpanded = false)
        assertEquals("Recommended", (items[0] as ScreenItem.Header).title)
        assertEquals(2, (items[1] as ScreenItem.Row).cards.size)
    }
}
