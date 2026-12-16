package com.pointlessapps.filman.ui.screensaver

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the user stopped (until they resume) the screensaver trailers. Lives as long as the app process, so the
 * choice holds each time the screensaver opens again, and is not saved to the settings.
 */
object ScreensaverTrailerSession {
    private val _disabled = MutableStateFlow(false)
    val disabled: StateFlow<Boolean> = _disabled.asStateFlow()

    fun disable() {
        _disabled.value = true
    }

    fun enable() {
        _disabled.value = false
    }

    /** For tests, which share the process. */
    internal fun reset() {
        _disabled.value = false
    }
}
