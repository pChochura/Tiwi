package com.pointlessapps.filman.data.intro

import com.pointlessapps.filman.data.api.NetworkClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Intro timestamp aggregator. Queries TheIntroDB, IntroDB and SkipDB in parallel and picks one intro
 * segment using the priority and sanity rules below. The web twin lives in
 * web/src/data/api/introSegments.js; keep both in lockstep.
 *
 * Priority (first tier with a valid segment wins):
 *   1. TheIntroDB, confidence unknown or >= 0.5
 *   2. IntroDB
 *   3. SkipDB, confidence >= 0.8 and an exact/shifted duration match
 *   4. TheIntroDB, confidence in (0, 0.5)
 */
enum class IntroSource { THE_INTRO_DB, INTRO_DB, SKIP_DB, LEARNED }

data class IntroSegment(
    val startMs: Long,
    val endMs: Long,
    val source: IntroSource,
    val confidence: Double? = null,
    /** Only for [IntroSource.LEARNED]: the bounds were snapped to a gap between spoken lines. */
    val snapped: Boolean = false,
)

data class IntroCandidate(
    val source: IntroSource,
    val tier: Int,
    val startMs: Long,
    val endMs: Long,
    val confidence: Double?,
)

data class IntroLookupResult(
    val segment: IntroSegment? = null,
    /** The community confirmed that the episode has no intro (IntroDB `no_intro`). */
    val confirmedNone: Boolean = false,
)

/** Returns the parsed JSON body, null for a non-success status, and throws on network failures. */
typealias IntroJsonFetch = suspend (url: String) -> JsonElement?

object IntroParsers {
    const val MIN_INTRO_MS = 5_000L
    const val MAX_INTRO_MS = 300_000L
    const val MAX_RELEASE_DURATION_DRIFT_MS = 15_000L
    private const val THE_INTRO_DB_MIN_CONFIDENCE = 0.5
    private const val SKIP_DB_MIN_CONFIDENCE = 0.8

