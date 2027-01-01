package com.pointlessapps.filman.ui.player

import android.util.Log
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.AlignmentOutcome
import com.pointlessapps.filman.data.api.AlignmentTelemetry
import com.pointlessapps.filman.data.api.OpenSubtitleCandidate
import com.pointlessapps.filman.data.api.PolishSubtitleSearchResult
import com.pointlessapps.filman.data.api.RawSubtitleLoadResult
import com.pointlessapps.filman.data.api.ReferenceResult
import com.pointlessapps.filman.data.api.redactUrl
import com.pointlessapps.filman.data.api.SubtitleRepository
import com.pointlessapps.filman.data.api.detectSourceType
import com.pointlessapps.filman.data.api.extractReleaseGroup
import com.pointlessapps.filman.data.api.extractors.Subtitle
import com.pointlessapps.filman.data.model.SubtitleCandidate
import com.pointlessapps.filman.data.model.TvShowSourceSettings
import com.pointlessapps.filman.player.lektor.alignment.SpeechTiming
import com.pointlessapps.filman.player.lektor.alignment.SubtitleTrackAligner
import com.pointlessapps.filman.player.lektor.parser.SrtParser
import com.pointlessapps.filman.ui.core.TextValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import com.pointlessapps.filman.data.telemetry.Diag

