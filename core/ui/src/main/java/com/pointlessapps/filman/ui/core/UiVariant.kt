package com.pointlessapps.filman.ui.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Selects the UI implementation used for the Home and Details screens: Compose (the default) or
 * the XML (View) one.
 *
 * The user picks it in Settings > Advanced; the app stores that choice locally and feeds it in
 * through [setSaved]. The `ui_variant` intent extra (`adb shell am start ... --es ui_variant xml`)
 * overrides it for the current session without changing the saved choice; the benchmarks use it to
 * compare both implementations from a single build. An absent or unknown extra keeps the current
 * choice, so a deep-link intent without it never flips the screen mid-session.
 *
 * Both values are snapshot state, so screens reading [useXml] in composition switch immediately.
 */
object UiVariant {
    const val EXTRA = "ui_variant"
    const val VALUE_XML = "xml"
    const val VALUE_COMPOSE = "compose"

    private var savedChoice by mutableStateOf(false)
    private var sessionOverride by mutableStateOf<Boolean?>(null)

    val useXml: Boolean get() = sessionOverride ?: savedChoice

    /** Applies the intent extra as a session override. */
    fun update(extraValue: String?) {
        parseExtra(extraValue)?.let { sessionOverride = it }
    }

    /** The choice stored in settings. */
    fun setSaved(useXml: Boolean) {
        savedChoice = useXml
    }

    /** The user picked a variant in settings: it applies now and replaces any session override. */
    fun select(useXml: Boolean) {
        sessionOverride = null
        savedChoice = useXml
    }

    internal fun parseExtra(extraValue: String?): Boolean? = when (extraValue) {
        VALUE_XML -> true
        VALUE_COMPOSE -> false
        else -> null
    }

    internal fun reset() {
        savedChoice = false
        sessionOverride = null
    }
}
