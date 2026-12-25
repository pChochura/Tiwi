package com.pointlessapps.filman.ui.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.isEmbedPage
import com.pointlessapps.filman.data.api.extractors.Subtitle
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import java.util.Locale

internal fun selectPrefetchCandidates(
    alternatives: List<ExtractedVideo>,
    currentUrl: String,
    alreadyWarmed: Set<String>,
    limit: Int = 3,
): List<ExtractedVideo> = alternatives
    .asSequence()
    .filter { it.url.isNotBlank() && it.url != currentUrl && !isEmbedPage(it.url) }
    .filter { it.url !in alreadyWarmed }
    .distinctBy { it.url }
    .take(limit)
    .toList()

/**
 * Whether the player must rebuild and re-prepare its media source. Only the video itself or the request
 * headers matter; the subtitle list is deliberately not part of the decision.
 */
internal fun needsReprepare(currentUri: String?, videoUrl: String, headersChanged: Boolean): Boolean =
    currentUri != videoUrl || headersChanged

internal fun resolvePlaybackHeaders(
    headers: Map<String, String>,
    defaultUserAgent: String,
): Map<String, String> {
    if (headers.keys.any { it.equals("User-Agent", ignoreCase = true) }) {
        return headers
    }
    return headers + ("User-Agent" to defaultUserAgent)
}

internal fun looksLikeHlsUrl(url: String): Boolean {
    val lower = url.lowercase()
    return lower.contains(".m3u8") ||
            lower.contains("m3u8-proxy") ||
            lower.contains("/hls/") ||
            lower.contains("/hls2/") ||
            lower.contains("sprintcdn")
}

@OptIn(UnstableApi::class)
internal fun inferVideoMimeType(url: String): String? {
    val uri = url.toUri()
    val path = uri.path?.lowercase() ?: ""
    val queryUrl = uri.getQueryParameter("url")?.lowercase() ?: ""
    val host = uri.host?.lowercase() ?: ""
    val fullUrl = url.lowercase()

    // 1. HLS / m3u8 playlists (Filemoon/Byse often use /hls2/ without .m3u8)
    if (looksLikeHlsUrl(url) || path.endsWith("/m3u8-proxy") || path.endsWith(".m3u8") || queryUrl.contains(
            ".m3u8",
        )
    ) {
        return MimeTypes.APPLICATION_M3U8
    }

    // 2. DASH / mpd
    if (path.endsWith(".mpd") || queryUrl.contains(".mpd")) {
        return MimeTypes.APPLICATION_MPD
    }

    // 3. Matroska / MKV
    val isMkv = path.endsWith(".mkv") ||
            queryUrl.contains(".mkv") ||
            fullUrl.contains(".mkv?") ||
            fullUrl.contains(".mkv&") ||
            fullUrl.endsWith(".mkv") ||
            host.contains("googleusercontent.com") ||
            queryUrl.contains("googleusercontent.com") ||
            (path.endsWith("/ts-proxy") && (queryUrl.contains("mkv") || queryUrl.contains("pixeldrain") || queryUrl.contains(
                "workers.dev",
            ))) ||
            fullUrl.contains("pixeldrain")

    if (isMkv && !path.endsWith(".mp4") && !queryUrl.contains(".mp4")) {
        return MimeTypes.VIDEO_MATROSKA
    }

    // 4. MP4
    if (path.endsWith(".mp4") || queryUrl.contains(".mp4") ||
        fullUrl.contains(".mp4?") || fullUrl.contains(".mp4&") || fullUrl.endsWith(".mp4")
    ) {
        return MimeTypes.VIDEO_MP4
    }

    // 5. WebM
    if (path.endsWith(".webm") || queryUrl.contains(".webm")) {
        return MimeTypes.VIDEO_WEBM
    }

    // 6. TS segments / MPEG-TS
    if (path.endsWith(".ts") || queryUrl.contains(".ts")) {
        return MimeTypes.VIDEO_MP2T
    }

    return null
}

