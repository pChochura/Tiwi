package com.pointlessapps.filman.ui.details

import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import com.pointlessapps.filman.data.telemetry.contentData
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.api.YoutubeSearchService
import com.pointlessapps.filman.data.api.pollStreamLinks
import com.pointlessapps.filman.data.api.toEmbedLinks
import com.pointlessapps.filman.data.home.HomePrompt
import com.pointlessapps.filman.data.home.HomeSectionPlanner
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.data.home.PromptType
import com.pointlessapps.filman.data.home.SurpriseSource
import com.pointlessapps.filman.data.home.chooseSurpriseTitle
import com.pointlessapps.filman.data.home.surpriseRequest
import com.pointlessapps.filman.data.follow.FollowedPeopleManager
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.PromptState
import com.pointlessapps.filman.data.local.PromptStateManager
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.ActorRole
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.rows.createRng
import com.pointlessapps.filman.ui.core.AppToaster
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.random.Random
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.BaseViewModel
import com.pointlessapps.filman.ui.base.buildStandardOverlayContextMenu
import com.pointlessapps.filman.ui.components.TiwiOverlayMenuItem
import com.pointlessapps.filman.ui.components.trailer.TrailerResolver
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.ui.details.MovieDetailsEffect.NavigateToActor
import com.pointlessapps.filman.ui.details.MovieDetailsEffect.NavigateToPlayer

