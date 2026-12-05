package com.pointlessapps.filman.ui.base

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.OverlayMenuData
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
}

fun createStandardContextMenu(
    movie: MovieItem,
    isFavorite: Boolean,
    isWatchlist: Boolean,
    handler: ContextMenuActionHandler,
    options: Set<ContextMenuOption> = setOf(ContextMenuOption.FAVORITES),
    isSearchingYoutube: Boolean = false,
): OverlayMenuData =
    OverlayMenuData(
        title = TextValue.DynamicString(movie.titlePl),
        items =
            buildList {
                if (ContextMenuOption.REMOVE_FROM_CONTINUE_WATCHING in options) {
                    add(
                        TiwiOverlayMenuItem.Button(
                            label = TextValue.StringResource(R.string.common_remove_from_continue_watching),
                            onClick = {
                                handler.onRemoveFromContinueWatching(movie.url)
                                handler.onCloseContextMenu()
                            },
                        ),
                    )
                }

                if (ContextMenuOption.OPEN_DETAILS in options) {
                    add(
                        TiwiOverlayMenuItem.Button(
                            label = TextValue.StringResource(R.string.common_open_details),
                            onClick = {
                                handler.onOpenDetails(movie)
                                handler.onCloseContextMenu()
                            },
                        ),
                    )
                }

                if (ContextMenuOption.MARK_AS_NOT_WATCHED in options) {
                    add(
                        TiwiOverlayMenuItem.Button(
                            label = TextValue.StringResource(R.string.common_mark_as_not_watched),
                            onClick = {
                                handler.onMarkAsNotWatched(movie.url)
                                handler.onCloseContextMenu()
                            },
                        ),
                    )
                }

                if (ContextMenuOption.MARK_AS_WATCHED in options) {
                    add(
                        TiwiOverlayMenuItem.Button(
                            label = TextValue.StringResource(R.string.common_mark_as_watched),
                            onClick = {
                                handler.onMarkAsWatched(movie)
                                handler.onCloseContextMenu()
                            },
                        ),
                    )
                }

                if (ContextMenuOption.MARK_PREVIOUS_AS_WATCHED in options) {
                    add(
                        TiwiOverlayMenuItem.Button(
                            label = TextValue.StringResource(R.string.common_mark_previous_as_watched),
                            onClick = {
                                handler.onMarkPreviousAsWatched(movie)
                                handler.onCloseContextMenu()
                            },
                        ),
                    )
                }

                if (ContextMenuOption.FAVORITES in options) {
                    if (isFavorite) {
                        add(
                            TiwiOverlayMenuItem.Button(
                                label = TextValue.StringResource(R.string.common_remove_from_favorites),
                                onClick = {
                                    handler.onRemoveFromFavorites(movie.url)
                                    handler.onCloseContextMenu()
                                },
                            ),
                        )
                    } else {
                        add(
                            TiwiOverlayMenuItem.Button(
                                label = TextValue.StringResource(R.string.common_add_to_favorites),
                                onClick = {
                                    handler.onAddToFavorites(movie)
                                    handler.onCloseContextMenu()
                                },
                            ),
                        )
                    }
                }

                if (ContextMenuOption.WATCHLIST in options) {
                    if (isWatchlist) {
                        add(
                            TiwiOverlayMenuItem.Button(
                                label = TextValue.StringResource(R.string.common_remove_from_watchlist),
                                onClick = {
                                    handler.onRemoveFromWatchlist(movie.url)
                                    handler.onCloseContextMenu()
                                },
                            ),
                        )
                    } else {
                        add(
                            TiwiOverlayMenuItem.Button(
                                label = TextValue.StringResource(R.string.common_add_to_watchlist),
                                onClick = {
                                    handler.onAddToWatchlist(movie)
                                    handler.onCloseContextMenu()
                                },
                            ),
                        )
                    }
                }

                if (ContextMenuOption.WATCH_ON_YOUTUBE in options) {
                    add(
                        TiwiOverlayMenuItem.Button(
                            label = TextValue.StringResource(R.string.common_watch_on_youtube),
                            isLoading = isSearchingYoutube,
                            onClick = {
                                if (!isSearchingYoutube) {
                                    handler.onWatchOnYoutube(movie)
                                }
                            },
                        ),
                    )
                }
            },
    )
