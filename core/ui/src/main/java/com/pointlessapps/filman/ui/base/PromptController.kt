package com.pointlessapps.filman.ui.base

import com.pointlessapps.filman.core.ui.R
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.home.HomePrompt
import com.pointlessapps.filman.data.home.HomePromptPlan
import com.pointlessapps.filman.data.home.HomeSectionPlanner
import com.pointlessapps.filman.data.home.Mood
import com.pointlessapps.filman.data.home.PromptScope
import com.pointlessapps.filman.data.home.PromptSessionDismissals
import com.pointlessapps.filman.data.home.PromptType
import com.pointlessapps.filman.data.home.PromptVisit
import com.pointlessapps.filman.data.home.SurpriseSource
import com.pointlessapps.filman.data.home.chooseSurpriseTitle
import com.pointlessapps.filman.data.home.surpriseRequest
import com.pointlessapps.filman.data.home.withDiscover
import com.pointlessapps.filman.data.home.withoutDismissed
import com.pointlessapps.filman.data.local.DislikedManager
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.PromptState
import com.pointlessapps.filman.data.local.PromptStateManager
import com.pointlessapps.filman.data.local.WatchlistManager
import com.pointlessapps.filman.data.local.canonicalUrl
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.model.ProgressItem
import com.pointlessapps.filman.data.rows.createRng
import com.pointlessapps.filman.ui.core.AppToaster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

/** What a screen shows of its question cards. */
data class PromptsUiState(
    val plan: HomePromptPlan = HomePromptPlan(),
    /** A "Surprise me" or mood pick is being looked up. */
    val isBusy: Boolean = false,
)

/**
 * The question cards of one screen ([scope]): plans them again whenever the library, the answered
 * questions, the loaded rows or the visit change, and carries out what their buttons do. Home and
 * the Movies, TV Shows and Kids tabs each own one. Answers are shared between screens through
 * [PromptStateManager]; closed spots are per screen.
 */
