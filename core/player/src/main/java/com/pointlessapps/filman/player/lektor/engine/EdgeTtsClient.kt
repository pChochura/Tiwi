package com.pointlessapps.filman.player.lektor.engine

import com.pointlessapps.filman.data.model.LektorEdgeVoiceOptions
import com.pointlessapps.filman.player.lektor.model.LektorVoice
import com.pointlessapps.filman.data.api.NetworkClient
import com.pointlessapps.filman.data.telemetry.Diag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class EdgeSynthesisResult(
    val audio: ByteArray,
    val speechStartMs: Long? = null,
    val speechEndMs: Long? = null,
    val mimeType: String = "audio/mpeg",
) {
    val speechDurationMs: Long?
        get() = if (speechStartMs != null && speechEndMs != null && speechEndMs > speechStartMs) {
            speechEndMs - speechStartMs
        } else {
            null
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EdgeSynthesisResult) return false
        return audio.contentEquals(other.audio) &&
                speechStartMs == other.speechStartMs &&
                speechEndMs == other.speechEndMs
    }

    override fun hashCode(): Int {
        var result = audio.contentHashCode()
        result = 31 * result + (speechStartMs?.hashCode() ?: 0)
        result = 31 * result + (speechEndMs?.hashCode() ?: 0)
        return result
    }
}

@Serializable
private data class EdgeMetadataEnvelope(
    @SerialName("Metadata") val metadata: List<EdgeMetadataItem> = emptyList(),
)

@Serializable
private data class EdgeMetadataItem(
    @SerialName("Type") val type: String? = null,
    @SerialName("Data") val data: EdgeMetadataData? = null,
)

@Serializable
private data class EdgeMetadataData(
    @SerialName("Offset") val offset: Long? = null,
    @SerialName("Duration") val duration: Long? = null,
)

class EdgeTtsClient(private val client: OkHttpClient = NetworkClient.derived { ttsTimeouts() }) {
    private val synthesisMutex = Mutex()

    @Volatile
    private var session: WebSocketSession? = null

    fun close() {
        val current = session
        session = null
        current?.close()
    }

    suspend fun synthesize(
        text: String,
        voice: LektorVoice = LektorVoice.EDGE,
        rate: String = LektorEdgeVoiceOptions.DEFAULT_RATE,
        pitch: String = LektorEdgeVoiceOptions.DEFAULT_PITCH,
        volume: String = LektorEdgeVoiceOptions.DEFAULT_VOLUME,
    ): ByteArray = synthesizeWithMetadata(text, voice, rate, pitch, volume).audio

    suspend fun synthesizeWithMetadata(
        text: String,
        voice: LektorVoice = LektorVoice.EDGE,
        rate: String = LektorEdgeVoiceOptions.DEFAULT_RATE,
        pitch: String = LektorEdgeVoiceOptions.DEFAULT_PITCH,
        volume: String = LektorEdgeVoiceOptions.DEFAULT_VOLUME,
    ): EdgeSynthesisResult {
        if (text.isBlank()) {
            return EdgeSynthesisResult(
                audio = ByteArray(0),
                speechStartMs = null,
                speechEndMs = null,
            )
        }
        require(voice.isOnline) { "Voice must be an Edge neural voice" }

        return try {
            executeSynthesize(text, voice, rate, pitch, volume)
        } catch (e: SpeechConnectionException) {
            if (e.code == 403) {
                if (e.serverDate == null) {
                    syncClockSkewFromServer()
                }
                executeSynthesize(text, voice, rate, pitch, volume)
            } else {
                throw e
            }
        }
    }

