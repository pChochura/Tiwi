package com.pointlessapps.filman.ui.components.sections

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import com.pointlessapps.filman.ui.base.BaseEvent
import com.pointlessapps.filman.ui.theme.spacing

/**
 * Endless discovery rows rendered below a screen's fixed rows. The sentinel item at the bottom asks
 * the view model for the next row once it is composed, i.e. when the user scrolls close to the end.
 */
fun LazyGridScope.generatedRowsSection(
    rows: List<MoviesSection>,
    isGenerating: Boolean,
    isDone: Boolean,
    resources: Resources,
    leftItemFocusRequesters: MutableMap<String, FocusRequester>,
    onItemClicked: (MoviesGridItem) -> Unit,
    onItemLongClicked: (MoviesGridItem) -> Unit,
    onEvent: (BaseEvent) -> Unit,
    progressProvider: () -> Map<String, Float>,
) {
    rows.forEach { section ->
        val leftItemFocusRequester =
            leftItemFocusRequesters.getOrPut(section.rowId) { FocusRequester() }
        moviesGridSection(
            title = section.displayTitle(resources),
            items = section.movies,
            isLoadingNextPage = false,
            onItemClicked = onItemClicked,
            onItemLongClicked = onItemLongClicked,
            onLoadNextPageRequest = { },
            showLoadMoreButton = section.hasMore,
            onShowMoreClicked = {
                leftItemFocusRequester.requestFocus()
                onEvent(BaseEvent.LoadMoreForGeneratedRow(section.rowId))
            },
            leftItemFocusRequester = leftItemFocusRequester,
            progressProvider = progressProvider,
        )
    }

    if (rows.isNotEmpty() && !isDone) {
        item(
            key = "generated_rows_sentinel",
            span = { GridItemSpan(maxLineSpan) },
            contentType = "GeneratedRowsSentinel",
        ) {
            LaunchedEffect(rows.size) {
                onEvent(BaseEvent.RequestNextGeneratedRow)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(MaterialTheme.spacing.large),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
