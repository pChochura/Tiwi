package com.pointlessapps.filman.ui.screensaver

import com.pointlessapps.filman.data.telemetry.contentData
import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.model.TrendingWindow
import com.pointlessapps.filman.ui.components.trailer.ResolvedTrailer
import com.pointlessapps.filman.ui.components.trailer.TrailerResolver
import com.pointlessapps.filman.ui.components.trailer.YoutubeTrailerResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random
import com.pointlessapps.filman.data.telemetry.Diag

class ScreensaverViewModel(
    private val repository: TiwiRepository,
    private val watchlistManager: WatchlistManager,
    private val favoritesManager: FavoritesManager? = null,
    private val progressManager: ProgressManager? = null,
    private val dislikedManager: DislikedManager? = null,
    // Only tests set a seeded source, so the order is predictable there.
    randomOverride: Random? = null,
    trailerResolverOverride: TrailerResolver? = null,
    // The "Play trailers" setting. Read when a trailer would be looked up.
    private val trailersEnabled: () -> Boolean = { true },
) : ViewModel() {

    private val random: Random = randomOverride ?: Random.Default

    private val _movies = MutableStateFlow<List<MovieItem>>(emptyList())
    val movies = _movies.asStateFlow()

    // Urls of the very popular titles, which get a longer slide and a trailer.
    private val _hotUrls = MutableStateFlow<Set<String>>(emptySet())
    val hotUrls = _hotUrls.asStateFlow()
    val watchlist = watchlistManager.watchlistFlow

    // Logo and age rating per slide (url -> enriched item), loaded when a slide is shown.
    private val _extras = MutableStateFlow<Map<String, MovieItem>>(emptyMap())
    val extras = _extras.asStateFlow()

    // Leading actors per slide (url -> cast), for the cast spotlight layout.
    private val _cast = MutableStateFlow<Map<String, SpotlightCast>>(emptyMap())
    val cast = _cast.asStateFlow()

    // Playable trailer per slide (url -> stream), once it was resolved.
    private val _trailers = MutableStateFlow<Map<String, ResolvedTrailer>>(emptyMap())
    val trailers = _trailers.asStateFlow()
    private val heroJobs = HashMap<String, Job>()

    // Slides picked by [TrailerPlan], the details of loaded slides (url -> movie and TMDB
    // trailer link) and the slides whose trailer lookup started.
    private var trailerUrls: Set<String> = emptySet()
    private val trailerRequests = HashMap<String, Pair<MovieItem, String?>>()
    private val startedTrailers = HashSet<String>()
    private val trailerResolver: TrailerResolver = trailerResolverOverride
        ?: YoutubeTrailerResolver(
            language = { repository.currentLanguageTag().substringBefore('-') },
            checkLinks = true,
        )

    init {
        Analytics.instance.track(AnalyticsEvent.SCREENSAVER_SHOWN)
        viewModelScope.launch {
            loadSlides()
        }
    }

    private suspend fun loadSlides() {
        // Snapshot taken when the screensaver opens, so a title added to the watchlist from a
        // slide stays visible until the next time.
        val excluded = excludedKeys()

        val initial = SlideCandidates.build(
            candidates = repository.getFeedPage(TmdbFeed.TrendingAll(TrendingWindow.DAY)).movies,
            excludedKeys = excluded,
            random = random,
        )
        // The layout of a slide is chosen when it appears and depends on its cast, so the
        // first slides wait briefly for their details.
        plan(initial)
        val firstDetails = initial.take(PRELOADED_SLIDES).map(::loadExtras)
        withTimeoutOrNull(FIRST_DETAILS_TIMEOUT_MS) { firstDetails.joinAll() }
        publish(initial)

        val additionalFeeds = listOf(
            TmdbFeed.MoviesPopular,
            TmdbFeed.TvPopular,
            TmdbFeed.MoviesTopRated,
            TmdbFeed.TrendingAll(TrendingWindow.WEEK),
        )
        val pool = mutableListOf<MovieItem>()
        for (feed in additionalFeeds) {
            val page = repository.getFeedPage(feed, page = 1)
            pool.addAll(page.movies)
        }
        favoritesManager?.let { pool.addAll(it.favoritesFlow.value) }

        val shown = SlideCandidates.keysOf(initial)
        val rest = SlideCandidates.build(pool, excluded + shown, random)
        if (rest.isNotEmpty()) {
            publish(initial + rest)
        }
    }

    private fun publish(slides: List<MovieItem>) {
        plan(slides)
        _movies.value = slides
    }

    /** Picks the very popular titles and the slides that play a trailer. */
    private fun plan(slides: List<MovieItem>) {
        val hot = PopularityClassifier.hotKeys(slides)
        _hotUrls.value = hot
        trailerUrls = TrailerPlan.urls(slides, hot)
        // A slide whose details loaded before it was picked gets its trailer now.
        for ((url, request) in trailerRequests) {
            if (url in trailerUrls) startTrailer(request.first, request.second)
        }
    }

    private fun excludedKeys(): Set<String> {
        val keys = HashSet<String>()
        keys += SlideCandidates.keysOf(watchlistManager.watchlistFlow.value)
        progressManager?.let { keys += SlideCandidates.watchedKeys(it.progressItemsFlow.value) }
        dislikedManager?.let { keys += it.state.value.keys }
        return keys
    }

    fun loadExtras(movie: MovieItem): Job {
        heroJobs[movie.url]?.let { job ->
            // The slide comes up again: a trailer that stopped working is looked up again.
            trailerRequests[movie.url]?.let { (item, pageUrl) ->
                if (movie.url in trailerUrls) startTrailer(item, pageUrl)
            }
            return job
        }
        val job = viewModelScope.launch {
            val hero = repository.getHeroEnrichment(movie)
            if (hero == null) {
                Log.d(TAG, "No details for ${movie.url}, no cast or trailer")
                return@launch
            }
            _extras.update {
                it + (movie.url to movie.copy(
                    logoUrl = hero.logoUrl,
                    certification = hero.certification,
                ))
            }
            CastSpotlight.from(hero.cast)?.let { spotlight ->
                _cast.update { it + (movie.url to spotlight) }
            }
            // Separate from this job, so waiting for the details does not wait for the trailer.
            trailerRequests[movie.url] = movie to hero.trailerUrl
            if (movie.url in trailerUrls) startTrailer(movie, hero.trailerUrl)
        }
        heroJobs[movie.url] = job
        return job
    }

    private fun startTrailer(movie: MovieItem, pageUrl: String?) {
        if (!trailersEnabled() || ScreensaverTrailerSession.disabled.value) return
        if (!startedTrailers.add(movie.url)) return
        viewModelScope.launch { loadTrailer(movie, pageUrl) }
    }

    private suspend fun loadTrailer(movie: MovieItem, pageUrl: String?) {
        val trailer = try {
            trailerResolver.resolve(movie, pageUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.w(TAG, "Trailer lookup failed for ${movie.url}", e)
            null
        }
        if (trailer != null) _trailers.update { it + (movie.url to trailer) }
    }

    /**
     * Drops a trailer that could not be played, so the backdrop returns. Stream links expire after
     * a few hours, which a screensaver left on reaches; the next time the slide comes up a new
     * link is looked up.
     */
    fun onTrailerFailed(movie: MovieItem) {
        _trailers.update { it - movie.url }
        startedTrailers -= movie.url
    }

    // True once the user stopped the trailers, until the app process ends.
    val trailersStopped = ScreensaverTrailerSession.disabled

    /** Whether the trailer button makes sense: trailers are turned on in the settings. */
    fun canToggleTrailers(): Boolean = trailersEnabled()

    /** Stops the trailers for the rest of the session, or brings them back. */
    fun toggleTrailers() {
        if (ScreensaverTrailerSession.disabled.value) {
            ScreensaverTrailerSession.enable()
            // Slides whose lookup was skipped while stopped get their trailer now.
            for ((url, request) in trailerRequests) {
                if (url in trailerUrls) startTrailer(request.first, request.second)
            }
        } else {
            ScreensaverTrailerSession.disable()
        }
    }

    fun toggleWatchlist(movie: MovieItem): Boolean {
        val added = if (watchlistManager.isInWatchlist(movie.url)) {
            watchlistManager.removeFromWatchlist(movie.url)
            false
        } else {
            watchlistManager.addToWatchlist(movie)
            true
        }
        Analytics.instance.track(
            if (added) AnalyticsEvent.WATCHLIST_ADDED else AnalyticsEvent.WATCHLIST_REMOVED,
            contentData(movie.url, movie.isTvShow) + mapOf("source" to "screensaver"),
        )
        return added
    }

    private companion object {
        const val TAG = "ScreensaverTrailer"
        const val PRELOADED_SLIDES = 2
        const val FIRST_DETAILS_TIMEOUT_MS = 2_500L
    }
}