    private suspend fun syncClockSkewFromServer() {
        withContext(Dispatchers.IO) {
            try {
                val syncRequest = Request.Builder()
                    .url(VOICE_LIST_URL)
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(syncRequest).execute().use { resp ->
                    val serverDate = parseDateHeader(resp)
                    if (serverDate != null) {
                        val serverSeconds = serverDate.time / 1000L
                        val localSeconds = System.currentTimeMillis() / 1000L
                        clockSkewSeconds.set(serverSeconds - localSeconds)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.w("EdgeTtsClient", "Clock skew sync failed", e)
            }
        }
    }

    private suspend fun executeSynthesize(
        text: String,
        voice: LektorVoice,
        rate: String,
        pitch: String,
        volume: String,
    ): EdgeSynthesisResult = synthesisMutex.withLock {
        val reused = session != null
        try {
            synthesizeOnSession(text, voice, rate, pitch, volume)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpeechConnectionException) {
            throw e
        } catch (e: IOException) {
            if (!reused) throw e
            // Reused WebSocket may have been closed while idle; reconnect once transparently.
            synthesizeOnSession(text, voice, rate, pitch, volume)
        }
    }

    private suspend fun synthesizeOnSession(
        text: String,
        voice: LektorVoice,
        rate: String,
        pitch: String,
        volume: String,
    ): EdgeSynthesisResult {
        val activeSession = ensureConnectedSession()
        val requestId = UUID.randomUUID().toString().replace("-", "")
        val turn = ActiveTurn(requestId)
        activeSession.activeTurn = turn

        val timestamp = timestamp(System.currentTimeMillis() + (clockSkewSeconds.get() * 1000L))
        if (!activeSession.webSocket.send(
                ssmlMessage(
                    requestId,
                    timestamp,
                    text,
                    voice,
                    rate,
                    pitch,
                    volume,
                ),
            )
        ) {
            closeSession(activeSession)
            throw IOException("Could not send speech request")
        }

        try {
            return withTimeoutOrNull(REQUEST_TIMEOUT_MS) { turn.result.await() }
                ?: run {
                    closeSession(activeSession)
                    throw IOException("Speech request timed out")
                }
        } catch (e: CancellationException) {
            closeSession(activeSession)
            throw e
        } finally {
            if (activeSession.activeTurn === turn) {
                activeSession.activeTurn = null
            }
        }
    }

    private suspend fun ensureConnectedSession(): WebSocketSession {
        session?.let { existing ->
            if (!existing.closed) return existing
        }

        val newSession = WebSocketSession()
        session = newSession
        val request = buildWebSocketRequest()
        newSession.webSocket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val timestamp =
                        timestamp(System.currentTimeMillis() + (clockSkewSeconds.get() * 1000L))
                    if (!webSocket.send(configMessage(timestamp))) {
                        newSession.openDeferred.completeExceptionally(IOException("Could not send speech config"))
                        closeSession(newSession)
                    } else {
                        newSession.openDeferred.complete(Unit)
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val path = headers(text.substringBefore("\r\n\r\n"))["path"]
                    val turn = newSession.activeTurn ?: return
                    when (path) {
                        "audio.metadata" -> {
                            val body = text.substringAfter("\r\n\r\n", "")
                            parseWordBoundaryRangeMs(body)?.let { (startMs, endMs) ->
                                turn.minSpeechStartMs =
                                    turn.minSpeechStartMs?.let { minOf(it, startMs) } ?: startMs
                                turn.maxSpeechEndMs =
                                    turn.maxSpeechEndMs?.let { maxOf(it, endMs) } ?: endMs
                            }
                        }

                        "turn.end" -> {
                            newSession.activeTurn = null
                            if (turn.audio.size() == 0) {
                                turn.result.completeExceptionally(IOException("Speech response contained no audio"))
                            } else {
                                turn.result.complete(
                                    EdgeSynthesisResult(
                                        audio = turn.audio.toByteArray(),
                                        speechStartMs = turn.minSpeechStartMs,
                                        speechEndMs = turn.maxSpeechEndMs,
                                    ),
                                )
                            }
                        }

                        "turn.start", "response" -> Unit
                        else -> {
                            turn.result.completeExceptionally(IOException("Unexpected speech response path: $path"))
                            closeSession(newSession)
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val turn = newSession.activeTurn ?: return
                    try {
                        val payload = parseAudioFrame(bytes.toByteArray())
                        if (turn.audio.size() + payload.size > MAX_AUDIO_BYTES) {
                            throw IOException("Speech audio exceeds size limit")
                        }
                        turn.audio.write(payload)
                    } catch (e: IOException) {
                        turn.result.completeExceptionally(e)
                        closeSession(newSession)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val httpCode = response?.code
                    val serverDate = parseDateHeader(response)
                    val err = if (httpCode == 403) {
                        if (serverDate != null) {
                            val serverSeconds = serverDate.time / 1000L
                            val localSeconds = System.currentTimeMillis() / 1000L
                            clockSkewSeconds.set(serverSeconds - localSeconds)
                        }
                        SpeechConnectionException(httpCode, serverDate, t)
                    } else {
                        IOException(
                            "Speech connection failed (HTTP ${httpCode ?: "unavailable"})",
                            t,
                        )
                    }
                    newSession.failAndClose(err)
                    if (session === newSession) session = null
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    val err = IOException("Speech connection closed before completion ($code)")
                    newSession.failAndClose(err)
                    if (session === newSession) session = null
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    val err = IOException("Speech connection closed before completion ($code)")
                    newSession.failAndClose(err)
                    if (session === newSession) session = null
                    webSocket.close(code, null)
                }
            },
        )

        val opened = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
            newSession.openDeferred.await()
            true
        }
        if (opened != true) {
            closeSession(newSession)
            throw IOException("Speech connection timed out")
        }
        return newSession
    }

    private fun closeSession(target: WebSocketSession) {
        if (session === target) session = null
        target.close()
    }

    private class ActiveTurn(val requestId: String) {
        val result = CompletableDeferred<EdgeSynthesisResult>()
        val audio = ByteArrayOutputStream()
        var minSpeechStartMs: Long? = null
        var maxSpeechEndMs: Long? = null
    }

    private class WebSocketSession {
        lateinit var webSocket: WebSocket
        val openDeferred = CompletableDeferred<Unit>()
        @Volatile
        var activeTurn: ActiveTurn? = null
        @Volatile
        var closed = false

        fun failAndClose(error: Throwable) {
            closed = true
            openDeferred.completeExceptionally(error)
            activeTurn?.result?.completeExceptionally(error)
            activeTurn = null
        }

        fun close() {
            closed = true
            openDeferred.cancel()
            activeTurn?.result?.cancel()
            activeTurn = null
            if (::webSocket.isInitialized) {
                webSocket.cancel()
            }
        }
    }

    private fun buildWebSocketRequest(): Request {
        val skew = clockSkewSeconds.get()
        val nowMillis = System.currentTimeMillis() + (skew * 1000L)
        val nowSeconds = nowMillis / 1000L
        val url = ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("TrustedClientToken", TRUSTED_CLIENT_TOKEN)
            .addQueryParameter("ConnectionId", UUID.randomUUID().toString().replace("-", ""))
            .addQueryParameter("Sec-MS-GEC", gecToken(nowSeconds))
            .addQueryParameter("Sec-MS-GEC-Version", GEC_VERSION)
            .build()
        val muid = UUID.randomUUID().toString().replace("-", "").uppercase(Locale.US)
        return Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
            .header("Accept-Encoding", "gzip, deflate, br, zstd")
            .header("Accept-Language", "pl-PL,pl;q=0.9,en;q=0.5")
            .header("Cookie", "muid=$muid;")
            .build()
    }

    internal class SpeechConnectionException(
        val code: Int?,
        val serverDate: Date?,
        cause: Throwable?,
    ) : IOException("Speech connection failed (HTTP ${code ?: "unavailable"})", cause)

    companion object {
        private const val ENDPOINT =
            "https://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
        private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        private const val GEC_VERSION = "2-143.0.3650.75"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0"
        private const val VOICE_LIST_URL =
            "https://speech.platform.bing.com/consumer/speech/synthesize/readaloud/voices/list" +
                    "?trustedclienttoken=$TRUSTED_CLIENT_TOKEN"
        private const val REQUEST_TIMEOUT_MS = 30_000L
        private const val MAX_AUDIO_BYTES = 2 * 1024 * 1024
        private const val TICKS_PER_MS = 10_000L

        private val metadataJsonParser = Json { ignoreUnknownKeys = true }

        internal val clockSkewSeconds = AtomicLong(0L)

        internal fun gecToken(unixSeconds: Long): String =
            EdgeGecToken.generate(unixSeconds, TRUSTED_CLIENT_TOKEN)

        internal fun parseWordBoundaryRangeMs(metadataJson: String): Pair<Long, Long>? =
            runCatching {
                val envelope =
                    metadataJsonParser.decodeFromString<EdgeMetadataEnvelope>(metadataJson)
                var minStartMs: Long? = null
                var maxEndMs: Long? = null
                for (item in envelope.metadata) {
                    if (item.type != "WordBoundary" && item.type != "SentenceBoundary") continue
                    val offsetTicks = item.data?.offset ?: continue
                    val durationTicks = item.data.duration ?: continue
                    if (offsetTicks < 0L || durationTicks <= 0L) continue
                    val startMs = offsetTicks / TICKS_PER_MS
                    val endMs = (offsetTicks + durationTicks) / TICKS_PER_MS
                    minStartMs = minStartMs?.let { minOf(it, startMs) } ?: startMs
                    maxEndMs = maxEndMs?.let { maxOf(it, endMs) } ?: endMs
                }
                if (minStartMs != null && maxEndMs != null && maxEndMs > minStartMs) {
                    minStartMs to maxEndMs
                } else {
                    null
                }
            }.getOrNull()

        internal fun parseDateHeader(response: Response?): Date? {
            if (response == null) return null
            return try {
                response.headers.getDate("Date")
            } catch (_: Exception) {
                null
            } ?: response.header("Date")?.let { dateStr ->
                try {
                    SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("GMT")
                    }.parse(dateStr)
                } catch (_: Exception) {
                    null
                }
            }
        }

        internal fun timestamp(millis: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(millis))

        internal fun configMessage(timestamp: String): String =
            "X-Timestamp:$timestamp\r\nContent-Type:application/json; charset=utf-8\r\n" +
                    "Path:speech.config\r\n\r\n" +
                    """{"context":{"synthesis":{"audio":{"metadataoptions":""" +
                    """{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"true"},""" +
                    """"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""

        internal fun ssmlMessage(
            requestId: String,
            timestamp: String,
            text: String,
            voice: LektorVoice = LektorVoice.EDGE,
            rate: String = LektorEdgeVoiceOptions.DEFAULT_RATE,
            pitch: String = LektorEdgeVoiceOptions.DEFAULT_PITCH,
            volume: String = LektorEdgeVoiceOptions.DEFAULT_VOLUME,
        ): String {
            val voiceName =
                requireNotNull(voice.edgeVoiceName) { "Voice must be an Edge neural voice" }
            val lang = voiceLanguageTag(voiceName)
            val prosodyBody = buildProsodyBody(text, rate, pitch, volume)
            return "X-RequestId:$requestId\r\nContent-Type:application/ssml+xml\r\n" +
                    "X-Timestamp:$timestamp\r\nPath:ssml\r\n\r\n" +
                    "<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/synthesis\" xml:lang=\"$lang\">" +
                    "<voice name=\"$voiceName\">$prosodyBody</voice></speak>"
        }

        private fun voiceLanguageTag(voiceName: String): String {
            val parts = voiceName.split('-')
            return if (parts.size >= 2) "${parts[0]}-${parts[1]}" else "pl-PL"
        }

        private fun escapeXml(text: String): String = buildString {
            text.codePoints().forEach { code ->
                when (code) {
                    38 -> append("&amp;")
                    60 -> append("&lt;")
                    62 -> append("&gt;")
                    34 -> append("&quot;")
                    39 -> append("&apos;")
                    9, 10, 13 -> appendCodePoint(code)
                    in 0x20..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF -> appendCodePoint(code)
                    else -> append(' ')
                }
            }
        }

        private fun shiftPercent(base: String, delta: Int, min: Int, max: Int): String {
            if (delta == 0) return base
            val parsed = base.trim().removeSuffix("%").toIntOrNull() ?: return base
            val shifted = (parsed + delta).coerceIn(min, max)
            return if (shifted >= 0) "+$shifted%" else "$shifted%"
        }

        private fun shiftHz(base: String, delta: Int, min: Int = -30, max: Int = 30): String {
            if (delta == 0) return base
            val parsed = base.trim().removeSuffix("Hz").toIntOrNull() ?: return base
            val shifted = (parsed + delta).coerceIn(min, max)
            return if (shifted >= 0) "+${shifted}Hz" else "${shifted}Hz"
        }

        private fun buildProsodyBody(
            text: String,
            baseRate: String,
            basePitch: String,
            baseVolume: String,
        ): String {
            val (r, p, v) = clauseProsody(text, baseRate, basePitch, baseVolume)
            return "<prosody rate=\"$r\" pitch=\"$p\" volume=\"$v\">${escapeXml(text)}</prosody>"
        }

        private fun clauseProsody(
            segment: String,
            baseRate: String,
            basePitch: String,
            baseVolume: String,
        ): Triple<String, String, String> {
            val core = segment.trimEnd().trimEnd { it in CLOSING_PUNCT }.trimEnd()
            return when {
                core.endsWith("...") || core.endsWith("…") -> Triple(
                    shiftPercent(baseRate, -6, -30, 45),
                    shiftHz(basePitch, -3),
                    shiftPercent(baseVolume, -6, -50, 30),
                )

                core.endsWith("!") -> Triple(
                    shiftPercent(baseRate, 4, -30, 45),
                    shiftHz(basePitch, 5),
                    shiftPercent(baseVolume, 6, -50, 30),
                )

                core.endsWith("?") -> Triple(
                    baseRate,
                    shiftHz(basePitch, 3),
                    baseVolume,
                )

                else -> Triple(baseRate, basePitch, baseVolume)
            }
        }

        private val CLOSING_PUNCT = setOf('"', '\'', '”', '’', ')', ']', '»')

        internal fun parseAudioFrame(frame: ByteArray): ByteArray {
            if (frame.size < 2) throw IOException("Missing speech frame header length")
            val length = ByteBuffer.wrap(frame, 0, 2).short.toInt() and 0xffff
            if (length > frame.size - 2) throw IOException("Invalid speech frame header length")
            val fields = headers(frame.copyOfRange(2, 2 + length).toString(Charsets.UTF_8))
            if (fields["path"] != "audio") throw IOException("Unexpected binary speech frame")
            val payload = frame.copyOfRange(2 + length, frame.size)
            val contentType = fields["content-type"]
            if ((payload.isNotEmpty() && contentType != "audio/mpeg") ||
                (payload.isEmpty() && contentType != null && contentType != "audio/mpeg")
            ) {
                throw IOException("Unexpected speech audio content type")
            }
            return payload
        }

        private fun headers(header: String): Map<String, String> =
            header.split("\r\n").mapNotNull { line ->
                val separator = line.indexOf(':')
                if (separator <= 0) {
                    null
                } else {
                    line.substring(0, separator).trim().lowercase(Locale.US) to line.substring(
                        separator + 1,
                    ).trim()
                }
            }.toMap()
    }
}
