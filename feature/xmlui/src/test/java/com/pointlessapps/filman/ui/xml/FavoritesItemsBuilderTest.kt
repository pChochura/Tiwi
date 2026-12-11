package com.pointlessapps.filman.ui.xml

import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.favorites.FavoritesTexts
import com.pointlessapps.filman.ui.xml.favorites.buildFavoritesItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesItemsBuilderTest {
    private val texts = FavoritesTexts(title = "Favorites", empty = "None", tvShowsBadge = "TV")

    @Test
    fun `no favorites shows the empty message without a button`() {
        val items = buildFavoritesItems(emptyList(), emptyMap(), texts, topPaddingPx = 50)
        assertEquals(ScreenItem.TopSpacer(50), items[0])
        val empty = items[1] as ScreenItem.Empty
        assertEquals("None", empty.message)
        assertEquals(null, empty.actionText)
    }

    @Test
    fun `favorites form one titled grid`() {
        val favorites = (1..7).map { MoviesGridItem.Single(MovieItem(url = "m$it", titlePl = "M$it", posterUrl = "p$it")) }
        val items = buildFavoritesItems(favorites, emptyMap(), texts, topPaddingPx = 0)
        assertEquals("Favorites", (items[1] as ScreenItem.Header).title)
        assertEquals(7, items.count { it is ScreenItem.GridCard })
        assertTrue(items.none { it is ScreenItem.ShowMore })
    }
}
