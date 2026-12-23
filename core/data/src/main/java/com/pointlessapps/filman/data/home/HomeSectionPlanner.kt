package com.pointlessapps.filman.data.home

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.PromptState
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.local.distinctBySeries
import com.pointlessapps.filman.data.local.isSampled
import com.pointlessapps.filman.data.model.MediaRef
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.rows.buildSeenSet
import kotlin.random.Random

/**
 * Decides which prompt cards ("Did you like X?", "Finish what you started", "What do you think
 * about this one?", "Surprise me") appear on Home and where. Pure: library state and an rng in,
 * plain descriptors out. The web client mirrors this file (homeSectionPlanner.js).
 */
enum class PromptType(val key: String) {
    DID_YOU_LIKE("did_you_like"),
    FINISH_STARTED("finish_started"),
    WHAT_THINK("what_think"),
    SURPRISE("surprise"),

    /** "Want to watch it again?": a finished title the user would probably like again. */
    REWATCH("rewatch"),

    /** "Because you liked X": an unseen title that resembles a favorite. */
    SIMILAR("similar"),

    /** "A new season is out" for a series the user finished. */
    NEW_SEASON("new_season"),

    /** "How would you rate it?" for a title finished a few weeks ago. */
    RATE("rate"),

    /** "Still on your list": a watchlist title nobody opened. */
    WATCHLIST_NUDGE("watchlist_nudge"),

    /** "What are you in the mood for?": three genre buttons. */
    MOOD("mood"),

    /** "In the mood for trailers?": opens the trailer feed. Added by [withDiscover], not planned. */
    DISCOVER("discover"),
}

/** Types that come first: they go right below the hero (one at a time) before anything else. */
val PromptType.isImportant: Boolean
    get() = this == PromptType.DID_YOU_LIKE || this == PromptType.FINISH_STARTED || this == PromptType.NEW_SEASON

@Immutable
data class HomePrompt(
    val type: PromptType,
    val id: String,
    /** The title the card is about. Null for "Surprise me". */
    val movie: MovieItem? = null,
    val daysAgo: Int = 0,
    val percent: Int = 0,
    val season: Int? = null,
    val episode: Int? = null,
    /** The watch progress "Finish what you started" resumes. */
    val resumeItem: ProgressItem? = null,
    /** The favorite behind "Because you liked X" and "Want to watch it again?". */
    val relatedTitle: String? = null,
    /** New season: the episode that is out (its url opens the player). */
    val episodeUrl: String? = null,
    /** Mood card: the three moods on its buttons, in button order. */
    val moods: List<Mood> = emptyList(),
    /** Inline cards only: index of the row the card follows. */
    val afterRow: Int = -1,
    val timestamp: Long = 0L,
)

@Immutable
data class HomePromptPlan(
    val pinned: List<HomePrompt> = emptyList(),
    val inline: List<HomePrompt> = emptyList(),
)

object HomeSectionPlanner {
    private const val DAY_MS = 24L * 60 * 60 * 1000
    const val DID_YOU_LIKE_WINDOW_MS = 14 * DAY_MS
    const val RATE_WINDOW_MS = 60 * DAY_MS
    const val REWATCH_MIN_AGE_MS = 90 * DAY_MS
    const val FINISH_MIN_IDLE_MS = 3 * DAY_MS
    const val FINISH_MAX_IDLE_MS = 180 * DAY_MS
    const val FINISH_MIN_PROGRESS = 0.05f
    const val FINISH_MAX_PROGRESS = 0.85f

    /** Important cards (did you like / finish) shown right below the hero; the rest go inline. */
    const val MAX_PINNED_IMPORTANT = 1

    /** Question cards mixed between the rows while scrolling ("Surprise me" comes on top). */
    const val MAX_INLINE_PROMPTS = 4

    /** Cards of one of the optional types (rewatch, similar, rate, watchlist) per plan. */
    private const val MAX_PER_TYPE = 2
    const val FIRST_INLINE_AFTER_ROW = 1
    const val INLINE_ROW_SPACING = 3
    const val SURPRISE_MIN_VOTES = 200
    private const val TOP_GENRES = 3

