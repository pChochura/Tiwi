package com.pointlessapps.filman.data.home

import androidx.compose.runtime.Immutable
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.PromptState
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.local.distinctBySeries
import com.pointlessapps.filman.data.local.isSampled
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
}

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
    const val FINISH_MIN_IDLE_MS = 3 * DAY_MS
    const val FINISH_MAX_IDLE_MS = 180 * DAY_MS
    const val FINISH_MIN_PROGRESS = 0.05f
    const val FINISH_MAX_PROGRESS = 0.85f

    /** Important cards (did you like / finish) shown right below the hero; the rest go inline. */
    const val MAX_PINNED_IMPORTANT = 1

    /** Question cards mixed between the rows while scrolling ("Surprise me" comes on top). */
    const val MAX_INLINE_PROMPTS = 4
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
    private fun Random.pickWeighted(weights: List<Double>): Int {
        var roll = nextDouble() * weights.sum()
        weights.forEachIndexed { i, w ->
            if (roll < w) return i
            roll -= w
        }
        return weights.lastIndex
    }

    private fun ProgressItem.isSeries() = parentUrl != null && parentUrl != url

    private fun ProgressItem.subjectUrl() = parentUrl ?: url

    /**
     * The movie, or the whole series of an episode, a card is about. [known] (loaded rows,
     * favorites, watchlist) supplies the full title, poster and backdrop when it has the title;
     * the progress entry only knows the episode.
     */
    private fun ProgressItem.toSubject(known: Map<String, MovieItem>): MovieItem {
        val url = subjectUrl()
        val fallbackTitle = (if (isSeries()) seriesTitle else null) ?: titlePl
        val match = known[url.canonicalUrl()]
        return match?.copy(url = url, isTvShow = isSeries() || match.isTvShow)
            ?: MovieItem(url = url, titlePl = fallbackTitle, posterUrl = posterUrl, isTvShow = isSeries())
    }

    private fun knownTitles(titles: List<MovieItem>): Map<String, MovieItem> =
        titles.filter { it.url.isNotBlank() }.associateBy { it.url.canonicalUrl() }

    private fun isBlocked(urls: List<String>, dislikedKeys: Set<String>): Boolean =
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
    ): List<HomePrompt> {
        val favoriteUrls = favorites.mapTo(HashSet()) { it.url.canonicalUrl() }
        val titles = knownTitles(known + favorites)
        val dismissed = dismissedUrls(promptState, now)
        val seen = HashSet<String>()
        val out = mutableListOf<HomePrompt>()
        for (item in progress.distinctBySeries()) {
            if (item !is ProgressItem.Watched) continue
            if (now - item.timestamp > DID_YOU_LIKE_WINDOW_MS) continue
            if (item.isSeries() && item.hasNextEpisode) continue
            val subject = item.toSubject(titles)
            if (subject.url in seen) continue
            if (isBlocked(listOf(subject.url, item.url), dislikedKeys)) continue
            if (subject.url.canonicalUrl() in favoriteUrls) continue
            if (promptState.isSnoozed(PromptType.DID_YOU_LIKE.key, subject.url, now)) continue
            if (subject.url.canonicalUrl() in dismissed) continue
            seen += subject.url
            out += HomePrompt(
                type = PromptType.DID_YOU_LIKE,
                id = "${PromptType.DID_YOU_LIKE.key}:${subject.url}",
                movie = subject,
                daysAgo = ((now - item.timestamp) / DAY_MS).toInt().coerceAtLeast(0),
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

    private fun usableCandidates(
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
    private fun drawWeighted(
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
    fun inlineSlots(count: Int): List<Int> =
        List(count) { FIRST_INLINE_AFTER_ROW + it * INLINE_ROW_SPACING }

    /**
     * `pinned` goes right below the hero: one important card, or "Surprise me" once there are
     * none left. `inline` cards carry `afterRow`, the index of the row they follow. While an
     * important card holds the pinned slot, "Surprise me" takes the inline slot after the last
     * question card, so the questions keep their count and spacing. "Surprise me" is always shown.
     *
     * [previous] is the plan on screen. Its "what do you think" cards that are still valid keep
     * their place; only answered or no longer valid ones get a new title, drawn into the same
     * place. So dismissing one card never reshuffles the others, and focus can move to the card
     * that took its place.
     *
     * Important cards come in a random order leaning towards recent ones. [shownBefore] holds the
     * titles of the previous visit; they are drawn less often, so each visit shows new questions.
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
    ): HomePromptPlan {
        val known = candidates + favorites + watchlist
        val important = (
            planDidYouLike(now, progress, favorites, dislikedKeys, promptState, known) +
                planFinishStarted(now, progress, dislikedKeys, promptState, known)
            ).let { shuffleImportant(it, now, shownBefore, rng) }
        val pinnedImportant = important.take(MAX_PINNED_IMPORTANT)
        val overflow = important.drop(MAX_PINNED_IMPORTANT)

        val exclude = important.mapNotNullTo(HashSet()) { it.movie?.url?.canonicalUrl() } +
            dismissedUrls(promptState, now)
        // Enough "what do you think" titles to fill every inline slot; the mix below takes what fits.
        val thinkCount = MAX_INLINE_PROMPTS
        val seen = buildSeenSet(favorites, watchlist, progress)
        val kept = previous?.inline.orEmpty()
            .filter { it.type == PromptType.WHAT_THINK }
            .take(thinkCount)
            .map { prompt ->
                prompt.takeIf { p -> p.movie?.let { usableCandidates(listOf(it), seen, dislikedKeys, exclude).isNotEmpty() } == true }
            }
        val keptUrls = kept.mapNotNullTo(HashSet()) { it?.movie?.url?.canonicalUrl() }
        val fresh = ArrayDeque(
            planWhatThink(
                candidates = candidates,
                favorites = favorites,
                watchlist = watchlist,
                progress = progress,
                dislikedKeys = dislikedKeys,
                rng = rng,
                count = thinkCount - keptUrls.size,
                exclude = exclude + keptUrls,
                shownBefore = shownBefore,
            ),
        )
        // Kept cards stay at their index; freed indexes, then new ones, take fresh titles.
        val think = (kept.map { it ?: fresh.removeFirstOrNull() } + fresh)
            .filterNotNull()
            .take(thinkCount)

        val mixed = mixByType(
            queues = listOf(
                overflow.filter { it.type == PromptType.DID_YOU_LIKE },
                overflow.filter { it.type == PromptType.FINISH_STARTED },
                think,
            ),
            previousType = pinnedImportant.firstOrNull()?.type,
            limit = MAX_INLINE_PROMPTS,
        )
        val surprise = HomePrompt(type = PromptType.SURPRISE, id = PromptType.SURPRISE.key)
        if (pinnedImportant.isEmpty()) {
            val slots = inlineSlots(mixed.size)
            return HomePromptPlan(
                pinned = listOf(surprise),
                inline = mixed.mapIndexed { i, p -> p.copy(afterRow = slots[i]) },
            )
        }
        val withSurprise = mixed + surprise
        val slots = inlineSlots(withSurprise.size)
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

/** The plan without the cards in [dismissedSpots]. */
fun HomePromptPlan.withoutDismissed(dismissedSpots: Set<String>): HomePromptPlan =
    if (dismissedSpots.isEmpty()) {
        this
    } else {
        HomePromptPlan(
            pinned = pinned.filter { it.spotKey !in dismissedSpots },
            inline = inline.filter { it.spotKey !in dismissedSpots },
        )
    }
