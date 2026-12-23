package com.pointlessapps.filman.ui.discover

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.home.DiscoverFeed
import com.pointlessapps.filman.data.home.DiscoverItem
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.recommendation.RecommendationManager
import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import com.pointlessapps.filman.data.telemetry.Diag
import com.pointlessapps.filman.data.telemetry.contentData
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.BaseViewModel
import com.pointlessapps.filman.ui.components.trailer.TrailerResolver
import com.pointlessapps.filman.ui.core.AppToaster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlin.random.Random

/**
 * The trailer feed: a growing list of titles picked for the user, one shown at a time. The streams
 * of the shown title and the next ones are looked up ahead; a coming title without a playable
 * trailer is left out before the user gets to it.
 */
class DiscoverViewModel(
    private val repository: TiwiRepository,
    private val recommendationManager: RecommendationManager,
    favoritesManager: FavoritesManager,
    watchlistManager: WatchlistManager,
    progressManager: ProgressManager,
    dislikedManager: DislikedManager,
    private val trailerResolver: TrailerResolver,
    private val rng: Random = Random.Default,
) : BaseViewModel<DiscoverState, DiscoverEvent, DiscoverEffect>(
    initialState = DiscoverState(),
    favoritesManager = favoritesManager,
    watchlistManager = watchlistManager,
    progressManager = progressManager,
    dislikedManager = dislikedManager,
) {
    private var loadJob: Job? = null
    private var recommendationsPage = 1
    private val lookedUp = HashSet<String>()

    /** Fresh streams requested per title after one broke. */
    private val retries = HashMap<String, Int>()
    private var deepestIndex = 0

    init {
        Analytics.instance.track(AnalyticsEvent.DISCOVER_OPENED)
        launchHandled {
            favoritesManager.favoritesFlow.collect { list ->
                updateState { state -> state.copy(favoriteUrls = list.mapTo(HashSet()) { it.url }) }
            }
        }
        launchHandled {
            watchlistManager.watchlistFlow.collect { list ->
                updateState { state -> state.copy(watchlistUrls = list.mapTo(HashSet()) { it.url }) }
            }
        }
        loadMore()
    }

    override fun handleEvent(event: DiscoverEvent) {
        when (event) {
            DiscoverEvent.Next -> next()
            DiscoverEvent.Previous -> if (currentState.index > 0) show(currentState.index - 1)
            DiscoverEvent.Retry -> loadMore()
            is DiscoverEvent.TrailerFailed -> onTrailerFailed(event.url, event.positionMs)
        }
    }

    override fun handleBaseEvent(event: BaseEvent) {
        super.handleBaseEvent(event)
        if (event is BaseEvent.DontRecommend) remove(event.movie.url)
    }

    private fun next() {
        val state = currentState
        when {
            state.index < state.items.lastIndex -> show(state.index + 1)
            state.loadFailed -> {
                AppToaster.show(R.string.discover_load_failed)
                loadMore()
            }
        }
    }

    private fun show(index: Int) {
        updateState { state ->
            val url = state.items[index].movie.url
            // Coming back to a title whose trailer did not play tries it again.
            val trailers = if (state.trailers[url] == TrailerState.Unavailable) state.trailers - url else state.trailers
            state.copy(index = index, trailers = trailers)
        }
        deepestIndex = maxOf(deepestIndex, index)
        prepareAhead()
    }

    /** Takes a title out; the next one moves into its place. */
    private fun remove(url: String) {
        updateState { state ->
            val position = state.items.indexOfFirst { it.movie.url == url }
            if (position < 0) return@updateState state
            val items = state.items.filterIndexed { i, _ -> i != position }
            val index = if (position < state.index) state.index - 1 else state.index
            state.copy(items = items, index = index.coerceIn(0, maxOf(0, items.lastIndex)))
        }
        prepareAhead()
    }

    /** Looks up the streams of the shown and the next titles, and more titles near the end. */
    private fun prepareAhead() {
        val state = currentState
        state.items.drop(state.index).take(1 + RESOLVE_AHEAD)
            .filter { it.movie.url !in state.trailers }
            .forEach { resolve(it) }
        if (state.items.size - state.index <= LOAD_AHEAD && !state.loadFailed) loadMore()
    }

    private fun loadMore() {
        if (loadJob?.isActive == true) return
        updateState { it.copy(loadFailed = false) }
        updateSharedState { it.copy(isLoading = true) }
        loadJob = launchHandled(onError = { onLoaded(emptyList()) }) {
            val recommended = try {
                recommendationManager.getPersonalizedRecommendations(recommendationsPage).first
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.w(TAG, "Recommendations failed", e)
                emptyList()
            }
            val batch = DiscoverFeed.loadBatch(
                repository = repository,
                recommended = recommended,
                favorites = favoritesManager?.getFavorites().orEmpty(),
                watchlist = watchlistManager?.getWatchlist().orEmpty(),
                progress = progressManager?.progressItemsFlow?.value.orEmpty(),
                dislikedKeys = dislikedManager?.state?.value?.keys.orEmpty(),
                shown = lookedUp,
                rng = rng,
            )
            if (batch.isNotEmpty()) recommendationsPage++
            onLoaded(batch)
        }
    }

    private fun onLoaded(batch: List<DiscoverItem>) {
        loadJob = null
        updateState { it.copy(items = it.items + batch, loadFailed = batch.isEmpty()) }
        updateSharedState { it.copy(isLoading = false) }
        prepareAhead()
    }

    private fun resolve(item: DiscoverItem, startPositionMs: Long = 0L) {
        val url = item.movie.url
        setTrailer(url, TrailerState.Loading)
        launchHandled {
            val trailer = try {
                trailerResolver.resolve(item.movie, item.trailerPageUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.w(TAG, "Trailer lookup failed for $url", e)
                null
            }
            when {
                trailer != null -> setTrailer(url, TrailerState.Ready(trailer, startPositionMs))
                currentState.items.drop(currentState.index + 1).any { it.movie.url == url } -> remove(url)
                else -> giveUp(item.movie)
            }
        }
    }

    /** Some YouTube links stop working partway; a fresh one normally plays on from there. */
    private fun onTrailerFailed(url: String, positionMs: Long) {
        val item = currentState.items.firstOrNull { it.movie.url == url } ?: return
        val retry = retries.getOrDefault(url, 0)
        if (retry < MAX_RETRIES) {
            retries[url] = retry + 1
            resolve(item, positionMs)
        } else {
            retries -= url
            giveUp(item.movie)
        }
    }

    private fun giveUp(movie: MovieItem) {
        Analytics.instance.track(AnalyticsEvent.TRAILER_FAILED, contentData(movie.url, movie.isTvShow))
        setTrailer(movie.url, TrailerState.Unavailable)
    }

    private fun setTrailer(url: String, trailer: TrailerState) =
        updateState { it.copy(trailers = it.trailers + (url to trailer)) }

    override fun describeOpenSource(url: String): Map<String, Any?> = mapOf("source" to "discover_feed")

    override fun getNavigateToDetailsEffect(
        url: String,
        autoplay: Boolean,
        episodeUrl: String?,
        request: DetailsRequest?,
    ): DiscoverEffect = DiscoverEffect.NavigateToDetails(request ?: DetailsRequest.Url(url), autoplay)

    override fun getAuthErrorEffect(): DiscoverEffect = DiscoverEffect.NavigateToAuth

    override fun onCleared() {
        Analytics.instance.track(AnalyticsEvent.DISCOVER_CLOSED, mapOf("swipe_depth" to deepestIndex + 1))
        super.onCleared()
    }

    private companion object {
        const val TAG = "Discover"

        /** Titles after the shown one whose streams are looked up in advance. */
        const val RESOLVE_AHEAD = 2

        /** More titles are loaded when this many or fewer are left, the shown one included. */
        const val LOAD_AHEAD = 4
        const val MAX_RETRIES = 2
    }
}
