package com.pointlessapps.filman.benchmark

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Player screen benchmarks. They need a configured stream API and network, because the title is
 * resolved and streamed for real. The player is already running when measuring starts, so the
 * numbers describe steady playback and not source resolution.
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class PlayerBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    private val metrics = listOf(
        FrameTimingMetric(),
        MemoryUsageMetric(MemoryUsageMetric.Mode.Max),
        // Counts how often Compose recomposes: the position decoupling should drive this down.
        TraceSectionMetric("Recomposer:recompose", TraceSectionMetric.Mode.Sum),
    )

    /** Controls hidden, video playing: the UI should be almost idle. */
    @Test
    fun steadyPlaybackControlsHidden() = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = metrics,
        compilationMode = COMPILATION_MODES.last(),
        startupMode = StartupMode.WARM,
        iterations = 3,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            startPlayerViaDeepLink()
            // Source resolution plus start; controls hide themselves after a few seconds.
            Thread.sleep(PLAYER_START_WAIT_MS)
        },
    ) {
        Thread.sleep(30_000)
    }

    /** Controls visible: the seek bar and position text update while the video plays. */
    @Test
    fun playbackWithControlsVisible() = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = metrics,
        compilationMode = COMPILATION_MODES.last(),
        startupMode = StartupMode.WARM,
        iterations = 3,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            startPlayerViaDeepLink()
            Thread.sleep(PLAYER_START_WAIT_MS)
        },
    ) {
        // Any key press shows the controls; keep them alive with small seek-free focus moves.
        repeat(10) {
            device.pressDPadUp()
            Thread.sleep(3_000)
        }
    }

    /** Repeated quick seeks, which exercise position, buffering and subtitle rescheduling. */
    @Test
    fun seekingDuringPlayback() = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = metrics,
        compilationMode = COMPILATION_MODES.last(),
        startupMode = StartupMode.WARM,
        iterations = 3,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            startPlayerViaDeepLink()
            Thread.sleep(PLAYER_START_WAIT_MS)
        },
    ) {
        repeat(6) {
            device.pressDPadRight()
            device.pressDPadRight()
            Thread.sleep(1_500)
            device.pressDPadLeft()
            Thread.sleep(2_500)
        }
    }

    private companion object {
        const val PLAYER_START_WAIT_MS = 25_000L
    }
}
