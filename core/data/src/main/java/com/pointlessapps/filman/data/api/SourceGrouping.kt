package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.data.api.extractors.ExtractedVideo

/**
 * Source grouping shared by the sources menu, quality menu and silent failover.
 * Mirrors `providerKey` / `sourceGroupKey` in web/src/data/api/videoUrlResolver.js.
 */
object SourceGrouping {
    private val fourKHdHub = Regex("""(^|[^a-z0-9])4k\s*hd(hub)?\b""")
    private val bracketed = Regex("""[\[(][^\])]*[\])]""")
    private val sizeToken = Regex("""\b\d+(\.\d+)?\s?(gb|mb)\b""")
    private val qualityToken = Regex("""\b(\d{3,4}p|[248]k|uhd|fhd|hd|sd|hdr|dv)\b""")
    private val nonAlnum = Regex("""[^\p{L}\p{N}]+""")
    private val sizeInTitle = Regex("""(\d+(?:\.\d+)?)\s?(gb|mb)""", RegexOption.IGNORE_CASE)

    /** Canonical provider name with quality, size and bracket noise removed. */
    fun providerKey(video: ExtractedVideo): String {
        var name = video.serverName.lowercase().trim()
        if (fourKHdHub.containsMatchIn(name)) return "4khdhub"
        name = name
            .replace(bracketed, " ")
            .replace(sizeToken, " ")
            .replace(qualityToken, " ")
            .replace(nonAlnum, " ")
            .trim()
        return name.ifEmpty { video.serverName.lowercase().trim() }
    }

    fun displayProvider(video: ExtractedVideo): String {
        val key = providerKey(video)
        return if (key == "4khdhub") "4KHDHub" else key.split(' ')
            .joinToString(" ") { part -> part.replaceFirstChar { it.titlecase() } }
    }

    /** Key for the sources menu: website + provider + version. Resolutions live in the quality menu. */
    fun groupKey(video: ExtractedVideo): String = listOf(
        video.sourceWebsite.trim().lowercase(),
        providerKey(video),
        video.version.trim().lowercase(),
    ).joinToString("|||")

    /** Resolution bucket used to decide which mirrors are interchangeable. */
    fun resolution(video: ExtractedVideo): Int =
        VideoQualityUtils.parseQualityResolution(video.quality)

    fun isSameGroupAndResolution(a: ExtractedVideo, b: ExtractedVideo): Boolean =
        groupKey(a) == groupKey(b) && resolution(a) == resolution(b)

    /**
     * Lower is better. Within one provider and resolution, avoid REMUX and very large files because they
     * start slowly and rebuffer on typical connections.
     */
    fun mirrorPenalty(video: ExtractedVideo): Int {
        val text = "${video.filename} ${video.serverName}".lowercase()
        var penalty = 0
        if (text.contains("remux")) penalty += 3
        val sizeGb = sizeInTitle.find(video.filename)?.let { m ->
            val value = m.groupValues[1].toDoubleOrNull() ?: return@let null
            if (m.groupValues[2].equals("mb", ignoreCase = true)) value / 1024.0 else value
        }
        if (sizeGb != null) {
            if (sizeGb > 12) penalty += 2 else if (sizeGb > 6) penalty += 1
        }
        return penalty
    }

    /**
     * Next source to try after [current] stops working. Order: same provider and resolution, same provider,
     * then everything else. [candidates] must already be sorted best-first.
     */
    fun pickFallback(
        candidates: List<ExtractedVideo>,
        current: ExtractedVideo?,
        failedUrls: Set<String>,
    ): ExtractedVideo? {
        val untried = candidates.filter { it.url !in failedUrls && it.url != current?.url }
        if (current == null) return untried.firstOrNull()
        return untried.firstOrNull { isSameGroupAndResolution(it, current) }
            ?: untried.firstOrNull { groupKey(it) == groupKey(current) }
            ?: untried.firstOrNull()
    }
}
