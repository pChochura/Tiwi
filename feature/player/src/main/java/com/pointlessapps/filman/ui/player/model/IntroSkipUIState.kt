package com.pointlessapps.filman.ui.player.model

import androidx.compose.runtime.Immutable

@Immutable
data class IntroSkipUIState(
    val isVisible: Boolean = false,
    /** Where the skip button seeks to. */
    val skipToMs: Long = 0L,
    /** The offered segment is the jump the user made in an earlier episode, not a service answer. */
    val isLearned: Boolean = false,
    /** A remembered jump exists for this episode, so a timing-only subtitle is worth loading to snap it. */
    val hasLearnedEntry: Boolean = false,
    /** A service answered or a remembered jump exists: a timing-only subtitle lets the bounds snap to the stream. */
    val needsTimingSubtitle: Boolean = false,
    /** Where the end credits start according to a service (see CreditsStart.resolve), also for movies. */
    val creditsStartMs: Long? = null,
)
