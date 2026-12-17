package com.pointlessapps.filman.data.onboarding

import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.RECENTLY_FINISHED_WINDOW_MS
import com.pointlessapps.filman.data.mapper.toWatched
import com.pointlessapps.filman.data.model.DiscoverParams
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed

/** A row of the first-run title picker. [id] keys the localized row title in the UI. */
data class OnboardingRowSpec(val id: String, val feed: TmdbFeed)

data class OnboardingRow(val id: String, val items: List<MovieItem>)

object OnboardingCatalog {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /**
     * Titles picked during onboarding are history, not recent activity: they are stamped just
     * outside the "recently finished" window so they stay out of Continue Watching and rewatch prompts.
     */
    const val BACKDATE_MS = RECENTLY_FINISHED_WINDOW_MS + DAY_MS

    private fun genre(mediaType: MediaType, genreId: Int) = TmdbFeed.Discover(
        mediaType = mediaType,
        params = DiscoverParams(withGenres = genreId.toString(), voteCountGte = 200),
    )

    val ROWS = listOf(
        OnboardingRowSpec("trending", TmdbFeed.TrendingAll()),
        OnboardingRowSpec("popular_movies", TmdbFeed.MoviesPopular),
        OnboardingRowSpec("popular_tv", TmdbFeed.TvPopular),
        OnboardingRowSpec("top_movies", TmdbFeed.MoviesTopRated),
        OnboardingRowSpec("top_tv", TmdbFeed.TvTopRated),
        OnboardingRowSpec("action", genre(MediaType.MOVIE, 28)),
        OnboardingRowSpec("comedy", genre(MediaType.MOVIE, 35)),
        OnboardingRowSpec("drama", genre(MediaType.MOVIE, 18)),
        OnboardingRowSpec("scifi", genre(MediaType.MOVIE, 878)),
        OnboardingRowSpec("horror", genre(MediaType.MOVIE, 27)),
        OnboardingRowSpec("crime_tv", genre(MediaType.TV, 80)),
        OnboardingRowSpec("animation", genre(MediaType.MOVIE, 16)),
        OnboardingRowSpec("family", TmdbFeed.KidsPopularMovies),
    )

    /** Drops titles already shown in an earlier row and rows left without titles. */
    fun dedupeRows(rows: List<OnboardingRow>, maxPerRow: Int = 20): List<OnboardingRow> {
        val seen = HashSet<String>()
        return rows.mapNotNull { row ->
            val items = row.items
                .filter { it.url.isNotEmpty() && seen.add(it.url) }
                .take(maxPerRow)
            if (items.isEmpty()) null else row.copy(items = items)
        }
    }

    /** Poster urls for the animated collage, taken round-robin so genres mix. */
    fun collagePosters(rows: List<OnboardingRow>, limit: Int = 36): List<String> {
        val out = LinkedHashSet<String>()
        var index = 0
        while (out.size < limit) {
            var any = false
            for (row in rows) {
                val item = row.items.getOrNull(index) ?: continue
                any = true
                if (item.posterUrl.isNotEmpty()) out.add(item.posterUrl)
                if (out.size >= limit) break
            }
            if (!any) break
            index++
        }
        return out.toList()
    }

    /**
     * Saves the picks: [watched] become Watched history entries (movies at 100%, shows at show
     * level), [liked] are added to favorites.
     */
    fun applySelection(
        progressManager: ProgressManager,
        favoritesManager: FavoritesManager,
        watched: Collection<MovieItem>,
        liked: Collection<MovieItem>,
        now: Long = System.currentTimeMillis(),
    ) {
        for (item in watched) {
            progressManager.saveProgress(item.toWatched().copy(timestamp = now - BACKDATE_MS))
        }
        for (item in liked) {
            if (!favoritesManager.isFavorite(item.url)) favoritesManager.addFavorite(item)
        }
    }
}
