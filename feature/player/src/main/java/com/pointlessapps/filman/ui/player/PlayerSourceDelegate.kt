package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.AlignmentTelemetry
import com.pointlessapps.filman.data.api.SourceGrouping
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.VideoQualityUtils
import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.api.YoutubeSearchService
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.api.extractors.YoutubeExtractor
import com.pointlessapps.filman.data.api.autoPlayable
import com.pointlessapps.filman.data.api.isEmbedPage
import com.pointlessapps.filman.data.api.pollStreamLinks
import com.pointlessapps.filman.data.api.redactUrl
import com.pointlessapps.filman.data.telemetry.Telemetry
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import com.pointlessapps.filman.data.telemetry.TelemetryLevel
import com.pointlessapps.filman.data.api.toExtractedVideos
import com.pointlessapps.filman.data.intro.WatchCompletion
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.SettingsManager
import com.pointlessapps.filman.data.local.TvShowSettingsManager
import com.pointlessapps.filman.data.model.AudioPreferenceMode
import com.pointlessapps.filman.data.model.ContentCategory
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.MediaMetadata
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.SourceAudioKind
import com.pointlessapps.filman.data.model.TvShowSourceSettings
import com.pointlessapps.filman.data.model.WatchModeResolver
import com.pointlessapps.filman.data.model.classifyContent
import com.pointlessapps.filman.data.model.getMediaKey
import com.pointlessapps.filman.data.model.getTvShowKey
import com.pointlessapps.filman.data.model.hasPolishSpokenAudio
import com.pointlessapps.filman.data.model.isOriginallyPolish
import com.pointlessapps.filman.data.model.resolveShouldEnableLektor
import com.pointlessapps.filman.data.model.resolveSubtitlesEnabled
import com.pointlessapps.filman.player.lektor.engine.LektorModelManager
import com.pointlessapps.filman.ui.core.TextValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration.Companion.milliseconds

