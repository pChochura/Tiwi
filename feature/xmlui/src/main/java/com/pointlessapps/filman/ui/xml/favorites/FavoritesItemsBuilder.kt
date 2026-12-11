package com.pointlessapps.filman.ui.xml.favorites

import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.addGridSection

internal data class FavoritesTexts(
    val title: String,
    val empty: String,
    val tvShowsBadge: String,
)

/** Same content as `FavoritesScreen`'s grid: one titled section, or the empty message. */
internal fun buildFavoritesItems(
    favorites: List<MoviesGridItem>,
    progressMap: Map<String, Float>,
    texts: FavoritesTexts,
    topPaddingPx: Int,
): List<ScreenItem> = buildList {
    add(ScreenItem.TopSpacer(topPaddingPx))
    if (favorites.isEmpty()) {
        add(ScreenItem.Empty(key = "empty_favorites", message = texts.empty))
    } else {
        addGridSection(GridSectionSpec(title = texts.title, movies = favorites), progressMap, texts.tvShowsBadge)
    }
}
