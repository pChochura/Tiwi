package com.pointlessapps.filman.data.api

import okhttp3.CacheControl
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HttpCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client(hosts: Set<String>) = createOkHttpClient(tmp.newFolder(), hosts)

    private fun get(path: String, cc: CacheControl? = null): Request = Request.Builder()
        .url(server.url(path))
        .apply { if (cc != null) cacheControl(cc) }
        .build()

    private fun enqueueOk(n: Int = 3) = repeat(n) { server.enqueue(MockResponse().setBody("{}")) }

    @Test
    fun `ttl rules map endpoints`() {
        assertEquals(900L, tmdbCacheTtlSeconds("/3/trending/movie/week"))
        assertEquals(900L, tmdbCacheTtlSeconds("/3/movie/popular"))
        assertEquals(900L, tmdbCacheTtlSeconds("/3/movie/top_rated"))
        assertEquals(900L, tmdbCacheTtlSeconds("/3/movie/now_playing"))
        assertEquals(900L, tmdbCacheTtlSeconds("/3/tv/on_the_air"))
        assertEquals(900L, tmdbCacheTtlSeconds("/3/discover/movie"))
        assertEquals(900L, tmdbCacheTtlSeconds("/3/search/multi"))
        assertEquals(900L, tmdbCacheTtlSeconds("/3/movie/603/recommendations"))
        assertEquals(86400L, tmdbCacheTtlSeconds("/3/genre/movie/list"))
        assertEquals(21600L, tmdbCacheTtlSeconds("/3/movie/603"))
        assertEquals(21600L, tmdbCacheTtlSeconds("/3/tv/1399/season/1"))
        assertEquals(21600L, tmdbCacheTtlSeconds("/3/person/287"))
        assertEquals(21600L, tmdbCacheTtlSeconds("/3/tv/1399/external_ids"))
        assertNull(tmdbCacheTtlSeconds("/3/account/1"))
        assertNull(tmdbCacheTtlSeconds("/"))
    }

    @Test
    fun `second identical tmdb get is served from cache`() {
        enqueueOk()
        val c = client(setOf(server.hostName))
        repeat(2) { c.newCall(get("/3/movie/popular?api_key=x")).execute().use { it.body.string() } }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `non tmdb host is not cached`() {
        enqueueOk()
        val c = client(setOf("api.themoviedb.org"))
        repeat(2) { c.newCall(get("/3/movie/popular")).execute().use { it.body.string() } }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `no-cache request bypasses cache`() {
        enqueueOk()
        val c = client(setOf(server.hostName))
        c.newCall(get("/3/movie/popular")).execute().use { it.body.string() }
        c.newCall(get("/3/movie/popular", CacheControl.FORCE_NETWORK)).execute().use { it.body.string() }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `stale cache served when offline`() {
        server.enqueue(MockResponse().setBody("{\"a\":1}"))
        val c = client(setOf(server.hostName))
        val url = server.url("/3/movie/popular")
        c.newCall(Request.Builder().url(url).build()).execute().use { it.body.string() }
        // Make the cached entry stale and then take the server offline.
        server.shutdown()
        val body = c.newCall(
            Request.Builder().url(url).cacheControl(CacheControl.Builder().maxAge(0, java.util.concurrent.TimeUnit.SECONDS).build()).build(),
        ).execute().use { it.body.string() }
        assertEquals("{\"a\":1}", body)
    }
}
