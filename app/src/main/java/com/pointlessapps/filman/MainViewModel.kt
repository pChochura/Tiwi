package com.pointlessapps.filman

import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import com.pointlessapps.filman.data.local.DiagnosticsPreferences
import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.Telemetry
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.StreamApiLinkSource
import com.pointlessapps.filman.data.device.RemoteDeviceManager
import com.pointlessapps.filman.data.device.RemotePlayCommand
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.LocalDataCleaner
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.SearchHistoryManager
import com.pointlessapps.filman.data.local.SessionManager
import com.pointlessapps.filman.data.local.SettingsConstants
import com.pointlessapps.filman.data.local.SettingsConstants.Quality.AUTO
import com.pointlessapps.filman.data.local.SettingsManager
import com.pointlessapps.filman.data.model.ContentCategory
import com.pointlessapps.filman.data.model.ContentRule
import com.pointlessapps.filman.data.model.ContentRulesPreferences
import com.pointlessapps.filman.data.model.DetailsRequest
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.sync.SyncManager
import com.pointlessapps.filman.player.lektor.controller.LektorControllerDelegate
import com.pointlessapps.filman.player.lektor.engine.LektorModelManager
import com.pointlessapps.filman.player.lektor.engine.LektorVoiceTester
import com.pointlessapps.filman.player.lektor.engine.SystemVoiceCatalog
import com.pointlessapps.filman.player.lektor.engine.SystemVoiceList
import com.pointlessapps.filman.ui.core.AppToaster
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class MainViewModel(
    private val sessionManager: SessionManager,
    private val settingsManager: SettingsManager,
    private val progressManager: ProgressManager,
    private val searchHistoryManager: SearchHistoryManager,
    private val streamApiLinkSource: StreamApiLinkSource,
    private val syncManager: SyncManager? = null,
    val remoteDeviceManager: RemoteDeviceManager? = null,
    val lektorModelManager: LektorModelManager = LektorModelManager(),
    val systemVoiceCatalog: SystemVoiceCatalog? = null,
    val voiceTester: LektorVoiceTester? = null,
    private val appUpdateHelper: AppUpdateHelper? = null,
    private val dislikedManager: DislikedManager? = null,
    private val diagnosticsPreferences: DiagnosticsPreferences? = null,
    private val localDataCleaner: LocalDataCleaner? = null,
) : ViewModel() {
    val backStack = mutableStateListOf<Route>()

    val isUpdateAvailable: StateFlow<Boolean> =
        appUpdateHelper?.isUpdateAvailable ?: MutableStateFlow(false)
    val shouldShowUpdatePopup: StateFlow<Boolean> =
        appUpdateHelper?.shouldShowPopup ?: MutableStateFlow(false)

    /** Titles hidden with "Don't recommend", listed in settings so they can be restored. */
    val hiddenTitles: StateFlow<List<MovieItem>> =
        dislikedManager?.let { manager ->
            manager.state.map { it.items }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = manager.getDisliked(),
            )
        } ?: MutableStateFlow(emptyList())

    fun onRecommendAgain(url: String) {
        dislikedManager?.removeDisliked(url)
        AppToaster.show(R.string.toast_recommend_again)
    }

    private val _showSettingsOverlay = MutableStateFlow(false)
    val showSettingsOverlay = _showSettingsOverlay.asStateFlow()

    private val lektorController = LektorControllerDelegate(
        scope = viewModelScope,
        settingsManager = settingsManager,
        lektorModelManager = lektorModelManager,
        systemVoiceCatalog = systemVoiceCatalog,
        voiceTester = voiceTester,
    )

    val isLektorEnabled = eagerState(settingsManager.isLektorEnabled, false)
    val lektorVoiceId = eagerState(settingsManager.lektorVoiceId, "edge_marek")
    val lektorDuckingVolume = eagerState(
        settingsManager.lektorDuckingVolume,
        com.pointlessapps.filman.data.model.LektorDucking.DEFAULT_VOLUME,
    )
    val lektorTimingOffsetMs = settingsManager.lektorTimingOffsetMs
    val lektorHideSubtitles = settingsManager.lektorHideSubtitles
    val lektorEdgeRate = settingsManager.lektorEdgeRate
    val lektorEdgePitch = settingsManager.lektorEdgePitch
    val lektorEdgeVolume = settingsManager.lektorEdgeVolume
    val lektorEdgeCalmMode = settingsManager.lektorEdgeCalmMode
    val contentRules = eagerState(settingsManager.contentRulesFlow, ContentRulesPreferences())

    fun setContentRule(category: ContentCategory, rule: ContentRule) {
        settingsManager.setContentRule(category, rule)
    }

    val downloadedLektorVoices: StateFlow<Set<String>> =
        eagerState(
            lektorController.state.map { it.downloadedVoices },
            lektorModelManager.getDownloadedVoices(),
        )
    val lektorModelDownloadProgress: StateFlow<Float?> =
        eagerState(lektorController.state.map { it.modelDownloadProgress }, null)
    val isLektorModelExtracting: StateFlow<Boolean> =
        eagerState(lektorController.state.map { it.isModelExtracting }, false)
    val systemVoices: StateFlow<SystemVoiceList> =
        systemVoiceCatalog?.voices ?: MutableStateFlow(
            SystemVoiceList(
                loading = false,
                failed = true,
            ),
        )

    val preferredQuality = eagerState(settingsManager.preferredQualityFlow, AUTO)
    val autoPlayNextEpisode = eagerState(settingsManager.autoPlayNextFlow, true)
    val initialAppearanceType = eagerState(
        settingsManager.initialAppearanceTypeFlow,
        SettingsConstants.NextEpisodeAppearance.SHOW_IN_OVERLAY,
    )
    val initialAppearanceOffset = eagerState(settingsManager.initialAppearanceOffsetFlow, 2L)
    val secondaryAppearanceType = eagerState(
        settingsManager.secondaryAppearanceTypeFlow,
        SettingsConstants.NextEpisodeAppearance.SHOW_WITH_TIMER,
    )
    val secondaryAppearanceOffset = eagerState(settingsManager.secondaryAppearanceOffsetFlow, 15L)
    val secondaryTimerAmount = eagerState(settingsManager.secondaryTimerAmountFlow, 10L)

    val isVolumeNormalizationEnabled = eagerState(settingsManager.volumeNormalizationEnabled, true)
    val isScreensaverEnabled = eagerState(settingsManager.isScreensaverEnabled, true)
    val screensaverInactivityTime = eagerState(settingsManager.screensaverInactivityTime, 120_000L)
    val screensaverSlideDuration = eagerState(settingsManager.screensaverSlideDuration, 10_000L)
    val isScreensaverTrailersEnabled =
        eagerState(settingsManager.isScreensaverTrailersEnabled, true)
    val isDetailsTrailerAutoplayEnabled =
        eagerState(settingsManager.isDetailsTrailerAutoplayEnabled, true)
    val isDiagnosticsEnabled: StateFlow<Boolean> =
        diagnosticsPreferences?.enabled ?: MutableStateFlow(true)
    val appLanguage = settingsManager.appLanguageFlow

    val isLoggedIn = eagerState(
        sessionManager.authTokenFlow.map { !it.isNullOrEmpty() },
        sessionManager.isLoggedIn(),
    )
    val loggedInUsername = sessionManager.usernameFlow
    val onboardingPending: StateFlow<Boolean> = sessionManager.onboardingPendingFlow

    private val _remotePlayEvent = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val remotePlayEvent: SharedFlow<String> = _remotePlayEvent.asSharedFlow()

    init {
        viewModelScope.launch {
            var previous = emptyList<String>()
            snapshotFlow { backStack.map(NavigationTelemetry::routeName) }.collect { current ->
                NavigationTelemetry.describe(previous, current)?.let { action ->
                    Telemetry.instance.breadcrumb(
                        "navigation",
                        action,
                        mapOf("screen" to current.lastOrNull(), "depth" to current.size.toString()),
                    )
                }
                Telemetry.instance.setContext("screen", current.lastOrNull())
                // A screen view only when the top route changes (a pop back to it counts again).
                current.lastOrNull()?.takeIf { it != previous.lastOrNull() }?.let(Analytics.instance::screen)
                previous = current
            }
        }
        viewModelScope.launch {
            // Categories open as a Theme route; the TMDB keyword id is public, the label is not sent.
            snapshotFlow { backStack.lastOrNull() as? Route.Theme }.collect { theme ->
                theme ?: return@collect
                Analytics.instance.track(
                    AnalyticsEvent.CATEGORY_OPENED,
                    mapOf("keyword_id" to theme.keywordId, "media_type" to if (theme.isTvShow) "tv" else "movie"),
                )
            }
        }
        remoteDeviceManager?.let { rdm ->
            viewModelScope.launch {
                rdm.remoteCommands.collect { cmd ->
                    handleRemotePlayCommand(cmd)
                }
            }
        }
    }

    fun handleRemotePlayCommand(cmd: RemotePlayCommand) {
        val playUrl = cmd.episodeUrl?.ifBlank { null } ?: cmd.url
        val parsed = MediaRef.parse(playUrl)
        val parentUrl = if (parsed?.isEpisode == true) parsed.parentRef.canonicalKey else null
        val mediaTitle = cmd.title ?: ""

        if (cmd.progressMs > 0) {
            viewModelScope.launch {
                val existing = progressManager.getProgressForUrl(playUrl)
                val item = if (existing is ProgressItem.InProgress) {
                    existing.copy(progressMs = cmd.progressMs)
                } else {
                    ProgressItem.InProgress(
                        url = playUrl,
                        parentUrl = parentUrl,
                        progressPercentage = existing?.progressPercentage ?: 0.01f,
                        progressMs = cmd.progressMs,
                        titlePl = mediaTitle.ifBlank { existing?.titlePl ?: "" },
                    )
                }
                progressManager.saveProgress(item)
            }
        }
        _showSettingsOverlay.update { false }
        backStack.removeAll { it != Route.Home }
        while (backStack.size > 1) {
            backStack.removeLastOrNull()
        }
        if (backStack.isEmpty()) {
            backStack.add(Route.Home)
        }
        if (parentUrl != null) {
            backStack.add(
                Route.Details(
                    request = DetailsRequest.Url(parentUrl),
                    autoPlay = false,
                ),
            )
        }
        backStack.add(
            Route.Player(
                url = playUrl,
                title = mediaTitle,
                isTrailer = false,
            ),
        )
        if (mediaTitle.isNotBlank()) {
            _remotePlayEvent.tryEmit(mediaTitle)
        }
    }

    private fun <T> eagerState(flow: Flow<T>, initialValue: T): StateFlow<T> =
        flow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = initialValue,
        )

    fun onToggleLektor(enabled: Boolean) = lektorController.setEnabled(enabled)
    fun onSelectLektorVoice(voiceId: String) = lektorController.selectVoice(voiceId)
    fun previewSystemVoice(name: String?) = lektorController.previewSystemVoice(name)
    fun refreshSystemVoices() = lektorController.refreshSystemVoices()
    fun onChangeLektorDuckingVolume(volume: Float) = lektorController.setDuckingVolume(volume)
    fun onChangeLektorTimingOffset(offsetMs: Int) = lektorController.setTimingOffsetMs(offsetMs)
    fun onSetLektorHideSubtitles(hide: Boolean) = lektorController.setHideSubtitles(hide)
    fun onChangeLektorEdgeRate(rate: String) = lektorController.setEdgeRate(rate)
    fun onChangeLektorEdgePitch(pitch: String) = lektorController.setEdgePitch(pitch)
    fun onChangeLektorEdgeVolume(volume: String) = lektorController.setEdgeVolume(volume)
    fun onChangeLektorEdgeCalmMode(enabled: Boolean) = lektorController.setEdgeCalmMode(enabled)
    fun downloadLektorModel(voiceId: String) = lektorController.downloadModel(voiceId)
    fun deleteLektorModel(voiceId: String) = lektorController.deleteModel(voiceId)
    fun testVoice() = lektorController.testVoice()

    fun onSyncNowClicked() {
        syncManager?.triggerSync()
    }

    fun onResume() {
        syncManager?.triggerSync()
    }

    fun checkForAppUpdate() {
        val helper = appUpdateHelper ?: return
        viewModelScope.launch {
            helper.checkForUpdate()
        }
    }

    fun dismissUpdatePopup() {
        appUpdateHelper?.dismissPopupForSession()
    }

    fun triggerAppUpdate(context: Context) {
        appUpdateHelper?.triggerUpdate(context)
    }

    fun initBackStack(startDestination: Route) {
        if (backStack.isEmpty()) {
            backStack.add(startDestination)
        }
    }

    fun handleNavigateTo(route: Route?) = backStack.navigateToRoute(route)

    fun navigateToTab(route: Route) = backStack.navigateToTabRoute(route)

    fun handleIntent(intent: Intent?) {
        val deepLink = parseDeepLinkIntent(intent) ?: return
        if (deepLink.shouldResetToHome) {
            _showSettingsOverlay.update { false }
            backStack.removeAll { it != Route.Home }
            while (backStack.size > 1) {
                backStack.removeLastOrNull()
            }
            if (backStack.isEmpty()) {
                backStack.add(Route.Home)
            }
        }
        backStack.add(deepLink.route)
    }

    fun setShowSettingsOverlay(show: Boolean) {
        if (show) refreshSystemVoices()
        _showSettingsOverlay.update { show }
    }

    fun onLogoutClicked() {
        Analytics.instance.track(AnalyticsEvent.LOGOUT)
        viewModelScope.launch {
            // Session first so a running sync stops pushing, then wipe the account's local data
            sessionManager.clearSession()
            localDataCleaner?.clearAll()
        }
        _showSettingsOverlay.update { false }
    }

    fun setPreferredQuality(quality: String) = settingsManager.setPreferredQuality(quality)
    fun setAppLanguage(language: String) = settingsManager.setAppLanguage(language)
    fun getEffectiveLanguage(savedLanguage: String? = appLanguage.value): String =
        settingsManager.getEffectiveLanguage(savedLanguage)

    fun setAutoPlayNext(enabled: Boolean) = settingsManager.setAutoPlayNext(enabled)
    fun setInitialAppearanceType(type: SettingsConstants.NextEpisodeAppearance) =
        settingsManager.setInitialAppearanceType(type)

    fun setInitialAppearanceOffset(offset: Long) =
        settingsManager.setInitialAppearanceOffset(offset)

    fun setSecondaryAppearanceType(type: SettingsConstants.NextEpisodeAppearance) =
        settingsManager.setSecondaryAppearanceType(type)

    fun setSecondaryAppearanceOffset(offset: Long) =
        settingsManager.setSecondaryAppearanceOffset(offset)

    fun setSecondaryTimerAmount(amount: Long) = settingsManager.setSecondaryTimerAmount(amount)

    fun clearCache() {
        viewModelScope.launch { streamApiLinkSource.clearCache() }
    }

    fun onDiagnosticsToggled(enabled: Boolean) {
        Telemetry.instance.breadcrumb("settings", "diagnostics", mapOf("enabled" to enabled.toString()))
        diagnosticsPreferences?.setEnabled(enabled)
    }

    fun clearWatchHistory() = progressManager.clearAll()
    fun clearSearchHistory() = searchHistoryManager.clearAll()
    fun onVolumeNormalizationToggled(enabled: Boolean) =
        settingsManager.setVolumeNormalizationEnabled(enabled)

    fun onScreensaverEnabledToggled(enabled: Boolean) =
        settingsManager.setScreensaverEnabled(enabled)

    fun onScreensaverInactivityTimeChanged(timeMs: Long) =
        settingsManager.setScreensaverInactivityTime(timeMs)

    fun onScreensaverSlideDurationChanged(timeMs: Long) =
        settingsManager.setScreensaverSlideDuration(timeMs)

    fun onScreensaverTrailersToggled(enabled: Boolean) =
        settingsManager.setScreensaverTrailersEnabled(enabled)

    fun onDetailsTrailerAutoplayToggled(enabled: Boolean) =
        settingsManager.setDetailsTrailerAutoplayEnabled(enabled)

    override fun onCleared() {
        super.onCleared()
        voiceTester?.stop()
    }
}
