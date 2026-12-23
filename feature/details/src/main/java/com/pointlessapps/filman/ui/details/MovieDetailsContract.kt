package com.pointlessapps.filman.ui.details

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.home.HomePrompt
import com.pointlessapps.filman.data.home.SurpriseSource
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.base.SharedState
import com.pointlessapps.filman.ui.base.StateWithShared
import com.pointlessapps.filman.ui.base.TiwiEvent
import com.pointlessapps.filman.ui.components.trailer.ResolvedTrailer
import com.pointlessapps.filman.ui.core.TextValue

sealed interface MovieDetailsEvent : TiwiEvent {
    data class OpenActorDetails(
        val url: String,
    ) : MovieDetailsEvent

    data class LoadDetails(
        val request: DetailsRequest,
    ) : MovieDetailsEvent

    data class PlayItem(
        val url: String,
    ) : MovieDetailsEvent

    data class WatchTrailer(
        val url: String,
    ) : MovieDetailsEvent

    data object LoadMoreRecommendations : MovieDetailsEvent

    /** "Like it" on the question card: adds the title to favorites. */
    data object RatePrimary : MovieDetailsEvent

    /** "Don't recommend" on the question card. */
    data object RateSecondary : MovieDetailsEvent

    /** The question card's close button. */
    data object RateDismiss : MovieDetailsEvent

    /** "Surprise me" on the "Can't decide?" card: opens a random title like this one. */
    data object PickSimilar : MovieDetailsEvent

    /** "Next random": replaces this randomly picked title with another one from the same category. */
    data object PickNextRandom : MovieDetailsEvent

    /** The "Can't decide?" card's close button; hides it until the page is left. */
    data object DismissSurprise : MovieDetailsEvent
}

@Immutable
data class MovieDetailsState(
    override val shared: SharedState = SharedState(),
    val mediaDetails: DetailedMedia? = null,
    val isExtractingLinks: Boolean = false,
    val isFavorite: Boolean = false,
    val isInWatchlist: Boolean = false,
    val progressList: List<ProgressItem> = emptyList(),
    val trailerUrl: String? = null,
    /** Stream of the trailer that plays muted behind the hero, once it was found. */
    val heroTrailer: ResolvedTrailer? = null,
    val tmdbRecommendations: List<MovieItem> = emptyList(),
    val tmdbRecommendationsPage: Int = 1,
    val tmdbRecommendationsHasMore: Boolean = false,
    val isLoadingMoreRecommendations: Boolean = false,
    val isSearchingYoutube: Boolean = false,
    /** The lead actor's other titles ("<name> also stars in"). */
    val knownFor: List<MovieItem> = emptyList(),
    val knownForName: String? = null,
    /** The director's other titles ("More from <name>"). */
    val fromDirector: List<MovieItem> = emptyList(),
    val directorName: String? = null,
    /** "Did you like it?" for a title watched at least half; null when it is not due. */
    val ratePrompt: HomePrompt? = null,
    /** Where this title was drawn from; null when it was not picked at random. */
    val surpriseSource: SurpriseSource? = null,
    val isSurpriseBusy: Boolean = false,
    val isSurpriseDismissed: Boolean = false,
) : StateWithShared<MovieDetailsState> {
    override fun copyWithShared(shared: SharedState) = copy(shared = shared)
}

sealed interface WatchButtonState {
    val url: String

    data class Default(
        override val url: String = "",
    ) : WatchButtonState

    data object Unavailable : WatchButtonState {
        override val url: String = ""
    }

    data object Loading : WatchButtonState {
        override val url: String = ""
    }

    data class WatchAgain(
        override val url: String,
    ) : WatchButtonState

    data class Continue(
        override val url: String,
    ) : WatchButtonState

    data class WatchNextEpisode(
        val season: String,
        val episode: String,
        override val url: String,
    ) : WatchButtonState

    data class ContinueEpisode(
        val season: String,
        val episode: String,
        override val url: String,
    ) : WatchButtonState
}

sealed interface MovieDetailsEffect {
    data class ShowToast(val message: TextValue) : MovieDetailsEffect

    data object NavigateToAuth : MovieDetailsEffect

    data object NavigateBack : MovieDetailsEffect

    data class NavigateToPlayer(
        val url: String,
        val title: String? = null,
        val description: String? = null,
        val isTrailer: Boolean = false,
        val year: Int? = null,
        val titleEn: String? = null,
    ) : MovieDetailsEffect

    data class NavigateToDetails(
        val request: DetailsRequest,
        /** Open in place of this page, so Back leaves the whole chain of random titles. */
        val replaceCurrent: Boolean = false,
    ) : MovieDetailsEffect

    data class NavigateToActor(
        val url: String,
    ) : MovieDetailsEffect
}
