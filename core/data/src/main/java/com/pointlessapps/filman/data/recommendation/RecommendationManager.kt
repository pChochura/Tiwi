package com.pointlessapps.filman.data.recommendation

import com.pointlessapps.filman.data.api.dto.MediaSummary
import com.pointlessapps.filman.data.api.dto.PaginatedResponse
import com.pointlessapps.filman.data.cache.TtlLruCache
import com.pointlessapps.filman.data.api.tmdb.TmdbApiClient
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MediaFilterState
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.Rating
import com.pointlessapps.filman.data.model.SortOption
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlin.math.ln1p
import kotlin.math.min

class RecommendationManager(
    private val favoritesManager: FavoritesManager,
    private val progressManager: ProgressManager,
    private val tmdbApiClient: TmdbApiClient,
) {
    // Seeds repeat between refreshes and screens, so pages are cached and concurrent loads are shared.
    private val feedCache = TtlLruCache<Triple<TmdbFeed, Int, String>, PaginatedResponse<MediaSummary>>(
        maxEntries = FEED_CACHE_MAX,
        ttlMs = FEED_CACHE_TTL_MS,
    )

    private suspend fun fetchFeedCached(feed: TmdbFeed, page: Int): PaginatedResponse<MediaSummary> =
        feedCache.getOrLoad(Triple(feed, page, tmdbApiClient.currentLanguageTag())) {
            tmdbApiClient.fetchFeed(feed, page)
        }

    private data class SeedEntry(val ref: MediaRef, val weight: Double)

    private data class ProgressAggregate(
        val ref: MediaRef,
        var count: Int,
        var hasCompleted: Boolean,
        var latestTs: Long,
    )

    suspend fun getPersonalizedRecommendations(page: Int = 1): Pair<List<MovieItem>, Boolean> =
        withContext(Dispatchers.IO) {
            val nowMs = System.currentTimeMillis()
            val favorites = favoritesManager.getFavorites()
            val progress = progressManager.progressItemsFlow.value

            val favRefs = favorites.mapNotNull { MediaRef.parse(it.url, it.isTvShow)?.parentRef }
            val allFavKeys = favRefs.map { it.canonicalKey }.toSet()

            val rotatedFavs = rotateFavorites(favRefs, MAX_FAV_SEEDS, nowMs)
            val progressSeeds = buildProgressSeeds(progress, allFavKeys, nowMs)

            val seedEntries = mutableListOf<SeedEntry>()
            val seenSeedKeys = mutableSetOf<String>()
            for (ref in rotatedFavs) {
                if (seenSeedKeys.add(ref.canonicalKey)) {
                    seedEntries.add(SeedEntry(ref, 3.5))
                }
            }
            for (entry in progressSeeds) {
                if (seedEntries.size >= MAX_SEEDS) break
                if (seenSeedKeys.add(entry.ref.canonicalKey)) {
                    seedEntries.add(entry)
                }
            }

            if (seedEntries.isEmpty()) return@withContext emptyList<MovieItem>() to false

            val allWatchedKeys = progress
                .flatMap { item ->
                    listOfNotNull(
                        item.url.canonicalUrl(),
                        item.parentUrl?.canonicalUrl(),
                    )
                }.toSet()

            val excludedKeys = allFavKeys + seedEntries.map { it.ref.canonicalKey } + allWatchedKeys

            val discoverFeed = inferTopGenreFeed(favorites, progress)
            val seedDeferreds = seedEntries.map { entry ->
                async {
                    val result = runCatchingReporting("RecommendationManager", "Recommendation seed failed") {
                        fetchFeedCached(TmdbFeed.Recommendations(entry.ref), page)
                    }.getOrNull()
                    entry.weight to result
                }
            }
            val discoverDeferred = discoverFeed?.let { feed ->
                async {
                    runCatchingReporting("RecommendationManager", "Discover feed failed") {
                        fetchFeedCached(feed, page)
                    }.getOrNull()
                }
            }

            val seedPages = seedDeferreds.awaitAll()
            val discoverPage = discoverDeferred?.await()

            val hasMore = seedPages.any { (_, res) -> res != null && res.page < res.totalPages }
            val scores = mutableMapOf<String, Double>()
            val candidatesByKey = mutableMapOf<String, MediaSummary>()

            for ((weight, pageResult) in seedPages) {
                if (pageResult == null) continue
                var addedFromSeed = 0
                for (item in pageResult.results) {
                    if (item.posterPath.isNullOrBlank() || item.mediaType == "PERSON") continue
                    if (item.voteCount != null && item.voteCount < MIN_VOTE_COUNT) continue
                    val key = summaryKey(item)
                    if (key in excludedKeys) continue
                    if (addedFromSeed >= MAX_ITEMS_PER_SEED) break
                    addedFromSeed++

                    candidatesByKey.putIfAbsent(key, item)
                    scores[key] = (scores[key] ?: 0.0) + weight
                }
            }

            if (discoverPage != null) {
                var addedFromDiscover = 0
                for (item in discoverPage.results) {
                    if (item.posterPath.isNullOrBlank() || item.mediaType == "PERSON") continue
                    val key = summaryKey(item)
                    if (key in excludedKeys) continue
                    if (addedFromDiscover >= MAX_ITEMS_PER_SEED) break
                    addedFromDiscover++

                    candidatesByKey.putIfAbsent(key, item)
                    scores[key] = (scores[key] ?: 0.0) + 1.0
                }
            }

            if (candidatesByKey.isEmpty()) return@withContext emptyList<MovieItem>() to false

            val topRecommendations = candidatesByKey.values
                .sortedByDescending { summary ->
                    (scores[summaryKey(summary)] ?: 0.0) + qualityTieBreaker(summary)
                }
                .take(15)

            val movies = topRecommendations.map { summary ->
                val isTv = summary.mediaType == "TV_SHOW"
                val itemUrl = if (isTv) "show_${summary.id}" else "movie_${summary.id}"
                MovieItem(
                    url = itemUrl,
                    titlePl = summary.title,
                    titleEn = summary.originalTitle,
                    posterUrl = TmdbApiClient.POSTER_BASE_URL + summary.posterPath,
                    backgroundUrl = summary.backdropPath?.let { TmdbApiClient.BACKDROP_BASE_URL + it },
                    description = summary.overview,
                    year = summary.releaseDate?.take(4)?.toIntOrNull(),
                    tiwiRating = summary.voteAverage?.takeIf { it > 0.0 }
                        ?.let { Rating(it.toFloat(), 10f) },
                    imdbRating = summary.voteAverage?.takeIf { it > 0.0 }
                        ?.let { Rating(it.toFloat(), 10f) },
                    isTvShow = isTv,
                    detailsRequest = DetailsRequest.Url(itemUrl, isTv),
                    genreIds = summary.genreIds,
                    voteCount = summary.voteCount,
                    originalLanguage = summary.originalLanguage,
                )
            }
            movies to hasMore
        }

    private fun rotateFavorites(favRefs: List<MediaRef>, count: Int, nowMs: Long): List<MediaRef> {
        if (favRefs.size <= count) return favRefs
        val pinned = favRefs.take(3)
        val rest = favRefs.drop(3)
        val need = count - pinned.size
        // Rotate remaining favorites hourly so recommendations stay fresh across sessions
        val offset = ((nowMs / HOUR_MS) % rest.size).toInt()
        val rotated = (0 until min(need, rest.size)).map { i ->
            rest[(offset + i) % rest.size]
        }
        return pinned + rotated
    }

    private fun buildProgressSeeds(
        progress: List<ProgressItem>,
        favKeys: Set<String>,
        nowMs: Long,
    ): List<SeedEntry> {
        val byParent = mutableMapOf<String, ProgressAggregate>()
        for (item in progress) {
            val isTv = item.season != null || item.parentUrl?.startsWith("show_") == true
            val parentRef = MediaRef.parse(item.parentUrl ?: item.url, isTv)?.parentRef ?: continue
            if (parentRef.canonicalKey in favKeys) continue

            val isCompleted = item is ProgressItem.Watched ||
                    item is ProgressItem.NextEpisode ||
                    item.progressPercentage >= 0.95f
            if (!isCompleted && item.progressPercentage < 0.25f) continue

            val existing = byParent[parentRef.canonicalKey]
            if (existing != null) {
                existing.count += 1
                existing.hasCompleted = existing.hasCompleted || isCompleted
                existing.latestTs = maxOf(existing.latestTs, item.timestamp)
            } else {
                byParent[parentRef.canonicalKey] = ProgressAggregate(
                    ref = parentRef,
                    count = 1,
                    hasCompleted = isCompleted,
                    latestTs = item.timestamp,
                )
            }
        }

        return byParent.values
            .map { entry ->
                val baseWeight = if (entry.hasCompleted || entry.count >= 2) 2.0 else 1.2
                SeedEntry(entry.ref, baseWeight * recencyMultiplier(entry.latestTs, nowMs))
            }
            .sortedByDescending { it.weight }
    }

    private fun inferTopGenreFeed(
        favorites: List<MovieItem>,
        progress: List<ProgressItem>,
    ): TmdbFeed.DiscoverFiltered? {
        val genreCounts = mutableMapOf<Int, Int>()
        var tvCount = 0
        var movieCount = 0

        for (fav in favorites) {
            if (fav.isTvShow) tvCount++ else movieCount++
            for (gid in fav.genreIds) {
                genreCounts[gid] = (genreCounts[gid] ?: 0) + 2
            }
        }
        for (item in progress) {
            val isTv = item.season != null || item.parentUrl?.startsWith("show_") == true
            if (isTv) tvCount++ else movieCount++
        }

        val topGenreId = genreCounts.maxByOrNull { it.value }?.key ?: return null
        return TmdbFeed.DiscoverFiltered(
            mediaType = if (tvCount > movieCount) MediaType.TV else MediaType.MOVIE,
            filter = MediaFilterState(
                selectedGenreIds = listOf(topGenreId),
                sortBy = SortOption.POPULARITY_DESC,
                minRating = 6.5f,
            ),
        )
    }

    private fun recencyMultiplier(timestamp: Long, nowMs: Long): Double {
        if (timestamp <= 0L) return 1.0
        val ageDays = ((nowMs - timestamp).coerceAtLeast(0L)) / DAY_MS.toDouble()
        return when {
            ageDays <= 7.0 -> 1.3
            ageDays <= 30.0 -> 1.0
            else -> 0.7
        }
    }

    private fun qualityTieBreaker(summary: MediaSummary): Double {
        val rating = summary.voteAverage?.takeIf { it > 0.0 } ?: 6.0
        val votes = summary.voteCount ?: 100
        return (rating / 10.0) * 0.8 + min(ln1p(votes.toDouble()) / 10.0, 0.5)
    }

    private fun summaryKey(summary: MediaSummary): String =
        if (summary.mediaType == "TV_SHOW") "show_${summary.id}" else "movie_${summary.id}"

    private companion object {
        const val FEED_CACHE_MAX = 60
        const val FEED_CACHE_TTL_MS = 10 * 60_000L
        const val MAX_SEEDS = 8
        const val MAX_FAV_SEEDS = 6
        const val MAX_ITEMS_PER_SEED = 4
        const val MIN_VOTE_COUNT = 50
        const val HOUR_MS = 60L * 60L * 1000L
        const val DAY_MS = 24L * HOUR_MS
    }
}
