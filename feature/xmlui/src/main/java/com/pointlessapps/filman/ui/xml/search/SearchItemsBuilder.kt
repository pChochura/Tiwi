package com.pointlessapps.filman.ui.xml.search

import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.model.ActorInfo
import com.pointlessapps.filman.data.model.ActorRole
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.xml.common.CardSource
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.addGridSection

internal data class SearchInput(
    val searchText: String,
    val textVersion: Int,
    val activeFilterCount: Int,
    val isFilterActive: Boolean,
    val query: String,
    val searchHistory: List<String>,
    val categories: List<FilterOption>,
    val hasError: Boolean,
    val isSearching: Boolean,
    val isLoadingNextPage: Boolean,
    val moviesSections: List<MoviesSection>,
    val people: List<ActorInfo> = emptyList(),
    val peopleFirst: Boolean = false,
    val followedPersonIds: Set<String> = emptySet(),
    val sectionTitles: List<String>,
    val progressMap: Map<String, Float>,
    /** `MaterialTheme.spacing.extraLarge` in pixels. */
    val gapPx: Int,
)

internal data class SearchTexts(
    val recentlySearched: String,
    val clearAllHistory: String,
    val tvShowsBadge: String,
    val emptyResults: String,
    val resetFilters: String,
    val people: String,
    val roleActor: String,
    val roleDirector: String,
    val roleWriter: String,
)

internal const val EMPTY_SEARCH_RESULTS_KEY = "empty_filter_results"
private const val SKELETON_ROWS = 3

/** Same content as `SearchScreenContent`. */
internal fun buildSearchItems(input: SearchInput, texts: SearchTexts): List<ScreenItem> = buildList {
    add(ScreenItem.SearchBar(input.searchText, input.textVersion, hasActiveFilters = input.activeFilterCount > 0))

    val showCategories = !input.hasError &&
        !input.isSearching &&
        !input.isLoadingNextPage &&
        input.query.isBlank() &&
        !input.isFilterActive &&
        input.moviesSections.isEmpty()

    if (showCategories) {
        if (input.searchHistory.isNotEmpty()) {
            add(ScreenItem.SearchHistory(texts.recentlySearched, input.searchHistory, texts.clearAllHistory))
        } else {
            add(ScreenItem.TopSpacer(input.gapPx, key = "categories_grid_top_spacer"))
        }
        if (input.categories.isEmpty()) {
            repeat(SKELETON_ROWS) { add(ScreenItem.TileSkeletonRow(it, SKELETON_ROWS)) }
        } else {
            input.categories.forEachIndexed { index, category -> add(ScreenItem.ThemeCard(categoryCard(category), index)) }
            add(ScreenItem.TopSpacer(input.gapPx, key = "categories_grid_bottom_spacer"))
        }
    }

    if (input.hasError) {
        add(ScreenItem.Error)
        return@buildList
    }

    if (input.isSearching) add(ScreenItem.LoadingFooter("search_results_loading"))

    // Filters are about titles, so people are left out while any is active.
    val people = if (input.isSearching || input.isFilterActive) emptyList() else input.people
    if (!input.isSearching &&
        (input.query.isNotBlank() || input.isFilterActive) &&
        input.moviesSections.isEmpty() &&
        people.isEmpty()
    ) {
        add(
            ScreenItem.Empty(
                key = EMPTY_SEARCH_RESULTS_KEY,
                message = texts.emptyResults,
                actionText = texts.resetFilters,
                actionIconRes = UiR.drawable.ic_delete,
            ),
        )
    }

    if (input.peopleFirst) addPeople(people, texts, input.followedPersonIds)
    input.moviesSections.forEachIndexed { index, section ->
        addGridSection(
            GridSectionSpec(
                title = input.sectionTitles[index],
                movies = section.movies,
                keyId = section.rowId,
                showLoadMore = section.hasMore,
                isLoadingNextPage = input.isLoadingNextPage && !input.isSearching,
                showMoreTitleRes = section.title,
            ),
            input.progressMap,
            texts.tvShowsBadge,
        )
    }
    if (!input.peopleFirst) addPeople(people, texts, input.followedPersonIds)
}

private fun MutableList<ScreenItem>.addPeople(
    people: List<ActorInfo>,
    texts: SearchTexts,
    followedIds: Set<String>,
) {
    if (people.isEmpty()) return
    add(
        ScreenItem.ActorsRow(
            key = "search_people",
            title = texts.people,
            cards = people.map { person ->
                CardUi(
                    key = person.url,
                    focusKey = "search_person_${person.url}",
                    title = person.name,
                    imageUrl = person.avatarUrl,
                    aspect = 2f / 3f,
                    source = CardSource.ACTOR,
                    payload = person,
                    subtitle = when (person.role) {
                        ActorRole.DIRECTOR -> texts.roleDirector
                        ActorRole.WRITER -> texts.roleWriter
                        else -> texts.roleActor
                    },
                    isFollowed = person.url in followedIds,
                )
            },
        ),
    )
}

private fun categoryCard(category: FilterOption) = CardUi(
    key = "category_${category.id}",
    focusKey = "category_${category.id}",
    title = category.label,
    imageUrl = null,
    aspect = 1.5f,
    source = CardSource.THEME,
    payload = category,
)
