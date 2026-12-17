package com.pointlessapps.filman.data.api

import android.util.Log
import com.pointlessapps.filman.data.api.dto.LinksResponse
import com.pointlessapps.filman.data.api.dto.SubtitleTrack
import com.pointlessapps.filman.data.api.dto.VideoLink
import com.pointlessapps.filman.data.api.extractors.ByseFrontendExtractor
import com.pointlessapps.filman.data.api.extractors.ByseStreamExtractor
import com.pointlessapps.filman.data.local.SettingsConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import com.pointlessapps.filman.data.telemetry.Diag

@Serializable
internal data class StreamApiProvider(
    val success: Boolean,
    val streams: List<StreamApiStream>,
)

@Serializable
internal data class StreamApiComplete(val success: Boolean)

@Serializable
internal data class StreamApiError(val error: String)

@Serializable
internal data class StreamApiByseEmbed(
    val url: String = "",
    val description: String = "",
)

@Serializable
internal data class StreamApiStream(
    val url: String,
    val name: String = "",
    val title: String = "",
    val filename: String = "",
    val provider: String = "",
    val quality: String = "",
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<StreamApiSubtitle> = emptyList(),
    val byseEmbed: StreamApiByseEmbed? = null,
)

@Serializable
internal data class StreamApiSubtitle(
    // Providers sometimes send subtitle entries without a url; one bad entry must not fail the
    // whole response, so it is optional here and such entries are skipped in toVideoLink.
    val url: String? = null,
    val lang: String = "",
    val label: String = "",
)

