package com.pointlessapps.filman.data.home

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.model.DetailsRequest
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
 * Titles "Surprise me" (or a mood button) can pick from. By default: random pages of a
 * taste-matched genre (when the user has favorites), random pages of popular titles of the
 * screen's kind, plus whatever the screen already loaded. With a [mood]: random pages of that
 * mood's genre, for the movies and/or series the [scope] covers ([extra] titles may not fit it).
 */
suspend fun loadSurprisePool(
    repository: TiwiRepository,
    favorites: List<MovieItem>,
    watchlist: List<MovieItem>,
    rng: Random,
    extra: List<MovieItem> = emptyList(),
    scope: PromptScope = PromptScope.HOME,
    mood: Mood? = null,
    /** Genres to draw from instead of the user's taste ("more like this title"). */
    genreIds: List<Int> = emptyList(),
): List<MovieItem> = coroutineScope {
    val mediaTypes = when (scope) {
        PromptScope.MOVIES -> listOf(MediaType.MOVIE)
        PromptScope.TV_SHOWS -> listOf(MediaType.TV)
        PromptScope.HOME, PromptScope.KIDS -> listOf(MediaType.MOVIE, MediaType.TV)
    }
    val feeds = buildList<Pair<TmdbFeed, Int>> {
        if (mood != null) {
            mediaTypes.forEach { type ->
                val genre = if (type == MediaType.MOVIE) mood.movieGenreId else mood.tvGenreId
                add(TmdbFeed.DiscoverByGenre(type, genre) to rng.randomPage(8))
                add(TmdbFeed.DiscoverByGenre(type, genre) to rng.randomPage(8))
            }
            return@buildList
        }
        if (genreIds.isNotEmpty() && scope != PromptScope.KIDS) {
            val type = mediaTypes.singleOrNull() ?: MediaType.MOVIE
            genreIds.shuffled(rng).take(2).forEach { add(TmdbFeed.DiscoverByGenre(type, it) to rng.randomPage(6)) }
            return@buildList
        }
        when (scope) {
            PromptScope.KIDS -> {
                add(TmdbFeed.KidsPopularMovies to rng.randomPage(5))
                add(TmdbFeed.KidsTvShows to rng.randomPage(5))
                add(TmdbFeed.KidsTopRatedFamily to rng.randomPage(5))
            }

            else -> {
                if (MediaType.MOVIE in mediaTypes) add(TmdbFeed.MoviesPopular to rng.randomPage(20))
                if (MediaType.TV in mediaTypes) add(TmdbFeed.TvPopular to rng.randomPage(10))
                val genreId = rng.pickOne(HomeSectionPlanner.topGenreIds(favorites, watchlist))
                if (genreId != null) {
                    val mediaType = mediaTypes.singleOrNull() ?: if (rng.nextDouble() < 0.7) MediaType.MOVIE else MediaType.TV
                    add(TmdbFeed.DiscoverByGenre(mediaType, genreId) to rng.randomPage(5))
                }
            }
        }
    }
    val fetched = feeds
        .map { (feed, page) -> async { runCatching { repository.getFeedPage(feed, page).movies }.getOrDefault(emptyList()) } }
        .flatMap { it.await() }
    val loaded = if (mood == null) extra + fetched else fetched
    loaded.filter { scope.acceptsLibrary(it) || (scope == PromptScope.KIDS && it.genreIds.isEmpty()) }
}

/** Fetches a pool and picks one title [source] did not show yet; null when nothing usable came back. */
suspend fun chooseSurpriseTitle(
    repository: TiwiRepository,
    favorites: List<MovieItem>,
    watchlist: List<MovieItem>,
    progress: List<ProgressItem>,
    dislikedKeys: Set<String>,
    rng: Random,
    source: SurpriseSource,
    extra: List<MovieItem> = emptyList(),
): MovieItem? {
    val pool = loadSurprisePool(repository, favorites, watchlist, rng, extra, source.scope, source.mood, source.genreIds)
    return HomeSectionPlanner.pickSurprise(pool, favorites, watchlist, progress, dislikedKeys + source.shown, rng)
}

/** Request for a title picked from [source]; its page offers the next one from there. */
fun MovieItem.surpriseRequest(source: SurpriseSource): DetailsRequest =
    DetailsRequest.Url(url, isTvShow, source.copy(shown = source.shown + DislikedManager.keyOf(url, isTvShow)))