internal class PlayerSourceDelegate(
    private val repository: TiwiRepository,
    private val videoUrlResolver: VideoUrlResolver,
    private val settingsManager: SettingsManager,
    private val tvShowSettingsManager: TvShowSettingsManager,
    private val progressManager: ProgressManager?,
    private val lektorModelManager: LektorModelManager,
    private val youtubeSearchService: YoutubeSearchService,
    private val subtitleDelegate: PlayerSubtitleDelegate,
    private val nextEpisodeDelegate: PlayerNextEpisodeDelegate,
    /** Where a service says the credits start, or null when no service knows. */
    private val creditsStartProvider: () -> Long? = { null },
    private val stateProvider: () -> PlayerState,
    private val updateState: ((PlayerState) -> PlayerState) -> Unit,
    private val refreshOverlayMenu: () -> Unit,
    private val handleError: (Throwable) -> Unit,
    private val playbackAnalytics: PlaybackAnalytics = PlaybackAnalytics(),
    private val launchWork: (
        context: CoroutineContext,
        onError: ((Throwable) -> Unit)?,
        block: suspend CoroutineScope.() -> Unit,
    ) -> Job,
) {
    private var currentMediaUrl: String? = null

    /** Set after a manual source or mode pick; stops automatic source upgrades for this title. */
    private var userChoseSource = false
    private var currentAudioMode: AudioPreferenceMode? = null

    /** The film on YouTube, looked up once per title and only when no other source plays. */
    private var youtubeSources: List<ExtractedVideo> = emptyList()
    private var youtubeSearched = false
    private var youtubeSearch: Job? = null

    /** Applies the player's AI Lektor state for this title only (never the global setting). */
    var setLektorSessionEnabled: (Boolean) -> Unit = { enabled ->
        updateState { it.copy(isLektorEnabled = enabled) }
    }

    fun markUserSourceChoice() {
        userChoseSource = true
    }

    fun loadDetails(
        url: String,
        title: String? = null,
        description: String? = null,
        isTrailer: Boolean = false,
        year: Int? = null,
        titleEn: String? = null,
    ) {
        nextEpisodeDelegate.resetForNewMedia()
        resetStateForNewLoad()

        if (!title.isNullOrBlank() || !description.isNullOrBlank()) {
            updateState {
                it.copy(
                    detailedMedia = DetailedMedia(
                        baseItem = MovieItem(
                            url = url,
                            titlePl = title.orEmpty(),
                            titleEn = title,
                            posterUrl = "",
                            description = description.orEmpty(),
                            isTrailer = isTrailer,
                        ),
                    ),
                )
            }
        }

        launchWork(
            EmptyCoroutineContext,
            { t ->
                updateState {
                    it.copy(
                        shared = it.shared.copy(
                            isLoading = false,
                            errorMessage = TextValue.StringResource(R.string.player_no_playable_video),
                        ),
                    )
                }
                handleError(t)
            },
        ) {
            val existingProgress = progressManager?.getProgressForUrlWhenLoaded(url)
            val startPos = (existingProgress as? ProgressItem.InProgress)?.progressMs ?: 0L
            updateState { it.copy(startPositionMs = startPos, currentPositionMs = startPos) }

            val isDirectYoutube = url.contains("youtube.com", ignoreCase = true) ||
                    url.contains("youtu.be", ignoreCase = true) ||
                    (isTrailer && url.isBlank())

            if (isDirectYoutube) {
                currentMediaUrl = url
                loadDirectYoutubeStream(
                    url = url,
                    initialTitle = title,
                    initialDescription = description,
                    isTrailer = isTrailer,
                    year = year,
                    titleEn = titleEn,
                )
                return@launchWork
            }

            currentMediaUrl = url
            val detailedMedia = repository.getMediaDetails(url)
            val details = detailedMedia?.baseItem
            if (details == null) {
                updateState {
                    it.copy(
                        shared = it.shared.copy(
                            isLoading = false,
                            errorMessage = TextValue.StringResource(R.string.error_media_not_found),
                        ),
                    )
                }
                return@launchWork
            }

            val mediaKey = details.getMediaKey() ?: details.getTvShowKey()
            val savedSettings = if (mediaKey != null) {
                tvShowSettingsManager.getSettingsForMedia(mediaKey)
            } else {
                null
            }

            val category = classifyContent(
                genreIds = details.genreIds,
                originalLanguage = details.originalLanguage,
                countries = detailedMedia.metaInfo?.countries.orEmpty(),
                isFromKidsSection = url.contains("forkids") || details.url.contains("forkids"),
            )
            val isPolishProduction = isOriginallyPolish(
                originalLanguage = details.originalLanguage,
                countries = detailedMedia.metaInfo?.countries.orEmpty(),
            )
            val effectiveCategory =
                if (isPolishProduction) ContentCategory.NATIVE_DOMESTIC else category
            val contentRule = settingsManager.contentRulesFlow.value.getRule(effectiveCategory)

            val linkSources = videoUrlResolver.resolveAll(url, detailedMedia = detailedMedia)
            val allSources = if (linkSources.autoPlayable().isEmpty()) {
                linkSources + findYoutubeSources(url, detailedMedia)
            } else {
                linkSources
            }
            val autoSources = allSources.autoPlayable()
            val savedWatchMode = WatchMode.fromValue(savedSettings?.watchMode)
            val isLektorSettingEnabled = settingsManager.isLektorEnabled.value
            val initialMode = savedWatchMode ?: WatchModeResolver.resolveStartupWatchMode(
                audioMode = contentRule.resolvedAudioMode,
                isPolishProduction = isPolishProduction,
                sources = autoSources,
                isAiLektorAllowed = isLektorSettingEnabled,
                subtitlesPreferred = contentRule.subtitlesEnabled,
            )
            // A previously chosen source wins; otherwise the source that matches the start mode.
            val savedSource = if (savedSettings?.version != null) {
                videoUrlResolver.findBest(autoSources, targetSettings = savedSettings)
            } else {
                null
            }
            val extracted = (if (savedWatchMode != null) {
                WatchModeResolver.pickSavedModeSource(savedWatchMode, savedSource, autoSources, isPolishProduction)
            } else {
                savedSource
            })
                ?: WatchModeResolver.pickStartupSource(initialMode, autoSources, isPolishProduction)
                ?: videoUrlResolver.findBest(autoSources, targetSettings = savedSettings)
                ?: autoSources.firstOrNull()

            if (extracted == null) {
                updateState {
                    it.copy(
                        // Embed pages are left for the viewer to pick from the source list.
                        detailedMedia = detailedMedia,
                        alternativeSources = allSources,
                        shared = it.shared.copy(
                            isLoading = false,
                            errorMessage = TextValue.StringResource(
                                if (allSources.isEmpty()) {
                                    R.string.stream_api_unavailable
                                } else {
                                    R.string.player_only_embed_sources
                                },
                            ),
                        ),
                    )
                }
                return@launchWork
            }

            val isFinalPolishProduction = isOriginallyPolish(
                originalLanguage = details.originalLanguage,
                countries = detailedMedia.metaInfo?.countries.orEmpty(),
                sourceVersion = extracted.version,
                sourceFilename = extracted.filename,
                allSources = allSources,
            )
            val finalCategory =
                if (isFinalPolishProduction) ContentCategory.NATIVE_DOMESTIC else category
            val finalContentRule = settingsManager.contentRulesFlow.value.getRule(finalCategory)
            val startMode = savedWatchMode ?: if (isFinalPolishProduction == isPolishProduction) {
                initialMode
            } else {
                WatchModeResolver.resolveStartupWatchMode(
                    audioMode = finalContentRule.resolvedAudioMode,
                    isPolishProduction = isFinalPolishProduction,
                    sources = autoSources,
                    isAiLektorAllowed = isLektorSettingEnabled,
                    subtitlesPreferred = finalContentRule.subtitlesEnabled,
                )
            }
            currentAudioMode = finalContentRule.resolvedAudioMode

            // AI Lektor: only for the voice-over mode on a source without Polish audio. A saved manual pick
            // counts as consent even when the global "start AI Lektor automatically" setting is off.
            val shouldEnableLektor =
                WatchModeResolver.needsAiLektor(startMode, extracted, isFinalPolishProduction) &&
                        (savedWatchMode == WatchMode.LEKTOR || isLektorSettingEnabled)
            val subtitlesDefault = when {
                shouldEnableLektor || startMode == WatchMode.SUBTITLES -> true
                savedWatchMode != null -> false
                startMode == WatchMode.ORIGINAL -> savedSettings?.subtitlesEnabled == true &&
                        !finalContentRule.resolvedAudioMode.isOriginalOnly()
                else -> savedSettings?.subtitlesEnabled ?: finalContentRule.subtitlesEnabled
            }

            val selectedSubtitleUrl = if (subtitlesDefault) {
                subtitleDelegate.resolveInitialSubtitleUrl(
                    extracted.subtitles,
                    savedSettings,
                )
                    ?: extracted.subtitles.find {
                        subtitleDelegate.subtitleRepository.isPolishSubtitle(it)
                    }?.url
            } else {
                null
            }
            val speed = savedSettings?.playbackSpeed ?: stateProvider().playbackSpeed
            val aspect = savedSettings?.aspectRatioMode ?: stateProvider().aspectRatioMode
            val offset = savedSettings?.manualSubtitleOffsetMs ?: 0
            subtitleDelegate.setPreferredAudioLanguage(savedSettings?.audioLanguage)

            updateState {
                it.copy(
                    shared = it.shared.copy(isLoading = false),
                    detailedMedia = detailedMedia,
                    videoHeaders = extracted.headers,
                    videoUrl = extracted.url,
                    subtitles = extracted.subtitles,
                    selectedSubtitleUrl = selectedSubtitleUrl,
                    subtitleOffsetMs = offset,
                    subtitleFpsScale = 1.0,
                    startPositionMs = startPos,
                    playbackSpeed = speed,
                    aspectRatioMode = aspect,
                    alternativeSources = allSources,
                    isLektorEnabled = shouldEnableLektor,
                    isPolishProduction = isFinalPolishProduction,
                    activeWatchMode = if (shouldEnableLektor || !WatchModeResolver.needsAiLektor(
                            startMode,
                            extracted,
                            isFinalPolishProduction,
                        )
                    ) {
                        startMode
                    } else {
                        WatchMode.ORIGINAL
                    },
                )
            }

            if (selectedSubtitleUrl != null) {
                subtitleDelegate.loadRawSubtitleContent(selectedSubtitleUrl)
            }
            if (shouldEnableLektor) {
                subtitleDelegate.ensurePolishSubtitleSelected(allowAnyLanguage = false)
            } else if (subtitlesDefault && selectedSubtitleUrl == null) {
                subtitleDelegate.ensurePolishSubtitleSelected(allowAnyLanguage = startMode == WatchMode.SUBTITLES)
            }
            prefetchPolishSubtitlesIfUseful(savedSettings)

            // YouTube is a last resort, not a source to come back to.
            if (mediaKey != null && savedSettings == null && extracted !in youtubeSources) {
                val initialSettings = TvShowSourceSettings(
                    serverName = extracted.serverName,
                    version = extracted.version,
                    quality = extracted.quality,
                    sourceWebsite = extracted.sourceWebsite,
                    subtitlesEnabled = selectedSubtitleUrl != null,
                    subtitleLanguage = extracted.subtitles.find { it.url == selectedSubtitleUrl }?.language,
                    subtitleLabel = extracted.subtitles.find { it.url == selectedSubtitleUrl }?.label,
                    playbackSpeed = speed,
                    aspectRatioMode = aspect,
                )
                tvShowSettingsManager.saveSettingsForMedia(mediaKey, initialSettings)
            }

            saveProgress(details.url, startPos)

            launchWork(EmptyCoroutineContext, null) {
                updateState { it.copy(isFetchingMoreSources = true) }
                try {
                    repository.pollStreamLinks(
                        url = url,
                        isTvShow = detailedMedia.baseItem.isTvShow,
                        maxAttempts = 30,
                        delayMs = 2000L,
                        shouldContinue = { currentMediaUrl == url },
                    ) { linksResponse ->
                        val newSources = videoUrlResolver.sortVideos(
                            linksResponse.links.toExtractedVideos(),
                            detailedMedia = detailedMedia,
                        ) + youtubeSources
                        val isStillFetching =
                            linksResponse.status != "READY" && linksResponse.status != "ERROR"
                        val newAutoSources = newSources.autoPlayable()
                        val currentState = stateProvider()
                        val currentVideoUrl = currentState.videoUrl
                        val currentVideo = newSources.find { it.url == currentVideoUrl }
                        val activeMode = currentState.activeWatchMode
                        val nextUntried = WatchModeResolver.pickFallback(
                            candidates = newAutoSources,
                            current = null,
                            failedUrls = currentState.failedUrls,
                            mode = activeMode,
                            isPolishProduction = currentState.isPolishProduction,
                        ) ?: newAutoSources.firstOrNull { it.url !in currentState.failedUrls }
                        // A better match for the start mode that arrived late (e.g. a lektor source), applied
                        // only while the user has not picked a source or mode for this title. Polish audio
                        // (lektor, dubbing) is worth switching to at any point, the position is kept; other modes
                        // only switch early in playback.
                        val lateUpgrade = if (
                            activeMode != null && currentVideo != null && !userChoseSource &&
                            (isVoiceOverMode(activeMode) ||
                                (savedSettings?.version == null && currentState.currentPositionMs < 10_000L))
                        ) {
                            WatchModeResolver.pickSource(
                                mode = activeMode,
                                sources = newAutoSources,
                                current = currentVideo,
                                failedUrls = currentState.failedUrls,
                                isPolishProduction = currentState.isPolishProduction,
                            )
                        } else {
                            null
                        }
                        updateState {
                            it.copy(
                                alternativeSources = newSources,
                                isFetchingMoreSources = isStillFetching,
                            )
                        }
                        if ((currentVideoUrl == null || currentVideoUrl in currentState.failedUrls) && nextUntried != null) {
                            changeVideoSource(nextUntried, persistChoice = false, forcedMode = activeMode)
                            updateState { it.copy(shared = it.shared.copy(isLoading = false)) }
                        } else if (lateUpgrade != null && activeMode != null) {
                            changeVideoSource(lateUpgrade, persistChoice = false, forcedMode = activeMode)
                        }
                        if (stateProvider().shared.overlayMenuData != null) {
                            refreshOverlayMenu()
                        }
                    }
                } finally {
                    val endState = stateProvider()
                    val activeUrl = endState.videoUrl
                    val exhausted = (activeUrl == null || activeUrl in endState.failedUrls) &&
                            endState.alternativeSources.autoPlayable().none { it.url !in endState.failedUrls }
                    val searching = exhausted && currentMediaUrl == url && searchYoutubeFallback()
                    updateState {
                        it.copy(
                            isFetchingMoreSources = false,
                            shared = if (searching) {
                                it.shared
                            } else if (exhausted && it.shared.errorMessage == null) {
                                it.shared.copy(
                                    isLoading = false,
                                    errorMessage = TextValue.StringResource(R.string.player_all_sources_failed),
                                )
                            } else {
                                it.shared.copy(isLoading = false)
                            },
                        )
                    }
                    if (stateProvider().shared.overlayMenuData != null) {
                        refreshOverlayMenu()
                    }
                }
            }
        }
    }

    private fun resetStateForNewLoad() {
        subtitleDelegate.setPreferredAudioLanguage(null)
        userChoseSource = false
        currentAudioMode = null
        youtubeSearch?.cancel()
        youtubeSearch = null
        youtubeSearched = false
        youtubeSources = emptyList()
        updateState {
            it.copy(
                shared = it.shared.copy(isLoading = true, errorMessage = null),
                isConnectionLost = false,
                detailedMedia = null,
                videoHeaders = emptyMap(),
                videoUrl = null,
                subtitles = emptyList(),
                selectedSubtitleUrl = null,
                rawSubtitleContent = null,
                failedUrls = emptySet(),
                alternativeSources = emptyList(),
                isFetchingMoreSources = false,
                audioTracks = emptyList(),
                selectedAudioTrackId = null,
                openSubtitles = emptyList(),
                subtitleCandidates = emptyList(),
                searchedSubtitleLanguage = null,
                openSubtitleCandidates = emptyList(),
                duration = 0,
                startPositionMs = 0,
                currentPositionMs = 0,
                isTimerCancelled = false,
                isInitialPhaseDismissed = false,
                isIntroDismissed = false,
                isSecondaryPhaseDismissed = false,
                downloadedLektorVoices = lektorModelManager.getDownloadedVoices(),
                isPolishProduction = false,
                activeWatchMode = null,
                pendingWatchMode = null,
                isSwitchingWatchMode = false,
            )
        }
    }

    private suspend fun findYoutubeSources(url: String, media: DetailedMedia): List<ExtractedVideo> {
        if (youtubeSearched || !YoutubeSearchService.canSearchFullMovie(media)) return emptyList()
        youtubeSearched = true
        val found = runCatchingReporting(TAG, "YouTube film search failed") {
            youtubeSearchService.findFullMovie(media)
        }.getOrNull().orEmpty()
        if (currentMediaUrl != url) return emptyList()
        youtubeSources = videoUrlResolver.sortVideos(found, detailedMedia = media)
        return youtubeSources
    }

    /**
     * Looks for the film on YouTube once the other sources failed or the last one does not start, and
     * plays it unless something else started meanwhile. Returns false when there is nothing to wait for.
     */
    private fun searchYoutubeFallback(): Boolean {
        if (youtubeSearch?.isActive == true) {
            if (isStopped(stateProvider())) showLoader()
            return true
        }
        val url = currentMediaUrl ?: return false
        val media = stateProvider().detailedMedia ?: return false
        if (youtubeSearched || !YoutubeSearchService.canSearchFullMovie(media)) return false
        val replacedUrl = stateProvider().videoUrl
        if (isStopped(stateProvider())) showLoader()
        youtubeSearch = launchWork(EmptyCoroutineContext, null) {
            val found = findYoutubeSources(url, media)
            if (currentMediaUrl != url) return@launchWork
            updateState { it.copy(alternativeSources = it.alternativeSources + found) }
            val state = stateProvider()
            val neverStarted = state.videoUrl == replacedUrl && state.duration <= 0
            if (found.isNotEmpty() && (isStopped(state) || neverStarted)) {
                playbackAnalytics.onSourceSwitched(state, reason = "youtube_fallback")
                updateState { it.copy(failedUrls = it.failedUrls + listOfNotNull(state.videoUrl)) }
                changeVideoSource(found.first(), persistChoice = false, forcedMode = state.activeWatchMode)
            } else if (isStopped(state)) {
                reportAllSourcesFailed()
            }
            updateState { it.copy(shared = it.shared.copy(isLoading = false)) }
            if (stateProvider().shared.overlayMenuData != null) refreshOverlayMenu()
        }
        return true
    }

    private fun isStopped(state: PlayerState) = state.videoUrl == null || state.videoUrl in state.failedUrls

    private fun showLoader() {
        updateState { it.copy(shared = it.shared.copy(isLoading = true, errorMessage = null)) }
    }

    private fun reportAllSourcesFailed() {
        val state = stateProvider()
        val sources = state.alternativeSources.size
        Telemetry.instance.event(
            "playback_all_sources_failed",
            TelemetryLevel.ERROR,
            sourceTags(state),
            mapOf("sources" to sources.toString(), "failed" to state.failedUrls.size.toString()),
        )
        playbackAnalytics.onAllSourcesFailed(state, sources = sources)
        updateState {
            it.copy(
                shared = it.shared.copy(
                    isLoading = false,
                    errorMessage = TextValue.StringResource(R.string.player_all_sources_failed),
                ),
            )
        }
    }

    private suspend fun loadDirectYoutubeStream(
        url: String,
        initialTitle: String? = null,
        initialDescription: String? = null,
        isTrailer: Boolean = false,
        year: Int? = null,
        titleEn: String? = null,
    ) {
        var effectiveUrl = url
        var extractionResult = if (url.isBlank()) {
            null
        } else {
            runCatchingReporting(TAG, "YouTube extraction failed") { YoutubeExtractor.extractYoutubeVideo(url) }.getOrNull()
        }

        if (isTrailer && extractionResult?.videos.isNullOrEmpty()) {
            val foundUrl = runCatchingReporting(TAG, "YouTube trailer search failed") {
                youtubeSearchService.searchTrailer(
                    titleEn = titleEn ?: initialTitle,
                    titlePl = initialTitle,
                    year = year,
                    language = settingsManager.getEffectiveLanguage(),
                )
            }.getOrNull()
            if (foundUrl != null && foundUrl != url) {
                val fallbackResult = runCatchingReporting(TAG, "YouTube fallback extraction failed") {
                    YoutubeExtractor.extractYoutubeVideo(foundUrl)
                }.getOrNull()
                if (!fallbackResult?.videos.isNullOrEmpty()) {
                    extractionResult = fallbackResult
                    effectiveUrl = foundUrl
                    currentMediaUrl = foundUrl
                }
            }
        }

        val extractedList = extractionResult?.videos.orEmpty()

        if (extractedList.isNotEmpty()) {
            val preferredQuality = settingsManager.preferredQualityFlow.first()
            val bestExtracted =
                VideoQualityUtils.selectVideoMatchingQuality(extractedList, preferredQuality)
                    ?: extractedList.first()

            val finalTitle = initialTitle?.ifBlank { null }
                ?: extractionResult?.title?.ifBlank { null }
                ?: ""
            val finalDescription = initialDescription?.ifBlank { null }
                ?: extractionResult?.description?.ifBlank { null }
                ?: ""

            val durationMs = extractionResult?.durationMs
            val detailedMedia = DetailedMedia(
                baseItem = MovieItem(
                    url = effectiveUrl,
                    titlePl = finalTitle,
                    titleEn = finalTitle,
                    posterUrl = extractionResult?.thumbnailUrl.orEmpty(),
                    description = finalDescription,
                    isTrailer = isTrailer,
                ),
                metaInfo = durationMs?.let {
                    MediaMetadata(
                        duration = it.milliseconds,
                    )
                },
            )

            updateState {
                it.copy(
                    shared = it.shared.copy(isLoading = false, errorMessage = null),
                    detailedMedia = detailedMedia,
                    videoHeaders = bestExtracted.headers,
                    videoUrl = bestExtracted.url,
                    subtitles = bestExtracted.subtitles,
                    selectedSubtitleUrl = subtitleDelegate.getPreferredSubtitleUrl(bestExtracted.subtitles),
                    startPositionMs = 0L,
                    alternativeSources = extractedList,
                )
            }
        } else {
            updateState {
                it.copy(
                    shared = it.shared.copy(
                        isLoading = false,
                        errorMessage = TextValue.StringResource(R.string.player_no_playable_video),
                    ),
                )
            }
        }
    }

    /**
     * Switches playback to [source], keeping the position. With [forcedMode] the subtitle and AI Lektor state
     * follows that mode instead of the content rule, so automatic fallbacks and quick mode switches never
     * contradict the mode row.
     */
    fun changeVideoSource(
        source: ExtractedVideo,
        persistChoice: Boolean = true,
        forcedMode: WatchMode? = null,
    ) {
        if (forcedMode != null) {
            changeVideoSourceForMode(source, persistChoice, forcedMode)
            return
        }
        if (persistChoice) {
            userChoseSource = true
            updateTvShowSettings { it.copy(watchMode = null) }
        }
        subtitleDelegate.cancelAlignment()
        AlignmentTelemetry.instance.breadcrumb(
            "source_changed",
            mapOf(
                "provider" to source.serverName.takeIf { it.isNotBlank() },
                "url" to redactUrl(source.url),
                "streamSubtitles" to source.subtitles.size.toString(),
            ),
        )
        val currentPos = stateProvider().currentPositionMs.takeIf { it > 0 }
            ?: stateProvider().startPositionMs
        val detailedMedia = stateProvider().detailedMedia
        val details = detailedMedia?.baseItem

        val isPolishProduction = isOriginallyPolish(
            originalLanguage = details?.originalLanguage,
            countries = detailedMedia?.metaInfo?.countries.orEmpty(),
            sourceVersion = source.version,
            sourceFilename = source.filename,
            allSources = stateProvider().alternativeSources,
        )
        val category = if (details != null) {
            classifyContent(
                genreIds = details.genreIds,
                originalLanguage = details.originalLanguage,
                countries = detailedMedia.metaInfo?.countries.orEmpty(),
                isFromKidsSection = details.url.contains("forkids"),
            )
        } else {
            ContentCategory.FOREIGN_MAINSTREAM
        }
        val effectiveCategory =
            if (isPolishProduction) ContentCategory.NATIVE_DOMESTIC else category
        val contentRule = settingsManager.contentRulesFlow.value.getRule(effectiveCategory)

        val hasPolishSpoken = hasPolishSpokenAudio(
            isPolishProduction = isPolishProduction,
            sourceVersion = source.version,
            sourceFilename = source.filename,
        )
        val shouldEnableLektor = resolveShouldEnableLektor(
            isPolishProduction = isPolishProduction,
            hasPolishSpokenAudio = hasPolishSpoken,
            contentRule = contentRule,
            isLektorSettingEnabled = settingsManager.isLektorEnabled.value,
        )
        val subtitlesDefault = resolveSubtitlesEnabled(
            isPolishProduction = isPolishProduction,
            hasPolishSpokenAudio = hasPolishSpoken,
            contentRule = contentRule,
            shouldEnableLektor = shouldEnableLektor,
            savedSubtitlesEnabled = null,
        )

        val preferredSub = if (subtitlesDefault) {
            subtitleDelegate.getPreferredSubtitleUrl(source.subtitles)
                ?: if (shouldEnableLektor || contentRule.resolvedAudioMode == AudioPreferenceMode.ORIGINAL_SUBTITLES) {
                    source.subtitles.find { subtitleDelegate.subtitleRepository.isPolishSubtitle(it) }?.url
                } else null
        } else null

        updateState {
            it.copy(
                videoUrl = source.url,
                videoHeaders = source.headers,
                audioTracks = emptyList(),
                selectedAudioTrackId = null,
                subtitles = source.subtitles,
                selectedSubtitleUrl = preferredSub,
                rawSubtitleContent = if (preferredSub == null) null else it.rawSubtitleContent,
                startPositionMs = currentPos,
                currentPositionMs = currentPos,
                duration = 0,
                failedUrls = it.failedUrls - source.url,
                isLektorEnabled = shouldEnableLektor,
                shared = it.shared.copy(errorMessage = null),
            )
        }
        if (preferredSub != null) {
            subtitleDelegate.loadRawSubtitleContent(preferredSub)
        }
        if (shouldEnableLektor) {
            subtitleDelegate.ensurePolishSubtitlesForLektorOrPreference(
                sourceSubtitles = source.subtitles,
                selectedSubtitleUrl = preferredSub,
            )
        }
        updateState {
            it.copy(
                activeWatchMode = when {
                    shouldEnableLektor -> WatchMode.LEKTOR
                    else -> modeOfSource(source, preferredSub != null, isPolishProduction)
                },
            )
        }
        if (persistChoice) {
            updateTvShowSettings {
                it.copy(
                    serverName = SourceGrouping.displayProvider(source),
                    version = source.version,
                    quality = source.quality,
                    sourceWebsite = source.sourceWebsite,
                    subtitlesEnabled = subtitlesDefault,
                )
            }
        }
        prefetchPolishSubtitlesIfUseful()
    }

    private fun changeVideoSourceForMode(source: ExtractedVideo, persistChoice: Boolean, mode: WatchMode) {
        subtitleDelegate.cancelAlignment()
        AlignmentTelemetry.instance.breadcrumb(
            "source_changed",
            mapOf(
                "provider" to source.serverName.takeIf { it.isNotBlank() },
                "url" to redactUrl(source.url),
                "streamSubtitles" to source.subtitles.size.toString(),
            ),
        )
        val state = stateProvider()
        val currentPos = state.currentPositionMs.takeIf { it > 0 } ?: state.startPositionMs
        updateState {
            it.copy(
                videoUrl = source.url,
                videoHeaders = source.headers,
                audioTracks = emptyList(),
                selectedAudioTrackId = null,
                subtitles = source.subtitles,
                startPositionMs = currentPos,
                currentPositionMs = currentPos,
                duration = 0,
                failedUrls = it.failedUrls - source.url,
                shared = it.shared.copy(errorMessage = null),
            )
        }
        // The selected subtitle may belong to the previous source's track list; re-resolve it for the mode.
        val selected = stateProvider().selectedSubtitleUrl
        val stillAvailable = (source.subtitles + stateProvider().openSubtitles).any { it.url == selected }
        if (!stillAvailable && selected != null) {
            updateState { it.copy(selectedSubtitleUrl = null, rawSubtitleContent = null) }
        }
        applyWatchMode(mode)
        if (persistChoice) {
            updateTvShowSettings {
                it.copy(
                    serverName = SourceGrouping.displayProvider(source),
                    version = source.version,
                    quality = source.quality,
                    sourceWebsite = source.sourceWebsite,
                )
            }
        }
        prefetchPolishSubtitlesIfUseful()
    }

    /**
     * Makes audio track, AI Lektor and subtitles on the current source match [mode]. Voice-over uses a Polish
     * audio track when the source has one and AI Lektor otherwise.
     */
    fun applyWatchMode(mode: WatchMode) {
        val state = stateProvider()
        val source = state.currentSource
        val tracks = state.audioTracks
        var aiLektor = WatchModeResolver.needsAiLektor(mode, source, state.isPolishProduction)
        val trackId = when (mode) {
            WatchMode.ORIGINAL, WatchMode.SUBTITLES -> tracks.takeIf { it.size > 1 }
                ?.firstOrNull { !it.isLektorTrack() && !it.isDubbingTrack() }?.id

            WatchMode.LEKTOR -> tracks.firstOrNull { it.isLektorTrack() }?.id
                ?: tracks.firstOrNull { it.isDubbingTrack() }?.id

            WatchMode.DUBBING -> tracks.firstOrNull { it.isDubbingTrack() }?.id
        }
        if (mode == WatchMode.LEKTOR && trackId != null) aiLektor = false
        if (trackId != null && trackId != state.selectedAudioTrackId) {
            subtitleDelegate.selectAudioTrack(trackId)
        }
        if (aiLektor != stateProvider().isLektorEnabled) setLektorSessionEnabled(aiLektor)
        when {
            aiLektor -> subtitleDelegate.onLektorEnabled()
            mode == WatchMode.SUBTITLES -> subtitleDelegate.ensurePolishSubtitleSelected(allowAnyLanguage = true)
            else -> subtitleDelegate.clearSubtitleSelection()
        }
        updateState { it.copy(activeWatchMode = mode) }
    }

    /** Re-applies the active mode once a source reports its audio tracks (e.g. an embedded lektor track). */
    fun onAudioTracksResolved() {
        val state = stateProvider()
        val mode = state.activeWatchMode ?: return
        val selected = state.audioTracks.find { it.id == state.selectedAudioTrackId } ?: return
        if (mode == WatchMode.LEKTOR && state.isLektorEnabled && (selected.isLektorTrack() || selected.isDubbingTrack())) {
            setLektorSessionEnabled(false)
            subtitleDelegate.clearSubtitleSelection()
        }
    }

    fun persistWatchMode(mode: WatchMode) {
        val subtitlesEnabled = stateProvider().selectedSubtitleUrl != null ||
                WatchModeResolver.needsSubtitles(mode, stateProvider().currentSource, stateProvider().isPolishProduction)
        updateTvShowSettings { it.copy(watchMode = mode.value, subtitlesEnabled = subtitlesEnabled) }
    }

    /**
     * Background Polish subtitle prefetch, skipped for Polish productions under the "original only" rule.
     * Also refreshes the timing-only subtitle used by the next-episode button, which is never skipped.
     */
    private fun prefetchPolishSubtitlesIfUseful(savedSettings: TvShowSourceSettings? = null) {
        val state = stateProvider()
        // Timing-only subtitle for the next-episode button; independent of the original-only rule below.
        subtitleDelegate.refreshTimingSubtitle()
        if (state.isPolishProduction && currentAudioMode?.isOriginalOnly() != false) return
        if (state.detailedMedia?.baseItem?.isTrailer == true) return
        subtitleDelegate.prefetchPolishSubtitles(savedSettings)
    }

    /**
     * Moves to another mirror of the same provider (same resolution first) without any UI.
     * The abandoned URL is remembered so the switch does not bounce back. Does nothing if no mirror is left.
     */
    fun switchSilently(sameGroupOnly: Boolean) {
        val state = stateProvider()
        val url = state.videoUrl ?: return
        Telemetry.instance.breadcrumb(
            "playback",
            if (sameGroupOnly) "playback_unhealthy" else "playback_load_timeout",
            sourceTags(state),
        )
        val current = state.alternativeSources.find { it.url == url } ?: return
        // Only "never started" counts as a load failure; stalls and rebuffers are not reported.
        if (!sameGroupOnly) reportBroken(current, automatic = true)
        val failed = state.failedUrls + url
        val candidates = if (sameGroupOnly) {
            state.alternativeSources.filter {
                SourceGrouping.groupKey(it) == SourceGrouping.groupKey(current) &&
                        SourceGrouping.resolution(it) <= SourceGrouping.resolution(current)
            }
        } else {
            state.alternativeSources
        }
        val next = WatchModeResolver.pickFallback(
            candidates = candidates.autoPlayable(),
            current = current,
            failedUrls = failed,
            mode = state.activeWatchMode,
            isPolishProduction = state.isPolishProduction,
        )
        if (next == null) {
            if (!sameGroupOnly && !state.isFetchingMoreSources) searchYoutubeFallback()
            return
        }
        updateState { it.copy(failedUrls = it.failedUrls + url) }
        playbackAnalytics.onSourceSwitched(state, reason = if (sameGroupOnly) "unhealthy" else "load_timeout")
        changeVideoSource(next, persistChoice = false, forcedMode = state.activeWatchMode)
        if (stateProvider().shared.overlayMenuData != null) {
            refreshOverlayMenu()
        }
    }

    private fun sourceTags(state: PlayerState): Map<String, String?> {
        val source = state.alternativeSources.find { it.url == state.videoUrl }
        return mapOf(
            "provider" to source?.serverName?.takeIf { it.isNotBlank() },
            "quality" to source?.quality?.takeIf { it.isNotBlank() },
            "host" to redactUrl(state.videoUrl),
            "protocol" to PlaybackTelemetry.protocol(state.videoUrl),
        )
    }

    /**
     * Sends a broken-stream report in the background. It never blocks playback or the UI; the response
     * only matters when the server disabled the provider, which drops its streams from the lists.
     */
    fun reportBroken(source: ExtractedVideo?, automatic: Boolean) {
        if (source == null || !source.canReport) return
        // A browser check that did not pass here says nothing about the source.
        if (automatic && isEmbedPage(source.url)) return
        launchWork(EmptyCoroutineContext, null) {
            val disabled = repository.reportBrokenStream(source.reportProvider, source.reportUrl, automatic)
            if (!disabled) return@launchWork
            updateState { state ->
                state.copy(
                    alternativeSources = state.alternativeSources.filter {
                        it.reportProvider != source.reportProvider
                    },
                )
            }
            if (stateProvider().shared.overlayMenuData != null) refreshOverlayMenu()
        }
    }

    fun handlePlayerError(reportable: Boolean = true) {
        val currentState = stateProvider()
        val currentUrl = currentState.videoUrl
        // Report the stream that was actually attempted, before failing over to the next one.
        if (reportable) {
            reportBroken(currentState.alternativeSources.find { it.url == currentUrl }, automatic = true)
        }
        Telemetry.instance.breadcrumb("playback", "playback_source_failed", sourceTags(currentState))
        val alternatives = currentState.alternativeSources.ifEmpty {
            currentState.detailedMedia?.let { videoUrlResolver.getAlternativeUrls(it) }.orEmpty()
        }

        val newFailedUrls = currentState.failedUrls + listOfNotNull(currentUrl)
        updateState { it.copy(failedUrls = newFailedUrls) }

        val nextSource = WatchModeResolver.pickFallback(
            candidates = alternatives.autoPlayable(),
            current = alternatives.find { it.url == currentUrl },
            failedUrls = newFailedUrls,
            mode = currentState.activeWatchMode,
            isPolishProduction = currentState.isPolishProduction,
        )
        if (nextSource != null) {
            playbackAnalytics.onSourceSwitched(currentState, reason = "error")
            changeVideoSource(nextSource, persistChoice = false, forcedMode = currentState.activeWatchMode)
        } else if (currentState.isFetchingMoreSources) {
            showLoader()
        } else if (!searchYoutubeFallback()) {
            reportAllSourcesFailed()
        }
        if (stateProvider().shared.overlayMenuData != null) {
            refreshOverlayMenu()
        }
    }

    fun validateDuration(streamDurationMs: Long): Boolean {
        if (streamDurationMs <= 0 || streamDurationMs == androidx.media3.common.C.TIME_UNSET) return true
        val currentState = stateProvider()
        if (currentState.detailedMedia?.baseItem?.isTrailer == true) return true
        val metaInfo = currentState.detailedMedia?.metaInfo ?: return true
        val expectedDuration = metaInfo.duration ?: return true
        val expectedMs = expectedDuration.inWholeMilliseconds
        if (expectedMs <= 0) return true

        val isTrailer = streamDurationMs < 5 * 60_000L && expectedMs > 15 * 60_000L
        val diff = kotlin.math.abs(streamDurationMs - expectedMs)
        val maxAllowedDiff = maxOf(15 * 60_000L, (expectedMs * 0.25).toLong())
        val isMismatch = !metaInfo.isEstimatedDuration && diff > maxAllowedDiff

        if (isTrailer || isMismatch) {
            handlePlayerError()
            return false
        }
        return true
    }

    fun saveProgress(url: String, positionMs: Long) {
        val currentState = stateProvider()
        val detailedMedia = currentState.detailedMedia ?: return
        if (detailedMedia.baseItem.url != url) return
        if (detailedMedia.baseItem.isTrailer) return
        // Finished means the viewer reached the credits (or came close), not just a share of the runtime.
        val verdict = WatchCompletion.resolvePlaybackFinished(
            positionMs = positionMs,
            durationMs = currentState.duration,
            creditsStartMs = creditsStartProvider(),
            lastDialogueEndMs = nextEpisodeDelegate.lastDialogueEndMs(currentState),
        )
        progressManager?.saveProgress(
            detailedMedia.baseItem,
            positionMs,
            currentState.duration,
            verdict?.finished,
        )
    }

    fun loadNextEpisode() {
        val detailedMedia = stateProvider().detailedMedia ?: return
        val nextEpisodeUrl = detailedMedia.baseItem.nextEpisodeUrl ?: return
        progressManager?.markAsWatched(detailedMedia.baseItem)
        loadDetails(nextEpisodeUrl)
    }

    fun updateTvShowSettings(transform: (TvShowSourceSettings) -> TvShowSourceSettings) {
        val movie = stateProvider().detailedMedia?.baseItem ?: return
        val mediaKey = movie.getMediaKey() ?: movie.getTvShowKey() ?: return
        val current =
            tvShowSettingsManager.getSettingsForMediaSync(mediaKey) ?: TvShowSourceSettings()
        tvShowSettingsManager.saveSettingsForMedia(mediaKey, transform(current))
    }
}

private const val TAG = "PlayerSource"

private fun AudioPreferenceMode.isOriginalOnly() = this == AudioPreferenceMode.ORIGINAL_ONLY

internal fun PlayerAudioTrack.isLektorTrack(): Boolean =
    label.contains("lektor", ignoreCase = true) || language?.contains("lektor", ignoreCase = true) == true

internal fun PlayerAudioTrack.isDubbingTrack(): Boolean =
    label.contains("dubbing", ignoreCase = true) || language?.contains("dubbing", ignoreCase = true) == true

private fun modeOfSource(source: ExtractedVideo, hasSubtitles: Boolean, isPolishProduction: Boolean): WatchMode =
    when (WatchModeResolver.classify(source, isPolishProduction)) {
        SourceAudioKind.LEKTOR -> WatchMode.LEKTOR
        SourceAudioKind.DUBBING -> WatchMode.DUBBING
        SourceAudioKind.SUBTITLED, SourceAudioKind.ORIGINAL ->
            if (hasSubtitles) WatchMode.SUBTITLES else WatchMode.ORIGINAL
    }

private fun isVoiceOverMode(mode: WatchMode) = mode == WatchMode.LEKTOR || mode == WatchMode.DUBBING
