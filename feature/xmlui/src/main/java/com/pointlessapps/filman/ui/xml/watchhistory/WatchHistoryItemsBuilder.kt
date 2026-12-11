package com.pointlessapps.filman.ui.xml.watchhistory

import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.addGridSection

/** A day of the history: its date title and the titles watched that day. */
internal data class HistoryDay(val title: String, val items: List<MoviesGridItem>)

internal data class WatchHistoryTexts(val empty: String, val tvShowsBadge: String)

/** Same content as `WatchHistoryScreen`'s grid: the summary, then one section per day. */
internal fun buildWatchHistoryItems(
    summary: ScreenItem.WatchSummary?,
    days: List<HistoryDay>,
    progressMap: Map<String, Float>,
    texts: WatchHistoryTexts,
    topPaddingPx: Int,
): List<ScreenItem> = buildList {
    add(ScreenItem.TopSpacer(topPaddingPx))
    if (summary == null && days.isEmpty()) add(ScreenItem.Empty(key = "empty_watch_history", message = texts.empty))
    summary?.let(::add)
    days.forEach { day ->
        addGridSection(GridSectionSpec(title = day.title, movies = day.items), progressMap, texts.tvShowsBadge)
    }
}
