package com.pointlessapps.filman.ui.components.trailer

/**
 * What the details hero does with its trailer. Pure, so the rules can be tested without Compose.
 *
 * The trailer starts after [HeroTrailer.IDLE_MS] without a key press while the hero has the focus.
 * While it plays everything but the title is hidden; a key press shows it again until the next
 * idle period. Focus leaving the hero pauses the trailer, and it resumes after the next idle
 * period. Once it ended it stays off until the screen is opened again.
 */
data class HeroTrailerState(
    val phase: Phase = Phase.Waiting,
    val chromeHidden: Boolean = false,
) {
    enum class Phase { Waiting, Playing, Paused, Finished }

    /** The trailer layer is composed (playing or paused on a frame). */
    val isActive: Boolean get() = phase == Phase.Playing || phase == Phase.Paused
}

sealed interface HeroTrailerEvent {
    /** [HeroTrailer.IDLE_MS] passed without a key press while the hero had the focus. */
    data object Idle : HeroTrailerEvent

    data object KeyPressed : HeroTrailerEvent

    data object FocusLost : HeroTrailerEvent

    data object Ended : HeroTrailerEvent
}

object HeroTrailer {
    const val IDLE_MS = 5_000L

    fun reduce(state: HeroTrailerState, event: HeroTrailerEvent): HeroTrailerState = when (event) {
        HeroTrailerEvent.Idle -> when (state.phase) {
            HeroTrailerState.Phase.Finished -> state
            else -> HeroTrailerState(HeroTrailerState.Phase.Playing, chromeHidden = true)
        }

        HeroTrailerEvent.KeyPressed -> state.copy(chromeHidden = false)

        HeroTrailerEvent.FocusLost -> when (state.phase) {
            HeroTrailerState.Phase.Playing -> HeroTrailerState(HeroTrailerState.Phase.Paused)
            else -> state.copy(chromeHidden = false)
        }

        HeroTrailerEvent.Ended -> HeroTrailerState(HeroTrailerState.Phase.Finished)
    }
}