class MovieDetailsViewModel(
    private val repository: TiwiRepository,
    private val videoUrlResolver: VideoUrlResolver,
    private val youtubeSearchService: YoutubeSearchService,
    favoritesManager: FavoritesManager,
    watchlistManager: WatchlistManager,
    progressManager: ProgressManager,
    dislikedManager: DislikedManager? = null,
    private val promptStateManager: PromptStateManager? = null,
    // Finds the trailer that plays behind the hero. Null turns the feature off.
    private val heroTrailerResolver: TrailerResolver? = null,
    // The "Trailer on the details screen" setting, read when details load.
    private val heroTrailerEnabled: () -> Boolean = { false },
    followedPeopleManager: FollowedPeopleManager? = null,
) : BaseViewModel<MovieDetailsState, MovieDetailsEvent, MovieDetailsEffect>(
    initialState = MovieDetailsState(),
    favoritesManager = favoritesManager,
    watchlistManager = watchlistManager,
    progressManager = progressManager,
    dislikedManager = dislikedManager,
    followedPeopleManager = followedPeopleManager,
) {
    init {
        observeRatePrompt()
        launchHandled {
            progressManager.progressItemsFlow.collect { progressList ->
                updateState { state ->
                    state.copy(progressList = progressList)
                }
            }
        }
    }

    override fun getAuthErrorEffect(): MovieDetailsEffect = MovieDetailsEffect.NavigateToAuth

    override fun getNavigateToDetailsEffect(
        url: String,
        autoplay: Boolean,
        episodeUrl: String?,
        request: DetailsRequest?,
    ): MovieDetailsEffect = MovieDetailsEffect.NavigateToDetails(request ?: DetailsRequest.Url(url))

    override fun handleBaseEvent(event: BaseEvent) {
        when (event) {
            is BaseEvent.OpenContextMenu -> {
                val menuData = buildStandardOverlayContextMenu(
                    movie = event.movie,
                    progressMap = currentState.shared.progressMap,
                    favoritesManager = favoritesManager,
                    watchlistManager = watchlistManager,
                    options = event.options,
                    onEvent = ::onEvent,
                    isSearchingYoutube = currentState.isSearchingYoutube,
                    useQuickActions = event.useQuickActions,
                )
                updateSharedState { it.copy(overlayMenuData = menuData) }
            }

            is BaseEvent.WatchOnYoutube -> {
                val details = currentState.mediaDetails ?: return
                if (currentState.isSearchingYoutube) return

                updateState {
                    it.copy(
                        isSearchingYoutube = true,
                        shared = it.shared.copy(
                            overlayMenuData = it.shared.overlayMenuData?.let { menu ->
                                menu.copy(
                                    items = menu.items.map { item ->
                                        if (item is TiwiOverlayMenuItem.Button &&
                                            item.label == TextValue.StringResource(R.string.common_watch_on_youtube)
                                        ) {
                                            item.copy(isLoading = true)
                                        } else {
                                            item
                                        }
                                    },
                                )
                            },
                        ),
                    )
                }

                launchHandled(
                    onError = {
                        updateState {
                            it.copy(
                                isSearchingYoutube = false,
                                shared = it.shared.copy(
                                    overlayMenuData = it.shared.overlayMenuData?.let { menu ->
                                        menu.copy(
                                            items = menu.items.map { item ->
                                                if (item is TiwiOverlayMenuItem.Button &&
                                                    item.label == TextValue.StringResource(R.string.common_watch_on_youtube)
                                                ) {
                                                    item.copy(isLoading = false)
                                                } else {
                                                    item
                                                }
                                            },
                                        )
                                    },
                                ),
                            )
                        }
                        sendEffect(
                            MovieDetailsEffect.ShowToast(
                                TextValue.StringResource(R.string.common_youtube_not_found),
                            ),
                        )
                    },
                ) {
                    val youtubeUrl = youtubeSearchService.searchFullMovie(details)
                    if (youtubeUrl != null) {
                        updateState {
                            it.copy(
                                isSearchingYoutube = false,
                                shared = it.shared.copy(overlayMenuData = null),
                            )
                        }
                        val title =
                            details.baseItem.titlePl.ifBlank { null } ?: details.baseItem.titleEn
                        val description = details.baseItem.description
                        sendEffect(
                            NavigateToPlayer(
                                url = youtubeUrl,
                                title = title,
                                description = description,
                                isTrailer = false,
                            ),
                        )
                    } else {
                        updateState {
                            it.copy(
                                isSearchingYoutube = false,
                                shared = it.shared.copy(
                                    overlayMenuData = it.shared.overlayMenuData?.let { menu ->
                                        menu.copy(
                                            items = menu.items.map { item ->
                                                if (item is TiwiOverlayMenuItem.Button &&
                                                    item.label == TextValue.StringResource(R.string.common_watch_on_youtube)
                                                ) {
                                                    item.copy(isLoading = false)
                                                } else {
                                                    item
                                                }
                                            },
                                        )
                                    },
                                ),
                            )
                        }
                        sendEffect(
                            MovieDetailsEffect.ShowToast(
                                TextValue.StringResource(R.string.common_youtube_not_found),
                            ),
                        )
                    }
                }
            }

            is BaseEvent.MarkPreviousAsWatched -> {
                val details = currentState.mediaDetails ?: return
                val currentSeason = event.movie.seasonNumber ?: return
                val currentEpisode = event.movie.episodeNumber ?: return

                val itemsToSave = details.collectEpisodesUpTo(currentSeason, currentEpisode)
                progressManager?.markAsWatched(itemsToSave)
            }

            else -> super.handleBaseEvent(event)
        }
    }

    override fun handleEvent(event: MovieDetailsEvent) {
        when (event) {
            is MovieDetailsEvent.OpenActorDetails -> sendEffect(NavigateToActor(event.url))
            is MovieDetailsEvent.LoadDetails -> loadDetails(event.request)
            is MovieDetailsEvent.PlayItem -> {
                val details = currentState.mediaDetails?.baseItem
                val title = details?.titlePl?.ifBlank { null } ?: details?.titleEn
                val description = details?.description
                sendEffect(
                    NavigateToPlayer(
                        url = event.url,
                        title = title,
                        description = description,
                        isTrailer = false,
                    ),
                )
            }

            is MovieDetailsEvent.WatchTrailer -> {
                val details = currentState.mediaDetails?.baseItem
                val title = details?.titlePl?.ifBlank { null } ?: details?.titleEn
                val description = details?.description
                sendEffect(
                    NavigateToPlayer(
                        url = event.url,
                        title = title,
                        description = description,
                        isTrailer = true,
                        year = currentState.mediaDetails?.metaInfo?.year ?: details?.year,
                        titleEn = details?.titleEn?.ifBlank { null },
                    ),
                )
            }

            is MovieDetailsEvent.LoadMoreRecommendations -> loadMoreRecommendations()
            is MovieDetailsEvent.RatePrimary -> answerRate(like = true)
            is MovieDetailsEvent.RateSecondary -> answerRate(like = false)
            is MovieDetailsEvent.RateDismiss -> currentState.ratePrompt?.movie?.let {
                promptStateManager?.snooze(HomeSectionPlanner.DISMISSED_KEY, it.url.canonicalUrl())
            }

            is MovieDetailsEvent.PickSimilar -> pickSimilar()
            is MovieDetailsEvent.PickNextRandom -> pickNextRandom()
            is MovieDetailsEvent.DismissSurprise -> updateState { it.copy(isSurpriseDismissed = true) }
        }
    }

    /**
     * Shows "Did you like it?" while the title is half watched or more and the question was not
     * answered, closed or snoozed, the title is not a favorite and not disliked.
     */
    private fun observeRatePrompt() {
        val progress = state
            .map { it.mediaDetails?.baseItem to it.mediaDetails?.baseItem?.url?.let { url -> it.shared.progressMap[url] } }
            .distinctUntilChanged()
        launchHandled {
            combine(
                progress,
                promptStateManager?.state ?: flowOf(PromptState()),
                favoritesManager?.favoritesFlow ?: flowOf(emptyList()),
                dislikedManager?.state?.map { it.keys } ?: flowOf(emptySet()),
            ) { (base, pct), promptState, favorites, disliked ->
                if (base == null || (pct ?: 0f) < RATE_MIN_PROGRESS) return@combine null
                val key = base.url.canonicalUrl()
                val due = favorites.none { it.url.canonicalUrl() == key } &&
                    DislikedManager.keyOf(base.url, base.isTvShow) !in disliked &&
                    !promptState.isSnoozed(PromptType.DID_YOU_LIKE.key, base.url) &&
                    !promptState.isSnoozed(HomeSectionPlanner.DISMISSED_KEY, key)
                if (due) HomePrompt(PromptType.DID_YOU_LIKE, "details_did_you_like", base) else null
            }.distinctUntilChanged().collect { prompt -> updateState { it.copy(ratePrompt = prompt) } }
        }
    }

    private fun answerRate(like: Boolean) {
        val movie = currentState.ratePrompt?.movie ?: return
        if (like) {
            if (favoritesManager?.isFavorite(movie.url) != true) onEvent(BaseEvent.AddToFavorites(movie))
        } else {
            onEvent(BaseEvent.DontRecommend(movie))
        }
        promptStateManager?.snooze(PromptType.DID_YOU_LIKE.key, movie.url)
    }

    /** Opens a random title of the same kind, drawn from this title's genres (and what the page loaded). */
    private fun pickSimilar() {
        val details = currentState.mediaDetails ?: return
        val base = details.baseItem
        val source = SurpriseSource(
            scope = if (base.isTvShow || details.seasonsNumber != null) PromptScope.TV_SHOWS else PromptScope.MOVIES,
            genreIds = base.genreIds,
            shown = listOf(DislikedManager.keyOf(base.url, base.isTvShow)),
        )
        pickRandom(source, extra = currentState.tmdbRecommendations + details.similarMovies) { pick, request ->
            onEvent(BaseEvent.OpenMovieDetails(pick.url, request = request))
        }
    }

    private fun pickNextRandom() {
        val source = currentState.surpriseSource ?: return
        pickRandom(source, extra = emptyList()) { _, request ->
            sendEffect(MovieDetailsEffect.NavigateToDetails(request, replaceCurrent = true))
        }
    }

    private fun pickRandom(
        source: SurpriseSource,
        extra: List<MovieItem>,
        open: (MovieItem, DetailsRequest) -> Unit,
    ) {
        if (currentState.isSurpriseBusy) return
        updateState { it.copy(isSurpriseBusy = true) }
        launchHandled(
            onError = { t ->
                updateState { it.copy(isSurpriseBusy = false) }
                handleError(t)
            },
        ) {
            val pick = chooseSurpriseTitle(
                repository = repository,
                favorites = favoritesManager?.getFavorites().orEmpty(),
                watchlist = watchlistManager?.getWatchlist().orEmpty(),
                progress = progressManager?.progressItemsFlow?.value.orEmpty(),
                dislikedKeys = dislikedManager?.state?.value?.keys.orEmpty(),
                rng = createRng(Random.nextLong(), "details_surprise"),
                source = source,
                extra = extra,
            )
            updateState { it.copy(isSurpriseBusy = false) }
            if (pick == null) AppToaster.show(R.string.home_prompt_surprise_failed) else open(pick, pick.surpriseRequest(source))
        }
    }

    /** The lead actor's and the director's other titles, loaded in the background. */
    private fun loadCredits(details: DetailedMedia) {
        val self = details.baseItem.url.canonicalUrl()
        val lead = details.actors.firstOrNull { it.role == ActorRole.ACTOR }
        val director = details.actors.firstOrNull { it.role == ActorRole.DIRECTOR }
        fun List<MovieItem>.others() = filter { it.url.canonicalUrl() != self && it.posterUrl.isNotBlank() }
            .distinctBy { it.url }
            .take(CREDITS_LIMIT)
        launchHandled(onError = {}) {
            val knownFor = lead?.let { async { repository.getActorDetails(it.url)?.moviesCast?.others() } }
            val directed = director?.let { async { repository.getActorDetails(it.url)?.moviesDirector?.others() } }
            val known = knownFor?.await().orEmpty()
            val fromDirector = directed?.await().orEmpty().takeIf { it.size >= MIN_DIRECTOR_TITLES }.orEmpty()
            updateState {
                // The user may have opened another title in the meantime.
                if (it.mediaDetails?.baseItem?.url != details.baseItem.url) {
                    it
                } else {
                    it.copy(
                        knownFor = known,
                        knownForName = lead?.name?.takeIf { known.isNotEmpty() },
                        fromDirector = fromDirector,
                        directorName = director?.name?.takeIf { fromDirector.isNotEmpty() },
                    )
                }
            }
        }
    }

    private fun loadDetails(request: DetailsRequest) {
        val ref = request.mediaRef
        val url = when (request) {
            is DetailsRequest.Url -> request.url
            is DetailsRequest.ByRef -> request.ref.canonicalKey
        }
        val current = currentState
        if (current.mediaDetails?.baseItem?.url == url && !current.shared.isLoading) {
            return
        }
        Analytics.instance.track(AnalyticsEvent.DETAILS_OPENED, contentData(url, ref?.isTvShow))

        updateState {
            it.copy(
                shared = it.shared.copy(isLoading = true, errorMessage = null),
                mediaDetails = null,
                isFavorite = false,
                trailerUrl = null,
                heroTrailer = null,
                tmdbRecommendations = emptyList(),
                tmdbRecommendationsPage = 1,
                tmdbRecommendationsHasMore = false,
                knownFor = emptyList(),
                knownForName = null,
                fromDirector = emptyList(),
                directorName = null,
                isSurpriseDismissed = false,
                surpriseSource = (request as? DetailsRequest.Url)?.surprise,
            )
        }

        launchHandled(
            onError = {
                updateSharedState { state ->
                    state.copy(
                        isLoading = false,
                        errorMessage = it.message?.let(TextValue::DynamicString)
                            ?: TextValue.StringResource(R.string.error_unknown),
                    )
                }
                handleError(it)
            },
        ) {
            val details = repository.getMediaDetails(url, ref?.isTvShow)
            if (details == null) {
                updateSharedState {
                    it.copy(
                        isLoading = false,
                        errorMessage = TextValue.StringResource(R.string.error_media_not_found),
                    )
                }
                return@launchHandled
            }

            val canonicalKey = details.baseItem.url
            val isFavorite = favoritesManager?.isFavorite(canonicalKey) == true
            val isWatchlist = watchlistManager?.isInWatchlist(canonicalKey) == true

            updateState {
                it.copy(
                    shared = it.shared.copy(isLoading = false),
                    mediaDetails = details,
                    isFavorite = isFavorite,
                    isInWatchlist = isWatchlist,
                    tmdbRecommendations = details.recommendations,
                    tmdbRecommendationsPage = 1,
                    tmdbRecommendationsHasMore = details.recommendationsTotalPages > 1,
                    trailerUrl = details.trailerUrl,
                )
            }
            loadHeroTrailer(details.baseItem, details.trailerUrl)
            loadCredits(details)

            val isTvShow = details.baseItem.isTvShow || details.seasonsNumber != null
            if (!isTvShow) {
                startMovieStreamPolling(canonicalKey)
            } else {
                startTvEpisodePrefetch(currentState)
            }
        }
    }

    /**
     * Resolves the trailer behind the hero in the background, so it is ready when the hero turns
     * idle. A failure leaves the hero as it is.
     */
    private fun loadHeroTrailer(item: MovieItem, pageUrl: String?) {
        val resolver = heroTrailerResolver ?: return
        if (!heroTrailerEnabled()) return
        launchHandled(onError = {}) {
            val trailer = resolver.resolve(item, pageUrl) ?: return@launchHandled
            updateState {
                // The user may have opened another title in the meantime.
                if (it.mediaDetails?.baseItem?.url == item.url) it.copy(heroTrailer = trailer) else it
            }
        }
    }

    private fun startTvEpisodePrefetch(state: MovieDetailsState) {
        val targetEpisodeUrl = when (val btn = state.watchButtonState) {
            is WatchButtonState.ContinueEpisode -> btn.url
            is WatchButtonState.WatchNextEpisode -> btn.url
            is WatchButtonState.Default -> btn.url
            else -> null
        }
        targetEpisodeUrl?.let { epUrl ->
            launchHandled(onError = {}) {
                videoUrlResolver.prefetch(epUrl)
            }
        }
    }

    private fun startMovieStreamPolling(canonicalKey: String) {
        launchHandled(
            onError = {
                updateState { state -> state.copy(isExtractingLinks = false) }
                handleError(it)
            },
        ) {
            updateState { it.copy(isExtractingLinks = true) }
            repository.pollStreamLinks(
                url = canonicalKey,
                isTvShow = false,
                maxAttempts = 220,
                delayMs = 250L,
            ) { linksResponse ->
                if (linksResponse.status == "ERROR" && linksResponse.links.isEmpty()) {
                    sendEffect(
                        MovieDetailsEffect.ShowToast(TextValue.StringResource(R.string.stream_api_unavailable)),
                    )
                }
                val mappedEmbeds = videoUrlResolver.sortEmbeds(linksResponse.links.toEmbedLinks())
                updateState {
                    it.copy(mediaDetails = it.mediaDetails?.copy(embeds = mappedEmbeds))
                }
                if (linksResponse.status == "PARTIAL" && mappedEmbeds.isNotEmpty()) {
                    updateState { it.copy(isExtractingLinks = false) }
                }
            }
            updateState { it.copy(isExtractingLinks = false) }
        }
    }

    private fun loadMoreRecommendations() {
        val current = currentState
        if (current.isLoadingMoreRecommendations || !current.tmdbRecommendationsHasMore) return
        val details = current.mediaDetails ?: return
        val ref = details.baseItem.mediaRef
            ?: MediaRef.parse(details.baseItem.url, details.baseItem.isTvShow)
            ?: return

        updateState { it.copy(isLoadingMoreRecommendations = true) }

        launchHandled(
            onError = {
                updateState { it.copy(isLoadingMoreRecommendations = false) }
            },
        ) {
            val nextPage = current.tmdbRecommendationsPage + 1
            val pageResult =
                repository.getFeedPage(TmdbFeed.Recommendations(ref.parentRef), nextPage)

            if (pageResult.movies.isNotEmpty()) {
                updateState {
                    it.copy(
                        tmdbRecommendations = (it.tmdbRecommendations + pageResult.movies).distinctBy { item -> item.url },
                        tmdbRecommendationsPage = nextPage,
                        tmdbRecommendationsHasMore = pageResult.hasMore,
                        isLoadingMoreRecommendations = false,
                    )
                }
            } else {
                updateState {
                    it.copy(
                        tmdbRecommendationsHasMore = false,
                        isLoadingMoreRecommendations = false,
                    )
                }
            }
        }
    }
}

/** A title is asked about once it is at least half watched. */
private const val RATE_MIN_PROGRESS = 0.5f
private const val CREDITS_LIMIT = 12
private const val MIN_DIRECTOR_TITLES = 4
