package com.pointlessapps.filman.data.follow

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.api.dto.ActorDetail
import com.pointlessapps.filman.data.api.dto.MediaSummary
import com.pointlessapps.filman.data.model.ActorRole
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ReleaseInfo
import com.pointlessapps.filman.data.model.ReleaseStatus
import com.pointlessapps.filman.data.model.isoDayPlus
import kotlinx.serialization.Serializable

/** A recent or upcoming title of one person. */
@Serializable
data class PersonRelease(
    val movie: MovieItem,
    val role: ActorRole,
    val release: ReleaseInfo,
)

@Immutable
data class ReleasePerson(val id: String, val name: String, val role: ActorRole)

/** A title of the "New from people you follow" row; it lists everyone followed who made it. */
@Immutable
data class FollowedRelease(
    val movie: MovieItem,
    val people: List<ReleasePerson>,
    val status: ReleaseStatus,
    val date: String,
)

/** A title stays in the row for this long after it came out. */
internal const val RELEASE_WINDOW_DAYS = 90

/** Titles further away than this are not announced yet. */
internal const val UPCOMING_WINDOW_DAYS = 180

/** Cinema releases this old may still have a digital release inside [RELEASE_WINDOW_DAYS]. */
private const val CREDIT_LOOKBACK_DAYS = 270
private const val MAX_TITLES_PER_PERSON = 20
private const val MAX_RELEASES = 30

/** A release older than this is no news any more, e.g. after the TV was off for weeks. */
private const val NOTIFY_WINDOW_DAYS = 14

private val TALK_AND_NEWS_GENRES = setOf(10767, 10763)
private val SELF_APPEARANCE = Regex("""^\s*(self|himself|herself|themselves)\b|archive footage""", RegexOption.IGNORE_CASE)

/** Credits worth checking: near today, with a poster, and not a guest seat in a talk show. */
internal fun ActorDetail.releaseCandidates(today: String): List<Pair<MediaSummary, ActorRole>> {
    val from = isoDayPlus(today, -CREDIT_LOOKBACK_DAYS)
    val to = isoDayPlus(today, UPCOMING_WINDOW_DAYS)
    val acted = castCredits.filterNot {
        it.genreIds.any(TALK_AND_NEWS_GENRES::contains) || SELF_APPEARANCE.containsMatchIn(it.character.orEmpty())
    }
    return (
        directorCredits.map { it to ActorRole.DIRECTOR } +
            acted.map { it to ActorRole.ACTOR } +
            writerCredits.map { it to ActorRole.WRITER }
        )
        .filter { (title, _) -> !title.posterPath.isNullOrBlank() && title.releaseDate.orEmpty() in from..to }
        .distinctBy { (title, _) -> title.mediaType to title.id }
        .sortedByDescending { (title, _) -> title.popularity ?: 0.0 }
        .take(MAX_TITLES_PER_PERSON)
}

/** One row out of everybody's titles: released ones newest first, then the upcoming ones by date. */
internal fun mergeReleases(
    people: List<FollowedPerson>,
    titles: Map<String, List<PersonRelease>>,
    today: String,
): List<FollowedRelease> {
    val oldest = isoDayPlus(today, -RELEASE_WINDOW_DAYS)
    val latest = isoDayPlus(today, UPCOMING_WINDOW_DAYS)
    val merged = people
        .flatMap { person -> titles[person.id].orEmpty().map { person to it } }
        .groupBy { (_, title) -> title.movie.url }
        .values
        .mapNotNull { group ->
            val title = group.first().second
            val status = title.release.status(today)
            val date = title.release.dateOf(status)?.takeIf { it in oldest..latest } ?: return@mapNotNull null
            FollowedRelease(
                movie = title.movie,
                people = group.map { (person, credit) -> ReleasePerson(person.id, person.name, credit.role) },
                status = status,
                date = date,
            )
        }
    val (upcoming, released) = merged.partition { it.status == ReleaseStatus.UPCOMING }
    return (released.sortedByDescending { it.date } + upcoming.sortedBy { it.date }).take(MAX_RELEASES)
}

/**
 * Releases to notify about: watchable at home, new, and out after the person was followed, so
 * following somebody never announces what they already made.
 */
internal fun List<FollowedRelease>.notifiable(
    people: List<FollowedPerson>,
    notified: Set<String>,
    today: String,
): List<FollowedRelease> {
    val followedOn = people.associate { it.id to it.followedDay() }
    val oldest = isoDayPlus(today, -NOTIFY_WINDOW_DAYS)
    return filter { release ->
        release.status == ReleaseStatus.AVAILABLE &&
            release.date >= oldest &&
            release.movie.url !in notified &&
            release.people.any { person -> followedOn[person.id]?.let { release.date > it } == true }
    }
}
