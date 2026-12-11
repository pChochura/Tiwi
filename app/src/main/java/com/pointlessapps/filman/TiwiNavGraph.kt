package com.pointlessapps.filman

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.ui.actor.ActorScreen
import com.pointlessapps.filman.ui.components.TiwiNavigationBar
import com.pointlessapps.filman.ui.components.TiwiNavigationItem
import com.pointlessapps.filman.ui.details.MovieDetailsScreen
import com.pointlessapps.filman.ui.favorites.FavoritesScreen
import com.pointlessapps.filman.ui.forkids.ForKidsScreen
import com.pointlessapps.filman.ui.core.UiVariant
import com.pointlessapps.filman.ui.home.HomeScreen
import com.pointlessapps.filman.ui.login.LoginScreen
import com.pointlessapps.filman.ui.movies.MoviesScreen
import com.pointlessapps.filman.ui.player.PlayerScreen
import com.pointlessapps.filman.ui.search.SearchScreen
import com.pointlessapps.filman.ui.tvshows.TvShowsScreen
import com.pointlessapps.filman.ui.watchhistory.WatchHistoryScreen
import com.pointlessapps.filman.ui.xml.actor.XmlActorScreen
import com.pointlessapps.filman.ui.xml.details.XmlMovieDetailsScreen
import com.pointlessapps.filman.ui.xml.favorites.XmlFavoritesScreen
import com.pointlessapps.filman.ui.xml.forkids.XmlForKidsScreen
import com.pointlessapps.filman.ui.xml.home.XmlHomeScreen
import com.pointlessapps.filman.ui.xml.movies.XmlMoviesScreen
import com.pointlessapps.filman.ui.xml.search.XmlSearchScreen
import com.pointlessapps.filman.ui.xml.tvshows.XmlTvShowsScreen
import com.pointlessapps.filman.ui.xml.watchhistory.XmlWatchHistoryScreen

@Composable
internal fun AppNavigationBar(
    currentRoute: Route?,
    onRouteChanged: (Route) -> Unit,
    onScrollToTopRequested: () -> Unit,
    onBackClicked: () -> Unit,
    onSettingsClicked: () -> Unit,
    contentFocusRequester: FocusRequester,
) {
    if (currentRoute?.showNavigationBar == true || currentRoute?.showBackButton == true) {
        TiwiNavigationBar(
            currentRouteProvider = { currentRoute },
            onRouteChanged = onRouteChanged,
            onScrollToTopRequested = onScrollToTopRequested,
            items =
                if (currentRoute.showBackButton) {
                    listOf(TiwiNavigationItem.Back)
                } else {
                    listOf(
                        TiwiNavigationItem.Icon(
                            icon = R.drawable.ic_search,
                            contentDescription = R.string.common_search,
                            route = Route.Search,
                        ),
                        TiwiNavigationItem.Text(
                            title = R.string.common_tab_home,
                            route = Route.Home,
                        ),
                        TiwiNavigationItem.Text(
                            title = R.string.common_tab_movies,
                            route = Route.Movies,
                        ),
                        TiwiNavigationItem.Text(
                            title = R.string.common_tab_series,
                            route = Route.TvShows,
                        ),
                        TiwiNavigationItem.Text(
                            title = R.string.common_tab_kids,
                            route = Route.ForKids,
                        ),
                    )
                },
            onItemClicked = {
                when {
                    it === TiwiNavigationItem.Back -> onBackClicked()
                    it === TiwiNavigationItem.Settings -> onSettingsClicked()
                    else -> runCatching { contentFocusRequester.requestFocus() }
                }
            },
            contentFocusRequester = contentFocusRequester,
            showSettingsItem = !currentRoute.showBackButton,
        )
    }
}

@Composable
internal fun AppContent(
    backStack: List<Any>,
    transitionFocusRequester: FocusRequester,
    isTransitionTargetActive: Boolean,
    contentFocusRequester: FocusRequester,
    onNavigateTo: (Route?) -> Unit,
    paddingValues: PaddingValues,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        NavDisplay(
            backStack = backStack,
            onBack = { onNavigateTo(null) },
            entryDecorators =
                listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
            entryProvider =
                entryProvider {
                    entry<Route.Login> { route ->
                        LoginScreen(
                            returnRoute = route.returnRoute,
                            onNavigateTo = onNavigateTo,
                            contentFocusRequester = contentFocusRequester,
                        )
                    }
                    entry<Route.Home> {
                        if (UiVariant.useXml) {
                            XmlHomeScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            HomeScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.Search> {
                        if (UiVariant.useXml) {
                            XmlSearchScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            SearchScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.Theme> { route ->
                        if (UiVariant.useXml) {
                            XmlSearchScreen(
                                initialThemeKeywordId = route.keywordId,
                                initialThemeLabel = route.label,
                                initialThemeExcludeUrl = route.excludeUrl,
                                initialThemeIsTvShow = route.isTvShow,
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            SearchScreen(
                                initialThemeKeywordId = route.keywordId,
                                initialThemeLabel = route.label,
                                initialThemeExcludeUrl = route.excludeUrl,
                                initialThemeIsTvShow = route.isTvShow,
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.Movies> {
                        if (UiVariant.useXml) {
                            XmlMoviesScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            MoviesScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.TvShows> {
                        if (UiVariant.useXml) {
                            XmlTvShowsScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            TvShowsScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.ForKids> {
                        if (UiVariant.useXml) {
                            XmlForKidsScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            ForKidsScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.WatchHistory> {
                        if (UiVariant.useXml) {
                            XmlWatchHistoryScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            WatchHistoryScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.Favorites> {
                        if (UiVariant.useXml) {
                            XmlFavoritesScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            FavoritesScreen(
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.Details> { route ->
                        if (UiVariant.useXml) {
                            XmlMovieDetailsScreen(
                                request = route.request,
                                autoPlay = route.autoPlay,
                                episodeUrl = route.episodeUrl,
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            MovieDetailsScreen(
                                request = route.request,
                                autoPlay = route.autoPlay,
                                episodeUrl = route.episodeUrl,
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.Actor> { route ->
                        if (UiVariant.useXml) {
                            XmlActorScreen(
                                actorUrl = route.url,
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        } else {
                            ActorScreen(
                                actorUrl = route.url,
                                onNavigateTo = onNavigateTo,
                                contentFocusRequester = contentFocusRequester,
                                paddingValues = paddingValues,
                            )
                        }
                    }
                    entry<Route.Player> { route ->
                        PlayerScreen(
                            url = route.url,
                            title = route.title,
                            description = route.description,
                            isTrailer = route.isTrailer,
                            year = route.year,
                            titleEn = route.titleEn,
                            onNavigateTo = onNavigateTo,
                        )
                    }
                },
        )

        Box(
            modifier =
                Modifier
                    .size(1.dp)
                    .focusProperties { canFocus = isTransitionTargetActive }
                    .focusRequester(transitionFocusRequester)
                    .focusable(),
        )
    }
}
