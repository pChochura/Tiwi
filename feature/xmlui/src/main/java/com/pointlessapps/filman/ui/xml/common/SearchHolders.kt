package com.pointlessapps.filman.ui.xml.common

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.ui.xml.R
import com.pointlessapps.filman.ui.xml.databinding.ItemSearchBarBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemSearchHistoryBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemTileSkeletonRowBinding
import com.pointlessapps.filman.ui.xml.views.AspectRatioImageView
import com.pointlessapps.filman.ui.xml.views.TiwiButtonView

/** Focus restoration ids of the search screen (the same ids the Compose screen uses). */
internal object SearchFocusKeys {
    const val FIELD = "search_bar"
    const val CLEAR = "search_clear_button"
    const val FILTER = "search_filter_button"
    fun history(query: String) = "search_history_$query"
}

/** Search field, clear button (while there is text or an active filter) and filter button. */
internal class SearchBarHolder(
    private val b: ItemSearchBarBinding,
    private val callbacks: SearchCallbacks,
    config: ScreenConfig,
) : RecyclerView.ViewHolder(b.root), FocusSection {
    private var boundVersion = -1
    private var hasActiveFilters = false

    init {
        b.root.setPadding(0, config.topPaddingPx + b.root.dp(32), 0, b.root.dp(8))
        b.clearButton.bind(text = null, iconRes = UiR.drawable.ic_delete, newColors = subtle(R.color.tiwi_on_surface), circle = false, iconOnly = true)
        b.clearButton.focusedScale = 1f
        b.clearButton.setOnClickListener {
            setText("")
            callbacks.onClear()
            b.field.requestFocus()
        }
        b.filterButton.setOnClickListener { callbacks.onOpenFilters() }
        b.filterButton.focusedScale = 1f
        b.field.onSubmit = { callbacks.onSubmit(it) }
        b.field.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    updateClearButton()
                    callbacks.onTextChanged(s?.toString().orEmpty())
                }
            },
        )
    }

    fun bind(item: ScreenItem.SearchBar) {
        if (item.textVersion != boundVersion) {
            boundVersion = item.textVersion
            if (b.field.text.toString() != item.text) setText(item.text)
        }
        hasActiveFilters = item.hasActiveFilters
        b.filterButton.bind(
            text = null,
            iconRes = UiR.drawable.ic_filter,
            newColors = subtle(if (hasActiveFilters) R.color.tiwi_primary else R.color.tiwi_on_surface),
            circle = false,
            iconOnly = true,
        )
        updateClearButton()
    }

    private fun setText(value: String) {
        b.field.setText(value)
        b.field.setSelection(value.length)
    }

    private fun updateClearButton() {
        val show = b.field.text.isNotEmpty() || hasActiveFilters
        if (!show && b.clearButton.isFocused) b.field.requestFocus()
        b.clearButton.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun subtle(contentColor: Int): TiwiButtonView.Colors {
        val context = b.root.context
        val surface = ContextCompat.getColor(context, R.color.tiwi_surface)
        val content = ContextCompat.getColor(context, contentColor)
        return TiwiButtonView.Colors(surface, surface, content, content)
    }

    private fun views(): List<View> = listOfNotNull(
        b.field,
        b.clearButton.takeIf { it.visibility == View.VISIBLE },
        b.filterButton,
    )

    override val lineCount = 1
    override fun itemCount(line: Int) = views().size
    override fun locate(focused: View) = views().indexOf(focused).takeIf { it >= 0 }?.let { 0 to it }
    override fun focus(line: Int, index: Int) = views().getOrNull(index)?.requestFocus() == true

    fun focusKey(key: String): Boolean = when (key) {
        SearchFocusKeys.FIELD -> b.field.requestFocus()
        SearchFocusKeys.CLEAR -> b.clearButton.visibility == View.VISIBLE && b.clearButton.requestFocus()
        SearchFocusKeys.FILTER -> b.filterButton.requestFocus()
        else -> false
    }

    fun hideKeyboard() = b.field.hideKeyboard()
}

private sealed interface Chip {
    val id: String

    data class Query(val query: String) : Chip {
        override val id get() = SearchFocusKeys.history(query)
    }

    data class ClearAll(val label: String) : Chip {
        override val id get() = "clear_all_history"
    }
}

