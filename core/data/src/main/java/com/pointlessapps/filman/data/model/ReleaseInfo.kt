package com.pointlessapps.filman.data.model

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.api.tmdb.TmdbUrlBuilder
import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class ReleaseStatus {
    /** Out at home (digital, disc or TV), or old enough that it does not matter. */
    AVAILABLE,

    /** Released, but only in cinemas so far. */
    IN_CINEMAS,
    UPCOMING,
}

/** Release days of a title as ISO dates (`yyyy-MM-dd`), which also compare correctly as text. */
@Serializable
@Immutable
data class ReleaseInfo(
    /** First day in cinemas, or the first air date of a show. */
    val releaseDate: String? = null,
    /** First digital, disc or TV release anywhere, when TMDB knows one. */
    val homeDate: String? = null,
) {
    fun status(today: String = TmdbUrlBuilder.todayIsoDate()): ReleaseStatus = when {
        homeDate != null && homeDate <= today -> ReleaseStatus.AVAILABLE
        releaseDate == null -> if (homeDate != null) ReleaseStatus.UPCOMING else ReleaseStatus.AVAILABLE
        releaseDate > today -> ReleaseStatus.UPCOMING
        // TMDB often misses the digital date, so without one a film counts as in cinemas only while new.
        releaseDate >= isoDayPlus(today, if (homeDate != null) -MAX_CINEMA_DAYS else -UNKNOWN_CINEMA_DAYS) ->
            ReleaseStatus.IN_CINEMAS
        else -> ReleaseStatus.AVAILABLE
    }

    /** The day the title got (or gets) its current [status]. */
    fun dateOf(status: ReleaseStatus): String? = when (status) {
        ReleaseStatus.AVAILABLE -> homeDate ?: releaseDate
        ReleaseStatus.IN_CINEMAS -> releaseDate
        ReleaseStatus.UPCOMING -> listOfNotNull(releaseDate, homeDate).minOrNull()
    }

    private companion object {
        const val UNKNOWN_CINEMA_DAYS = 90
        const val MAX_CINEMA_DAYS = 365
    }
}

/** [day] moved by [days]; dates are handled in UTC so daylight saving never shifts them. */
fun isoDayPlus(day: String, days: Int): String {
    val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    val time = format.parse(day)?.time ?: return day
    return format.format(Date(time + days * 86_400_000L))
}
