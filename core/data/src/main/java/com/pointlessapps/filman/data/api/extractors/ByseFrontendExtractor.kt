package com.pointlessapps.filman.data.api.extractors

import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import com.pointlessapps.filman.data.telemetry.Diag

data class ByseExtractedStream(
    val url: String,
    val headers: Map<String, String>,
)

fun interface ByseStreamExtractor {
    fun extract(embedUrl: String): ByseExtractedStream?
}

/**
 * Solves the Byse frontend captcha and decrypts the playback payload for an embed page.
 * Failures return null so the caller can skip the unavailable source.
 */
class ByseFrontendExtractor(
    client: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
) : ByseStreamExtractor {
    private val client = client.newBuilder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json".toMediaType()
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    override fun extract(embedUrl: String): ByseExtractedStream? {
        val parsed = embedUrl.toHttpUrlOrNull() ?: return null
        cached(embedUrl)?.let { return it }

        return try {
            val videoId = ByseCrypto.extractVideoId(embedUrl) ?: return null
            val origin = parsed.newBuilder().encodedPath("/").query(null).fragment(null).build()
                .toString()
                .trimEnd('/')
            val endpoint = "$origin/api/videos/$videoId/embed"
            val headers = mapOf(
                "User-Agent" to USER_AGENT,
                "Accept" to "application/json",
                "Content-Type" to "application/json",
                "Referer" to embedUrl,
                "Origin" to origin,
            )

            val challenge = post("$endpoint/captcha", headers, "{}")?.jsonObject ?: return null
            val nonce = challenge["pow_nonce"]?.jsonPrimitive?.contentOrNull ?: return null
            val difficulty = challenge["pow_difficulty"]?.jsonPrimitive?.intOrNull ?: return null
            val powToken = challenge["pow_token"]?.jsonPrimitive?.contentOrNull
            val solution = ByseCrypto.solveProofOfWork(nonce, difficulty) ?: return null

            val verifyBody = buildJsonObject {
                put("pow_token", powToken)
                put("solution", solution)
            }
            val verified =
                post("$endpoint/captcha/verify", headers, verifyBody.toString())?.jsonObject
            val captchaToken = verified?.get("token")?.jsonPrimitive?.contentOrNull
            if (verified?.get("status")?.jsonPrimitive?.contentOrNull != "ok" || captchaToken.isNullOrBlank()) {
                return null
            }

            val playbackBody = buildJsonObject {
                putJsonObject("fingerprint") {
                    put("token", "")
                    put("viewer_id", "")
                    put("device_id", "")
                }
            }
            val playbackResponse = post(
                url = "$endpoint/playback",
                headers = headers + ("X-Captcha-Token" to captchaToken),
                body = playbackBody.toString(),
            )?.jsonObject
            val playback = playbackResponse?.get("playback") as? JsonObject ?: return null
            val decoded = ByseCrypto.decodePlayback(playback)
            val sourceUrl = selectSource(decoded) ?: return null
            ByseExtractedStream(
                url = sourceUrl,
                headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Referer" to "$origin/",
                    "Origin" to origin,
                ),
            ).also { store(embedUrl, it) }
        } catch (e: Exception) {
            Diag.w(TAG, "Byse frontend extraction failed", e)
            null
        }
    }

    private fun selectSource(decoded: JsonObject): String? {
        val sources = decoded["sources"] as? JsonArray ?: return null
        val parsed = sources.mapNotNull { element ->
            val source = element as? JsonObject ?: return@mapNotNull null
            val url = source["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            url to source["mime_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
        }
        return parsed.firstOrNull { (url, mime) -> url.contains(".m3u8") || mime.contains("mpegurl") }?.first
            ?: parsed.firstOrNull()?.first
    }

    private fun post(
        url: String,
        headers: Map<String, String>,
        body: String,
    ): kotlinx.serialization.json.JsonElement? {
        val builder = Request.Builder().url(url).post(body.toRequestBody(jsonMediaType))
        headers.forEach { (name, value) -> builder.header(name, value) }
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) return null
            val text = response.body.string()
            if (text.isBlank()) return null
            return json.parseToJsonElement(text)
        }
    }

    private fun cached(embedUrl: String): ByseExtractedStream? {
        val entry = cache[embedUrl] ?: return null
        if (now() < entry.timestamp || now() - entry.timestamp > CACHE_TTL_MS) {
            cache.remove(embedUrl, entry)
            return null
        }
        return entry.stream
    }

    private fun store(embedUrl: String, stream: ByseExtractedStream) {
        if (cache.size >= MAX_CACHE_SIZE) {
            cache.entries.minByOrNull { it.value.timestamp }?.key?.let(cache::remove)
        }
        cache[embedUrl] = CacheEntry(stream, now())
    }

    private data class CacheEntry(val stream: ByseExtractedStream, val timestamp: Long)

    private companion object {
        const val TAG = "ByseFrontendExtractor"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        const val TIMEOUT_SECONDS = 12L
        const val CACHE_TTL_MS = 60 * 60 * 1000L
        const val MAX_CACHE_SIZE = 64
    }
}
