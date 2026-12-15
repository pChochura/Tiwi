package com.pointlessapps.filman.ui.xml.forkids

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
import com.pointlessapps.filman.ui.forkids.ForKidsEffect
import com.pointlessapps.filman.ui.forkids.ForKidsEvent
import com.pointlessapps.filman.ui.forkids.ForKidsViewModel
import com.pointlessapps.filman.ui.xml.catalog.CatalogEvents
import com.pointlessapps.filman.ui.xml.catalog.CatalogHostState
import com.pointlessapps.filman.ui.xml.catalog.XmlCatalogContent
import com.pointlessapps.filman.ui.xml.common.ScreenHandle
import org.koin.androidx.compose.koinViewModel

/**
 * The for kids screen: no filters, and its
 * sections page automatically when their last card shows up instead of having a "show more" tile.
 */
@Composable
fun XmlForKidsScreen(
    onNavigateTo: (Route) -> Unit,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    viewModel: ForKidsViewModel = koinViewModel(),
) {
    var initiallyLoaded by rememberSaveable { mutableStateOf(false) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val handle = remember { ScreenHandle() }

    LaunchedEffect(Unit) {
        if (!initiallyLoaded) {
            initiallyLoaded = true
            viewModel.onEvent(ForKidsEvent.LoadHomeData)
        }
    }

    CollectEffect(viewModel.effect) { effect ->
        when (effect) {
            is ForKidsEffect.ScrollToTop -> handle.view?.scrollToPosition(0)
            is ForKidsEffect.NavigateToAuth -> onNavigateTo(Route.Login())
            is ForKidsEffect.NavigateToDetails -> onNavigateTo(Route.Details(effect.request))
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
            filter = null,
        ),
        events = CatalogEvents(
            loadHomeData = ForKidsEvent.LoadHomeData,
            loadMoreForSection = { ForKidsEvent.LoadMoreForSection(it) },
        ),
        onEvent = viewModel::onEvent,
        contentFocusRequester = contentFocusRequester,
        paddingValues = paddingValues,
        showMoreTiles = false,
        restoreFocusAfterMenu = false,
        onNavigateTo = onNavigateTo,
        scope = PromptScope.KIDS,
        prompts = viewModel.prompts,
        handle = handle,
    )
}
