package com.pointlessapps.filman.data.rows

import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem

/** Canonical urls of everything the user already knows: favorites, watch later and anything with progress. */
fun buildSeenSet(
    favorites: List<MovieItem>,
    watchlist: List<MovieItem>,
    progress: List<ProgressItem>,
): Set<String> = buildSet {
    favorites.forEach { add(it.url.canonicalUrl()) }
    watchlist.forEach { add(it.url.canonicalUrl()) }
    progress.forEach {
        add(it.url.canonicalUrl())
        it.parentUrl?.let { parent -> add(parent.canonicalUrl()) }
    }
}

fun List<MovieItem>.excludeSeen(seen: Set<String>): List<MovieItem> =
    filter { it.url.canonicalUrl() !in seen }

/**
 * Prepares the items of a fixed row: drops known titles and titles already used by earlier rows,
 * shuffles, and relaxes the "known titles" filter when too little would remain.
 * Adds the result to [shown] so following rows skip it.
 */
fun List<MovieItem>.prepareRowItems(
    seen: Set<String>,
    shown: MutableSet<String>,
    rng: kotlin.random.Random,
    minItems: Int = 6,
): List<MovieItem> {
    fun List<MovieItem>.fresh() = filter { it.url.canonicalUrl() !in shown }
    var usable = excludeSeen(seen).fresh()
    if (usable.size < minItems) usable = fresh()
    val result = usable.shuffled(rng)
    result.forEach { shown.add(it.url.canonicalUrl()) }
    return result
}
