package com.pointlessapps.filman.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generatePlayerProfile() =
        baselineProfileRule.collect(
            packageName = "com.pointlessapps.filman",
            maxIterations = 2,
            includeInStartupProfile = false,
        ) {
            pressHome()
            startActivityAndWait()

            val detailsUrl =
                "https://www.themoviedb.org/movie/550-fight-club"
            val deepLink =
                "filman://details?url=${java.net.URLEncoder.encode(detailsUrl, "UTF-8")}" +
                    "&autoPlay=true"

            device.executeShellCommand(
                "am start -a android.intent.action.VIEW -d \"$deepLink\" com.pointlessapps.filman/.MainActivity",
            )

            device.wait(Until.hasObject(By.focusable(true)), 20_000)
            Thread.sleep(5_000)

            for (i in 1..3) {
                device.pressDPadCenter()
                Thread.sleep(500)
            }

            device.pressBack()
            Thread.sleep(1_000)
            device.pressBack()
        }

    @Test
    fun generate() =
        baselineProfileRule.collect(
            packageName = "com.pointlessapps.filman",
            maxIterations = 1,
            includeInStartupProfile = true,
        ) {
            // Press home to start from a clean state
            pressHome()
            startActivityAndWait()

            // Wait until the main screen's lazy grid is loaded.
            device.wait(Until.hasObject(By.focusable(true)), 10_000)

            // Iterate through 4 tabs to ensure we capture layout passes for different screens
            for (tab in 0..3) {
                // Wait a moment for the current tab's data to load
                device.wait(Until.hasObject(By.focusable(true)), 5_000)
                Thread.sleep(1000)

                // Fast scroll down
                for (i in 1..15) {
                    device.pressDPadDown()
                    Thread.sleep(100) // Fast interval
                }

                // Small pause at the bottom
                Thread.sleep(500)

                // Press the Back button, which automatically scrolls to the top
                device.pressBack()

                // Wait for the smooth scroll-to-top animation to finish
                Thread.sleep(2000)

                if (tab == 2) {
                    var tvShowOpened = false
                    var attempts = 0

                    // Fast scroll down
                    for (i in 1..4) {
                        device.pressDPadDown()
                        device.pressDPadRight()
                        Thread.sleep(100) // Fast interval
                    }

                    while (!tvShowOpened && attempts < 5) {
                        attempts++

                        // Open the currently focused TV show
                        device.pressDPadCenter()

                        // Wait for the screen to load
                        device.wait(Until.hasObject(By.focusable(true)), 10_000)
                        Thread.sleep(2000)

                        // Check if we hit the AuthScreen
                        if (device.hasObject(By.text("Username")) || device.hasObject(By.text("Filman.cc Setup"))) {
                            // Auth required, go back to the TvShows screen
                            device.pressBack()
                            device.pressBack()
                            device.pressBack()
                            Thread.sleep(2000)

                            // Move to the next TV show to try again
                            device.pressDPadRight()
                            Thread.sleep(500)
                        } else {
                            tvShowOpened = true
                        }
                    }

                    if (tvShowOpened) {
                        // Scroll to the latest season by holding the down button
                        for (j in 1..40) {
                            device.pressDPadDown()
                            Thread.sleep(50)
                        }

                        // Press back to return to the TvShows screen
                        device.pressBack()
                        Thread.sleep(2000)
                    }
                }

                if (tab < 3) {
                    // Press Up a few times to ensure the TabRow regains focus
                    for (i in 1..3) {
                        device.pressDPadUp()
                        Thread.sleep(150)
                    }

                    // Switch to the next tab
                    device.pressDPadRight()
                    Thread.sleep(500)
                }
            }
        }
}
