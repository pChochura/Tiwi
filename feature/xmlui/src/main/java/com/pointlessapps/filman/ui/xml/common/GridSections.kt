package com.pointlessapps.filman.ui.xml.common

import androidx.annotation.StringRes
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.RECOMMENDED

private const val ITEM_COUNT_PER_ROW = 5

/** Arguments of the Compose `moviesGridSection` that change what it lays out. */
internal data class GridSectionSpec(
    val title: String?,
    val movies: List<MoviesGridItem>,
    /** Disambiguates item keys of sections sharing a title (generated rows). */
    val keyId: String = "",
    val showLoadMore: Boolean = false,
    val isLoadingNextPage: Boolean = false,
    /** "Show more" loads more of this static section (`LoadMoreForSection`). */
    @StringRes val showMoreTitleRes: Int? = null,
    /** "Show more" loads more of this generated row (`LoadMoreForGeneratedRow`). */
    val showMoreRowId: String? = null,
    /** Without a "show more" tile, binding the last card asks for the next page of this section. */
    @StringRes val autoPageTitleRes: Int? = null,
    val headerActions: List<HeaderAction> = emptyList(),
)

/** Same items and rules as `moviesGridSection`. */
internal fun MutableList<ScreenItem>.addGridSection(
    spec: GridSectionSpec,
    progressMap: Map<String, Float>,
    tvShowBadge: String,
) {
    val title = spec.title
    if (spec.movies.isEmpty() && !spec.isLoadingNextPage && !spec.showLoadMore) return

    if (title != null) {
        add(ScreenItem.Header("movies_grid_section_header_${title}_${spec.keyId}", title, spec.headerActions))
    }

    // A full last row is dropped so the "show more" tile completes it instead of starting a new row.
    val displayed = if (spec.showLoadMore && spec.movies.size % ITEM_COUNT_PER_ROW == 0 && spec.movies.isNotEmpty()) {
        spec.movies.dropLast(1)
    } else {
        spec.movies
    }
    val keys = displayed.uniqueKeys(title)
    displayed.forEachIndexed { index, item ->
        add(
            ScreenItem.GridCard(
                card = gridCard(item, keys[index], RECOMMENDED.prefix, progressMap[item.movieItem.url], tvShowBadge),
                loadsNextPageOf = spec.autoPageTitleRes.takeIf { index == displayed.lastIndex && !spec.showLoadMore },
            ),
        )
    }

    if (spec.showLoadMore && !spec.isLoadingNextPage) {
        add(
            ScreenItem.ShowMore(
                key = "movies_grid_section_show_more_${title}_${spec.keyId}",
                sectionTitleRes = spec.showMoreTitleRes,
                rowId = spec.showMoreRowId,
                lastCardFocusKey = displayed.lastOrNull()?.let { "${RECOMMENDED.prefix}${it.movieItem.url}" },
            ),
        )
    }

    if (spec.isLoadingNextPage) add(ScreenItem.LoadingFooter("movies_grid_section_loading_next_page_${title}_${spec.keyId}"))
}

/** `generatedRowsSection`: endless discovery rows and the sentinel that asks for the next one. */
internal fun MutableList<ScreenItem>.addGeneratedRows(
    rows: List<MoviesSection>,
    titles: List<String>,
    isGenerating: Boolean,
    isDone: Boolean,
    progressMap: Map<String, Float>,
    tvShowBadge: String,
    /** Adds items right after the generated row at the given index (Home prompt cards). */
    afterRow: (rowIndex: Int) -> Unit = {},
) {
    rows.forEachIndexed { index, section ->
        addGridSection(
            GridSectionSpec(
                title = titles[index],
                movies = section.movies,
                keyId = section.rowId,
                showLoadMore = section.hasMore,
                showMoreRowId = section.rowId,
            ),
            progressMap,
            tvShowBadge,
        )
        afterRow(index)
    }
    if (rows.isNotEmpty() && !isDone) add(ScreenItem.Loader(isGenerating, rows.size))
}
