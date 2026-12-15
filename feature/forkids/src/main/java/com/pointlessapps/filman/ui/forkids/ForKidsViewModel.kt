package com.pointlessapps.filman.ui.forkids

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.data.local.PromptStateManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.ui.base.BaseViewModel
import com.pointlessapps.filman.ui.base.FeedSectionSpec
import com.pointlessapps.filman.ui.base.SharedState
import com.pointlessapps.filman.ui.base.StateWithShared
import com.pointlessapps.filman.ui.base.TiwiEvent
import com.pointlessapps.filman.data.rows.RowScope
import com.pointlessapps.filman.data.rows.SessionSeed
import com.pointlessapps.filman.data.rows.createRng
import com.pointlessapps.filman.ui.base.CatalogRandomization
import com.pointlessapps.filman.ui.base.HeroScreen
import com.pointlessapps.filman.ui.base.loadFeedCatalog
import com.pointlessapps.filman.ui.base.loadMoreMoviesForSection
import com.pointlessapps.filman.ui.core.TextValue
import kotlinx.coroutines.Job

sealed interface ForKidsEvent : TiwiEvent {
    data object LoadHomeData : ForKidsEvent

    data class LoadMoreForSection(
        val sectionTitle: Int,
    ) : ForKidsEvent
}

@Immutable
data class ForKidsState(
    override val shared: SharedState = SharedState(),
) : StateWithShared<ForKidsState> {
    override fun copyWithShared(shared: SharedState) = copy(shared = shared)
}

sealed interface ForKidsEffect {
    data object ScrollToTop : ForKidsEffect

    data object NavigateToAuth : ForKidsEffect

    data class NavigateToDetails(
        val request: DetailsRequest,
    ) : ForKidsEffect
}

class ForKidsViewModel(
    private val repository: TiwiRepository,
    favoritesManager: FavoritesManager,
    watchlistManager: WatchlistManager,
    dislikedManager: DislikedManager,
    progressManager: ProgressManager,
    private val promptStateManager: PromptStateManager? = null,
) : BaseViewModel<ForKidsState, ForKidsEvent, ForKidsEffect>(
    initialState = ForKidsState(),
    favoritesManager = favoritesManager,
    watchlistManager = watchlistManager,
    dislikedManager = dislikedManager,
    progressManager = progressManager,
) {
    init {
        createPrompts(repository, promptStateManager, PromptScope.KIDS)
    }

    private var currentLoadJob: Job? = null
    private val infinite = createInfiniteRows(repository, RowScope.KIDS)

    override fun getAuthErrorEffect(): ForKidsEffect = ForKidsEffect.NavigateToAuth

    override fun getNavigateToDetailsEffect(
        url: String,
        autoplay: Boolean,
        episodeUrl: String?,
        request: DetailsRequest?,
    ): ForKidsEffect = ForKidsEffect.NavigateToDetails(request ?: DetailsRequest.Url(url))

    override fun handleEvent(event: ForKidsEvent) {
        when (event) {
            is ForKidsEvent.LoadHomeData -> loadData()
            is ForKidsEvent.LoadMoreForSection -> loadMoreForSection(event.sectionTitle)
        }
    }

    private fun loadData() {
        if (currentState.moviesSections.isNotEmpty()) return

        updateSharedState { it.copy(isLoading = true, errorMessage = null) }

        currentLoadJob?.cancel()
        currentLoadJob = launchHandled(
            onError = { t ->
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
            val catalog = repository.loadFeedCatalog(FEED_SPECS, randomization = catalogRandomization(), heroScreen = HeroScreen.KIDS)
            if (catalog.hasError) {
                updateSharedState {
                    it.copy(
                        isLoading = false,
                        errorMessage = catalog.errorMessage?.let(TextValue::DynamicString)
                            ?: TextValue.StringResource(R.string.error_unknown),
                    )
                }
                return@launchHandled
            }

            updateSharedState {
                it.copy(
                    featuredItems = catalog.featuredItems,
                    moviesSections = catalog.sections,
                    isLoading = false,
                )
            }
            sendEffect(ForKidsEffect.ScrollToTop)
            infinite.start(catalog.shownItems)
            enrichHero(repository, catalog.featuredItems)
        }
    }

    private fun catalogRandomization() = CatalogRandomization(
        rng = createRng(SessionSeed.value, RowScope.KIDS, "fixed-rows"),
        seen = currentSeenSet(),
    )

    private fun loadMoreForSection(sectionTitle: Int) {
        if (currentState.isLoadingNextPage) return
        updateSharedState { it.copy(isLoadingNextPage = true) }

        launchHandled(
            onError = { t ->
                updateSharedState { it.copy(isLoadingNextPage = false) }
                handleError(t)
            },
        ) {
            val updatedSections = repository.loadMoreMoviesForSection(
                moviesSections = currentState.moviesSections,
                sectionTitle = sectionTitle,
            )
            updateSharedState { state ->
                if (updatedSections != null) {
                    state.copy(moviesSections = updatedSections, isLoadingNextPage = false)
                } else {
                    state.copy(isLoadingNextPage = false)
                }
            }
        }
    }

    private companion object {
        val FEED_SPECS = listOf(
            FeedSectionSpec(
                R.string.kids_popular_movies,
                TmdbFeed.KidsPopularMovies,
                includeInFeatured = true,
                randomPageMax = 8,
            ),
            FeedSectionSpec(
                R.string.kids_tv_shows,
                TmdbFeed.KidsTvShows,
                includeInFeatured = true,
                randomPageMax = 6,
            ),
            FeedSectionSpec(
                R.string.kids_top_rated_family,
                TmdbFeed.KidsTopRatedFamily,
                randomPageMax = 5,
            ),
            FeedSectionSpec(
                R.string.kids_disney_pixar,
                TmdbFeed.KidsDisneyPixar,
                randomPageMax = 6,
            ),
            FeedSectionSpec(
                R.string.kids_dreamworks_ghibli,
                TmdbFeed.KidsDreamWorksGhibli,
                randomPageMax = 4,
            ),
        )
    }
}
