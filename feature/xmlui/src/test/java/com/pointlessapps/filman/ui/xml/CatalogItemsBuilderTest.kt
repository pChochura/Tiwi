package com.pointlessapps.filman.ui.xml

import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.xml.catalog.CatalogFilter
import com.pointlessapps.filman.ui.xml.catalog.CatalogIds
import com.pointlessapps.filman.ui.xml.catalog.CatalogInput
import com.pointlessapps.filman.ui.xml.catalog.CatalogTexts
import com.pointlessapps.filman.ui.xml.catalog.buildCatalogItems
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogItemsBuilderTest {

    private fun movie(id: Int) = MovieItem(url = "movie_$id", titlePl = "M$id", posterUrl = "p$id")

    private fun section(count: Int, hasMore: Boolean = false, title: Int = 1) = MoviesSection(
        title = title,
        movies = (1..count).map { MoviesGridItem.Single(movie(it)) },
        hasMore = hasMore,
    )

    private val texts = CatalogTexts(
        tvShowsBadge = "TV",
        sectionTitles = listOf("Popular"),
        generatedTitles = emptyList(),
        filteredTitle = "Results",
        filterLabel = "Filters",
        resetFilters = "Reset",
        emptyFilterResults = "Nothing",
    )

    private fun input(
        featured: List<MovieItem> = listOf(movie(9)),
        sections: List<MoviesSection> = listOf(section(3, hasMore = true)),
        filter: CatalogFilter? = CatalogFilter(false, false, false, null),
        showMoreTiles: Boolean = true,
        scope: PromptScope = PromptScope.MOVIES,
        pinned: List<ScreenItem.Prompt> = emptyList(),
        inline: List<Pair<Int, ScreenItem.Prompt>> = emptyList(),
        collection: ScreenItem.CollectionBanner? = null,
    ) = CatalogInput(
        hasError = false,
        isShowingStaleData = false,
        featuredItems = featured,
        moviesSections = sections,
        generatedRows = emptyList(),
        isGeneratingRow = false,
        generatorDone = true,
        isLoadingNextPage = false,
        progressMap = emptyMap(),
        topPaddingPx = 80,
        filter = filter,
        showMoreTiles = showMoreTiles,
        scope = scope,
        pinnedPrompts = pinned,
        inlinePrompts = inline,
        collection = collection,
    )

    private fun prompt(id: String) = ScreenItem.Prompt(
        id = id, title = id, subtitle = null, description = null, imageUrl = null, backgroundUrls = emptyList(),
        centered = false, primaryLabel = "a", primaryIconRes = null, secondaryLabel = null, secondaryIconRes = null, isBusy = false,
    )

    private fun richMovie(id: Int) = movie(id).copy(backgroundUrl = "b$id", year = 2000 + id)

    private fun richSection(count: Int, title: Int) = MoviesSection(
        title = title,
        movies = (1..count).map { MoviesGridItem.Single(richMovie(it)) },
    )

    @Test
    fun `unfiltered catalog has featured, filter button on the first header and show more`() {
        val items = buildCatalogItems(input(), texts)
        assertTrue(items[0] is ScreenItem.Featured)
        val header = items[1] as ScreenItem.Header
        assertEquals(listOf(CatalogIds.FILTER_TRIGGER), header.actions.map { it.id })
        assertTrue(items.last() is ScreenItem.ShowMore)
    }

    @Test
    fun `active filter hides featured and adds reset before the filter button`() {
        val filter = CatalogFilter(isActive = true, isFiltering = false, hasError = false, filteredSection = section(2))
        val items = buildCatalogItems(input(filter = filter), texts)
        assertEquals(ScreenItem.TopSpacer(80), items[0])
        val header = items[1] as ScreenItem.Header
        assertEquals("Results", header.title)
        assertEquals(listOf(CatalogIds.FILTER_RESET, CatalogIds.FILTER_TRIGGER), header.actions.map { it.id })
        assertTrue(header.actions.last().highlighted)
    }

    @Test
    fun `filtering shows the loading footer`() {
        val filter = CatalogFilter(isActive = true, isFiltering = true, hasError = false, filteredSection = null)
        assertTrue(buildCatalogItems(input(filter = filter), texts).last() is ScreenItem.LoadingFooter)
    }

    @Test
    fun `empty filter results offer a reset`() {
        val filter = CatalogFilter(isActive = true, isFiltering = false, hasError = false, filteredSection = section(0))
        val empty = buildCatalogItems(input(filter = filter), texts).last() as ScreenItem.Empty
        assertEquals("Reset", empty.actionText)
    }

    @Test
    fun `without show more tiles the last card pages automatically`() {
        val items = buildCatalogItems(input(filter = null, sections = listOf(section(3, hasMore = true, title = 4)), showMoreTiles = false), texts)
        assertTrue(items.none { it is ScreenItem.ShowMore })
        assertEquals(4, items.filterIsInstance<ScreenItem.GridCard>().last().loadsNextPageOf)
        assertTrue((items[1] as ScreenItem.Header).actions.isEmpty())
    }

    @Test
    fun `error replaces everything`() {
        assertEquals(listOf(ScreenItem.Error), buildCatalogItems(input().copy(hasError = true), texts))
    }

    @Test
    fun `most viewed on Movies becomes a numbered top ten row without show more`() {
        val sections = listOf(richSection(14, UiR.string.common_most_viewed))
        val items = buildCatalogItems(input(sections = sections), texts)
        val row = items.filterIsInstance<ScreenItem.StyledRow>().single()
        assertEquals((1..10).toList(), row.cards.map { it.rank })
        assertTrue(items.none { it is ScreenItem.GridCard || it is ScreenItem.ShowMore })
    }

    @Test
    fun `now playing on Movies becomes a spotlight of titles with a backdrop`() {
        val sections = listOf(
            MoviesSection(
                title = UiR.string.movies_now_playing,
                movies = listOf(movie(1), richMovie(2), richMovie(3), richMovie(4)).map { MoviesGridItem.Single(it) },
            ),
        )
        val spotlight = buildCatalogItems(input(sections = sections), texts).filterIsInstance<ScreenItem.Spotlight>().single()
        assertEquals(listOf("M2", "M3", "M4"), spotlight.slides.map { it.card.title })
    }

    @Test
    fun `too few titles keep the grid and kids never changes layout`() {
        val few = listOf(richSection(3, UiR.string.common_most_viewed))
        assertTrue(buildCatalogItems(input(sections = few), texts).any { it is ScreenItem.GridCard })
        val many = listOf(richSection(14, UiR.string.common_most_viewed))
        assertTrue(buildCatalogItems(input(sections = many, scope = PromptScope.KIDS), texts).any { it is ScreenItem.GridCard })
    }

    @Test
    fun `the collection banner moves on when a question follows its default spot`() {
        val sections = listOf(section(2), section(2), section(2))
        val banner = ScreenItem.CollectionBanner(
            card = com.pointlessapps.filman.ui.xml.common.CardUi(
                "c", "c", "t", null, 1f, com.pointlessapps.filman.ui.xml.common.CardSource.WATCHLIST, null,
            ),
            title = "c", subtitle = "s", backdropUrl = null, posterUrls = emptyList(),
        )
        val items = buildCatalogItems(
            input(
                sections = sections,
                pinned = listOf(prompt("pinned")),
                inline = listOf(1 to prompt("inline")),
                collection = banner,
            ),
            texts.copy(sectionTitles = listOf("A", "B", "C")),
        )
        val kinds = items.filter { it is ScreenItem.Prompt || it is ScreenItem.CollectionBanner || it is ScreenItem.Header }
        assertEquals(
            listOf("Prompt", "Header", "Header", "Prompt", "Header", "CollectionBanner"),
            kinds.map { it::class.simpleName },
        )
    }
}
