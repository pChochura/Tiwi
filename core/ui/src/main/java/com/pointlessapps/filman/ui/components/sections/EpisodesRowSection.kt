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
import com.pointlessapps.filman.data.model.EpisodeItem
import com.pointlessapps.filman.ui.components.MediaCard
import com.pointlessapps.filman.ui.components.SectionHeader
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.EPISODES
import com.pointlessapps.filman.ui.core.horizontalBleed
import com.pointlessapps.filman.ui.core.sectionFocusRestorer
import com.pointlessapps.filman.ui.core.withFocusRestoration
import com.pointlessapps.filman.ui.theme.spacing

fun LazyGridScope.episodesRowSection(
    title: String,
    items: List<EpisodeItem>,
    onItemClicked: (EpisodeItem) -> Unit,
    onItemLongClicked: (EpisodeItem) -> Unit,
) {
    if (items.isEmpty()) return

    item(
        key = "episodes_row_section_header_$title",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "SectionHeader",
    ) {
        SectionHeader(
            title = title,
        )
    }

    item(
        key = "episodes_row_section_$title",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "EpisodesRowSectionContent",
    ) {
        EpisodesRowSectionContent(
            title = title,
            items = items,
            onItemClicked = onItemClicked,
            onItemLongClicked = onItemLongClicked,
            modifier = Modifier.padding(bottom = MaterialTheme.spacing.extraLarge),
        )
    }
}

@Composable
private fun EpisodesRowSectionContent(
    title: String,
    items: List<EpisodeItem>,
    onItemClicked: (EpisodeItem) -> Unit,
    onItemLongClicked: (EpisodeItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequestersDict = remember { mutableMapOf<String, FocusRequester>() }
    val focusRequesters =
        remember(items) {
            val newDict =
                items.associate {
                    it.url to focusRequestersDict.getOrPut(it.url) { FocusRequester() }
                }
            focusRequestersDict.clear()
            focusRequestersDict.putAll(newDict)
            items.map { focusRequestersDict.getValue(it.url) }
        }

    val sectionPrefix = "${EPISODES.prefix}$title"

    Column(
        modifier =
            modifier
                .horizontalBleed(MaterialTheme.spacing.extraLarge)
                .fillMaxWidth()
                .focusGroup()
                .sectionFocusRestorer(sectionKeyPrefix = sectionPrefix),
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
                key(item.url) {
                    val onClicked = remember(item) { { onItemClicked(item) } }
                    val onLongClicked = remember(item) { { onItemLongClicked(item) } }
                    EpisodesRowSectionItem(
                        item = item,
                        onItemClicked = onClicked,
                        onItemLongClicked = onLongClicked,
                        modifier =
                            Modifier
                                .focusRequester(focusRequesters[index])
                                .withFocusRestoration("$sectionPrefix${item.url}")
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
private fun EpisodesRowSectionItem(
    item: EpisodeItem,
    onItemClicked: () -> Unit,
    onItemLongClicked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MediaCard(
        title = item.titlePl,
        posterUrl = item.posterUrl,
        aspectRatio = 1.5f,
        onItemClicked = onItemClicked,
        onItemLongClicked = onItemLongClicked,
        modifier = modifier,
        progressProvider = { item.progress },
        isFinished = item.isFinished,
        width = itemWidth,
    )
}

private val itemWidth = 300.dp
