package com.pointlessapps.filman.ui.base

import androidx.annotation.StringRes
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.rows.prepareRowItems
import com.pointlessapps.filman.data.rows.randomPage
import com.pointlessapps.filman.ui.components.sections.MoviesGridItem
import com.pointlessapps.filman.ui.components.sections.MoviesSection
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.random.Random

data class FeedSectionSpec(
    @param:StringRes val titleRes: Int,
    val feed: TmdbFeed,
    val includeInFeatured: Boolean = false,
    /** When above 1 and randomization is enabled, the row starts at a random page up to this value. */
    val randomPageMax: Int = 1,
)

/** Random start pages and the "already known" filter for the fixed rows of a catalog screen. */
data class CatalogRandomization(
    val rng: Random,
    val seen: Set<String>,
)

data class LoadedFeedCatalog(
    val featuredItems: List<MovieItem>,
    val sections: List<MoviesSection>,
    val errorMessage: String? = null,
    val hasError: Boolean = false,
) {
    /** Every title visible on the screen, so generated rows do not repeat them. */
    val shownItems: List<MovieItem>
        get() = featuredItems + sections.flatMap { section -> section.movies.map { it.movieItem } }
}

suspend fun TiwiRepository.loadFeedCatalog(
    specs: List<FeedSectionSpec>,
    featuredLimit: Int = HERO_LIMIT,
    randomization: CatalogRandomization? = null,
    /** The screen's own hero ([loadHero]); the specs' includeInFeatured is only its fallback. */
    heroScreen: HeroScreen? = null,
): LoadedFeedCatalog = coroutineScope {
    val heroDeferred = heroScreen?.let { screen -> async { loadHero(screen) } }
    // Pages are chosen up front, in spec order, so the choice only depends on the seed.
    val plannedPages = specs.map { spec ->
        if (randomization != null && spec.randomPageMax > 1) {
            randomization.rng.randomPage(spec.randomPageMax)
        } else {
            1
        }
    }

    val results = specs.mapIndexed { index, spec ->
        async {
            val page = plannedPages[index]
            var result = getFeedPage(spec.feed, page)
            if (page > 1 && result.movies.isEmpty()) result = getFeedPage(spec.feed, 1)
            // The hero always comes from page 1 so its quality does not depend on the random page.
            val heroSource = if (spec.includeInFeatured && result.page != 1) {
                getFeedPage(spec.feed, 1)
            } else {
                result
            }
            Triple(spec, result, heroSource)
        }
    }.awaitAll()

    val pageResults = results.map { it.second }
    if (pageResults.all { it.movies.isEmpty() } && pageResults.any { it.errorMessage != null }) {
        return@coroutineScope LoadedFeedCatalog(
            featuredItems = emptyList(),
            sections = emptyList(),
            errorMessage = pageResults.firstNotNullOfOrNull { it.errorMessage },
            hasError = true,
        )
    }

    val featured = heroDeferred?.await().orEmpty().take(featuredLimit).ifEmpty {
        results
            .filter { (spec, _, _) -> spec.includeInFeatured }
            .flatMap { (_, _, heroSource) -> heroSource.featuredItems }
            .distinctBy { it.url }
            .take(featuredLimit)
    }

    val shown = featured.map { it.url.canonicalUrl() }.toMutableSet()
    val sections = results.mapNotNull { (spec, pageResult, _) ->
        val movies = if (randomization != null) {
            pageResult.movies.prepareRowItems(randomization.seen, shown, randomization.rng)
        } else {
            pageResult.movies
        }
        if (movies.isEmpty()) {
            null
        } else {
            MoviesSection(
                title = spec.titleRes,
                movies = movies.map(MoviesGridItem::Single),
                feed = pageResult.feed,
                page = pageResult.page,
                hasMore = pageResult.hasMore,
            )
        }
    }

    LoadedFeedCatalog(
        featuredItems = featured,
        sections = sections,
    )
}

suspend fun TiwiRepository.loadMoreMoviesForSection(
    moviesSections: List<MoviesSection>,
    sectionTitle: Int,
    transform: (List<MovieItem>, List<MoviesGridItem>) -> List<MoviesGridItem> = { new, old ->
        (old + new.map { MoviesGridItem.Single(it) }).distinctBy { it.movieItem.url }
    },
): List<MoviesSection>? {
    val section = moviesSections.find { it.title == sectionTitle }
    if (section == null || section.feed == null || !section.hasMore) return null

    val nextPage = section.page + 1
    val pageResult = getFeedPage(feed = section.feed, page = nextPage)

    return moviesSections.map { s ->
        if (s.title == sectionTitle) {
            s.copy(
                movies = transform(pageResult.movies, s.movies),
                page = nextPage,
                hasMore = pageResult.hasMore,
            )
        } else {
            s
        }
    }
}
