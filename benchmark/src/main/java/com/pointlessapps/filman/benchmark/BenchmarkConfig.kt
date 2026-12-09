package com.pointlessapps.filman.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

internal const val TARGET_PACKAGE = "com.pointlessapps.filman"

/** A title that resolves to a playable stream; the same one the baseline profile generator uses. */
private const val PLAYER_DETAILS_URL = "https://www.themoviedb.org/movie/550-fight-club"

/**
 * Compilation modes compared by the benchmarks. `None` is the worst case on a freshly installed
 * app, `Partial` is what users get from Play with the baseline profile applied.
 */
internal val COMPILATION_MODES = listOf(
    CompilationMode.None(),
    CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.UseIfAvailable),
)

/** Opens the player through the same deep link the baseline profile generator uses. */
internal fun MacrobenchmarkScope.startPlayerViaDeepLink() {
    val deepLink = "filman://details?url=" +
        java.net.URLEncoder.encode(PLAYER_DETAILS_URL, "UTF-8") + "&autoPlay=true"
    device.executeShellCommand(
        "am start -a android.intent.action.VIEW -d \"$deepLink\" $TARGET_PACKAGE/.MainActivity",
    )
    device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE)), 10_000)
}
