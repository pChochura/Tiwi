package com.pointlessapps.filman.ui.xml

import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.containsFocusKey
import com.pointlessapps.filman.ui.xml.common.isFocusable
import com.pointlessapps.filman.ui.xml.search.SearchInput
import com.pointlessapps.filman.ui.xml.search.SearchTexts
import com.pointlessapps.filman.ui.xml.search.buildSearchItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchItemsBuilderTest {
    private val texts = SearchTexts("Recent", "Clear all", "TV", "Nothing", "Reset")

    private fun input(
        query: String = "",
        history: List<String> = emptyList(),
        categories: List<FilterOption> = listOf(FilterOption("1", "Drama"), FilterOption("2", "Comedy")),
        sections: List<MoviesSection> = emptyList(),
        isSearching: Boolean = false,
        hasError: Boolean = false,
    ) = SearchInput(
        searchText = query,
        textVersion = 0,
        activeFilterCount = 0,
        isFilterActive = false,
        query = query,
        searchHistory = history,
        categories = categories,
        hasError = hasError,
        isSearching = isSearching,
        isLoadingNextPage = false,
        moviesSections = sections,
        sectionTitles = sections.map { "Results" },
        progressMap = emptyMap(),
        gapPx = 32,
    )

    @Test
    fun `idle search shows the bar, history and category tiles`() {
        val items = buildSearchItems(input(history = listOf("dune")), texts)
        assertTrue(items[0] is ScreenItem.SearchBar)
        val history = items[1] as ScreenItem.SearchHistory
        assertTrue(history.containsFocusKey("search_history_dune"))
        assertEquals(2, items.count { it is ScreenItem.ThemeCard })
    }

    @Test
    fun `categories still loading show skeleton rows that take no focus`() {
        val items = buildSearchItems(input(categories = emptyList()), texts)
        val skeletons = items.filterIsInstance<ScreenItem.TileSkeletonRow>()
        assertEquals(3, skeletons.size)
        assertFalse(skeletons.first().isFocusable())
    }

    @Test
    fun `a query hides the categories and shows the results with show more`() {
        val section = MoviesSection(
            title = 3,
            movies = (1..2).map { MoviesGridItem.Single(MovieItem(url = "m$it", titlePl = "M", posterUrl = "p")) },
            hasMore = true,
        )
        val items = buildSearchItems(input(query = "dune", sections = listOf(section)), texts)
        assertTrue(items.none { it is ScreenItem.ThemeCard || it is ScreenItem.SearchHistory })
        assertEquals("Results", (items[1] as ScreenItem.Header).title)
        assertEquals(3, (items.last() as ScreenItem.ShowMore).sectionTitleRes)
    }

    @Test
    fun `no results offer a reset and searching shows a footer`() {
        assertTrue(buildSearchItems(input(query = "zzz"), texts).last() is ScreenItem.Empty)
        assertTrue(buildSearchItems(input(query = "zzz", isSearching = true), texts).last() is ScreenItem.LoadingFooter)
    }

    @Test
    fun `error follows the search bar`() {
        assertEquals(ScreenItem.Error, buildSearchItems(input(query = "x", hasError = true), texts).last())
    }
}
