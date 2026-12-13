package com.pointlessapps.filman.player.lektor.engine

import com.pointlessapps.filman.core.data.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import com.pointlessapps.filman.data.api.NetworkClient
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class PiperTtsClient(
    private val client: OkHttpClient = NetworkClient.derived { ttsTimeouts() },
) {
    suspend fun synthesize(text: String): ByteArray {
        if (text.isBlank()) return ByteArray(0)

        val baseUrl = BuildConfig.PIPER_TTS_BASE_URL
            .ifBlank { "https://pipistrelus.duckdns.org/tts" }
            .trimEnd('/')
        val body = """{"text":${text.toJsonString()},"voice":"bass","length_scale":1.05,"noise_scale":0.35,"noise_w_scale":0.6,"volume":1.0,"normalize_audio":true}"""
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("$baseUrl/v1/synthesize")
            .post(body)
            .build()

        return withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                val responseBody = response.body
                if (!response.isSuccessful) {
                    throw IOException("Piper TTS HTTP ${response.code}: ${responseBody.string()}")
                }
                responseBody.bytes()
            }
        }
    }

    private fun String.toJsonString(): String =
        "\"" + replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\b", "\\b")
            .replace("\u000c", "\\f")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t") + "\""
}

/** The timeouts of a default `OkHttpClient()`, which the TTS clients used before they shared the app pool. */
internal fun okhttp3.OkHttpClient.Builder.ttsTimeouts() {
    connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
    readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
    writeTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
}
