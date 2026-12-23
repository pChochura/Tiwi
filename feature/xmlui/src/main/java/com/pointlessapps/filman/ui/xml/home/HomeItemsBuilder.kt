package com.pointlessapps.filman.ui.xml.home

import com.pointlessapps.filman.data.follow.FollowedRelease
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.ReleaseStatus
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.CONTINUE_WATCHING
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.Companion.moviesRowPrefix
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.JUMP_BACK_IN
import com.pointlessapps.filman.ui.xml.common.CardSource
import com.pointlessapps.filman.ui.xml.common.CardUi
import com.pointlessapps.filman.ui.xml.common.featuredPoster
import com.pointlessapps.filman.ui.xml.common.GridSectionSpec
import com.pointlessapps.filman.ui.xml.common.addGeneratedRows
import com.pointlessapps.filman.ui.xml.common.addLayoutSection
import com.pointlessapps.filman.ui.xml.common.sectionLayout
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
    val followedReleases: List<FollowedRelease> = emptyList(),
    val watchlist: List<MovieItem>,
    val jumpBackInItems: List<ProgressItem>,
    val moviesSections: List<MoviesSection>,
    val generatedRows: List<MoviesSection>,
    val isGeneratingRow: Boolean,
    val generatorDone: Boolean,
    val progressMap: Map<String, Float>,
    val topPaddingPx: Int,
    /** Cards right below the hero: the important prompts, then always "Surprise me". */
    val pinnedPrompts: List<ScreenItem.Prompt> = emptyList(),
    /** Cards between rows, each with the index of the row it follows. */
    val inlinePrompts: List<Pair<Int, ScreenItem.Prompt>> = emptyList(),
    /** A movie collection to show as a banner between the sections. */
    val collection: ScreenItem.CollectionBanner? = null,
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
    val followedReleases: String = "",
    val releaseBadge: (FollowedRelease) -> String? = { null },
    val releaseCredits: (FollowedRelease) -> String = { "" },
)

/** Sections between the top of Home and its collection banner. */
private const val COLLECTION_AFTER_SECTION = 2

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

    items += input.pinnedPrompts
    // The banner goes after the first section from its default spot that no question card follows,
    // so it never sits right next to a question.
    val collectionAfter = (COLLECTION_AFTER_SECTION until input.moviesSections.size)
        .firstOrNull { index -> input.inlinePrompts.none { it.first == index } }
    // Fixed rows come first, generated rows continue the numbering after them.
    fun inlineAfter(rowIndex: Int) {
        input.inlinePrompts.forEach { (afterRow, prompt) -> if (afterRow == rowIndex) items += prompt }
    }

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
    followedReleasesRow(items, input.followedReleases, input.progressMap, texts)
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
        items.addLayoutSection(
            sectionLayout(PromptScope.HOME, section.title),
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

private fun followedReleasesRow(
    items: MutableList<ScreenItem>,
    releases: List<FollowedRelease>,
    progressMap: Map<String, Float>,
    texts: HomeTexts,
) {
    if (releases.isEmpty()) return
    items += ScreenItem.Header("followed_releases_header", texts.followedReleases)
    items += ScreenItem.Row(
        key = "followed_releases",
        kind = RowKind.POSTER,
        cards = releases.mapIndexed { index, release ->
            val isUpcoming = release.status == ReleaseStatus.UPCOMING
            movieCard(
                item = release.movie,
                index = index,
                source = if (isUpcoming) CardSource.FOLLOWED_UPCOMING else CardSource.FOLLOWED_RELEASE,
                sectionPrefix = moviesRowPrefix("followed_releases"),
                progress = progressMap[release.movie.url],
                badge = texts.releaseCredits(release),
            ).copy(releaseBadge = texts.releaseBadge(release))
        },
    )
}
