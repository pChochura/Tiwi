package com.pointlessapps.filman.ui.player

import app.cash.turbine.test
import com.pointlessapps.filman.data.api.OpenSubtitleCandidate
import com.pointlessapps.filman.data.api.OpenSubtitlesClient
import com.pointlessapps.filman.data.api.OpenSubtitlesDownloadResponse
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.api.VideoHasher
import com.pointlessapps.filman.data.api.VideoUrlResolver
import com.pointlessapps.filman.data.api.WyzieSubsClient
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.SettingsConstants
import com.pointlessapps.filman.data.local.SettingsManager
import com.pointlessapps.filman.data.local.TvShowSettingsManager
import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.model.SubtitleStylePreferences
import com.pointlessapps.filman.player.lektor.engine.LektorVoiceTester
import com.pointlessapps.filman.ui.core.TextValue
import com.pointlessapps.filman.utils.MainDispatcherRule
import io.mockk.coEvery
import kotlin.time.Duration.Companion.minutes
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val youtubeSearchService = mockk<com.pointlessapps.filman.data.api.YoutubeSearchService>()
    private val repository: TiwiRepository = mockk(relaxed = true)
    private val videoUrlResolver: VideoUrlResolver = mockk(relaxed = true)
    private val settingsManager: SettingsManager = mockk()
    private val tvShowSettingsManager: TvShowSettingsManager = mockk(relaxed = true)
    private val progressManager: ProgressManager = mockk(relaxed = true)
    private val openSubtitlesClient: OpenSubtitlesClient = mockk(relaxed = true)
    private val wyzieSubsClient: WyzieSubsClient = mockk(relaxed = true)
    private val openSubtitlesHasher: VideoHasher = mockk(relaxed = true)

    private fun createViewModel(isLektorEnabled: Boolean = false): PlayerViewModel {
        every { progressManager.progressItemsFlow } returns MutableStateFlow(emptyList())
        every { settingsManager.subtitleStylePreferencesFlow } returns MutableStateFlow(
            SubtitleStylePreferences(),
        )
        every { settingsManager.initialAppearanceTypeFlow } returns MutableStateFlow(
            SettingsConstants.NextEpisodeAppearance.SHOW,
        )
        every { settingsManager.initialAppearanceOffsetFlow } returns MutableStateFlow(2L)
        every { settingsManager.secondaryAppearanceTypeFlow } returns MutableStateFlow(
            SettingsConstants.NextEpisodeAppearance.SHOW_IN_OVERLAY,
        )
        every { settingsManager.secondaryAppearanceOffsetFlow } returns MutableStateFlow(15L)
        every { settingsManager.secondaryTimerAmountFlow } returns MutableStateFlow(10L)
        every { settingsManager.autoPlayNextFlow } returns MutableStateFlow(true)
        every { settingsManager.preferredQualityFlow } returns MutableStateFlow("1080p")
        every { settingsManager.isLektorEnabled } returns MutableStateFlow(isLektorEnabled)
        every { settingsManager.volumeNormalizationEnabled } returns MutableStateFlow(false)
        every { settingsManager.contentRulesFlow } returns MutableStateFlow(com.pointlessapps.filman.data.model.ContentRulesPreferences())
        every { settingsManager.lektorHideSubtitles } returns MutableStateFlow(false)
        every { settingsManager.lektorVoiceId } returns MutableStateFlow("meski")
        every { settingsManager.lektorDuckingVolume } returns MutableStateFlow(1.0f)
        every { settingsManager.lektorTimingOffsetMs } returns MutableStateFlow(-500)
        every { settingsManager.lektorEdgeRate } returns MutableStateFlow("+10%")
        every { settingsManager.lektorEdgePitch } returns MutableStateFlow("+0Hz")
        every { settingsManager.lektorEdgeVolume } returns MutableStateFlow("+0%")
        every { settingsManager.lektorEdgeCalmMode } returns MutableStateFlow(true)

        com.pointlessapps.filman.ui.player.PlayerDispatchers.compute = kotlinx.coroutines.Dispatchers.Main
        return PlayerViewModel(
            repository = repository,
            videoUrlResolver = videoUrlResolver,
            settingsManager = settingsManager,
            tvShowSettingsManager = tvShowSettingsManager,
            progressManager = progressManager,
            youtubeSearchService = youtubeSearchService,
        ).apply {
            this.openSubtitlesClient = this@PlayerViewModelTest.openSubtitlesClient
            this.wyzieSubsClient = this@PlayerViewModelTest.wyzieSubsClient
            this.openSubtitlesHasher = this@PlayerViewModelTest.openSubtitlesHasher
        }
    }

    @Test
    fun `volume matching selection updates state and is persisted`() = runTest {
        every { settingsManager.setVolumeNormalizationEnabled(true) } returns Unit
        every { videoUrlResolver.settingsManager } returns settingsManager
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        viewModel.onEvent(PlayerEvent.SetVolumeNormalization(true))

        assertTrue(viewModel.state.value.volumeNormalizationEnabled)
        verify { settingsManager.setVolumeNormalizationEnabled(true) }
    }

    @Test
    fun `voice only preference updates state and is persisted`() = runTest {
        every { settingsManager.setLektorHideSubtitles(true) } returns Unit
        every { videoUrlResolver.settingsManager } returns settingsManager
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        assertTrue(viewModel.state.value.showSubtitles)
        viewModel.onEvent(PlayerEvent.SetLektorHideSubtitles(true))

        assertTrue(viewModel.state.value.lektorHideSubtitles)
        assertTrue(viewModel.state.value.showSubtitles)
        verify { settingsManager.setLektorHideSubtitles(true) }
    }

    @Test
    fun `edge tts voice options update state and are persisted`() = runTest {
        every { settingsManager.setLektorEdgeRate("+25%") } returns Unit
        every { settingsManager.setLektorEdgePitch("-10Hz") } returns Unit
        every { settingsManager.setLektorEdgeVolume("+15%") } returns Unit
        every { settingsManager.setLektorEdgeCalmMode(false) } returns Unit
        every { videoUrlResolver.settingsManager } returns settingsManager
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        viewModel.onEvent(PlayerEvent.SetLektorEdgeRate("+25%"))
        assertEquals("+25%", viewModel.state.value.lektorEdgeRate)
        verify { settingsManager.setLektorEdgeRate("+25%") }

        viewModel.onEvent(PlayerEvent.SetLektorEdgePitch("-10Hz"))
        assertEquals("-10Hz", viewModel.state.value.lektorEdgePitch)
        verify { settingsManager.setLektorEdgePitch("-10Hz") }

        viewModel.onEvent(PlayerEvent.SetLektorEdgeVolume("+15%"))
        assertEquals("+15%", viewModel.state.value.lektorEdgeVolume)
        verify { settingsManager.setLektorEdgeVolume("+15%") }

        viewModel.onEvent(PlayerEvent.SetLektorEdgeCalmMode(false))
        assertEquals(false, viewModel.state.value.lektorEdgeCalmMode)
        verify { settingsManager.setLektorEdgeCalmMode(false) }
    }

    @Test
    fun `Initialize handles null detailedMedia correctly`() = runTest {
        val testUrl = "123"

        coEvery { repository.getMediaDetails(testUrl) } returns null

        val viewModel = createViewModel()

        viewModel.state.test {
            awaitItem() // Initial state

            viewModel.onEvent(PlayerEvent.LoadDetails(testUrl))

            var state = awaitItem()
            if (state.shared.isLoading) {
                state = awaitItem()
            }

            assertEquals(
                com.pointlessapps.filman.core.ui.R.string.error_media_not_found,
                (state.shared.errorMessage as TextValue.StringResource).resId,
            )

            cancelAndIgnoreRemainingEvents()
        }

    }

    @Test
    fun `resume waits for stored progress and retains position when switching providers`() =
        runTest {
            val url = "movie_123"
            val movie = MovieItem(url = url, titlePl = "Movie", posterUrl = "")
            val details = DetailedMedia(baseItem = movie)
            val first =
                ExtractedVideo(url = "https://first.example/video", sourceWebsite = "stream_api")
            val second =
                ExtractedVideo(url = "https://second.example/video", sourceWebsite = "stream_api")
            val storedProgress = CompletableDeferred<ProgressItem?>()
            coEvery { progressManager.getProgressForUrlWhenLoaded(url) } coAnswers { storedProgress.await() }
            coEvery { repository.getMediaDetails(url) } returns details
            coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(first, second)
            every { videoUrlResolver.findBest(any(), any()) } returns first
            coEvery { repository.getLinks(url, false, any()) } returns null

            val viewModel = createViewModel()
            viewModel.onEvent(PlayerEvent.LoadDetails(url))
            testScheduler.runCurrent()
            assertTrue(viewModel.state.value.shared.isLoading)
            storedProgress.complete(
                ProgressItem.InProgress(
                    url = url, parentUrl = url, progressMs = 120_000, progressPercentage = 0.3f,
                ),
            )
            testScheduler.runCurrent()

            assertEquals(120_000L, viewModel.state.value.startPositionMs)
            assertEquals(120_000L, viewModel.state.value.currentPositionMs)
            verify { progressManager.saveProgress(movie, 120_000L, 0L) }

            viewModel.onEvent(PlayerEvent.CurrentPositionChanged(135_000))
            viewModel.onEvent(PlayerEvent.DurationProvided(400_000))
            viewModel.onEvent(PlayerEvent.ChangeVideoSource(second))
            assertEquals(second.url, viewModel.state.value.videoUrl)
            assertEquals(135_000L, viewModel.state.value.startPositionMs)
            assertEquals(135_000L, viewModel.state.value.currentPositionMs)
            assertEquals(0L, viewModel.state.value.duration)

            viewModel.onEvent(PlayerEvent.ChangeVideoSource(first))
            assertEquals(first.url, viewModel.state.value.videoUrl)
            assertEquals(135_000L, viewModel.state.value.startPositionMs)
        }

    @Test
    fun `source failure retains saved position`() = runTest {
        val url = "movie_123"
        val movie = MovieItem(url = url, titlePl = "Movie", posterUrl = "")
        val details = DetailedMedia(baseItem = movie)
        val primary =
            ExtractedVideo(url = "https://primary.example/video", sourceWebsite = "stream_api")
        val fallback =
            ExtractedVideo(url = "https://fallback.example/video", sourceWebsite = "stream_api")
        coEvery { progressManager.getProgressForUrlWhenLoaded(url) } returns
                ProgressItem.InProgress(
                    url = url,
                    parentUrl = url,
                    progressMs = 120_000,
                    progressPercentage = 0.3f,
                )
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(primary, fallback)
        every { videoUrlResolver.findBest(any(), any()) } returns primary
        every { videoUrlResolver.getAlternativeUrls(details) } returns listOf(primary, fallback)
        coEvery { repository.getLinks(url, false, any()) } returns null

        val viewModel = createViewModel()
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()

        assertEquals(primary.url, viewModel.state.value.videoUrl)
        assertEquals(120_000L, viewModel.state.value.startPositionMs)
        viewModel.onEvent(PlayerEvent.SaveProgress(url, viewModel.state.value.currentPositionMs))
        verify(atLeast = 1) { progressManager.saveProgress(movie, 120_000L, 0L) }

        viewModel.onEvent(PlayerEvent.PlayerError)
        assertEquals(fallback.url, viewModel.state.value.videoUrl)
        assertEquals(120_000L, viewModel.state.value.startPositionMs)
    }

    @Test
    fun `lost connection shows an error and retry reloads the video`() = runTest {
        val url = "movie_offline"
        val movie = MovieItem(url = url, titlePl = "Movie", posterUrl = "")
        val details = DetailedMedia(baseItem = movie)
        val video = ExtractedVideo(url = "https://first.example/video", sourceWebsite = "stream_api")
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(video)
        every { videoUrlResolver.findBest(any(), any()) } returns video
        coEvery { repository.getLinks(url, false, any()) } returns null

        val viewModel = createViewModel()
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        assertEquals(video.url, viewModel.state.value.videoUrl)

        viewModel.onEvent(PlayerEvent.ConnectionLost)
        assertTrue(viewModel.state.value.isConnectionLost)
        assertEquals(false, viewModel.state.value.isPlaying)
        assertTrue(viewModel.state.value.shared.errorMessage != null)
        assertEquals(emptySet<String>(), viewModel.state.value.failedUrls)

        viewModel.onEvent(PlayerEvent.RetryAfterConnectionLoss)
        testScheduler.runCurrent()

        assertEquals(false, viewModel.state.value.isConnectionLost)
        assertNull(viewModel.state.value.shared.errorMessage)
        assertEquals(video.url, viewModel.state.value.videoUrl)
    }

    @Test
    fun `seek made while the source loads replaces the saved position`() = runTest {
        val url = "movie_seek_loading"
        val movie = MovieItem(url = url, titlePl = "Movie", posterUrl = "")
        val details = DetailedMedia(baseItem = movie)
        val first = ExtractedVideo(url = "https://first.example/video", sourceWebsite = "stream_api")
        val second = ExtractedVideo(url = "https://second.example/video", sourceWebsite = "stream_api")
        coEvery { progressManager.getProgressForUrlWhenLoaded(url) } returns
                ProgressItem.InProgress(url = url, parentUrl = url, progressMs = 120_000, progressPercentage = 0.3f)
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(first, second)
        every { videoUrlResolver.findBest(any(), any()) } returns first
        coEvery { repository.getLinks(url, false, any()) } returns null

        val viewModel = createViewModel()
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        assertEquals(120_000L, viewModel.state.value.startPositionMs)

        viewModel.onEvent(PlayerEvent.SeekCommitted(fromMs = 120_000, toMs = 30_000))
        viewModel.onEvent(PlayerEvent.ChangeVideoSource(second))

        assertEquals(30_000L, viewModel.state.value.startPositionMs)
    }

    @Test
    fun `switching source when currentPosition is zero retains startPositionMs`() = runTest {
        val url = "movie_123"
        val movie = MovieItem(url = url, titlePl = "Movie", posterUrl = "")
        val details = DetailedMedia(baseItem = movie)
        val first =
            ExtractedVideo(url = "https://first.example/video", sourceWebsite = "stream_api")
        val second =
            ExtractedVideo(url = "https://second.example/video", sourceWebsite = "stream_api")
        coEvery { progressManager.getProgressForUrlWhenLoaded(url) } returns
                ProgressItem.InProgress(
                    url = url,
                    parentUrl = url,
                    progressMs = 120_000,
                    progressPercentage = 0.3f,
                )
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(first, second)
        every { videoUrlResolver.findBest(any(), any()) } returns first
        coEvery { repository.getLinks(url, false, any()) } returns null

        val viewModel = createViewModel()
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()

        assertEquals(120_000L, viewModel.state.value.startPositionMs)
        viewModel.onEvent(PlayerEvent.CurrentPositionChanged(0))
        viewModel.onEvent(PlayerEvent.ChangeVideoSource(second))

        assertEquals(second.url, viewModel.state.value.videoUrl)
        assertEquals(120_000L, viewModel.state.value.startPositionMs)
    }

    @Test
    fun `default audio track selects Polish on fresh playback and preserves on resume`() = runTest {
        val url = "movie_fresh"
        val movie = MovieItem(url = url, titlePl = "Movie", posterUrl = "")
        val details = DetailedMedia(baseItem = movie)
        val video = ExtractedVideo(url = "https://example.test/video", sourceWebsite = "stream_api")
        coEvery { progressManager.getProgressForUrlWhenLoaded(url) } returns null
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(video)
        every { videoUrlResolver.findBest(any(), any()) } returns video
        coEvery { repository.getLinks(url, false, any()) } returns null

        val viewModel = createViewModel()
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()

        val enTrack = PlayerAudioTrack(id = "1", label = "English", language = "en")
        val plTrack = PlayerAudioTrack(id = "2", label = "Polski", language = "pl")

        // Fresh playback: default should select Polish track
        viewModel.onEvent(PlayerEvent.AudioTracksChanged(listOf(enTrack, plTrack)))
        assertEquals("2", viewModel.state.value.selectedAudioTrackId)

        // Resumed playback: should not force Polish
        val resumedVm = createViewModel()
        coEvery { progressManager.getProgressForUrlWhenLoaded("movie_resumed") } returns
                ProgressItem.InProgress(
                    url = "movie_resumed",
                    parentUrl = "movie_resumed",
                    progressMs = 90_000,
                    progressPercentage = 0.2f,
                )
        coEvery { repository.getMediaDetails("movie_resumed") } returns details
        coEvery { videoUrlResolver.resolveAll("movie_resumed", details) } returns listOf(video)
        every { videoUrlResolver.findBest(any(), any()) } returns video
        coEvery { repository.getLinks("movie_resumed", false, any()) } returns null

        resumedVm.onEvent(PlayerEvent.LoadDetails("movie_resumed"))
        testScheduler.runCurrent()

        resumedVm.onEvent(PlayerEvent.AudioTracksChanged(listOf(enTrack, plTrack)))
        assertEquals(null, resumedVm.state.value.selectedAudioTrackId)
    }

    @Test
    fun `failed sources can be selected again after all automatic fallbacks fail`() = runTest {
        val url = "movie_123"
        val details =
            DetailedMedia(baseItem = MovieItem(url = url, titlePl = "Movie", posterUrl = ""))
        val first = ExtractedVideo(url = "https://example.test/first", sourceWebsite = "stream_api")
        val second =
            ExtractedVideo(url = "https://example.test/second", sourceWebsite = "stream_api")
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(first, second)
        every { videoUrlResolver.findBest(any(), any()) } returns first
        every { videoUrlResolver.getAlternativeUrls(details) } returns emptyList()
        coEvery { repository.getLinks(url, false, any()) } returns null

        val viewModel = createViewModel()
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        viewModel.onEvent(PlayerEvent.CurrentPositionChanged(25_000))

        viewModel.onEvent(PlayerEvent.PlayerError)
        assertEquals(second.url, viewModel.state.value.videoUrl)
        viewModel.onEvent(PlayerEvent.PlayerError)
        assertEquals(
            com.pointlessapps.filman.core.ui.R.string.player_all_sources_failed,
            (viewModel.state.value.shared.errorMessage as TextValue.StringResource).resId,
        )
        assertEquals(setOf(first.url, second.url), viewModel.state.value.failedUrls)

        viewModel.onEvent(PlayerEvent.ChangeVideoSource(first))
        assertNull(viewModel.state.value.shared.errorMessage)
        assertEquals(first.url, viewModel.state.value.videoUrl)
        assertEquals(25_000L, viewModel.state.value.startPositionMs)
        assertEquals(setOf(second.url), viewModel.state.value.failedUrls)

        viewModel.onEvent(PlayerEvent.PlayerError)
        assertEquals(
            com.pointlessapps.filman.core.ui.R.string.player_all_sources_failed,
            (viewModel.state.value.shared.errorMessage as TextValue.StringResource).resId,
        )
    }

    private val youtubeFilm = ExtractedVideo(
        url = "https://youtube.test/video", audioUrl = "https://youtube.test/audio", serverName = "YouTube",
    )

    private fun loadFilm(sources: List<ExtractedVideo>, onYoutube: List<ExtractedVideo>): PlayerViewModel {
        val url = "movie_123"
        val details = DetailedMedia(
            baseItem = MovieItem(url = url, titlePl = "Movie", posterUrl = ""),
            metaInfo = com.pointlessapps.filman.data.model.MediaMetadata(duration = 100.minutes),
        )
        coEvery { progressManager.getProgressForUrlWhenLoaded(url) } returns ProgressItem.InProgress(
            url = url, parentUrl = url, progressMs = 120_000, progressPercentage = 0.3f,
        )
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns sources
        every { videoUrlResolver.findBest(any(), any()) } answers { firstArg<List<ExtractedVideo>>().firstOrNull() }
        every { videoUrlResolver.sortVideos(any(), any()) } answers { firstArg() }
        every { videoUrlResolver.getAlternativeUrls(details) } returns emptyList()
        // The links are asked for again after the start; the list must keep the YouTube streams.
        coEvery { repository.getLinks(url, false, any()) } returns
                com.pointlessapps.filman.data.api.dto.LinksResponse(status = "READY", links = emptyList())
        coEvery { youtubeSearchService.findFullMovie(details) } returns onYoutube
        return createViewModel().apply { onEvent(PlayerEvent.LoadDetails(url)) }
    }

    @Test
    fun `film without sources plays from YouTube at the saved position`() = runTest {
        val viewModel = loadFilm(sources = emptyList(), onYoutube = listOf(youtubeFilm))
        testScheduler.runCurrent()

        val state = viewModel.state.value
        assertEquals(youtubeFilm.url, state.videoUrl)
        assertEquals(youtubeFilm.audioUrl, state.currentSource?.audioUrl)
        assertEquals("movie_123", state.detailedMedia?.baseItem?.url)
        assertEquals(120_000L, state.startPositionMs)
        assertNull(state.shared.errorMessage)
    }

    @Test
    fun `YouTube is asked only after every source failed, and once`() = runTest {
        val source = ExtractedVideo(url = "https://example.test/only", sourceWebsite = "stream_api")
        val viewModel = loadFilm(sources = listOf(source), onYoutube = listOf(youtubeFilm))
        coEvery { repository.getLinks(any(), any(), any()) } returns null
        testScheduler.runCurrent()
        assertEquals(source.url, viewModel.state.value.videoUrl)
        coVerify(exactly = 0) { youtubeSearchService.findFullMovie(any()) }

        viewModel.onEvent(PlayerEvent.CurrentPositionChanged(125_000))
        viewModel.onEvent(PlayerEvent.PlayerError)
        testScheduler.runCurrent()
        assertEquals(youtubeFilm.url, viewModel.state.value.videoUrl)
        assertEquals(125_000L, viewModel.state.value.startPositionMs)
        assertEquals(false, viewModel.state.value.shared.isLoading)

        viewModel.onEvent(PlayerEvent.PlayerError)
        testScheduler.runCurrent()
        assertEquals(
            com.pointlessapps.filman.core.ui.R.string.player_all_sources_failed,
            (viewModel.state.value.shared.errorMessage as TextValue.StringResource).resId,
        )
        coVerify(exactly = 1) { youtubeSearchService.findFullMovie(any()) }
    }

    @Test
    fun `film missing on YouTube ends with the all sources failed message`() = runTest {
        val source = ExtractedVideo(url = "https://example.test/only", sourceWebsite = "stream_api")
        val viewModel = loadFilm(sources = listOf(source), onYoutube = emptyList())
        coEvery { repository.getLinks(any(), any(), any()) } returns null
        testScheduler.runCurrent()

        viewModel.onEvent(PlayerEvent.PlayerError)
        testScheduler.runCurrent()
        assertEquals(
            com.pointlessapps.filman.core.ui.R.string.player_all_sources_failed,
            (viewModel.state.value.shared.errorMessage as TextValue.StringResource).resId,
        )
        assertEquals(false, viewModel.state.value.shared.isLoading)
    }

    @Test
    fun `last source that never starts gives way to YouTube, a playing one does not`() = runTest {
        val source = ExtractedVideo(url = "https://example.test/only", sourceWebsite = "stream_api")
        val viewModel = loadFilm(sources = listOf(source), onYoutube = emptyList())
        coEvery { repository.getLinks(any(), any(), any()) } returns null
        val answer = CompletableDeferred<List<ExtractedVideo>>()
        coEvery { youtubeSearchService.findFullMovie(any()) } coAnswers { answer.await() }
        testScheduler.runCurrent()

        viewModel.onEvent(PlayerEvent.SourceLoadTimeout)
        viewModel.onEvent(PlayerEvent.DurationProvided(6_000_000))
        answer.complete(listOf(youtubeFilm))
        testScheduler.runCurrent()
        assertEquals(source.url, viewModel.state.value.videoUrl)

        coEvery { youtubeSearchService.findFullMovie(any()) } returns listOf(youtubeFilm)
        viewModel.onEvent(PlayerEvent.LoadDetails("movie_123"))
        testScheduler.runCurrent()
        viewModel.onEvent(PlayerEvent.SourceLoadTimeout)
        testScheduler.runCurrent()
        assertEquals(youtubeFilm.url, viewModel.state.value.videoUrl)
    }

    @Test
    fun `when video has embedded Polish subtitles and lektor is enabled, embedded subtitle is selected`() =
        runTest {
            val url = "movie_123"
            val details = DetailedMedia(
                baseItem = MovieItem(
                    url = url,
                    titlePl = "Gladiator II",
                    posterUrl = "",
                ),
            )
            val embeddedSub = com.pointlessapps.filman.data.api.extractors.Subtitle(
                url = "https://example.test/pl.srt",
                label = "Polski",
                language = "pl",
            )
            val video = ExtractedVideo(
                url = "https://example.test/video.mp4",
                sourceWebsite = "stream_api",
                subtitles = listOf(embeddedSub),
            )

            coEvery { repository.getMediaDetails(url) } returns details
            coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(video)
            every { videoUrlResolver.findBest(any(), any()) } returns video
            every { videoUrlResolver.getAlternativeUrls(details) } returns emptyList()

            val viewModel = createViewModel(isLektorEnabled = true)
            viewModel.onEvent(PlayerEvent.LoadDetails(url))
            testScheduler.runCurrent()

            assertEquals("https://example.test/pl.srt", viewModel.state.value.selectedSubtitleUrl)
            coVerify(exactly = 0) {
                openSubtitlesClient.search(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            }
        }

    @Test
    fun `when video has no embedded Polish subtitles and lektor is enabled, it automatically searches OpenSubtitles with video signature`() =
        runTest {
            val url = "movie_123"
            val details = DetailedMedia(
                baseItem = MovieItem(
                    url = url,
                    titlePl = "Gladiator II",
                    posterUrl = "",
                ),
            )
            val videoUrl =
                "https://cdn.test/Gladiator.II.2024.1080p.AMZN.WEB-DL.DDP5.1.Atmos.H.264-FLUX.mkv"
            val video = ExtractedVideo(url = videoUrl, sourceWebsite = "stream_api")

            val candidate = OpenSubtitleCandidate(
                fileId = 42,
                fileName = "Gladiator.II.2024.1080p.AMZN.WEB-DL.DDP5.1.Atmos.H.264-FLUX.srt",
                language = "pl",
                release = "FLUX",
                downloadCount = 100,
                rating = 9.0,
                foreignPartsOnly = false,
                hearingImpaired = false,
            )

            coEvery { repository.getMediaDetails(url) } returns details
            coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(video)
            every { videoUrlResolver.findBest(any(), any()) } returns video
            every { videoUrlResolver.getAlternativeUrls(details) } returns emptyList()

            coEvery {
                openSubtitlesClient.search(
                    query = any(),
                    language = "pl",
                    season = any(),
                    episode = any(),
                    tmdbId = any(),
                    imdbId = any(),
                    videoFileName = "Gladiator.II.2024.1080p.AMZN.WEB-DL.DDP5.1.Atmos.H.264-FLUX",
                    movieHash = any(),
                )
            } returns listOf(candidate)

            coEvery { openSubtitlesClient.download(42) } returns OpenSubtitlesDownloadResponse(
                link = "https://download.opensubtitles.com/sub/42.srt",
                fileName = "Gladiator.II.2024.1080p.AMZN.WEB-DL.DDP5.1.Atmos.H.264-FLUX.srt",
            )

            val viewModel = createViewModel(isLektorEnabled = true)
            viewModel.onEvent(PlayerEvent.LoadDetails(url))
            testScheduler.runCurrent()

            coVerify {
                openSubtitlesClient.search(
                    query = any(),
                    language = "pl",
                    season = any(),
                    episode = any(),
                    tmdbId = any(),
                    imdbId = any(),
                    videoFileName = "Gladiator.II.2024.1080p.AMZN.WEB-DL.DDP5.1.Atmos.H.264-FLUX",
                    movieHash = any(),
                )
            }
            assertEquals(
                "https://download.opensubtitles.com/sub/42.srt?ext=.srt",
                viewModel.state.value.selectedSubtitleUrl,
            )
        }

    @Test
    fun `switching off subtitles clears selected subtitle and raw content`() = runTest {
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        viewModel.onEvent(PlayerEvent.SelectSubtitle("https://example.test/pl.srt"))
        assertEquals("https://example.test/pl.srt", viewModel.state.value.selectedSubtitleUrl)

        viewModel.onEvent(PlayerEvent.SelectSubtitle(null))
        org.junit.Assert.assertNull(viewModel.state.value.selectedSubtitleUrl)
        org.junit.Assert.assertNull(viewModel.state.value.rawSubtitleContent)
    }

    @Test
    fun `polish original video does not enable lektor nor subtitles even when lektor is enabled globally`() =
        runTest {
            val url = "movie_pl"
            val movie = MovieItem(
                url = url,
                titlePl = "Chłopi",
                originalLanguage = "pl",
                posterUrl = "",
            )
            val details = DetailedMedia(
                baseItem = movie,
                metaInfo = com.pointlessapps.filman.data.model.MediaMetadata(countries = listOf("Poland")),
            )
            val video = ExtractedVideo(
                url = "https://example.test/chlopi.mp4",
                sourceWebsite = "stream_api",
                version = "PL",
            )

            coEvery { repository.getMediaDetails(url) } returns details
            coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(video)
            every { videoUrlResolver.findBest(any(), any()) } returns video
            every { videoUrlResolver.getAlternativeUrls(details) } returns emptyList()

            val viewModel = createViewModel(isLektorEnabled = true)
            viewModel.onEvent(PlayerEvent.LoadDetails(url))
            testScheduler.runCurrent()

            assertEquals(false, viewModel.state.value.isLektorEnabled)
            assertNull(viewModel.state.value.selectedSubtitleUrl)
            coVerify(exactly = 0) {
                openSubtitlesClient.search(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            }
        }

    @Test
    fun `tv show with next episode searches timing subtitles even for polish original video`() =
        runTest {
            val url = "series_pl_s01e01"
            val episode = MovieItem(
                url = url,
                titlePl = "Odcinek 1",
                originalLanguage = "pl",
                posterUrl = "",
                isTvShow = true,
                nextEpisodeUrl = "series_pl_s01e02",
            )
            val details = DetailedMedia(
                baseItem = episode,
                metaInfo = com.pointlessapps.filman.data.model.MediaMetadata(countries = listOf("Poland")),
            )
            val video = ExtractedVideo(
                url = "https://example.test/series.mp4",
                sourceWebsite = "stream_api",
                version = "PL",
            )

            coEvery { repository.getMediaDetails(url) } returns details
            coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(video)
            every { videoUrlResolver.findBest(any(), any()) } returns video
            every { videoUrlResolver.getAlternativeUrls(details) } returns emptyList()

            val viewModel = createViewModel()
            viewModel.onEvent(PlayerEvent.LoadDetails(url))
            testScheduler.runCurrent()

            // The subtitle is only used for timing, so nothing is selected or displayed.
            assertNull(viewModel.state.value.selectedSubtitleUrl)
            assertNull(viewModel.state.value.rawSubtitleContent)
            coVerify(atLeast = 1) {
                openSubtitlesClient.search(
                    query = any(),
                    language = "pl",
                    season = any(),
                    episode = any(),
                    tmdbId = any(),
                    imdbId = any(),
                    videoFileName = any(),
                    movieHash = any(),
                )
            }
        }

    @Test
    fun `changing video source adjusts lektor and subtitle preferences`() = runTest {
        val url = "movie_foreign"
        val movie = MovieItem(
            url = url,
            titlePl = "Inception",
            originalLanguage = "en",
            posterUrl = "",
        )
        val details = DetailedMedia(
            baseItem = movie,
            metaInfo = com.pointlessapps.filman.data.model.MediaMetadata(countries = listOf("United States")),
        )
        val subTrack = com.pointlessapps.filman.data.api.extractors.Subtitle(
            url = "https://example.test/sub.srt",
            label = "Polski",
            language = "pl",
        )
        val subSource = ExtractedVideo(
            url = "https://example.test/inception_sub.mp4",
            sourceWebsite = "stream_api",
            version = "Napisy",
            subtitles = listOf(subTrack),
        )
        val lektorSource = ExtractedVideo(
            url = "https://example.test/inception_lektor.mp4",
            sourceWebsite = "stream_api",
            version = "Lektor",
            subtitles = listOf(subTrack),
        )

        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(
            subSource,
            lektorSource,
        )
        every { videoUrlResolver.findBest(any(), any()) } returns subSource
        every { videoUrlResolver.getAlternativeUrls(details) } returns listOf(
            subSource,
            lektorSource,
        )
        every { videoUrlResolver.sortVideos(any(), any()) } returns listOf(subSource, lektorSource)

        val viewModel = createViewModel(isLektorEnabled = true)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()

        // Voice-over rule with a real lektor source: it starts on that source without AI Lektor
        assertEquals(lektorSource.url, viewModel.state.value.videoUrl)
        assertEquals(false, viewModel.state.value.isLektorEnabled)
        assertNull(viewModel.state.value.selectedSubtitleUrl)
        assertEquals(WatchMode.LEKTOR, viewModel.state.value.currentWatchMode)

        // Manually picking the napisy source: no Polish audio -> AI Lektor and subtitles enabled
        viewModel.onEvent(PlayerEvent.ChangeVideoSource(subSource))
        testScheduler.runCurrent()

        assertEquals(true, viewModel.state.value.isLektorEnabled)
        assertEquals(subTrack.url, viewModel.state.value.selectedSubtitleUrl)

        // Back to the lektor source: Polish voice-over already present -> AI Lektor and subtitles disabled
        viewModel.onEvent(PlayerEvent.ChangeVideoSource(lektorSource))
        testScheduler.runCurrent()

        assertEquals(false, viewModel.state.value.isLektorEnabled)
        assertNull(viewModel.state.value.selectedSubtitleUrl)
    }

    private fun foreignMovie(url: String) = DetailedMedia(
        baseItem = MovieItem(url = url, titlePl = "Inception", originalLanguage = "en", posterUrl = ""),
        metaInfo = com.pointlessapps.filman.data.model.MediaMetadata(countries = listOf("United States")),
    )

    private fun loadWithSources(
        url: String,
        details: DetailedMedia,
        sources: List<ExtractedVideo>,
        start: ExtractedVideo,
    ) {
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns sources
        every { videoUrlResolver.findBest(any(), any()) } returns start
        every { videoUrlResolver.getAlternativeUrls(details) } returns sources
        // Background polling finishes at once and re-sorts the same list instead of wiping it.
        every { videoUrlResolver.sortVideos(any(), any()) } returns sources
        coEvery { repository.getLinks(url, any(), any()) } returns
                com.pointlessapps.filman.data.api.dto.LinksResponse(status = "READY", links = emptyList())
    }

    @Test
    fun `voice-over waits briefly for a lektor source that is still being fetched`() = runTest {
        val url = "movie_late"
        val original = ExtractedVideo(url = "https://example.test/en.mp4", sourceWebsite = "stream_api", version = "ENG")
        val lektor = ExtractedVideo(url = "https://example.test/lektor.mp4", sourceWebsite = "stream_api", version = "Lektor")
        val pollGate = CompletableDeferred<Unit>()
        val details = foreignMovie(url)
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(original)
        every { videoUrlResolver.findBest(any(), any()) } returns original
        every { videoUrlResolver.getAlternativeUrls(details) } returns listOf(original)
        every { videoUrlResolver.sortVideos(any(), any()) } returns listOf(original, lektor)
        coEvery { repository.getLinks(url, any(), any()) } coAnswers {
            pollGate.await()
            com.pointlessapps.filman.data.api.dto.LinksResponse(status = "READY", links = emptyList())
        }
        val viewModel = createViewModel(isLektorEnabled = false)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        assertTrue(viewModel.state.value.isFetchingMoreSources)

        viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.LEKTOR))
        testScheduler.runCurrent()
        assertTrue(viewModel.state.value.isSwitchingWatchMode)
        assertEquals(original.url, viewModel.state.value.videoUrl)

        pollGate.complete(Unit)
        testScheduler.advanceTimeBy(300)
        testScheduler.runCurrent()

        assertEquals(lektor.url, viewModel.state.value.videoUrl)
        assertEquals(false, viewModel.state.value.isLektorEnabled)
    }

    /** Simulates the native player finishing preparing the new source. */
    private fun PlayerViewModel.reportSourceReady() {
        onEvent(PlayerEvent.DurationProvided(7_200_000L))
        onEvent(PlayerEvent.IsBufferingChanged(false))
    }

    @Test
    fun `voice-over switches to a real lektor source, pauses with loader and resumes when ready`() = runTest {
        val url = "movie_switch"
        val original = ExtractedVideo(url = "https://example.test/en.mp4", sourceWebsite = "stream_api", version = "ENG")
        val lektor = ExtractedVideo(url = "https://example.test/lektor.mp4", sourceWebsite = "stream_api", version = "Lektor")
        loadWithSources(url, foreignMovie(url), listOf(original, lektor), start = original)
        val viewModel = createViewModel(isLektorEnabled = false)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        // Start mode follows the rule: a lektor source exists, but the saved-source path picked ENG.
        viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.ORIGINAL))
        testScheduler.runCurrent()
        assertEquals(original.url, viewModel.state.value.videoUrl)
        viewModel.onEvent(PlayerEvent.IsPlayingChanged(true))

        viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.LEKTOR))
        testScheduler.runCurrent()

        val switching = viewModel.state.value
        assertEquals(lektor.url, switching.videoUrl)
        assertTrue(switching.isSwitchingWatchMode)
        assertEquals(false, switching.isPlaying)
        assertEquals(false, switching.isLektorEnabled)
        assertEquals(WatchMode.LEKTOR, switching.currentWatchMode)

        viewModel.reportSourceReady()
        testScheduler.advanceTimeBy(500)
        testScheduler.runCurrent()

        val done = viewModel.state.value
        assertEquals(false, done.isSwitchingWatchMode)
        assertEquals(true, done.isPlaying)
        assertEquals(WatchMode.LEKTOR, done.currentWatchMode)
        verify(exactly = 0) { settingsManager.setLektorEnabled(any()) }
    }

    @Test
    fun `original after voice-over switches back to the original source`() = runTest {
        val url = "movie_back"
        val original = ExtractedVideo(url = "https://example.test/en.mp4", sourceWebsite = "stream_api", version = "ENG")
        val lektor = ExtractedVideo(url = "https://example.test/lektor.mp4", sourceWebsite = "stream_api", version = "Lektor")
        loadWithSources(url, foreignMovie(url), listOf(original, lektor), start = lektor)
        val viewModel = createViewModel(isLektorEnabled = true)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        assertEquals(lektor.url, viewModel.state.value.videoUrl)

        viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.ORIGINAL))
        testScheduler.runCurrent()
        viewModel.reportSourceReady()
        testScheduler.advanceTimeBy(500)
        testScheduler.runCurrent()

        assertEquals(original.url, viewModel.state.value.videoUrl)
        assertEquals(false, viewModel.state.value.isLektorEnabled)
        assertNull(viewModel.state.value.selectedSubtitleUrl)
        assertEquals(WatchMode.ORIGINAL, viewModel.state.value.currentWatchMode)
        assertEquals(false, viewModel.state.value.isSwitchingWatchMode)
    }

    @Test
    fun `voice-over without any Polish source enables AI Lektor on the current source`() = runTest {
        val url = "movie_ai"
        val plSub = com.pointlessapps.filman.data.api.extractors.Subtitle(
            url = "https://example.test/pl.srt",
            label = "Polski",
            language = "pl",
        )
        val original = ExtractedVideo(
            url = "https://example.test/en.mp4",
            sourceWebsite = "stream_api",
            version = "ENG",
            subtitles = listOf(plSub),
        )
        loadWithSources(url, foreignMovie(url), listOf(original), start = original)
        val viewModel = createViewModel(isLektorEnabled = false)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        // AI Lektor is off globally, so the voice-over rule starts in Original.
        assertEquals(WatchMode.ORIGINAL, viewModel.state.value.currentWatchMode)

        viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.LEKTOR))
        testScheduler.runCurrent()

        assertEquals(original.url, viewModel.state.value.videoUrl)
        assertEquals(true, viewModel.state.value.isLektorEnabled)
        assertEquals(plSub.url, viewModel.state.value.selectedSubtitleUrl)
        assertEquals(WatchMode.LEKTOR, viewModel.state.value.currentWatchMode)
        verify(exactly = 0) { settingsManager.setLektorEnabled(any()) }
    }

    @Test
    fun `play pressed during a mode switch is applied after the switch, pause echo is ignored`() = runTest {
        val url = "movie_defer"
        val original = ExtractedVideo(url = "https://example.test/en.mp4", sourceWebsite = "stream_api", version = "ENG")
        val lektor = ExtractedVideo(url = "https://example.test/lektor.mp4", sourceWebsite = "stream_api", version = "Lektor")
        loadWithSources(url, foreignMovie(url), listOf(original, lektor), start = original)
        val viewModel = createViewModel(isLektorEnabled = false)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.ORIGINAL))
        testScheduler.runCurrent()
        viewModel.reportSourceReady()
        testScheduler.advanceTimeBy(500)
        testScheduler.runCurrent()
        viewModel.onEvent(PlayerEvent.IsPlayingChanged(true))
        assertEquals(true, viewModel.state.value.isPlaying)
        viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.LEKTOR))
        testScheduler.runCurrent()
        assertTrue(viewModel.state.value.isSwitchingWatchMode)
        // The native player echoes the pause back; it must not cancel the resume.
        viewModel.onEvent(PlayerEvent.IsPlayingChanged(false))
        assertEquals(false, viewModel.state.value.isPlaying)

        viewModel.reportSourceReady()
        testScheduler.advanceTimeBy(500)
        testScheduler.runCurrent()

        assertEquals(false, viewModel.state.value.isSwitchingWatchMode)
        assertEquals(true, viewModel.state.value.isPlaying)
    }

    @Test
    fun `mode switch does not resume playback the user had paused`() = runTest {
        val url = "movie_paused"
        val original = ExtractedVideo(url = "https://example.test/en.mp4", sourceWebsite = "stream_api", version = "ENG")
        val lektor = ExtractedVideo(url = "https://example.test/lektor.mp4", sourceWebsite = "stream_api", version = "Lektor")
        loadWithSources(url, foreignMovie(url), listOf(original, lektor), start = lektor)
        val viewModel = createViewModel(isLektorEnabled = true)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        viewModel.onEvent(PlayerEvent.IsPlayingChanged(false))

        viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.ORIGINAL))
        testScheduler.runCurrent()
        assertTrue(viewModel.state.value.isSwitchingWatchMode)
        viewModel.reportSourceReady()
        testScheduler.advanceTimeBy(500)
        testScheduler.runCurrent()

        assertEquals(false, viewModel.state.value.isSwitchingWatchMode)
        assertEquals(false, viewModel.state.value.isPlaying)
    }

    @Test
    fun `mode switch times out, shows a toast and resumes`() = runTest {
        val url = "movie_timeout"
        val original = ExtractedVideo(url = "https://example.test/en.mp4", sourceWebsite = "stream_api", version = "ENG")
        val lektor = ExtractedVideo(url = "https://example.test/lektor.mp4", sourceWebsite = "stream_api", version = "Lektor")
        loadWithSources(url, foreignMovie(url), listOf(original, lektor), start = lektor)
        val viewModel = createViewModel(isLektorEnabled = true)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        viewModel.onEvent(PlayerEvent.IsPlayingChanged(true))

        viewModel.effect.test {
            viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.ORIGINAL))
            testScheduler.runCurrent()
            assertTrue(viewModel.state.value.isSwitchingWatchMode)
            // The new source never reports ready.
            testScheduler.advanceTimeBy(21_000)
            testScheduler.runCurrent()

            val effect = awaitItem() as PlayerEffect.ShowToast
            assertEquals(
                TextValue.StringResource(com.pointlessapps.filman.core.ui.R.string.player_mode_switch_timeout),
                effect.message,
            )
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(false, viewModel.state.value.isSwitchingWatchMode)
        assertEquals(true, viewModel.state.value.isPlaying)
    }

    @Test
    fun `failed lektor source falls back to another lektor source`() = runTest {
        val url = "movie_fallback"
        val original = ExtractedVideo(url = "https://example.test/en.mp4", sourceWebsite = "stream_api", version = "ENG")
        val lektor1 = ExtractedVideo(url = "https://a.test/lektor.mp4", serverName = "a", sourceWebsite = "stream_api", version = "Lektor")
        val lektor2 = ExtractedVideo(url = "https://b.test/lektor.mp4", serverName = "b", sourceWebsite = "stream_api", version = "Lektor")
        loadWithSources(url, foreignMovie(url), listOf(lektor1, original, lektor2), start = lektor1)
        val viewModel = createViewModel(isLektorEnabled = true)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()
        assertEquals(lektor1.url, viewModel.state.value.videoUrl)

        viewModel.onEvent(PlayerEvent.PlayerError)
        testScheduler.runCurrent()

        assertEquals(lektor2.url, viewModel.state.value.videoUrl)
        assertEquals(false, viewModel.state.value.isLektorEnabled)
        assertEquals(WatchMode.LEKTOR, viewModel.state.value.currentWatchMode)
    }

    @Test
    fun `anime starts in subtitles mode without AI Lektor`() = runTest {
        val url = "anime_1"
        val details = DetailedMedia(
            baseItem = MovieItem(
                url = url,
                titlePl = "Frieren",
                originalLanguage = "ja",
                genreIds = listOf(16),
                posterUrl = "",
            ),
            metaInfo = com.pointlessapps.filman.data.model.MediaMetadata(countries = listOf("Japan")),
        )
        val plSub = com.pointlessapps.filman.data.api.extractors.Subtitle(
            url = "https://example.test/pl.srt",
            label = "Polski",
            language = "pl",
        )
        val original = ExtractedVideo(
            url = "https://example.test/ja.mp4",
            sourceWebsite = "stream_api",
            subtitles = listOf(plSub),
        )
        val lektor = ExtractedVideo(url = "https://example.test/lektor.mp4", sourceWebsite = "stream_api", version = "Lektor")
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(lektor, original)
        every { videoUrlResolver.findBest(any(), any()) } returns lektor
        every { videoUrlResolver.getAlternativeUrls(details) } returns listOf(lektor, original)

        val viewModel = createViewModel(isLektorEnabled = true)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()

        assertEquals(original.url, viewModel.state.value.videoUrl)
        assertEquals(false, viewModel.state.value.isLektorEnabled)
        assertEquals(plSub.url, viewModel.state.value.selectedSubtitleUrl)
        assertEquals(WatchMode.SUBTITLES, viewModel.state.value.currentWatchMode)
    }

    @Test
    fun `Polish subtitles are prefetched without selection and reused by the subtitles button`() = runTest {
        val url = "movie_prefetch"
        val videoUrl = "https://cdn.test/Movie.2024.1080p.WEB-DL-FLUX.mkv"
        val lektor = ExtractedVideo(url = videoUrl, sourceWebsite = "stream_api", version = "Lektor")
        val original = ExtractedVideo(url = "https://cdn.test/en.mkv", sourceWebsite = "stream_api", version = "ENG")
        val candidate = OpenSubtitleCandidate(
            fileId = 7,
            fileName = "Movie.2024.1080p.WEB-DL-FLUX.srt",
            language = "pl",
            release = "FLUX",
            downloadCount = 100,
            rating = 9.0,
            foreignPartsOnly = false,
            hearingImpaired = false,
        )
        loadWithSources(url, foreignMovie(url), listOf(lektor, original), start = lektor)
        coEvery {
            openSubtitlesClient.search(any(), "pl", any(), any(), any(), any(), any(), any())
        } returns listOf(candidate)
        coEvery { openSubtitlesClient.download(7) } returns OpenSubtitlesDownloadResponse(
            link = "https://download.opensubtitles.com/sub/7.srt",
            fileName = "Movie.2024.1080p.WEB-DL-FLUX.srt",
        )

        val viewModel = createViewModel(isLektorEnabled = true)
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()

        // Real lektor audio: nothing is shown, but the Polish subtitle is already known.
        assertNull(viewModel.state.value.selectedSubtitleUrl)
        val prefetched = viewModel.state.value.openSubtitles.single().url
        coVerify(exactly = 1) { openSubtitlesClient.download(7) }

        viewModel.onEvent(PlayerEvent.SelectWatchMode(WatchMode.SUBTITLES))
        testScheduler.runCurrent()

        // Subtitles button switches to the original-audio source and selects the prefetched subtitle.
        assertEquals(original.url, viewModel.state.value.videoUrl)
        assertEquals(prefetched, viewModel.state.value.selectedSubtitleUrl)
        assertEquals(false, viewModel.state.value.isLektorEnabled)
        assertEquals(WatchMode.SUBTITLES, viewModel.state.value.currentWatchMode)
    }

    @Test
    fun `test voice event invokes voice tester with current settings`() = runTest {
        every { settingsManager.setLektorVoiceId(any()) } returns Unit
        every { settingsManager.setLektorEdgeRate(any()) } returns Unit
        every { settingsManager.setLektorEdgePitch(any()) } returns Unit
        every { settingsManager.setLektorEdgeVolume(any()) } returns Unit
        every { videoUrlResolver.settingsManager } returns settingsManager

        val voiceTester = mockk<LektorVoiceTester>(relaxed = true)
        val viewModel = createViewModel(isLektorEnabled = true).let {
            PlayerViewModel(
                repository = repository,
                videoUrlResolver = videoUrlResolver,
                settingsManager = settingsManager,
                tvShowSettingsManager = tvShowSettingsManager,
                progressManager = progressManager,
                voiceTester = voiceTester,
            )
        }
        viewModel.onEvent(PlayerEvent.SelectLektorVoice("edge_brian"))
        viewModel.onEvent(PlayerEvent.SetLektorEdgeRate("+25%"))
        viewModel.onEvent(PlayerEvent.SetLektorEdgePitch("-10Hz"))
        viewModel.onEvent(PlayerEvent.SetLektorEdgeVolume("+15%"))
        viewModel.onEvent(PlayerEvent.TestVoice)
        testScheduler.runCurrent()

        verify {
            voiceTester.testVoice(
                voiceId = "edge_brian",
                edgeRate = "+25%",
                edgePitch = "-10Hz",
                edgeVolume = "+15%",
            )
        }
    }

    @Test
    fun `when playing tv episode and position passes prefetch threshold before next episode button appears, next episode is prefetched`() =
        runTest {
            val currentUrl = "show_123_1_1"
            val nextUrl = "show_123_1_2"
            val movie = MovieItem(
                url = currentUrl,
                titlePl = "TV Show S01E01",
                posterUrl = "",
                isTvShow = true,
                nextEpisodeUrl = nextUrl,
            )
            val details = DetailedMedia(baseItem = movie)
            val video =
                ExtractedVideo(url = "https://native.example/video", sourceWebsite = "filman")
            coEvery { progressManager.getProgressForUrlWhenLoaded(currentUrl) } returns null
            coEvery { repository.getMediaDetails(currentUrl) } returns details
            coEvery { videoUrlResolver.resolveAll(currentUrl, details) } returns listOf(video)
            every { videoUrlResolver.findBest(any(), any()) } returns video
            coEvery { videoUrlResolver.prefetch(nextUrl) } returns emptyList()

            val viewModel = createViewModel()
            viewModel.onEvent(PlayerEvent.LoadDetails(currentUrl))
            testScheduler.runCurrent()

            // 20 minute episode (1,200,000 ms).
            // Initial offset = 85s (85,000 ms). Next episode button appears at: 1,200,000 - 85,000 = 1,115,000 ms.
            // Prefetch lead time = 3 minutes (180,000 ms). Prefetch threshold is: 1,200,000 - 180,000 = 1,020,000 ms.
            viewModel.onEvent(PlayerEvent.DurationProvided(1_200_000L))
            testScheduler.runCurrent()

            // Before prefetch threshold (e.g. 1,000,000 ms = 16:40):
            viewModel.onEvent(PlayerEvent.CurrentPositionChanged(1_000_000L))
            testScheduler.runCurrent()

            coVerify(exactly = 0) { videoUrlResolver.prefetch(any()) }
            assertEquals(false, viewModel.state.value.nextEpisodeButtonUIState.isVisible)

            // At prefetch threshold (1,020,000 ms = 17:00, which is 95 seconds BEFORE button appears at 18:35):
            viewModel.onEvent(PlayerEvent.CurrentPositionChanged(1_020_000L))
            testScheduler.runCurrent()

            coVerify(exactly = 1) { videoUrlResolver.prefetch(nextUrl) }
            // Next episode button is STILL NOT visible:
            assertEquals(false, viewModel.state.value.nextEpisodeButtonUIState.isVisible)

            // As playback continues past the button threshold (1,115,000 ms = 18:35):
            viewModel.onEvent(PlayerEvent.CurrentPositionChanged(1_115_000L))
            testScheduler.runCurrent()

            // Button is now visible, but prefetch was NOT called again (still exactly 1):
            assertEquals(true, viewModel.state.value.nextEpisodeButtonUIState.isVisible)
            coVerify(exactly = 1) { videoUrlResolver.prefetch(nextUrl) }
        }

    @Test
    fun `prefetching resets when loading next episode and prefetches subsequent episode`() =
        runTest {
            val ep1Url = "show_123_1_1"
            val ep2Url = "show_123_1_2"
            val ep3Url = "show_123_1_3"

            val ep1 = MovieItem(
                url = ep1Url,
                titlePl = "S01E01",
                posterUrl = "",
                isTvShow = true,
                nextEpisodeUrl = ep2Url,
            )
            val ep1Details = DetailedMedia(baseItem = ep1)

            val ep2 = MovieItem(
                url = ep2Url,
                titlePl = "S01E02",
                posterUrl = "",
                isTvShow = true,
                nextEpisodeUrl = ep3Url,
            )
            val ep2Details = DetailedMedia(baseItem = ep2)

            val video =
                ExtractedVideo(url = "https://native.example/video", sourceWebsite = "filman")
            coEvery { progressManager.getProgressForUrlWhenLoaded(any()) } returns null
            coEvery { repository.getMediaDetails(ep1Url) } returns ep1Details
            coEvery { repository.getMediaDetails(ep2Url) } returns ep2Details
            coEvery { videoUrlResolver.resolveAll(any(), any()) } returns listOf(video)
            every { videoUrlResolver.findBest(any(), any()) } returns video
            coEvery { videoUrlResolver.prefetch(any()) } returns emptyList()

            val viewModel = createViewModel()
            viewModel.onEvent(PlayerEvent.LoadDetails(ep1Url))
            testScheduler.runCurrent()

            viewModel.onEvent(PlayerEvent.DurationProvided(1_200_000L))
            viewModel.onEvent(PlayerEvent.CurrentPositionChanged(1_020_000L))
            testScheduler.runCurrent()

            coVerify(exactly = 1) { videoUrlResolver.prefetch(ep2Url) }

            // Transition to next episode:
            viewModel.onEvent(PlayerEvent.NextEpisodeRequested)
            testScheduler.runCurrent()

            assertEquals(ep2Url, viewModel.state.value.detailedMedia?.baseItem?.url)

            // Episode 2 plays and reaches threshold:
            viewModel.onEvent(PlayerEvent.DurationProvided(1_200_000L))
            viewModel.onEvent(PlayerEvent.CurrentPositionChanged(1_020_000L))
            testScheduler.runCurrent()

            coVerify(exactly = 1) { videoUrlResolver.prefetch(ep3Url) }
        }

    @Test
    fun `movie or series finale with null nextEpisodeUrl does not trigger prefetch`() = runTest {
        val finaleUrl = "show_123_1_10"
        val finaleMovie = MovieItem(
            url = finaleUrl,
            titlePl = "Finale",
            posterUrl = "",
            isTvShow = true,
            nextEpisodeUrl = null,
        )
        val finaleDetails = DetailedMedia(baseItem = finaleMovie)
        val video = ExtractedVideo(url = "https://native.example/video", sourceWebsite = "filman")
        coEvery { progressManager.getProgressForUrlWhenLoaded(finaleUrl) } returns null
        coEvery { repository.getMediaDetails(finaleUrl) } returns finaleDetails
        coEvery { videoUrlResolver.resolveAll(finaleUrl, finaleDetails) } returns listOf(video)
        every { videoUrlResolver.findBest(any(), any()) } returns video

        val viewModel = createViewModel()
        viewModel.onEvent(PlayerEvent.LoadDetails(finaleUrl))
        testScheduler.runCurrent()

        viewModel.onEvent(PlayerEvent.DurationProvided(1_200_000L))
        viewModel.onEvent(PlayerEvent.CurrentPositionChanged(1_150_000L))
        testScheduler.runCurrent()

        coVerify(exactly = 0) { videoUrlResolver.prefetch(any()) }
    }

    @Test
    fun `AdjustSubtitleOffset nudges offset live`() = runTest {
        val viewModel = createViewModel()
        assertNull(viewModel.state.value.shared.overlayMenuData)

        viewModel.onEvent(PlayerEvent.SetSubtitleOffset(1000))
        testScheduler.runCurrent()
        assertEquals(1000, viewModel.state.value.subtitleOffsetMs)
        assertNull(
            "Overlay menu must remain closed when updating offset while closed",
            viewModel.state.value.shared.overlayMenuData,
        )

        viewModel.onEvent(PlayerEvent.AdjustSubtitleOffset(500))
        testScheduler.runCurrent()
        assertEquals(1500, viewModel.state.value.subtitleOffsetMs)
        assertNull("Overlay menu must remain closed", viewModel.state.value.shared.overlayMenuData)

        viewModel.onEvent(PlayerEvent.AdjustSubtitleOffset(-1000))
        testScheduler.runCurrent()
        assertEquals(500, viewModel.state.value.subtitleOffsetMs)
        assertNull("Overlay menu must remain closed", viewModel.state.value.shared.overlayMenuData)
    }

    @Test
    fun `SetSubtitleFpsScale updates scale live`() = runTest {
        val viewModel = createViewModel()
        assertNull(viewModel.state.value.shared.overlayMenuData)

        viewModel.onEvent(PlayerEvent.SetSubtitleFpsScale(25.0 / 23.976))
        testScheduler.runCurrent()
        assertEquals(25.0 / 23.976, viewModel.state.value.subtitleFpsScale, 0.001)
        assertNull(
            "Overlay menu must remain closed when updating fps scale while closed",
            viewModel.state.value.shared.overlayMenuData,
        )
    }

    @Test
    fun `OpenSettingsMenu opens menu and refresh retains menu when open`() = runTest {
        val viewModel = createViewModel()
        assertNull(viewModel.state.value.shared.overlayMenuData)

        viewModel.onEvent(PlayerEvent.OpenSettingsMenu(10_000L, "menu_subtitles"))
        testScheduler.runCurrent()
        val openMenu = viewModel.state.value.shared.overlayMenuData
        org.junit.Assert.assertNotNull(openMenu)
        assertEquals("menu_subtitles", openMenu?.initialMenuId)

        // Setting offset while open updates menu without wiping initialMenuId
        viewModel.onEvent(PlayerEvent.SetSubtitleOffset(2000))
        testScheduler.runCurrent()
        val refreshedMenu = viewModel.state.value.shared.overlayMenuData
        org.junit.Assert.assertNotNull(refreshedMenu)
        assertEquals("menu_subtitles", refreshedMenu?.initialMenuId)
    }

    @Test
    fun `estimated series duration accepts episode length and still rejects trailers`() = runTest {
        val url = "show_76331_1_1"
        val episode = MovieItem(url = url, titlePl = "Succession", posterUrl = "", isTvShow = true)
        val details = DetailedMedia(
            baseItem = episode,
            metaInfo = com.pointlessapps.filman.data.model.MediaMetadata(
                duration = kotlin.time.Duration.parse("89m"),
                isEstimatedDuration = true,
            ),
        )
        val valid =
            ExtractedVideo(url = "https://febbox.example/ep1.mp4", sourceWebsite = "stream_api")
        val fallback =
            ExtractedVideo(url = "https://fallback.example/ep1.mp4", sourceWebsite = "stream_api")
        coEvery { progressManager.getProgressForUrlWhenLoaded(url) } returns null
        coEvery { repository.getMediaDetails(url) } returns details
        coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(valid, fallback)
        every { videoUrlResolver.findBest(any(), any()) } returns valid
        coEvery { repository.getLinks(url, true, any()) } returns null

        val viewModel = createViewModel()
        viewModel.onEvent(PlayerEvent.LoadDetails(url))
        testScheduler.runCurrent()

        // 61-minute episode stream against 89-minute estimated finale runtime must NOT be rejected
        viewModel.onEvent(PlayerEvent.DurationProvided(61 * 60_000L))
        testScheduler.runCurrent()
        assertEquals(61 * 60_000L, viewModel.state.value.duration)
        assertEquals(valid.url, viewModel.state.value.videoUrl)

        // 90-second trailer against >15 min show must still be rejected
        viewModel.onEvent(PlayerEvent.DurationProvided(90_000L))
        testScheduler.runCurrent()
        assertEquals(fallback.url, viewModel.state.value.videoUrl)
    }

    @Test
    fun `player error during background fetching stays loading and switches when new source arrives`() =
        runTest {
            val url = "show_76331_1_1"
            val episode =
                MovieItem(url = url, titlePl = "Succession", posterUrl = "", isTvShow = true)
            val details = DetailedMedia(baseItem = episode)
            val first =
                ExtractedVideo(url = "https://vidlink.example/1.mp4", sourceWebsite = "stream_api")
            val second =
                ExtractedVideo(url = "https://febbox.example/2.mp4", sourceWebsite = "stream_api")
            val pollGate = CompletableDeferred<Unit>()
            coEvery { progressManager.getProgressForUrlWhenLoaded(url) } returns null
            coEvery { repository.getMediaDetails(url) } returns details
            coEvery { videoUrlResolver.resolveAll(url, details) } returns listOf(first)
            every { videoUrlResolver.findBest(any(), any()) } answers {
                firstArg<List<ExtractedVideo>>().firstOrNull()
            }
            every { videoUrlResolver.sortVideos(any(), any()) } answers { firstArg() }
            coEvery { repository.getLinks(url, true, any()) } coAnswers {
                pollGate.await()
                com.pointlessapps.filman.data.api.dto.LinksResponse(
                    status = "READY",
                    links = listOf(
                        com.pointlessapps.filman.data.api.dto.VideoLink(
                            url = first.url,
                            sourceWebsite = "stream_api",
                        ),
                        com.pointlessapps.filman.data.api.dto.VideoLink(
                            url = second.url,
                            sourceWebsite = "stream_api",
                        ),
                    ),
                )
            }

            val viewModel = createViewModel()
            viewModel.onEvent(PlayerEvent.LoadDetails(url))
            testScheduler.runCurrent()
            assertEquals(first.url, viewModel.state.value.videoUrl)
            assertTrue(viewModel.state.value.isFetchingMoreSources)

            viewModel.onEvent(PlayerEvent.PlayerError)
            testScheduler.runCurrent()
            assertNull(viewModel.state.value.shared.errorMessage)
            assertTrue(viewModel.state.value.shared.isLoading)

            pollGate.complete(Unit)
            testScheduler.runCurrent()
            assertEquals(second.url, viewModel.state.value.videoUrl)
            assertEquals(false, viewModel.state.value.shared.isLoading)
            assertNull(viewModel.state.value.shared.errorMessage)
        }
}
