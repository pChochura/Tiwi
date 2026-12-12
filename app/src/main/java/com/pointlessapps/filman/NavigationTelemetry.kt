package com.pointlessapps.filman

internal object NavigationTelemetry {
    /** Class name only: route arguments can hold titles and URLs, so they are never logged. */
    fun routeName(route: Route): String = route::class.simpleName ?: "Unknown"

    /** Describes how [current] differs from [previous], or null when nothing changed. */
    fun describe(previous: List<String>, current: List<String>): String? = when {
        previous == current -> null
        current.size > previous.size -> "push ${current.last()}"
        current.size < previous.size -> "pop to ${current.lastOrNull() ?: "empty"}"
        else -> "replace ${previous.lastOrNull()} with ${current.lastOrNull()}"
    }
}
