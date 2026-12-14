package com.pointlessapps.filman.data.home

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

/**
 * One visit to the app: from opening it (or coming back after [MIN_AWAY_MS] in the background)
 * until it goes away again. Each visit draws its Home prompt cards with a new [seed], so the
 * questions differ every time the app is opened, while staying put during the visit.
 */
object PromptVisit {
    /** Shorter trips away (a quick look at another app) keep the visit and its cards. */
    const val MIN_AWAY_MS = 5 * 60 * 1000L

    private val _seed = MutableStateFlow(Random.nextLong())
    val seed: StateFlow<Long> = _seed.asStateFlow()

    private var leftAt: Long? = null

    /** The app went to the background. */
    fun pause(now: Long = System.currentTimeMillis()) {
        leftAt = now
    }

    /** The app came to the foreground: starts a new visit after a long enough break. */
    fun start(now: Long = System.currentTimeMillis()) {
        val away = leftAt?.let { now - it } ?: return
        leftAt = null
        if (away < MIN_AWAY_MS) return
        PromptSessionDismissals.clear()
        _seed.value = Random.nextLong()
    }
}
