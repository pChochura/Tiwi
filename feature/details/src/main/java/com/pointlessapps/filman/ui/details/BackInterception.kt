package com.pointlessapps.filman.ui.details

/**
 * Back scrolls the details list to the top only when the list is actually composed and scrolled.
 * While loading, the skeleton is shown and the saved list state may hold a stale scroll position,
 * so intercepting would swallow Back with nothing to scroll.
 */
internal fun shouldInterceptBack(isLoading: Boolean, isPosterSectionVisible: Boolean): Boolean =
    !isLoading && !isPosterSectionVisible
