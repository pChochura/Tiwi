package com.pointlessapps.filman.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.local.ProgressManager.Companion.MARK_AS_WATCHED_PROGRESS_THRESHOLD
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.base.ContextMenuOption
import com.pointlessapps.filman.ui.components.sections.episodesRowSection
import com.pointlessapps.filman.ui.components.sections.errorSection
import com.pointlessapps.filman.ui.components.sections.movieDetailsSection
import com.pointlessapps.filman.ui.components.sections.moviesRowSection
import com.pointlessapps.filman.ui.components.sections.posterSection
import com.pointlessapps.filman.ui.components.sections.themeCardsSection
import com.pointlessapps.filman.ui.core.FocusRestorationState
import com.pointlessapps.filman.ui.core.LocalFocusRestorationState
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.CREW
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.Companion.moviesRowPrefix
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.EPISODES
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.FEATURED
import com.pointlessapps.filman.ui.theme.spacing
import java.util.Locale

private val POLISH_KEYWORD_LABELS =
    mapOf(
        387 to "Kalifornia",
        818 to "Na podstawie powieści",
        1585 to "Wąż",
        3986 to "Pająk",
        6149 to "Policja",
        9663 to "Kontynuacja",
        9882 to "Kosmos",
        1721 to "Walka",
        3289 to "Łotr",
        10051 to "Napad",
        11477 to "Antropomorfizacja",
        12670 to "Los Angeles, Kalifornia",
        13027 to "Ślub",
        156039 to "Stacja kosmiczna",
        157210 to "Wrobiony w przestępstwo",
        236159 to "Wrestling",
        278823 to "Animacja 3D",
        288816 to "Lekki ton",
        325832 to "Radosny",
        381930 to "Styl anime",
        9362 to "Sensei",
    )

private fun sentenceCaseKeywordName(name: String): String {
    val locale = Locale.getDefault()
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return ""
    val lower = trimmed.lowercase(locale)
    val result = lower.replaceFirstChar { char ->
        if (char.isLowerCase()) char.titlecase(locale) else char.toString()
    }
    return Regex("\\b3d\\b", RegexOption.IGNORE_CASE).replace(result, "3D")
}

private fun localizeKeywordName(id: Int, name: String): String {
    val isPolish = Locale.getDefault().language.startsWith("pl")
    val label = if (isPolish) POLISH_KEYWORD_LABELS[id] ?: name else name
    return sentenceCaseKeywordName(label)
}

