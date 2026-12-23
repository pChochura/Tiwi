package com.pointlessapps.filman.ui.xml

import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.follow.FollowedPerson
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

    @Test
    fun `followed people come first, also without favorites`() {
        val items = buildFavoritesItems(
            favorites = emptyList(),
            progressMap = emptyMap(),
            texts = texts.copy(following = "Following"),
            topPaddingPx = 0,
            followedPeople = listOf(FollowedPerson(id = "5", name = "Ann")),
        )
        val row = items[1] as ScreenItem.ActorsRow
        assertEquals("Following", row.title)
        assertEquals("5", (row.cards.single().payload as ActorInfo).url)
        assertTrue(items[2] is ScreenItem.Empty)
    }
}
