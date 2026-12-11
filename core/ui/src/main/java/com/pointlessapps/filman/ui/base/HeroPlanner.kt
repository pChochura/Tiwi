package com.pointlessapps.filman.ui.base

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.TmdbFeed
import com.pointlessapps.filman.data.model.TrendingWindow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * The screens with a featured hero, in the order they claim titles: a screen never repeats a title
 * already featured by a screen before it. Each one has its own sources (page 1 only, so the hero
 * always shows the strongest titles), combined in turns.
 */
enum class HeroScreen(val sources: List<TmdbFeed>) {
    HOME(listOf(TmdbFeed.TrendingAll(TrendingWindow.DAY))),
    MOVIES(listOf(TmdbFeed.MoviesNowPlaying, TmdbFeed.MoviesPopular)),
    TV_SHOWS(listOf(TmdbFeed.TvAiringToday, TmdbFeed.TvOnTheAir)),
    KIDS(listOf(TmdbFeed.KidsPopularMovies, TmdbFeed.KidsTvShows)),
}

const val HERO_LIMIT = 10

/**
 * Picks the hero of every screen in [feeds] (source lists in [HeroScreen.sources] order), in
 * [HeroScreen] order. Only titles with a backdrop qualify; sources are interleaved so a screen
 * with two sources shows both; titles claimed by an earlier screen are skipped.
 */
fun planHeroes(
    feeds: Map<HeroScreen, List<List<MovieItem>>>,
    limit: Int = HERO_LIMIT,
): Map<HeroScreen, List<MovieItem>> {
    val claimed = mutableSetOf<String>()
    return HeroScreen.entries.filter { it in feeds }.associateWith { screen ->
        val candidates = feeds.getValue(screen).map { source ->
            source.filter { !it.backgroundUrl.isNullOrBlank() && it.url.canonicalUrl() !in claimed }
        }
        val picked = mutableListOf<MovieItem>()
        val pickedKeys = mutableSetOf<String>()
        val longest = candidates.maxOfOrNull { it.size } ?: 0
        for (index in 0 until longest) {
            for (source in candidates) {
                if (picked.size == limit) break
                val item = source.getOrNull(index) ?: continue
                if (pickedKeys.add(item.url.canonicalUrl())) picked += item
            }
        }
        claimed += pickedKeys
        picked
    }
}

/**
 * The hero of [screen]. Loads page 1 of its sources and of every screen before it (the feed cache
 * shares these requests with the rows and the other screens), so the result does not depend on
 * which screens were opened first.
 */
suspend fun TiwiRepository.loadHero(screen: HeroScreen): List<MovieItem> = coroutineScope {
    val screens = HeroScreen.entries.filter { it.ordinal <= screen.ordinal }
    val feeds = screens.map { s ->
        s to s.sources.map { feed -> async { getFeedPage(feed, 1).movies } }
    }.associate { (s, pages) -> s to pages.awaitAll() }
    planHeroes(feeds).getValue(screen)
}
