package com.pointlessapps.filman.ui.components.sections

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ClickableSurfaceScale
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.ui.components.LoadingMoreFooter
import com.pointlessapps.filman.ui.components.MediaCard
import com.pointlessapps.filman.ui.components.SectionHeader
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.RECOMMENDED
import com.pointlessapps.filman.ui.core.selectablePulse
import com.pointlessapps.filman.ui.core.withFocusRestoration
import com.pointlessapps.filman.ui.theme.spacing
import kotlinx.serialization.Serializable

fun LazyGridScope.moviesGridSection(
    title: String?,
    items: List<MoviesGridItem>,
    isLoadingNextPage: Boolean,
    onItemClicked: (MoviesGridItem) -> Unit,
    onItemLongClicked: (MoviesGridItem) -> Unit,
    onLoadNextPageRequest: () -> Unit,
    showLoadMoreButton: Boolean,
    onShowMoreClicked: () -> Unit,
    progressProvider: () -> Map<String, Float>,
    firstItemFocusRequester: FocusRequester? = null,
    leftItemFocusRequester: FocusRequester? = null,
    headerAction: (@Composable () -> Unit)? = null,
) {
    if (items.isEmpty() && !isLoadingNextPage && !showLoadMoreButton) return

    if (title != null) {
        item(
            key = "movies_grid_section_header_$title",
            span = { GridItemSpan(maxLineSpan) },
            contentType = "SectionHeader",
        ) {
            SectionHeader(
                title = title,
                action = headerAction,
            )
        }
    }

    val displayedItems =
        if (showLoadMoreButton && items.size % ITEM_COUNT_PER_ROW == 0 && items.isNotEmpty()) {
            items.dropLast(1)
        } else {
            items
        }

    // Index-free keys keep item state when the list grows or the "show more" tile toggles.
    // Repeated urls get a numeric suffix so keys stay unique (duplicates crash LazyGrid).
    val itemKeys = displayedItems.uniqueKeys(title)

    items(
        count = displayedItems.size,
        key = { index -> itemKeys[index] },
        contentType = { "MovieItem" },
    ) { index ->
        val item = displayedItems[index]
        if (index == displayedItems.lastIndex && !showLoadMoreButton) {
            LaunchedEffect(index) {
                onLoadNextPageRequest()
            }
        }

        var focusModifier =
            if (index == 0 && firstItemFocusRequester != null) {
                Modifier.focusRequester(firstItemFocusRequester)
            } else {
                Modifier
            }

        if (index == displayedItems.lastIndex && leftItemFocusRequester != null) {
            focusModifier = focusModifier.focusRequester(leftItemFocusRequester)
        }

        val ownFocusRequester =
            if (index % ITEM_COUNT_PER_ROW == 0) {
                remember { FocusRequester() }
            } else {
                FocusRequester.Default
            }

        MoviesGridSectionItem(
            item = item,
            progressProvider = progressProvider,
            onItemClicked = onItemClicked,
            onItemLongClicked = onItemLongClicked,
            modifier =
                focusModifier
                    .withFocusRestoration("${RECOMMENDED.prefix}${item.movieItem.url}")
                    .then(
                        if (index % ITEM_COUNT_PER_ROW == 0) {
                            Modifier
                                .focusRequester(ownFocusRequester)
                                .focusProperties { left = ownFocusRequester }
                        } else {
                            Modifier
                        },
                    )
                    .padding(bottom = MaterialTheme.spacing.extraLarge),
        )
    }

    if (showLoadMoreButton && !isLoadingNextPage) {
        item(
            key = "movies_grid_section_show_more_$title",
            contentType = "ShowMoreItem",
        ) {
            ShowMoreGridSectionItem(
                onShowMoreClicked = onShowMoreClicked,
                modifier =
                    Modifier
                        .then(
                            if (displayedItems.isEmpty() && firstItemFocusRequester != null) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            },
                        )
                        .padding(bottom = MaterialTheme.spacing.extraLarge),
            )
        }
    }

    if (isLoadingNextPage) {
        item(
            key = "movies_grid_section_loading_next_page_$title",
            span = { GridItemSpan(maxLineSpan) },
            contentType = "LoadingMoreFooter",
        ) {
            LoadingMoreFooter()
        }
    }
}

@Composable
private fun MoviesGridSectionItem(
    item: MoviesGridItem,
    progressProvider: () -> Map<String, Float>,
    onItemClicked: (MoviesGridItem) -> Unit,
    onItemLongClicked: (MoviesGridItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val url = item.movieItem.url
    val itemProgress = remember(progressProvider, url) { { progressProvider()[url] } }
    val onClicked = remember(item, onItemClicked) { { onItemClicked(item) } }
    val onLongClicked = remember(item, onItemLongClicked) { { onItemLongClicked(item) } }
    val isTvShow = item.movieItem.isTvShow
    val badgeText = if (isTvShow) stringResource(R.string.common_results_tv_shows) else null

    MediaCard(
        title = item.movieItem.titlePl,
        posterUrl = item.movieItem.posterUrl,
        aspectRatio = 0.75f,
        badgeText = badgeText,
        onItemClicked = onClicked,
        onItemLongClicked = onLongClicked,
        modifier = modifier,
        progressProvider = itemProgress,
        rating = (item.movieItem.tiwiRating ?: item.movieItem.filmanRating)?.normalizedScore,
    )
}

@Composable
private fun ShowMoreGridSectionItem(
    onShowMoreClicked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .selectablePulse(
                    shape = MaterialTheme.shapes.medium,
                    focusedScale = 1.1f,
                    pressedScale = 1f,
                ),
        onClick = onShowMoreClicked,
        shape =
            ClickableSurfaceDefaults.shape(
                shape = MaterialTheme.shapes.medium,
            ),
        scale = ClickableSurfaceScale.None,
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                focusedContainerColor = MaterialTheme.colorScheme.onSurface,
                focusedContentColor = MaterialTheme.colorScheme.surface,
            ),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.common_show_more),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

@Immutable
@Serializable
sealed interface MoviesGridItem {
    val movieItem: MovieItem

    data class Single(
        override val movieItem: MovieItem,
    ) : MoviesGridItem
}

@Immutable
@Serializable
data class MoviesSection(
    @StringRes val title: Int,
    val movies: List<MoviesGridItem>,
    val feed: TmdbFeed? = null,
    val page: Int = 1,
    val hasMore: Boolean = false,
    /** Set for generated (infinite) rows, whose [title] resource is shared between many rows. */
    val rowId: String = "",
    val titleArgs: List<String> = emptyList(),
    /** Optional media label appended to the title ("Movies" / "Series") on screens that mix both. */
    @StringRes val titleSuffix: Int? = null,
)

fun MoviesSection.displayTitle(resources: Resources): String {
    val base = if (titleArgs.isEmpty()) {
        resources.getString(title)
    } else {
        resources.getString(title, *titleArgs.toTypedArray())
    }
    return titleSuffix?.let { "$base · ${resources.getString(it)}" } ?: base
}

private fun List<MoviesGridItem>.uniqueKeys(title: String?): List<String> {
    val seen = HashMap<String, Int>(size)
    return map {
        val base = "${title}_${it.movieItem.url}"
        val occurrence = seen.merge(base, 1, Int::plus)!!
        if (occurrence == 1) base else "${base}_$occurrence"
    }
}

private const val ITEM_COUNT_PER_ROW = 5