/** "Recently searched" chips; a horizontal row like the card rows (centered focus, wrapping). */
internal class SearchHistoryHolder(
    private val b: ItemSearchHistoryBinding,
    callbacks: SearchCallbacks,
    private val rowStates: RowStates,
) : RecyclerView.ViewHolder(b.root), FocusSection, RowStateHolder {
    private val adapter = ChipAdapter(callbacks)
    private val row = RowFocus(b.chips)
    override var stateKey: String? = null

    init {
        b.chips.layoutManager = CenteringLinearLayoutManager(b.root.context, RecyclerView.HORIZONTAL)
        b.chips.adapter = adapter
        b.chips.itemAnimator = null
        b.chips.isNestedScrollingEnabled = false
        b.chips.addItemDecoration(SpacingDecoration(b.root.dp(16)))
    }

    fun bind(item: ScreenItem.SearchHistory) {
        b.title.text = item.title
        adapter.submitList(item.queries.map { Chip.Query(it) } + Chip.ClearAll(item.clearAll))
        rowStates.bindRow(this, item.key, b.chips)
    }

    override val lineCount = 1
    override val wrapsHorizontally = true
    override fun itemCount(line: Int) = row.itemCount()
    override fun locate(focused: View) = row.indexOf(focused)?.let { 0 to it }
    override fun focus(line: Int, index: Int) = row.focus(index)
    override fun entryIndex(line: Int) = rowStates.focusedIndex(this)
    override fun onLeave(line: Int, index: Int) = rowStates.rememberFocusedIndex(this, index)
    override fun saveState() = b.chips.layoutManager?.onSaveInstanceState()

    fun focusQuery(key: String): Boolean {
        val index = adapter.currentList.indexOfFirst { it.id == key }
        return index >= 0 && row.focus(index)
    }

    private class ChipAdapter(
        private val callbacks: SearchCallbacks,
    ) : ListAdapter<Chip, ChipAdapter.Holder>(
        object : DiffUtil.ItemCallback<Chip>() {
            override fun areItemsTheSame(oldItem: Chip, newItem: Chip) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: Chip, newItem: Chip) = oldItem == newItem
        },
    ) {
        class Holder(val button: TiwiButtonView) : RecyclerView.ViewHolder(button)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
            TiwiButtonView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.WRAP_CONTENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT,
                )
            },
        )

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val context = holder.button.context
            fun color(id: Int) = ContextCompat.getColor(context, id)
            when (val chip = getItem(position)) {
                is Chip.Query -> {
                    holder.button.bind(
                        text = chip.query,
                        iconRes = null,
                        newColors = TiwiButtonView.Colors(
                            container = color(R.color.tiwi_surface_variant),
                            focusedContainer = color(R.color.tiwi_inverse_surface),
                            content = color(R.color.tiwi_on_surface_variant),
                            focusedContent = color(R.color.tiwi_inverse_on_surface),
                        ),
                        circle = false,
                    )
                    holder.button.setOnClickListener { callbacks.onHistoryClick(chip.query) }
                    holder.button.setOnLongClickListener {
                        it.anchorQuickActions()
                        callbacks.onHistoryLongClick(chip.query)
                        true
                    }
                }

                is Chip.ClearAll -> {
                    holder.button.bind(
                        text = chip.label,
                        iconRes = null,
                        newColors = TiwiButtonView.Colors(
                            container = color(R.color.tiwi_surface_variant),
                            focusedContainer = color(R.color.tiwi_inverse_surface),
                            content = color(R.color.tiwi_error),
                            focusedContent = color(R.color.tiwi_error),
                        ),
                        circle = false,
                    )
                    holder.button.setOnClickListener { callbacks.onClearAllHistory() }
                    holder.button.setOnLongClickListener(null)
                }
            }
        }
    }
}

/** Five grey 3:2 tiles, fading out over the rows like `CategoriesGridSectionSkeletonRow`. */
internal class TileSkeletonRowHolder(private val b: ItemTileSkeletonRowBinding) : RecyclerView.ViewHolder(b.root) {
    init {
        val gap = b.root.dp(24)
        repeat(ScreenAdapter.SPAN_COUNT) { index ->
            b.tiles.addView(
                AspectRatioImageView(b.root.context).apply {
                    aspectRatio = 1.5f
                    setBackgroundResource(R.drawable.bg_skeleton)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (index > 0) marginStart = gap
                    }
                },
            )
        }
    }

    fun bind(item: ScreenItem.TileSkeletonRow) {
        b.root.alpha = (item.rowCount - item.index) / item.rowCount.toFloat() * 0.5f
    }
}