class StreamApiLinkSource(
    client: OkHttpClient,
    private val baseUrl: String,
    cacheDirectory: File,
    private val apiKey: String = "",
    private val languageSupplier: () -> String = { "" },
    private val byseExtractor: ByseStreamExtractor = ByseFrontendExtractor(client),
    private val preferredQualitySupplier: () -> String = { SettingsConstants.Quality.AUTO },
    /** False when the device has no validated network, so failures are not the provider's fault. */
    private val isNetworkAvailable: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val client = client.newBuilder()
        .readTimeout(50, TimeUnit.SECONDS)
        .callTimeout(50, TimeUnit.SECONDS)
        .build()
    private val wakeUpClient = client.newBuilder()
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = ConcurrentHashMap<String, LinksResponse>()
    private val timestamps = ConcurrentHashMap<String, Long>()
    private val inFlight = mutableMapOf<String, Long>()
    private val diskCache = StreamResponseDiskCache(cacheDirectory)
    private var generation = 0L

    private var wakeUpJob: Job? = null
    private var lastWakeUpAt = 0L

    /** Wakes the server. A wake-up that is running, or finished less than a minute ago, is reused. */
    @Synchronized
    fun wakeUp(): Job {
        val running = wakeUpJob
        if (running != null && (running.isActive || now() - lastWakeUpAt < WAKE_UP_REUSE_MS)) return running
        lastWakeUpAt = now()
        return launchWakeUp().also { wakeUpJob = it }
    }

    private fun launchWakeUp(): Job = scope.launch {
        try {
            val url = validatedBaseUrl().newBuilder()
                .addPathSegment("api")
                .addPathSegment("health")
                .build()
            val requestBuilder = Request.Builder().url(url)
            if (apiKey.isNotBlank()) {
                requestBuilder.header("X-Api-Key", apiKey)
            }
            wakeUpClient.newCall(requestBuilder.build()).execute().use { response ->
                check(response.isSuccessful) { "Stream API health check returned HTTP ${response.code}" }
            }
            Log.d("StreamApiLinkSource", "Stream API wake-up completed")
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            Diag.w("StreamApiLinkSource", "Stream API wake-up failed", e)
        } catch (e: IllegalStateException) {
            Diag.w("StreamApiLinkSource", "Stream API wake-up failed", e)
        } catch (e: IllegalArgumentException) {
            Diag.w("StreamApiLinkSource", "Stream API wake-up failed", e)
        }
    }

    private fun validatedBaseUrl(): HttpUrl {
        val base = baseUrl.trim().toHttpUrlOrNull()
            ?: throw IllegalStateException("STREAM_API_BASE_URL is not configured or is invalid")
        require(base.username.isEmpty() && base.password.isEmpty() && base.query == null && base.fragment == null) {
            "STREAM_API_BASE_URL must not contain credentials, query, or fragment"
        }
        return base
    }

    fun linkKey(tmdbId: Int, season: Int? = null, episode: Int? = null): String {
        val base =
            if (season != null && episode != null) "show:$tmdbId:$season:$episode" else "movie:$tmdbId"
        val lang = languageSupplier().trim()
        val quality = preferredQualitySupplier().trim().lowercase()
        val qualityPart = if (quality.isNotBlank() && quality != SettingsConstants.Quality.AUTO) ":$quality" else ""
        val langPart = if (lang.isNotBlank()) ":$lang" else ""
        return "$base$qualityPart$langPart"
    }

    @Synchronized
    fun getLinks(key: String): LinksResponse? {
        val timestamp = timestamps[key] ?: return null
        val ttl = if (cache[key]?.status == "ERROR") ERROR_CACHE_TTL_MS else CACHE_TTL_MS
        if ((now() < timestamp || now() - timestamp > ttl) && key !in inFlight) {
            cache.remove(key)
            timestamps.remove(key)
            return null
        }
        return cache[key]
    }

    @Synchronized
    fun startExtraction(
        tmdbId: Int,
        isTvShow: Boolean = false,
        season: Int? = null,
        episode: Int? = null,
        force: Boolean = false,
    ): LinksResponse {
        require(
            tmdbId > 0 && if (isTvShow) {
                season != null && season >= 0 && episode != null && episode > 0
            } else {
                season == null && episode == null
            },
        ) {
            "Invalid TMDB ID or episode"
        }
        val key = linkKey(tmdbId, season, episode)
        if (cache.size >= MAX_CACHE_SIZE) {
            timestamps.entries.filter { it.key !in inFlight }
                .minByOrNull { it.value }?.key?.let {
                    cache.remove(it)
                    timestamps.remove(it)
                }
        }
        val existing = getLinks(key)
        if (!force && existing != null) return existing
        if (key in inFlight) return cache[key] ?: LinksResponse(status = "PENDING")
        val requestGeneration = generation
        inFlight[key] = requestGeneration
        val pending = LinksResponse(status = "PENDING", totalSources = 1)
        cache[key] = pending
        timestamps[key] = now()
        scope.launch {
            val result = try {
                // Disk access stays outside the lock: getLinks() is called from the main thread.
                val stillCurrent = synchronized(this@StreamApiLinkSource) { requestGeneration == generation }
                if (!stillCurrent) return@launch
                val cached = if (force) {
                    diskCache.remove(baseUrl.trim(), key)
                    null
                } else {
                    diskCache.read(baseUrl.trim(), key, now(), CACHE_TTL_MS)
                }
                if (cached != null) {
                    synchronized(this@StreamApiLinkSource) {
                        if (requestGeneration == generation) {
                            cache[key] = cached.response
                            timestamps[key] = cached.timestamp
                            inFlight.remove(key)
                        }
                    }
                    return@launch
                }
                val builder = validatedBaseUrl().newBuilder()
                    .addPathSegment("api")
                    .addPathSegment("streams")
                    .addPathSegment(if (isTvShow) "series" else "movie")
                    .addPathSegment(tmdbId.toString())
                if (isTvShow) {
                    builder.addQueryParameter("season", season.toString())
                    builder.addQueryParameter("episode", episode.toString())
                }
                builder.addQueryParameter("stream", "1")
                val preferredQuality = preferredQualitySupplier().trim()
                if (preferredQuality.isNotBlank() && preferredQuality != SettingsConstants.Quality.AUTO) {
                    builder.addQueryParameter("quality", preferredQuality)
                }
                val lang = languageSupplier().trim()
                if (lang.isNotBlank()) {
                    builder.addQueryParameter("lang", lang)
                }
                val requestBuilder = Request.Builder().url(builder.build())
                    .header("Accept", "text/event-stream")
                if (apiKey.isNotBlank()) {
                    requestBuilder.header("X-Api-Key", apiKey)
                }
                val request = requestBuilder.build()
                val links = mutableListOf<VideoLink>()
                val slots = mutableListOf<Deferred<VideoLink?>>()
                client.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "Stream API returned HTTP ${response.code}" }
                    check(
                        response.body.contentType()?.let {
                            it.type == "text" && it.subtype == "event-stream"
                        } == true,
                    ) { "Stream API returned an invalid event stream content type" }
                    val source = response.body.source()
                    var event = ""
                    val data = mutableListOf<String>()
                    var complete = false
                    while (!complete) {
                        val line = source.readUtf8Line()
                            ?: throw IllegalStateException("Stream API connection ended before completion")
                        if (line.isEmpty()) {
                            if (data.isNotEmpty()) {
                                val payload = data.joinToString("\n")
                                when (event) {
                                    "provider" -> {
                                        val provider =
                                            json.decodeFromString<StreamApiProvider>(payload)
                                        if (provider.success) {
                                            // Byse embeds need their own network round trips. They resolve in the
                                            // background so they never hold up the next provider event.
                                            // Slots keep the order of the provider response.
                                            provider.streams.forEach { stream ->
                                                slots += if (stream.byseEmbed != null) {
                                                    async { resolveEmbedStream(stream) }
                                                } else {
                                                    CompletableDeferred(toVideoLink(stream))
                                                }
                                            }
                                            syncFinishedLinks(slots, links)
                                            publishPartial(key, requestGeneration, links)
                                        }
                                    }

                                    "complete" -> {
                                        check(json.decodeFromString<StreamApiComplete>(payload).success) {
                                            "Stream API reported an error"
                                        }
                                        slots.awaitAll()
                                        syncFinishedLinks(slots, links)
                                        complete = true
                                    }

                                    "error" -> {
                                        val error = json.decodeFromString<StreamApiError>(payload)
                                        throw IllegalStateException("Stream API error: ${error.error}")
                                    }
                                }
                            }
                            event = ""
                            data.clear()
                        } else if (!line.startsWith(':')) {
                            val field = line.substringBefore(':')
                            val value =
                                if (':' in line) line.substringAfter(':').removePrefix(" ") else ""
                            when (field) {
                                "event" -> event = value
                                "data" -> data.add(value)
                            }
                        }
                    }
                }
                LinksResponse(
                    status = if (links.isEmpty()) "ERROR" else "READY",
                    links = links,
                    message = if (links.isEmpty()) "Stream API returned no streams" else null,
                    completedSources = 1,
                    totalSources = 1,
                )
            } catch (e: CancellationException) {
                synchronized(this@StreamApiLinkSource) {
                    if (inFlight[key] == requestGeneration) {
                        cache.remove(key)
                        timestamps.remove(key)
                        inFlight.remove(key)
                    }
                }
                throw e
            } catch (e: Exception) {
                Diag.e("StreamApiLinkSource", "Stream API request failed", e)
                val partialLinks = synchronized(this@StreamApiLinkSource) {
                    if (inFlight[key] == requestGeneration && generation == requestGeneration) {
                        cache[key]?.links.orEmpty()
                    } else {
                        emptyList()
                    }
                }
                LinksResponse(
                    status = "ERROR",
                    links = partialLinks,
                    message = e.message,
                    completedSources = 1,
                    totalSources = 1,
                )
            }
            val timestamp = now()
            val applied = synchronized(this@StreamApiLinkSource) {
                if (inFlight[key] == requestGeneration && generation == requestGeneration) {
                    cache[key] = result
                    timestamps[key] = timestamp
                    inFlight.remove(key)
                    true
                } else {
                    false
                }
            }
            if (applied && result.status == "READY") {
                diskCache.write(baseUrl.trim(), key, CachedStreamResponse(timestamp, result))
            }
        }
        return pending
    }

    private fun resolveEmbedStream(stream: StreamApiStream): VideoLink? = try {
        toVideoLink(stream)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Diag.e("StreamApiLinkSource", "Resolving an embedded stream failed", e)
        null
    }

    /** Rebuilds [links] from the slots that have finished, in provider order. */
    private fun syncFinishedLinks(slots: List<Deferred<VideoLink?>>, links: MutableList<VideoLink>) {
        links.clear()
        slots.forEach { slot ->
            if (slot.isCompleted && !slot.isCancelled) slot.getCompleted()?.let(links::add)
        }
    }

    private fun publishPartial(key: String, requestGeneration: Long, links: List<VideoLink>) {
        synchronized(this) {
            if (inFlight[key] == requestGeneration && generation == requestGeneration) {
                cache[key] = LinksResponse(status = "PARTIAL", links = links.toList())
                timestamps[key] = now()
            }
        }
    }

    private fun toVideoLink(stream: StreamApiStream): VideoLink? {
        val resolved = resolveByseEmbed(stream) ?: return null
        if (resolved.url.toHttpUrlOrNull() == null) {
            Diag.w("StreamApiLinkSource", "Skipping stream with invalid URL")
            return null
        }
        val subtitles = stream.subtitles.mapNotNull { subtitle ->
            val subtitleUrl = subtitle.url
            if (subtitleUrl.isNullOrBlank() || subtitleUrl.toHttpUrlOrNull() == null) {
                Diag.w("StreamApiLinkSource", "Skipping subtitle with invalid URL")
                null
            } else {
                SubtitleTrack(
                    url = subtitleUrl,
                    label = subtitle.label.ifBlank { subtitle.lang },
                    language = subtitle.lang,
                )
            }
        }
        val resolvedFilename = when {
            stream.filename.isNotBlank() -> stream.filename.trim()
            stream.title.contains('\n') -> stream.title.substringAfter('\n').trim()
            stream.title.isNotBlank() -> stream.title.trim()
            else -> ""
        }
        val titleLower = stream.title.lowercase()
        val nameLower = stream.name.lowercase()
        val providerLower = stream.provider.lowercase()
        val detectedVersion = when {
            titleLower.contains("dubbing") || titleLower.contains("dub") || nameLower.contains("dub") -> "Dubbing"
            titleLower.contains("lektor") || titleLower.contains("lek") || nameLower.contains("lektor") -> "Lektor"
            titleLower.contains("napisy") || nameLower.contains("napisy") -> "Napisy"
            providerLower == "polish" || nameLower.contains("polish") || titleLower.contains("[pl") -> "PL"
            else -> ""
        }
        val resolvedServerName = when {
            providerLower == "febbox fid" || nameLower.startsWith("febbox fid") || nameLower.contains(
                "febbox fid",
            ) -> "Febbox FID"

            providerLower == "febbox direct" || nameLower.startsWith("febbox direct") -> "Febbox Direct"
            else -> stream.name.ifBlank { stream.provider }
        }
        return VideoLink(
            url = resolved.url,
            quality = resolved.quality,
            language = detectedVersion,
            serverName = resolvedServerName,
            filename = resolvedFilename,
            sourceWebsite = "stream_api",
            headers = resolved.headers,
            subtitles = subtitles,
            // The API's own url, never the locally extracted Byse media URL.
            reportProvider = stream.provider,
            reportUrl = stream.url,
        )
    }

    private fun resolveByseEmbed(stream: StreamApiStream): StreamApiStream? {
        val embed = stream.byseEmbed ?: return stream
        val embedUrl = embed.url.trim()
        if (embedUrl.toHttpUrlOrNull() == null) {
            Diag.w("StreamApiLinkSource", "Skipping Byse stream with invalid embed URL")
            return null
        }
        val extracted = try {
            byseExtractor.extract(embedUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.w("StreamApiLinkSource", "Local Byse extraction failed", e)
            null
        }
        if (extracted == null || extracted.url.toHttpUrlOrNull() == null ||
            extracted.url == stream.url || extracted.url == embedUrl
        ) {
            Diag.w(
                "StreamApiLinkSource",
                "Skipping Byse stream: local extraction did not produce a media URL",
            )
            return null
        }
        Log.d(
            "StreamApiLinkSource",
            "Using local Byse extraction for ${embedUrl.toHttpUrlOrNull()?.host}",
        )
        return stream.copy(url = extracted.url, headers = extracted.headers)
    }

    private val reportedStreams = ConcurrentHashMap.newKeySet<String>()

    /**
     * Reports a stream that does not play. Each provider and url is sent once per session, and network
     * errors are ignored, with no retry. Automatic reports are skipped while the device is offline.
     * Returns true when the server just disabled the provider.
     */
    suspend fun reportBroken(provider: String, url: String, automatic: Boolean): Boolean {
        if (provider.isBlank() || url.isBlank()) return false
        if (automatic && !isNetworkAvailable()) return false
        if (!reportedStreams.add("$provider\n$url")) return false
        return try {
            withContext(Dispatchers.IO) {
                val body = buildJsonObject {
                    put("provider", provider)
                    put("url", url)
                    put("timestamp", isoTimestamp(now()))
                }.toString()
                val requestBuilder = Request.Builder()
                    .url(validatedBaseUrl().newBuilder().addPathSegments("api/providers/report").build())
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (apiKey.isNotBlank()) requestBuilder.header("X-Api-Key", apiKey)
                client.newCall(requestBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) return@use false
                    val disabled = runCatching {
                        json.parseToJsonElement(response.body?.string().orEmpty())
                            .jsonObject["disabled"]?.jsonPrimitive?.booleanOrNull == true
                    }.getOrDefault(false)
                    if (disabled) dropProviderFromCache(provider)
                    disabled
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d("StreamApiLinkSource", "Broken stream report was not delivered", e)
            false
        }
    }

    private fun isoTimestamp(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(millis))

    private fun dropProviderFromCache(provider: String) = synchronized(this) {
        cache.replaceAll { _, response ->
            response.copy(links = response.links.filter { it.reportProvider != provider })
        }
        diskCache.clear()
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        synchronized(this@StreamApiLinkSource) {
            generation++
            cache.clear()
            timestamps.clear()
            inFlight.clear()
            diskCache.clear()
        }
    }

    private companion object {
        const val CACHE_TTL_MS = 5 * 60 * 1000L
        const val ERROR_CACHE_TTL_MS = 5 * 1000L
        const val MAX_CACHE_SIZE = 100
        const val WAKE_UP_REUSE_MS = 60_000L
    }
}