@OptIn(UnstableApi::class)
internal fun buildMediaSource(
    videoUrl: String,
    audioUrl: String?,
    subtitles: List<Subtitle>,
    mediaSourceFactory: DefaultMediaSourceFactory,
): MediaSource {
    val mediaItemBuilder = MediaItem.Builder().setUri(videoUrl)
    val inferredMime = inferVideoMimeType(videoUrl)
    if (inferredMime != null) {
        mediaItemBuilder.setMimeType(inferredMime)
    }
    if (subtitles.isNotEmpty()) {
        mediaItemBuilder.setSubtitleConfigurations(
            subtitles.map { subtitle ->
                MediaItem.SubtitleConfiguration
                    .Builder(subtitle.url.toUri())
                    .setId(subtitle.url)
                    .setMimeType(getMimeType(subtitle.url))
                    .setLanguage(subtitle.language)
                    .setLabel(subtitle.label)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            },
        )
    }

    if (audioUrl == null) {
        return mediaSourceFactory.createMediaSource(mediaItemBuilder.build())
    }

    val sources = mutableListOf<MediaSource>()
    sources.add(mediaSourceFactory.createMediaSource(mediaItemBuilder.build()))
    sources.add(mediaSourceFactory.createMediaSource(MediaItem.fromUri(audioUrl)))

    return MergingMediaSource(true, *sources.toTypedArray())
}

internal fun getMimeType(url: String) =
    when {
        url.contains("fmt=ttml") || url.contains(".ttml") || url.contains(".xml") -> MimeTypes.APPLICATION_TTML
        url.contains("fmt=vtt") || url.contains(".vtt") -> MimeTypes.TEXT_VTT
        url.contains(".srt") -> MimeTypes.APPLICATION_SUBRIP
        else -> MimeTypes.TEXT_VTT
    }

internal data class AudioTrackReference(
    val id: String,
    val group: Tracks.Group,
    val trackIndex: Int,
)

internal fun audioTrackReferences(tracks: Tracks): List<AudioTrackReference> =
    tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.flatMapIndexed { groupIndex, group ->
        (0 until group.length).map { trackIndex ->
            AudioTrackReference("$groupIndex:$trackIndex", group, trackIndex)
        }
    }

internal fun getAudioTrackLabel(
    context: Context,
    format: Format,
    trackIndex: Int,
): String {
    val rawLabel = format.label?.trim()
    if (!rawLabel.isNullOrBlank()) {
        return rawLabel
    }

    val lang = format.language?.trim()
    if (!lang.isNullOrBlank() && lang != "und") {
        val locale = Locale.forLanguageTag(lang)
        val displayLang = locale.getDisplayLanguage(Locale.getDefault())
        if (displayLang.isNotBlank()) {
            val capitalized =
                displayLang.replaceFirstChar {
                    if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
                }
            val channelInfo =
                when (format.channelCount) {
                    6 -> " (5.1)"
                    8 -> " (7.1)"
                    2 -> " (Stereo)"
                    else -> ""
                }
            return "$capitalized$channelInfo"
        }
    }

    return context.getString(R.string.player_audio_track_default, trackIndex + 1)
}

/**
 * Whether a fatal player error means the stream itself could not be loaded (network, HTTP status,
 * container or manifest problems). Decoder, audio sink and DRM errors are device problems.
 */
internal fun isStreamFailure(errorCode: Int): Boolean = when (errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
    PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    -> true

    else -> false
}


internal const val MAX_TRANSIENT_RETRIES = 3

/** Connection drops that usually heal on their own; bad status, missing files or malformed data do not. */
internal fun isTransientNetworkError(errorCode: Int): Boolean = when (errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    -> true

    else -> false
}

/** Backoff before retry number [attempt] (0-based): 1 s, 2 s, 4 s. */
internal fun transientRetryDelayMs(attempt: Int): Long = 1_000L shl attempt.coerceIn(0, 4)

/** True when the device has a validated internet connection. Unknown state counts as online. */
internal fun isDeviceOnline(context: android.content.Context): Boolean {
    val manager = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
        as? android.net.ConnectivityManager ?: return true
    val capabilities = runCatching { manager.getNetworkCapabilities(manager.activeNetwork) }.getOrNull()
        ?: return false
    return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
