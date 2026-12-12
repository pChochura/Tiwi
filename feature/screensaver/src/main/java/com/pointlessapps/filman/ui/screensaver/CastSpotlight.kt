package com.pointlessapps.filman.ui.screensaver

import com.pointlessapps.filman.data.api.tmdb.CastMember

data class SpotlightActor(
    val name: String,
    val role: String?,
    val photoUrl: String,
)

/**
 * Leading actors of a title. [leadPopularity] is the TMDB popularity of the most popular of them,
 * used to tell whether the cast is currently trending.
 */
data class SpotlightCast(
    val actors: List<SpotlightActor>,
    val leadPopularity: Double,
)

internal object CastSpotlight {
    /** TMDB person popularity from which an actor always counts as trending. */
    const val TRENDING_POPULARITY = 15.0

    /**
     * Share of the loaded casts, ranked by [SpotlightCast.leadPopularity], that counts as
     * trending even below [TRENDING_POPULARITY]. TMDB popularity values drift over time, so a
     * fixed threshold alone may match nothing.
     */
    const val TRENDING_SHARE = 1.0 / 3.0

    const val MAX_ACTORS = 2
    const val MIN_ACTORS = 2

    /** Only actors billed this high are considered, so a trending cameo does not qualify. */
    private const val BILLED_WINDOW = 6

    /**
     * Picks up to [MAX_ACTORS] leading actors that have a photo, in billing order. Returns null
     * when fewer than [MIN_ACTORS] remain, because a single face makes a poor spotlight.
     */
    fun from(cast: List<CastMember>): SpotlightCast? {
        val actors = cast.take(BILLED_WINDOW)
            .filter { !it.photoUrl.isNullOrBlank() }
            .take(MAX_ACTORS)
        if (actors.size < MIN_ACTORS) return null
        return SpotlightCast(
            actors = actors.map { SpotlightActor(it.name, it.character, it.photoUrl!!) },
            leadPopularity = actors.maxOf { it.popularity },
        )
    }

    /** Whether [cast] is trending, compared with the casts of all loaded slides ([all]). */
    fun isTrending(cast: SpotlightCast, all: Collection<SpotlightCast>): Boolean {
        if (cast.leadPopularity >= TRENDING_POPULARITY) return true
        if (cast.leadPopularity <= 0.0) return false
        val ranked = all.map { it.leadPopularity }.sortedDescending()
        val count = kotlin.math.ceil(ranked.size * TRENDING_SHARE).toInt().coerceAtLeast(1)
        return cast.leadPopularity >= ranked[count - 1]
    }
}
