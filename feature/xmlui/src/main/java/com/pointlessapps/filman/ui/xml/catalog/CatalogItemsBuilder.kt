package com.pointlessapps.filman.ui.xml.catalog

import androidx.annotation.StringRes
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.FILTER_BAR
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.HeaderAction
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.addGeneratedRows
import com.pointlessapps.filman.ui.xml.common.addGridSection
import com.pointlessapps.filman.ui.xml.common.addLayoutSection
import com.pointlessapps.filman.ui.xml.common.sectionLayout
import com.pointlessapps.filman.ui.xml.common.featuredPoster

/** Filter UI of the Movies / TV Shows catalogs (absent on For Kids). */
internal data class CatalogFilter(
    val isActive: Boolean,
    val isFiltering: Boolean,
    val hasError: Boolean,
    val filteredSection: MoviesSection?,
)

internal data class CatalogInput(
    val hasError: Boolean,
    val isShowingStaleData: Boolean,
    val featuredItems: List<MovieItem>,
    val moviesSections: List<MoviesSection>,
    val generatedRows: List<MoviesSection>,
    val isGeneratingRow: Boolean,
    val generatorDone: Boolean,
    val isLoadingNextPage: Boolean,
    val progressMap: Map<String, Float>,
    val topPaddingPx: Int,
    /** Null: no filter button (For Kids). */
    val filter: CatalogFilter?,
    /** Static sections show a "show more" tile while they have more (Movies / TV Shows); otherwise they page automatically. */
    val showMoreTiles: Boolean,
    val scope: PromptScope,
    /** Cards right below the top section: the important prompts, then always "Surprise me". */
    val pinnedPrompts: List<ScreenItem.Prompt> = emptyList(),
    /** Cards between sections, each with the index of the section it follows. */
    val inlinePrompts: List<Pair<Int, ScreenItem.Prompt>> = emptyList(),
    /** A movie collection to show as a banner after [COLLECTION_AFTER_SECTION] (Movies only). */
    val collection: ScreenItem.CollectionBanner? = null,
)

/** Sections between the top of Movies and its collection banner. */
private const val COLLECTION_AFTER_SECTION = 1

/** Strings resolved by the host so the builder stays free of Android resources. */
internal data class CatalogTexts(
    val tvShowsBadge: String,
    val sectionTitles: List<String>,
    val generatedTitles: List<String>,
    val filteredTitle: String?,
    val filterLabel: String,
    val resetFilters: String,
    val emptyFilterResults: String,
)

internal object CatalogIds {
    val FILTER_TRIGGER = "${FILTER_BAR.prefix}trigger"
    val FILTER_RESET = "${FILTER_BAR.prefix}reset"
    const val EMPTY_FILTER_RESULTS = "empty_filter_results"
}

/** Same sections and rules as `MoviesScreenContent` / `TvShowsScreenContent` / `ForKidsScreenContent`. */
internal fun buildCatalogItems(input: CatalogInput, texts: CatalogTexts): List<ScreenItem> {
    if (input.hasError) return listOf(ScreenItem.Error)

    val items = mutableListOf<ScreenItem>()
    val filter = input.filter
    val filtering = filter?.isActive == true

    if (!filtering && input.featuredItems.isNotEmpty()) {
        items += ScreenItem.Featured(
            key = "featured_section",
            posters = input.featuredItems.map { featuredPoster(it, input.progressMap[it.url]) },
        )
    } else {
        items += ScreenItem.TopSpacer(input.topPaddingPx)
    }

    if (input.isShowingStaleData) items += ScreenItem.StaleBanner

    val filterActions = filter?.let { filterActions(it.isActive, texts) }.orEmpty()

    if (filter != null && filter.isActive) {
        val section = filter.filteredSection
        when {
            filter.isFiltering -> items += ScreenItem.LoadingFooter("filter_loading")
            filter.hasError -> items += ScreenItem.Error
            section != null && section.movies.isEmpty() && !section.hasMore -> items += ScreenItem.Empty(
                key = CatalogIds.EMPTY_FILTER_RESULTS,
                message = texts.emptyFilterResults,
                actionText = texts.resetFilters,
                actionIconRes = UiR.drawable.ic_delete,
            )

            section != null -> items.addGridSection(
                spec(section, texts.filteredTitle, input, showMoreTitleRes = section.title, actions = filterActions),
                input.progressMap,
                texts.tvShowsBadge,
            )
        }
        return items
    }

    items += input.pinnedPrompts
    // The banner goes after the first section from its default spot that no question card follows.
    val collectionAfter = (COLLECTION_AFTER_SECTION until input.moviesSections.size)
        .firstOrNull { index -> input.inlinePrompts.none { it.first == index } }
    fun inlineAfter(sectionIndex: Int) {
        input.inlinePrompts.forEach { (afterRow, prompt) -> if (afterRow == sectionIndex) items += prompt }
    }

    input.moviesSections.forEachIndexed { index, section ->
        items.addLayoutSection(
            sectionLayout(input.scope, section.title),
            spec(
                section = section,
                title = texts.sectionTitles[index],
                input = input,
                showMoreTitleRes = section.title,
                actions = if (index == 0) filterActions else emptyList(),
            ),
            input.progressMap,
            texts.tvShowsBadge,
        )
        inlineAfter(index)
        if (index == collectionAfter) input.collection?.let { items += it }
    }

    items.addGeneratedRows(
        rows = input.generatedRows,
        titles = texts.generatedTitles,
        isGenerating = input.isGeneratingRow,
        isDone = input.generatorDone,
        progressMap = input.progressMap,
        tvShowBadge = texts.tvShowsBadge,
        afterRow = { inlineAfter(input.moviesSections.size + it) },
    )
    return items
}

private fun spec(
    section: MoviesSection,
    title: String?,
    input: CatalogInput,
    @StringRes showMoreTitleRes: Int,
    actions: List<HeaderAction>,
) = GridSectionSpec(
    title = title,
    movies = section.movies,
    keyId = section.rowId,
    showLoadMore = input.showMoreTiles && section.hasMore,
    isLoadingNextPage = input.isLoadingNextPage,
    showMoreTitleRes = showMoreTitleRes.takeIf { input.showMoreTiles },
    autoPageTitleRes = section.title.takeIf { !input.showMoreTiles },
    headerActions = actions,
)

/** `FilterActionRow`: reset (only while filtering) and the filter button. */
private fun filterActions(isActive: Boolean, texts: CatalogTexts) = listOfNotNull(
    HeaderAction(CatalogIds.FILTER_RESET, UiR.drawable.ic_delete, texts.resetFilters).takeIf { isActive },
    HeaderAction(CatalogIds.FILTER_TRIGGER, UiR.drawable.ic_filter, texts.filterLabel, highlighted = isActive),
)
