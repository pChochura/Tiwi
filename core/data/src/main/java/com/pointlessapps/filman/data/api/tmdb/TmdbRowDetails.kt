package com.pointlessapps.filman.data.api.tmdb

import com.pointlessapps.filman.data.api.dto.MediaSummary

data class NamedId(val id: Int, val name: String)

/**
 * Everything the taste profile needs about one title, loaded with a single
 * append_to_response request (keywords, credits, recommendations, similar).
 */
data class ProfileDetails(
    val key: String,
    val isTvShow: Boolean,
    val title: String,
    val genreIds: List<Int>,
    val keywords: List<NamedId>,
    val directors: List<NamedId>,
    val cast: List<NamedId>,
    val recommendations: List<MediaSummary>,
    val similar: List<MediaSummary>,
)

/** A billed actor of a title with the TMDB popularity of the person. */
data class CastMember(
    val name: String,
    val character: String?,
    val photoUrl: String?,
    val popularity: Double,
)

/**
 * Hero extras loaded with a single append_to_response request (images, videos, credits and
 * release dates / ratings).
 */
data class HeroEnrichment(
    val logoUrl: String?,
    val certification: String?,
    val trailerUrl: String? = null,
    /** Billed cast in billing order. */
    val cast: List<CastMember> = emptyList(),
    /** Genre names in the app language. */
    val genres: List<String> = emptyList(),
    /** Length of a movie; null for series. */
    val runtimeMinutes: Int? = null,
    /** Number of seasons of a series; null for movies. */
    val seasonsCount: Int? = null,
)
