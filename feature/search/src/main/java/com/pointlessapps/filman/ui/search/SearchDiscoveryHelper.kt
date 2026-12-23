package com.pointlessapps.filman.ui.search

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.tmdb.applyLocalFilter
import com.pointlessapps.filman.data.model.MediaFilterState
import com.pointlessapps.filman.data.model.MediaType
import com.pointlessapps.filman.data.model.MediaTypeFilter
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.SearchResults
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.ui.components.sections.MoviesSection

/** The titles found by name and the ones that fit the text as a description, narrowed by [filterState]. */
internal fun buildFilteredSearchSections(
    results: SearchResults,
    filterState: MediaFilterState,
): List<MoviesSection> {
    fun List<MovieItem>.toGrid() =
        (if (filterState.isActive) applyLocalFilter(filterState) else this).toSearchGridItems()

    val titles = MoviesSection(
        title = R.string.common_results,
        movies = (
            results.movies.map { it.copy(isTvShow = false) } +
                results.tvShows.map { it.copy(isTvShow = true) }
            ).toGrid(),
    )
    val described = results.described.map { page ->
        val isTv = (page.feed as? TmdbFeed.Discover)?.mediaType == MediaType.TV
        MoviesSection(
            title = if (isTv) R.string.search_described_tv_shows else R.string.search_described_movies,
            movies = page.movies.toGrid(),
            feed = page.feed,
            page = page.page,
            // The next pages come unfiltered from TMDB.
            hasMore = page.hasMore && !filterState.isActive,
        )
    }
    val sections = if (results.describedFirst) described + titles else listOf(titles) + described
    return sections.filter { it.movies.isNotEmpty() }
}

internal fun discoverFeedsFor(filterState: MediaFilterState): Pair<TmdbFeed?, TmdbFeed?> {
    val singleGenreId = filterState.selectedGenreIds.firstOrNull()
    return if (filterState.isSingleGenreOnly && singleGenreId != null) {
        TmdbFeed.DiscoverByGenre(MediaType.MOVIE, singleGenreId) to
                TmdbFeed.DiscoverByGenre(MediaType.TV, singleGenreId)
    } else {
        val moviesFeed = if (filterState.mediaTypeFilter != MediaTypeFilter.TV_SHOWS) {
            TmdbFeed.DiscoverFiltered(MediaType.MOVIE, filterState)
        } else {
            null
        }
        val tvFeed = if (filterState.mediaTypeFilter != MediaTypeFilter.MOVIES) {
            TmdbFeed.DiscoverFiltered(MediaType.TV, filterState)
        } else {
            null
        }
        moviesFeed to tvFeed
    }
}
