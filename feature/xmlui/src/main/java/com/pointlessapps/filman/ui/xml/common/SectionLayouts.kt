package com.pointlessapps.filman.ui.xml.common

import androidx.annotation.StringRes
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.ui.base.CollectionPick
import com.pointlessapps.filman.ui.core.SectionFocusRestorationId.RECOMMENDED

/** How a catalog section is laid out. */
internal enum class SectionLayout { GRID, TOP_TEN, SPOTLIGHT }

private const val TOP_TEN_COUNT = 10
private const val TOP_TEN_MIN = 5
private const val SPOTLIGHT_COUNT = 6
private const val SPOTLIGHT_MIN = 3

/**
 * The layout of a section on a screen: the "trending" and "most viewed" lists get the numbered
 * Top 10 row, and one fresh list per screen the spotlight slideshow. Everything else, and every
 * section on Kids, is the grid.
 */
internal fun sectionLayout(scope: PromptScope, @StringRes title: Int): SectionLayout = when (scope) {
    PromptScope.HOME -> when (title) {
        UiR.string.home_trending_today -> SectionLayout.TOP_TEN
        UiR.string.home_trending_series -> SectionLayout.SPOTLIGHT
        else -> SectionLayout.GRID
    }

    PromptScope.MOVIES -> when (title) {
        UiR.string.common_most_viewed -> SectionLayout.TOP_TEN
        UiR.string.movies_now_playing -> SectionLayout.SPOTLIGHT
        else -> SectionLayout.GRID
    }

    PromptScope.TV_SHOWS -> when (title) {
        UiR.string.common_most_viewed -> SectionLayout.TOP_TEN
        UiR.string.tvshows_new_episodes -> SectionLayout.SPOTLIGHT
        else -> SectionLayout.GRID
    }

    PromptScope.KIDS -> SectionLayout.GRID
}

/**
 * Adds a section in the given [layout]. The Top 10 row and the slideshow show only the first
 * titles (the slideshow only those with a backdrop) and have no "show more"; a section without
 * enough titles for its layout falls back to the grid.
 */
internal fun MutableList<ScreenItem>.addLayoutSection(
    layout: SectionLayout,
    spec: GridSectionSpec,
    progressMap: Map<String, Float>,
    tvShowBadge: String,
) {
    val title = spec.title
    val keys = spec.movies.uniqueKeys(title)
    fun cardOf(index: Int) = gridCard(spec.movies[index], keys[index], RECOMMENDED.prefix, progressMap[spec.movies[index].movieItem.url], tvShowBadge)

    when (layout) {
        SectionLayout.TOP_TEN -> {
            val shown = spec.movies.indices.take(TOP_TEN_COUNT)
            if (shown.size >= TOP_TEN_MIN && title != null) {
                add(ScreenItem.Header("movies_top_ten_header_${title}_${spec.keyId}", title))
                add(
                    ScreenItem.StyledRow(
                        key = "movies_top_ten_${title}_${spec.keyId}",
                        style = RowStyle.TOP_TEN,
                        cards = shown.map { cardOf(it).copy(aspect = 2f / 3f, rank = it + 1) },
                    ),
                )
                return
            }
        }

        SectionLayout.SPOTLIGHT -> {
            val slides = spec.movies.indices
                .filter { !spec.movies[it].movieItem.backgroundUrl.isNullOrBlank() }
                .take(SPOTLIGHT_COUNT)
                .map { index ->
                    val movie = spec.movies[index].movieItem
                    SpotlightSlide(
                        card = cardOf(index),
                        backdropUrl = movie.backgroundUrl,
                        meta = listOfNotNull(
                            movie.year?.toString(),
                            (movie.tiwiRating ?: movie.filmanRating)?.normalizedScore?.let { "%.1f".format(it) },
                        ).joinToString(" · "),
                        description = movie.description,
                    )
                }
            if (slides.size >= SPOTLIGHT_MIN && title != null) {
                add(ScreenItem.Header("movies_spotlight_header_${title}_${spec.keyId}", title))
                add(ScreenItem.Spotlight(key = "movies_spotlight_${title}_${spec.keyId}", slides = slides))
                return
            }
        }

        SectionLayout.GRID -> Unit
    }
    addGridSection(spec, progressMap, tvShowBadge)
}

/** The collection banner as a screen item. */
internal fun collectionBanner(pick: CollectionPick, title: String, subtitle: String): ScreenItem.CollectionBanner =
    ScreenItem.CollectionBanner(
        card = CardUi(
            key = "collection_${pick.movie.url}",
            focusKey = "collection_${pick.movie.url}",
            title = pick.movie.titlePl,
            imageUrl = pick.posterUrls.firstOrNull(),
            aspect = 2f / 3f,
            source = CardSource.WATCHLIST,
            payload = pick.movie,
        ),
        title = title,
        subtitle = subtitle,
        backdropUrl = pick.backdropUrl,
        posterUrls = pick.posterUrls,
    )
