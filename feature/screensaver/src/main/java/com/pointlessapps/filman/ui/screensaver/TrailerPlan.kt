package com.pointlessapps.filman.ui.screensaver

import com.pointlessapps.filman.data.model.MovieItem

/**
 * Decides which slides play a trailer, so trailers stay occasional. Only these slides have their
 * trailer resolved, which also keeps the YouTube lookups down.
 */
internal object TrailerPlan {
    /** A very popular title plays its trailer when at least this many slides passed since the last one. */
    const val HOT_GAP = 3

    /** Any other title plays its trailer when at least this many slides passed since the last one. */
    const val REGULAR_GAP = 6

    fun urls(slides: List<MovieItem>, hotUrls: Set<String>): Set<String> {
        val result = HashSet<String>()
        // The first slide may play a trailer only when it is a very popular title.
        var sinceLast = REGULAR_GAP - 2
        for (slide in slides) {
            sinceLast++
            val gap = if (slide.url in hotUrls) HOT_GAP else REGULAR_GAP
            if (sinceLast >= gap) {
                result += slide.url
                sinceLast = 0
            }
        }
        return result
    }
}
