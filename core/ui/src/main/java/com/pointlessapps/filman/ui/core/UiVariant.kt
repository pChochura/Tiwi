package com.pointlessapps.filman.ui.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Selects the UI implementation of the browsing screens. XML (Android views) is the only one users
 * get: the former settings option is gone and any choice stored by it is ignored.
 *
 * The Compose implementation is deprecated and kept only for development: the `ui_variant` intent
 * extra (`adb shell am start ... --es ui_variant compose`) switches to it for the current session,
 * which the benchmarks use to compare both implementations. An absent or unknown extra keeps the
 * current variant, so a deep-link intent never flips the screen mid-session.
 */
object UiVariant {
    const val EXTRA = "ui_variant"
    const val VALUE_XML = "xml"

    /** Deprecated Compose screens; development and benchmarks only. */
    const val VALUE_COMPOSE = "compose"

    private var sessionOverride by mutableStateOf<Boolean?>(null)

    val useXml: Boolean get() = sessionOverride ?: true

    /** Applies the intent extra as a session override. */
    fun update(extraValue: String?) {
        parseExtra(extraValue)?.let { sessionOverride = it }
    }

    internal fun parseExtra(extraValue: String?): Boolean? = when (extraValue) {
        VALUE_XML -> true
        VALUE_COMPOSE -> false
        else -> null
    }

    internal fun reset() {
        sessionOverride = null
    }
}
