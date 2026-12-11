package com.pointlessapps.filman.ui.xml.home

import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.CONTINUE_WATCHING
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.Companion.moviesRowPrefix
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.FEATURED
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.JUMP_BACK_IN
import com.pointlessapps.filman.ui.xml.common.CardSource
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.FeaturedPoster
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.addGeneratedRows
import com.pointlessapps.filman.ui.xml.common.addGridSection
import com.pointlessapps.filman.ui.xml.common.Overlay
import com.pointlessapps.filman.ui.xml.common.RowKind
import com.pointlessapps.filman.ui.xml.common.ScreenItem
import com.pointlessapps.filman.ui.xml.common.movieCard
import com.pointlessapps.filman.ui.xml.common.overlayFor
import com.pointlessapps.filman.ui.xml.common.progressCard

internal data class HomeInput(
    val hasError: Boolean,
    val isShowingStaleData: Boolean,
    val featuredItems: List<MovieItem>,
    val progressItems: List<ProgressItem>,
    val newEpisodes: List<MovieItem>,
    val watchlist: List<MovieItem>,
    val jumpBackInItems: List<ProgressItem>,
    val moviesSections: List<MoviesSection>,
    val generatedRows: List<MoviesSection>,
    val isGeneratingRow: Boolean,
    val generatorDone: Boolean,
    val progressMap: Map<String, Float>,
    val topPaddingPx: Int,
)

/** Strings resolved by the host so the builder stays free of Android resources. */
internal data class HomeTexts(
    val continueWatching: String,
    val newEpisodes: String,
    val watchlist: String,
    val jumpBackIn: String,
    val tvShowsBadge: String,
    val nextEpisode: (seriesTitle: String) -> String,
    val sectionTitles: List<String>,
    val generatedTitles: List<String>,
)

/** Same section order and rules as `HomeScreenContent`'s `LazyVerticalGrid` body. */
internal fun buildHomeItems(input: HomeInput, texts: HomeTexts): List<ScreenItem> {
    if (input.hasError) return listOf(ScreenItem.Error)

    val items = mutableListOf<ScreenItem>()

    if (input.featuredItems.isNotEmpty()) {
        items += ScreenItem.Featured(
            key = "featured_section",
            posters = input.featuredItems.map { featuredPoster(it, input.progressMap[it.url]) },
        )
    } else {
        items += ScreenItem.TopSpacer(input.topPaddingPx)
    }

    if (input.isShowingStaleData) items += ScreenItem.StaleBanner

    progressSection(
        items = items,
        title = texts.continueWatching,
        keyPrefix = "continue_watching",
        sectionPrefix = CONTINUE_WATCHING.prefix,
        source = CardSource.CONTINUE,
        progress = input.progressItems,
        texts = texts,
    )

    moviesRow(items, texts.newEpisodes, input.newEpisodes, CardSource.NEW_EPISODES, input.progressMap)
    moviesRow(items, texts.watchlist, input.watchlist, CardSource.WATCHLIST, input.progressMap)

    progressSection(
        items = items,
        title = texts.jumpBackIn,
        keyPrefix = "jump_back_in",
        sectionPrefix = JUMP_BACK_IN.prefix,
        source = CardSource.JUMP_BACK,
        progress = input.jumpBackInItems,
        texts = texts,
    )

    input.moviesSections.forEachIndexed { index, section ->
        items.addGridSection(
            GridSectionSpec(
                title = texts.sectionTitles[index],
                movies = section.movies,
                keyId = section.rowId,
                showLoadMore = section.hasMore,
                showMoreTitleRes = section.title,
            ),
            input.progressMap,
            texts.tvShowsBadge,
        )
    }

    items.addGeneratedRows(
        rows = input.generatedRows,
        titles = texts.generatedTitles,
        isGenerating = input.isGeneratingRow,
        isDone = input.generatorDone,
        progressMap = input.progressMap,
        tvShowBadge = texts.tvShowsBadge,
    )

    return items
}

private fun featuredPoster(item: MovieItem, progress: Float?): FeaturedPoster {
    // Featured posters treat any known progress below the threshold as "in progress", even 0.
    val overlayAndValue = if (progress == null) Overlay.NONE to 0f else overlayFor(progress).let {
        if (it.first == Overlay.NONE) Overlay.PROGRESS to progress else it
    }
    return FeaturedPoster(
        card = CardUi(
            key = item.url,
            focusKey = "${FEATURED.prefix}${item.url}",
            title = item.titlePl,
            imageUrl = item.posterUrl,
            aspect = 0.75f,
            source = CardSource.FEATURED,
            payload = item,
            overlay = overlayAndValue.first,
            progress = overlayAndValue.second,
            rating = (item.tiwiRating ?: item.filmanRating)?.normalizedScore,
            sectionPrefix = FEATURED.prefix,
        ),
        backdropUrl = item.backgroundUrl,
        logoUrl = item.logoUrl,
        title = item.titlePl,
        certification = item.certification?.takeIf { it.isNotBlank() },
        description = item.description,
    )
}

private fun progressSection(
    items: MutableList<ScreenItem>,
    title: String,
    keyPrefix: String,
    sectionPrefix: String,
    source: CardSource,
    progress: List<ProgressItem>,
    texts: HomeTexts,
) {
    if (progress.isEmpty()) return
    items += ScreenItem.Header("${keyPrefix}_section_header", title)
    items += ScreenItem.Row(
        key = "${keyPrefix}_section",
        kind = RowKind.LANDSCAPE,
        cards = progress.mapIndexed { index, item ->
            progressCard(item, index, source, sectionPrefix, texts.nextEpisode)
        },
    )
}

private fun moviesRow(
    items: MutableList<ScreenItem>,
    title: String,
    movies: List<MovieItem>,
    source: CardSource,
    progressMap: Map<String, Float>,
) {
    if (movies.isEmpty()) return
    val prefix = moviesRowPrefix(title)
    items += ScreenItem.Header("movies_row_section_header_$title", title)
    items += ScreenItem.Row(
        key = "movies_row_section_$title",
        kind = RowKind.POSTER,
        cards = movies.mapIndexed { index, item ->
            movieCard(item, index, source, prefix, progressMap[item.url])
        },
    )
}
