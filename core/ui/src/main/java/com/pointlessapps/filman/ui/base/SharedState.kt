package com.pointlessapps.filman.ui.base

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.OverlayMenuData
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.core.TextValue

@Immutable
data class SharedState(
    val isLoading: Boolean = true,
    val isLoadingNextPage: Boolean = false,
    val errorMessage: TextValue? = null,
    val overlayMenuData: OverlayMenuData? = null,
    val featuredItems: List<MovieItem> = emptyList(),
    val moviesSections: List<MoviesSection> = emptyList(),
    val generatedRows: List<MoviesSection> = emptyList(),
    val isGeneratingRow: Boolean = false,
    val generatorDone: Boolean = false,
    val isShowingStaleData: Boolean = false,
    /** A refresh is running over the stale data; the stale banner waits for its outcome. */
    val isRefreshingStaleData: Boolean = false,
    val progressMap: Map<String, Float> = emptyMap(),
    val showAuthError: Boolean = false,
    /** Ids of the followed people, on screens that show people. */
    val followedPersonIds: Set<String> = emptySet(),
)

interface StateWithShared<S> {
    val shared: SharedState

    fun copyWithShared(shared: SharedState): S

    val isLoading: Boolean get() = shared.isLoading
    val isLoadingNextPage: Boolean get() = shared.isLoadingNextPage
    val errorMessage: TextValue? get() = shared.errorMessage
    val overlayMenuData: OverlayMenuData? get() = shared.overlayMenuData
    val featuredItems: List<MovieItem> get() = shared.featuredItems
    val moviesSections: List<MoviesSection> get() = shared.moviesSections
    val generatedRows: List<MoviesSection> get() = shared.generatedRows
    val isGeneratingRow: Boolean get() = shared.isGeneratingRow
    val generatorDone: Boolean get() = shared.generatorDone
    val isShowingStaleData: Boolean get() = shared.isShowingStaleData

    /** Cached data is on screen and the refresh failed (not while it is still running). */
    val showStaleBanner: Boolean get() = shared.isShowingStaleData && !shared.isRefreshingStaleData
    val progressMap: Map<String, Float> get() = shared.progressMap
    val showAuthError: Boolean get() = shared.showAuthError
}