@Composable
internal fun MovieDetailsContent(
    state: MovieDetailsState,
    listState: LazyGridState,
    contentFocusRequester: FocusRequester,
    paddingValues: PaddingValues,
    onMovieClicked: (sectionPrefix: String, movie: MovieItem) -> Unit,
    onWatchClicked: (sectionPrefix: String, url: String) -> Unit,
    onWatchTrailerClicked: (String) -> Unit,
    onPlayItem: (sectionPrefix: String, url: String) -> Unit,
    onActorClicked: (sectionPrefix: String, url: String) -> Unit,
    onThemeClicked: (FilterOption) -> Unit,
    onOpenContextMenu: (MovieItem, Set<ContextMenuOption>) -> Unit,
    focusRestorationState: FocusRestorationState,
    onRefresh: () -> Unit,
) {
    val resources = LocalResources.current
    val progressMapState = rememberUpdatedState(state.shared.progressMap)

    CompositionLocalProvider(LocalFocusRestorationState provides focusRestorationState) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            state = listState,
            contentPadding =
                PaddingValues(horizontal = MaterialTheme.spacing.extraLarge)
                    .plus(PaddingValues(bottom = MaterialTheme.spacing.extraLarge)),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.large),
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(
                        if (state.errorMessage != null || state.mediaDetails == null) {
                            Modifier.focusRequester(contentFocusRequester)
                        } else {
                            Modifier
                        },
                    ),
        ) {
            errorSection(
                errorMessage = state.errorMessage,
                paddingValues = PaddingValues(),
                onRefresh = onRefresh,
            )

            if (state.errorMessage != null) return@LazyVerticalGrid

            val watchButtonText =
                when (val btnState = state.watchButtonState) {
                    is WatchButtonState.Default -> {
                        resources.getString(R.string.details_watch_now)
                    }

                    is WatchButtonState.Unavailable -> {
                        resources.getString(R.string.details_unavailable)
                    }

                    is WatchButtonState.Loading -> {
                        resources.getString(R.string.common_loading)
                    }

                    is WatchButtonState.WatchAgain -> {
                        resources.getString(R.string.details_watch_again)
                    }

                    is WatchButtonState.Continue -> {
                        resources.getString(R.string.details_continue)
                    }

                    is WatchButtonState.WatchNextEpisode -> {
                        resources.getString(
                            R.string.details_watch_next_episode,
                            btnState.season,
                            btnState.episode,
                        )
                    }

                    is WatchButtonState.ContinueEpisode -> {
                        resources.getString(
                            R.string.details_continue_episode,
                            btnState.season,
                            btnState.episode,
                        )
                    }
                }

            posterSection(
                detailedMedia = state.mediaDetails,
                watchButtonText = watchButtonText,
                isWatchButtonEnabled = state.watchButtonState !is WatchButtonState.Unavailable &&
                        state.watchButtonState !is WatchButtonState.Loading,
                watchButtonFocusRequester = contentFocusRequester,
                trailerUrl = state.trailerUrl,
                onWatchClicked = {
                    val prefix = "${FEATURED.prefix}watch_button"
                    onWatchClicked(prefix, state.watchButtonState.url)
                },
                onWatchTrailerClicked = onWatchTrailerClicked,
                onMoreOptionsClicked = {
                    state.mediaDetails?.baseItem?.let { item ->
                        val isWatched = (state.shared.progressMap[item.url]
                            ?: 0f) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
                        val watchOption = if (isWatched) {
                            ContextMenuOption.MARK_AS_NOT_WATCHED
                        } else {
                            ContextMenuOption.MARK_AS_WATCHED
                        }
                        val isTvShow = item.isTvShow || item.seasons != null
                        val options = buildSet {
                            add(watchOption)
                            add(ContextMenuOption.FAVORITES)
                            add(ContextMenuOption.WATCHLIST)
                            if (!isTvShow) {
                                add(ContextMenuOption.WATCH_ON_YOUTUBE)
                            }
                        }
                        onOpenContextMenu(item, options)
                    }
                },
                paddingValues = paddingValues,
            )

            val openStandardContextMenu: (MovieItem) -> Unit = { movieItem ->
                val isWatched =
                    (state.shared.progressMap[movieItem.url]
                        ?: 0f) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
                val watchOption =
                    if (isWatched) {
                        ContextMenuOption.MARK_AS_NOT_WATCHED
                    } else {
                        ContextMenuOption.MARK_AS_WATCHED
                    }
                onOpenContextMenu(
                    movieItem,
                    setOf(
                        watchOption,
                        ContextMenuOption.FAVORITES,
                        ContextMenuOption.WATCHLIST,
                    ),
                )
            }

            val seasons = state.mediaDetails?.baseItem?.seasons.orEmpty()
            seasons.forEachIndexed { index, season ->
                episodesRowSection(
                    title = resources.getString(
                        R.string.details_season_number,
                        index + 1,
                    ),
                    items = state.getSeasonEpisodes(season, index),
                    onItemClicked = {
                        val prefix = "${EPISODES.prefix}${
                            resources.getString(
                                R.string.details_season_number,
                                index + 1,
                            )
                        }"
                        onPlayItem(prefix, it.url)
                    },
                    onItemLongClicked = { item ->
                        val isWatched =
                            (
                                    state.shared.progressMap[item.url]
                                        ?: 0f
                                    ) >= MARK_AS_WATCHED_PROGRESS_THRESHOLD
                        val watchOptions =
                            if (isWatched) {
                                setOf(ContextMenuOption.MARK_AS_NOT_WATCHED)
                            } else {
                                setOf(
                                    ContextMenuOption.MARK_AS_WATCHED,
                                    ContextMenuOption.MARK_PREVIOUS_AS_WATCHED,
                                )
                            }
                        onOpenContextMenu(
                            MovieItem(
                                url = item.url,
                                titlePl = item.titlePl,
                                posterUrl =
                                    state.mediaDetails
                                        ?.baseItem
                                        ?.posterUrl
                                        .orEmpty(),
                                seriesUrl =
                                    state.mediaDetails
                                        ?.baseItem
                                        ?.url
                                        .orEmpty(),
                                seasonNumber = item.season,
                                episodeNumber = item.episode,
                                nextEpisodeUrl = item.nextEpisodeUrl,
                            ),
                            watchOptions,
                        )
                    },
                )
            }

            val collectionMovies = state.mediaDetails?.collectionMovies.orEmpty()
            if (collectionMovies.size > 1) {
                val collectionTitle = resources.getString(R.string.details_collection)
                moviesRowSection(
                    title = collectionTitle,
                    items = collectionMovies,
                    onItemClicked = { onMovieClicked(moviesRowPrefix(collectionTitle), it) },
                    onItemLongClicked = openStandardContextMenu,
                    progressProvider = { progressMapState.value },
                )
            }

            if (state.mediaDetails?.actors?.isNotEmpty() == true) {
                movieDetailsSection(
                    detailedMedia = state.mediaDetails,
                    onActorClicked = { title, actor ->
                        val prefix = "${CREW.prefix}$title"
                        onActorClicked(prefix, actor.url)
                    },
                )
            }

            if (state.tmdbRecommendations.isNotEmpty()) {
                val recommendedTitle = resources.getString(R.string.details_recommended)
                moviesRowSection(
                    title = recommendedTitle,
                    items = state.tmdbRecommendations,
                    onItemClicked = { onMovieClicked(moviesRowPrefix(recommendedTitle), it) },
                    onItemLongClicked = openStandardContextMenu,
                    progressProvider = { progressMapState.value },
                )
            }

            val similarMovies = state.mediaDetails?.similarMovies.orEmpty()
            if (similarMovies.isNotEmpty()) {
                val similarTitle = resources.getString(R.string.details_similar)
                moviesRowSection(
                    title = similarTitle,
                    items = similarMovies,
                    onItemClicked = { onMovieClicked(moviesRowPrefix(similarTitle), it) },
                    onItemLongClicked = openStandardContextMenu,
                    progressProvider = { progressMapState.value },
                )
            }

            val themes =
                state.mediaDetails?.tags.orEmpty()
                    .mapNotNull { tag ->
                        val keywordId = tag.url.toIntOrNull()
                        if (keywordId != null) {
                            FilterOption(
                                id = keywordId.toString(),
                                label = localizeKeywordName(keywordId, tag.name),
                            )
                        } else {
                            null
                        }
                    }
            if (themes.isNotEmpty()) {
                themeCardsSection(
                    title = resources.getString(R.string.details_themes),
                    themes = themes,
                    onThemeClicked = onThemeClicked,
                )
            }
        }
    }
}
