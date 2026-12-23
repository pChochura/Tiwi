package com.pointlessapps.filman.data.api.tmdb

import android.util.Log
import com.pointlessapps.filman.core.data.BuildConfig
import com.pointlessapps.filman.data.api.dto.Actor
import com.pointlessapps.filman.data.api.dto.ActorDetail
import com.pointlessapps.filman.data.api.dto.Genre
import com.pointlessapps.filman.data.api.dto.MediaSummary
import com.pointlessapps.filman.data.api.dto.Movie
import com.pointlessapps.filman.data.api.dto.PaginatedResponse
import com.pointlessapps.filman.data.api.dto.Season
import com.pointlessapps.filman.data.api.dto.TvShow
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.ReleaseInfo
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.TmdbFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import com.pointlessapps.filman.data.telemetry.Diag
import com.pointlessapps.filman.data.telemetry.runCatchingReporting

class TmdbApiClient(
    private val client: OkHttpClient,
    private val localeProvider: TmdbLocaleProvider = TmdbLocaleProvider(),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val imdbIdCache = ConcurrentHashMap<String, String>()
    private val sparseKidsCountries = ConcurrentHashMap.newKeySet<String>()

    /** Language tag used for TMDB requests; part of cache keys because it can change at runtime. */
    fun currentLanguageTag(): String = localeProvider.languageTag()

    private fun getApiKey(): String = BuildConfig.TMDB_API_KEY

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun executeGet(url: String): JsonElement = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val body = response.body.string()
                val message = "TMDB request failed with code ${response.code}: $body"
                // Gateway timeouts and outages are transient: aggregated as IO failures, not issues.
                if (response.code >= 500) throw IOException(message)
                throw IllegalStateException(message)
            }
            // Decode straight from the byte stream instead of materialising a String first.
            response.body.byteStream().use { json.decodeFromStream<JsonElement>(it) }
        }
    }

    suspend fun fetchFeed(feed: TmdbFeed, page: Int = 1): PaginatedResponse<MediaSummary> {
        val apiKey = getApiKey()
        val lang = localeProvider.languageTag()
        val country = localeProvider.countryCode()

        if (feed is TmdbFeed.Discover && feed.kids && feed.mediaType == MediaType.MOVIE) {
            return fetchKidsDiscover(feed, apiKey, lang, country, page)
        }

        val kidsExtra = TmdbUrlBuilder.kidsExtraParams(feed)
        if (kidsExtra != null) {
            return fetchKidsMoviesWithFallback(apiKey, lang, page, kidsExtra)
        }

        val url = TmdbUrlBuilder.feedUrl(feed, apiKey, page, lang, country, localeProvider)
            ?: return PaginatedResponse(page, emptyList(), 1, 0)
        return executeGet(url).jsonObject.parsePagedSummaries(
            page,
            TmdbUrlBuilder.defaultMediaType(feed),
        )
    }

    private suspend fun fetchKidsDiscover(
        feed: TmdbFeed.Discover,
        apiKey: String,
        lang: String,
        country: String,
        page: Int,
    ): PaginatedResponse<MediaSummary> {
        val (certCountry, certLte) = localeProvider.kidsMovieCertification()
        val effectiveCountry = if (certCountry in sparseKidsCountries) "US" else certCountry
        val effectiveCert = if (effectiveCountry == "US") "PG" else certLte

        fun url(c: String, lte: String) =
            TmdbUrlBuilder.discoverUrl(feed, apiKey, page, lang, country, c to lte)

        val primary = executeGet(url(effectiveCountry, effectiveCert)).jsonObject
            .parsePagedSummaries(page, "MOVIE")
        if (effectiveCountry != "US" && page == 1 && primary.results.size < 5) {
            sparseKidsCountries.add(certCountry)
            val fallback = executeGet(url("US", "PG")).jsonObject.parsePagedSummaries(page, "MOVIE")
            if (fallback.results.size > primary.results.size) return fallback
        }
        return primary
    }

    private suspend fun fetchKidsMoviesWithFallback(
        apiKey: String,
        lang: String,
        page: Int,
        extraParams: String,
    ): PaginatedResponse<MediaSummary> {
        val (certCountry, certLte) = localeProvider.kidsMovieCertification()
        val effectiveCountry = if (certCountry in sparseKidsCountries) "US" else certCountry
        val effectiveCert = if (effectiveCountry == "US") "PG" else certLte

        val primaryUrl = TmdbUrlBuilder.kidsDiscoverUrl(
            apiKey,
            lang,
            page,
            extraParams,
            effectiveCountry,
            effectiveCert,
        )
        val primaryResponse = executeGet(primaryUrl).jsonObject.parsePagedSummaries(page, "MOVIE")

        if (effectiveCountry != "US" && page == 1 && primaryResponse.results.size < 5) {
            sparseKidsCountries.add(certCountry)
            val fallbackUrl =
                TmdbUrlBuilder.kidsDiscoverUrl(apiKey, lang, page, extraParams, "US", "PG")
            val fallbackResponse =
                executeGet(fallbackUrl).jsonObject.parsePagedSummaries(page, "MOVIE")
            if (fallbackResponse.results.size > primaryResponse.results.size) {
                return fallbackResponse
            }
        }
        return primaryResponse
    }

    suspend fun search(
        query: String = "",
        page: Int = 1,
        language: String? = null,
    ): PaginatedResponse<MediaSummary> {
        if (query.isBlank()) return PaginatedResponse(page, emptyList(), 0, 0)
        val resolvedLanguage = language ?: localeProvider.languageTag()
        val url = TmdbUrlBuilder.searchUrl(getApiKey(), query, page, resolvedLanguage)
        return executeGet(url).jsonObject.parsePagedSummaries(page, null)
    }

    /** Actors, directors and writers with a photo; TMDB also lists crew nobody searches for. */
    suspend fun searchPeople(query: String): List<Actor> {
        val url = TmdbUrlBuilder.searchPeopleUrl(getApiKey(), query, localeProvider.languageTag())
        return executeGet(url).jsonObject.parsePeople()
    }

    /** Id of the TMDB keyword called exactly [name], if there is one. */
    suspend fun findKeywordId(name: String): Int? =
        executeGet(TmdbUrlBuilder.searchKeywordsUrl(getApiKey(), name)).jsonObject.parseKeywordId(name)

    suspend fun findTmdbId(
        title: String,
        year: Int?,
        isTvShow: Boolean,
    ): Int? {
        val apiKey = getApiKey()
        if (apiKey.isBlank() || title.isBlank()) return null
        val url = TmdbUrlBuilder.findTmdbIdUrl(apiKey, title, year, isTvShow)
        return executeGet(url).jsonObject.parseFirstResultId()
    }

    suspend fun getImdbId(ref: MediaRef): String? {
        val cacheKey = "${if (ref.isTvShow) "tv" else "movie"}:${ref.tmdbId}"
        imdbIdCache[cacheKey]?.let { return it }

        val apiKey = getApiKey()
        if (apiKey.isBlank()) return null
        val url = TmdbUrlBuilder.externalIdsUrl(apiKey, ref)
        return runCatchingReporting("TmdbApiClient", "Failed to load IMDb id for $cacheKey") {
            val imdbId = executeGet(url).jsonObject.parseImdbId()
            if (imdbId != null) {
                imdbIdCache[cacheKey] = imdbId
            }
            imdbId
        }.getOrNull()
    }

    suspend fun getMovieGenres(language: String? = null): List<Genre> {
        val resolvedLanguage = language ?: localeProvider.languageTag()
        return fetchGenresSafely(
            TmdbUrlBuilder.movieGenresUrl(getApiKey(), resolvedLanguage),
            "movie",
        )
    }

    suspend fun getTvGenres(language: String? = null): List<Genre> {
        val resolvedLanguage = language ?: localeProvider.languageTag()
        return fetchGenresSafely(TmdbUrlBuilder.tvGenresUrl(getApiKey(), resolvedLanguage), "tv")
    }

    suspend fun getCategories(language: String? = null): List<Genre> = coroutineScope {
        val movieGenresDeferred = async { getMovieGenres(language) }
        val tvGenresDeferred = async { getTvGenres(language) }
        (movieGenresDeferred.await() + tvGenresDeferred.await()).distinctBy { it.id }
    }

    private suspend fun fetchGenresSafely(url: String, kind: String): List<Genre> = try {
        executeGet(url).jsonObject.parseGenres()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diag.e("TmdbApiClient", "Failed to fetch $kind genres", e)
        emptyList()
    }

    suspend fun getMovieDetails(
        id: Int,
        language: String? = null,
    ): Movie {
        val resolvedLanguage = language ?: localeProvider.languageTag()
        val videoLanguages = preferredVideoLanguages()
        val apiKey = getApiKey()
        val url = TmdbUrlBuilder.movieDetailsUrl(apiKey, id, resolvedLanguage, videoLanguages)
        val root = executeGet(url).jsonObject
        val movie = root.toFullMovie(localeProvider.languageCode())
        val collectionId = root.parseCollectionId() ?: return movie
        val parts = runCatchingReporting("TmdbApiClient", "Failed to load collection $collectionId") {
            val colUrl = TmdbUrlBuilder.collectionDetailsUrl(apiKey, collectionId, resolvedLanguage)
            executeGet(colUrl).jsonObject.toCollectionParts()
        }.getOrDefault(emptyList())
        return if (parts.size > 1) movie.copy(collectionParts = parts) else movie
    }

    /**
     * Loads a show and all its seasons. [prioritySeason] (the one the user opened) is requested
     * first and holds a permit before any other season, and the remaining seasons are limited to
     * [SEASON_PARALLELISM] concurrent requests so they cannot starve it. The returned show still
     * contains every season.
     */
    suspend fun getTvShowDetails(
        id: Int,
        language: String? = null,
        prioritySeason: Int? = null,
        onMetadata: (TvShow) -> Unit = {},
    ): TvShow = coroutineScope {
        val resolvedLanguage = language ?: localeProvider.languageTag()
        val apiKey = getApiKey()
        val url =
            TmdbUrlBuilder.tvShowDetailsUrl(apiKey, id, resolvedLanguage, preferredVideoLanguages())
        val root = executeGet(url).jsonObject
        val rawShow = root.toFullTvShow(localeProvider.languageCode())
        onMetadata(rawShow)

        val permits = Semaphore(SEASON_PARALLELISM)
        val seasonNumbers = root.parseSeasonNumbers()
        val priority = prioritySeason?.takeIf { it in seasonNumbers }
        val others = seasonNumbers.filter { it != priority }

        // The season the user opened is a single small request that goes first. The rest are loaded
        // SEASON_BATCH_SIZE at a time through append_to_response instead of one request each.
        val priorityJob = priority?.let { number ->
            async(start = CoroutineStart.UNDISPATCHED) {
                permits.withPermit { listOf(fetchSeasonSafely(apiKey, id, number, resolvedLanguage)) }
            }
        }
        val batchJobs = others.chunked(SEASON_BATCH_SIZE).map { batch ->
            async(start = CoroutineStart.UNDISPATCHED) {
                permits.withPermit { fetchSeasonBatch(apiKey, id, batch, resolvedLanguage) }
            }
        }
        val populatedSeasons = (priorityJob?.let { listOf(it) }.orEmpty() + batchJobs)
            .awaitAll()
            .flatten()
            .sortedBy { it.seasonNumber }

        rawShow.copy(seasons = populatedSeasons)
    }

    private suspend fun fetchSeasonSafely(
        apiKey: String,
        id: Int,
        seasonNumber: Int,
        language: String,
    ): Season = try {
        val seasonUrl = TmdbUrlBuilder.seasonDetailsUrl(apiKey, id, seasonNumber, language)
        executeGet(seasonUrl).jsonObject.parseSeason(seasonNumber)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diag.e("TmdbApiClient", "Failed to fetch season $seasonNumber for show $id", e)
        Season(name = "Season $seasonNumber", seasonNumber = seasonNumber, episodes = emptyList())
    }

    /** One request for several seasons. A season missing from the response is fetched on its own. */
    private suspend fun fetchSeasonBatch(
        apiKey: String,
        id: Int,
        seasonNumbers: List<Int>,
        language: String,
    ): List<Season> {
        if (seasonNumbers.size == 1) return listOf(fetchSeasonSafely(apiKey, id, seasonNumbers.single(), language))
        val root = try {
            executeGet(TmdbUrlBuilder.seasonsBatchUrl(apiKey, id, seasonNumbers, language)).jsonObject
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.e("TmdbApiClient", "Failed to fetch seasons $seasonNumbers for show $id", e)
            null
        }
        return seasonNumbers.map { number ->
            val season = root?.get("season/$number") as? kotlinx.serialization.json.JsonObject
            season?.parseSeason(number) ?: fetchSeasonSafely(apiKey, id, number, language)
        }
    }

    suspend fun getActorDetails(
        id: Int,
        language: String? = null,
    ): ActorDetail {
        val resolvedLanguage = language ?: localeProvider.languageTag()
        val url = TmdbUrlBuilder.actorDetailsUrl(getApiKey(), id, resolvedLanguage)
        return executeGet(url).jsonObject.toActorDetail(id)
    }

    /** Cinema and home release days of a movie. */
    suspend fun getReleaseInfo(id: Int): ReleaseInfo =
        executeGet(TmdbUrlBuilder.movieReleaseDatesUrl(getApiKey(), id)).jsonObject.parseReleaseInfo()

    /** Keywords, credits, recommendations and similar titles in one request. */
    suspend fun getProfileDetails(ref: MediaRef): ProfileDetails {
        val url = TmdbUrlBuilder.profileDetailsUrl(getApiKey(), ref, localeProvider.languageTag())
        return executeGet(url).jsonObject.toProfileDetails(ref.isTvShow, ref.parentRef.canonicalKey)
    }

    /** Logo and age rating in one request. */
    suspend fun getHeroEnrichment(ref: MediaRef): HeroEnrichment {
        val url = TmdbUrlBuilder.heroEnrichmentUrl(
            getApiKey(),
            ref,
            localeProvider.languageTag(),
            preferredVideoLanguages(),
        )
        return executeGet(url).jsonObject.toHeroEnrichment(
            isTvShow = ref.isTvShow,
            languageCode = localeProvider.languageCode(),
            country = localeProvider.countryCode(),
        )
    }

    private fun preferredVideoLanguages(): String =
        listOf(localeProvider.languageCode(), "en", "null").distinct().joinToString(",")

    companion object {
        const val SEASON_PARALLELISM = 4

        /** TMDB allows 20 appended sub-requests per call. */
        const val SEASON_BATCH_SIZE = 10
        const val POSTER_BASE_URL = "https://image.tmdb.org/t/p/w500"
        const val BACKDROP_BASE_URL = "https://image.tmdb.org/t/p/w1280"
        const val PROFILE_BASE_URL = "https://image.tmdb.org/t/p/w342"
    }
}
