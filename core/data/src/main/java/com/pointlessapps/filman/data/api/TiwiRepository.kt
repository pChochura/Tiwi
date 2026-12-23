package com.pointlessapps.filman.data.api

import android.util.Log
import com.pointlessapps.filman.data.api.dto.LinksResponse
import com.pointlessapps.filman.data.api.dto.Movie
import com.pointlessapps.filman.data.api.dto.TvShow
import com.pointlessapps.filman.data.api.tmdb.TmdbApiClient
import com.pointlessapps.filman.data.api.tmdb.TmdbUrlBuilder
import com.pointlessapps.filman.data.follow.PersonRelease
import com.pointlessapps.filman.data.follow.releaseCandidates
import com.pointlessapps.filman.data.search.DescribedQuery
import com.pointlessapps.filman.data.model.ActorDetails
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.FilterOption
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.model.ReleaseInfo
import com.pointlessapps.filman.data.model.SearchResults
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.api.tmdb.HeroEnrichment
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.rows.ProfileEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import com.pointlessapps.filman.data.cache.TtlLruCache
import com.pointlessapps.filman.data.telemetry.Diag

class TiwiRepository(
    private val tmdbApiClient: TmdbApiClient,
    private val streamApiLinkSource: StreamApiLinkSource,
) {
    // Caches are bounded and keyed by language too, because the locale can change at runtime.
    private val tvShowCache = TtlLruCache<Pair<Int, String>, TvShow>(DETAILS_MAX, DETAILS_TTL_MS)
    private val movieCache = TtlLruCache<Pair<Int, String>, Movie>(DETAILS_MAX, DETAILS_TTL_MS)
    private val feedCache = TtlLruCache<FeedKey, PageResult>(FEED_MAX, FEED_TTL_MS)
    private val profileCache = TtlLruCache<Pair<String, String>, ProfileEntry>(SMALL_MAX, SMALL_TTL_MS)
    private val heroCache = TtlLruCache<Pair<String, String>, HeroEnrichment>(SMALL_MAX, SMALL_TTL_MS)

    private data class FeedKey(val feed: TmdbFeed, val page: Int, val language: String)

    private fun language(): String =
        runCatching { tmdbApiClient.currentLanguageTag() }.getOrDefault("")

    /** Language tag of the content currently served; callers key persisted snapshots by it. */
    fun currentLanguageTag(): String = language()

    fun wakeUp(): Job = streamApiLinkSource.wakeUp()

    /** Fire-and-forget broken-stream report. Returns true when the provider was just disabled. */
    suspend fun reportBrokenStream(provider: String, url: String, automatic: Boolean): Boolean =
        streamApiLinkSource.reportBroken(provider, url, automatic)

    fun getCachedLinks(url: String): LinksResponse? {
        val ref = MediaRef.parse(url) ?: return null
        val key = streamApiLinkSource.linkKey(ref.tmdbId, ref.season, ref.episode)
        return streamApiLinkSource.getLinks(key)
    }

    /**
     * Cached (10 min, 100 pages) and de-duplicated: concurrent callers for the same feed page
     * share one request. Error and empty results are not cached.
     */
    suspend fun getFeedPage(feed: TmdbFeed, page: Int = 1): PageResult =
        feedCache.getOrLoad(
            key = FeedKey(feed, page, language()),
            shouldCache = { it.errorMessage == null && it.movies.isNotEmpty() },
        ) { loadFeedPage(feed, page) }

    private suspend fun loadFeedPage(feed: TmdbFeed, page: Int): PageResult {
        return try {
            val res = tmdbApiClient.fetchFeed(feed, page)
            val movies = res.results
                .filter { it.mediaType != "PERSON" }
                .map { it.toMovieItem() }

            val featuredCandidates = movies.filter { !it.backgroundUrl.isNullOrBlank() }
            val featuredItems = (featuredCandidates.ifEmpty { movies }).take(5)

            PageResult(
                featuredItems = featuredItems,
                movies = movies,
                feed = feed,
                page = res.page,
                totalPages = res.totalPages,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("FilmanRepository", "Error during TMDB feed request for $feed", e)
            PageResult(emptyList(), emptyList(), errorMessage = e.message, feed = feed, page = page)
        }
    }

    /** Loads (and caches) the taste profile data of one title with a single request. */
    suspend fun getProfileEntry(ref: MediaRef): ProfileEntry? {
        val parent = ref.parentRef
        val key = parent.canonicalKey to language()
        return try {
            profileCache.getOrLoad(key) {
                val details = tmdbApiClient.getProfileDetails(parent)
                ProfileEntry(
                    key = details.key,
                    isTvShow = details.isTvShow,
                    title = details.title,
                    keywords = details.keywords,
                    directors = details.directors,
                    cast = details.cast,
                    recommendations = details.recommendations
                        .filter { !it.posterPath.isNullOrBlank() }.map { it.toMovieItem() },
                    similar = details.similar
                        .filter { !it.posterPath.isNullOrBlank() }.map { it.toMovieItem() },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("TiwiRepository", "Error loading profile details for $ref", e)
            null
        }
    }

    /** Adds a title logo and age rating to hero items. Items that fail are returned unchanged. */
    suspend fun enrichHeroItems(items: List<MovieItem>): List<MovieItem> = coroutineScope {
        val lang = language()
        items.map { item ->
            async {
                val ref = item.mediaRef ?: return@async item
                val key = ref.parentRef.canonicalKey to lang
                try {
                    val extra = heroCache.getOrLoad(key) {
                        tmdbApiClient.getHeroEnrichment(ref.parentRef)
                    }
                    item.copy(logoUrl = extra.logoUrl, certification = extra.certification)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Diag.e("TiwiRepository", "Hero enrichment failed for ${item.url}", e)
                    item
                }
            }
        }.awaitAll()
    }

    /**
     * Logo, age rating, trailer and billed cast of one title. Shares the cache with
     * [enrichHeroItems], so a title that was enriched before costs no extra request.
     */
    suspend fun getHeroEnrichment(item: MovieItem): HeroEnrichment? {
        val ref = item.mediaRef ?: return null
        val key = ref.parentRef.canonicalKey to language()
        return try {
            heroCache.getOrLoad(key) { tmdbApiClient.getHeroEnrichment(ref.parentRef) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("TiwiRepository", "Error loading hero enrichment for ${item.url}", e)
            null
        }
    }

    fun searchMovies(query: String): Flow<SearchResults> =
        flow {
            try {
                if (query.isBlank()) {
                    emit(SearchResults(emptyList(), emptyList()))
                    return@flow
                }
                emit(search(query))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.e("FilmanRepository", "Error during TMDB search", e)
                emit(SearchResults(errorMessage = e.message))
            }
        }

    /**
     * Titles, people and described titles in parallel. Only a failed title search is an error:
     * without the other two there is just less to show.
     */
    private suspend fun search(query: String): SearchResults = coroutineScope {
        val peopleDeferred = async {
            optional("people") { tmdbApiClient.searchPeople(query).map { it.toActorInfo() } }.orEmpty()
        }
        val describedQuery = DescribedQuery.parse(query)
        val describedDeferred = async { optional("described titles") { loadDescribed(describedQuery) }.orEmpty() }
        val results = tmdbApiClient.search(query = query, page = 1).results
        val (tvShows, movies) = results
            .filter { it.mediaType != "PERSON" && !it.posterPath.isNullOrBlank() }
            .map { it.toMovieItem() }
            .partition { it.isTvShow }
        val people = peopleDeferred.await()
        val words = DescribedQuery.wordsOf(query)
        SearchResults(
            movies = movies,
            tvShows = tvShows,
            people = people,
            peopleFirst = results.firstOrNull()?.mediaType == "PERSON" ||
                (words.size > 1 && people.any { DescribedQuery.wordsOf(it.name) == words }),
            described = describedDeferred.await(),
            describedFirst = describedQuery.unknown.isEmpty() && (movies + tvShows).none { title ->
                DescribedQuery.wordsOf(title.titlePl) == words ||
                    title.titleEn?.let(DescribedQuery::wordsOf) == words
            },
        )
    }

    private suspend fun loadDescribed(query: DescribedQuery): List<PageResult> = coroutineScope {
        // Words the lexicon does not know may still be a TMDB keyword; otherwise it is a title.
        val understood = when {
            query.unknown.isEmpty() -> query
            else -> tmdbApiClient.findKeywordId(query.unknown)?.let { query.copy(themes = query.themes + listOf(listOf(it))) }
        }
        if (understood?.isDescriptive != true) return@coroutineScope emptyList()
        understood.feeds(TmdbUrlBuilder.todayIsoDate())
            .map { async { getFeedPage(it) } }
            .awaitAll()
            .filter { it.movies.isNotEmpty() }
    }

    private suspend fun <T> optional(what: String, load: suspend () -> T): T? = try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diag.e("FilmanRepository", "Error loading $what from TMDB", e)
        null
    }

    suspend fun getMediaDetails(mediaUrlRaw: String, isTvShow: Boolean? = null): DetailedMedia? {
        val ref = MediaRef.parse(mediaUrlRaw, isTvShow) ?: return null
        return if (ref.isTvShow) {
            getTvShowDetails(ref) ?: getMovieDetails(ref.tmdbId)
        } else {
            getMovieDetails(ref.tmdbId) ?: getTvShowDetails(ref)
        }
    }

    private suspend fun getTvShowDetails(ref: MediaRef): DetailedMedia? {
        val id = ref.tmdbId
        val season = ref.season
        val episode = ref.episode
        return try {
            fun prewarm(@Suppress("UNUSED_PARAMETER") show: TvShow) {
                if (season != null && episode != null) {
                    streamApiLinkSource.startExtraction(
                        tmdbId = id,
                        isTvShow = true,
                        season = season,
                        episode = episode,
                    )
                }
            }

            // One load per show, shared by the details screen, the player and the next-episode prefetch.
            // Callers that joined a load someone else started, or hit the cache, start the extraction themselves.
            var prewarmed = false
            val show = tvShowCache.getOrLoad(id to language()) {
                tmdbApiClient.getTvShowDetails(id, prioritySeason = season) {
                    prewarmed = true
                    prewarm(it)
                }
            }
            if (!prewarmed) prewarm(show)

            show.toDetailedMedia(ref)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("FilmanRepository", "Error getting TV show details for $ref", e)
            null
        }
    }

    private suspend fun getMovieDetails(id: Int): DetailedMedia? {
        return try {
            val movie = movieCache.getOrLoad(id to language()) { tmdbApiClient.getMovieDetails(id) }
            streamApiLinkSource.startExtraction(
                tmdbId = id,
                isTvShow = false,
            )
            movie.toDetailedMedia()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("FilmanRepository", "Error getting movie details for $id", e)
            null
        }
    }

    suspend fun getActorDetails(actorUrl: String): ActorDetails? {
        val id = actorUrl.toIntOrNull() ?: return null
        return try {
            tmdbApiClient.getActorDetails(id).toActorDetails()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("FilmanRepository", "Error getting actor details", e)
            null
        }
    }

    /**
     * Recent and upcoming titles of a person, or null when they could not be loaded. The credits
     * come in one request; only released movies need another one, for their digital release day.
     */
    suspend fun getPersonReleases(personId: String): List<PersonRelease>? {
        val id = personId.toIntOrNull() ?: return null
        return try {
            val today = TmdbUrlBuilder.todayIsoDate()
            val candidates = tmdbApiClient.getActorDetails(id).releaseCandidates(today)
            coroutineScope {
                candidates.map { (title, role) ->
                    async {
                        val date = title.releaseDate
                        val release = when {
                            title.mediaType == "TV_SHOW" -> ReleaseInfo(releaseDate = date, homeDate = date)
                            date != null && date > today -> ReleaseInfo(releaseDate = date)
                            else -> optional("release dates") { tmdbApiClient.getReleaseInfo(title.id) }
                                ?: ReleaseInfo(releaseDate = date)
                        }
                        PersonRelease(title.toMovieItem(), role, release)
                    }
                }.awaitAll()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("FilmanRepository", "Error getting releases of a person", e)
            null
        }
    }

    suspend fun getCategories(): List<FilterOption> {
        return try {
            tmdbApiClient.getCategories()
                .map { FilterOption(id = it.id.toString(), label = it.name) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("FilmanRepository", "Error getting categories", e)
            emptyList()
        }
    }

    suspend fun getMovieCategories(): List<FilterOption> {
        return try {
            tmdbApiClient.getMovieGenres()
                .map { FilterOption(id = it.id.toString(), label = it.name) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("FilmanRepository", "Error getting movie categories", e)
            emptyList()
        }
    }

    suspend fun getTvCategories(): List<FilterOption> {
        return try {
            tmdbApiClient.getTvGenres().map { FilterOption(id = it.id.toString(), label = it.name) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("FilmanRepository", "Error getting TV categories", e)
            emptyList()
        }
    }

    suspend fun getLinks(url: String, isTvShow: Boolean, force: Boolean = false): LinksResponse? {
        val ref = MediaRef.parse(url, isTvShow) ?: return null
        val key = streamApiLinkSource.linkKey(ref.tmdbId, ref.season, ref.episode)

        val cached = streamApiLinkSource.getLinks(key)
        if (cached != null && !force) {
            return cached
        }

        return try {
            if (isTvShow && (ref.season == null || ref.episode == null)) return null
            streamApiLinkSource.startExtraction(
                ref.tmdbId,
                isTvShow,
                ref.season,
                ref.episode,
                force,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("TiwiRepository", "Error getting links for $url", e)
            null
        }
    }
}

private const val FEED_MAX = 100
private const val FEED_TTL_MS = 10 * 60_000L
private const val DETAILS_MAX = 50
private const val DETAILS_TTL_MS = 30 * 60_000L
private const val SMALL_MAX = 200
private const val SMALL_TTL_MS = 60 * 60_000L

typealias FilmanRepository = TiwiRepository
