package com.pointlessapps.filman.data.telemetry

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/** Device facts sent once per session to Umami (its Devices / OS / Browsers reports). */
data class UmamiClientInfo(
    /** `tv`, `phone` or `tablet`. */
    val device: String,
    /** e.g. `Android 14`. */
    val os: String,
    /** App name and version, e.g. `Tiwi 2.109`; Umami shows it in its Browsers report. */
    val browser: String,
    /** Display size in px, `1920x1080`. */
    val screen: String,
    /** BCP-47 tag, `pl-PL`. */
    val language: String,
)

/**
 * Sends [Analytics] events to Umami's `/api/send`. `payload.id` is the per-install id, the same value the
 * error tracker gets as `user.id`, so one device can be followed in both tools.
 *
 * Fire-and-forget on OkHttp's dispatcher: failures are dropped, never retried or surfaced. Nothing is sent
 * while [isEnabled] is false. [throttle] caps a runaway loop, not normal use.
 */
class UmamiAnalytics(
    baseUrl: String,
    private val websiteId: String,
    private val hostname: String,
    private val installId: () -> String,
    private val clientInfo: UmamiClientInfo,
    private val isEnabled: () -> Boolean,
    private val client: () -> OkHttpClient,
    private val throttle: EventThrottle = EventThrottle(maxPerWindow = MAX_PER_MINUTE),
) : Analytics {

    private val endpoint = baseUrl.trimEnd('/') + "/api/send"

    @Volatile
    private var currentUrl = "/"

    /** Umami's session cache token from the last response; saves a session lookup per event. */
    @Volatile
    internal var cacheToken: String? = null
        private set

    override fun screen(route: String) {
        val url = routeToUrl(route)
        currentUrl = url
        if (!isEnabled() || !throttle.allow("screen:$url")) return
        send(buildPayload(url = url, title = route, name = null, data = emptyMap()))
    }

    override fun track(name: String, data: Map<String, Any?>) {
        if (!isEnabled() || !throttle.allow("event:$name")) return
        send(buildPayload(url = currentUrl, title = null, name = name, data = data))
    }

    internal fun buildPayload(url: String, title: String?, name: String?, data: Map<String, Any?>): JsonObject {
        val payload = buildJsonObject {
            put("website", websiteId)
            put("hostname", hostname)
            put("url", url)
            title?.let { put("title", it) }
            name?.let { put("name", it.take(MAX_NAME_LENGTH)) }
            put("id", installId())
            put("language", clientInfo.language)
            put("screen", clientInfo.screen)
            put("os", clientInfo.os)
            put("device", clientInfo.device)
            put("browser", clientInfo.browser)
            put("userAgent", USER_AGENT)
            val values = data.mapNotNull { (key, value) -> value.toJson()?.let { key to it } }.toMap()
            if (values.isNotEmpty()) put("data", JsonObject(values))
        }
        return buildJsonObject {
            put("type", "event")
            put("payload", payload)
        }
    }

    private fun send(body: JsonObject) {
        val request = Request.Builder()
            .url(endpoint)
            .header("User-Agent", USER_AGENT)
            .apply { cacheToken?.let { header("x-umami-cache", it) } }
            .post(body.toString().toRequestBody(JSON))
            .build()
        try {
            client().newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (!res.isSuccessful) return
                        cacheToken = runCatching {
                            Json.parseToJsonElement(res.body.string()).jsonObject["cache"]?.jsonPrimitive?.content
                        }.getOrNull() ?: cacheToken
                    }
                }
            })
        } catch (e: IllegalStateException) {
            // Client not ready or shut down: analytics must never break the app.
        }
    }

    private fun Any?.toJson(): JsonElement? = when (this) {
        null -> null
        is Boolean -> JsonPrimitive(this)
        is Number -> JsonPrimitive(this)
        is Enum<*> -> JsonPrimitive(name.lowercase())
        else -> JsonPrimitive(scrubUrls(toString()).take(MAX_VALUE_LENGTH))
    }

    companion object {
        /** Umami's limit for event names. */
        private const val MAX_NAME_LENGTH = 50
        private const val MAX_VALUE_LENGTH = 200
        private const val MAX_PER_MINUTE = 60

        /** Browser-like so Umami's bot filter keeps it (an `okhttp/…` agent is dropped as a bot). */
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android) Tiwi"
        private val JSON = "application/json".toMediaType()

        /** `Details` -> `/details`, `WatchHistory` -> `/watch-history`. Arguments never reach the URL. */
        fun routeToUrl(route: String): String {
            val slug = route
                .substringBefore('(')
                .replace(Regex("([a-z0-9])([A-Z])"), "$1-$2")
                .lowercase()
                .replace(Regex("[^a-z0-9-]+"), "-")
                .trim('-')
            return "/" + slug.ifEmpty { "unknown" }
        }
    }
}
