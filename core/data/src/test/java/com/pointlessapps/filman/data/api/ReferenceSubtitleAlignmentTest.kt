package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.model.DetailedMedia
import com.pointlessapps.filman.data.model.MovieItem
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ReferenceSubtitleAlignmentTest {
    private val media = DetailedMedia(
        baseItem = MovieItem(url = "movie_1", titleEn = "Below Her Mouth", titlePl = "x", posterUrl = ""),
        tmdbId = 370663,
    )
    private val candidate = OpenSubtitleCandidate(
        fileId = 7,
        fileName = "below.srt",
        language = "en",
        release = "Below.Her.Mouth.2016",
        downloadCount = 10,
        rating = null,
    )
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\nHello\n"
    private val telemetry = RecordingTelemetry()
    private lateinit var server: MockWebServer
    private lateinit var client: OpenSubtitlesClient
    private lateinit var repository: SubtitleRepository

    private class RecordingTelemetry : AlignmentTelemetry {
        val steps = mutableListOf<String>()
        override fun breadcrumb(step: String, data: Map<String, String?>) {
            steps += step
        }

        override fun captureAttempt(outcome: String, data: Map<String, String?>) = Unit
        override fun captureError(throwable: Throwable, data: Map<String, String?>) = Unit
    }

    @Before
    fun setUp() {
        AlignmentTelemetry.instance = telemetry
        server = MockWebServer()
        server.start()
        client = mockk()
        repository = SubtitleRepository(
            openSubtitlesClient = client,
            openSubtitlesHasher = object : VideoHasher {
                override suspend fun computeHash(url: String, headers: Map<String, String>): String? = null
            },
            httpClient = OkHttpClient(),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        AlignmentTelemetry.instance = AlignmentTelemetry.NoOp
    }

    private suspend fun find() = repository.findReferenceSubtitleForAlignment(
        detailedMedia = media,
        videoUrl = null,
        videoHeaders = emptyMap(),
    )

    private fun stubSearch() {
        coEvery { client.search(any(), any(), any(), any(), any(), any(), any(), any()) } returns listOf(candidate)
    }

    private fun stubDownload() {
        coEvery { client.download(7) } returns OpenSubtitlesDownloadResponse(
            link = server.url("/sub.srt").toString(),
            fileName = "below.srt",
        )
    }

    @Test
    fun `search failure is reported as error instead of not found`() = runBlocking {
        coEvery {
            client.search(any(), any(), any(), any(), any(), any(), any(), any())
        } throws java.io.IOException("timeout")

        val result = find()

        assertTrue(result is ReferenceResult.Error)
        assertEquals("search", (result as ReferenceResult.Error).step)
        assertTrue(telemetry.steps.contains("search_failed"))
    }

    @Test
    fun `empty search is not found`() = runBlocking {
        coEvery {
            client.search(any(), any(), any(), any(), any(), any(), any(), any())
        } returns emptyList()

        assertEquals(ReferenceResult.NotFound, find())
    }

    @Test
    fun `download failure is reported as error`() = runBlocking {
        stubSearch()
        coEvery { client.download(7) } throws java.io.IOException("boom")

        val result = find()

        assertEquals("download", (result as ReferenceResult.Error).step)
        assertTrue(telemetry.steps.contains("download_failed"))
    }

    @Test
    fun `success returns body and caches it, clear forces a new search`() = runBlocking {
        stubSearch()
        stubDownload()
        server.enqueue(MockResponse().setBody(srt))
        server.enqueue(MockResponse().setBody(srt))

        val first = find()
        assertEquals(srt, (first as ReferenceResult.Found).body)

        find()
        coVerify(exactly = 1) { client.search(any(), any(), any(), any(), any(), any(), any(), any()) }

        repository.clearReferenceCache()
        find()
        coVerify(exactly = 2) { client.search(any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `failures are not cached`() = runBlocking {
        coEvery {
            client.search(any(), any(), any(), any(), any(), any(), any(), any())
        } throws java.io.IOException("timeout") andThen listOf(candidate)
        stubDownload()
        server.enqueue(MockResponse().setBody(srt))

        assertTrue(find() is ReferenceResult.Error)
        assertTrue(find() is ReferenceResult.Found)
    }
}
