package com.pointlessapps.filman.ui.login

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pointlessapps.filman.data.api.TiwiRepository
import com.pointlessapps.filman.data.local.FavoritesManager
import com.pointlessapps.filman.data.local.ProgressManager
import com.pointlessapps.filman.data.local.SessionManager
import com.pointlessapps.filman.data.model.MovieItem
import com.pointlessapps.filman.data.onboarding.OnboardingCatalog
import com.pointlessapps.filman.data.onboarding.OnboardingRow
import com.pointlessapps.filman.data.sync.SyncManager
import com.pointlessapps.filman.data.telemetry.Analytics
import com.pointlessapps.filman.data.telemetry.AnalyticsEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class OnboardingPhase { INTRO, PICK }

@Immutable
data class OnboardingState(
    val isLoading: Boolean = true,
    val phase: OnboardingPhase = OnboardingPhase.INTRO,
    val rows: List<OnboardingRow> = emptyList(),
    val posters: List<String> = emptyList(),
    val watchedUrls: Set<String> = emptySet(),
    val likedUrls: Set<String> = emptySet(),
)

/** First-run picker shown after a registration: seen and liked titles seed the new account. */
class OnboardingViewModel(
    private val repository: TiwiRepository,
    private val progressManager: ProgressManager,
    private val favoritesManager: FavoritesManager,
    private val sessionManager: SessionManager,
    private val syncManager: SyncManager,
) : ViewModel() {

    private val _state = MutableStateFlow(OnboardingState())
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    private val _finished = Channel<Unit>(Channel.CONFLATED)
    val finished = _finished.receiveAsFlow()

    private val watched = LinkedHashMap<String, MovieItem>()
    private val liked = LinkedHashMap<String, MovieItem>()

    init {
        Analytics.instance.track(AnalyticsEvent.ONBOARDING_STARTED)
        viewModelScope.launch {
            val loaded = OnboardingCatalog.ROWS.map { spec ->
                async {
                    val items = try {
                        repository.getFeedPage(spec.feed).movies
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    OnboardingRow(spec.id, items)
                }
            }.awaitAll()
            val rows = OnboardingCatalog.dedupeRows(loaded)
            _state.update {
                it.copy(
                    isLoading = false,
                    rows = rows,
                    posters = OnboardingCatalog.collagePosters(rows),
                )
            }
        }
    }

    fun onStart() = _state.update { it.copy(phase = OnboardingPhase.PICK) }

    fun onToggleWatched(item: MovieItem) {
        if (watched.remove(item.url) == null) watched[item.url] = item
        _state.update { it.copy(watchedUrls = watched.keys.toSet()) }
    }

    fun onToggleLiked(item: MovieItem) {
        if (liked.remove(item.url) == null) liked[item.url] = item
        _state.update { it.copy(likedUrls = liked.keys.toSet()) }
    }

    fun onFinish(skipped: Boolean) {
        if (!skipped) {
            OnboardingCatalog.applySelection(
                progressManager,
                favoritesManager,
                watched = watched.values,
                liked = liked.values,
            )
        }
        sessionManager.setOnboardingPending(false)
        Analytics.instance.track(
            if (skipped) AnalyticsEvent.ONBOARDING_SKIPPED else AnalyticsEvent.ONBOARDING_COMPLETED,
            mapOf(
                "watched" to if (skipped) 0 else watched.size,
                "liked" to if (skipped) 0 else liked.size,
            ),
        )
        syncManager.triggerSync()
        _finished.trySend(Unit)
    }
}
