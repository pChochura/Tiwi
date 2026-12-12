package com.pointlessapps.filman.ui.screensaver

import com.pointlessapps.filman.data.model.MovieItem
import kotlin.math.ceil

/** Picks the titles that are popular enough to get a longer slide and a trailer. */
internal object PopularityClassifier {
    /** Share of the candidates, by popularity, that counts as "really popular". */
    const val TOP_SHARE = 0.10

    /** Titles below this TMDB popularity are never hot, however small the candidate list. */
    const val MIN_POPULARITY = 100.0

    fun hotKeys(
        items: List<MovieItem>,
        topShare: Double = TOP_SHARE,
        minPopularity: Double = MIN_POPULARITY,
    ): Set<String> {
        val ranked = items
            .filter { (it.popularity ?: 0.0) > 0.0 }
            .sortedByDescending { it.popularity }
        if (ranked.isEmpty()) return emptySet()
        val count = ceil(ranked.size * topShare).toInt().coerceAtLeast(1)
        return ranked.take(count)
            .filter { (it.popularity ?: 0.0) >= minPopularity }
            .mapTo(HashSet()) { it.url }
    }
}
