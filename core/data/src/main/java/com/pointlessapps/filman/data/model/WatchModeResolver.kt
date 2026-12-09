package com.pointlessapps.filman.data.model

import com.pointlessapps.filman.data.api.SourceGrouping
import com.pointlessapps.filman.data.api.extractors.ExtractedVideo

/** What the viewer hears/reads. Shared by the player's quick mode row and the startup defaults. */
enum class WatchMode(val value: String) {
    ORIGINAL("original"),
    SUBTITLES("subtitles"),
    LEKTOR("lektor"),
    DUBBING("dubbing");

    companion object {
        fun fromValue(value: String?): WatchMode? =
            entries.find { it.value.equals(value, ignoreCase = true) }
    }
}

/** The audio layer a source carries, derived from its version, filename and server name. */
enum class SourceAudioKind {
    ORIGINAL,
    LEKTOR,
    DUBBING,
    SUBTITLED,
}

/**
 * Mode-to-source rules. Mirrors web/src/data/models/watchModeResolver.js.
 */
object WatchModeResolver {

    /**
     * [isPolishProduction] matters for a bare "pl" version: on a Polish title it is the original audio, on a
     * foreign title it is a Polish audio layer (treated as voice-over).
     */
    fun classify(video: ExtractedVideo, isPolishProduction: Boolean = false): SourceAudioKind {
        val v = video.version.lowercase().trim()
        val f = video.filename.lowercase()
        val s = video.serverName.lowercase()
        val isLektor = v.contains("lektor") || v.contains("lek") ||
                f.contains("lektor") || f.contains("pllek") || s.contains("lektor")
        if (isLektor) return SourceAudioKind.LEKTOR
        val isDub = v.contains("dub") || f.contains("dubbing") || f.contains("pldub") || s.contains("dubbing")
        if (isDub) return SourceAudioKind.DUBBING
        val isSubtitled = v.contains("napisy") || v.contains("sub") ||
                f.contains("plsub") || f.contains("napisy") || s.contains("napisy")
        if (isSubtitled) return SourceAudioKind.SUBTITLED
        val isBarePolish = v == "pl" || v == "pol" || f.contains(".pl.") || f.contains("[pl]")
        if (isBarePolish && !isPolishProduction) return SourceAudioKind.LEKTOR
        return SourceAudioKind.ORIGINAL
    }

    /**
     * Source kinds that satisfy [mode], best first. LEKTOR falls back to dubbing (both are Polish audio), but
     * DUBBING only ever opens a real dubbing source.
     */
    fun preferredKinds(mode: WatchMode): List<SourceAudioKind> = when (mode) {
        WatchMode.ORIGINAL -> listOf(SourceAudioKind.ORIGINAL, SourceAudioKind.SUBTITLED)
        WatchMode.SUBTITLES -> listOf(SourceAudioKind.SUBTITLED, SourceAudioKind.ORIGINAL)
        WatchMode.LEKTOR -> listOf(SourceAudioKind.LEKTOR, SourceAudioKind.DUBBING)
        WatchMode.DUBBING -> listOf(SourceAudioKind.DUBBING)
    }

    fun hasPolishAudio(kind: SourceAudioKind): Boolean =
        kind == SourceAudioKind.LEKTOR || kind == SourceAudioKind.DUBBING

    /**
     * Source to switch to so that playback matches [mode], or null when [current] already fits as well as
     * anything available (or nothing fits). [sources] must be sorted best-first. Among sources of the same
     * kind, the current provider and resolution win so the switch starts quickly.
     */
    fun pickSource(
        mode: WatchMode,
        sources: List<ExtractedVideo>,
        current: ExtractedVideo?,
        failedUrls: Set<String> = emptySet(),
        isPolishProduction: Boolean = false,
    ): ExtractedVideo? {
        val currentKind = current?.let { classify(it, isPolishProduction) }
        val candidates = sources.filter { it.url !in failedUrls && it.url != current?.url }
        for (kind in preferredKinds(mode)) {
            if (currentKind == kind) return null
            val matches = candidates.filter { classify(it, isPolishProduction) == kind }
            if (matches.isNotEmpty()) return closestTo(matches, current)
        }
        return null
    }

    /** True if [sources] contain a source with real Polish audio (lektor or dubbing). */
    fun hasPolishAudioSource(
        sources: List<ExtractedVideo>,
        failedUrls: Set<String> = emptySet(),
        isPolishProduction: Boolean = false,
    ): Boolean = sources.any { it.url !in failedUrls && hasPolishAudio(classify(it, isPolishProduction)) }

