package com.pointlessapps.filman.ui.base

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.rows.RowScope
import com.pointlessapps.filman.data.rows.buildSeenSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

abstract class BaseViewModel<State : StateWithShared<State>, Event : TiwiEvent, Effect>(
    initialState: State,
    protected val favoritesManager: FavoritesManager? = null,
    protected val watchlistManager: WatchlistManager? = null,
    protected val progressManager: ProgressManager? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _effect = Channel<Effect>(Channel.UNLIMITED)
    val effect = _effect.receiveAsFlow()

    protected val currentState: State get() = _state.value

    /** Endless discovery rows below the screen's fixed rows. Set by screens that support them. */
    protected var infiniteRows: InfiniteRowsController? = null

    protected fun currentSeenSet(): Set<String> = buildSeenSet(
        favorites = favoritesManager?.getFavorites().orEmpty(),
        watchlist = watchlistManager?.getWatchlist().orEmpty(),
        progress = progressManager?.progressItemsFlow?.value.orEmpty(),
    )

    /** Adds the title logo and age rating (one append_to_response request per title) to the hero. */
    protected fun enrichHero(repository: TiwiRepository, hero: List<MovieItem>) {
        if (hero.isEmpty()) return
        launchHandled {
            val enriched = repository.enrichHeroItems(hero)
            updateSharedState { state ->
                if (state.featuredItems.map { it.url } == hero.map { it.url }) {
                    state.copy(featuredItems = enriched)
                } else {
                    state
                }
            }
        }
    }

    protected fun createInfiniteRows(
        repository: TiwiRepository,
        scope: RowScope,
    ): InfiniteRowsController = InfiniteRowsController(
        coroutineScope = viewModelScope,
        repository = repository,
        rowScope = scope,
        sharedState = { currentState.shared },
        updateShared = ::updateSharedState,
        favorites = { favoritesManager?.getFavorites().orEmpty() },
        watchlist = { watchlistManager?.getWatchlist().orEmpty() },
        progress = { progressManager?.progressItemsFlow?.value.orEmpty() },
    ).also { infiniteRows = it }

    init {
        viewModelScope.launch {
            progressManager?.progressItemsFlow?.collect { list ->
                val map = buildMap {
                    list.reversed().forEach {
                        put(it.url, it.progressPercentage)
                        if (it.parentUrl != null) {
                            val progress = if (it is ProgressItem.Watched && it.hasNextEpisode) {
                                0f
                            } else {
                                it.progressPercentage
                            }
                            put(it.parentUrl!!, progress)
                        }
                    }
                }
                updateSharedState { it.copy(progressMap = map) }
            }
        }
    }

    protected fun updateState(updater: (State) -> State) {
        _state.update(updater)
    }

    protected fun updateSharedState(updater: (SharedState) -> SharedState) {
        updateState { it.copyWithShared(updater(it.shared)) }
    }

    protected fun sendEffect(effect: Effect) {
        _effect.trySend(effect)
    }

    fun onEvent(event: TiwiEvent) {
        if (event is BaseEvent) {
            handleBaseEvent(event)
        } else {
            @Suppress("UNCHECKED_CAST")
            handleEvent(event as Event)
        }
    }

    protected open fun handleBaseEvent(event: BaseEvent) {
        when (event) {
            is BaseEvent.OpenMovieDetails -> {
                getNavigateToDetailsEffect(
                    event.url,
                    event.autoplay,
                    event.episodeUrl,
                    event.request,
                )?.let(::sendEffect)
            }

            is BaseEvent.RemoveFromFavorites -> favoritesManager?.removeFavorite(event.url)
            is BaseEvent.AddToFavorites -> favoritesManager?.addFavorite(event.movie)
            is BaseEvent.RemoveFromWatchlist -> watchlistManager?.removeFromWatchlist(event.url)
            is BaseEvent.AddToWatchlist -> watchlistManager?.addToWatchlist(event.movie)
            is BaseEvent.RemoveFromContinueWatching -> progressManager?.removeProgress(event.url)
            is BaseEvent.MarkAsWatched -> {
                progressManager?.markAsWatched(event.movie)
                watchlistManager?.removeFromWatchlist(event.movie.url)
            }

            is BaseEvent.MarkAsNotWatched -> progressManager?.markAsNotWatched(event.url)
            is BaseEvent.MarkPreviousAsWatched -> Unit
            is BaseEvent.WatchOnYoutube -> Unit
            is BaseEvent.OpenContextMenu -> {
                val menuData = buildStandardOverlayContextMenu(
                    movie = event.movie,
                    progressMap = currentState.shared.progressMap,
                    favoritesManager = favoritesManager,
                    watchlistManager = watchlistManager,
                    options = event.options,
                    onEvent = ::onEvent,
                )
                updateSharedState { it.copy(overlayMenuData = menuData) }
            }

            is BaseEvent.CloseContextMenu -> {
                updateSharedState { it.copy(overlayMenuData = null) }
            }

            is BaseEvent.RequestNextGeneratedRow -> infiniteRows?.requestNext()
            is BaseEvent.LoadMoreForGeneratedRow -> infiniteRows?.loadMoreInRow(event.rowId)
        }
    }

    protected abstract fun handleEvent(event: Event)

    protected open fun getNavigateToDetailsEffect(
        url: String,
        autoplay: Boolean,
        episodeUrl: String? = null,
        request: DetailsRequest? = null,
    ): Effect? = null

    protected abstract fun getAuthErrorEffect(): Effect?

    protected fun launchHandled(
        context: CoroutineContext = EmptyCoroutineContext,
        onError: ((Throwable) -> Unit)? = null,
        block: suspend CoroutineScope.() -> Unit,
    ) = viewModelScope.launch(context) {
        runCatching { block() }.onFailure { t ->
            onError?.invoke(t) ?: handleError(t)
        }
    }

    protected open fun handleError(t: Throwable) = Unit
}
