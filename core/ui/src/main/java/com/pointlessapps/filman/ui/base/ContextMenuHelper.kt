package com.pointlessapps.filman.ui.base

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.OverlayMenuData
import com.pointlessapps.filman.ui.components.QuickAction
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.core.TextValue

enum class ContextMenuOption {
    REMOVE_FROM_CONTINUE_WATCHING,
    MARK_AS_WATCHED,
    MARK_AS_NOT_WATCHED,
    MARK_PREVIOUS_AS_WATCHED,
    FAVORITES,
    WATCHLIST,
    OPEN_DETAILS,
    WATCH_ON_YOUTUBE,
    DONT_RECOMMEND,
}

interface ContextMenuActionHandler {
    fun onRemoveFromFavorites(url: String)

    fun onAddToFavorites(movie: MovieItem)

    fun onRemoveFromWatchlist(url: String)

    fun onAddToWatchlist(movie: MovieItem)

    fun onCloseContextMenu()

    fun onRemoveFromContinueWatching(url: String)

    fun onMarkAsNotWatched(url: String)

    fun onMarkAsWatched(movie: MovieItem)

    fun onMarkPreviousAsWatched(movie: MovieItem)

    fun onOpenDetails(movie: MovieItem)

    fun onWatchOnYoutube(movie: MovieItem) {}

    fun onDontRecommend(movie: MovieItem) {}
}

/** One context action, shown as a button of the full menu and optionally as a quick action icon. */
private class ContextAction(
    val id: String,
    @DrawableRes val icon: Int,
    @StringRes val label: Int,
    /** Position in the quick action row, or null when the action only belongs in the full menu. */
    val quickOrder: Int? = null,
    val isLoading: Boolean = false,
    val closesMenu: Boolean = true,
    val onClick: () -> Unit,
)

private const val MAX_QUICK_ACTIONS = 3

fun createStandardContextMenu(
    movie: MovieItem,
    isFavorite: Boolean,
    isWatchlist: Boolean,
    handler: ContextMenuActionHandler,
    options: Set<ContextMenuOption> = setOf(ContextMenuOption.FAVORITES),
    isSearchingYoutube: Boolean = false,
    useQuickActions: Boolean = true,
): OverlayMenuData {
    val actions = buildList {
        if (ContextMenuOption.REMOVE_FROM_CONTINUE_WATCHING in options) {
            add(
                ContextAction(
                    id = "ctx_remove_continue",
                    icon = R.drawable.ic_visibility_off,
                    label = R.string.common_remove_from_continue_watching,
                    quickOrder = -1,
                    onClick = { handler.onRemoveFromContinueWatching(movie.url) },
                ),
            )
        }

        if (ContextMenuOption.OPEN_DETAILS in options) {
            add(
                ContextAction(
                    id = "ctx_open_details",
                    icon = R.drawable.ic_info,
                    label = R.string.common_open_details,
                    quickOrder = 5,
                    onClick = { handler.onOpenDetails(movie) },
                ),
            )
        }

        if (ContextMenuOption.MARK_AS_NOT_WATCHED in options) {
            add(
                ContextAction(
                    id = "ctx_mark_not_watched",
                    icon = R.drawable.ic_replay,
                    label = R.string.common_mark_as_not_watched,
                    quickOrder = 2,
                    onClick = { handler.onMarkAsNotWatched(movie.url) },
                ),
            )
        }

        if (ContextMenuOption.MARK_AS_WATCHED in options) {
            add(
                ContextAction(
                    id = "ctx_mark_watched",
                    icon = R.drawable.ic_check,
                    label = R.string.common_mark_as_watched,
                    quickOrder = 2,
                    onClick = { handler.onMarkAsWatched(movie) },
                ),
            )
        }

        if (ContextMenuOption.MARK_PREVIOUS_AS_WATCHED in options) {
            add(
                ContextAction(
                    id = "ctx_mark_previous_watched",
                    icon = R.drawable.ic_check,
                    label = R.string.common_mark_previous_as_watched,
                    onClick = { handler.onMarkPreviousAsWatched(movie) },
                ),
            )
        }

        if (ContextMenuOption.FAVORITES in options) {
            add(
                if (isFavorite) {
                    ContextAction(
                        id = "ctx_favorites",
                        icon = R.drawable.ic_favorite,
                        label = R.string.common_remove_from_favorites,
                        quickOrder = 0,
                        onClick = { handler.onRemoveFromFavorites(movie.url) },
                    )
                } else {
                    ContextAction(
                        id = "ctx_favorites",
                        icon = R.drawable.ic_favorite_empty,
                        label = R.string.common_add_to_favorites,
                        quickOrder = 0,
                        onClick = { handler.onAddToFavorites(movie) },
                    )
                },
            )
        }

        if (ContextMenuOption.WATCHLIST in options) {
            add(
                if (isWatchlist) {
                    ContextAction(
                        id = "ctx_watchlist",
                        icon = R.drawable.ic_bookmark,
                        label = R.string.common_remove_from_watchlist,
                        quickOrder = 1,
                        onClick = { handler.onRemoveFromWatchlist(movie.url) },
                    )
                } else {
                    ContextAction(
                        id = "ctx_watchlist",
                        icon = R.drawable.ic_bookmark_border,
                        label = R.string.common_add_to_watchlist,
                        quickOrder = 1,
                        onClick = { handler.onAddToWatchlist(movie) },
                    )
                },
            )
        }

        if (ContextMenuOption.DONT_RECOMMEND in options) {
            add(
                ContextAction(
                    id = "ctx_dont_recommend",
                    icon = R.drawable.ic_block,
                    label = R.string.common_dont_recommend,
                    quickOrder = 4,
                    onClick = { handler.onDontRecommend(movie) },
                ),
            )
        }

        if (ContextMenuOption.WATCH_ON_YOUTUBE in options) {
            add(
                ContextAction(
                    id = "ctx_watch_on_youtube",
                    icon = R.drawable.ic_trailer,
                    label = R.string.common_watch_on_youtube,
                    isLoading = isSearchingYoutube,
                    closesMenu = false,
                    onClick = { if (!isSearchingYoutube) handler.onWatchOnYoutube(movie) },
                ),
            )
        }
    }

    val quickActions = actions
        .filter { it.quickOrder != null && it.closesMenu }
        .sortedBy { it.quickOrder }
        .take(MAX_QUICK_ACTIONS)
        .map { action ->
            QuickAction(
                id = action.id,
                icon = action.icon,
                label = TextValue.StringResource(action.label),
                onClick = {
                    action.onClick()
                    handler.onCloseContextMenu()
                },
            )
        }

    return OverlayMenuData(
        title = TextValue.DynamicString(movie.titlePl),
        items = actions.map { action ->
            TiwiOverlayMenuItem.Button(
                id = action.id,
                label = TextValue.StringResource(action.label),
                value = null,
                isLoading = action.isLoading,
                icon = action.icon,
                onClick = {
                    action.onClick()
                    if (action.closesMenu) handler.onCloseContextMenu()
                },
            )
        },
        // A single icon is no shortcut: open the regular menu instead
        quickActions = if (useQuickActions && quickActions.size >= 2) quickActions else emptyList(),
    )
}