    /**
     * Fallback after [current] fails: keeps the audio kind of [current] when possible, then any kind that still
     * satisfies the same mode, then [SourceGrouping.pickFallback].
     */
    fun pickFallback(
        candidates: List<ExtractedVideo>,
        current: ExtractedVideo?,
        failedUrls: Set<String>,
        mode: WatchMode?,
        isPolishProduction: Boolean = false,
    ): ExtractedVideo? {
        val untried = candidates.filter { it.url !in failedUrls && it.url != current?.url }
        if (untried.isEmpty()) return null
        val kinds = buildList {
            current?.let { add(classify(it, isPolishProduction)) }
            mode?.let {
                addAll(preferredKinds(it))
                if (it == WatchMode.DUBBING) add(SourceAudioKind.LEKTOR)
            }
        }.distinct()
        for (kind in kinds) {
            val sameKind = untried.filter { classify(it, isPolishProduction) == kind }
            if (sameKind.isNotEmpty()) return SourceGrouping.pickFallback(sameKind, current, failedUrls)
        }
        return SourceGrouping.pickFallback(untried, current, failedUrls)
    }

    /**
     * Mode the player should start in for a content rule. This is the single source of truth also used by the
     * quick mode buttons, so the defaults never contradict what the buttons show.
     */
    fun resolveStartupWatchMode(
        audioMode: AudioPreferenceMode,
        isPolishProduction: Boolean,
        sources: List<ExtractedVideo>,
        isAiLektorAllowed: Boolean,
        subtitlesPreferred: Boolean = false,
    ): WatchMode {
        if (isPolishProduction) {
            return if (audioMode == AudioPreferenceMode.ORIGINAL_SUBTITLES) WatchMode.SUBTITLES else WatchMode.ORIGINAL
        }
        val hasDub = sources.any { classify(it) == SourceAudioKind.DUBBING }
        val hasPolishAudio = hasPolishAudioSource(sources)
        val voiceOverMode = when {
            audioMode == AudioPreferenceMode.DUBBING_PREFERRED && hasDub -> WatchMode.DUBBING
            hasPolishAudio || isAiLektorAllowed -> WatchMode.LEKTOR
            subtitlesPreferred -> WatchMode.SUBTITLES
            else -> WatchMode.ORIGINAL
        }
        return when (audioMode) {
            AudioPreferenceMode.DUBBING_PREFERRED, AudioPreferenceMode.LEKTOR_PREFERRED -> voiceOverMode
            AudioPreferenceMode.ORIGINAL_SUBTITLES -> WatchMode.SUBTITLES
            AudioPreferenceMode.ORIGINAL_ONLY -> WatchMode.ORIGINAL
        }
    }

    /** Best source for [mode] at startup (no current source), or null if no source matches. */
    fun pickStartupSource(
        mode: WatchMode,
        sources: List<ExtractedVideo>,
        isPolishProduction: Boolean = false,
    ): ExtractedVideo? = pickSource(mode, sources, current = null, isPolishProduction = isPolishProduction)

    /** Whether AI Lektor should run for [mode] on [source]. */
    fun needsAiLektor(mode: WatchMode, source: ExtractedVideo?, isPolishProduction: Boolean = false): Boolean =
        mode == WatchMode.LEKTOR && (source == null || !hasPolishAudio(classify(source, isPolishProduction)))

    /** Whether Polish subtitles should be shown for [mode] on [source]. AI Lektor reads them too. */
    fun needsSubtitles(mode: WatchMode, source: ExtractedVideo?, isPolishProduction: Boolean = false): Boolean =
        mode == WatchMode.SUBTITLES || needsAiLektor(mode, source, isPolishProduction)

    /**
     * Source to open at startup when [mode] was saved: the previously chosen [saved] source unless another
     * source carries a better audio kind for [mode] (e.g. dubbing was saved but the saved source is not dubbed).
     */
    fun pickSavedModeSource(
        mode: WatchMode,
        saved: ExtractedVideo?,
        sources: List<ExtractedVideo>,
        isPolishProduction: Boolean = false,
    ): ExtractedVideo? {
        val byMode = pickStartupSource(mode, sources, isPolishProduction) ?: return saved
        if (saved == null) return byMode
        val kinds = preferredKinds(mode)
        fun rank(v: ExtractedVideo) = kinds.indexOf(classify(v, isPolishProduction)).let { if (it < 0) Int.MAX_VALUE else it }
        return if (rank(byMode) < rank(saved)) byMode else saved
    }

    private fun closestTo(matches: List<ExtractedVideo>, current: ExtractedVideo?): ExtractedVideo {
        if (current == null) return matches.first()
        val provider = SourceGrouping.providerKey(current)
        val resolution = SourceGrouping.resolution(current)
        return matches.firstOrNull {
            SourceGrouping.providerKey(it) == provider && SourceGrouping.resolution(it) == resolution
        } ?: matches.firstOrNull { SourceGrouping.providerKey(it) == provider }
        ?: matches.firstOrNull { SourceGrouping.resolution(it) == resolution }
        ?: matches.first()
    }
}
