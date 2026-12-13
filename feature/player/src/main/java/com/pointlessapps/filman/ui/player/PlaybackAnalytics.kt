package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import com.pointlessapps.filman.data.telemetry.contentData
import com.pointlessapps.filman.data.telemetry.nextPlayMilestone

/**
 * Turns player state changes into playback analytics: one `play_started` per title, progress milestones
 * (25/50/75/90 %) once each, and one `play_completed` at [COMPLETED_PERCENT] or when the next episode starts.
 * Trailers are skipped. Only public TMDB keys and provider names are sent, never stream URLs.
 */
internal class PlaybackAnalytics(private val analytics: () -> Analytics = { Analytics.instance }) {
    private var titleUrl: String? = null
    private var started = false
    private var completed = false
    private var lastMilestone = 0

    /** Call on every state change that may start a title (playing flag, position, media). */
    fun onPlaying(state: PlayerState) {
        val item = state.detailedMedia?.baseItem ?: return
        if (item.isTrailer || !state.isPlaying || state.videoUrl == null) return
        resetIfNewTitle(item.url)
        if (started) return
        started = true
        analytics().track(
            AnalyticsEvent.PLAY_STARTED,
            base(state) + mapOf("resumed" to (state.currentPositionMs > RESUME_THRESHOLD_MS)),
        )
    }

    fun onPosition(state: PlayerState) {
        val item = state.detailedMedia?.baseItem ?: return
        if (item.isTrailer || state.duration <= 0) return
        resetIfNewTitle(item.url)
        if (!started) return
        val percent = (state.currentPositionMs * 100 / state.duration).toInt().coerceIn(0, 100)
        nextPlayMilestone(percent, lastMilestone)?.let { milestone ->
            lastMilestone = milestone
            analytics().track(AnalyticsEvent.PLAY_PROGRESS, base(state) + mapOf("percent" to milestone))
        }
        if (percent >= COMPLETED_PERCENT) complete(state, trigger = "position")
    }


    fun onSourceSwitched(state: PlayerState, reason: String) {
        analytics().track(AnalyticsEvent.SOURCE_SWITCHED, base(state) + mapOf("reason" to reason))
    }

    fun onAllSourcesFailed(state: PlayerState, sources: Int) {
        analytics().track(AnalyticsEvent.PLAY_FAILED, base(state) + mapOf("sources" to sources))
    }

    /** The current episode ended or the user skipped to the next one (both arrive as one event). */
    fun onNextEpisode(state: PlayerState) {
        if (started) complete(state, trigger = "next_episode")
        analytics().track(AnalyticsEvent.NEXT_EPISODE_PLAYED, base(state))
    }

    fun onSubtitleSelected(state: PlayerState, selected: Boolean) {
        analytics().track(AnalyticsEvent.SUBTITLES_SELECTED, base(state) + mapOf("enabled" to selected))
    }

    fun onLektorToggled(state: PlayerState, enabled: Boolean) {
        analytics().track(AnalyticsEvent.LEKTOR_TOGGLED, base(state) + mapOf("enabled" to enabled))
    }

    private fun complete(state: PlayerState, trigger: String) {
        if (completed) return
        completed = true
        analytics().track(AnalyticsEvent.PLAY_COMPLETED, base(state) + mapOf("trigger" to trigger))
    }

    private fun resetIfNewTitle(url: String) {
        if (url == titleUrl) return
        titleUrl = url
        started = false
        completed = false
        lastMilestone = 0
    }

    private fun base(state: PlayerState): Map<String, Any?> {
        val item = state.detailedMedia?.baseItem
        val source = state.alternativeSources.find { it.url == state.videoUrl }
        return contentData(item?.url, item?.isTvShow) + mapOf(
            "provider" to source?.serverName?.takeIf { it.isNotBlank() },
            "quality" to source?.quality?.takeIf { it.isNotBlank() },
            "watch_mode" to state.activeWatchMode?.value,
            "lektor" to state.isLektorEnabled,
        )
    }

    private companion object {
        const val COMPLETED_PERCENT = 95
        const val RESUME_THRESHOLD_MS = 30_000L
    }
}
