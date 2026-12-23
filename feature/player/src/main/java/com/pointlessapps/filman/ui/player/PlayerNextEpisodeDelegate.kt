package com.pointlessapps.filman.ui.player

import android.util.Log
import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.intro.WatchCompletion
import com.pointlessapps.filman.data.local.SettingsConstants.NextEpisodeAppearance.HIDE
import com.pointlessapps.filman.data.local.SettingsConstants.NextEpisodeAppearance.SHOW
import com.pointlessapps.filman.data.local.SettingsConstants.NextEpisodeAppearance.SHOW_IN_OVERLAY
import com.pointlessapps.filman.data.local.SettingsConstants.NextEpisodeAppearance.SHOW_WITH_TIMER
import com.pointlessapps.filman.data.local.SettingsManager
import com.pointlessapps.filman.ui.player.model.NextEpisodeButtonModel
import com.pointlessapps.filman.ui.player.model.NextEpisodeButtonModel.AppearanceModel
import com.pointlessapps.filman.ui.player.model.NextEpisodeButtonModel.AppearanceModel.Show
import com.pointlessapps.filman.ui.player.model.NextEpisodeButtonModel.AppearanceModel.ShowInOverlay
import com.pointlessapps.filman.ui.player.model.NextEpisodeButtonModel.AppearanceModel.ShowWithTimer
import com.pointlessapps.filman.ui.player.model.NextEpisodeButtonUIState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import com.pointlessapps.filman.data.telemetry.Diag

/** Dispatcher for player state calculations. Tests replace it to keep their schedulers deterministic. */
object PlayerDispatchers {
    @Volatile
    var compute: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default
}

