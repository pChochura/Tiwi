package com.pointlessapps.filman.ui.xml.common

import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.Parcelable
import android.view.KeyEvent
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * The XML counterpart of the Home / Details `LazyVerticalGrid`: a 5 column grid with 32dp content
 * padding and 24dp gaps, whose items span the whole row unless they are grid cards.
 *
 * D-pad focus is moved by [navigate], not by Android's geometric focus search:
 * - left / right move within the focused line (rows wrap around, grid lines and buttons stop at
 *   their ends, except that left of a line level with the navigation bar is the bar itself);
 * - up / down move between the lines of a section (grid lines keep the column);
 * - leaving a section focuses the next focusable section: a row on the card it was left on (or its
 *   first card), a grid on its nearest line in the column under the previous focus;
 * - up from the topmost section is left to the system, so focus moves to the navigation bar.
 * The focused item is scrolled to the vertical center ([CenteringGridLayoutManager]) and, inside a
 * row, to the horizontal center ([CenteringLinearLayoutManager]).
 */
internal class ScreenRecyclerView(
    context: Context,
    callbacks: ScreenCallbacks,
    config: ScreenConfig,
) : RecyclerView(context) {

    val screenAdapter = ScreenAdapter(callbacks, config)

    /** Details: the watch button, not the first focusable view, is the content's default focus. */
    var preferHeroFocus = false

    /** Moves focus to the navigation bar; true when it took the focus. */
    var focusNavigationBar: (() -> Boolean)? = null

    /** Where focus was in the list: the item's key and, inside a section, its line and index. */
    private data class FocusSpot(val itemKey: String, val line: Int, val index: Int)

    private var lastFocus: FocusSpot? = null

    /** The screen was left from inside this list, and focus has not been brought back yet. */
    private var returnsToLastSpot = false

    private val gridManager = CenteringGridLayoutManager(context, ScreenAdapter.SPAN_COUNT).apply {
        spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = screenAdapter.spanSizeAt(position)
        }
    }

    init {
        // Focused sections stay a little below the navigation bar, so their titles stay visible.
        gridManager.topSafePx = config.topPaddingPx + dp(24)
        layoutManager = gridManager
        adapter = screenAdapter
        itemAnimator = null
        clipChildren = false
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
        val side = dp(32)
        setPadding(side, 0, side, side)
        setItemViewCacheSize(4)
        addItemDecoration(GridDecoration(gapPx = dp(24), bottomPx = dp(32)))
    }

    fun submit(items: List<ScreenItem>, onCommitted: (() -> Unit)? = null) {
        val focusedPosition = focusedChild?.takeIf { hasFocus() }?.let(::getChildAdapterPosition) ?: NO_POSITION
        val focusedKey = screenAdapter.currentList.getOrNull(focusedPosition)?.key
        // The item above the focused one: its new position tells where the replacement is, even
        // when items above were removed too (a disliked title leaving a grid).
        val anchorKey = screenAdapter.currentList.getOrNull(focusedPosition - 1)?.key
        screenAdapter.submitList(items) {
            // The focused section is gone (a prompt card dismissed by its button): focus whatever
            // took its place, once the new list is laid out.
            if (focusedKey != null && items.none { it.key == focusedKey }) {
                post { focusReplacement(focusedPosition, anchorKey) }
            }
            onCommitted?.invoke()
        }
    }

    /**
     * Focuses the first focusable section right after [anchorKey] (or at [position] when the
     * anchor is gone too), else the nearest one before.
     */
    private fun focusReplacement(position: Int, anchorKey: String?) {
        val list = screenAdapter.currentList
        val anchor = anchorKey?.let { key -> list.indexOfFirst { it.key == key } } ?: -1
        val start = if (anchor >= 0) anchor + 1 else position
        val target = (start until list.size).firstOrNull { isFocusableItem(it) }
            ?: (minOf(start, list.size) - 1 downTo 0).firstOrNull { isFocusableItem(it) }
            ?: return
        enterSection(target)
    }

    // region Scroll memory

    /** Saves the vertical position and every row's horizontal position into [bundle]. */
    fun saveState(bundle: Bundle) {
        bundle.clear()
        for (i in 0 until childCount) {
            (getChildViewHolder(getChildAt(i)) as? RowStateHolder)?.let(screenAdapter.rowStates::save)
        }
        screenAdapter.rowStates.writeTo(bundle)
        bundle.putParcelable(KEY_SCREEN, gridManager.onSaveInstanceState())
        lastFocus?.let {
            bundle.putString(KEY_FOCUS_ITEM, it.itemKey)
            bundle.putInt(KEY_FOCUS_LINE, it.line)
            bundle.putInt(KEY_FOCUS_INDEX, it.index)
        }
    }

    /** Restores [saveState]; call before the first layout so the screen opens at the saved position. */
    @Suppress("DEPRECATION")
    fun restoreState(bundle: Bundle) {
        screenAdapter.rowStates.readFrom(bundle)
        bundle.getParcelable<Parcelable>(KEY_SCREEN)?.let(gridManager::onRestoreInstanceState)
        lastFocus = bundle.getString(KEY_FOCUS_ITEM)?.let {
            FocusSpot(it, bundle.getInt(KEY_FOCUS_LINE), bundle.getInt(KEY_FOCUS_INDEX))
        }
        returnsToLastSpot = lastFocus != null
    }

    /**
     * Focuses what had focus when the screen was left, once after [restoreState]. False when there
     * is nothing to return to (a screen opened anew, or one that was never left).
     */
    fun returnToLastSpot(): Boolean {
        if (!returnsToLastSpot) return false
        returnsToLastSpot = false
        return hasFocus() || requestFocus()
    }

    override fun requestChildFocus(child: View?, focused: View?) {
        super.requestChildFocus(child, focused)
        if (child == null || focused == null) return
        val position = getChildAdapterPosition(child)
        val item = screenAdapter.currentList.getOrNull(position) ?: return
        lastFocus = if (isGridCell(position)) {
            FocusSpot(item.key, 0, 0)
        } else {
            val (line, index) = (getChildViewHolder(child) as? FocusSection)?.locate(focused) ?: return
            FocusSpot(item.key, line, index)
        }
    }

    /** Focuses the item that had focus last, when it is laid out (no scrolling needed). */
    private fun focusLastSpot(): Boolean {
        val spot = lastFocus ?: return false
        val position = screenAdapter.currentList.indexOfFirst { it.key == spot.itemKey }
        if (position < 0) return false
        val holder = findViewHolderForAdapterPosition(position) ?: return false
        return if (isGridCell(position)) {
            holder.itemView.requestFocus()
        } else {
            (holder as? FocusSection)?.focus(spot.line, spot.index) == true
        }
    }

    // endregion

    fun isAtTop(): Boolean {
        if (gridManager.findFirstVisibleItemPosition() != 0) return false
        return (findViewHolderForAdapterPosition(0)?.itemView?.top ?: 0) > -50
    }

    fun scrollToTop() {
        // Focus sits in the first item (the hero carousel): it is already aligned for its focus, so
        // scrolling to the very top would only nudge the page.
        val firstKey = screenAdapter.currentList.firstOrNull()?.key
        if (firstKey != null && lastFocus?.itemKey == firstKey && gridManager.findFirstVisibleItemPosition() == 0) return
        if (gridManager.findFirstVisibleItemPosition() > 0) scrollToPosition(1)
        smoothScrollToPosition(0)
    }

    /**
     * Back on the details page: returns to the top with focus on the hero's watch button.
     *
     * Focus moves to the hero before the list animates. Otherwise the item that still holds focus
     * pulls the list back towards itself, or gets recycled mid-scroll and focus lands on whatever
     * card is nearby.
     */
    fun scrollToHero() {
        stopScroll()
        val heroAttached = findViewHolderForAdapterPosition(0) != null
        if (!heroAttached) scrollToPosition(0)
        post {
            focusHero()
            if (findViewHolderForAdapterPosition(0)?.itemView?.top != 0) smoothScrollToPosition(0)
        }
    }

    /** Moves focus into the content; the equivalent of `contentFocusRequester.requestFocus()`. */
    fun focusFirst(): Boolean = requestFocus()

    /** Focuses the first item of the first focusable section, even when focus is already inside. */
    fun focusFirstItem(): Boolean {
        val first = screenAdapter.currentList.indices.firstOrNull { isFocusableItem(it) } ?: return false
        return enterSection(first)
    }

    fun focusHero(): Boolean {
        val holder = findViewHolderForAdapterPosition(0) as? HeroHolder ?: return false
        return holder.focusMainButton()
    }

    /** The details hero when it is laid out. */
    fun heroHolder(): HeroHolder? = findViewHolderForAdapterPosition(0) as? HeroHolder

    /** Whether focus is inside the details hero. */
    fun isHeroFocused(): Boolean = heroHolder()?.itemView?.hasFocus() == true

    /**
     * Called first with every key press while focus is in the list. Returning true consumes the
     * press (and its release).
     */
    var onKeyDown: ((KeyEvent) -> Boolean)? = null
    private var swallowedKeyCode: Int? = null

    override fun requestFocus(direction: Int, previouslyFocusedRect: Rect?): Boolean {
        if (!hasFocus() && lastFocus != null) {
            // Coming back (from another screen, a menu or the navigation bar): the item that had
            // focus, where the restored scroll position already shows it, so nothing jumps.
            if (focusLastSpot()) return true
            if (childCount == 0 && screenAdapter.itemCount > 0) {
                // Just recreated and not laid out yet: retry once the restored position is laid out.
                post { if (!hasFocus()) requestFocus() }
                return true
            }
        }
        if (preferHeroFocus && focusHero()) return true
        if (!hasFocus()) {
            // Entering the list (on load or from the navigation bar): the first item of the first
            // focusable section, or the first one on screen when the top is scrolled away.
            val first = screenAdapter.currentList.indices.firstOrNull { isFocusableItem(it) }
            val target = if (first != null && findViewHolderForAdapterPosition(first) == null) {
                firstFocusableOnScreen() ?: first
            } else {
                first
            }
            if (target != null && enterSection(target)) return true
        }
        return super.requestFocus(direction, previouslyFocusedRect)
    }

    private fun firstFocusableOnScreen(): Int? {
        val from = gridManager.findFirstVisibleItemPosition()
        val to = gridManager.findLastVisibleItemPosition()
        if (from == NO_POSITION || to == NO_POSITION) return null
        return (from..to).firstOrNull { position ->
            isFocusableItem(position) && (findViewHolderForAdapterPosition(position)?.itemView?.top ?: -1) >= 0
        } ?: (from..to).firstOrNull { isFocusableItem(it) }
    }

    fun focusFirstGridCard(): Boolean {
        val position = screenAdapter.currentList.indexOfFirst { it is ScreenItem.GridCard }
        if (position < 0) return false
        withHolder(position) { it.itemView.requestFocus() }
        return true
    }

    fun restoreFocus(focusKey: String): Boolean {
        val position = screenAdapter.positionOfFocusKey(focusKey)
        if (position < 0) return false
        withHolder(position) { holder -> focusInHolder(holder, focusKey) }
        return true
    }

    private fun focusInHolder(holder: ViewHolder, focusKey: String): Boolean = when (holder) {
        is RowHolder -> holder.focusCard(focusKey)
        is ActorsHolder -> holder.focusCard(focusKey)
        is FeaturedHolder -> holder.focusCard(focusKey)
        is HeaderActionsHolder -> holder.focusAction(focusKey)
        is SearchBarHolder -> holder.focusKey(focusKey)
        is SearchHistoryHolder -> holder.focusQuery(focusKey)
        else -> holder.itemView.requestFocus()
    }

    /**
     * Runs [action] on the holder at [position]. A laid out holder is used directly (no jump; the
     * layout manager scrolls the focused item to the center smoothly); otherwise the list first
     * scrolls to the item.
     */
    private fun withHolder(position: Int, action: (ViewHolder) -> Boolean): Boolean {
        findViewHolderForAdapterPosition(position)?.let { return action(it) }
        scrollToPosition(position)
        post { findViewHolderForAdapterPosition(position)?.let(action) }
        return true
    }

    // region D-pad navigation

    override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
        event ?: return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP && swallowedKeyCode == event.keyCode) {
            swallowedKeyCode = null
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && onKeyDown?.invoke(event) == true) {
            swallowedKeyCode = event.keyCode
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            val direction = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
                KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
                else -> null
            }
            if (direction != null && !movesCursor(direction) && navigate(direction)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Left / right inside a text field move its cursor until it reaches the end of the text. */
    private fun movesCursor(direction: Int): Boolean {
        val field = findFocus() as? android.widget.EditText ?: return false
        return when (direction) {
            View.FOCUS_LEFT -> field.selectionStart > 0
            View.FOCUS_RIGHT -> field.selectionEnd < field.length()
            else -> false
        }
    }

    /** Hides the keyboard of a focused search field (when results take focus). */
    fun hideKeyboard() {
        for (i in 0 until childCount) (getChildViewHolder(getChildAt(i)) as? SearchBarHolder)?.hideKeyboard()
    }

    /** Returns true when the key was handled; false lets focus leave the list (up at the top). */
    private fun navigate(direction: Int): Boolean {
        val focused = findFocus() ?: return false
        val itemView = findContainingItemView(focused) ?: return false
        val position = getChildAdapterPosition(itemView)
        if (position == NO_POSITION) return true
        if (isGridCell(position)) return navigateGrid(position, direction)

        val section = getChildViewHolder(itemView) as? FocusSection ?: return direction != View.FOCUS_UP
        val (line, index) = section.locate(focused) ?: return direction != View.FOCUS_UP
        return when (direction) {
            View.FOCUS_LEFT, View.FOCUS_RIGHT -> {
                val count = section.itemCount(line)
                var target = index + if (direction == View.FOCUS_RIGHT) 1 else -1
                if (target < 0 && section.isBesideNavigationBar(line) && focusNavigationBar?.invoke() == true) {
                    section.onLeave(line, index)
                    return true
                }
                if (target !in 0 until count) {
                    if (!section.wrapsHorizontally || count < 2) return true
                    target = (target + count) % count
                }
                section.focus(line, target)
                true
            }

            View.FOCUS_UP ->
                if (line > 0) {
                    section.focus(line - 1, 0)
                    true
                } else {
                    section.onLeave(line, index)
                    moveToSection(position, step = -1)
                }

            else ->
                if (line < section.lineCount - 1) {
                    section.focus(line + 1, 0)
                    true
                } else {
                    section.onLeave(line, index)
                    moveToSection(position, step = 1)
                }
        }
    }

    /** Grid cells move in 2D inside their grid; the first/last line leaves the grid. */
    private fun navigateGrid(position: Int, direction: Int): Boolean {
        val (start, end) = gridRun(position)
        val index = position - start
        val column = index % ScreenAdapter.SPAN_COUNT
        val lineStart = index - column
        val lastIndex = end - start
        return when (direction) {
            View.FOCUS_LEFT -> {
                if (column > 0) focusCell(position - 1)
                true
            }

            View.FOCUS_RIGHT -> {
                if (column < ScreenAdapter.SPAN_COUNT - 1 && position < end) focusCell(position + 1)
                true
            }

            View.FOCUS_DOWN ->
                if (lineStart + ScreenAdapter.SPAN_COUNT <= lastIndex) {
                    // Same column on the next line, or the last cell when that line is shorter.
                    focusCell(start + minOf(index + ScreenAdapter.SPAN_COUNT, lastIndex))
                    true
                } else {
                    moveToSection(end, step = 1)
                }

            else ->
                if (lineStart > 0) {
                    focusCell(position - ScreenAdapter.SPAN_COUNT)
                    true
                } else {
                    moveToSection(start, step = -1)
                }
        }
    }

    /** Focuses the nearest focusable section after/before [from]. */
    private fun moveToSection(from: Int, step: Int): Boolean {
        val items = screenAdapter.currentList
        val column = focusedColumn()
        var position = from + step
        while (position in items.indices) {
            if (isFocusableItem(position)) {
                val entry = if (isGridCell(position)) gridEntry(gridRun(position), step, column) else position
                if (enterSection(entry)) return true
                if (isGridCell(position)) position = if (step > 0) gridRun(position).second else gridRun(position).first
            }
            position += step
        }
        // Nothing below: stay. Nothing above: let the navigation bar take focus.
        return step > 0
    }

    private fun enterSection(position: Int): Boolean {
        if (isGridCell(position)) return focusCell(position)
        val holder = findViewHolderForAdapterPosition(position)
        if (holder == null) {
            withHolder(position) { (it as? FocusSection)?.let(::focusEntry) ?: false }
            return true
        }
        return (holder as? FocusSection)?.let(::focusEntry) ?: false
    }

    /** Enters [section] on the item it was left on (first item when never visited or gone). */
    private fun focusEntry(section: FocusSection): Boolean {
        if (section.lineCount == 0) return false
        val line = section.entryLine.coerceIn(0, section.lineCount - 1)
        val index = section.entryIndex(line)
        return section.focus(line, index) || index != 0 && section.focus(line, 0)
    }

    /**
     * A grid is entered on its nearest line (the first one from above, the last one from below), in
     * the column under the item focus comes from, so focus flows through the grid in 2D. Shorter
     * lines fall back to their last cell.
     */
    private fun gridEntry(run: Pair<Int, Int>, step: Int, column: Int): Int {
        val (start, end) = run
        val columns = ScreenAdapter.SPAN_COUNT
        val lineStart = if (step > 0) start else start + (end - start) / columns * columns
        val lineEnd = minOf(lineStart + columns - 1, end)
        return minOf(lineStart + column, lineEnd)
    }

    /** Grid column under the center of the focused view. */
    private fun focusedColumn(): Int {
        val focused = findFocus() ?: return 0
        val rect = Rect()
        focused.getDrawingRect(rect)
        offsetDescendantRectToMyCoords(focused, rect)
        val contentWidth = width - paddingLeft - paddingRight
        if (contentWidth <= 0) return 0
        val column = (rect.centerX() - paddingLeft) * ScreenAdapter.SPAN_COUNT / contentWidth
        return column.coerceIn(0, ScreenAdapter.SPAN_COUNT - 1)
    }

    private fun focusCell(position: Int): Boolean = withHolder(position) { it.itemView.requestFocus() }

    private fun isGridCell(position: Int): Boolean = when (screenAdapter.currentList.getOrNull(position)) {
        is ScreenItem.GridCard, is ScreenItem.ThemeCard, is ScreenItem.ShowMore -> true
        else -> false
    }

    private fun isFocusableItem(position: Int): Boolean = screenAdapter.currentList.getOrNull(position).isFocusable()

    /** First and last position of the run of grid cells that contains [position]. */
    private fun gridRun(position: Int): Pair<Int, Int> {
        var start = position
        while (isGridCell(start - 1)) start--
        var end = position
        while (isGridCell(end + 1)) end++
        return start to end
    }

    // endregion

    private class GridDecoration(
        private val gapPx: Int,
        private val bottomPx: Int,
    ) : ItemDecoration() {
        override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: State) {
            val lp = view.layoutParams as? GridLayoutManager.LayoutParams ?: return
            if (lp.spanSize != 1) return
            val columns = ScreenAdapter.SPAN_COUNT
            outRect.left = lp.spanIndex * gapPx / columns
            outRect.right = gapPx - (lp.spanIndex + 1) * gapPx / columns
            outRect.bottom = bottomPx
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val KEY_SCREEN = "screen"
        const val KEY_FOCUS_ITEM = "last_focus_item"
        const val KEY_FOCUS_LINE = "last_focus_line"
        const val KEY_FOCUS_INDEX = "last_focus_index"
    }
}
