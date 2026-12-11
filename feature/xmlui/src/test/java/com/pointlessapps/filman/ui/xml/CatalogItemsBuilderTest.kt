package com.pointlessapps.filman.ui.xml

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
}
