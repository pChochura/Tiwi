package com.pointlessapps.filman.data.home

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Home prompt spots dismissed with a card's close button (cards without a title, like Surprise
 * me; title cards snooze their title instead). Kept in memory until the next visit
 * ([PromptVisit.start]). The web client keeps the same set in useHomePrompts.js.
 */
object PromptSessionDismissals {
    private val _spots = MutableStateFlow<Set<String>>(emptySet())
    val spots: StateFlow<Set<String>> = _spots.asStateFlow()

    fun dismiss(prompt: HomePrompt) {
        _spots.update { it + prompt.spotKey }
    }

    fun clear() {
        _spots.value = emptySet()
    }
}
