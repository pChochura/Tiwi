package com.pointlessapps.filman.data.rows

import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.model.PageResult
import com.pointlessapps.filman.data.model.TmdbFeed

/**
 * Fetches [page] of a feed and falls back to page 1 when that page is empty, so a row is never
 * lost because of an unlucky random page.
 */
suspend fun TiwiRepository.getFeedPageWithFallback(feed: TmdbFeed, page: Int): PageResult {
    val result = getFeedPage(feed, page)
    return if (page > 1 && result.movies.isEmpty()) getFeedPage(feed, 1) else result
}
