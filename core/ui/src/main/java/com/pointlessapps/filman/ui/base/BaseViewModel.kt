package com.pointlessapps.filman.ui.base

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.follow.FollowedPeopleManager
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.PromptStateManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.rows.RowScope
import com.pointlessapps.filman.data.rows.buildSeenSet
import com.pointlessapps.filman.data.telemetry.IoFailures
import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.contentData
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.components.OverlayMenuData
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.core.AppToaster
import com.pointlessapps.filman.ui.core.TextValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

abstract class BaseViewModel<State : StateWithShared<State>, Event : TiwiEvent, Effect>(
    initialState: State,
    protected val favoritesManager: FavoritesManager? = null,
    protected val watchlistManager: WatchlistManager? = null,
    protected val progressManager: ProgressManager? = null,
    /** When set, titles the user chose "Don't recommend" are hidden from the rows of this screen. */
    protected val dislikedManager: DislikedManager? = null,
    /** Set by screens that show people, so they can be followed there. */
    protected val followedPeopleManager: FollowedPeopleManager? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _effect = Channel<Effect>(Channel.UNLIMITED)
    val effect = _effect.receiveAsFlow()

    protected val currentState: State get() = _state.value

    /** Endless discovery rows below the screen's fixed rows. Set by screens that support them. */
    protected var infiniteRows: InfiniteRowsController? = null

    /** Question cards of the screen, set by screens that show them (see [createPrompts]). */
    var prompts: PromptController? = null
        private set

    /** The collection banner of screens that show one (see [createCollectionBanner]). */
    var collectionBanner: CollectionBannerController? = null
        private set

    protected fun createCollectionBanner(repository: TiwiRepository): CollectionBannerController =
        CollectionBannerController(viewModelScope, repository, favoritesManager, progressManager)
            .also { collectionBanner = it }

    /** Starts the question cards of [scope], drawing from the titles in the screen's fixed rows. */
    protected fun createPrompts(
        repository: TiwiRepository,
        promptStateManager: PromptStateManager?,
        scope: PromptScope,
        newEpisodes: Flow<List<MovieItem>> = flowOf(emptyList()),
    ): PromptController {
        val rows = { s: State -> s.shared.moviesSections.flatMap { section -> section.movies.map { it.movieItem } } }
        return PromptController(
            coroutineScope = viewModelScope,
            scope = scope,
            repository = repository,
            favoritesManager = favoritesManager,
            watchlistManager = watchlistManager,
            progressManager = progressManager,
            dislikedManager = dislikedManager,
            promptStateManager = promptStateManager,
            candidates = state.map(rows).distinctUntilChanged(),
            newEpisodes = newEpisodes,
            extraPool = { rows(currentState) },
            dispatch = ::onEvent,
        ).also { prompts = it }
    }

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
        dislikedManager?.let { manager ->
            viewModelScope.launch {
                manager.state.collect { updateState { it } }
            }
        }
        followedPeopleManager?.let { manager ->
            viewModelScope.launch {
                manager.state.map { state -> state.followed.mapTo(HashSet()) { it.id } }
                    .distinctUntilChanged()
                    .collect { ids -> updateSharedState { it.copy(followedPersonIds = ids) } }
            }
        }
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
        _state.update { withoutDislikedTitles(updater(it)) }
    }

    /** Single write path of the state, so every row source is filtered the same way. */
    private fun withoutDislikedTitles(state: State): State {
        val keys = dislikedManager?.state?.value?.keys?.takeIf { it.isNotEmpty() } ?: return state
        fun MovieItem.isBlocked() = DislikedManager.keyOf(url, isTvShow) in keys

        val shared = state.shared
        val featured = shared.featuredItems
        val sections = shared.moviesSections
        val generated = shared.generatedRows
        val hasBlockedTitles = featured.any { it.isBlocked() } ||
            sections.any { section -> section.movies.any { it.movieItem.isBlocked() } } ||
            generated.any { section -> section.movies.any { it.movieItem.isBlocked() } }
        if (!hasBlockedTitles) return state

        fun MoviesSection.withoutBlocked() = copy(movies = movies.filterNot { it.movieItem.isBlocked() })
        return state.copyWithShared(
            shared.copy(
                featuredItems = featured.filterNot { it.isBlocked() },
                moviesSections = sections.map { it.withoutBlocked() },
                generatedRows = generated.map { it.withoutBlocked() }
                    .filter { it.movies.isNotEmpty() || it.hasMore },
            ),
        )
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
                trackItemOpened(event.url)
                getNavigateToDetailsEffect(
                    event.url,
                    event.autoplay,
                    event.episodeUrl,
                    event.request,
                )?.let(::sendEffect)
            }

            is BaseEvent.RemoveFromFavorites -> {
                favoritesManager?.removeFavorite(event.url)
                Analytics.instance.track(AnalyticsEvent.FAVORITE_REMOVED, contentData(event.url))
                AppToaster.show(R.string.toast_removed_from_favorites)
            }

            is BaseEvent.AddToFavorites -> {
                favoritesManager?.addFavorite(event.movie)
                Analytics.instance.track(
                    AnalyticsEvent.FAVORITE_ADDED,
                    contentData(event.movie.url, event.movie.isTvShow),
                )
                AppToaster.show(R.string.toast_added_to_favorites)
            }

            is BaseEvent.RemoveFromWatchlist -> {
                watchlistManager?.removeFromWatchlist(event.url)
                Analytics.instance.track(AnalyticsEvent.WATCHLIST_REMOVED, contentData(event.url))
                AppToaster.show(R.string.toast_removed_from_watchlist)
            }

            is BaseEvent.AddToWatchlist -> {
                watchlistManager?.addToWatchlist(event.movie)
                Analytics.instance.track(
                    AnalyticsEvent.WATCHLIST_ADDED,
                    contentData(event.movie.url, event.movie.isTvShow),
                )
                AppToaster.show(R.string.toast_added_to_watchlist)
            }

            is BaseEvent.RemoveFromContinueWatching -> {
                progressManager?.removeProgress(event.url)
                Analytics.instance.track(AnalyticsEvent.HISTORY_ITEM_REMOVED, contentData(event.url))
                AppToaster.show(R.string.toast_removed_from_continue_watching)
            }

            is BaseEvent.MarkAsWatched -> {
                progressManager?.markAsWatched(event.movie)
                watchlistManager?.removeFromWatchlist(event.movie.url)
                AppToaster.show(R.string.toast_marked_as_watched)
            }

            is BaseEvent.MarkAsNotWatched -> {
                progressManager?.markAsNotWatched(event.url)
                AppToaster.show(R.string.toast_progress_reset)
            }

            is BaseEvent.DontRecommend -> {
                dislikedManager?.addDisliked(event.movie)
                Analytics.instance.track(
                    AnalyticsEvent.DONT_RECOMMEND,
                    contentData(event.movie.url, event.movie.isTvShow) +
                        (infiniteRows?.describeItem(event.movie.url) ?: emptyMap()),
                )
                AppToaster.show(R.string.toast_dont_recommend)
            }

            is BaseEvent.RecommendAgain -> {
                dislikedManager?.removeDisliked(event.url)
                AppToaster.show(R.string.toast_recommend_again)
            }

            is BaseEvent.MarkPreviousAsWatched -> Unit
            is BaseEvent.WatchOnYoutube -> Unit
            is BaseEvent.OpenDiscover -> Unit
            is BaseEvent.OpenContextMenu -> {
                val menuData = buildStandardOverlayContextMenu(
                    movie = event.movie,
                    progressMap = currentState.shared.progressMap,
                    favoritesManager = favoritesManager,
                    watchlistManager = watchlistManager,
                    options = if (dislikedManager == null) {
                        event.options - ContextMenuOption.DONT_RECOMMEND
                    } else {
                        event.options
                    },
                    onEvent = ::onEvent,
                    useQuickActions = event.useQuickActions,
                )
                updateSharedState { it.copy(overlayMenuData = menuData) }
            }

            is BaseEvent.OpenPersonMenu -> updateSharedState { it.copy(overlayMenuData = personMenu(event.person)) }
            is BaseEvent.ToggleFollow -> toggleFollow(event.person)

            is BaseEvent.CloseContextMenu -> {
                updateSharedState { it.copy(overlayMenuData = null) }
            }

            is BaseEvent.RequestNextGeneratedRow -> infiniteRows?.requestNext()
            is BaseEvent.LoadMoreForGeneratedRow -> infiniteRows?.loadMoreInRow(event.rowId)
        }
    }

    private fun personMenu(person: ActorInfo): OverlayMenuData {
        val isFollowed = person.url in currentState.shared.followedPersonIds
        return OverlayMenuData(
            title = TextValue.DynamicString(person.name),
            items = listOf(
                TiwiOverlayMenuItem.Button(
                    id = "ctx_follow",
                    label = TextValue.StringResource(if (isFollowed) R.string.person_unfollow else R.string.person_follow),
                    icon = if (isFollowed) R.drawable.ic_close else R.drawable.ic_person_add,
                    onClick = {
                        onEvent(BaseEvent.ToggleFollow(person))
                        onEvent(BaseEvent.CloseContextMenu)
                    },
                ),
            ),
        )
    }

    private fun toggleFollow(person: ActorInfo) {
        val manager = followedPeopleManager ?: return
        val message = when {
            person.url in currentState.shared.followedPersonIds -> {
                manager.unfollow(person.url)
                R.string.toast_person_unfollowed
            }

            manager.follow(person.url, person.name, person.avatarUrl.orEmpty()) -> R.string.toast_person_followed
            else -> R.string.toast_follow_limit
        }
        AppToaster.show(message)
    }

    protected abstract fun handleEvent(event: Event)

    /** Screen-specific rows (e.g. Home's continue watching) that are not in [SharedState]. */
    protected open fun describeOpenSource(url: String): Map<String, Any?>? = null

    /** Where a title was opened from: a generated row (with its kind and position) or a fixed section. */
    private fun trackItemOpened(url: String) {
        val shared = currentState.shared
        val source = infiniteRows?.describeItem(url)
            ?: shared.moviesSections.withIndex().firstNotNullOfOrNull { (index, section) ->
                val position = section.movies.indexOfFirst { it.movieItem.url == url }
                if (position < 0) {
                    null
                } else {
                    mapOf(
                        "source" to "fixed_row",
                        "row_id" to section.rowId,
                        "row_index" to index + 1,
                        "position" to position + 1,
                    )
                }
            }
            ?: if (shared.featuredItems.any { it.url == url }) mapOf("source" to "featured") else null
            ?: describeOpenSource(url)
            ?: mapOf("source" to "other")
        Analytics.instance.track(
            AnalyticsEvent.ROW_ITEM_OPENED,
            mapOf("screen" to this::class.java.simpleName.removeSuffix("ViewModel")) + source + contentData(url),
        )
    }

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
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            reportFailure(t)
            onError?.invoke(t) ?: handleError(t)
        }
    }

    /** Offline and timeout failures are expected, so they only leave a breadcrumb. Everything else is an error. */
    private fun reportFailure(t: Throwable) {
        val owner = this::class.java.simpleName
        if (t is IOException) {
            Telemetry.instance.breadcrumb(
                "error",
                "io_failure",
                mapOf("viewmodel" to owner, "type" to t::class.java.simpleName),
            )
            IoFailures.record(owner, t)
        } else {
            Telemetry.instance.error(t, tags = mapOf("viewmodel" to owner, "source" to "launchHandled"))
        }
    }

    protected open fun handleError(t: Throwable) = Unit
}