    /**
     * Prompt-state key of titles hidden with a card's close button. Such a title gets no prompt
     * card of any type until the snooze ends; it is not disliked, so rows still show it.
     */
    const val DISMISSED_KEY = "dismissed"

    /** Weight of a title shown on the previous visit, against 1 for the others. */
    private const val SHOWN_BEFORE_WEIGHT = 0.2

    /** Canonical urls of the titles dismissed with a card's close button. */
    fun dismissedUrls(promptState: PromptState, now: Long): Set<String> =
        promptState.entries
            .filter { it.type == DISMISSED_KEY && it.until > now }
            .mapTo(HashSet()) { it.url.canonicalUrl() }

    /** Canonical urls of the titles the cards of [plan] are about. */
    fun titlesOf(plan: HomePromptPlan?): Set<String> =
        plan?.let { it.pinned + it.inline }.orEmpty().mapNotNullTo(HashSet()) { it.movie?.url?.canonicalUrl() }

    /**
     * Random order, leaning towards recent cards (weight 1 + days left in a two week window) and
     * away from titles in [shownBefore]. So the card below the hero varies between visits.
     */
    private fun shuffleImportant(cards: List<HomePrompt>, now: Long, shownBefore: Set<String>, rng: Random): List<HomePrompt> {
        val pool = cards.map { card ->
            val ageDays = ((now - card.timestamp) / DAY_MS).coerceAtLeast(0)
            val recency = 1.0 + (14 - ageDays).coerceAtLeast(0)
            val repeat = if (card.movie?.url?.canonicalUrl() in shownBefore) SHOWN_BEFORE_WEIGHT else 1.0
            card to recency * repeat
        }.toMutableList()
        val out = mutableListOf<HomePrompt>()
        while (pool.isNotEmpty()) out += pool.removeAt(rng.pickWeighted(pool.map { it.second })).first
        return out
    }

    /** Index drawn with probability proportional to its weight. */
    internal fun Random.pickWeighted(weights: List<Double>): Int {
        var roll = nextDouble() * weights.sum()
        weights.forEachIndexed { i, w ->
            if (roll < w) return i
            roll -= w
        }
        return weights.lastIndex
    }

    internal fun ProgressItem.isSeries() = parentUrl != null && parentUrl != url

    internal fun ProgressItem.subjectUrl() = parentUrl ?: url

    /**
     * The movie, or the whole series of an episode, a card is about. [known] (loaded rows,
     * favorites, watchlist) supplies the full title, poster and backdrop when it has the title;
     * the progress entry only knows the episode.
     */
    internal fun ProgressItem.toSubject(known: Map<String, MovieItem>): MovieItem {
        val url = subjectUrl()
        val fallbackTitle = (if (isSeries()) seriesTitle else null) ?: titlePl
        val match = known[url.canonicalUrl()]
        return match?.copy(url = url, isTvShow = isSeries() || match.isTvShow)
            ?: MovieItem(url = url, titlePl = fallbackTitle, posterUrl = posterUrl, isTvShow = isSeries())
    }

    internal fun knownTitles(titles: List<MovieItem>): Map<String, MovieItem> =
        titles.filter { it.url.isNotBlank() }.associateBy { it.url.canonicalUrl() }

    internal fun isBlocked(urls: List<String>, dislikedKeys: Set<String>): Boolean =
        dislikedKeys.isNotEmpty() && urls.any { DislikedManager.keyOf(it) in dislikedKeys }

    /**
     * Titles finished recently: a movie, or a whole series whose latest watched episode was its
     * last one. A series still being watched (its latest entry in progress, or with a next
     * episode) never gets the question. Newest first.
     */
    fun planDidYouLike(
        now: Long,
        progress: List<ProgressItem>,
        favorites: List<MovieItem>,
        dislikedKeys: Set<String>,
        promptState: PromptState,
        known: List<MovieItem> = emptyList(),
    ): List<HomePrompt> = planFinished(
        type = PromptType.DID_YOU_LIKE,
        minAgeMs = 0L,
        maxAgeMs = DID_YOU_LIKE_WINDOW_MS,
        now = now,
        progress = progress,
        favorites = favorites,
        dislikedKeys = dislikedKeys,
        promptState = promptState,
        known = known,
    )

