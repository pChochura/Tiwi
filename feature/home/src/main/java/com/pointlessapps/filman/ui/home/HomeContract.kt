package com.pointlessapps.filman.ui.home

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.follow.FollowedRelease
import com.pointlessapps.filman.data.home.HomePrompt
import com.pointlessapps.filman.data.home.HomePromptPlan
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.base.SharedState
import com.pointlessapps.filman.ui.base.StateWithShared
import com.pointlessapps.filman.ui.base.TiwiEvent

sealed interface HomeEvent : TiwiEvent {
    data object LoadHomeData : HomeEvent
    data class ClearNewEpisode(val url: String) : HomeEvent
    data class LoadMoreForSection(val sectionTitle: Int) : HomeEvent

    /** First button of a prompt card (like it / resume / save for later / surprise me). */
    data class PromptPrimary(val prompt: HomePrompt) : HomeEvent

    /** Second button of a prompt card (don't recommend, not now, later, it was OK, remove, a mood). */
    data class PromptSecondary(val prompt: HomePrompt) : HomeEvent

    /** Third button of a prompt card (not for me, a mood). */
    data class PromptTertiary(val prompt: HomePrompt) : HomeEvent

    /** Poster or title of a prompt card was tapped. */
    data class OpenPrompt(val prompt: HomePrompt) : HomeEvent

    /** The card's close button: its spot stays empty for the rest of the app session. */
    data class DismissPrompt(val prompt: HomePrompt) : HomeEvent
}

@Immutable
data class HomeState(
    override val shared: SharedState = SharedState(),
    val progressItems: List<ProgressItem> = emptyList(),
    val jumpBackInItems: List<ProgressItem> = emptyList(),
    val watchlist: List<MovieItem> = emptyList(),
    val newEpisodes: List<MovieItem> = emptyList(),
    val followedReleases: List<FollowedRelease> = emptyList(),
    val prompts: HomePromptPlan = HomePromptPlan(),
    val isSurpriseBusy: Boolean = false,
) : StateWithShared<HomeState> {
    override fun copyWithShared(shared: SharedState) = copy(shared = shared)
}

sealed interface HomeEffect {
    data object ScrollToTop : HomeEffect

    data object FocusFirstGridItem : HomeEffect

    data object NavigateToAuth : HomeEffect

    data object NavigateToDiscover : HomeEffect

    data class NavigateToDetails(
        val request: DetailsRequest,
        val autoplay: Boolean,
        val episodeUrl: String? = null,
    ) : HomeEffect

    data class OverrideFocus(
        val itemId: String,
    ) : HomeEffect
}
