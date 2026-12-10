package com.pointlessapps.filman.ui.player

import kotlin.math.abs

internal const val SEEK_TARGET_REACHED_TOLERANCE_MS = 2_000L
internal const val SEEK_TARGET_TIMEOUT_MS = 3_000L

/**
 * Tracks a committed seek until the player has caught up, so the translucent "pending seek"
 * segment of the progress bar is always removed eventually.
 */
internal class SeekTargetTracker {
    var target: Long? = null
        private set
    private var startedAt = 0L
    private var hasStartedBuffering = false

    fun onSeek(targetMs: Long, now: Long) {
        target = targetMs
        startedAt = now
        hasStartedBuffering = false
    }

    /** Returns true if the target was cleared by this update. */
    fun onUpdate(positionMs: Long, isBuffering: Boolean, isPlaying: Boolean, now: Long): Boolean {
        val current = target ?: return false
        val done =
            if (isBuffering) {
                hasStartedBuffering = true
                false
            } else {
                hasStartedBuffering ||
                    abs(positionMs - current) < SEEK_TARGET_REACHED_TOLERANCE_MS ||
                    !isPlaying
            }
        if (done || now - startedAt >= SEEK_TARGET_TIMEOUT_MS) {
            clear()
            return true
        }
        return false
    }

    fun clear() {
        target = null
        hasStartedBuffering = false
    }
}
