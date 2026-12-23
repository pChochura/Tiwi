package com.pointlessapps.filman.data.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
@Immutable
data class SearchResults(
    val movies: List<MovieItem> = emptyList(),
    val tvShows: List<MovieItem> = emptyList(),
    /** Actors, directors and writers whose name matches. */
    val people: List<ActorInfo> = emptyList(),
    /** The text is a person's name rather than a title: [people] come first. */
    val peopleFirst: Boolean = false,
    /** Titles that fit the text read as a description, one page per feed (movies, series). */
    val described: List<PageResult> = emptyList(),
    /** The text is a description rather than a title: [described] come before the titles. */
    val describedFirst: Boolean = false,
    val errorMessage: String? = null,
    val isAuthError: Boolean = false,
    val isPrimarySource: Boolean = false,
)
