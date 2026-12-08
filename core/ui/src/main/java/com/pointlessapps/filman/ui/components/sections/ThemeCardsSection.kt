package com.pointlessapps.filman.ui.components.sections

import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.itemsIndexed
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.ui.components.SectionHeader

const val THEME_CARD_FOCUS_PREFIX = "theme_card_"

fun LazyGridScope.themeCardsSection(
    title: String,
    themes: List<FilterOption>,
    onThemeClicked: (FilterOption) -> Unit,
) {
    if (themes.isEmpty()) return

    item(
        key = "theme_cards_title",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "ThemeCardsTitle",
    ) {
        SectionHeader(title = title)
    }

    val chunkedThemes = themes.chunked(CATEGORIES_ITEM_COUNT_PER_ROW)
    itemsIndexed(
        items = chunkedThemes,
        key = { _, chunk -> "theme_row_${chunk.first().label}" },
        span = { _, _ -> GridItemSpan(maxLineSpan) },
        contentType = { _, _ -> "ThemeCardsSectionRow" },
    ) { rowIndex, chunk ->
        CategoriesGridSectionRow(
            isLast = rowIndex == chunkedThemes.lastIndex,
            rowIndex = rowIndex,
            rowItems = chunk,
            onItemClicked = onThemeClicked,
            focusRestorationPrefix = THEME_CARD_FOCUS_PREFIX,
        )
    }
}
