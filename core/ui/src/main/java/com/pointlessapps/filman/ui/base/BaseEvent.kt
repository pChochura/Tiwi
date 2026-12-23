package com.pointlessapps.filman.ui.base

import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem

interface TiwiEvent
typealias FilmanEvent = TiwiEvent

sealed interface BaseEvent : TiwiEvent {
    data class OpenMovieDetails(
        val url: String = "",
        val autoplay: Boolean = false,
        val episodeUrl: String? = null,
        val request: DetailsRequest? = null,
    ) : BaseEvent

    data class RemoveFromFavorites(
        val url: String,
    ) : BaseEvent

    data class AddToFavorites(
        val movie: MovieItem,
    ) : BaseEvent

    data class RemoveFromWatchlist(
        val url: String,
    ) : BaseEvent

    data class AddToWatchlist(
        val movie: MovieItem,
    ) : BaseEvent

    data class OpenContextMenu(
        val movie: MovieItem,
        val options: Set<ContextMenuOption> =
            setOf(
                ContextMenuOption.FAVORITES,
                ContextMenuOption.WATCHLIST,
                ContextMenuOption.MARK_AS_WATCHED,
                ContextMenuOption.MARK_AS_NOT_WATCHED,
                ContextMenuOption.DONT_RECOMMEND,
            ),
        /** When false the full overlay menu opens straight away instead of the quick actions. */
        val useQuickActions: Boolean = true,
    ) : BaseEvent

    /** Long press on a person: the menu with "Follow" or "Unfollow". */
    data class OpenPersonMenu(val person: ActorInfo) : BaseEvent

    /** Follows the person, or stops when they are followed already. */
    data class ToggleFollow(val person: ActorInfo) : BaseEvent

    data object CloseContextMenu : BaseEvent

    data class RemoveFromContinueWatching(
        val url: String,
    ) : BaseEvent

    data class MarkAsWatched(
        val movie: MovieItem,
    ) : BaseEvent

    data class MarkPreviousAsWatched(
        val movie: MovieItem,
    ) : BaseEvent

    data class MarkAsNotWatched(
        val url: String,
    ) : BaseEvent

    /** Hides the title (its whole series for an episode) from recommendation rows. */
    data class DontRecommend(
        val movie: MovieItem,
    ) : BaseEvent

    data class RecommendAgain(
        val url: String,
    ) : BaseEvent

    data class WatchOnYoutube(
        val movie: MovieItem,
    ) : BaseEvent

    /** The trailer feed card was clicked. */
    data object OpenDiscover : BaseEvent

    /** The screen is close to its last row: generate the next discovery row. */
    data object RequestNextGeneratedRow : BaseEvent

    /** "Show more" inside a generated row. */
    data class LoadMoreForGeneratedRow(val rowId: String) : BaseEvent
}
