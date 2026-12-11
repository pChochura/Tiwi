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

/** D-pad navigation through the catalog rows: the main browsing interaction on a TV. */
@RunWith(AndroidJUnit4::class)
class HomeScrollBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun scrollHomeRows() = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()) + traceMetrics(),
        compilationMode = COMPILATION_MODES.last(),
        startupMode = StartupMode.WARM,
        iterations = 5,
        setupBlock = {
            pressHome()
            launchWithVariant()
            device.wait(Until.hasObject(By.focusable(true)), 15_000)
            Thread.sleep(2_000)
        },
    ) {
        repeat(12) {
            device.pressDPadDown()
            Thread.sleep(250)
        }
        repeat(4) {
            device.pressDPadRight()
            Thread.sleep(250)
        }
        repeat(12) {
            device.pressDPadUp()
            Thread.sleep(250)
        }
    }
}