class PromptController(
    private val coroutineScope: CoroutineScope,
    private val scope: PromptScope,
    private val repository: TiwiRepository,
    private val favoritesManager: FavoritesManager?,
    private val watchlistManager: WatchlistManager?,
    private val progressManager: ProgressManager?,
    private val dislikedManager: DislikedManager?,
    private val promptStateManager: PromptStateManager?,
    /** Titles of the screen's fixed rows: what "What do you think" and "Because you liked" draw from. */
    candidates: Flow<List<MovieItem>>,
    /** Series with a new episode out; only Home and TV Shows have them. */
    newEpisodes: Flow<List<MovieItem>> = flowOf(emptyList()),
    /** Titles that "Surprise me" may also pick from (whatever the screen has loaded). */
    private val extraPool: () -> List<MovieItem>,
    /** Opens details, adds to favorites and so on, through the screen's own event handling. */
    private val dispatch: (BaseEvent) -> Unit,
) {
    private val _state = MutableStateFlow(PromptsUiState())
    val state: StateFlow<PromptsUiState> = _state.asStateFlow()

    private data class Library(
        val progress: List<ProgressItem>,
        val favorites: List<MovieItem>,
        val watchlist: List<MovieItem>,
        val dislikedKeys: Set<String>,
        val promptState: PromptState,
        val newEpisodes: List<MovieItem>,
    )

    private data class Inputs(
        val library: Library,
        val candidates: List<MovieItem>,
        val dismissedSpots: Set<String>,
        val seed: Long,
    )

    /** The last plan before dismissed spots are removed; the next plan keeps its cards in place. */
    private var plannedPrompts: HomePromptPlan? = null
    private var plannedSeed: Long? = null

    /** Titles shown on the previous visit; the next visit draws them less often. */
    private var shownBefore: Set<String> = emptySet()

    init {
        val library = combine(
            progressManager?.progressItemsFlow ?: flowOf(emptyList()),
            favoritesManager?.favoritesFlow ?: flowOf(emptyList()),
            watchlistManager?.watchlistFlow ?: flowOf(emptyList()),
            dislikedManager?.state?.map { it.keys } ?: flowOf(emptySet()),
            promptStateManager?.state ?: flowOf(PromptState()),
        ) { progress, favorites, watchlist, dislikedKeys, promptState ->
            Library(progress, favorites, watchlist, dislikedKeys, promptState, emptyList())
        }.let { base -> combine(base, newEpisodes) { lib, episodes -> lib.copy(newEpisodes = episodes) } }
        coroutineScope.launch {
            combine(library, candidates, PromptSessionDismissals.spots, PromptVisit.seed) { lib, movies, dismissed, seed ->
                Inputs(lib, movies, dismissed, seed)
            }.collect { (lib, movies, dismissed, seed) ->
                if (seed != plannedSeed) {
                    // A new visit: forget the cards on screen and draw new ones.
                    if (plannedSeed != null) shownBefore = HomeSectionPlanner.titlesOf(plannedPrompts)
                    plannedPrompts = null
                    plannedSeed = seed
                }
                val plan = HomeSectionPlanner.planHomePrompts(
                    now = System.currentTimeMillis(),
                    progress = lib.progress,
                    favorites = lib.favorites,
                    watchlist = lib.watchlist,
                    dislikedKeys = lib.dislikedKeys,
                    promptState = lib.promptState,
                    candidates = movies,
                    rng = createRng(seed, scope.key, "prompts"),
                    previous = plannedPrompts,
                    shownBefore = shownBefore,
                    scope = scope,
                    newEpisodes = lib.newEpisodes,
                )
                plannedPrompts = plan
                val cards = if (scope == PromptScope.HOME) plan.withDiscover() else plan
                _state.update { it.copy(plan = cards.withoutDismissed(dismissed, scope)) }
            }
        }
    }

    private fun snooze(prompt: HomePrompt, url: String? = prompt.movie?.url) {
        if (url != null) promptStateManager?.snooze(prompt.type.key, url)
    }

    /** First button: like it, resume, watch, save for later, rate it loved, or a mood. */
    fun primary(prompt: HomePrompt) {
        val movie = prompt.movie
        when (prompt.type) {
            PromptType.DID_YOU_LIKE -> {
                if (movie == null) return
                addFavorite(movie)
                snooze(prompt)
            }

            PromptType.FINISH_STARTED -> {
                val item = prompt.resumeItem ?: return
                val parentUrl = item.parentUrl
                if (parentUrl != null && parentUrl != item.url) {
                    dispatch(BaseEvent.OpenMovieDetails(parentUrl, true, item.url, null))
                } else {
                    dispatch(BaseEvent.OpenMovieDetails(item.url, true, null, null))
                }
            }

            PromptType.WHAT_THINK -> {
                if (movie == null) return
                if (watchlistManager?.isInWatchlist(movie.url) != true) dispatch(BaseEvent.AddToWatchlist(movie))
            }

            PromptType.SURPRISE -> surprise(null)
            PromptType.REWATCH, PromptType.WATCHLIST_NUDGE -> {
                if (movie == null) return
                // A movie starts playing; a series opens its page to pick the episode.
                dispatch(BaseEvent.OpenMovieDetails(movie.url, !movie.isTvShow, null, movie.detailsRequest))
                snooze(prompt)
            }

            PromptType.SIMILAR -> open(prompt)
            PromptType.NEW_SEASON -> {
                if (movie == null) return
                dispatch(BaseEvent.OpenMovieDetails(movie.url, true, prompt.episodeUrl, movie.detailsRequest))
                snooze(prompt)
            }

            PromptType.RATE -> {
                if (movie == null) return
                addFavorite(movie)
                snooze(prompt)
            }

            PromptType.MOOD -> prompt.moods.getOrNull(0)?.let(::surprise)
            PromptType.DISCOVER -> dispatch(BaseEvent.OpenDiscover)
        }
    }

    /** Second button: don't recommend, not now, later, "it was OK", remove, or a mood. */
    fun secondary(prompt: HomePrompt) {
        val movie = prompt.movie
        when (prompt.type) {
            PromptType.DID_YOU_LIKE, PromptType.FINISH_STARTED, PromptType.SIMILAR -> {
                if (movie == null) return
                dispatch(BaseEvent.DontRecommend(movie))
                snooze(prompt)
            }

            PromptType.WHAT_THINK -> movie?.let { dispatch(BaseEvent.DontRecommend(it)) }
            PromptType.SURPRISE, PromptType.DISCOVER -> Unit
            PromptType.REWATCH, PromptType.RATE -> snooze(prompt)
            PromptType.NEW_SEASON -> {
                if (movie == null) return
                if (watchlistManager?.isInWatchlist(movie.url) != true) dispatch(BaseEvent.AddToWatchlist(movie))
                snooze(prompt)
            }

            PromptType.WATCHLIST_NUDGE -> {
                if (movie == null) return
                dispatch(BaseEvent.RemoveFromWatchlist(movie.url))
                snooze(prompt)
            }

            PromptType.MOOD -> prompt.moods.getOrNull(1)?.let(::surprise)
        }
    }

    /** Third button: "Not for me" on the rate card, or the third mood. */
    fun tertiary(prompt: HomePrompt) {
        when (prompt.type) {
            PromptType.RATE -> {
                val movie = prompt.movie ?: return
                dispatch(BaseEvent.DontRecommend(movie))
                snooze(prompt)
            }

            PromptType.MOOD -> prompt.moods.getOrNull(2)?.let(::surprise)
            else -> Unit
        }
    }

    /** The card's image or title was clicked. */
    fun open(prompt: HomePrompt) {
        val movie = prompt.movie ?: return
        dispatch(BaseEvent.OpenMovieDetails(movie.url, false, null, movie.detailsRequest))
    }

    /**
     * The card's close button. A card about a title hides that title from every question card for
     * a while (it stays in the rows; this is not "Don't recommend"); cards without a title keep
     * their spot empty for the visit.
     */
    fun dismiss(prompt: HomePrompt) {
        val movie = prompt.movie
        if (movie == null) {
            PromptSessionDismissals.dismiss(prompt, scope)
        } else {
            promptStateManager?.snooze(HomeSectionPlanner.DISMISSED_KEY, movie.url.canonicalUrl())
        }
    }

    private fun addFavorite(movie: MovieItem) {
        if (favoritesManager?.isFavorite(movie.url) != true) dispatch(BaseEvent.AddToFavorites(movie))
    }

    /** Opens a random title of the screen's kind that fits the user's taste, or the [mood]. */
    private fun surprise(mood: Mood?) {
        if (_state.value.isBusy) return
        _state.update { it.copy(isBusy = true) }
        val source = SurpriseSource(scope = scope, mood = mood)
        coroutineScope.launch {
            val pick = try {
                chooseSurpriseTitle(
                    repository = repository,
                    favorites = favoritesManager?.getFavorites().orEmpty(),
                    watchlist = watchlistManager?.getWatchlist().orEmpty(),
                    progress = progressManager?.progressItemsFlow?.value.orEmpty(),
                    dislikedKeys = dislikedManager?.state?.value?.keys.orEmpty(),
                    rng = createRng(Random.nextLong(), "surprise"),
                    source = source,
                    extra = extraPool(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } finally {
                _state.update { it.copy(isBusy = false) }
            }
            if (pick == null) {
                AppToaster.show(R.string.home_prompt_surprise_failed)
            } else {
                dispatch(BaseEvent.OpenMovieDetails(pick.url, false, null, pick.surpriseRequest(source)))
            }
        }
    }
}
