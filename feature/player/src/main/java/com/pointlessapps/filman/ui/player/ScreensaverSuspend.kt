package com.pointlessapps.filman.ui.player

import androidx.media3.common.Player

/**
 * Frees the player's decoders and network while the screensaver plays its own trailers above it.
 * Pure, so the rules can be tested without a player.
 */
internal object ScreensaverSuspend {
    enum class Action { NONE, STOP, RESUME }

    /**
     * @param screensaverVisible the screensaver is shown
     * @param suspended the player was stopped for the screensaver earlier
     * @param playbackState the player's current [Player] state
     * @param playWhenReady the player is set to play
     */
    fun decide(
        screensaverVisible: Boolean,
        suspended: Boolean,
        playbackState: Int,
        playWhenReady: Boolean,
    ): Action = when {
        screensaverVisible && !suspended &&
            !playWhenReady &&
            playbackState != Player.STATE_IDLE &&
            playbackState != Player.STATE_ENDED -> Action.STOP

        !screensaverVisible && suspended -> Action.RESUME
        else -> Action.NONE
    }
}
