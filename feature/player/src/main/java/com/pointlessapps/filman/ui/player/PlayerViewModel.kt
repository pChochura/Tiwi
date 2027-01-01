package com.pointlessapps.filman.ui.player

import androidx.lifecycle.viewModelScope
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.OpenSubtitlesClient
import com.pointlessapps.filman.data.api.SubtitleRepository
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.YoutubeSearchService
import com.pointlessapps.filman.data.api.VideoHasher
import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.api.WyzieSubsClient
import com.pointlessapps.filman.data.intro.IntroMemoryManager
import com.pointlessapps.filman.data.intro.IntroSegmentAggregator
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.SettingsManager
import com.pointlessapps.filman.data.local.TvShowSettingsManager
import com.pointlessapps.filman.player.lektor.controller.LektorControllerDelegate
import com.pointlessapps.filman.player.lektor.engine.LektorModelManager
import com.pointlessapps.filman.player.lektor.engine.LektorVoiceTester
import com.pointlessapps.filman.player.lektor.engine.SystemVoiceCatalog
import com.pointlessapps.filman.ui.base.BaseViewModel
import com.pointlessapps.filman.ui.core.TextValue
import kotlinx.coroutines.launch
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.TelemetryLevel

class PlayerViewModel(
    private val repository: TiwiRepository,
    private val videoUrlResolver: VideoUrlResolver,
    private val settingsManager: SettingsManager,
    private val tvShowSettingsManager: TvShowSettingsManager,
    progressManager: ProgressManager,
    val lektorModelManager: LektorModelManager = LektorModelManager(),
    val systemVoiceCatalog: SystemVoiceCatalog? = null,
    val voiceTester: LektorVoiceTester? = null,
    private val youtubeSearchService: YoutubeSearchService = YoutubeSearchService(),
    /** The app-wide instance, so downloaded reference subtitles stay cached between episodes. */
    private val subtitleRepository: SubtitleRepository = SubtitleRepository(),
    introAggregator: IntroSegmentAggregator = IntroSegmentAggregator(),
    introMemoryManager: IntroMemoryManager = IntroMemoryManager(),
) : BaseViewModel<PlayerState, PlayerEvent, PlayerEffect>(
    initialState = PlayerState(
        isLektorEnabled = settingsManager.isLektorEnabled.value,
        volumeNormalizationEnabled = settingsManager.volumeNormalizationEnabled.value,
        lektorHideSubtitles = settingsManager.lektorHideSubtitles.value,
        lektorVoiceId = settingsManager.lektorVoiceId.value,
        lektorDuckingVolume = settingsManager.lektorDuckingVolume.value,
        lektorTimingOffsetMs = settingsManager.lektorTimingOffsetMs.value,
        lektorEdgeRate = settingsManager.lektorEdgeRate.value,
        lektorEdgePitch = settingsManager.lektorEdgePitch.value,
        lektorEdgeVolume = settingsManager.lektorEdgeVolume.value,
        lektorEdgeCalmMode = settingsManager.lektorEdgeCalmMode.value,
        downloadedLektorVoices = lektorModelManager.getDownloadedVoices(),
    ),
    progressManager = progressManager,
) {
    var openSubtitlesClient: OpenSubtitlesClient
        get() = subtitleRepository.openSubtitlesClient
        set(value) {
            subtitleRepository.openSubtitlesClient = value
        }

    var wyzieSubsClient: WyzieSubsClient
        get() = subtitleRepository.wyzieSubsClient
        set(value) {
            subtitleRepository.wyzieSubsClient = value
        }

    var openSubtitlesHasher: VideoHasher
        get() = subtitleRepository.openSubtitlesHasher
        set(value) {
            subtitleRepository.openSubtitlesHasher = value
        }

    private val lektorController = LektorControllerDelegate(
        scope = viewModelScope,
        settingsManager = settingsManager,
        lektorModelManager = lektorModelManager,
        systemVoiceCatalog = systemVoiceCatalog,
        voiceTester = voiceTester,
        onDownloadError = { errorState ->
            Telemetry.instance.event(
                "lektor_download_failed",
                TelemetryLevel.WARNING,
                extras = mapOf("messageRes" to errorState.messageRes.toString()),
            )
            val raw = errorState.rawMessage
            val toast = when {
                errorState.messageRes != 0 -> TextValue.StringResource(
                    errorState.messageRes,
                    errorState.formatArgs,
                )

                !raw.isNullOrBlank() -> TextValue.DynamicString(raw)
                else -> TextValue.StringResource(R.string.error_unknown)
            }
            sendEffect(PlayerEffect.ShowToast(toast))
        },
    )

    private val nextEpisodeDelegate: PlayerNextEpisodeDelegate = PlayerNextEpisodeDelegate(
        settingsManager = settingsManager,
        videoUrlResolver = videoUrlResolver,
        stateProvider = { state.value },
        launchPrefetch = { onError, block -> launchHandled(onError = onError, block = block) },
        creditsStartProvider = { introDelegate.creditsStartMs },
    )

    private val introDelegate: PlayerIntroDelegate = PlayerIntroDelegate(
        aggregator = introAggregator,
        memoryManager = introMemoryManager,
        timelineProvider = nextEpisodeDelegate::getTimeline,
        stateProvider = { state.value },
        updateState = ::updateState,
    )

    private val playbackAnalytics = PlaybackAnalytics()
    private val sourceDelegate: PlayerSourceDelegate
    private val watchModeDelegate: PlayerWatchModeDelegate
    private var lastLoadEvent: PlayerEvent.LoadDetails? = null

    private val subtitleDelegate = PlayerSubtitleDelegate(
        subtitleRepository = subtitleRepository,
        stateProvider = { state.value },
        updateState = ::updateState,
        sendEffect = ::sendEffect,
        updateTvShowSettings = { transform -> sourceDelegate.updateTvShowSettings(transform) },
        refreshOverlayMenu = { initialMenuId -> refreshOverlayMenu(initialMenuId) },
        needsTimingSubtitle = { state.value.introSkipUIState.needsTimingSubtitle },
        launchWork = { context, onError, block ->
            launchHandled(context = context, onError = onError, block = block)
        },
    )

    init {
        sourceDelegate = PlayerSourceDelegate(
            repository = repository,
            videoUrlResolver = videoUrlResolver,
            settingsManager = settingsManager,
            tvShowSettingsManager = tvShowSettingsManager,
            progressManager = progressManager,
            lektorModelManager = lektorModelManager,
            youtubeSearchService = youtubeSearchService,
            subtitleDelegate = subtitleDelegate,
            nextEpisodeDelegate = nextEpisodeDelegate,
            creditsStartProvider = { introDelegate.creditsStartMs },
            stateProvider = { state.value },
            updateState = ::updateState,
            refreshOverlayMenu = { refreshOverlayMenu() },
            handleError = ::handleError,
            playbackAnalytics = playbackAnalytics,
            launchWork = { context, onError, block ->
                launchHandled(context = context, onError = onError, block = block)
            },
        )
        sourceDelegate.setLektorSessionEnabled = { enabled ->
            lektorController.setEnabled(enabled, persist = false)
            updateState { it.copy(isLektorEnabled = enabled) }
        }
        watchModeDelegate = PlayerWatchModeDelegate(
            stateProvider = { state.value },
            updateState = ::updateState,
            sendEffect = ::sendEffect,
            sourceDelegate = sourceDelegate,
            launchWork = { context, onError, block ->
                launchHandled(context = context, onError = onError, block = block)
            },
        )

        launchHandled {
            settingsManager.volumeNormalizationEnabled.collect { enabled ->
                updateState { it.copy(volumeNormalizationEnabled = enabled) }
                if (state.value.shared.overlayMenuData != null) refreshOverlayMenu()
            }
        }

        launchHandled {
            settingsManager.subtitleStylePreferencesFlow.collect { preferences ->
                updateState { it.copy(subtitleStylePreferences = preferences) }
                if (state.value.shared.overlayMenuData != null) {
                    refreshOverlayMenu()
                }
            }
        }

        launchHandled {
            lektorController.state.collect { lektor ->
                updateState {
                    it.copy(
                        lektorHideSubtitles = lektor.hideSubtitles,
                        lektorVoiceId = lektor.voiceId,
                        systemVoices = lektor.systemVoices,
                        lektorDuckingVolume = lektor.duckingVolume,
                        lektorTimingOffsetMs = lektor.timingOffsetMs,
                        lektorEdgeRate = lektor.edgeRate,
                        lektorEdgePitch = lektor.edgePitch,
                        lektorEdgeVolume = lektor.edgeVolume,
                        lektorEdgeCalmMode = lektor.edgeCalmMode,
                        downloadedLektorVoices = lektor.downloadedVoices,
                        lektorModelDownloadProgress = lektor.modelDownloadProgress,
                        isLektorModelExtracting = lektor.isModelExtracting,
                    )
                }
                if (state.value.shared.overlayMenuData != null) {
                    refreshOverlayMenu()
                }
            }
        }

        viewModelScope.launch {
            nextEpisodeDelegate.observeUiState(state).collect { uiState ->
                updateState { it.copy(nextEpisodeButtonUIState = uiState) }
            }
        }

        viewModelScope.launch {
            introDelegate.observeUiState(state).collect { uiState ->
                val hadTimingNeed = state.value.introSkipUIState.needsTimingSubtitle
                updateState { it.copy(introSkipUIState = uiState) }
                // A remembered intro snaps to a gap between spoken lines, which needs a subtitle.
                if (uiState.needsTimingSubtitle && !hadTimingNeed) subtitleDelegate.refreshTimingSubtitle()
            }
        }
    }

    override fun getAuthErrorEffect(): PlayerEffect = PlayerEffect.NavigateToAuth

    override fun handleEvent(event: PlayerEvent) {
        when (event) {
            is PlayerEvent.LoadDetails -> {
                lastLoadEvent = event
                sourceDelegate.loadDetails(
                url = event.url,
                title = event.title,
                description = event.description,
                isTrailer = event.isTrailer,
                year = event.year,
                titleEn = event.titleEn,
                )
            }

            is PlayerEvent.ConnectionLost -> {
                Telemetry.instance.breadcrumb("playback", "connection_lost")
                updateState {
                    it.copy(
                        isPlaying = false,
                        isConnectionLost = true,
                        shared = it.shared.copy(
                            isLoading = false,
                            errorMessage = TextValue.StringResource(R.string.player_no_connection),
                        ),
                    )
                }
            }

            is PlayerEvent.RetryAfterConnectionLoss -> {
                val load = lastLoadEvent
                if (state.value.isConnectionLost && load != null) handleEvent(load)
            }

            is PlayerEvent.IsPlayingChanged -> {
                if (state.value.isSwitchingWatchMode) {
                    // Playback is held until the switch is ready. The player echoes our own pause back as `false`,
                    // so only an explicit play request is remembered and applied once the switch finishes.
                    if (event.isPlaying) watchModeDelegate.deferPlayback(true)
                } else {
                    updateState { it.copy(isPlaying = event.isPlaying) }
                    playbackAnalytics.onPlaying(state.value)
                }
            }
            is PlayerEvent.LektorReadyChanged -> updateState { it.copy(isLektorReady = event.isReady) }
            is PlayerEvent.IsBufferingChanged -> updateState { it.copy(isBuffering = event.isBuffering) }
            is PlayerEvent.DurationProvided -> {
                if (sourceDelegate.validateDuration(event.duration)) {
                    updateState { it.copy(duration = event.duration) }
                    nextEpisodeDelegate.checkPrefetchNextEpisode(
                        state.value.currentPositionMs,
                        event.duration,
                    )
                }
            }

            is PlayerEvent.ControlsVisibilityChanged -> {
                updateState {
                    val shouldCancelTimer =
                        it.nextEpisodeButtonUIState.isSecondaryPhase && event.isVisible
                    it.copy(
                        areControlsVisible = event.isVisible,
                        isTimerCancelled = shouldCancelTimer || it.isTimerCancelled,
                    )
                }
            }

            is PlayerEvent.CurrentPositionChanged -> {
                updateState { it.copy(currentPositionMs = event.positionMs) }
                nextEpisodeDelegate.checkPrefetchNextEpisode(event.positionMs, state.value.duration)
                playbackAnalytics.onPlaying(state.value)
                playbackAnalytics.onPosition(state.value)
            }

            is PlayerEvent.NextEpisodePromptDismissed -> handleNextEpisodePromptDismissed()
            is PlayerEvent.SkipIntroRequested -> introDelegate.onSkip()
            is PlayerEvent.IntroPromptDismissed -> introDelegate.onDismiss()
            is PlayerEvent.SeekCommitted -> {
                // A seek while the source is still loading replaces the saved resume position, so a source
                // fallback or rebuild during the load restarts from where the user pointed, not from the save.
                if (state.value.isBuffering || state.value.duration <= 0) {
                    updateState { it.copy(startPositionMs = event.toMs, currentPositionMs = event.toMs) }
                }
                introDelegate.onSeekCommitted(event.fromMs, event.toMs)
            }
            is PlayerEvent.DismissMovieCredits -> updateState { it.copy(isMovieCreditsDismissed = true) }
            is PlayerEvent.CancelNextEpisodeTimer -> updateState { it.copy(isTimerCancelled = true) }
            is PlayerEvent.NextEpisodeRequested -> {
                playbackAnalytics.onNextEpisode(state.value)
                sourceDelegate.loadNextEpisode()
            }
            is PlayerEvent.SaveProgress -> sourceDelegate.saveProgress(event.url, event.positionMs)
            is PlayerEvent.OpenSettingsMenu -> openSettingsMenu(
                event.currentPositionMs,
                event.initialMenuId,
            )

            is PlayerEvent.ChangeVideoSource -> {
                playbackAnalytics.onSourceSwitched(state.value, reason = "user")
                sourceDelegate.changeVideoSource(event.source)
            }
            is PlayerEvent.AudioTracksChanged -> {
                subtitleDelegate.onAudioTracksChanged(event.audioTracks)
                sourceDelegate.onAudioTracksResolved()
            }
            is PlayerEvent.SelectAudioTrack -> {
                subtitleDelegate.selectAudioTrack(event.trackId)
                refreshOverlayMenu()
            }

            is PlayerEvent.ChangePlaybackSpeed -> {
                updateState { it.copy(playbackSpeed = event.speed) }
                sourceDelegate.updateTvShowSettings { it.copy(playbackSpeed = event.speed) }
                refreshOverlayMenu()
            }

            is PlayerEvent.SetVolumeNormalization -> {
                settingsManager.setVolumeNormalizationEnabled(event.enabled)
                updateState { it.copy(volumeNormalizationEnabled = event.enabled) }
                refreshOverlayMenu()
            }

            is PlayerEvent.UpdateSubtitleStyle -> settingsManager.setSubtitleStylePreferences(event.preferences)
            is PlayerEvent.ChangeAspectRatio -> {
                updateState { it.copy(aspectRatioMode = event.mode) }
                sourceDelegate.updateTvShowSettings { it.copy(aspectRatioMode = event.mode) }
                refreshOverlayMenu()
            }

            is PlayerEvent.SelectSubtitle -> {
                playbackAnalytics.onSubtitleSelected(state.value, selected = event.subtitleUrl != null)
                subtitleDelegate.selectSubtitle(event.subtitleUrl)
                refreshOverlayMenu()
            }

            is PlayerEvent.SelectWatchMode -> {
                watchModeDelegate.select(event.mode)
                refreshOverlayMenu()
            }

            is PlayerEvent.SetSubtitleOffset -> {
                subtitleDelegate.setSubtitleOffset(event.offsetMs)
                refreshOverlayMenu()
            }

            is PlayerEvent.AdjustSubtitleOffset -> {
                subtitleDelegate.adjustSubtitleOffset(event.deltaMs)
                refreshOverlayMenu()
            }

            is PlayerEvent.SetSubtitleFpsScale -> {
                subtitleDelegate.setSubtitleFpsScale(event.fpsScale)
                refreshOverlayMenu()
            }

            is PlayerEvent.AutoAlignCurrentSubtitles -> subtitleDelegate.retryAlignment()
            is PlayerEvent.SpeechTimingFound -> subtitleDelegate.onSpeechTimingFound(event.subtitleUrl, event.timing)
            is PlayerEvent.AutoAlignSubtitles -> subtitleDelegate.autoAlignSubtitles(event.targetSubtitleUrl)
            is PlayerEvent.SearchSubtitles -> subtitleDelegate.searchSubtitles(event.language)
            is PlayerEvent.DownloadSubtitle -> subtitleDelegate.downloadSubtitle(event.candidate)
            is PlayerEvent.SearchOpenSubtitles -> subtitleDelegate.searchSubtitles(event.language)
            is PlayerEvent.DownloadOpenSubtitle -> subtitleDelegate.downloadOpenSubtitle(event.candidate)
            is PlayerEvent.SearchWyzieSubtitles -> subtitleDelegate.searchSubtitles(event.language)
            is PlayerEvent.PlayerError -> sourceDelegate.handlePlayerError()
            is PlayerEvent.LocalPlayerError -> sourceDelegate.handlePlayerError(reportable = false)
            is PlayerEvent.ReportBrokenSource -> {
                sourceDelegate.reportBroken(event.source, automatic = false)
                sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_report_sent)))
            }
            is PlayerEvent.SourceLoadTimeout -> sourceDelegate.switchSilently(sameGroupOnly = false)
            is PlayerEvent.SourceUnhealthy -> sourceDelegate.switchSilently(sameGroupOnly = true)
            else -> handleLektorEvent(event)
        }
    }

    private fun handleLektorEvent(event: PlayerEvent) {
        when (event) {
            is PlayerEvent.ToggleLektor -> {
                playbackAnalytics.onLektorToggled(state.value, event.enabled)
                lektorController.setEnabled(event.enabled)
                updateState { it.copy(isLektorEnabled = event.enabled) }
                if (event.enabled) subtitleDelegate.onLektorEnabled()
                if (event.enabled) watchModeDelegate.holdForLektor()
                refreshOverlayMenu()
            }

            is PlayerEvent.SelectLektorVoice -> {
                lektorController.selectVoice(event.voiceId)
                updateState { it.copy(lektorVoiceId = event.voiceId) }
                refreshOverlayMenu()
            }

            is PlayerEvent.SetLektorHideSubtitles -> {
                lektorController.setHideSubtitles(event.hide)
                updateState { it.copy(lektorHideSubtitles = event.hide) }
                refreshOverlayMenu()
            }

            is PlayerEvent.PreviewSystemVoice -> lektorController.previewSystemVoice(event.name)
            PlayerEvent.RefreshSystemVoices -> lektorController.refreshSystemVoices()
            PlayerEvent.TestVoice -> lektorController.testVoice()

            is PlayerEvent.DownloadLektorModel -> {
                lektorController.downloadModel(event.voiceId)
                updateState { it.copy(downloadedLektorVoices = lektorModelManager.getDownloadedVoices()) }
                refreshOverlayMenu()
            }

            is PlayerEvent.DeleteLektorModel -> {
                lektorController.deleteModel(event.voiceId)
                updateState { it.copy(downloadedLektorVoices = lektorModelManager.getDownloadedVoices()) }
                refreshOverlayMenu()
            }

            is PlayerEvent.ChangeLektorDuckingVolume -> {
                lektorController.setDuckingVolume(event.volume)
                updateState { it.copy(lektorDuckingVolume = event.volume) }
                refreshOverlayMenu()
            }

            is PlayerEvent.ChangeLektorTimingOffset -> {
                lektorController.setTimingOffsetMs(event.offsetMs)
                updateState { it.copy(lektorTimingOffsetMs = event.offsetMs) }
                refreshOverlayMenu()
            }

            is PlayerEvent.SetLektorEdgeRate -> {
                lektorController.setEdgeRate(event.rate)
                updateState { it.copy(lektorEdgeRate = event.rate) }
                refreshOverlayMenu()
            }

            is PlayerEvent.SetLektorEdgePitch -> {
                lektorController.setEdgePitch(event.pitch)
                updateState { it.copy(lektorEdgePitch = event.pitch) }
                refreshOverlayMenu()
            }

            is PlayerEvent.SetLektorEdgeVolume -> {
                lektorController.setEdgeVolume(event.volume)
                updateState { it.copy(lektorEdgeVolume = event.volume) }
                refreshOverlayMenu()
            }

            is PlayerEvent.SetLektorEdgeCalmMode -> {
                lektorController.setEdgeCalmMode(event.enabled)
                updateState { it.copy(lektorEdgeCalmMode = event.enabled) }
                refreshOverlayMenu()
            }

            else -> Unit
        }
    }

    private fun openSettingsMenu(
        currentPositionMs: Long,
        initialMenuId: String? = null,
    ) {
        updateState {
            it.copy(
                startPositionMs = currentPositionMs,
                downloadedLektorVoices = lektorModelManager.getDownloadedVoices(),
            )
        }
        val menuData = PlayerMenuBuilder.buildOverlayMenuData(
            state = state.value,
            videoUrlResolver = videoUrlResolver,
            initialMenuId = initialMenuId,
            onEvent = ::onEvent,
        )
        updateSharedState { it.copy(overlayMenuData = menuData) }
    }

    private fun refreshOverlayMenu(
        initialMenuId: String? = null,
    ) {
        val currentMenu = state.value.shared.overlayMenuData ?: return
        val targetMenuId = initialMenuId ?: currentMenu.initialMenuId
        val menuData = PlayerMenuBuilder.buildOverlayMenuData(
            state = state.value,
            videoUrlResolver = videoUrlResolver,
            initialMenuId = targetMenuId,
            onEvent = ::onEvent,
        )
        updateSharedState { it.copy(overlayMenuData = menuData) }
    }

    private fun handleNextEpisodePromptDismissed() {
        val isSecondary = state.value.nextEpisodeButtonUIState.isSecondaryPhase
        if (isSecondary) {
            updateState { it.copy(isSecondaryPhaseDismissed = true) }
        } else {
            updateState { it.copy(isInitialPhaseDismissed = true) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        nextEpisodeDelegate.clear()
        voiceTester?.stop()
    }

    companion object {
        const val PREFETCH_LEAD_TIME_MS = 3 * 60 * 1000L // 3 minutes before end of episode
        const val MIN_PREFETCH_BEFORE_BUTTON_MS =
            60 * 1000L // At least 1 minute before next episode button appears
    }
}
