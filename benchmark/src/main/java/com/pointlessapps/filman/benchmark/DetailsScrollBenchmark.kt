@file:OptIn(androidx.benchmark.macro.ExperimentalMetricApi::class)

package com.pointlessapps.filman.benchmark

import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** D-pad navigation on the details screen of a movie and of a series (episodes rows). */
@RunWith(AndroidJUnit4::class)
class DetailsScrollBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun scrollMovieDetails() = scroll("movie_550")

    @Test
    fun scrollSeriesDetails() = scroll(SERIES_MEDIA_KEY)

    private fun scroll(mediaKey: String) = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()) + traceMetrics(),
        compilationMode = COMPILATION_MODES.last(),
        startupMode = StartupMode.WARM,
        iterations = 5,
        setupBlock = {
            pressHome()
            device.executeShellCommand(
                "am start -a android.intent.action.VIEW " +
                    "-d tiwi://details?url=$mediaKey " +
                    "--es $UI_VARIANT_EXTRA $UI_VARIANT $TARGET_PACKAGE/.MainActivity",
            )
            device.wait(Until.hasObject(By.focusable(true)), 20_000)
            Thread.sleep(3_000)
        },
    ) {
        repeat(8) {
            device.pressDPadDown()
            Thread.sleep(300)
        }
        repeat(3) {
            device.pressDPadRight()
            Thread.sleep(300)
        }
        repeat(8) {
            device.pressDPadUp()
            Thread.sleep(300)
        }
    }
}
