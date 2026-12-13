package com.pointlessapps.filman.data.api

import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val HTTP_CACHE_SIZE_BYTES = 20L * 1024 * 1024
private const val MAX_REQUESTS = 64
private const val MAX_REQUESTS_PER_HOST = 10
private const val TMDB_HOST = "api.themoviedb.org"
private const val OFFLINE_MAX_STALE_DAYS = 30

private const val MIN = 60L
private const val HOUR = 60L * MIN
private const val LIST_TTL_SECONDS = 15 * MIN
private const val GENRE_TTL_SECONDS = 24 * HOUR
private const val DETAIL_TTL_SECONDS = 6 * HOUR
private val API_VERSION_SEGMENT = Regex("\\d+")

/**
 * Returns the cache lifetime in seconds for a TMDB API path (e.g. `/3/movie/popular`),
 * or null when the path should not be cached.
 */
fun tmdbCacheTtlSeconds(path: String): Long? {
    val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        .let { if (it.firstOrNull()?.matches(API_VERSION_SEGMENT) == true) it.drop(1) else it }
    if (segments.isEmpty()) return null
    val first = segments[0]
    val last = segments.last()
    return when {
        first == "genre" -> GENRE_TTL_SECONDS
        first == "search" || first == "discover" || first == "trending" -> LIST_TTL_SECONDS
        last in setOf("recommendations", "similar") -> LIST_TTL_SECONDS
        last in setOf("popular", "top_rated", "now_playing", "on_the_air", "upcoming", "airing_today") ->
            LIST_TTL_SECONDS
        first in setOf("movie", "tv", "person", "collection", "find") -> DETAIL_TTL_SECONDS
        first == "configuration" -> GENRE_TTL_SECONDS
        else -> null
    }
}

/** Rewrites `Cache-Control` of successful GET responses of [hosts] using [tmdbCacheTtlSeconds]. */
fun createTmdbCacheNetworkInterceptor(
    hosts: Set<String> = setOf(TMDB_HOST),
): Interceptor = Interceptor { chain ->
    val request = chain.request()
    val response = chain.proceed(request)
    if (request.method != "GET" || request.url.host !in hosts || !response.isSuccessful) {
        return@Interceptor response
    }
    val ttl = tmdbCacheTtlSeconds(request.url.encodedPath) ?: return@Interceptor response
    response.newBuilder()
        .removeHeader("Pragma")
        .removeHeader("Expires")
        .header("Cache-Control", "public, max-age=$ttl")
        .build()
}

/** For [hosts], falls back to stale cached data when the network is unavailable. */
fun createOfflineFallbackInterceptor(
    hosts: Set<String> = setOf(TMDB_HOST),
): Interceptor = Interceptor { chain ->
    val request = chain.request()
    if (request.method != "GET" || request.url.host !in hosts) return@Interceptor chain.proceed(request)
    try {
        chain.proceed(request)
    } catch (e: IOException) {
        val stale = request.newBuilder()
            .cacheControl(
                CacheControl.Builder()
                    .maxStale(OFFLINE_MAX_STALE_DAYS, TimeUnit.DAYS)
                    .onlyIfCached()
                    .build(),
            )
            .build()
        val cached = chain.proceed(stale)
        if (cached.code == 504) {
            cached.close()
            throw e
        }
        cached
    }
}

private fun baseBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .followRedirects(true)
    .followSslRedirects(true)
    .retryOnConnectionFailure(true)
    .dispatcher(
        Dispatcher().apply {
            maxRequests = MAX_REQUESTS
            maxRequestsPerHost = MAX_REQUESTS_PER_HOST
        },
    )

fun createOkHttpClient(
    cacheDir: File? = null,
    cacheHosts: Set<String> = setOf(TMDB_HOST),
): OkHttpClient = baseBuilder()
    .apply {
        if (cacheDir != null) {
            cache(Cache(File(cacheDir, "http"), HTTP_CACHE_SIZE_BYTES))
            addInterceptor(createOfflineFallbackInterceptor(cacheHosts))
            addNetworkInterceptor(createTmdbCacheNetworkInterceptor(cacheHosts))
        }
    }
    .build()

fun applyPlaybackHeadersToRequest(
    request: Request,
    headers: Map<String, String>,
): Request {
    if (headers.isEmpty()) return request
    val builder = request.newBuilder()
    var changed = false
    for ((name, value) in headers) {
        if (name.isBlank() || value.isBlank()) continue
        builder.header(name, value)
        changed = true
    }
    return if (changed) builder.build() else request
}

/**
 * One base for every playback client (player, source prefetch, trailers), so they share a connection pool
 * and dispatcher. A connection warmed by the prefetch can then be reused by the player.
 */
private val playbackBaseClient: OkHttpClient by lazy {
    baseBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .build()
}

fun createPlaybackOkHttpClient(
    headerProvider: () -> Map<String, String>,
): OkHttpClient = playbackBaseClient.newBuilder()
    .addNetworkInterceptor { chain ->
        chain.proceed(applyPlaybackHeadersToRequest(chain.request(), headerProvider()))
    }
    .build()
