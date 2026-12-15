package com.pointlessapps.filman.data.home

import com.pointlessapps.filman.data.model.MovieItem

/**
 * The screen a set of prompt cards belongs to. Each tab asks only about the kind of titles it
 * shows, and "Surprise me" picks from the same kind. The web client mirrors this file
 * (homeSectionPlanner.js).
 */
enum class PromptScope(
    val key: String,
    /** Question cards between the sections. */
    val maxInline: Int,
    /** Sections between two inline cards. */
    val inlineSpacing: Int,
) {
    HOME("home", maxInline = 4, inlineSpacing = 3),
    MOVIES("movies", maxInline = 2, inlineSpacing = 3),
    TV_SHOWS("tv_shows", maxInline = 2, inlineSpacing = 3),
    KIDS("kids", maxInline = 2, inlineSpacing = 3);

    /** Whether a title of this kind (movie or series) belongs to the screen. */
    fun acceptsMedia(movie: MovieItem?): Boolean = when (this) {
        HOME, KIDS -> true
        MOVIES -> movie?.isTvShow != true
        TV_SHOWS -> movie?.isTvShow == true
    }

    /**
     * Like [acceptsMedia], for titles taken from the user's library. On Kids it also needs a
     * sign that the title suits children, since library items are not filtered like the rows.
     */
    fun acceptsLibrary(movie: MovieItem?): Boolean =
        acceptsMedia(movie) && (this != KIDS || movie?.isKidsFriendly() == true)

    /** First section index an inline card can follow. */
    val firstInlineAfter: Int get() = 1

    /** Section indexes after which [count] inline cards go. */
    fun inlineSlots(count: Int): List<Int> = List(count) { firstInlineAfter + it * inlineSpacing }
}

private const val GENRE_ANIMATION = 16
private const val GENRE_FAMILY = 10751
private const val GENRE_KIDS = 10762
private val KIDS_CERTIFICATIONS = setOf("G", "PG", "TV-Y", "TV-Y7", "TV-G", "0", "6", "7", "BO")

/** A cartoon or family title, or one with a children's age rating. */
fun MovieItem.isKidsFriendly(): Boolean =
    genreIds.any { it == GENRE_ANIMATION || it == GENRE_FAMILY || it == GENRE_KIDS } ||
        certification?.uppercase() in KIDS_CERTIFICATIONS

/** The mood buttons of the "What are you in the mood for?" card, with the TMDB genre each one picks from. */
enum class Mood(val key: String, val movieGenreId: Int, val tvGenreId: Int) {
    LAUGH("laugh", movieGenreId = 35, tvGenreId = 35),
    THRILL("thrill", movieGenreId = 53, tvGenreId = 9648),
    RELAX("relax", movieGenreId = 10751, tvGenreId = 10751),
}
