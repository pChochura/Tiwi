package com.pointlessapps.filman.ui.player

import com.pointlessapps.filman.data.intro.CreditsSegment
import com.pointlessapps.filman.data.intro.CreditsStart
import com.pointlessapps.filman.data.intro.DialogueRange
import com.pointlessapps.filman.data.intro.IntroLookupResult
import com.pointlessapps.filman.data.intro.IntroMemory
import com.pointlessapps.filman.data.intro.IntroMemoryManager
import com.pointlessapps.filman.data.intro.IntroMemoryMap
import com.pointlessapps.filman.data.intro.IntroSegment
import com.pointlessapps.filman.data.intro.IntroSegmentAggregator
import com.pointlessapps.filman.data.intro.IntroSource
import com.pointlessapps.filman.data.intro.LearnedIntroEntry
import com.pointlessapps.filman.data.model.getTvShowKey
import com.pointlessapps.filman.player.lektor.model.SubtitleTimeline
import com.pointlessapps.filman.ui.player.model.IntroSkipUIState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

/** Spoken lines of the timeline in the video time domain, the input of the gap snapping. */
internal fun SubtitleTimeline.dialogueRanges(): List<DialogueRange> =
    cues.filter { isDialogueCue(it) }.map { DialogueRange(displayStartMs(it), displayEndMs(it)) }

/**
 * Skip-intro button. The intro services (TheIntroDB, IntroDB, SkipDB) are asked first; when none of
 * them knows the episode, the jump the user made in an earlier episode of the show is offered again
 * near the same time. The web twin lives in PlayerScreen.jsx (introCtxRef); keep both in lockstep.
 */
