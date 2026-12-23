package com.pointlessapps.filman.data.telemetry

import com.pointlessapps.filman.data.model.MediaRef

/**
 * App-wide usage analytics facade (Umami). Separate from [Telemetry]: diagnostics answer "what broke",
 * analytics answer "what is used". Both are switched off by the same per-device "Send diagnostics"
 * setting. The default does nothing; the app installs the real implementation in [Analytics.instance].
 *
 * Rules for callers: event names come from [AnalyticsEvent]. Data holds enums, counts and public TMDB keys
 * ([contentData]) only: never titles, search text, URLs, account names or e-mail addresses.
 */
interface Analytics {
    /** A screen view. [route] is a route name such as `Home` or `Details`, never route arguments. */
    fun screen(route: String)

    /** A named event, attributed to the last [screen]. Values may be strings, numbers or booleans. */
    fun track(name: String, data: Map<String, Any?> = emptyMap())

    object NoOp : Analytics {
        override fun screen(route: String) = Unit
        override fun track(name: String, data: Map<String, Any?>) = Unit
    }

    companion object {
        @Volatile
        var instance: Analytics = NoOp
    }
}

/** Event names. The web app uses the same names (`web/src/telemetry/analyticsEvents.js`). */
object AnalyticsEvent {
    // Session
    const val APP_OPEN = "app_open"
    const val APP_FOREGROUND = "app_foreground"
    const val APP_BACKGROUND = "app_background"

    // Browsing and generated sections
    const val ROW_GENERATED = "row_generated"
    const val ROWS_EXHAUSTED = "rows_exhausted"
    const val ROW_GENERATION_FAILED = "row_generation_failed"
    const val ROW_PAGE_LOADED = "row_page_loaded"
    const val ROW_ITEM_OPENED = "row_item_opened"
    const val DONT_RECOMMEND = "dont_recommend"
    const val CATEGORY_OPENED = "category_opened"

    // Details, search, library
    const val DETAILS_OPENED = "details_opened"
    const val SEARCH_PERFORMED = "search_performed"
    const val FAVORITE_ADDED = "favorite_added"
    const val FAVORITE_REMOVED = "favorite_removed"
    const val WATCHLIST_ADDED = "watchlist_added"
    const val WATCHLIST_REMOVED = "watchlist_removed"
    const val HISTORY_ITEM_REMOVED = "history_item_removed"

    // Playback
    const val PLAY_STARTED = "play_started"
    const val PLAY_PROGRESS = "play_progress"
    const val PLAY_COMPLETED = "play_completed"
    const val PLAY_FAILED = "play_failed"
    const val SOURCE_SWITCHED = "source_switched"
    const val NEXT_EPISODE_PLAYED = "next_episode_played"
    const val SUBTITLES_SELECTED = "subtitles_selected"
    const val LEKTOR_TOGGLED = "lektor_toggled"

    // Trailer feed
    const val DISCOVER_OPENED = "discover_opened"
    const val DISCOVER_CLOSED = "discover_closed"
    const val TRAILER_FAILED = "trailer_failed"

    // Account and devices
    const val LOGIN_SUCCESS = "login_success"
    const val LOGIN_FAILED = "login_failed"
    const val LOGOUT = "logout"
    const val ONBOARDING_STARTED = "onboarding_started"
    const val ONBOARDING_COMPLETED = "onboarding_completed"
    const val ONBOARDING_SKIPPED = "onboarding_skipped"
    const val DEVICE_PAIRED = "device_paired"

    // Other
    const val SETTING_CHANGED = "setting_changed"
    const val SCREENSAVER_SHOWN = "screensaver_shown"
}

/** Playback milestones reported once per title as [AnalyticsEvent.PLAY_PROGRESS]. */
val PLAY_PROGRESS_MILESTONES = listOf(25, 50, 75, 90)

/** The highest milestone in [PLAY_PROGRESS_MILESTONES] reached at [percent] that is above [lastReported]. */
fun nextPlayMilestone(percent: Int, lastReported: Int): Int? =
    PLAY_PROGRESS_MILESTONES.lastOrNull { it in (lastReported + 1)..percent }

/**
 * `content_type` (`movie`, `show`, `episode`) and `content_id` (the public TMDB key of the title, e.g.
 * `movie_603`; episodes report their show). Empty for urls that are not TMDB references.
 */
fun contentData(url: String?, isTvShowHint: Boolean? = null): Map<String, Any?> {
    val ref = MediaRef.parse(url, isTvShowHint) ?: return emptyMap()
    val type = when {
        ref.isEpisode -> "episode"
        ref.isTvShow -> "show"
        else -> "movie"
    }
    return mapOf("content_type" to type, "content_id" to ref.parentRef.canonicalKey)
}
