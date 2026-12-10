package com.pointlessapps.filman.ui.base

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.core.TextValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextMenuHelperTest {
    private val movie = MovieItem(url = "movie_1", titlePl = "Movie", posterUrl = "")

    private class RecordingHandler : ContextMenuActionHandler {
        val calls = mutableListOf<String>()

        override fun onRemoveFromFavorites(url: String) { calls += "unfavorite" }
        override fun onAddToFavorites(movie: MovieItem) { calls += "favorite" }
        override fun onRemoveFromWatchlist(url: String) { calls += "unwatchlist" }
        override fun onAddToWatchlist(movie: MovieItem) { calls += "watchlist" }
        override fun onCloseContextMenu() { calls += "close" }
        override fun onRemoveFromContinueWatching(url: String) { calls += "remove_continue" }
        override fun onMarkAsNotWatched(url: String) { calls += "not_watched" }
        override fun onMarkAsWatched(movie: MovieItem) { calls += "watched" }
        override fun onMarkPreviousAsWatched(movie: MovieItem) { calls += "previous" }
        override fun onOpenDetails(movie: MovieItem) { calls += "details" }
        override fun onDontRecommend(movie: MovieItem) { calls += "dont_recommend" }
    }

    private fun build(
        options: Set<ContextMenuOption>,
        isFavorite: Boolean = false,
        handler: ContextMenuActionHandler = RecordingHandler(),
    ) = createStandardContextMenu(
        movie = movie,
        isFavorite = isFavorite,
        isWatchlist = false,
        handler = handler,
        options = options,
    )

    @Test
    fun `quick actions follow a fixed order, are capped at three and every menu button has an icon`() {
        val menu = build(
            setOf(
                ContextMenuOption.OPEN_DETAILS,
                ContextMenuOption.DONT_RECOMMEND,
                ContextMenuOption.WATCHLIST,
                ContextMenuOption.FAVORITES,
                ContextMenuOption.MARK_AS_WATCHED,
            ),
        )

        assertEquals(
            listOf(
                "ctx_favorites",
                "ctx_watchlist",
                "ctx_mark_watched",
            ),
            menu.quickActions.map { it.id },
        )
        assertEquals(5, menu.items.size)
        assertTrue(menu.items.all { (it as TiwiOverlayMenuItem.Button).icon != null })
    }

    @Test
    fun `a single quick action is not worth a separate row`() {
        val menu = build(setOf(ContextMenuOption.FAVORITES))

        assertTrue(menu.quickActions.isEmpty())
        assertEquals(1, menu.items.size)
    }

    @Test
    fun `favorite icon and label reflect the current state`() {
        val favorite = build(setOf(ContextMenuOption.FAVORITES), isFavorite = true)
            .items.single() as TiwiOverlayMenuItem.Button
        val notFavorite = build(setOf(ContextMenuOption.FAVORITES))
            .items.single() as TiwiOverlayMenuItem.Button

        assertEquals(R.drawable.ic_favorite, favorite.icon)
        assertEquals(TextValue.StringResource(R.string.common_remove_from_favorites), favorite.label)
        assertEquals(R.drawable.ic_favorite_empty, notFavorite.icon)
        assertEquals(TextValue.StringResource(R.string.common_add_to_favorites), notFavorite.label)
    }

    @Test
    fun `running a quick action performs it and closes the menu`() {
        val handler = RecordingHandler()
        val menu = build(
            setOf(ContextMenuOption.FAVORITES, ContextMenuOption.DONT_RECOMMEND),
            handler = handler,
        )

        menu.quickActions.first { it.id == "ctx_dont_recommend" }.onClick()

        assertEquals(listOf("dont_recommend", "close"), handler.calls)
    }

    @Test
    fun `watch on youtube keeps the menu open and is not a quick action`() {
        val menu = build(setOf(ContextMenuOption.FAVORITES, ContextMenuOption.WATCH_ON_YOUTUBE))

        assertTrue(menu.quickActions.isEmpty())
        assertNotNull(menu.items.firstOrNull { it.id == "ctx_watch_on_youtube" })
    }

    @Test
    fun `quick actions can be disabled to open the full menu directly`() {
        val menu = createStandardContextMenu(
            movie = movie,
            isFavorite = false,
            isWatchlist = false,
            handler = RecordingHandler(),
            options = setOf(ContextMenuOption.FAVORITES, ContextMenuOption.WATCHLIST),
            useQuickActions = false,
        )

        assertTrue(menu.quickActions.isEmpty())
        assertEquals(2, menu.items.size)
    }
}
