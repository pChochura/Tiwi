package com.pointlessapps.filman.data.home

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.rows.pickOne
import com.pointlessapps.filman.data.rows.randomPage
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.random.Random

/**
 * Titles "Surprise me" can pick from: random pages of a taste-matched genre (when the user has
 * favorites), random pages of popular movies and series, plus whatever Home already loaded.
 */
suspend fun loadSurprisePool(
    repository: TiwiRepository,
    favorites: List<MovieItem>,
    watchlist: List<MovieItem>,
    rng: Random,
    extra: List<MovieItem> = emptyList(),
): List<MovieItem> = coroutineScope {
    val genreId = rng.pickOne(HomeSectionPlanner.topGenreIds(favorites, watchlist))
    val feeds = buildList<Pair<TmdbFeed, Int>> {
        add(TmdbFeed.MoviesPopular to rng.randomPage(20))
        add(TmdbFeed.TvPopular to rng.randomPage(10))
        if (genreId != null) {
            val mediaType = if (rng.nextDouble() < 0.7) MediaType.MOVIE else MediaType.TV
            add(TmdbFeed.DiscoverByGenre(mediaType, genreId) to rng.randomPage(5))
        }
    }
    val fetched = feeds
        .map { (feed, page) -> async { runCatching { repository.getFeedPage(feed, page).movies }.getOrDefault(emptyList()) } }
        .flatMap { it.await() }
    extra + fetched
}

/** Fetches a pool and picks one title; null when nothing usable came back. */
suspend fun chooseSurpriseTitle(
    repository: TiwiRepository,
    favorites: List<MovieItem>,
    watchlist: List<MovieItem>,
    progress: List<ProgressItem>,
    dislikedKeys: Set<String>,
    rng: Random,
    extra: List<MovieItem> = emptyList(),
): MovieItem? {
    val pool = loadSurprisePool(repository, favorites, watchlist, rng, extra)
    return HomeSectionPlanner.pickSurprise(pool, favorites, watchlist, progress, dislikedKeys, rng)
}