    /** JS `Number(value)` for the primitives the services send. */
    private fun jsNumber(value: JsonElement?): Double? {
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun toMs(value: JsonElement?): Long? {
        val primitive = value as? JsonPrimitive
        if (primitive == null || primitive is JsonNull) return null
        return jsNumber(primitive)?.roundToLong()
    }

    private fun toConfidence(value: JsonElement?): Double? {
        val primitive = value as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        return primitive.content.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun JsonElement?.isNullish() = this == null || this is JsonNull

    /** True when the range is a plausible intro for an episode of [durationMs] (0 = unknown). */
    fun isValidIntroRange(startMs: Long?, endMs: Long?, durationMs: Long = 0): Boolean {
        if (startMs == null || endMs == null) return false
        if (startMs < 0 || endMs <= startMs) return false
        val length = endMs - startMs
        if (length < MIN_INTRO_MS || length > MAX_INTRO_MS) return false
        if (durationMs > 0) {
            if (endMs > durationMs + 1_000) return false
            if (length > durationMs / 2.0) return false
        }
        return true
    }

    private fun candidate(
        source: IntroSource,
        tier: Int,
        startMs: Long,
        endMs: Long,
        confidence: Double?,
    ) = IntroCandidate(source, tier, startMs, endMs, confidence)

    /** TheIntroDB v2 `/media?details=true`: `intro` is an array, a null start means "from the beginning". */
    fun parseTheIntroDb(json: JsonElement?, durationMs: Long = 0): List<IntroCandidate> {
        val root = json as? JsonObject ?: return emptyList()
        val intro = root["intro"] as? JsonArray ?: return emptyList()
        val group = toMs(root["group_duration_ms"])
        if (group != null && durationMs > 0 && abs(group - durationMs) > MAX_RELEASE_DURATION_DRIFT_MS) {
            return emptyList()
        }
        // Like SkipDB's "conservative" shift: a shorter stream (missing logo or scene up front) moves the intro earlier.
        val shiftMs = if (group != null && durationMs > 0) min(0L, durationMs - group) else 0L
        val out = mutableListOf<IntroCandidate>()
        for (element in intro) {
            val item = element as? JsonObject
            val rawStart = item?.get("start_ms")
            val startMs = (if (rawStart.isNullish()) 0L else toMs(rawStart))?.let { max(0L, it + shiftMs) }
            val endMs = toMs(item?.get("end_ms"))?.let { it + shiftMs }
            val confidence = toConfidence(item?.get("confidence"))
            if (confidence == 0.0) continue
            if (!isValidIntroRange(startMs, endMs, durationMs)) continue
            val tier = if (confidence == null || confidence >= THE_INTRO_DB_MIN_CONFIDENCE) 1 else 4
            out += candidate(IntroSource.THE_INTRO_DB, tier, startMs!!, endMs!!, confidence)
        }
        return out
    }

    /** IntroDB `/segments`: a single `intro` object, `no_intro` means the community confirmed there is none. */
    fun parseIntroDb(json: JsonElement?, durationMs: Long = 0): List<IntroCandidate> {
        val intro = (json as? JsonObject)?.get("intro") as? JsonObject ?: return emptyList()
        val startMs = if (!intro["start_ms"].isNullish()) {
            toMs(intro["start_ms"])
        } else {
            jsNumber(intro["start_sec"])?.let { (it * 1000).roundToLong() }
        }
        val endMs = if (!intro["end_ms"].isNullish()) {
            toMs(intro["end_ms"])
        } else {
            jsNumber(intro["end_sec"])?.let { (it * 1000).roundToLong() }
        }
        val confidence = toConfidence(intro["confidence"])
        if (confidence == 0.0 || !isValidIntroRange(startMs, endMs, durationMs)) return emptyList()
        return listOf(candidate(IntroSource.INTRO_DB, 2, startMs!!, endMs!!, confidence))
    }

    /** SkipDB `/api/segments`: only exact or shifted duration matches with confidence >= 0.8 are trusted. */
    fun parseSkipDb(json: JsonElement?, durationMs: Long = 0): List<IntroCandidate> {
        val segments = (json as? JsonObject)?.get("segments") as? JsonObject ?: return emptyList()
        val intro = segments["intro"] as? JsonObject ?: return emptyList()
        val match = (intro["match"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (match != "exact" && match != "shifted") return emptyList()
        val confidence = toConfidence(intro["confidence"])
        if (confidence == null || confidence < SKIP_DB_MIN_CONFIDENCE) return emptyList()
        val startMs = toMs(intro["start_ms"])
        val endMs = toMs(intro["end_ms"])
        if (!isValidIntroRange(startMs, endMs, durationMs)) return emptyList()
        return listOf(candidate(IntroSource.SKIP_DB, 3, startMs!!, endMs!!, confidence))
    }

    /** True when the community confirmed that the episode has no intro (IntroDB `no_intro`). */
    fun isConfirmedNoIntro(introDbJson: JsonElement?): Boolean {
        val flag = (introDbJson as? JsonObject)?.get("no_intro") as? JsonPrimitive ?: return false
        return !flag.isString && flag.content == "true"
    }

    /**
     * Picks the best intro out of all parsed candidates: lowest tier first, then highest confidence,
     * then the earliest start.
     */
    fun selectIntroSegment(candidates: List<IntroCandidate>): IntroSegment? {
        val best = candidates.sortedWith(
            compareBy<IntroCandidate> { it.tier }
                .thenByDescending { it.confidence ?: -1.0 }
                .thenBy { it.startMs },
        ).firstOrNull() ?: return null
        return IntroSegment(best.startMs, best.endMs, best.source, best.confidence)
    }
}

class IntroSegmentAggregator(
    private val fetchJson: IntroJsonFetch = okHttpIntroFetch(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()

    private val cache = object : LinkedHashMap<String, Pair<IntroLookupResult, Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<IntroLookupResult, Long>>?) =
            size > CACHE_MAX_ENTRIES
    }

    private fun cached(key: String): IntroLookupResult? = synchronized(cache) {
        val entry = cache[key] ?: return null
        if (entry.second <= now()) {
            cache.remove(key)
            return null
        }
        entry.first
    }

    private fun buildUrl(base: String, vararg params: Pair<String, Any?>): String {
        val builder = base.toHttpUrl().newBuilder()
        for ((key, value) in params) {
            if (value != null && value.toString().isNotEmpty()) builder.addQueryParameter(key, value.toString())
        }
        return builder.build().toString()
    }

    /**
     * Looks the episode up on all three services in parallel. [onUpdate] receives the best result so
     * far each time a service answers, so a slow service never delays a usable button.
     */
    suspend fun fetchIntroSegment(
        tmdbId: Int?,
        imdbId: String?,
        season: Int?,
        episode: Int?,
        durationMs: Long = 0,
        onUpdate: ((IntroLookupResult) -> Unit)? = null,
    ): IntroLookupResult {
        val tmdb = tmdbId?.takeIf { it > 0 }
        val imdb = imdbId?.takeIf { it.isNotBlank() }
        if (season == null || episode == null || (tmdb == null && imdb == null)) {
            return IntroLookupResult()
        }
        val cacheKey = "${tmdb ?: ""}|${imdb ?: ""}|$season|$episode|${durationKey(durationMs)}"
        cached(cacheKey)?.let {
            onUpdate?.invoke(it)
            return it
        }

        val candidates = mutableListOf<IntroCandidate>()
        var confirmedNone = false
        var failed = false

        val publish = {
            val update = synchronized(lock) {
                IntroLookupResult(IntroParsers.selectIntroSegment(candidates), confirmedNone)
            }
            onUpdate?.invoke(update)
        }

        suspend fun run(url: String, handle: (JsonElement?) -> Unit) {
            try {
                handle(fetchJson(url))
                publish()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // One failing service must never block the others.
                synchronized(lock) { failed = true }
            }
        }

        coroutineScope {
            val tasks = mutableListOf<kotlinx.coroutines.Deferred<Unit>>()
            if (tmdb != null) {
                val url = buildUrl(
                    THE_INTRO_DB_URL,
                    "tmdb_id" to tmdb,
                    "season" to season,
                    "episode" to episode,
                    "details" to true,
                    "merge_unknown" to false,
                )
                tasks += async {
                    run(url) { json ->
                        val parsed = IntroParsers.parseTheIntroDb(json, durationMs)
                        synchronized(lock) { candidates += parsed }
                    }
                }
            }
            if (imdb != null) {
                val url = buildUrl(
                    INTRO_DB_URL,
                    "imdb_id" to imdb,
                    "season" to season,
                    "episode" to episode,
                )
                tasks += async {
                    run(url) { json ->
                        val parsed = IntroParsers.parseIntroDb(json, durationMs)
                        synchronized(lock) {
                            candidates += parsed
                            if (IntroParsers.isConfirmedNoIntro(json)) confirmedNone = true
                        }
                    }
                }
                if (durationMs > 0) {
                    val skipUrl = buildUrl(
                        SKIP_DB_URL,
                        "imdb_id" to imdb,
                        "season" to season,
                        "episode" to episode,
                        "type" to "intro",
                        "duration" to String.format(Locale.US, "%.1f", durationMs / 1000.0),
                    )
                    tasks += async {
                        run(skipUrl) { json ->
                            val parsed = IntroParsers.parseSkipDb(json, durationMs)
                            synchronized(lock) { candidates += parsed }
                        }
                    }
                }
            }
            tasks.awaitAll()
        }

        val result = synchronized(lock) {
            val segment = IntroParsers.selectIntroSegment(candidates)
            IntroLookupResult(segment, if (segment != null) false else confirmedNone)
        }
        if (!synchronized(lock) { failed }) {
            synchronized(cache) { cache[cacheKey] = result to now() + CACHE_TTL_MS }
        }
        return result
    }

    companion object {
        private const val THE_INTRO_DB_URL = "https://api.theintrodb.org/v2/media"
        private const val SKIP_DB_URL = "https://api.skipdb.tv/api/segments"
        // Called directly: unlike the web client, the app is not subject to CORS.
        private const val INTRO_DB_URL = "https://api.introdb.app/segments"
        private const val CACHE_TTL_MS = 30 * 60 * 1000L
        private const val CACHE_MAX_ENTRIES = 200

        /** Episodes of the same release differ by a few ms between players, so durations are bucketed by 5 s. */
        fun durationKey(durationMs: Long): Long = (durationMs / 5000.0).roundToLong()
    }
}

private const val PROVIDER_TIMEOUT_MS = 6_000L

/** Plain OkHttp GET of a JSON document with the 6 s per-service timeout of the web twin. */
fun okHttpIntroFetch(
    clientProvider: () -> OkHttpClient = { NetworkClient.okHttpClient },
): IntroJsonFetch {
    val client by lazy {
        clientProvider().newBuilder().callTimeout(PROVIDER_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
    }
    val json = Json { ignoreUnknownKeys = true }

    return { url ->
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        val body = suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            continuation.resume(if (it.isSuccessful) it.body?.string() else null)
                        } catch (e: IOException) {
                            continuation.resumeWithException(e)
                        }
                    }
                }
            })
        }
        body?.let { json.parseToJsonElement(it) }
    }
}
