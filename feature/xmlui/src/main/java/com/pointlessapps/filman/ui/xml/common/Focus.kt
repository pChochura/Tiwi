package com.pointlessapps.filman.ui.xml.common

import android.content.Context
import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * A top-level screen item that holds focusable views, laid out as lines (top to bottom) of items
 * (left to right). The screen uses it to move focus deterministically instead of relying on
 * Android's geometric focus search, which can pick a view outside the list (the Compose navigation
 * bar) when the target row is not laid out yet.
 */
internal interface FocusSection {
    val lineCount: Int

    /** Line focused when focus enters the section from another one. */
    val entryLine: Int get() = 0

    /** Left on the first item goes to the last one and vice versa (Compose rows do the same). */
    val wrapsHorizontally: Boolean get() = false

    fun itemCount(line: Int): Int

    /** (line, index) of [focused] inside this section, or null when it is not one of its items. */
    fun locate(focused: View): Pair<Int, Int>?

    fun focus(line: Int, index: Int): Boolean

    /** Item focused when focus enters [line] from another section. */
    fun entryIndex(line: Int): Int = 0

    /** [line] sits level with the navigation bar, so left of its first item is the bar. */
    fun isBesideNavigationBar(line: Int): Boolean = false

    /** Focus leaves the section from ([line], [index]). */
    fun onLeave(line: Int, index: Int) {}
}

/** A horizontal RecyclerView as a single-line [FocusSection]. */
internal class RowFocus(private val rv: RecyclerView) {
    fun itemCount(): Int = rv.adapter?.itemCount ?: 0

    fun indexOf(focused: View): Int? =
        rv.findContainingViewHolder(focused)?.bindingAdapterPosition?.takeIf { it != RecyclerView.NO_POSITION }

    fun focus(index: Int): Boolean {
        if (index !in 0 until itemCount()) return false
        focusPosition(rv, index)
        return true
    }
}

/**
 * Scrolls [parent] so the focused rectangle ends up in the middle of it. Tall top-level items
 * (the home featured section, the details poster section) are aligned to the top instead, so they
 * stay fully visible like in the Compose screens. An item that fits below [topSafePx] (the area
 * under the navigation bar) is never scrolled above it, so its header stays visible.
 */
private fun scrollToCenter(
    parent: RecyclerView,
    child: View,
    rect: Rect,
    immediate: Boolean,
    horizontal: Boolean,
    alignTallItemsToTop: Boolean,
    topSafePx: Int = 0,
): Boolean {
    val parentSize = if (horizontal) parent.width else parent.height
    if (parentSize == 0) return false
    val delta = if (!horizontal && alignTallItemsToTop && child.height > parentSize * TALL_ITEM_FRACTION) {
        child.top - parent.paddingTop
    } else {
        val start = if (horizontal) child.left + rect.left - child.scrollX else child.top + rect.top - child.scrollY
        val size = if (horizontal) rect.width() else rect.height()
        val centered = start + size / 2 - parentSize / 2
        val fitsBelowSafeArea = child.height <= parentSize - topSafePx
        if (!horizontal && topSafePx > 0 && fitsBelowSafeArea) minOf(centered, child.top - topSafePx) else centered
    }
    if (delta == 0) return false
    val dx = if (horizontal) delta else 0
    val dy = if (horizontal) 0 else delta
    if (immediate) parent.scrollBy(dx, dy) else parent.smoothScrollBy(dx, dy)
    return true
}

private const val TALL_ITEM_FRACTION = 0.75f

internal class CenteringLinearLayoutManager(
    context: Context,
    orientation: Int,
) : LinearLayoutManager(context, orientation, false) {

    override fun requestChildRectangleOnScreen(
        parent: RecyclerView,
        child: View,
        rect: Rect,
        immediate: Boolean,
        focusedChildVisible: Boolean,
    ): Boolean = scrollToCenter(parent, child, rect, immediate, orientation == HORIZONTAL, alignTallItemsToTop = false)

    /** Keeps the neighbours of the focused item laid out so focus can always move to them. */
    override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
        val size = if (orientation == HORIZONTAL) width else height
        extraLayoutSpace[0] = size / 2
        extraLayoutSpace[1] = size / 2
    }
}

internal class CenteringGridLayoutManager(
    context: Context,
    spanCount: Int,
) : GridLayoutManager(context, spanCount) {

    /** Height of the area under the navigation bar that focused items keep clear of. */
    var topSafePx: Int = 0

    override fun requestChildRectangleOnScreen(
        parent: RecyclerView,
        child: View,
        rect: Rect,
        immediate: Boolean,
        focusedChildVisible: Boolean,
    ): Boolean = scrollToCenter(parent, child, rect, immediate, horizontal = false, alignTallItemsToTop = true, topSafePx = topSafePx)

    override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
        extraLayoutSpace[0] = height
        extraLayoutSpace[1] = height
    }
}
