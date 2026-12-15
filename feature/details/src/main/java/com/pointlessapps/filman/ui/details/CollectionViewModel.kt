package com.pointlessapps.filman.ui.details

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.ui.base.BaseViewModel
import com.pointlessapps.filman.ui.core.TextValue

/** The titles of one movie collection, loaded from the details of a movie that belongs to it. */
class CollectionViewModel(
    private val repository: TiwiRepository,
    favoritesManager: FavoritesManager,
    watchlistManager: WatchlistManager,
    progressManager: ProgressManager,
) : BaseViewModel<CollectionState, CollectionEvent, CollectionEffect>(
    initialState = CollectionState(),
    favoritesManager = favoritesManager,
    watchlistManager = watchlistManager,
    progressManager = progressManager,
) {
    private var loadedUrl: String? = null

    override fun getAuthErrorEffect(): CollectionEffect = CollectionEffect.NavigateToAuth

    override fun getNavigateToDetailsEffect(
        url: String,
        autoplay: Boolean,
        episodeUrl: String?,
        request: DetailsRequest?,
    ): CollectionEffect = CollectionEffect.NavigateToDetails(request ?: DetailsRequest.Url(url))

    override fun handleEvent(event: CollectionEvent) {
        when (event) {
            is CollectionEvent.Load -> load(event.url)
        }
    }

    private fun load(url: String) {
        if (loadedUrl == url && currentState.movies.isNotEmpty()) return
        loadedUrl = url
        updateSharedState { it.copy(isLoading = true, errorMessage = null) }
        launchHandled(
            onError = { t ->
                loadedUrl = null
                updateSharedState {
                    it.copy(
                        isLoading = false,
                        errorMessage = t.message?.let(TextValue::DynamicString)
                            ?: TextValue.StringResource(R.string.error_unknown),
                    )
                }
                handleError(t)
            },
        ) {
            val details = repository.getMediaDetails(url, isTvShow = false)
            val movies = details?.collectionMovies.orEmpty()
            updateState {
                it.copy(
                    shared = it.shared.copy(isLoading = false, errorMessage = null),
                    movies = movies,
                )
            }
        }
    }
}