    /**
     * "How would you rate it?": the titles finished after the "Did you like it?" window and
     * before [RATE_WINDOW_MS], that question not answered. Newest first.
     */
    fun planRate(
        now: Long,
        progress: List<ProgressItem>,
        favorites: List<MovieItem>,
        dislikedKeys: Set<String>,
        promptState: PromptState,
        known: List<MovieItem> = emptyList(),
    ): List<HomePrompt> = planFinished(
        type = PromptType.RATE,
        minAgeMs = DID_YOU_LIKE_WINDOW_MS,
        maxAgeMs = RATE_WINDOW_MS,
        now = now,
        progress = progress,
        favorites = favorites,
        dislikedKeys = dislikedKeys,
        promptState = promptState,
        known = known,
        alsoAnsweredBy = PromptType.DID_YOU_LIKE,
    )

    private fun planFinished(
        type: PromptType,
        minAgeMs: Long,
        maxAgeMs: Long,
        now: Long,
        progress: List<ProgressItem>,
        favorites: List<MovieItem>,
        dislikedKeys: Set<String>,
        promptState: PromptState,
        known: List<MovieItem>,
        alsoAnsweredBy: PromptType? = null,
    ): List<HomePrompt> {
        val favoriteUrls = favorites.mapTo(HashSet()) { it.url.canonicalUrl() }
        val titles = knownTitles(known + favorites)
        val dismissed = dismissedUrls(promptState, now)
        val seen = HashSet<String>()
        val out = mutableListOf<HomePrompt>()
        for (item in progress.distinctBySeries()) {
            if (item !is ProgressItem.Watched) continue
            val age = now - item.timestamp
            if (age < minAgeMs || age > maxAgeMs) continue
            if (item.isSeries() && item.hasNextEpisode) continue
            val subject = item.toSubject(titles)
            if (subject.url in seen) continue
            if (isBlocked(listOf(subject.url, item.url), dislikedKeys)) continue
            if (subject.url.canonicalUrl() in favoriteUrls) continue
            if (promptState.isSnoozed(type.key, subject.url, now)) continue
            if (alsoAnsweredBy != null && promptState.isSnoozed(alsoAnsweredBy.key, subject.url, now)) continue
            if (subject.url.canonicalUrl() in dismissed) continue
            seen += subject.url
            out += HomePrompt(
                type = type,
                id = "${type.key}:${subject.url}",
                movie = subject,
                daysAgo = (age / DAY_MS).toInt().coerceAtLeast(0),
                timestamp = item.timestamp,
            )
        }
        return out.sortedByDescending { it.timestamp }
    }

    /** Started but dropped for a few days. One entry per series. Newest first. */
    fun planFinishStarted(
        now: Long,
        progress: List<ProgressItem>,
        dislikedKeys: Set<String>,
        promptState: PromptState,
        known: List<MovieItem> = emptyList(),
    ): List<HomePrompt> {
        val titles = knownTitles(known)
        val dismissed = dismissedUrls(promptState, now)
        val out = mutableListOf<HomePrompt>()
        for (item in progress.distinctBySeries()) {
            if (item !is ProgressItem.InProgress) continue
            if (item.isSampled(progress)) continue
            val pct = item.progressPercentage
            if (pct < FINISH_MIN_PROGRESS || pct > FINISH_MAX_PROGRESS) continue
            val idle = now - item.timestamp
            if (idle < FINISH_MIN_IDLE_MS || idle > FINISH_MAX_IDLE_MS) continue
            val subject = item.toSubject(titles)
            if (isBlocked(listOf(subject.url, item.url), dislikedKeys)) continue
            if (promptState.isSnoozed(PromptType.FINISH_STARTED.key, subject.url, now)) continue
            if (subject.url.canonicalUrl() in dismissed) continue
            out += HomePrompt(
                type = PromptType.FINISH_STARTED,
                id = "${PromptType.FINISH_STARTED.key}:${subject.url}",
                movie = subject,
                resumeItem = item,
                percent = Math.round(pct * 100),
                season = if (item.isSeries()) item.season else null,
                episode = if (item.isSeries()) item.episode else null,
                timestamp = item.timestamp,
            )
        }
        return out.sortedByDescending { it.timestamp }
    }

