package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.api.tmdb.TmdbApiClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class SeasonBatchingTest {
    @Test
    fun `seasons other than the opened one load in one batched request`() = runBlocking {
        val paths = CopyOnWriteArrayList<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                paths.add(path)
                return when {
                    path.contains("/season/") ->
                        MockResponse().setBody("""{"name":"S","episodes":[{"id":1,"name":"E","episode_number":1}]}""")

                    path.contains("append_to_response=season/") ->
                        MockResponse().setBody(
                            """{"season/1":{"name":"S1","episodes":[{"id":11,"name":"E","episode_number":1}]},"season/2":{"name":"S2","episodes":[]},"season/3":{"name":"S3","episodes":[]},"season/4":{"name":"S4","episodes":[]}}""",
                        )

                    else -> MockResponse().setBody(
                        """{"id":1,"name":"Show","original_name":"Show","first_air_date":"2020-01-01","seasons":[{"season_number":1},{"season_number":2},{"season_number":3},{"season_number":4},{"season_number":5}]}""",
                    )
                }
            }
        }
        server.start()
        try {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val o = chain.request()
                val url = server.url(o.url.encodedPath).newBuilder().encodedQuery(o.url.encodedQuery).build()
                chain.proceed(o.newBuilder().url(url).build())
            }.build()

            val show = TmdbApiClient(client).getTvShowDetails(1, prioritySeason = 5)

            assertEquals(listOf(1, 2, 3, 4, 5), show.seasons.map { it.seasonNumber })
            // show details + priority season + one batch, instead of 1 + 5 requests
            assertEquals(3, paths.size)
            assertEquals(1, paths.count { it.contains("append_to_response=season/") })
            assertEquals(1, show.seasons.first().episodes.size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `collection and find responses get a cache lifetime`() {
        assertEquals(21600L, tmdbCacheTtlSeconds("/3/collection/10"))
        assertEquals(21600L, tmdbCacheTtlSeconds("/3/find/tt123"))
        assertEquals(86400L, tmdbCacheTtlSeconds("/3/configuration"))
        assertNull(tmdbCacheTtlSeconds("/3/unknown"))
        assertTrue(tmdbCacheTtlSeconds("/3/tv/1") != null)
    }
}
