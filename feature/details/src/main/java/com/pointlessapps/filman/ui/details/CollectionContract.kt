package com.pointlessapps.filman.ui.details

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.base.SharedState
import com.pointlessapps.filman.ui.base.StateWithShared
import com.pointlessapps.filman.ui.base.TiwiEvent

sealed interface CollectionEvent : TiwiEvent {
    /** Loads the collection of the movie at [url]. */
    data class Load(val url: String) : CollectionEvent
}

@Immutable
data class CollectionState(
    override val shared: SharedState = SharedState(isLoading = true),
    val movies: List<MovieItem> = emptyList(),
) : StateWithShared<CollectionState> {
    override fun copyWithShared(shared: SharedState) = copy(shared = shared)
}

sealed interface CollectionEffect {
    data object NavigateToAuth : CollectionEffect

    data class NavigateToDetails(
        val request: DetailsRequest,
    ) : CollectionEffect
}
