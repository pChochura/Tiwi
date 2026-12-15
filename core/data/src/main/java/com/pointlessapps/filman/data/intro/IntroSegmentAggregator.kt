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

/** End credits (outro). Unlike an intro, a service may leave the end open ("until the end of the media"). */
data class CreditsSegment(
    val startMs: Long,
    val endMs: Long?,
    val source: IntroSource,
    val confidence: Double? = null,
)

enum class SegmentKind { INTRO, CREDITS }

/** [endMs] is null only for credits; intro candidates always carry an end. */
data class IntroCandidate(
    val source: IntroSource,
    val tier: Int,
    val startMs: Long,
    val endMs: Long?,
    val confidence: Double?,
)

data class IntroLookupResult(
    val segment: IntroSegment? = null,
    /** Where the end credits start according to a service; drives the next-episode button. */
    val credits: CreditsSegment? = null,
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

    const val CREDITS_MIN_START_FRACTION = 0.5
    const val CREDITS_MIN_REMAINING_MS = 5_000L

    /**
     * True when the range is plausible end credits: they start in the second half of the episode and
     * leave some runtime. A null [endMs] means "until the end of the media".
     */
    fun isValidCreditsRange(startMs: Long?, endMs: Long?, durationMs: Long = 0): Boolean {
        if (startMs == null || startMs <= 0) return false
        if (endMs != null && endMs <= startMs) return false
        if (durationMs > 0) {
            if (startMs < durationMs * CREDITS_MIN_START_FRACTION) return false
            if (startMs > durationMs - CREDITS_MIN_REMAINING_MS) return false
        }
        return true
    }

    private fun isValidRange(kind: SegmentKind, startMs: Long?, endMs: Long?, durationMs: Long) =
        if (kind == SegmentKind.CREDITS) {
            isValidCreditsRange(startMs, endMs, durationMs)
        } else {
            isValidIntroRange(startMs, endMs, durationMs)
        }

    private fun candidate(
        source: IntroSource,
        tier: Int,
        startMs: Long,
        endMs: Long?,
        confidence: Double?,
    ) = IntroCandidate(source, tier, startMs, endMs, confidence)

    /** TheIntroDB v2 `/media?details=true`: `intro` is an array, a null start means "from the beginning". */
    fun parseTheIntroDb(
        json: JsonElement?,
        durationMs: Long = 0,
        kind: SegmentKind = SegmentKind.INTRO,
    ): List<IntroCandidate> {
        val root = json as? JsonObject ?: return emptyList()
        val intro = root[if (kind == SegmentKind.CREDITS) "credits" else "intro"] as? JsonArray
            ?: return emptyList()
        val group = toMs(root["group_duration_ms"])
        if (group != null && durationMs > 0 && abs(group - durationMs) > MAX_RELEASE_DURATION_DRIFT_MS) {
            return emptyList()
        }
        // Like SkipDB's "conservative" shift: a shorter stream (missing logo or scene up front) moves the segment earlier.
        val shiftMs = if (group != null && durationMs > 0) min(0L, durationMs - group) else 0L
        val out = mutableListOf<IntroCandidate>()
        for (element in intro) {
            val item = element as? JsonObject
            val rawStart = item?.get("start_ms")
            val startMs = (if (rawStart.isNullish()) 0L else toMs(rawStart))?.let { max(0L, it + shiftMs) }
            val endMs = toMs(item?.get("end_ms"))?.let { it + shiftMs }
            val confidence = toConfidence(item?.get("confidence"))
            if (confidence == 0.0) continue
            if (!isValidRange(kind, startMs, endMs, durationMs)) continue
            val tier = if (confidence == null || confidence >= THE_INTRO_DB_MIN_CONFIDENCE) 1 else 4
            out += candidate(IntroSource.THE_INTRO_DB, tier, startMs!!, endMs, confidence)
        }
        return out
    }

    /** IntroDB `/segments`: a single `intro` object, `no_intro` means the community confirmed there is none. */
    fun parseIntroDb(
        json: JsonElement?,
        durationMs: Long = 0,
        kind: SegmentKind = SegmentKind.INTRO,
    ): List<IntroCandidate> {
        val intro = (json as? JsonObject)?.get(if (kind == SegmentKind.CREDITS) "outro" else "intro") as? JsonObject
            ?: return emptyList()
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
        if (confidence == 0.0 || !isValidRange(kind, startMs, endMs, durationMs)) return emptyList()
        return listOf(candidate(IntroSource.INTRO_DB, 2, startMs!!, endMs, confidence))
    }

    /** SkipDB `/api/segments`: only exact or shifted duration matches with confidence >= 0.8 are trusted. */
    fun parseSkipDb(
        json: JsonElement?,
        durationMs: Long = 0,
        kind: SegmentKind = SegmentKind.INTRO,
    ): List<IntroCandidate> {
        val segments = (json as? JsonObject)?.get("segments") as? JsonObject ?: return emptyList()
        val intro = segments[if (kind == SegmentKind.CREDITS) "outro" else "intro"] as? JsonObject
            ?: return emptyList()
        val match = (intro["match"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (match != "exact" && match != "shifted") return emptyList()
        val confidence = toConfidence(intro["confidence"])
        if (confidence == null || confidence < SKIP_DB_MIN_CONFIDENCE) return emptyList()
        val startMs = toMs(intro["start_ms"])
        val endMs = toMs(intro["end_ms"])
        if (!isValidRange(kind, startMs, endMs, durationMs)) return emptyList()
        return listOf(candidate(IntroSource.SKIP_DB, 3, startMs!!, endMs, confidence))
    }

    /** True when the community confirmed that the episode has no intro (IntroDB `no_intro`). */
    fun isConfirmedNoIntro(introDbJson: JsonElement?): Boolean {
        val flag = (introDbJson as? JsonObject)?.get("no_intro") as? JsonPrimitive ?: return false
        return !flag.isString && flag.content == "true"
    }

    /** Candidates this far (or less) from the best one still describe the same segment. */
    const val MERGE_GAP_MS = 15_000L

    /**
     * Combines everything the services know into one segment. The best candidate (lowest tier, then highest
     * confidence, then earliest start) anchors it. Every other valid candidate that overlaps it, or lies
     * within [MERGE_GAP_MS] of it, widens it: the segment starts at the earliest start and ends at the
     * latest end. Weak (tier 4) candidates only count when nothing better exists. If the merged length
     * exceeds [maxLengthMs], the best candidate alone is used.
     */
    fun selectIntroSegment(candidates: List<IntroCandidate>, maxLengthMs: Long? = null): IntroSegment? {
        val merged = merge(candidates.filter { it.endMs != null }, maxLengthMs) ?: return null
        return IntroSegment(merged.startMs, merged.endMs!!, merged.source, merged.confidence)
    }

    /** Same merging as [selectIntroSegment], for end credits (the end may be open and then wins). */
    fun selectCreditsSegment(candidates: List<IntroCandidate>): CreditsSegment? {
        val merged = merge(candidates, null) ?: return null
        return CreditsSegment(merged.startMs, merged.endMs, merged.source, merged.confidence)
    }

    private fun merge(candidates: List<IntroCandidate>, maxLengthMs: Long?): IntroCandidate? {
        val sorted = candidates.sortedWith(
            compareBy<IntroCandidate> { it.tier }
                .thenByDescending { it.confidence ?: -1.0 }
                .thenBy { it.startMs },
        )
        val best = sorted.firstOrNull() ?: return null
        val bestEnd = best.endMs ?: Long.MAX_VALUE
        var startMs = best.startMs
        var endMs = best.endMs
        for (c in sorted.drop(1)) {
            if (c.tier == 4 && best.tier != 4) continue
            val cEnd = c.endMs ?: Long.MAX_VALUE
            val near = (if (bestEnd == Long.MAX_VALUE) true else c.startMs <= bestEnd + MERGE_GAP_MS) &&
                (cEnd == Long.MAX_VALUE || cEnd >= best.startMs - MERGE_GAP_MS)
            if (!near) continue
            startMs = min(startMs, c.startMs)
            val currentEnd = endMs
            endMs = if (currentEnd == null || c.endMs == null) null else max(currentEnd, c.endMs)
        }
        val finalEnd = endMs
        if (maxLengthMs != null && finalEnd != null && finalEnd - startMs > maxLengthMs) {
            startMs = best.startMs
            endMs = best.endMs
        }
        return best.copy(startMs = startMs, endMs = endMs)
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
        isMovie: Boolean = false,
        onUpdate: ((IntroLookupResult) -> Unit)? = null,
    ): IntroLookupResult {
        val tmdb = tmdbId?.takeIf { it > 0 }
        val imdb = imdbId?.takeIf { it.isNotBlank() }
        if ((!isMovie && (season == null || episode == null)) || (tmdb == null && imdb == null)) {
            return IntroLookupResult()
        }
        val cacheKey = "${if (isMovie) "movie|" else ""}${tmdb ?: ""}|${imdb ?: ""}|$season|$episode|${durationKey(durationMs)}"
        cached(cacheKey)?.let {
            onUpdate?.invoke(it)
            return it
        }

        val candidates = mutableListOf<IntroCandidate>()
        val creditsCandidates = mutableListOf<IntroCandidate>()
        var confirmedNone = false
        var failed = false

        val publish = {
            val update = synchronized(lock) {
                IntroLookupResult(
                    segment = IntroParsers.selectIntroSegment(candidates, IntroParsers.MAX_INTRO_MS),
                    credits = IntroParsers.selectCreditsSegment(creditsCandidates),
                    confirmedNone = confirmedNone,
                )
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

        fun collect(
            parse: (JsonElement?, Long, SegmentKind) -> List<IntroCandidate>,
            json: JsonElement?,
        ) {
            val intro = parse(json, durationMs, SegmentKind.INTRO)
            val credits = parse(json, durationMs, SegmentKind.CREDITS)
            synchronized(lock) {
                candidates += intro
                creditsCandidates += credits
            }
        }

        coroutineScope {
            val tasks = mutableListOf<kotlinx.coroutines.Deferred<Unit>>()
            if (tmdb != null) {
                val url = buildUrl(
                    THE_INTRO_DB_URL,
                    "tmdb_id" to tmdb,
                    "type" to if (isMovie) "movie" else null,
                    "season" to if (isMovie) null else season,
                    "episode" to if (isMovie) null else episode,
                    "details" to true,
                    "merge_unknown" to false,
                )
                tasks += async {
                    run(url) { json -> collect(IntroParsers::parseTheIntroDb, json) }
                }
            }
            if (imdb != null) {
                val url = buildUrl(
                    INTRO_DB_URL,
                    "imdb_id" to imdb,
                    "is_movie" to if (isMovie) "true" else null,
                    "season" to if (isMovie) null else season,
                    "episode" to if (isMovie) null else episode,
                )
                tasks += async {
                    run(url) { json ->
                        collect(IntroParsers::parseIntroDb, json)
                        if (IntroParsers.isConfirmedNoIntro(json)) synchronized(lock) { confirmedNone = true }
                    }
                }
                if (durationMs > 0) {
                    val skipUrl = buildUrl(
                        SKIP_DB_URL,
                        "imdb_id" to imdb,
                        "season" to if (isMovie) null else season,
                        "episode" to if (isMovie) null else episode,
                        "duration" to String.format(Locale.US, "%.1f", durationMs / 1000.0),
                    )
                    tasks += async {
                        run(skipUrl) { json -> collect(IntroParsers::parseSkipDb, json) }
                    }
                }
            }
            tasks.awaitAll()
        }

        val result = synchronized(lock) {
            val segment = IntroParsers.selectIntroSegment(candidates, IntroParsers.MAX_INTRO_MS)
            IntroLookupResult(
                segment = segment,
                credits = IntroParsers.selectCreditsSegment(creditsCandidates),
                confirmedNone = if (segment != null) false else confirmedNone,
            )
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
