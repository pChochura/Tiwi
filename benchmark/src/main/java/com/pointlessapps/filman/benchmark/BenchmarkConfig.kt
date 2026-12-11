package com.pointlessapps.filman.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.TraceSectionMetric
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

internal const val TARGET_PACKAGE = "com.pointlessapps.filman"

/** UI implementation under test, passed as `-e variant compose|xml` instrumentation argument. */
internal val UI_VARIANT: String =
    InstrumentationRegistry.getArguments().getString("variant") ?: "compose"

/** Intent extra that overrides the UI-variant setting for one session (see UiVariant.kt). */
internal const val UI_VARIANT_EXTRA = "ui_variant"

/** Trace sections emitted by the app; XML and Compose variants use the same names. */
@OptIn(ExperimentalMetricApi::class)
internal fun traceMetrics() = listOf(
    TraceSectionMetric("Tiwi.Inflate", mode = TraceSectionMetric.Mode.Sum),
    TraceSectionMetric("Tiwi.Bind", mode = TraceSectionMetric.Mode.Sum),
    TraceSectionMetric("Recomposer:recompose", mode = TraceSectionMetric.Mode.Sum),
)

internal fun MacrobenchmarkScope.launchWithVariant() =
    startActivityAndWait { it.putExtra(UI_VARIANT_EXTRA, UI_VARIANT) }

/** Series used by the details benchmark so the episodes rows are exercised. */
internal const val SERIES_MEDIA_KEY = "show_1396"

/** Canonical media key the deep link parser accepts; full TMDB URLs are rejected as legacy. */
private const val PLAYER_MEDIA_KEY = "movie_550"

/**
 * Compilation modes compared by the benchmarks. `None` is the worst case on a freshly installed
 * app, `Partial` is what users get from Play with the baseline profile applied.
 */
internal val COMPILATION_MODES = listOf(
    CompilationMode.None(),
    CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.UseIfAvailable),
)

/**
 * Opens the player through the app's deep link and waits until the media session reports real
 * playback, so measurements never start on a loader or an error screen.
 */
internal fun MacrobenchmarkScope.startPlayerViaDeepLink(timeoutMs: Long = 90_000) {
    // executeShellCommand splits on spaces without a shell, so the URI must not be quoted:
    // quotes would reach the app as part of the scheme.
    device.executeShellCommand(
        "am start -a android.intent.action.VIEW " +
            "-d tiwi://details?url=$PLAYER_MEDIA_KEY&autoplay=true $TARGET_PACKAGE/.MainActivity",
    )
    device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE)), 10_000)
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (device.executeShellCommand("dumpsys media_session").contains("state=PLAYING")) return
        Thread.sleep(1_000)
    }
    error("Player did not start within ${timeoutMs / 1000} s; check the stream API and network")
}
