package com.pointlessapps.filman.ui.components.sections

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.MediaCard
import com.pointlessapps.filman.ui.components.SectionHeader
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.Companion.moviesRowPrefix
import com.pointlessapps.filman.ui.core.horizontalBleed
import com.pointlessapps.filman.ui.core.sectionFocusRestorer
import com.pointlessapps.filman.ui.core.withFocusRestoration
import com.pointlessapps.filman.ui.theme.spacing

fun LazyGridScope.moviesRowSection(
    title: String,
    items: List<MovieItem>,
    onItemClicked: (MovieItem) -> Unit,
    onItemLongClicked: (MovieItem) -> Unit,
    progressProvider: () -> Map<String, Float>,
    firstItemFocusRequester: FocusRequester? = null,
) {
    if (items.isEmpty()) return

    item(
        key = "movies_row_section_header_$title",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "SectionHeader",
    ) {
        SectionHeader(
            title = title,
        )
    }

    item(
        key = "movies_row_section_$title",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "MoviesRowSectionContent",
    ) {
        MoviesRowSectionContent(
            title = title,
            items = items,
            onItemClicked = onItemClicked,
            onItemLongClicked = onItemLongClicked,
            firstItemFocusRequester = firstItemFocusRequester,
            progressProvider = progressProvider,
            modifier = Modifier.padding(bottom = MaterialTheme.spacing.extraLarge),
        )
    }
}

@Composable
private fun MoviesRowSectionContent(
    title: String,
    items: List<MovieItem>,
    onItemClicked: (MovieItem) -> Unit,
    onItemLongClicked: (MovieItem) -> Unit,
    firstItemFocusRequester: FocusRequester?,
    progressProvider: () -> Map<String, Float>,
    modifier: Modifier = Modifier,
) {
    val focusRequestersDict = remember { mutableMapOf<String, FocusRequester>() }
    val focusRequesters =
        remember(items) {
            val newDict =
                items.mapIndexed { index, it ->
                    val key = "${it.url}_$index"
                    key to focusRequestersDict.getOrPut(key) { FocusRequester() }
                }.toMap()
            focusRequestersDict.clear()
            focusRequestersDict.putAll(newDict)
            items.mapIndexed { index, it -> focusRequestersDict.getValue("${it.url}_$index") }
        }

    val sectionPrefix = moviesRowPrefix(title)

    Column(
        modifier =
            modifier
                .horizontalBleed(MaterialTheme.spacing.extraLarge)
                .fillMaxWidth()
                .focusGroup()
                .sectionFocusRestorer(sectionKeyPrefix = moviesRowPrefix(title)),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = MaterialTheme.spacing.extraLarge),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraLarge),
        ) {
            items.forEachIndexed { index, item ->
                key("${item.url}_$index") {
                    val onClicked = remember(item) { { onItemClicked(item) } }
                    val onLongClicked = remember(item) { { onItemLongClicked(item) } }
                    MoviesRowSectionItem(
                        item = item,
                        progressProvider = remember(progressProvider, item.url) { { progressProvider()[item.url] } },
                        onItemClicked = onClicked,
                        onItemLongClicked = onLongClicked,
                        modifier =
                            Modifier
                                .focusRequester(focusRequesters[index])
                                .let {
                                    if (index == 0 && firstItemFocusRequester != null) {
                                        it.focusRequester(firstItemFocusRequester)
                                    } else {
                                        it
                                    }
                                }
                                .withFocusRestoration(
                                    itemIndex = index,
                                    items = items,
                                    sectionPrefix = sectionPrefix,
                                    itemKeyMapper = { it.url },
                                )
                                .focusProperties {
                                    if (index == 0) {
                                        left = focusRequesters.last()
                                    }
                                    if (index == items.lastIndex) {
                                        right = focusRequesters.first()
                                    }
                                },
                    )
                }
            }
        }
    }
}

@Composable
private fun MoviesRowSectionItem(
    item: MovieItem,
    progressProvider: () -> Float?,
    onItemClicked: () -> Unit,
    onItemLongClicked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MediaCard(
        title = item.titlePl,
        posterUrl = item.posterUrl,
        aspectRatio = 0.75f,
        onItemClicked = onItemClicked,
        onItemLongClicked = onItemLongClicked,
        modifier = modifier,
        progressProvider = progressProvider,
        width = itemWidth,
    )
}

private val itemWidth = 200.dp
