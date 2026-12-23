package com.pointlessapps.filman.ui.discover

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.home.DiscoverItem
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.ui.base.SharedState
import com.pointlessapps.filman.ui.base.StateWithShared
import com.pointlessapps.filman.ui.base.TiwiEvent
import com.pointlessapps.filman.ui.components.trailer.ResolvedTrailer

sealed interface DiscoverEvent : TiwiEvent {
    data object Next : DiscoverEvent
    data object Previous : DiscoverEvent

    /** Load again after nothing could be loaded. */
    data object Retry : DiscoverEvent

    /** The stream of the title [url] broke at [positionMs]. */
    data class TrailerFailed(val url: String, val positionMs: Long) : DiscoverEvent
}

/** The trailer of one title. A title without a state has not been looked up. */
@Immutable
sealed interface TrailerState {
    data object Loading : TrailerState
    data class Ready(val trailer: ResolvedTrailer, val startPositionMs: Long = 0L) : TrailerState
    data object Unavailable : TrailerState
}

@Immutable
data class DiscoverState(
    override val shared: SharedState = SharedState(),
    val items: List<DiscoverItem> = emptyList(),
    val index: Int = 0,
    /** By the url of the title. */
    val trailers: Map<String, TrailerState> = emptyMap(),
    /** The last attempt to load titles brought nothing. */
    val loadFailed: Boolean = false,
    val favoriteUrls: Set<String> = emptySet(),
    val watchlistUrls: Set<String> = emptySet(),
) : StateWithShared<DiscoverState> {
    val current: DiscoverItem? get() = items.getOrNull(index)

    override fun copyWithShared(shared: SharedState) = copy(shared = shared)
}

sealed interface DiscoverEffect {
    data object NavigateToAuth : DiscoverEffect

    data class NavigateToDetails(val request: DetailsRequest, val autoplay: Boolean) : DiscoverEffect
}
