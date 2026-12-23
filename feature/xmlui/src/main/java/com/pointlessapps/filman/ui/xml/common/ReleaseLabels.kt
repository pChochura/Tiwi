package com.pointlessapps.filman.ui.xml.common

import android.content.res.Resources
import android.text.format.DateFormat
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.data.follow.ReleasePerson
import com.pointlessapps.filman.data.model.ActorRole
import com.pointlessapps.filman.data.model.ReleaseStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** "In cinemas" or "Coming 12 Mar"; null for a title that can be watched at home. */
internal fun Resources.releaseBadge(status: ReleaseStatus, date: String?): String? = when (status) {
    ReleaseStatus.AVAILABLE -> null
    ReleaseStatus.IN_CINEMAS -> getString(UiR.string.release_in_cinemas)
    ReleaseStatus.UPCOMING -> date?.let { getString(UiR.string.release_coming, shortDate(it)) }
}

/** Day and month in the app language, with the year unless it is the current one. */
private fun Resources.shortDate(isoDay: String): String {
    val utc = TimeZone.getTimeZone("UTC")
    val day = runCatching {
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = utc }.parse(isoDay)
    }.getOrNull() ?: return isoDay
    val isThisYear = isoDay.take(4) == SimpleDateFormat("yyyy", Locale.ROOT).format(Date())
    val locale = configuration.locales[0]
    val pattern = DateFormat.getBestDateTimePattern(locale, if (isThisYear) "dMMM" else "dMMMy")
    return SimpleDateFormat(pattern, locale).apply { timeZone = utc }.format(day)
}

/** Who of the followed people made the title: "Directed by A · With B, C". */
internal fun Resources.releaseCredits(people: List<ReleasePerson>): String =
    people.groupBy { it.role }.toSortedMap(compareBy { CREDIT_ORDER.indexOf(it) }).map { (role, group) ->
        val label = when (role) {
            ActorRole.DIRECTOR -> UiR.string.release_directed_by
            ActorRole.WRITER -> UiR.string.release_written_by
            else -> UiR.string.release_with
        }
        getString(label, group.joinToString { it.name })
    }.joinToString(" · ")

private val CREDIT_ORDER = listOf(ActorRole.DIRECTOR, ActorRole.WRITER, ActorRole.ACTOR)
