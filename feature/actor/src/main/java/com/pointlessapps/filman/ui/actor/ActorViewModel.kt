package com.pointlessapps.filman.ui.actor

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.follow.FollowedPeopleManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.ActorDetails
import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.model.ActorRole
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.base.BaseViewModel
import com.pointlessapps.filman.ui.base.SharedState
import com.pointlessapps.filman.ui.base.StateWithShared
import com.pointlessapps.filman.ui.base.TiwiEvent
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.core.TextValue

sealed interface ActorEvent : TiwiEvent {
    data class LoadDetails(
        val url: String,
    ) : ActorEvent

    data object LoadNextPage : ActorEvent

    data object ToggleFollow : ActorEvent
}

@Immutable
data class ActorState(
    override val shared: SharedState = SharedState(),
    val actorDetails: ActorDetails? = null,
    /** TMDB id of the person. */
    val url: String = "",
) : StateWithShared<ActorState> {
    val isFollowed: Boolean get() = url in shared.followedPersonIds

    override fun copyWithShared(shared: SharedState) = copy(shared = shared)
}

sealed interface ActorEffect {
    data object NavigateToAuth : ActorEffect

    data class NavigateToDetails(
        val request: DetailsRequest,
    ) : ActorEffect
}

class ActorViewModel(
    private val repository: TiwiRepository,
    favoritesManager: FavoritesManager,
    watchlistManager: WatchlistManager,
    progressManager: ProgressManager,
    followedPeopleManager: FollowedPeopleManager? = null,
) : BaseViewModel<ActorState, ActorEvent, ActorEffect>(
    initialState = ActorState(),
    favoritesManager = favoritesManager,
    watchlistManager = watchlistManager,
    progressManager = progressManager,
    followedPeopleManager = followedPeopleManager,
) {
    private var currentPage = 1
    private var currentUrl = ""
    private var canLoadMore = false

    override fun getAuthErrorEffect(): ActorEffect = ActorEffect.NavigateToAuth

    override fun getNavigateToDetailsEffect(
        url: String,
        autoplay: Boolean,
        episodeUrl: String?,
        request: DetailsRequest?,
    ): ActorEffect = ActorEffect.NavigateToDetails(request ?: DetailsRequest.Url(url))

    override fun handleEvent(event: ActorEvent) {
        when (event) {
            is ActorEvent.LoadDetails -> loadDetails(event.url)
            ActorEvent.LoadNextPage -> loadNextPage()
            ActorEvent.ToggleFollow -> currentState.actorDetails?.let {
                onEvent(BaseEvent.ToggleFollow(ActorInfo(ActorRole.UNKNOWN, it.name, it.avatarUrl, currentUrl)))
            }
        }
    }

    private fun loadDetails(url: String) {
        // Coming back to the screen re-sends LoadDetails. Keep the loaded actor (and the pages
        // already fetched) so the list doesn't empty and refill under the restored scroll/focus.
        if (url == currentUrl && currentState.actorDetails != null && currentState.errorMessage == null) return

        currentPage = 1
        currentUrl = url
        canLoadMore = true

        updateState {
            it.copy(
                actorDetails = null,
                url = url,
                shared =
                    it.shared.copy(
                        isLoading = false,
                        errorMessage = null,
                        moviesSections = emptyList(),
                    ),
            )
        }

        launchHandled(
            onError = { t ->
                updateSharedState {
                    it.copy(
                        isLoading = false,
                        errorMessage =
                            t.message?.let(TextValue::DynamicString)
                                ?: TextValue.StringResource(R.string.error_unknown),
                    )
                }
                handleError(t)
            },
        ) {
            updateSharedState { it.copy(isLoading = true) }

            val details = repository.getActorDetails(url)

            if (details == null) {
                updateSharedState {
                    it.copy(
                        isLoadingNextPage = false,
                        errorMessage = TextValue.StringResource(R.string.error_unknown),
                    )
                }

                return@launchHandled
            }

            canLoadMore = details.moviesCast.isNotEmpty()

            updateState {
                it.copy(
                    shared =
                        it.shared.copy(
                            isLoading = false,
                            moviesSections =
                                buildList {
                                    if (details.moviesDirector.isNotEmpty()) {
                                        add(
                                            MoviesSection(
                                                title = R.string.actor_movies_director,
                                                movies = details.moviesDirector.map(MoviesGridItem::Single),
                                            ),
                                        )
                                    }

                                    if (details.moviesWriter.isNotEmpty()) {
                                        add(
                                            MoviesSection(
                                                title = R.string.actor_movies_writer,
                                                movies = details.moviesWriter.map(MoviesGridItem::Single),
                                            ),
                                        )
                                    }

                                    if (details.moviesCast.isNotEmpty()) {
                                        add(
                                            MoviesSection(
                                                title = R.string.actor_movies_cast,
                                                movies = details.moviesCast.map(MoviesGridItem::Single),
                                            ),
                                        )
                                    }
                                },
                        ),
                    actorDetails = details,
                )
            }
        }
    }

    private fun loadNextPage() {
        if (!canLoadMore || state.value.shared.isLoadingNextPage || currentUrl.isEmpty()) {
            return
        }

        updateSharedState { it.copy(isLoadingNextPage = true) }

        launchHandled(
            onError = { t ->
                updateSharedState {
                    it.copy(
                        isLoadingNextPage = false,
                        errorMessage =
                            t.message?.let(TextValue::DynamicString)
                                ?: TextValue.StringResource(R.string.error_unknown),
                    )
                }
                handleError(t)
            },
        ) {
            currentPage++
            val nextPageDetails = repository.getActorDetails(currentUrl)

            if (nextPageDetails == null || nextPageDetails.moviesCast.isEmpty()) {
                canLoadMore = false
                updateSharedState { it.copy(isLoadingNextPage = false) }
                return@launchHandled
            }

            updateState { currentState ->
                val currentDetails = currentState.actorDetails ?: return@updateState currentState
                val newMoviesCast =
                    (currentDetails.moviesCast + nextPageDetails.moviesCast)
                        .distinctBy { it.url }

                currentState.copy(
                    shared =
                        currentState.shared.copy(
                            isLoadingNextPage = false,
                            moviesSections =
                                currentState.shared.moviesSections.map { section ->
                                    if (section.title == R.string.actor_movies_cast) {
                                        section.copy(movies = newMoviesCast.map(MoviesGridItem::Single))
                                    } else {
                                        section
                                    }
                                },
                        ),
                    actorDetails = currentDetails.copy(moviesCast = newMoviesCast),
                )
            }
        }
    }
}
