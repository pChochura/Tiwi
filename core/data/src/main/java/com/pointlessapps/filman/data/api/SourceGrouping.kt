package com.pointlessapps.filman.data.api

import com.pointlessapps.filman.config.DeviceVideoCapabilities
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo
import com.pointlessapps.filman.data.local.SettingsConstants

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

    /** File size in GB parsed from the title text (the API puts it there, e.g. "19.27 GB"), or null. */
    fun sizeGb(video: ExtractedVideo): Double? {
        val m = sizeInTitle.find(video.filename) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        return if (m.groupValues[2].equals("mb", ignoreCase = true)) value / 1024.0 else value
    }

    const val HEAVY_FILE_GB = 12.0

    /**
     * Resolution used for auto ordering. A 2160p file above [HEAVY_FILE_GB] is ranked just below every 1080p
     * source: it starts slowly, rebuffers on typical connections and often cannot be decoded.
     * Mirrors `autoResolution` in web/src/data/api/videoUrlResolver.js, except that Android also puts
     * resolutions its hardware cannot decode last.
     */
    fun autoResolution(
        video: ExtractedVideo,
        canDecode: (Int) -> Boolean = DeviceVideoCapabilities::canDecode,
    ): Int {
        val res = VideoQualityUtils.decodableResolution(video.quality, canDecode)
        val gb = sizeGb(video)
        return if (res >= 2160 && gb != null && gb > HEAVY_FILE_GB) 1079 else res
    }

    /** Rank for sorting (lower is better), honouring the auto-mode size rule. */
    fun autoRank(
        video: ExtractedVideo,
        preferred: String,
        canDecode: (Int) -> Boolean = DeviceVideoCapabilities::canDecode,
    ): Int {
        val pref = preferred.lowercase().trim()
        if (pref == SettingsConstants.Quality.AUTO || pref.isBlank()) {
            val res = autoResolution(video, canDecode)
            return if (res > 0) -res else 0
        }
        return VideoQualityUtils.qualityRank(video.quality, video.version, preferred)
    }

    /**
     * Lower is better. Within one provider and resolution, avoid REMUX and very large files because they
     * start slowly and rebuffer on typical connections. Embed pages start slower than any direct file.
     */
    fun mirrorPenalty(video: ExtractedVideo): Int {
        val text = "${video.filename} ${video.serverName}".lowercase()
        var penalty = 0
        if (text.contains("remux")) penalty += 3
        if (isEmbedPage(video.url)) penalty += 10
        val sizeGb = sizeGb(video)
        if (sizeGb != null) {
            if (sizeGb > 12) penalty += 2 else if (sizeGb > 6) penalty += 1
        }
        return penalty
    }

    /**
     * Next source to try after [current] stops working. Order: same provider and resolution, same provider,
     * then everything else. [candidates] must already be sorted best-first. Inside the first two tiers,
     * mirrors on a host that already failed (or is failing now) go last and smaller files go first, so a
     * retry does not hit the same slow host with the same huge file again.
     */
    fun pickFallback(
        candidates: List<ExtractedVideo>,
        current: ExtractedVideo?,
        failedUrls: Set<String>,
    ): ExtractedVideo? {
        val untried = candidates.filter { it.url !in failedUrls && it.url != current?.url }
        if (current == null) return untried.firstOrNull()
        val badHosts = (failedUrls + current.url).mapNotNull { hostOf(it) }.toSet()
        fun List<ExtractedVideo>.preferFreshHostAndSmaller(): ExtractedVideo? = sortedWith(
            compareBy<ExtractedVideo> { hostOf(it.url) in badHosts }
                .thenBy { sizeGb(it) ?: Double.MAX_VALUE },
        ).firstOrNull()
        return untried.filter { isSameGroupAndResolution(it, current) }.preferFreshHostAndSmaller()
            ?: untried.filter { groupKey(it) == groupKey(current) }.preferFreshHostAndSmaller()
            ?: untried.firstOrNull()
    }

    private fun hostOf(url: String): String? =
        runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()
}