    /** The ids of the genres the user leans towards, most frequent first. */
    fun topGenreIds(favorites: List<MovieItem>, watchlist: List<MovieItem>): List<Int> {
        val counts = HashMap<Int, Int>()
        favorites.forEach { fav -> fav.genreIds.forEach { counts[it] = (counts[it] ?: 0) + 2 } }
        watchlist.forEach { item -> item.genreIds.forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            .take(TOP_GENRES)
            .map { it.key }
    }

    private fun MovieItem.genreOverlap(genres: List<Int>): Int = genres.count { it in genreIds }

    internal fun usableCandidates(
        candidates: List<MovieItem>,
        seen: Set<String>,
        dislikedKeys: Set<String>,
        exclude: Set<String> = emptySet(),
    ): List<MovieItem> {
        val urls = HashSet<String>()
        return candidates.filter { item ->
            if (item.url.isBlank() || item.posterUrl.isBlank() || !urls.add(item.url)) return@filter false
            val canon = item.url.canonicalUrl()
            canon !in seen && canon !in exclude && !isBlocked(listOf(item.url), dislikedKeys)
        }
    }

    /** Weighted draw without replacement; weight = 1 + 2 * matching top genres. */
    internal fun drawWeighted(
        items: List<MovieItem>,
        count: Int,
        genres: List<Int>,
        rng: Random,
        shownBefore: Set<String> = emptySet(),
    ): List<MovieItem> {
        val pool = items.map {
            val repeat = if (it.url.canonicalUrl() in shownBefore) SHOWN_BEFORE_WEIGHT else 1.0
            it to (1 + 2 * it.genreOverlap(genres)) * repeat
        }.toMutableList()
        val picked = mutableListOf<MovieItem>()
        while (picked.size < count && pool.isNotEmpty()) {
            picked += pool.removeAt(rng.pickWeighted(pool.map { it.second })).first
        }
        return picked
    }

    /** Unseen titles from the loaded rows, leaning towards the user's favorite genres. */
    fun planWhatThink(
        candidates: List<MovieItem>,
        favorites: List<MovieItem>,
        watchlist: List<MovieItem>,
        progress: List<ProgressItem>,
        dislikedKeys: Set<String>,
        rng: Random,
        count: Int,
        exclude: Set<String> = emptySet(),
        shownBefore: Set<String> = emptySet(),
    ): List<HomePrompt> {
        if (count <= 0) return emptyList()
        val seen = buildSeenSet(favorites, watchlist, progress)
        val pool = usableCandidates(candidates, seen, dislikedKeys, exclude)
        val genres = topGenreIds(favorites, watchlist)
        return drawWeighted(pool, count, genres, rng, shownBefore).map {
            HomePrompt(PromptType.WHAT_THINK, "${PromptType.WHAT_THINK.key}:${it.url}", it)
        }
    }

    /**
     * Picks the title behind "Surprise me": 70% from the user's top genres, 20% from other
     * genres, 10% anything. Unseen, not disliked, and (when the count is known) with enough votes.
     */
    fun pickSurprise(
        pool: List<MovieItem>,
        favorites: List<MovieItem>,
        watchlist: List<MovieItem>,
        progress: List<ProgressItem>,
        dislikedKeys: Set<String>,
        rng: Random,
        minVotes: Int = SURPRISE_MIN_VOTES,
    ): MovieItem? {
        val seen = buildSeenSet(favorites, watchlist, progress)
        val usable = usableCandidates(pool, seen, dislikedKeys)
            .filter { it.voteCount == null || it.voteCount >= minVotes }
        if (usable.isEmpty()) return null

        val genres = topGenreIds(favorites, watchlist)
        val liked = usable.filter { it.genreOverlap(genres) > 0 }
        val other = usable.filter { it.genreOverlap(genres) == 0 }
        val roll = rng.nextDouble()
        var source = usable
        if (genres.isNotEmpty()) {
            if (roll < 0.7 && liked.isNotEmpty()) {
                source = liked
            } else if (roll < 0.9 && other.isNotEmpty()) {
                source = other
            }
        }
        return source[rng.nextInt(source.size)]
    }

    /**
     * "Want to watch it again?": titles finished long ago that the user probably liked, because
     * they are a favorite or share genres with favorites. Best match first.
     */
    fun planRewatch(
        now: Long,
        progress: List<ProgressItem>,
        favorites: List<MovieItem>,
        dislikedKeys: Set<String>,
        promptState: PromptState,
        known: List<MovieItem> = emptyList(),
    ): List<HomePrompt> {
        val favoriteUrls = favorites.mapTo(HashSet()) { it.url.canonicalUrl() }
        val titles = knownTitles(known + favorites)
        val dismissed = dismissedUrls(promptState, now)
        val genres = topGenreIds(favorites, emptyList())
        val seen = HashSet<String>()
        val scored = mutableListOf<Pair<HomePrompt, Int>>()
        for (item in progress.distinctBySeries()) {
            if (item !is ProgressItem.Watched) continue
            if (now - item.timestamp < REWATCH_MIN_AGE_MS) continue
            if (item.isSeries() && item.hasNextEpisode) continue
            val subject = item.toSubject(titles)
            val key = subject.url.canonicalUrl()
            if (!seen.add(subject.url)) continue
            if (isBlocked(listOf(subject.url, item.url), dislikedKeys)) continue
            if (promptState.isSnoozed(PromptType.REWATCH.key, subject.url, now)) continue
            if (key in dismissed) continue
            val liked = key in favoriteUrls
            val related = favorites
                .filter { it.url.canonicalUrl() != key && it.sharedGenres(subject) > 0 }
                .maxByOrNull { it.sharedGenres(subject) }
            if (!liked && related == null) continue
            val score = (if (liked) 3 else 0) + subject.genreOverlap(genres) + (if (related != null) 1 else 0)
            scored += HomePrompt(
                type = PromptType.REWATCH,
                id = "${PromptType.REWATCH.key}:${subject.url}",
                movie = subject,
                relatedTitle = related?.titlePl,
                daysAgo = ((now - item.timestamp) / DAY_MS).toInt().coerceAtLeast(0),
                timestamp = item.timestamp,
            ) to score
        }
        return scored
            .sortedWith(compareByDescending<Pair<HomePrompt, Int>> { it.second }.thenByDescending { it.first.timestamp })
            .map { it.first }
    }

    private fun MovieItem.sharedGenres(other: MovieItem): Int = genreIds.count { it in other.genreIds }

    /**
     * "Because you liked X": unseen titles from [candidates] that share genres with a favorite,
     * the ones sharing more genres more likely. At most [count], each about a different title.
     */
    fun planSimilar(
        now: Long,
        candidates: List<MovieItem>,
        favorites: List<MovieItem>,
        watchlist: List<MovieItem>,
        progress: List<ProgressItem>,
        dislikedKeys: Set<String>,
        promptState: PromptState,
        rng: Random,
        count: Int,
        exclude: Set<String> = emptySet(),
        shownBefore: Set<String> = emptySet(),
    ): List<HomePrompt> {
        val anchors = favorites.filter { it.genreIds.isNotEmpty() }
        if (count <= 0 || anchors.isEmpty()) return emptyList()
        val seen = buildSeenSet(favorites, watchlist, progress)
        val pool = usableCandidates(candidates, seen, dislikedKeys, exclude + dismissedUrls(promptState, now))
            .filterNot { promptState.isSnoozed(PromptType.SIMILAR.key, it.url, now) }
        val matches = pool.mapNotNull { candidate ->
            val anchor = anchors.maxBy { it.sharedGenres(candidate) }
            val shared = anchor.sharedGenres(candidate)
            if (shared >= minOf(2, anchor.genreIds.size) && shared > 0) Triple(candidate, anchor, shared) else null
        }.toMutableList()
        val out = mutableListOf<HomePrompt>()
        val usedAnchors = HashSet<String>()
        while (out.size < count && matches.isNotEmpty()) {
            val weights = matches.map { (candidate, anchor, shared) ->
                val repeat = if (candidate.url.canonicalUrl() in shownBefore) SHOWN_BEFORE_WEIGHT else 1.0
                val fresh = if (anchor.url in usedAnchors) 0.2 else 1.0
                shared * repeat * fresh
            }
            val (candidate, anchor, _) = matches.removeAt(rng.pickWeighted(weights))
            usedAnchors += anchor.url
            out += HomePrompt(
                type = PromptType.SIMILAR,
                id = "${PromptType.SIMILAR.key}:${candidate.url}",
                movie = candidate,
                relatedTitle = anchor.titlePl,
            )
        }
        return out
    }

    /**
     * "A new season is out": a new first episode of season 2 or later of a series the user has
     * watched an earlier season of, and not started this one.
     */
    fun planNewSeason(
        now: Long,
        newEpisodes: List<MovieItem>,
        progress: List<ProgressItem>,
        dislikedKeys: Set<String>,
        promptState: PromptState,
        known: List<MovieItem> = emptyList(),
    ): List<HomePrompt> {
        val titles = knownTitles(known)
        val dismissed = dismissedUrls(promptState, now)
        val out = mutableListOf<HomePrompt>()
        for (episode in newEpisodes) {
            val ref = MediaRef.parse(episode.url, true) ?: continue
            val season = ref.season ?: continue
            if (!ref.isEpisode || ref.episode != 1 || season < 2) continue
            val seriesUrl = episode.seriesUrl ?: continue
            val seriesKey = seriesUrl.canonicalUrl()
            val watched = progress.filter { (it.parentUrl ?: it.url).canonicalUrl() == seriesKey }
            if (watched.none { (it.season ?: 0) in 1 until season }) continue
            if (watched.any { (it.season ?: 0) >= season }) continue
            if (isBlocked(listOf(seriesUrl, episode.url), dislikedKeys)) continue
            if (promptState.isSnoozed(PromptType.NEW_SEASON.key, seriesUrl, now)) continue
            if (seriesKey in dismissed) continue
            val subject = titles[seriesKey]?.copy(url = seriesUrl, isTvShow = true)
                ?: MovieItem(
                    url = seriesUrl,
                    titlePl = episode.titlePl.substringBefore(" - "),
                    posterUrl = episode.posterUrl,
                    isTvShow = true,
                )
            out += HomePrompt(
                type = PromptType.NEW_SEASON,
                id = "${PromptType.NEW_SEASON.key}:$seriesUrl",
                movie = subject,
                season = season,
                episodeUrl = episode.url,
                timestamp = now,
            )
        }
        return out.distinctBy { it.id }
    }

    /** "Still on your list": watchlist titles that were never started, leaning towards favorite genres. */
    fun planWatchlistNudge(
        now: Long,
        watchlist: List<MovieItem>,
        favorites: List<MovieItem>,
        progress: List<ProgressItem>,
        dislikedKeys: Set<String>,
        promptState: PromptState,
        rng: Random,
        count: Int,
        shownBefore: Set<String> = emptySet(),
    ): List<HomePrompt> {
        if (count <= 0) return emptyList()
        val started = HashSet<String>()
        progress.forEach { item ->
            started += item.url.canonicalUrl()
            item.parentUrl?.let { started += it.canonicalUrl() }
        }
        val dismissed = dismissedUrls(promptState, now)
        val pool = watchlist.filter { item ->
            val key = item.url.canonicalUrl()
            item.url.isNotBlank() && item.posterUrl.isNotBlank() && key !in started && key !in dismissed &&
                !isBlocked(listOf(item.url), dislikedKeys) &&
                !promptState.isSnoozed(PromptType.WATCHLIST_NUDGE.key, item.url, now)
        }
        return drawWeighted(pool, count, topGenreIds(favorites, emptyList()), rng, shownBefore).map {
            HomePrompt(PromptType.WATCHLIST_NUDGE, "${PromptType.WATCHLIST_NUDGE.key}:${it.url}", it)
        }
    }

    /**
     * Takes up to [limit] cards from [queues] (one queue per type, in priority order), so the
     * types share the slots evenly: each pick is the type used least so far, never the type of
     * the card right before it ([previousType] for the first pick) while another type is left.
     */
    private fun mixByType(queues: List<List<HomePrompt>>, previousType: PromptType?, limit: Int): List<HomePrompt> {
        val pending = queues.map { ArrayDeque(it) }
        val used = IntArray(pending.size)
        val out = mutableListOf<HomePrompt>()
        var last = previousType
        while (out.size < limit) {
            val available = pending.indices.filter { pending[it].isNotEmpty() }
            if (available.isEmpty()) break
            val varied = available.filter { pending[it].first().type != last }.ifEmpty { available }
            val pick = varied.minBy { used[it] }
            val card = pending[pick].removeFirst()
            used[pick] += 1
            out += card
            last = card.type
        }
        return out
    }

    /** Row indexes after which an inline card goes. */
    fun inlineSlots(count: Int, scope: PromptScope = PromptScope.HOME): List<Int> = scope.inlineSlots(count)

    /**
     * `pinned` goes right below the top section: one important card, or "Surprise me" once there
     * are none left. `inline` cards carry `afterRow`, the index of the section they follow. While
     * an important card holds the pinned slot, "Surprise me" takes the inline slot after the last
     * question card, so the questions keep their count and spacing. "Surprise me" is always shown.
     *
     * [scope] is the screen: its cards are only about that kind of title (Movies: movies, TV
     * Shows: series, Kids: children's titles), and it has as many inline cards as the screen has
     * room for. [newEpisodes] are the series with a new episode out (Home and TV Shows).
     *
     * [previous] is the plan on screen. Its "what do you think" cards that are still valid keep
     * their place; only answered or no longer valid ones get a new title, drawn into the same
     * place. So dismissing one card never reshuffles the others, and focus can move to the card
     * that took its place.
     *
     * Important cards come in a random order leaning towards recent ones, and the other types
     * share the slots in a random order too. [shownBefore] holds the titles of the previous visit;
     * they are drawn less often, so each visit shows new questions.
     */
    fun planHomePrompts(
        now: Long,
        progress: List<ProgressItem>,
        favorites: List<MovieItem>,
        watchlist: List<MovieItem>,
        dislikedKeys: Set<String>,
        promptState: PromptState,
        candidates: List<MovieItem>,
        rng: Random,
        previous: HomePromptPlan? = null,
        shownBefore: Set<String> = emptySet(),
        scope: PromptScope = PromptScope.HOME,
        newEpisodes: List<MovieItem> = emptyList(),
    ): HomePromptPlan {
        // One generator per part, taken up front, so a part's draws do not move when another
        // part's pool changes (answering a card must not reshuffle the others).
        val importantRng = Random(rng.nextLong())
        val orderRng = Random(rng.nextLong())
        val nudgeRng = Random(rng.nextLong())
        val similarRng = Random(rng.nextLong())
        val thinkRng = Random(rng.nextLong())
        val moodRng = Random(rng.nextLong())
        val known = candidates + favorites + watchlist
        val inLibrary = { prompt: HomePrompt -> scope.acceptsLibrary(prompt.movie) }
        val important = (
            planDidYouLike(now, progress, favorites, dislikedKeys, promptState, known) +
                planFinishStarted(now, progress, dislikedKeys, promptState, known) +
                planNewSeason(now, newEpisodes, progress, dislikedKeys, promptState, known)
            ).filter(inLibrary).let { shuffleImportant(it, now, shownBefore, importantRng) }
        val pinnedImportant = important.take(MAX_PINNED_IMPORTANT)
        val overflow = important.drop(MAX_PINNED_IMPORTANT)

        val taken = (
            important.mapNotNullTo(HashSet()) { it.movie?.url?.canonicalUrl() } +
                dismissedUrls(promptState, now)
            ).toMutableSet()
        fun List<HomePrompt>.untaken(): List<HomePrompt> =
            filter { it.movie?.url?.canonicalUrl() !in taken }.also { list -> list.forEach { it.movie?.url?.let { u -> taken += u.canonicalUrl() } } }

        val rewatch = planRewatch(now, progress, favorites, dislikedKeys, promptState, known)
            .filter(inLibrary).untaken().take(MAX_PER_TYPE)
        val rate = planRate(now, progress, favorites, dislikedKeys, promptState, known)
            .filter(inLibrary).untaken().take(MAX_PER_TYPE)
        val nudge = planWatchlistNudge(now, watchlist, favorites, progress, dislikedKeys, promptState, nudgeRng, MAX_PER_TYPE, shownBefore)
            .filter(inLibrary).untaken()

        val candidatePool = candidates.filter { scope.acceptsMedia(it) }
        val seen = buildSeenSet(favorites, watchlist, progress)
        val thinkCount = scope.maxInline
        val kept = previous?.inline.orEmpty()
            .filter { it.type == PromptType.WHAT_THINK }
            .take(thinkCount)
            .map { prompt ->
                prompt.takeIf { p ->
                    p.movie?.let { usableCandidates(listOf(it), seen, dislikedKeys, taken).isNotEmpty() } == true
                }
            }
        val keptUrls = kept.mapNotNullTo(HashSet()) { it?.movie?.url?.canonicalUrl() }
        taken += keptUrls
        val similar = planSimilar(
            now, candidatePool, favorites, watchlist, progress, dislikedKeys, promptState, similarRng,
            count = MAX_PER_TYPE, exclude = taken, shownBefore = shownBefore,
        ).untaken()
        val fresh = ArrayDeque(
            planWhatThink(
                candidates = candidatePool,
                favorites = favorites,
                watchlist = watchlist,
                progress = progress,
                dislikedKeys = dislikedKeys,
                rng = thinkRng,
                count = thinkCount - keptUrls.size,
                exclude = taken,
                shownBefore = shownBefore,
            ),
        )
        // Kept cards stay at their index; freed indexes, then new ones, take fresh titles.
        val think = (kept.map { it ?: fresh.removeFirstOrNull() } + fresh)
            .filterNotNull()
            .take(thinkCount)

        val mood = HomePrompt(type = PromptType.MOOD, id = PromptType.MOOD.key, moods = Mood.pick(scope, moodRng))
        val optional = listOf(think, rewatch, similar, rate, nudge, listOf(mood)).shuffled(orderRng)
        val mixed = mixByType(
            queues = listOf(
                overflow.filter { it.type == PromptType.DID_YOU_LIKE },
                overflow.filter { it.type == PromptType.FINISH_STARTED },
                overflow.filter { it.type == PromptType.NEW_SEASON },
            ) + optional,
            previousType = pinnedImportant.firstOrNull()?.type,
            limit = scope.maxInline,
        )
        val surprise = HomePrompt(type = PromptType.SURPRISE, id = PromptType.SURPRISE.key)
        if (pinnedImportant.isEmpty()) {
            val slots = scope.inlineSlots(mixed.size)
            return HomePromptPlan(
                pinned = listOf(surprise),
                inline = mixed.mapIndexed { i, p -> p.copy(afterRow = slots[i]) },
            )
        }
        val withSurprise = mixed + surprise
        val slots = scope.inlineSlots(withSurprise.size)
        return HomePromptPlan(
            pinned = pinnedImportant,
            inline = withSurprise.mapIndexed { i, p -> p.copy(afterRow = slots[i]) },
        )
    }
}

/**
 * Where a card sits on Home: below the hero, or after a given row. A dismissed spot stays empty
 * for the rest of the app session ([PromptSessionDismissals]).
 */
val HomePrompt.spotKey: String
    get() = if (afterRow < 0) "pinned" else "row_$afterRow"

/**
 * The plan with the trailer feed card after the first section, a slot the question cards never
 * use. Only Home shows it.
 */
fun HomePromptPlan.withDiscover(): HomePromptPlan = copy(
    inline = listOf(HomePrompt(type = PromptType.DISCOVER, id = PromptType.DISCOVER.key, afterRow = 0)) + inline,
)

/** [spotKey] of the screen [scope], as kept in [PromptSessionDismissals]. */
fun HomePrompt.scopedSpotKey(scope: PromptScope): String = "${scope.key}:$spotKey"

/** The plan without the cards in [dismissedSpots] (keys from [scopedSpotKey]). */
fun HomePromptPlan.withoutDismissed(dismissedSpots: Set<String>, scope: PromptScope = PromptScope.HOME): HomePromptPlan =
    if (dismissedSpots.isEmpty()) {
        this
    } else {
        HomePromptPlan(
            pinned = pinned.filter { it.scopedSpotKey(scope) !in dismissedSpots },
            inline = inline.filter { it.scopedSpotKey(scope) !in dismissedSpots },
        )
    }
