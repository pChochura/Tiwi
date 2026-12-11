package com.pointlessapps.filman.ui.components

import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * Remembers the window bounds of the item that is currently focused, so the quick actions menu
 * can open next to the item the user pressed instead of in the middle of the screen.
 */
internal object QuickActionsAnchor {
    var bounds: Rect? = null
}

/**
 * Sets the anchor from outside Compose (the XML screens), in window pixels, right before they open
 * a context menu for the item at these bounds.
 */
fun setQuickActionsAnchor(left: Float, top: Float, right: Float, bottom: Float) {
    QuickActionsAnchor.bounds = Rect(left, top, right, bottom)
}

/** Marks an item as a possible anchor of the quick actions menu. Apply it to focusable items. */
fun Modifier.quickActionsAnchor(): Modifier = composed {
    val state = remember { AnchorState() }
    this
        .onGloballyPositioned {
            state.bounds = it.boundsInWindow()
            if (state.isFocused) QuickActionsAnchor.bounds = state.bounds
        }
        .onFocusChanged {
            state.isFocused = it.isFocused || it.hasFocus
            if (state.isFocused) QuickActionsAnchor.bounds = state.bounds
        }
}

private class AnchorState {
    var isFocused = false
    var bounds: Rect? = null
}