internal class PlayerIntroDelegate(
    private val aggregator: IntroSegmentAggregator,
    private val memoryManager: IntroMemoryManager,
    private val timelineProvider: (PlayerState) -> SubtitleTimeline?,
    private val stateProvider: () -> PlayerState,
    private val updateState: ((PlayerState) -> PlayerState) -> Unit,
) {
    /** Latest intro state for callbacks, like the web's `introCtxRef`. */
    private data class Context(
        val eligible: Boolean = false,
        val showKey: String? = null,
        val season: Int? = null,
        val hasProvider: Boolean = false,
        val confirmedNone: Boolean = false,
        val entry: LearnedIntroEntry? = null,
        val segment: IntroSegment? = null,
        val visible: Boolean = false,
        val creditsStartMs: Long? = null,
    )

    @Volatile
    private var context = Context()

    /** Start of the end credits (see [CreditsStart.resolve]), read by the next-episode button and the finished verdict. */
    val creditsStartMs: Long?
        get() = context.creditsStartMs

    private data class FetchKey(
        val tmdbId: Int?,
        val imdbId: String?,
        val season: Int,
        val episode: Int,
        val durationKey: Long,
        val isMovie: Boolean = false,
    )

    private class FetchRequest(val key: FetchKey?, val durationMs: Long)

    private var cacheEntry: LearnedIntroEntry? = null
    private var cacheTimeline: SubtitleTimeline? = null
    private var cacheDurationMs = 0L
    private var cacheValue: IntroSegment? = null

    private fun isEligible(state: PlayerState): Boolean {
        val base = state.detailedMedia?.baseItem ?: return false
        return base.isTvShow && base.seasonNumber != null && base.episodeNumber != null && !base.isTrailer
    }

    /** Movies are looked up too, only for their credits (the skip button stays TV only). */
    private fun isMovieLookup(state: PlayerState): Boolean {
        val base = state.detailedMedia?.baseItem ?: return false
        return !base.isTvShow && !base.isTrailer
    }

    private fun fetchRequest(state: PlayerState): FetchRequest {
        val media = state.detailedMedia
        val base = media?.baseItem
        val durationKey = IntroSegmentAggregator.durationKey(state.duration)
        if (media == null || base == null || state.duration <= 0 || durationKey == 0L) {
            return FetchRequest(null, 0)
        }
        if (isEligible(state)) {
            return FetchRequest(
                FetchKey(media.tmdbId, media.imdbId, base.seasonNumber!!, base.episodeNumber!!, durationKey),
                state.duration,
            )
        }
        if (isMovieLookup(state)) {
            return FetchRequest(
                FetchKey(media.tmdbId, media.imdbId, 0, 0, durationKey, isMovie = true),
                state.duration,
            )
        }
        return FetchRequest(null, 0)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun providerFlow(stateFlow: StateFlow<PlayerState>): Flow<IntroLookupResult> =
        stateFlow
            .map { fetchRequest(it) }
            .distinctUntilChanged { old, new -> old.key == new.key }
            .transformLatest { request ->
                emit(IntroLookupResult())
                val key = request.key ?: return@transformLatest
                emitAll(
                    channelFlow {
                        val result = aggregator.fetchIntroSegment(
                            tmdbId = key.tmdbId,
                            imdbId = key.imdbId,
                            season = if (key.isMovie) null else key.season,
                            episode = if (key.isMovie) null else key.episode,
                            durationMs = request.durationMs,
                            isMovie = key.isMovie,
                            onUpdate = { trySend(it) },
                        )
                        send(result)
                    },
                )
            }

    fun observeUiState(stateFlow: StateFlow<PlayerState>): Flow<IntroSkipUIState> =
        combine(providerFlow(stateFlow), memoryManager.memoryFlow, stateFlow) { provider, memory, state ->
            computeUiState(provider, memory, state)
        }.flowOn(PlayerDispatchers.compute)

    private fun computeUiState(
        provider: IntroLookupResult,
        memory: IntroMemoryMap,
        state: PlayerState,
    ): IntroSkipUIState {
        val eligible = isEligible(state)
        val base = state.detailedMedia?.baseItem
        val season = base?.seasonNumber
        val showKey = if (eligible) base?.getTvShowKey() else null
        val providerSegment = if (eligible) provider.segment else null
        val hasProvider = providerSegment != null
        val entry = if (eligible && showKey != null && !hasProvider && !provider.confirmedNone) {
            IntroMemory.pickLearnedEntry(memory[showKey], season)
        } else {
            null
        }
        val segment = when {
            !eligible -> null
            providerSegment != null -> alignProvider(providerSegment, timelineProvider(state))
            entry != null -> resolveLearned(entry, timelineProvider(state), state.duration)
            else -> null
        }
        val visible = eligible &&
                !state.isIntroDismissed &&
                IntroMemory.isIntroButtonVisible(segment, state.currentPositionMs)
        val creditsStartMs = if (eligible || isMovieLookup(state)) {
            resolveCredits(provider.credits, timelineProvider(state), state.duration)
        } else {
            null
        }
        context = Context(
            eligible = eligible,
            showKey = showKey,
            season = season,
            hasProvider = hasProvider,
            confirmedNone = provider.confirmedNone,
            entry = entry,
            segment = segment,
            visible = visible,
            creditsStartMs = creditsStartMs,
        )
        return IntroSkipUIState(
            isVisible = visible,
            skipToMs = segment?.endMs ?: 0L,
            isLearned = segment?.source == IntroSource.LEARNED,
            hasLearnedEntry = entry != null,
            needsTimingSubtitle = entry != null || hasProvider || (eligible && provider.credits != null),
            creditsStartMs = creditsStartMs,
        )
    }

    private var creditsSource: CreditsSegment? = null
    private var creditsTimeline: SubtitleTimeline? = null
    private var creditsDurationMs = 0L
    private var creditsValue: Long? = null

    /** Scans the cues with regexes, so the result is cached per service segment, timeline and duration. */
    private fun resolveCredits(credits: CreditsSegment?, timeline: SubtitleTimeline?, durationMs: Long): Long? {
        if (credits == null) return null
        if (creditsSource == credits && creditsTimeline === timeline && creditsDurationMs == durationMs) {
            return creditsValue
        }
        val value = CreditsStart.resolve(
            credits = credits,
            durationMs = durationMs,
            dialogue = timeline?.dialogueRanges(),
            lastDialogueEndMs = timeline?.lastDialogueEndMs(durationMs),
        )
        creditsSource = credits
        creditsTimeline = timeline
        creditsDurationMs = durationMs
        creditsValue = value
        return value
    }

    private var alignSource: IntroSegment? = null
    private var alignTimeline: SubtitleTimeline? = null
    private var alignValue: IntroSegment? = null

    /** Aligning scans the cues with regexes, so the result is cached per service segment and timeline. */
    private fun alignProvider(segment: IntroSegment, timeline: SubtitleTimeline?): IntroSegment {
        val cached = alignValue
        if (cached != null && alignSource == segment && alignTimeline === timeline) return cached
        val value = IntroMemory.alignSegmentToSubtitles(segment, timeline?.dialogueRanges())
        alignSource = segment
        alignTimeline = timeline
        alignValue = value
        return value
    }

    /** Snapping scans the cues with regexes, so the result is cached per entry, timeline and duration. */
    private fun resolveLearned(
        entry: LearnedIntroEntry,
        timeline: SubtitleTimeline?,
        durationMs: Long,
    ): IntroSegment? {
        if (cacheEntry == entry && cacheTimeline === timeline && cacheDurationMs == durationMs) {
            return cacheValue
        }
        val value = IntroMemory.resolveLearnedSegment(entry, timeline?.dialogueRanges(), durationMs)
        cacheEntry = entry
        cacheTimeline = timeline
        cacheDurationMs = durationMs
        cacheValue = value
        return value
    }

    /**
     * A manual forward jump of 15 s to 3 min early in an episode no service knows is remembered as the
     * intro. Never called for the skip button or the resume position.
     */
    fun onSeekCommitted(fromMs: Long, toMs: Long) {
        val intro = context
        val durationMs = stateProvider().duration
        val clamped = if (durationMs > 0) toMs.coerceAtMost(durationMs - 500).coerceAtLeast(0) else toMs.coerceAtLeast(0)
        if (!intro.eligible || intro.showKey == null || intro.hasProvider || intro.confirmedNone) return
        if (!IntroMemory.isIntroSeekCandidate(fromMs, clamped, durationMs)) return
        if (intro.entry != null && !IntroMemory.isNearLearnedEntry(intro.entry, fromMs)) return
        memoryManager.save(intro.showKey, intro.season, IntroMemory.createLearnedEntry(fromMs, clamped))
    }

    /** The skip button was pressed; the screen seeks to [IntroSkipUIState.skipToMs]. */
    fun onSkip() {
        val intro = context
        val segment = intro.segment ?: return
        updateState { it.copy(isIntroDismissed = true) }
        if (segment.source == IntroSource.LEARNED && intro.entry != null) {
            memoryManager.save(intro.showKey, intro.season, IntroMemory.registerLearnedAccept(intro.entry))
        }
    }

    /**
     * Back while the button is up: hide it for this episode. A remembered intro that is ignored twice
     * in a row is forgotten together with the other remembered entries of the show.
     */
    fun onDismiss() {
        val intro = context
        updateState { it.copy(isIntroDismissed = true) }
        val segment = intro.segment
        if (segment?.source == IntroSource.LEARNED && intro.entry != null) {
            val next = IntroMemory.registerLearnedMiss(intro.entry)
            if (next != null) {
                memoryManager.save(intro.showKey, intro.season, next)
            } else {
                memoryManager.clear(intro.showKey)
            }
        }
    }
}
