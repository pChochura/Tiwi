package com.pointlessapps.filman.ui.xml

import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.HeaderAction
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.addGridSection
import com.pointlessapps.filman.ui.xml.common.isFocusable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridSectionsTest {

    private fun movies(count: Int) = (1..count).map {
        MoviesGridItem.Single(MovieItem(url = "movie_$it", titlePl = "M$it", posterUrl = "p$it"))
    }

    private fun build(spec: GridSectionSpec) = buildList { addGridSection(spec, emptyMap(), "TV") }

    @Test
    fun `empty section without paging adds nothing`() {
        assertTrue(build(GridSectionSpec(title = "T", movies = emptyList())).isEmpty())
    }

    @Test
    fun `auto paging marks only the last card`() {
        val items = build(GridSectionSpec(title = "T", movies = movies(3), autoPageTitleRes = 7))
        val cards = items.filterIsInstance<ScreenItem.GridCard>()
        assertEquals(listOf(null, null, 7), cards.map { it.loadsNextPageOf })
    }

    @Test
    fun `show more drops a full last row and disables auto paging`() {
        val items = build(GridSectionSpec(title = "T", movies = movies(5), showLoadMore = true, showMoreTitleRes = 3, autoPageTitleRes = 7))
        val cards = items.filterIsInstance<ScreenItem.GridCard>()
        assertEquals(4, cards.size)
        assertTrue(cards.all { it.loadsNextPageOf == null })
        val showMore = items.last() as ScreenItem.ShowMore
        assertEquals(3, showMore.sectionTitleRes)
        assertTrue(showMore.lastCardFocusKey!!.endsWith("movie_4"))
    }

    @Test
    fun `loading next page replaces show more with a footer`() {
        val items = build(GridSectionSpec(title = "T", movies = movies(2), showLoadMore = true, isLoadingNextPage = true))
        assertTrue(items.none { it is ScreenItem.ShowMore })
        assertTrue(items.last() is ScreenItem.LoadingFooter)
        assertFalse(items.last().isFocusable())
    }

    @Test
    fun `header actions make the header focusable`() {
        val action = HeaderAction("filter_bar_trigger", 0, "Filters")
        val header = build(GridSectionSpec(title = "T", movies = movies(1), headerActions = listOf(action))).first()
        assertTrue(header.isFocusable())
        assertFalse(ScreenItem.Header("h", "T").isFocusable())
    }

    @Test
    fun `untitled section has no header`() {
        assertNull(build(GridSectionSpec(title = null, movies = movies(1))).firstOrNull { it is ScreenItem.Header })
    }
}
