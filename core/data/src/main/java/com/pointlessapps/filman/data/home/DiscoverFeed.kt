package com.pointlessapps.filman.data.home

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.random.Random

/** A title of the trailer feed with the details shown over its trailer. */
data class DiscoverItem(
    /** Has its logo and age rating filled in. */
    val movie: MovieItem,
    /** The YouTube link TMDB lists for the title. */
    val trailerPageUrl: String,
    val genres: List<String> = emptyList(),
    val runtimeMinutes: Int? = null,
    val seasonsCount: Int? = null,
)

/**
 * Titles of the trailer feed: the same taste-weighted, unseen picks as "Surprise me", limited to
 * titles with a trailer. The web client mirrors this file (discoverFeed.js).
 */
object DiscoverFeed {
    /** Titles looked up per round; the ones without a trailer are dropped. */
    const val LOOKUPS = 10

    /** A batch smaller than this triggers another round. */
    const val MIN_BATCH = 4
    private const val MAX_ROUNDS = 3

    /**
     * The next titles of the feed, empty when nothing could be loaded. [recommended] are the
     * user's personal recommendations. [shown] holds the canonical urls already looked up and is
     * extended here.
     */
    suspend fun loadBatch(
        repository: TiwiRepository,
        recommended: List<MovieItem>,
        favorites: List<MovieItem>,
        watchlist: List<MovieItem>,
        progress: List<ProgressItem>,
        dislikedKeys: Set<String>,
        shown: MutableSet<String>,
        rng: Random,
    ): List<DiscoverItem> = coroutineScope {
        val batch = mutableListOf<DiscoverItem>()
        var round = 0
        while (round < MAX_ROUNDS && batch.size < MIN_BATCH) {
            val pool = loadSurprisePool(
                repository, favorites, watchlist, rng,
                extra = if (round == 0) recommended else emptyList(),
            ).filterTo(mutableListOf()) { !it.backgroundUrl.isNullOrBlank() && it.url.canonicalUrl() !in shown }
            val picks = mutableListOf<MovieItem>()
            while (picks.size < LOOKUPS) {
                val pick = HomeSectionPlanner.pickSurprise(pool, favorites, watchlist, progress, dislikedKeys, rng) ?: break
                picks += pick
                pool.removeAll { it.url.canonicalUrl() == pick.url.canonicalUrl() }
            }
            val lookups = picks.map { async { repository.getHeroEnrichment(it) } }.awaitAll()
            picks.zip(lookups).forEach { (movie, details) ->
                // A failed lookup may work later, so the title is not used up.
                if (details == null) return@forEach
                shown += movie.url.canonicalUrl()
                val trailer = details.trailerUrl ?: return@forEach
                batch += DiscoverItem(
                    movie = movie.copy(logoUrl = details.logoUrl, certification = details.certification),
                    trailerPageUrl = trailer,
                    genres = details.genres,
                    runtimeMinutes = details.runtimeMinutes,
                    seasonsCount = details.seasonsCount,
                )
            }
            round++
        }
        batch
    }
}
