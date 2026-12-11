package com.pointlessapps.filman.ui.xml

import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.isFocusable
import com.pointlessapps.filman.ui.xml.watchhistory.HistoryDay
import com.pointlessapps.filman.ui.xml.watchhistory.WatchHistoryTexts
import com.pointlessapps.filman.ui.xml.watchhistory.buildWatchHistoryItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchHistoryItemsBuilderTest {
    private val texts = WatchHistoryTexts(empty = "Nothing", tvShowsBadge = "TV")
    private fun item(id: Int) = MoviesGridItem.Single(MovieItem(url = "m$id", titlePl = "M$id", posterUrl = "p$id"))

    @Test
    fun `no history shows only the empty message`() {
        val items = buildWatchHistoryItems(null, emptyList(), emptyMap(), texts, topPaddingPx = 10)
        assertEquals(listOf(ScreenItem.TopSpacer(10), ScreenItem.Empty("empty_watch_history", "Nothing")), items)
    }

    @Test
    fun `summary comes before one titled section per day`() {
        val summary = ScreenItem.WatchSummary("2h", 3, 4)
        val days = listOf(HistoryDay("1 May", listOf(item(1), item(2))), HistoryDay("2 May", listOf(item(3))))
        val items = buildWatchHistoryItems(summary, days, emptyMap(), texts, topPaddingPx = 0)
        assertEquals(summary, items[1])
        assertTrue(items[1].isFocusable())
        assertEquals(listOf("1 May", "2 May"), items.filterIsInstance<ScreenItem.Header>().map { it.title })
        assertEquals(3, items.count { it is ScreenItem.GridCard })
    }
}