internal class PlayerSubtitleDelegate(
    val subtitleRepository: SubtitleRepository,
    private val stateProvider: () -> PlayerState,
    private val updateState: ((PlayerState) -> PlayerState) -> Unit,
    private val sendEffect: (PlayerEffect) -> Unit,
    private val updateTvShowSettings: ((TvShowSourceSettings) -> TvShowSourceSettings) -> Unit,
    private val refreshOverlayMenu: (String?) -> Unit,
    /** True when something besides the next-episode button needs a timing-only subtitle (a remembered intro). */
    private val needsTimingSubtitle: () -> Boolean = { false },
    private val launchWork: (
        context: CoroutineContext,
        onError: ((Throwable) -> Unit)?,
        block: suspend CoroutineScope.() -> Unit,
    ) -> Job,
) {
    private var preferredSubtitleLanguage: String? = null
    private var preferredSubtitleLabel: String? = null
    private var preferredAudioLanguage: String? = null
    private var lastAutoAlignedKey: String? = null
    private var alignJob: Job? = null

    /** Latest timing heard in the video, with the [timingKey] it belongs to. Better than any reference subtitle. */
    private var speechTiming: Pair<String, SpeechTiming>? = null

    /** [timingKey] whose timing the user chose, so it must not change by itself. */
    private var userTimedKey: String? = null

    /** Raw subtitle bodies by URL, filled by the background prefetch and by every successful load. */
    private val rawContentCache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > RAW_CACHE_SIZE
    }

    /** Best Polish subtitle found for each video URL, so a mode switch can select it without a new search. */
    private val polishSubtitleByVideo = mutableMapOf<String, String>()
    private var polishSearchJob: Job? = null
    private var polishSearchVideoUrl: String? = null
    private var selectWhenPolishSearchEnds = false
    private var onPolishSearchNotFound: (() -> Unit)? = null
    private var inFlightRawLoads = 0
    private var searchJob: Job? = null

    /** Timing-only subtitle (see [PlayerState.timingSubtitleContent]) state for the current video. */
    private var timingVideoUrl: String? = null
    private var timingSubtitleUrl: String? = null
    private var timingLoadJob: Job? = null
    private val polishSearchedForTiming = mutableSetOf<String>()

    fun setPreferredAudioLanguage(lang: String?) {
        preferredAudioLanguage = lang
    }

    private fun isPolishAudioTrack(track: PlayerAudioTrack): Boolean {
        val lang = track.language?.lowercase().orEmpty()
        val lbl = track.label.lowercase()
        return lang == "pl" || lang == "pol" || lang.startsWith("pl-") ||
                lbl.contains("polski") || lbl.contains("polish") ||
                lbl.contains("dubbing") || lbl.contains("lektor")
    }

    fun onAudioTracksChanged(tracks: List<PlayerAudioTrack>) {
        val currentState = stateProvider()
        val isResuming = currentState.startPositionMs > 0 || currentState.currentPositionMs > 5000L
        val preferredTrack =
            if (currentState.selectedAudioTrackId == null && preferredAudioLanguage != null) {
                tracks.find {
                    it.language.equals(preferredAudioLanguage, ignoreCase = true) ||
                            it.label.contains(preferredAudioLanguage!!, ignoreCase = true)
                }
            } else {
                null
            }
        val defaultPolishTrack =
            if (!isResuming && currentState.selectedAudioTrackId == null && preferredTrack == null) {
                tracks.find { isPolishAudioTrack(it) }
            } else {
                null
            }
        val selectedId =
            currentState.selectedAudioTrackId?.takeIf { id -> tracks.any { it.id == id } }
                ?: preferredTrack?.id
                ?: defaultPolishTrack?.id

        updateState {
            it.copy(
                audioTracks = tracks,
                selectedAudioTrackId = selectedId,
            )
        }
    }

    fun selectAudioTrack(trackId: String) {
        val selectedTrack = stateProvider().audioTracks.find { it.id == trackId }
        val lang = selectedTrack?.language ?: selectedTrack?.label
        preferredAudioLanguage = lang
        updateState { it.copy(selectedAudioTrackId = trackId) }
        if (lang != null) {
            updateTvShowSettings { it.copy(audioLanguage = lang) }
        }
    }

    private fun timingKey(state: PlayerState = stateProvider()) = "${state.videoUrl}_${state.selectedSubtitleUrl}"

    private fun keepUserTiming() {
        cancelAlignment()
        userTimedKey = timingKey()
    }

    fun onSpeechTimingFound(subtitleUrl: String, timing: SpeechTiming) {
        if (stateProvider().selectedSubtitleUrl != subtitleUrl) return
        speechTiming = timingKey() to timing
        if (userTimedKey != timingKey()) applySpeechTiming()
    }

    /** Uses the timing heard in the video; false when there is none for the current subtitle yet. */
    private fun applySpeechTiming(): Boolean {
        val timing = speechTiming?.takeIf { it.first == timingKey() }?.second ?: return false
        val state = stateProvider()
        val isSameScale = abs(timing.fpsScale - state.subtitleFpsScale) < 0.0001
        if (isSameScale && abs(timing.offsetMs - state.subtitleOffsetMs) < MIN_CORRECTION_MS) return true
        updateState { it.copy(subtitleOffsetMs = timing.offsetMs, subtitleFpsScale = timing.fpsScale) }
        refreshOverlayMenu(null)
        return true
    }

    fun setSubtitleOffset(offsetMs: Int) {
        keepUserTiming()
        updateState { it.copy(subtitleOffsetMs = offsetMs) }
        updateTvShowSettings { it.copy(manualSubtitleOffsetMs = offsetMs) }
        refreshOverlayMenu(null)
    }

    fun adjustSubtitleOffset(deltaMs: Int) {
        val newOffset = stateProvider().subtitleOffsetMs + deltaMs
        setSubtitleOffset(newOffset)
    }

    fun setSubtitleFpsScale(fpsScale: Double) {
        keepUserTiming()
        updateState { it.copy(subtitleFpsScale = fpsScale) }
        refreshOverlayMenu(null)
    }

    fun onEmbeddedTracksDiscovered(embeddedSubtitles: List<Subtitle>) {
        if (embeddedSubtitles.isEmpty()) return
        val current = stateProvider()
        val updated = (current.subtitles + embeddedSubtitles).distinctBy { it.url }
        if (updated.size != current.subtitles.size) {
            updateState { it.copy(subtitles = updated) }
            refreshOverlayMenu(null)
        }
    }

    fun cancelAlignment() {
        alignJob?.cancel()
        alignJob = null
        updateState { it.copy(isAligningSubtitles = false) }
    }

    fun selectSubtitle(subtitleUrl: String?) {
        cancelAlignment()
        val currentState = stateProvider()
        AlignmentTelemetry.instance.breadcrumb(
            "subtitle_selected",
            mapOf(
                "url" to redactUrl(subtitleUrl),
                "label" to (currentState.subtitles + currentState.openSubtitles)
                    .find { it.url == subtitleUrl }?.label,
            ),
        )
        lastAutoAlignedKey = null
        userTimedKey = null
        val selectedSubtitle = (currentState.subtitles + currentState.openSubtitles)
            .find { it.url == subtitleUrl }
        preferredSubtitleLanguage = selectedSubtitle?.language
        preferredSubtitleLabel = selectedSubtitle?.label
        updateState {
            it.copy(
                selectedSubtitleUrl = subtitleUrl,
                rawSubtitleContent = null,
                subtitleOffsetMs = 0,
                subtitleFpsScale = 1.0,
            )
        }
        if (subtitleUrl != null) {
            loadRawSubtitleContent(subtitleUrl)
        } else {
            updateState { it.copy(rawSubtitleContent = null) }
        }
        val videoGroup = extractReleaseGroup(selectedSubtitle?.label.orEmpty())
        val ripSource = detectSourceType(selectedSubtitle?.label.orEmpty())?.name
        updateTvShowSettings {
            it.copy(
                subtitlesEnabled = subtitleUrl != null,
                subtitleLanguage = selectedSubtitle?.language,
                subtitleLabel = selectedSubtitle?.label,
                manualSubtitleOffsetMs = 0,
                preferredSubtitleGroup = videoGroup ?: it.preferredSubtitleGroup,
                preferredRipSource = ripSource ?: it.preferredRipSource,
            )
        }
        refreshOverlayMenu(null)
    }

    fun getPreferredSubtitleUrl(subtitles: List<Subtitle>): String? {
        val lang = preferredSubtitleLanguage ?: return null
        return subtitles.find { it.language == lang && it.label == preferredSubtitleLabel }?.url
            ?: subtitles.find { it.language == lang }?.url
    }

    fun resolveInitialSubtitleUrl(
        subtitles: List<Subtitle>,
        savedSettings: TvShowSourceSettings?,
    ): String? {
        if (savedSettings == null) {
            return getPreferredSubtitleUrl(subtitles)
        }
        return if (savedSettings.subtitlesEnabled) {
            preferredSubtitleLanguage = savedSettings.subtitleLanguage
            preferredSubtitleLabel = savedSettings.subtitleLabel
            subtitleRepository.findMatchingSubtitle(subtitles, savedSettings)
        } else {
            preferredSubtitleLanguage = null
            preferredSubtitleLabel = null
            null
        }
    }

    fun ensurePolishSubtitlesForLektorOrPreference(
        sourceSubtitles: List<Subtitle>,
        selectedSubtitleUrl: String?,
        savedSettings: TvShowSourceSettings? = null,
    ) {
        val currentState = stateProvider()
        val needsPolishSubtitles = currentState.isLektorEnabled ||
                (savedSettings?.subtitlesEnabled == true &&
                        (savedSettings.subtitleLanguage?.lowercase() in setOf("pl", "pol") ||
                                savedSettings.subtitleLabel?.contains(
                                    "pol",
                                    ignoreCase = true,
                                ) == true)) ||
                (savedSettings == null && currentState.selectedSubtitleUrl != null &&
                        preferredSubtitleLanguage?.lowercase() in setOf("pl", "pol"))

        if (!needsPolishSubtitles) return

        val allSubs = sourceSubtitles + currentState.openSubtitles
        val currentSub = allSubs.find { it.url == selectedSubtitleUrl }
        if (currentSub == null || !subtitleRepository.isPolishSubtitle(currentSub)) {
            val existingPolish = allSubs.find { subtitleRepository.isPolishSubtitle(it) }
            if (existingPolish != null) {
                selectSubtitle(existingPolish.url)
            } else {
                downloadPolishSubtitles(savedSettings)
            }
        } else if (currentState.rawSubtitleContent == null && selectedSubtitleUrl != null) {
            loadRawSubtitleContent(selectedSubtitleUrl)
        }
    }

    fun onLektorEnabled() {
        val currentState = stateProvider()
        AlignmentTelemetry.instance.breadcrumb("lektor_enabled")
        val currentSub = (currentState.subtitles + currentState.openSubtitles)
            .find { it.url == currentState.selectedSubtitleUrl }
        if (currentSub != null && subtitleRepository.isPolishSubtitle(currentSub) &&
            currentState.rawSubtitleContent != null
        ) {
            if (currentState.subtitleOffsetMs == 0) autoAlignCurrentSubtitles(silent = true)
            return
        }
        ensurePolishSubtitleSelected(allowAnyLanguage = false)
    }

    /**
     * Finds the best Polish subtitle for the current video. With [select] = false (background prefetch) it is
     * only added to [PlayerState.openSubtitles] and its body cached. A search already running for the same
     * video is joined instead of started again.
     */
    fun downloadPolishSubtitles(
        savedSettings: TvShowSourceSettings? = null,
        select: Boolean = true,
        onNotFound: (() -> Unit)? = null,
    ) {
        val state = stateProvider()
        val detailedMedia = state.detailedMedia ?: return
        val videoUrl = state.videoUrl
        if (polishSearchJob?.isActive == true && polishSearchVideoUrl == videoUrl) {
            if (select) {
                selectWhenPolishSearchEnds = true
                onPolishSearchNotFound = onNotFound
            }
            return
        }
        val currentSource = state.alternativeSources.find { it.url == videoUrl }
        selectWhenPolishSearchEnds = select
        onPolishSearchNotFound = onNotFound
        polishSearchVideoUrl = videoUrl
        updateState { it.copy(isFetchingPolishSubtitles = true) }
        polishSearchJob = launchWork(EmptyCoroutineContext, null) {
            try {
                val result = subtitleRepository.findBestPolishSubtitle(
                    detailedMedia = detailedMedia,
                    videoUrl = videoUrl,
                    videoHeaders = state.videoHeaders,
                    durationMs = stateProvider().duration.takeIf { it > 0 }
                        ?: (detailedMedia.metaInfo?.duration?.inWholeMilliseconds ?: 0L),
                    serverName = currentSource?.serverName,
                    quality = currentSource?.quality,
                    filename = currentSource?.filename,
                    preferredGroup = savedSettings?.preferredSubtitleGroup,
                    preferredSource = savedSettings?.preferredRipSource,
                    isPossiblyIncomplete = { body, duration ->
                        diagnoseSubtitle(body, duration) != null || isLowQualityPolishSubtitle(body)
                    },
                )
                if (stateProvider().detailedMedia != detailedMedia) return@launchWork
                when (result) {
                    is PolishSubtitleSearchResult.Found -> {
                        val subtitle = result.subtitle
                        if (videoUrl != null) polishSubtitleByVideo[videoUrl] = subtitle.url
                        updateState {
                            it.copy(openSubtitles = (it.openSubtitles + subtitle).distinctBy { sub -> sub.url })
                        }
                        if (selectWhenPolishSearchEnds) {
                            selectWhenPolishSearchEnds = false
                            applySubtitleSelection(subtitle.url)
                        } else {
                            cacheRawContent(subtitle.url, isDownloaded = true)
                        }
                    }

                    is PolishSubtitleSearchResult.NotFound -> {
                        if (selectWhenPolishSearchEnds) {
                            selectWhenPolishSearchEnds = false
                            val fallback = onPolishSearchNotFound
                            if (fallback != null) {
                                fallback()
                            } else {
                                val msgRes = if (result.searchFailed) {
                                    R.string.player_subtitle_search_failed
                                } else {
                                    R.string.player_lektor_subtitles_not_found
                                }
                                sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(msgRes)))
                            }
                        }
                    }
                }
            } finally {
                onPolishSearchNotFound = null
                updateState { it.copy(isFetchingPolishSubtitles = false) }
                refreshTimingSubtitle(searchedVideoUrl = videoUrl)
            }
        }
    }

    /**
     * Silently loads a subtitle used only to time the next-episode button (last spoken line), so the button
     * works in original, voice-over and dubbed modes where no subtitle is selected. Only TV shows with a
     * next episode qualify. Polish is searched first, then English or any other available track.
     * Never touches the selected subtitle, so nothing is displayed and Lektor is unaffected.
     */
    fun refreshTimingSubtitle(searchedVideoUrl: String? = null) {
        val state = stateProvider()
        val videoUrl = state.videoUrl
        if (searchedVideoUrl != null) polishSearchedForTiming.add(searchedVideoUrl)
        if (videoUrl != timingVideoUrl) {
            timingLoadJob?.cancel()
            timingVideoUrl = null
            timingSubtitleUrl = null
            if (state.timingSubtitleContent != null) updateState { it.copy(timingSubtitleContent = null) }
        }
        val baseItem = state.detailedMedia?.baseItem ?: return
        if (videoUrl == null || !baseItem.isTvShow || baseItem.isTrailer) return
        if (baseItem.nextEpisodeUrl == null && !needsTimingSubtitle()) return

        val candidates = state.subtitles + state.openSubtitles
        val picked = subtitleRepository.pickTimingSubtitle(candidates)
        val searching = searchedVideoUrl != videoUrl &&
                polishSearchJob?.isActive == true && polishSearchVideoUrl == videoUrl
        if (picked == null || !subtitleRepository.isPolishSubtitle(picked)) {
            if (searching) return // refreshed again when the search ends
            if (polishSearchedForTiming.add(videoUrl)) {
                downloadPolishSubtitles(select = false)
                return
            }
        }
        if (picked == null) return
        if (timingVideoUrl == videoUrl && timingSubtitleUrl == picked.url) return

        val detailedMedia = state.detailedMedia
        timingLoadJob?.cancel()
        timingVideoUrl = videoUrl
        timingSubtitleUrl = picked.url
        val isDownloaded = state.openSubtitles.any { it.url == picked.url }
        val headers = state.videoHeaders
        timingLoadJob = launchWork(Dispatchers.IO, null) {
            val body = cachedRawContent(picked.url) ?: run {
                val result = subtitleRepository.fetchRawSubtitleContent(
                    url = picked.url,
                    isDownloaded = isDownloaded,
                    videoHeaders = headers,
                )
                (result as? RawSubtitleLoadResult.Success)?.body
            }
            val latest = stateProvider()
            if (latest.videoUrl != videoUrl || latest.detailedMedia != detailedMedia) return@launchWork
            if (body != null && body.contains("-->")) {
                synchronized(rawContentCache) { rawContentCache[picked.url] = body }
                updateState { it.copy(timingSubtitleContent = body) }
            } else if (timingSubtitleUrl == picked.url) {
                // Unusable track: allow a different pick on the next refresh.
                timingSubtitleUrl = null
                timingVideoUrl = null
            }
        }
    }

    /**
     * Background prefetch for quick mode switches: finds (or reuses an embedded) Polish subtitle for the current
     * video and caches its body, without selecting it. Runs once per video URL.
     */
    fun prefetchPolishSubtitles(savedSettings: TvShowSourceSettings? = null) {
        val state = stateProvider()
        val videoUrl = state.videoUrl ?: return
        if (state.detailedMedia == null) return
        if (polishSubtitleByVideo.containsKey(videoUrl)) return
        val embedded = state.subtitles.find { subtitleRepository.isPolishSubtitle(it) }
        if (embedded != null) {
            polishSubtitleByVideo[videoUrl] = embedded.url
            cacheRawContent(embedded.url, isDownloaded = false)
            return
        }
        if (polishSearchJob?.isActive == true && polishSearchVideoUrl == videoUrl) return
        downloadPolishSubtitles(savedSettings = savedSettings, select = false)
    }

    /**
     * Selects the best Polish subtitle for the current video: prefetched, embedded or downloaded, in that order.
     * When none exists and [allowAnyLanguage] is set, the first available subtitle is used.
     */
    fun ensurePolishSubtitleSelected(allowAnyLanguage: Boolean) {
        val state = stateProvider()
        val allSubs = state.subtitles + state.openSubtitles
        val current = allSubs.find { it.url == state.selectedSubtitleUrl }
        if (current != null && subtitleRepository.isPolishSubtitle(current)) {
            if (state.rawSubtitleContent == null) loadRawSubtitleContent(current.url)
            return
        }
        val prefetched = state.videoUrl?.let { polishSubtitleByVideo[it] }?.takeIf { url -> allSubs.any { it.url == url } }
        val target = prefetched ?: allSubs.find { subtitleRepository.isPolishSubtitle(it) }?.url
        if (target != null) {
            selectSubtitle(target)
            return
        }
        val anyLanguage = if (allowAnyLanguage) allSubs.firstOrNull()?.url else null
        downloadPolishSubtitles(onNotFound = anyLanguage?.let { url -> { selectSubtitle(url) } })
    }

    fun clearSubtitleSelection() {
        if (stateProvider().selectedSubtitleUrl != null) selectSubtitle(null)
    }

    private fun applySubtitleSelection(url: String) {
        updateState {
            // The timing of another subtitle says nothing about this one.
            val isReplacement = it.selectedSubtitleUrl != null && it.selectedSubtitleUrl != url
            it.copy(
                selectedSubtitleUrl = url,
                rawSubtitleContent = null,
                subtitleOffsetMs = if (isReplacement) 0 else it.subtitleOffsetMs,
                subtitleFpsScale = if (isReplacement) 1.0 else it.subtitleFpsScale,
            )
        }
        loadRawSubtitleContent(url)
    }

    private fun cacheRawContent(url: String, isDownloaded: Boolean) {
        if (rawContentCache.containsKey(url)) return
        val headers = stateProvider().videoHeaders
        launchWork(Dispatchers.IO, null) {
            val result = subtitleRepository.fetchRawSubtitleContent(
                url = url,
                isDownloaded = isDownloaded,
                videoHeaders = headers,
            )
            if (result is RawSubtitleLoadResult.Success && result.body.contains("-->")) {
                synchronized(rawContentCache) { rawContentCache[url] = result.body }
            }
        }
    }

    internal fun cachedRawContent(url: String): String? = synchronized(rawContentCache) { rawContentCache[url] }

    fun searchSubtitles(language: String) {
        val detailedMedia = stateProvider().detailedMedia ?: return
        searchJob?.cancel()
        updateState { it.copy(searchingSubtitleLanguage = language) }
        refreshOverlayMenu(null)
        searchJob = launchWork(
            EmptyCoroutineContext,
            { error ->
                endSearch(language)
                Diag.e("Subtitles", "Subtitle search failed", error)
                sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_search_failed)))
            },
        ) {
            val currentSource =
                stateProvider().alternativeSources.find { it.url == stateProvider().videoUrl }
            val (allCandidates, openSubs) = subtitleRepository.searchCandidates(
                detailedMedia = detailedMedia,
                language = language,
                videoUrl = stateProvider().videoUrl,
                videoHeaders = stateProvider().videoHeaders,
                serverName = currentSource?.serverName,
                quality = currentSource?.quality,
                filename = currentSource?.filename,
            )

            if (stateProvider().detailedMedia != detailedMedia) {
                endSearch(language)
                return@launchWork
            }
            updateState {
                it.copy(
                    subtitleCandidates = allCandidates,
                    openSubtitleCandidates = openSubs,
                    searchedSubtitleLanguage = language,
                )
            }
            endSearch(language)

            if (allCandidates.isEmpty()) {
                sendEffect(
                    PlayerEffect.ShowToast(
                        TextValue.StringResource(R.string.player_no_subtitles_found, language),
                    ),
                )
            }
        }
    }

    private fun endSearch(language: String) {
        updateState {
            if (it.searchingSubtitleLanguage == language) it.copy(searchingSubtitleLanguage = null) else it
        }
        refreshOverlayMenu(null)
    }

    fun downloadSubtitle(candidate: SubtitleCandidate) {
        val detailedMedia = stateProvider().detailedMedia ?: return
        launchWork(
            EmptyCoroutineContext,
            { error ->
                Diag.e("Subtitles", "Subtitle download failed", error)
                sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_download_failed)))
            },
        ) {
            val subtitle = subtitleRepository.downloadCandidate(candidate) ?: return@launchWork
            if (stateProvider().detailedMedia != detailedMedia) return@launchWork
            updateState {
                it.copy(openSubtitles = (it.openSubtitles + subtitle).distinctBy { sub -> sub.url })
            }
            selectSubtitle(subtitle.url)
        }
    }

    fun downloadOpenSubtitle(candidate: OpenSubtitleCandidate) {
        val detailedMedia = stateProvider().detailedMedia ?: return
        launchWork(
            EmptyCoroutineContext,
            { error ->
                Diag.e("Subtitles", "OpenSubtitles download failed", error)
                sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_download_failed)))
            },
        ) {
            val subtitle = subtitleRepository.downloadOpenSubtitle(candidate)
            if (stateProvider().detailedMedia != detailedMedia) return@launchWork
            updateState {
                it.copy(openSubtitles = (it.openSubtitles + subtitle).distinctBy { sub -> sub.url })
            }
            selectSubtitle(subtitle.url)
        }
    }

    fun loadRawSubtitleContent(url: String) {
        inFlightRawLoads++
        updateState { it.copy(isLoadingSubtitleContent = true) }
        launchWork(Dispatchers.IO, null) {
            try {
                loadRawSubtitleContentInternal(url)
            } finally {
                withContext(Dispatchers.Main.immediate) {
                    inFlightRawLoads = (inFlightRawLoads - 1).coerceAtLeast(0)
                    if (inFlightRawLoads == 0) updateState { it.copy(isLoadingSubtitleContent = false) }
                }
            }
        }
    }

    private suspend fun loadRawSubtitleContentInternal(url: String) {
        run {
            val currentState = stateProvider()
            val isDownloaded = currentState.openSubtitles.any { it.url == url }
            val cached = cachedRawContent(url)
            when (
                val result = if (cached != null) {
                    RawSubtitleLoadResult.Success(cached)
                } else {
                    subtitleRepository.fetchRawSubtitleContent(
                        url = url,
                        isDownloaded = isDownloaded,
                        videoHeaders = currentState.videoHeaders,
                    )
                }
            ) {
                is RawSubtitleLoadResult.Success -> {
                    val body = result.body
                    if (body.contains("-->")) synchronized(rawContentCache) { rawContentCache[url] = body }
                    val latest = stateProvider()
                    if (latest.selectedSubtitleUrl != url) return
                    val checkableFormat = url.contains(".srt", ignoreCase = true) ||
                            url.contains(".vtt", ignoreCase = true)
                    if (latest.openSubtitles.any { it.url == url } && checkableFormat) {
                        val message = when (diagnoseSubtitle(body, latest.duration)) {
                            SubtitleWarning.UNREADABLE -> R.string.player_subtitle_unreadable
                            SubtitleWarning.POSSIBLY_INCOMPLETE -> R.string.player_subtitle_incomplete
                            null -> null
                        }
                        if (message != null) {
                            sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(message)))
                        }
                    }
                    if (body.contains("-->")) {
                        updateState {
                            if (it.selectedSubtitleUrl == url) it.copy(rawSubtitleContent = body) else it
                        }
                        if (stateProvider().subtitleOffsetMs == 0) {
                            autoAlignCurrentSubtitles(silent = true)
                        }
                    } else {
                        Diag.w("Subtitles", "Subtitle content did not contain timestamps")
                    }
                }

                is RawSubtitleLoadResult.Failed -> {
                    AlignmentTelemetry.instance.breadcrumb(
                        "raw_subtitle_load_failed",
                        mapOf("url" to redactUrl(url)),
                    )
                    val latest = stateProvider()
                    if (latest.selectedSubtitleUrl == url &&
                        latest.openSubtitles.any { it.url == url }
                    ) {
                        sendEffect(
                            PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_download_failed)),
                        )
                    }
                }
            }
        }
    }

    fun autoAlignCurrentSubtitles(silent: Boolean = false) {
        val currentState = stateProvider()
        val detailedMedia = currentState.detailedMedia ?: return
        val currentSubUrl = currentState.selectedSubtitleUrl
        if (currentSubUrl == null) {
            if (!silent) {
                sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitles_off)))
            }
            return
        }

        val alignKey = "${currentState.videoUrl}_$currentSubUrl"
        if (silent && (lastAutoAlignedKey == alignKey || userTimedKey == alignKey || applySpeechTiming())) {
            return
        }

        val telemetry = AlignmentTelemetry.instance
        val currentSource = currentState.alternativeSources.find { it.url == currentState.videoUrl }
        val attemptData = mutableMapOf<String, String?>(
            "provider" to currentSource?.serverName?.takeIf { it.isNotBlank() },
            "host" to redactUrl(currentState.videoUrl),
            "trigger" to if (silent) "auto" else "manual",
            "tmdbId" to detailedMedia.tmdbId?.toString(),
            "season" to detailedMedia.baseItem.seasonNumber?.toString(),
            "episode" to detailedMedia.baseItem.episodeNumber?.toString(),
            "streamSubtitles" to currentState.subtitles.size.toString(),
        )
        telemetry.breadcrumb("alignment_start", attemptData)

        updateState { it.copy(isAligningSubtitles = true) }
        refreshOverlayMenu(null)

        alignJob?.cancel()
        alignJob = launchWork(
            Dispatchers.Default,
            { error ->
                Log.e("Subtitles", "Auto-alignment failed", error)
                telemetry.captureError(error, attemptData)
                updateState { it.copy(isAligningSubtitles = false) }
                refreshOverlayMenu(null)
                if (!silent) {
                    sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_alignment_failed)))
                }
            },
        ) {
            try {
                // Ensure current raw subtitle is loaded
                var currentRaw = stateProvider().rawSubtitleContent
                if (currentRaw.isNullOrBlank() || !currentRaw.contains("-->")) {
                    val isDownloaded = stateProvider().openSubtitles.any { it.url == currentSubUrl }
                    val loadResult = subtitleRepository.fetchRawSubtitleContent(
                        url = currentSubUrl,
                        isDownloaded = isDownloaded,
                        videoHeaders = stateProvider().videoHeaders,
                    )
                    if (loadResult is RawSubtitleLoadResult.Success && loadResult.body.contains("-->")) {
                        currentRaw = loadResult.body
                        updateState { it.copy(rawSubtitleContent = currentRaw) }
                    }
                }

                if (currentRaw.isNullOrBlank() || !currentRaw.contains("-->")) {
                    telemetry.captureAttempt(AlignmentOutcome.NO_SUBTITLE_CONTENT, attemptData)
                    if (!silent) {
                        sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_alignment_failed)))
                    }
                    return@launchWork
                }

                // 1. Try finding an alternative track in the video's stream subtitles (NEVER from openSubtitles)
                val streamAlternatives = currentState.subtitles.filter { it.url != currentSubUrl }
                val preferredRef = streamAlternatives.find {
                    it.language.lowercase() in setOf("en", "eng") ||
                            it.label.contains("ang", ignoreCase = true) ||
                            it.label.contains("eng", ignoreCase = true)
                } ?: streamAlternatives.firstOrNull()

                var refBody: String? = null
                if (preferredRef != null) {
                    val refResult = subtitleRepository.fetchRawSubtitleContent(
                        url = preferredRef.url,
                        isDownloaded = false,
                        videoHeaders = currentState.videoHeaders,
                    )
                    refBody = (refResult as? RawSubtitleLoadResult.Success)?.body
                    telemetry.breadcrumb(
                        "stream_reference_loaded",
                        mapOf("ok" to (refBody?.contains("-->") == true).toString()),
                    )
                }
                var referenceSource = if (refBody?.contains("-->") == true) "stream" else null

                // 2. If no stream reference track, fetch English reference from OpenSubtitles for the video release
                if (refBody.isNullOrBlank() || !refBody.contains("-->")) {
                    val currentSub =
                        (currentState.subtitles + currentState.openSubtitles).find { it.url == currentSubUrl }
                    val referenceResult = subtitleRepository.findReferenceSubtitleForAlignment(
                        detailedMedia = detailedMedia,
                        videoUrl = currentState.videoUrl,
                        videoHeaders = currentState.videoHeaders,
                        serverName = currentSource?.serverName,
                        quality = currentSource?.quality,
                        filename = currentSource?.filename,
                        durationMs = currentState.duration.takeIf { it > 0 }
                            ?: (detailedMedia.metaInfo?.duration?.inWholeMilliseconds ?: 0L),
                        currentTargetSubtitleLabel = currentSub?.label,
                    )
                    when (referenceResult) {
                        is ReferenceResult.Found -> {
                            refBody = referenceResult.body
                            referenceSource = "opensubtitles"
                        }

                        is ReferenceResult.Error -> {
                            Log.w("Subtitles", "Reference lookup failed at ${referenceResult.step}", referenceResult.cause)
                            telemetry.captureError(
                                referenceResult.cause,
                                attemptData + ("step" to referenceResult.step),
                            )
                            telemetry.captureAttempt(
                                AlignmentOutcome.SEARCH_ERROR,
                                attemptData + ("step" to referenceResult.step),
                            )
                            if (!silent) {
                                sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_alignment_search_failed)))
                            }
                            return@launchWork
                        }

                        ReferenceResult.NotFound -> Unit
                    }
                }

                if (refBody.isNullOrBlank() || !refBody.contains("-->")) {
                    telemetry.captureAttempt(AlignmentOutcome.NO_REFERENCE, attemptData)
                    if (!silent) {
                        sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_alignment_low_confidence)))
                    }
                    return@launchWork
                }
                attemptData["reference_source"] = referenceSource

                val alignment = withContext(Dispatchers.Default) {
                    val refCues = SrtParser.parse(refBody, normalizePolish = false)
                    val currentCues = SrtParser.parse(currentRaw, normalizePolish = false)
                    SubtitleTrackAligner.align(referenceCues = refCues, targetCues = currentCues)
                }

                if (alignment == null || alignment.confidence < 0.2) {
                    telemetry.captureAttempt(
                        AlignmentOutcome.LOW_CONFIDENCE,
                        attemptData + ("confidence" to alignment?.confidence?.toString()),
                    )
                    if (!silent) {
                        sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_alignment_low_confidence)))
                    }
                    return@launchWork
                }

                telemetry.captureAttempt(
                    AlignmentOutcome.SUCCESS,
                    attemptData + mapOf(
                        "confidence" to alignment.confidence.toString(),
                        "offsetMs" to alignment.bestOffsetMs.toString(),
                        "fpsRatio" to alignment.bestFpsRatio.toString(),
                    ),
                )
                lastAutoAlignedKey = alignKey
                if (!applySpeechTiming()) {
                    updateState {
                        it.copy(
                            subtitleOffsetMs = alignment.bestOffsetMs,
                            subtitleFpsScale = alignment.bestFpsRatio,
                        )
                    }
                }
            } catch (e: CancellationException) {
                telemetry.breadcrumb("alignment_cancelled", attemptData)
                throw e
            } finally {
                updateState { it.copy(isAligningSubtitles = false) }
                refreshOverlayMenu(null)
            }
        }
    }

    /**
     * Used by the "auto align" button: returns to the timing heard in the video. Before there is one, forgets
     * the previous result, the cached raw subtitle and the cached reference subtitle, so every step runs
     * again. Ignored while an alignment is running.
     */
    fun retryAlignment() {
        if (stateProvider().isAligningSubtitles) return
        AlignmentTelemetry.instance.breadcrumb("alignment_retry_pressed")
        lastAutoAlignedKey = null
        userTimedKey = null
        if (applySpeechTiming()) return
        stateProvider().selectedSubtitleUrl?.let { url ->
            synchronized(rawContentCache) { rawContentCache.remove(url) }
        }
        updateState { it.copy(rawSubtitleContent = null) }
        subtitleRepository.clearReferenceCache()
        autoAlignCurrentSubtitles(silent = false)
    }

    fun autoAlignSubtitles(referenceSubtitleUrl: String) {
        val currentState = stateProvider()
        val currentSubUrl = currentState.selectedSubtitleUrl ?: return
        updateState { it.copy(isAligningSubtitles = true) }
        refreshOverlayMenu(null)

        alignJob?.cancel()
        alignJob = launchWork(
            Dispatchers.Default,
            { error ->
                Diag.e("Subtitles", "Subtitle alignment failed", error)
                updateState { it.copy(isAligningSubtitles = false) }
                refreshOverlayMenu(null)
                sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_alignment_failed)))
            },
        ) {
            try {
                var currentRaw = stateProvider().rawSubtitleContent
                if (currentRaw.isNullOrBlank() || !currentRaw.contains("-->")) {
                    val isDownloaded = stateProvider().openSubtitles.any { it.url == currentSubUrl }
                    val loadResult = subtitleRepository.fetchRawSubtitleContent(
                        url = currentSubUrl,
                        isDownloaded = isDownloaded,
                        videoHeaders = stateProvider().videoHeaders,
                    )
                    if (loadResult is RawSubtitleLoadResult.Success && loadResult.body.contains("-->")) {
                        currentRaw = loadResult.body
                        updateState { it.copy(rawSubtitleContent = currentRaw) }
                    }
                }

                if (currentRaw.isNullOrBlank() || !currentRaw.contains("-->")) {
                    sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_alignment_failed)))
                    return@launchWork
                }

                val isDownloaded = currentState.openSubtitles.any { it.url == referenceSubtitleUrl }
                val refResult = subtitleRepository.fetchRawSubtitleContent(
                    url = referenceSubtitleUrl,
                    isDownloaded = isDownloaded,
                    videoHeaders = currentState.videoHeaders,
                )
                val refBody = (refResult as? RawSubtitleLoadResult.Success)?.body
                if (refBody.isNullOrBlank() || !refBody.contains("-->")) {
                    sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_alignment_failed)))
                    return@launchWork
                }

                val alignment = withContext(Dispatchers.Default) {
                    val refCues = SrtParser.parse(refBody, normalizePolish = false)
                    val currentCues = SrtParser.parse(currentRaw, normalizePolish = false)
                    SubtitleTrackAligner.align(referenceCues = refCues, targetCues = currentCues)
                }

                if (alignment == null || alignment.confidence < 0.2) {
                    sendEffect(PlayerEffect.ShowToast(TextValue.StringResource(R.string.player_subtitle_alignment_low_confidence)))
                    return@launchWork
                }

                userTimedKey = timingKey()
                updateState {
                    it.copy(
                        subtitleOffsetMs = alignment.bestOffsetMs,
                        subtitleFpsScale = alignment.bestFpsRatio,
                    )
                }
            } finally {
                updateState { it.copy(isAligningSubtitles = false) }
                refreshOverlayMenu(null)
            }
        }
    }
}

private const val RAW_CACHE_SIZE = 8

/** Smaller corrections are not noticeable. */
private const val MIN_CORRECTION_MS = 150
