package com.pointlessapps.filman.ui.xml.tvshows

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pointlessapps.filman.Route
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.ui.core.CollectEffect
import com.pointlessapps.filman.ui.tvshows.TvShowsEffect
import com.pointlessapps.filman.ui.tvshows.TvShowsEvent
import com.pointlessapps.filman.ui.tvshows.TvShowsViewModel
import com.pointlessapps.filman.ui.xml.catalog.CatalogEvents
import com.pointlessapps.filman.ui.xml.catalog.CatalogFilter
import com.pointlessapps.filman.ui.xml.catalog.CatalogHostState
import com.pointlessapps.filman.ui.xml.catalog.XmlCatalogContent
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import org.koin.androidx.compose.koinViewModel

/** The tv shows screen, on the same view model. */
@Composable
fun XmlTvShowsScreen(
    onNavigateTo: (Route) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: TvShowsViewModel = koinViewModel(),
) {
    var initiallyLoaded by rememberSaveable { mutableStateOf(false) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val handle = remember { ScreenHandle() }

    LaunchedEffect(Unit) {
        if (!initiallyLoaded) {
            initiallyLoaded = true
            viewModel.onEvent(TvShowsEvent.LoadHomeData)
        }
    }

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is TvShowsEffect.ScrollToTop -> handle.view?.scrollToPosition(0)
            is TvShowsEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is TvShowsEffect.NavigateToDetails -> onNavigateTo(Route.Details(effect.request))
        }
    }

    XmlCatalogContent(
        state = CatalogHostState(
            isLoading = state.isLoading,
            hasError = state.errorMessage != null,
            isShowingStaleData = state.showStaleBanner,
            featuredItems = state.featuredItems,
            moviesSections = state.moviesSections,
            generatedRows = state.generatedRows,
            isGeneratingRow = state.isGeneratingRow,
            generatorDone = state.generatorDone,
            isLoadingNextPage = state.isLoadingNextPage,
            progressMap = state.shared.progressMap,
            overlayMenuData = state.overlayMenuData,
            filter = CatalogFilter(
                isActive = state.filterState.isActive,
                isFiltering = state.isFiltering,
                hasError = state.filterErrorMessage != null,
                filteredSection = state.filteredSection,
            ),
        ),
        events = CatalogEvents(
            loadHomeData = TvShowsEvent.LoadHomeData,
            loadMoreForSection = { TvShowsEvent.LoadMoreForSection(it) },
            openFilterMenu = TvShowsEvent.OpenFilterMenu,
            resetFilters = TvShowsEvent.ResetFilters,
            retryFilter = TvShowsEvent.UpdateFilter(state.filterState),
        ),
        onEvent = viewModel::onEvent,
        contentFocusRequester = contentFocusRequester,
        paddingValues = paddingValues,
        showMoreTiles = true,
        restoreFocusAfterMenu = true,
        onNavigateTo = onNavigateTo,
        scope = PromptScope.TV_SHOWS,
        prompts = viewModel.prompts,
        handle = handle,
    )
}
