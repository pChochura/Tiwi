package com.pointlessapps.filman.ui.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.pointlessapps.filman.data.telemetry.Diag
import com.pointlessapps.filman.ui.core.PlayerConstants
import com.pointlessapps.filman.ui.core.configureBrowserSession
import com.pointlessapps.filman.ui.core.isPlayerAdHost
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * Plays the film found on an embed page. The page's own `<video>` does the work; `embed_player.js` runs in
 * every frame, starts and isolates it, and follows the state kept here. Being a [Player], it plugs into the
 * same controls, lektor, media session and health checks as ExoPlayer.
 */
@OptIn(UnstableApi::class)
internal class WebVideoPlayer(
    context: Context,
    private val pageUrl: String,
    headers: Map<String, String>,
    startPositionMs: Long,
    playWhenReady: Boolean,
    /** The page waits for the viewer to pass a browser check, or no longer does. */
    private val onChallengeChanged: (Boolean) -> Unit,
) : SimpleBasePlayer(Looper.getMainLooper()) {

    val view = WebView(context)

    private val mediaItem = MediaItem.fromUri(pageUrl)
    private val frames = LinkedHashSet<JavaScriptReplyProxy>()
    private var filmFrame: JavaScriptReplyProxy? = null

    private var wantsToPlay = playWhenReady
    private var playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
    private var speed = 1f
    private var webVolume = 1f
    private var fit = "contain"

    private var webState = Player.STATE_BUFFERING
    private var positionMs = startPositionMs
    private var durationMs = C.TIME_UNSET
    private var webVideoSize = VideoSize.UNKNOWN
    private var error: PlaybackException? = null
    private var seekSentAt = Long.MIN_VALUE / 2
    private var isReleased = false

    init {
        configureWebView()
        val referer = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }
        view.loadUrl(pageUrl, listOfNotNull(referer).associate { "Referer" to it.value })
    }

    fun setAspectRatio(mode: Int) {
        fit = when (mode) {
            PlayerConstants.AspectRatio.CROP -> "cover"
            PlayerConstants.AspectRatio.STRETCH -> "fill"
            else -> "contain"
        }
        sendToFrames { put("fit", fit) }
    }

    // --- Player ---

    override fun getState(): State {
        val isAdvancing = wantsToPlay && webState == Player.STATE_READY
        return State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlayWhenReady(wantsToPlay, playWhenReadyReason)
            .setPlaybackState(webState)
            .setPlayerError(error)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setVolume(webVolume)
            .setVideoSize(webVideoSize)
            .setPlaylist(
                listOf(
                    MediaItemData.Builder(pageUrl)
                        .setMediaItem(mediaItem)
                        .setIsSeekable(true)
                        .setDurationUs(if (durationMs == C.TIME_UNSET) C.TIME_UNSET else durationMs * 1000)
                        .build(),
                ),
            )
            .setContentPositionMs(
                if (isAdvancing) {
                    PositionSupplier.getExtrapolating(positionMs, speed)
                } else {
                    PositionSupplier.getConstant(positionMs)
                },
            )
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        positionMs = currentPosition
        wantsToPlay = playWhenReady
        playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
        return send { put("playing", playWhenReady) }
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        this.positionMs = if (positionMs == C.TIME_UNSET) 0L else positionMs
        seekSentAt = SystemClock.elapsedRealtime()
        if (webState == Player.STATE_ENDED) webState = Player.STATE_BUFFERING
        return send { put("seekTo", this@WebVideoPlayer.positionMs / 1000.0) }
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        positionMs = currentPosition
        speed = playbackParameters.speed
        return send { put("rate", speed.toDouble()) }
    }

    override fun handleSetVolume(volume: Float, volumeOperationType: Int): ListenableFuture<*> {
        webVolume = volume.coerceIn(0f, 1f)
        return send { put("volume", webVolume.toDouble()) }
    }

    override fun handleRelease(): ListenableFuture<*> {
        isReleased = true
        frames.clear()
        view.stopLoading()
        view.destroy()
        return Futures.immediateVoidFuture()
    }

    private fun send(build: JSONObject.() -> Unit): ListenableFuture<*> {
        sendToFrames(build)
        return Futures.immediateVoidFuture()
    }

    /** Every frame gets every command: until the film shows up, any of them may turn out to hold it. */
    private fun sendToFrames(build: JSONObject.() -> Unit) {
        val message = JSONObject().apply(build).toString()
        frames.forEach { it.postMessage(message) }
    }

    // --- Messages from the page. Any frame can send them, so they only ever describe playback. ---

    private fun onFrameMessage(text: String, frame: JavaScriptReplyProxy, isMainFrame: Boolean) {
        if (isReleased || error != null) return
        val message = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return
        }
        when (message.optString("type")) {
            "hello" -> {
                if (isMainFrame) {
                    frames.clear()
                    onChallengeChanged(false)
                    onFilmLost()
                }
                frames += frame
                frame.postMessage(
                    JSONObject()
                        .put("playing", wantsToPlay)
                        .put("rate", speed.toDouble())
                        .put("volume", webVolume.toDouble())
                        .put("fit", fit)
                        .put("startAt", positionMs / 1000.0)
                        .toString(),
                )
            }

            "challenge" -> if (filmFrame == null) onChallengeChanged(message.optBoolean("waiting"))
            "state" -> if (filmFrame == null || filmFrame == frame) onFilmState(message, frame)
            "lost" -> if (filmFrame == frame) onFilmLost()
            "error" -> if (filmFrame == null || filmFrame == frame) {
                // A dead page may keep reloading itself.
                view.stopLoading()
                fail(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, "The page reported a dead video")
            }
        }
    }

    private fun onFilmState(message: JSONObject, frame: JavaScriptReplyProxy) {
        val position = (message.optDouble("position", -1.0) * 1000).toLong()
        val duration = (message.optDouble("duration", 0.0) * 1000).toLong()
        if (position < 0 || duration <= 0) return
        if (filmFrame == null) {
            filmFrame = frame
            onChallengeChanged(false)
        }

        // A report sent before the page saw the last seek would make the seek bar jump back for a moment.
        val isStale = SystemClock.elapsedRealtime() - seekSentAt < SEEK_SETTLE_MS &&
            abs(position - positionMs) > SEEK_TOLERANCE_MS
        if (!isStale) positionMs = position.coerceAtMost(duration)
        durationMs = duration
        webVideoSize = VideoSize(message.optInt("width").coerceAtLeast(0), message.optInt("height").coerceAtLeast(0))
        webState = when {
            message.optBoolean("ended") -> Player.STATE_ENDED
            isStale || message.optBoolean("buffering") -> Player.STATE_BUFFERING
            else -> Player.STATE_READY
        }
        // Another app took the audio focus, or the hoster stopped the film: show it as paused.
        if (webState == Player.STATE_READY && wantsToPlay && message.optBoolean("paused")) {
            wantsToPlay = false
            playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE
            sendToFrames { put("playing", false) }
        }
        invalidateState()
    }

    private fun onFilmLost() {
        if (filmFrame != null) positionMs = currentPosition
        filmFrame = null
        webState = Player.STATE_BUFFERING
        invalidateState()
    }

    private fun fail(code: Int, reason: String) {
        if (isReleased || error != null) return
        error = PlaybackException(reason, null, code)
        webState = Player.STATE_IDLE
        invalidateState()
    }

    // --- WebView ---

    @SuppressLint("RequiresFeature") // isSupported() is checked before a player is created.
    private fun configureWebView() = with(view) {
        // Compose defaults to WRAP_CONTENT, with which a WebView lays pages out in a viewport of no height.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.BLACK)
        // The controls above own the focus; only the challenge pointer sends touches here.
        isFocusable = false
        isFocusableInTouchMode = false
        configureBrowserSession()
        settings.mediaPlaybackRequiresUserGesture = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        // Pop-ups arrive in onCreateWindow, which refuses them, instead of replacing the page.
        settings.setSupportMultipleWindows(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

        val script = context.assets.open(SCRIPT_ASSET).bufferedReader().use { it.readText() }
        WebViewCompat.addWebMessageListener(this, BRIDGE_NAME, ANY_ORIGIN) { _, message, _, isMainFrame, reply ->
            if (message.type == WebMessageCompat.TYPE_STRING) {
                message.data?.let { onFrameMessage(it, reply, isMainFrame) }
            }
        }
        WebViewCompat.addDocumentStartJavaScript(this, script, ANY_ORIGIN)
        webViewClient = EmbedWebViewClient()
        webChromeClient = EmbedWebChromeClient()
    }

    private inner class EmbedWebViewClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val isWeb = request.url.scheme == "https" || request.url.scheme == "http"
            // Once the film is on, the only reason to leave the page is an ad.
            return !isWeb || isPlayerAdHost(request.url.host) || (request.isForMainFrame && filmFrame != null)
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            when {
                request.isForMainFrame -> null
                isPlayerAdHost(request.url.host) -> emptyResponse()
                request.url.host == RETIRED_EKINO_HOST -> loadFromEkino(request.url)
                else -> null
            }

        /**
         * Ekino's embed page still takes jQuery from the site's old domain, which no longer resolves. Without it
         * the page never gets past its first step, so the same file is served from the live domain.
         */
        private fun loadFromEkino(url: Uri): WebResourceResponse {
            val live = url.buildUpon().scheme("https").encodedAuthority(pageUrl.toUri().encodedAuthority).build()
            return try {
                val connection = URL(live.toString()).openConnection() as HttpURLConnection
                connection.connectTimeout = ASSET_TIMEOUT_MS
                connection.readTimeout = ASSET_TIMEOUT_MS
                val type = connection.contentType?.substringBefore(';') ?: "application/javascript"
                WebResourceResponse(type, "UTF-8", connection.inputStream)
            } catch (e: IOException) {
                Diag.w("WebVideoPlayer", "Loading an Ekino script failed", e)
                emptyResponse()
            }
        }

        private fun emptyResponse() = WebResourceResponse(
            "text/plain", "UTF-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)),
        )

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame || filmFrame != null) return
            when (error.errorCode) {
                ERROR_HOST_LOOKUP, ERROR_CONNECT, ERROR_TIMEOUT, ERROR_IO ->
                    fail(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, "The embed page did not load")
            }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            // 403 and 503 are how Cloudflare serves its check, so they are not final.
            if (request.isForMainFrame && response.statusCode in DEAD_PAGE_STATUSES) {
                fail(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, "The embed page returned ${response.statusCode}")
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            fail(PlaybackException.ERROR_CODE_UNSPECIFIED, "The WebView renderer is gone")
            return true
        }
    }

    /** Refuses everything the page could put on top of the film. */
    private class EmbedWebChromeClient : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, result: Message) = false

        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult) = result.dismiss()

        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult) = result.dismiss()

        override fun onJsPrompt(
            view: WebView,
            url: String,
            message: String,
            defaultValue: String?,
            result: JsPromptResult,
        ) = result.dismiss()

        override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean {
            result.confirm()
            return true
        }

        private fun JsResult.dismiss(): Boolean {
            cancel()
            return true
        }
    }

    companion object {
        private const val SCRIPT_ASSET = "embed_player.js"
        private const val BRIDGE_NAME = "tiwiPlayer"
        private const val RETIRED_EKINO_HOST = "ekino-tv.pl"
        private const val ASSET_TIMEOUT_MS = 8_000
        private const val SEEK_SETTLE_MS = 1_500L
        private const val SEEK_TOLERANCE_MS = 3_000L
        private val ANY_ORIGIN = setOf("*")
        private val DEAD_PAGE_STATUSES = setOf(404, 410, 500, 502, 504)
        private val COMMANDS = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_SEEK_BACK,
                Player.COMMAND_SEEK_FORWARD,
                Player.COMMAND_SET_SPEED_AND_PITCH,
                Player.COMMAND_GET_VOLUME,
                Player.COMMAND_SET_VOLUME,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_RELEASE,
            )
            .build()

        /** Old WebViews cannot run a script inside the hoster's frame, which is where the film is. */
        fun isSupported(): Boolean =
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    }
}