internal class PlayerNextEpisodeDelegate(
    private val settingsManager: SettingsManager,
    private val videoUrlResolver: VideoUrlResolver,
    private val stateProvider: () -> PlayerState,
    private val launchPrefetch: (onError: (Throwable) -> Unit, suspend CoroutineScope.() -> Unit) -> Job,
    /** Where a service says the end credits start, or null when no service knows. */
    private val creditsStartProvider: () -> Long? = { null },
) {
    @Volatile
    private var nextEpisodeButtonModel: NextEpisodeButtonModel = NextEpisodeButtonModel()

    @Volatile
    private var prefetchedNextEpisodeUrl: String? = null
    private var prefetchJob: Job? = null

    private var cachedRawContent: String? = null
    private var cachedCues: List<com.pointlessapps.filman.player.lektor.model.SubtitleCue> =
        emptyList()
    private var cachedOffsetMs: Int = 0
    private var cachedFpsScale: Double = 1.0
    private var cachedTimeline: com.pointlessapps.filman.player.lektor.model.SubtitleTimeline? =
        null

    private var lastDialogueTimeline: com.pointlessapps.filman.player.lektor.model.SubtitleTimeline? = null
    private var lastDialogueDurationMs = -1L
    private var lastDialogueEnd: Long? = null

    /** [SubtitleTimeline.lastDialogueEndMs] scans cues with regexes, so it is computed once per timeline and duration. */
    @Synchronized
    private fun cachedLastDialogueEndMs(
        timeline: com.pointlessapps.filman.player.lektor.model.SubtitleTimeline?,
        durationMs: Long,
    ): Long? {
        if (timeline == null) return null
        if (timeline !== lastDialogueTimeline || durationMs != lastDialogueDurationMs) {
            lastDialogueEnd = timeline.lastDialogueEndMs(durationMs)
            lastDialogueTimeline = timeline
            lastDialogueDurationMs = durationMs
        }
        return lastDialogueEnd
    }

    /** End of the last spoken line of the current subtitle timeline, for the watch-completion verdict. */
    internal fun lastDialogueEndMs(state: PlayerState): Long? =
        cachedLastDialogueEndMs(getTimeline(state), state.duration)

    // Called from the UI state collector (off the main thread) and from position updates.
    @Synchronized
    internal fun getTimeline(state: PlayerState): com.pointlessapps.filman.player.lektor.model.SubtitleTimeline? {
        // Priority: selected subtitle, then the silently loaded timing-only one (no offset or scale applied).
        val selected = state.rawSubtitleContent
        val raw = selected ?: state.timingSubtitleContent ?: return null
        val offsetMs = if (selected != null) state.subtitleOffsetMs else 0
        val fpsScale = if (selected != null) state.subtitleFpsScale else 1.0
        if (raw == cachedRawContent &&
            offsetMs == cachedOffsetMs &&
            fpsScale == cachedFpsScale
        ) {
            return cachedTimeline
        }
        // The text is parsed only when it changes; offset and scale edits just rewrap the cues.
        if (raw != cachedRawContent) {
            cachedCues = com.pointlessapps.filman.player.lektor.parser.SrtParser.parse(
                raw,
                normalizePolish = false,
            )
            cachedRawContent = raw
        }
        cachedOffsetMs = offsetMs
        cachedFpsScale = fpsScale
        cachedTimeline = com.pointlessapps.filman.player.lektor.model.SubtitleTimeline(
            cues = cachedCues,
            offsetMs = offsetMs,
            fpsScale = fpsScale,
        )
        return cachedTimeline
    }

    fun observeUiState(stateFlow: StateFlow<PlayerState>): Flow<NextEpisodeButtonUIState> {
        val initialModelFlow = combine(
            settingsManager.initialAppearanceTypeFlow,
            settingsManager.initialAppearanceOffsetFlow,
        ) { type, offset ->
            val delayMs = offset * 1000L
            when (type) {
                SHOW -> Show(delayMs)
                SHOW_IN_OVERLAY -> ShowInOverlay(delayMs)
                else -> null
            }
        }

        val secondaryModelFlow = combine(
            settingsManager.secondaryAppearanceTypeFlow,
            settingsManager.secondaryAppearanceOffsetFlow,
            settingsManager.secondaryTimerAmountFlow,
        ) { type, offset, timerAmount ->
            val delayMs = offset * 1000L
            when (type) {
                SHOW -> Show(delayMs)
                SHOW_IN_OVERLAY -> ShowInOverlay(delayMs)
                SHOW_WITH_TIMER -> ShowWithTimer(delayMs, timerAmount * 1000L)
                HIDE -> null
            }
        }

        val baseModelFlow = combine(initialModelFlow, secondaryModelFlow) { initial, secondary ->
            NextEpisodeButtonModel(initial, secondary).also {
                nextEpisodeButtonModel = it
            }
        }

        // Subtitle parsing and the dialogue scan must not run on the main thread.
        return combine(baseModelFlow, stateFlow) { model, currentState ->
            computeUiState(model, currentState)
        }.flowOn(PlayerDispatchers.compute)
    }

    /** The credits start when it can be believed for this stream (see [WatchCompletion.isCreditsStartTrusted]). */
    private fun trustedCreditsStart(creditsStartMs: Long?, duration: Long, lastDialogueEndMs: Long?): Long? =
        creditsStartMs?.takeIf { WatchCompletion.isCreditsStartTrusted(it, duration, lastDialogueEndMs) }

    private fun computeThreshold(
        appearance: AppearanceModel?,
        duration: Long,
        lastDialogueEndMs: Long?,
        isSecondary: Boolean,
        creditsStartMs: Long? = null,
        initialDelayMs: Long = 0L,
    ): Long? {
        if (appearance == null || duration <= 0) return null
        if (creditsStartMs != null) {
            return if (isSecondary) {
                (creditsStartMs + (appearance.delayAfterLastLineMs - initialDelayMs).coerceAtLeast(0L))
                    .coerceAtMost(duration - 2_000L)
                    .minus(CREDITS_SHOW_LEAD_MS)
                    .coerceAtLeast(0L)
            } else {
                creditsStartMs.coerceAtMost(duration - 1_000L)
                    .minus(CREDITS_SHOW_LEAD_MS)
                    .coerceAtLeast(0L)
            }
        }
        return if (lastDialogueEndMs != null) {
            (lastDialogueEndMs + appearance.delayAfterLastLineMs)
                .coerceAtMost(duration - if (isSecondary) 2_000L else 1_000L)
        } else {
            val fallbackRemainingMs = if (isSecondary) 30_000L else 90_000L
            (duration - fallbackRemainingMs).coerceAtLeast(duration / 2)
        }
    }

    private fun computeUiState(
        model: NextEpisodeButtonModel,
        currentState: PlayerState,
    ): NextEpisodeButtonUIState {
        val duration = currentState.duration
        val currentPosition = currentState.currentPositionMs
        val areControlsVisible = currentState.areControlsVisible

        val timeline = getTimeline(currentState)
        val lastDialogueEndMs = cachedLastDialogueEndMs(timeline, duration)
        val creditsStartMs = trustedCreditsStart(creditsStartProvider(), duration, lastDialogueEndMs)
        // With a service credits start the button does not wait for the dialogue to go quiet.
        // Lazy: it parses the current cue, which only matters once a threshold has passed.
        val isSpokenDialogueActive by lazy(LazyThreadSafetyMode.NONE) {
            creditsStartMs == null && timeline?.hasSpokenDialogueAt(currentPosition) == true
        }
        val initialDelayMs = model.initialAppearanceModel?.delayAfterLastLineMs ?: 0L

        fun isPastThreshold(appearance: AppearanceModel?, isSecondary: Boolean): Boolean {
            val effectiveThreshold =
                computeThreshold(appearance, duration, lastDialogueEndMs, isSecondary, creditsStartMs, initialDelayMs)
                    ?: return false
            return currentPosition >= effectiveThreshold
        }

        val isInitialPhase = isPastThreshold(
            model.initialAppearanceModel,
            isSecondary = false,
        ) && !isSpokenDialogueActive
        val isSecondaryPhase =
            isPastThreshold(model.appearanceModel, isSecondary = true) && !isSpokenDialogueActive
        val activeModel = when {
            isSecondaryPhase -> model.appearanceModel
            isInitialPhase -> model.initialAppearanceModel
            else -> null
        }

        var isVisible = false
        var shouldRunTimer = false
        val autoPlayNextEpisode = settingsManager.autoPlayNextFlow.value

        when (activeModel) {
            is Show -> isVisible = true
            is ShowInOverlay -> isVisible = areControlsVisible
            is ShowWithTimer -> {
                isVisible = true
                shouldRunTimer =
                    autoPlayNextEpisode && !areControlsVisible && !currentState.isTimerCancelled
            }

            null -> isVisible = false
        }

        if (isSecondaryPhase && currentState.isSecondaryPhaseDismissed) {
            isVisible = false
            shouldRunTimer = false
        } else if (isInitialPhase && !isSecondaryPhase && currentState.isInitialPhaseDismissed) {
            isVisible = false
            shouldRunTimer = false
        }

        if (isVisible) {
            val nextUrl = currentState.detailedMedia?.baseItem?.nextEpisodeUrl
            if (nextUrl != null) {
                prefetchNextEpisode(nextUrl)
            }
        }

        return NextEpisodeButtonUIState(
            isVisible = isVisible,
            isSecondaryPhase = isSecondaryPhase,
            isTimerRunning = shouldRunTimer,
            timerDurationMs = (activeModel as? ShowWithTimer)?.timerDuration ?: 0L,
        )
    }

    fun checkPrefetchNextEpisode(currentPositionMs: Long, duration: Long) {
        val detailedMedia = stateProvider().detailedMedia ?: return
        if (!detailedMedia.baseItem.isTvShow) return
        val nextEpisodeUrl = detailedMedia.baseItem.nextEpisodeUrl ?: return
        if (prefetchedNextEpisodeUrl == nextEpisodeUrl) return
        if (duration <= 0L || currentPositionMs <= 0L) return

        val timeline = getTimeline(stateProvider())
        val lastDialogueEndMs = cachedLastDialogueEndMs(timeline, duration)

        val creditsStartMs = trustedCreditsStart(creditsStartProvider(), duration, lastDialogueEndMs)
        val initialDelayMs = nextEpisodeButtonModel.initialAppearanceModel?.delayAfterLastLineMs ?: 0L

        val earliestButtonThreshold = listOfNotNull(
            computeThreshold(
                nextEpisodeButtonModel.initialAppearanceModel,
                duration,
                lastDialogueEndMs,
                isSecondary = false,
                creditsStartMs = creditsStartMs,
                initialDelayMs = initialDelayMs,
            ),
            computeThreshold(
                nextEpisodeButtonModel.appearanceModel,
                duration,
                lastDialogueEndMs,
                isSecondary = true,
                creditsStartMs = creditsStartMs,
                initialDelayMs = initialDelayMs,
            ),
        ).minOrNull()

        val standardThreshold = if (duration > PlayerViewModel.PREFETCH_LEAD_TIME_MS * 2) {
            duration - PlayerViewModel.PREFETCH_LEAD_TIME_MS
        } else {
            duration / 2
        }

        val prefetchThreshold = if (earliestButtonThreshold != null) {
            val beforeButton =
                earliestButtonThreshold - PlayerViewModel.MIN_PREFETCH_BEFORE_BUTTON_MS
            minOf(standardThreshold, beforeButton).coerceAtLeast(duration / 2)
        } else {
            standardThreshold
        }

        if (currentPositionMs >= prefetchThreshold) {
            prefetchNextEpisode(nextEpisodeUrl)
        }
    }

    private fun prefetchNextEpisode(nextEpisodeUrl: String) {
        if (prefetchedNextEpisodeUrl == nextEpisodeUrl) return
        prefetchedNextEpisodeUrl = nextEpisodeUrl

        prefetchJob?.cancel()
        prefetchJob = launchPrefetch(
            { t ->
                runCatching {
                    Diag.w(
                        "PlayerViewModel",
                        "Failed to prefetch next episode sources: $nextEpisodeUrl",
                        t,
                    )
                }
            },
        ) {
            runCatching {
                Log.d(
                    "PlayerViewModel",
                    "Prefetching next episode sources for $nextEpisodeUrl",
                )
            }
            videoUrlResolver.prefetch(nextEpisodeUrl)
        }
    }

    fun resetForNewMedia() {
        prefetchJob?.cancel()
        prefetchedNextEpisodeUrl = null
    }

    fun clear() {
        prefetchJob?.cancel()
    }

    companion object {
        const val CREDITS_TRUST_MARGIN_MS = WatchCompletion.CREDITS_TRUST_MARGIN_MS

        /** The next-episode button appears this long before the credits start reported by a service. */
        const val CREDITS_SHOW_LEAD_MS = 5_000L
    }
}
