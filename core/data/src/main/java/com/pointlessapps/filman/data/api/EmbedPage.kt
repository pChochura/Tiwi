package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.api.extractors.ExtractedVideo

private val embedPage = Regex(
    """^https?://((www\.)?ekino[a-z0-9-]*\.[a-z]+/watch/f/|ebd\.cda\.pl/|(www\.)?vider\.info/embed/)""",
    RegexOption.IGNORE_CASE,
)

/**
 * True for sources that are a web page with a player instead of a media file. ExoPlayer cannot open them;
 * they play in a WebView. The Stream API returns them when it cannot resolve the file itself: always for
 * Ekino, whose hosters sit behind a browser check, and as a fallback for CDA and Vider.
 */
fun isEmbedPage(url: String): Boolean = embedPage.containsMatchIn(url)

/**
 * Sources the app may start by itself. Embed pages are slow and can ask the viewer to pass a browser check, so
 * they only play when picked from the source list.
 */
fun List<ExtractedVideo>.autoPlayable(): List<ExtractedVideo> = filterNot { isEmbedPage(it.url) }
