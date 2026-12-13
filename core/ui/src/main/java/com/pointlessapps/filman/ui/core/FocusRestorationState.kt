package com.pointlessapps.filman.ui.core

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer

@Stable
class FocusRestorationState(
    val focusRequester: FocusRequester,
    val lastFocusedItemKeys: List<String>,
) {
    val previousItemIndices = mutableMapOf<String, Int>()
}

val LocalFocusRestorationState = staticCompositionLocalOf<FocusRestorationState?> { null }

@Composable
fun Modifier.withFocusRestoration(itemKey: String): Modifier {
    val restorationState = LocalFocusRestorationState.current ?: return this

    return this.focusRequester(
        if (restorationState.lastFocusedItemKeys.lastOrNull() == itemKey) {
            restorationState.focusRequester
        } else {
            FocusRequester.Default
        },
    )
}

@Composable
fun <T> Modifier.withFocusRestoration(
    itemIndex: Int,
    items: List<T>,
    sectionPrefix: String,
    itemKeyMapper: (T) -> String,
): Modifier {
    val restorationState = LocalFocusRestorationState.current ?: return this
    val item = items[itemIndex]
    val itemKey = "$sectionPrefix${itemKeyMapper(item)}"
    val lastFocusedKey = restorationState.lastFocusedItemKeys.lastOrNull()

    var isFallback = false
    if (lastFocusedKey != null && lastFocusedKey.startsWith(sectionPrefix)) {
        val focusedItemMissing =
            items.none {
                "$sectionPrefix${itemKeyMapper(it)}" == lastFocusedKey
            }
        if (focusedItemMissing) {
            val oldIndex = restorationState.previousItemIndices[lastFocusedKey] ?: 0
            val fallbackIndex = oldIndex.coerceAtMost(items.lastIndex).coerceAtLeast(0)
            isFallback = itemIndex == fallbackIndex
        }
    }

    DisposableEffect(itemKey, itemIndex) {
        restorationState.previousItemIndices[itemKey] = itemIndex
        onDispose { }
    }

    return this.focusRequester(
        if (lastFocusedKey == itemKey || isFallback) {
            restorationState.focusRequester
        } else {
            FocusRequester.Default
        },
    )
}

enum class SectionFocusRestorationId(
    val prefix: String,
) {
    FEATURED("featured_"),
    EPISODES("episodes_"),
    CREW("crew_"),
    CONTINUE_WATCHING("continue_"),
    JUMP_BACK_IN("jump_back_in_"),
    RECOMMENDED("recommended_"),
    FILTER_BAR("filter_bar_"),
    ;

    companion object {
        fun moviesRowPrefix(titleId: String): String = "movies_row_${titleId}_"
    }
}
