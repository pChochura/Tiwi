package com.pointlessapps.filman.data.home

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

/**
 * What a random title was drawn from. It travels with the opened details page, so its "next random"
 * button draws from the same category again.
 */
@Serializable
@Parcelize
data class SurpriseSource(
    val scope: PromptScope = PromptScope.HOME,
    val mood: Mood? = null,
    /** Genres to draw from instead of the user's taste ("more like this title"). */
    val genreIds: List<Int> = emptyList(),
    /** Titles (disliked-style keys) this chain already showed; they are not drawn again. */
    val shown: List<String> = emptyList(),
) : Parcelable
