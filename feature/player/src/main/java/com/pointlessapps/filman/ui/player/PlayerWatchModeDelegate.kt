package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.data.api.autoPlayable
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.model.WatchModeResolver
import com.pointlessapps.filman.ui.core.TextValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Handles the quick mode row (Original / Subtitles / Voice-over / Dubbing). A pick that needs loading (another
 * source, a subtitle search or download) pauses playback and shows a loader until the new state is ready, so
 * nothing is missed. Playback resumes only if it was playing before the pick.
 */
internal class PlayerWatchModeDelegate(
    private val stateProvider: () -> PlayerState,
    private val updateState: ((PlayerState) -> PlayerState) -> Unit,
    private val sendEffect: (PlayerEffect) -> Unit,
    private val sourceDelegate: PlayerSourceDelegate,
    private val launchWork: (
        context: CoroutineContext,
        onError: ((Throwable) -> Unit)?,
        block: suspend CoroutineScope.() -> Unit,
    ) -> Job,
) {
    private var switchJob: Job? = null

    /** Identifies the latest switch; a superseded or cancelled switch must not finish on its behalf. */
    private var switchToken: Any? = null
    private var resumeAfterSwitch = false

    fun select(mode: WatchMode) {
        val state = stateProvider()
        if (state.detailedMedia == null || state.videoUrl == null) return
        if (!state.isSwitchingWatchMode) resumeAfterSwitch = state.isPlaying
        // Detach before cancelling so the cancelled switch does not finish (and resume) on our behalf.
        val previous = switchJob
        switchJob = null
        switchToken = null
        previous?.cancel()
        sourceDelegate.markUserSourceChoice()

        val target = pickTarget(mode)
        val mayWaitForSources = target == null && state.isFetchingMoreSources && !currentFitsBest(mode)

        if (target == null && !mayWaitForSources) {
            switchJob = null
            sourceDelegate.applyWatchMode(mode)
            sourceDelegate.persistWatchMode(mode)
            if (!isSubtitleWorkPending(mode) && isLektorSettled(stateProvider())) {
                // Nothing to load (or the subtitle came from the prefetch cache): switch instantly.
                finish(resume = true)
                return
            }
        }

        updateState { it.copy(isSwitchingWatchMode = true, pendingWatchMode = mode, isPlaying = false) }
        val token = Any()
        switchToken = token
        // launchHandled reports cancellation through onError too; only a real failure of the latest switch ends it.
        val onError: (Throwable) -> Unit = { t ->
            if (t !is CancellationException && switchToken === token) finish(resume = true)
        }
        switchJob = launchWork(EmptyCoroutineContext, onError) {
            try {
                var switched = false
                var timeoutMs = MODE_SWITCH_TIMEOUT_MS
                if (target != null || mayWaitForSources) {
                    val source = target ?: awaitLateSource(mode)
                    if (source != null) {
                        sourceDelegate.changeVideoSource(source, persistChoice = true, forcedMode = mode)
                        switched = true
                        // Large direct files legitimately need longer than the generic limit to start.
                        timeoutMs = maxOf(timeoutMs, loadTimeoutFor(source.url) + SWITCH_TIMEOUT_MARGIN_MS)
                    } else {
                        sourceDelegate.applyWatchMode(mode)
                    }
                    sourceDelegate.persistWatchMode(mode)
                }
                val ready = awaitReady(mode, switched, timeoutMs)
                if (!ready) {
                    sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_mode_switch_timeout)))
                } else if (mode == WatchMode.LEKTOR && stateProvider().isLektorEnabled) {
                    sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_mode_ai_lektor_fallback)))
                }
            } finally {
                if (switchToken === token) finish(resume = true)
            }
        }
    }

    private fun pickTarget(mode: WatchMode) = stateProvider().let { state ->
        WatchModeResolver.pickSource(
            mode = mode,
            sources = state.alternativeSources.autoPlayable(),
            current = state.currentSource,
            failedUrls = state.failedUrls,
            isPolishProduction = state.isPolishProduction,
        )
    }

    /** True when the current source has the best audio kind for [mode], so a late source cannot improve it. */
    private fun currentFitsBest(mode: WatchMode): Boolean {
        val state = stateProvider()
        val current = state.currentSource ?: return false
        return WatchModeResolver.classify(current, state.isPolishProduction) ==
                WatchModeResolver.preferredKinds(mode).first()
    }

    /** Sources may still be arriving; wait briefly for one that matches [mode]. */
    private suspend fun awaitLateSource(mode: WatchMode): ExtractedVideo? {
        var waited = 0L
        while (waited < SOURCE_WAIT_MS) {
            pickTarget(mode)?.let { return it }
            if (!stateProvider().isFetchingMoreSources) break
            delay(POLL_MS)
            waited += POLL_MS
        }
        return pickTarget(mode)
    }

    private fun isSubtitleWorkPending(mode: WatchMode): Boolean {
        val state = stateProvider()
        val needsSubs = WatchModeResolver.needsSubtitles(mode, state.currentSource, state.isPolishProduction) ||
                state.isLektorEnabled
        return needsSubs && (state.isFetchingPolishSubtitles || state.isLoadingSubtitleContent)
    }

    /**
     * Polls until the switch is ready. Returns false when [timeoutMs] passes without becoming ready. A running
     * voice-over model download counts as progress and restarts the clock, so a slow download is not cut short.
     */
    private suspend fun awaitReady(mode: WatchMode, switchedSource: Boolean, timeoutMs: Long): Boolean {
        var waited = 0L
        while (true) {
            val state = stateProvider()
            if (state.shared.errorMessage != null) return true
            val sourceReady = !switchedSource || (state.duration > 0 && !state.isBuffering)
            if (sourceReady && !isSubtitleWorkPending(mode) && isLektorSettled(state)) return true
            if (waited >= timeoutMs) return false
            delay(POLL_MS)
            waited += POLL_MS
            if (state.lektorModelDownloadProgress != null || state.isLektorModelExtracting) waited = 0L
        }
    }

    /**
     * The voice-over must have a cue ready before playback starts, otherwise the first lines are missed. Nothing to
     * wait for when it is off, or when there is no subtitle text that could ever produce a cue.
     */
    private fun isLektorSettled(state: PlayerState): Boolean =
        !state.isLektorEnabled || state.rawSubtitleContent == null || state.isLektorReady

    /** The user pressed play or pause mid-switch; remember it and apply it once the switch finishes. */
    fun deferPlayback(play: Boolean) {
        resumeAfterSwitch = play
    }

    /**
     * Holds playback while the voice-over was just turned on from the menu (no mode switch) until it has
     * a cue ready. A switch already in flight waits for the voice-over itself.
     */
    fun holdForLektor() {
        val state = stateProvider()
        if (state.videoUrl == null || state.isSwitchingWatchMode || !state.isLektorEnabled) return
        resumeAfterSwitch = state.isPlaying
        updateState { it.copy(isSwitchingWatchMode = true, pendingWatchMode = null, isLektorReady = false, isPlaying = false) }
        val token = Any()
        switchToken = token
        val onError: (Throwable) -> Unit = { t ->
            if (t !is CancellationException && switchToken === token) finish(resume = true)
        }
        switchJob = launchWork(EmptyCoroutineContext, onError) {
            try {
                // Give the subtitle fetch started by the toggle a moment to raise its pending flag.
                delay(POLL_MS)
                val ready = awaitReady(WatchMode.LEKTOR, false, MODE_SWITCH_TIMEOUT_MS)
                if (!ready) {
                    sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_mode_switch_timeout)))
                }
            } finally {
                if (switchToken === token) finish(resume = true)
            }
        }
    }

    private fun finish(resume: Boolean) {
        switchToken = null
        updateState { it.copy(isSwitchingWatchMode = false, pendingWatchMode = null) }
        if (resume) restorePlayback()
    }

    private fun restorePlayback() {
        if (resumeAfterSwitch) updateState { it.copy(isPlaying = true) }
        resumeAfterSwitch = false
    }

    private companion object {
        const val MODE_SWITCH_TIMEOUT_MS = 20_000L
        const val SOURCE_WAIT_MS = 3_000L
        const val POLL_MS = 100L
        const val SWITCH_TIMEOUT_MARGIN_MS = 5_000L
    }
}
