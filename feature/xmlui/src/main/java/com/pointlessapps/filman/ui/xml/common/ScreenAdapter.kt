package com.pointlessapps.filman.ui.xml.common

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.graphics.Typeface
import android.os.Bundle
import android.os.Parcelable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.pointlessapps.filman.core.ui.R as UiR
import com.pointlessapps.filman.ui.xml.R
import com.pointlessapps.filman.ui.xml.databinding.ItemActorInfoBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemActorsRowBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemCardBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemCollectionBannerBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemEmptyBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemHeaderActionsBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemLoadingFooterBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemErrorBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemFeaturedBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemHeaderBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemLoaderBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemPosterHeroBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemPromptCardBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemShowMoreBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemSpacerBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemStaleBannerBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemSearchBarBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemSearchHistoryBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemThemeCardBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemTileSkeletonRowBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemWatchSummaryBinding
import com.pointlessapps.filman.ui.xml.views.TiwiButtonView

/**
 * One adapter for a whole screen, the XML counterpart of the `LazyVerticalGrid` content: every
 * [ScreenItem] type is its own view type, and row sections nest a horizontal RecyclerView that
 * shares one [RecyclerView.RecycledViewPool] across rows.
 */
internal class ScreenAdapter(
    private val callbacks: ScreenCallbacks,
    private val config: ScreenConfig,
) : ListAdapter<ScreenItem, RecyclerView.ViewHolder>(ScreenDiff) {

    private val cardPool = RecyclerView.RecycledViewPool().apply { setMaxRecycledViews(0, 30) }

    /** Horizontal scroll positions of the rows, by item key. */
    val rowStates = RowStates()
    private var lastRequestedRowCount = -1
    private var featuredIndex = 0

    init {
        setHasStableIds(false)
    }

    override fun getItemViewType(position: Int): Int = when (val item = getItem(position)) {
        is ScreenItem.Header -> if (item.actions.isEmpty()) TYPE_HEADER else TYPE_HEADER_ACTIONS
        is ScreenItem.LoadingFooter -> TYPE_LOADING_FOOTER
        is ScreenItem.Empty -> TYPE_EMPTY
        is ScreenItem.WatchSummary -> TYPE_WATCH_SUMMARY
        is ScreenItem.ActorInfo -> TYPE_ACTOR_INFO
        is ScreenItem.SearchBar -> TYPE_SEARCH_BAR
        is ScreenItem.SearchHistory -> TYPE_SEARCH_HISTORY
        is ScreenItem.TileSkeletonRow -> TYPE_TILE_SKELETON
        is ScreenItem.Row -> TYPE_ROW
        is ScreenItem.GridCard -> TYPE_GRID_CARD
        is ScreenItem.ThemeCard -> TYPE_THEME_CARD
        is ScreenItem.ShowMore -> TYPE_SHOW_MORE
        is ScreenItem.Featured -> TYPE_FEATURED
        is ScreenItem.ActorsRow -> TYPE_ACTORS
        is ScreenItem.Hero -> TYPE_HERO
        ScreenItem.StaleBanner -> TYPE_STALE
        ScreenItem.Error -> TYPE_ERROR
        is ScreenItem.Loader -> TYPE_LOADER
        is ScreenItem.TopSpacer -> TYPE_SPACER
        is ScreenItem.Prompt -> TYPE_PROMPT
        is ScreenItem.Spotlight -> TYPE_SPOTLIGHT
        is ScreenItem.StyledRow -> TYPE_STYLED_ROW
        is ScreenItem.CollectionBanner -> TYPE_COLLECTION
        is ScreenItem.ChipRow -> TYPE_CHIP_ROW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        traced(TRACE_INFLATE) {
            val inflater = LayoutInflater.from(parent.context)
            when (viewType) {
                TYPE_HEADER -> SimpleHolder(ItemHeaderBinding.inflate(inflater, parent, false).root)
                TYPE_HEADER_ACTIONS -> HeaderActionsHolder(ItemHeaderActionsBinding.inflate(inflater, parent, false), callbacks)
                TYPE_LOADING_FOOTER -> SimpleHolder(ItemLoadingFooterBinding.inflate(inflater, parent, false).root)
                TYPE_EMPTY -> EmptyHolder(ItemEmptyBinding.inflate(inflater, parent, false), callbacks)
                TYPE_WATCH_SUMMARY -> WatchSummaryHolder(ItemWatchSummaryBinding.inflate(inflater, parent, false), callbacks)
                TYPE_ACTOR_INFO -> ActorInfoHolder(ItemActorInfoBinding.inflate(inflater, parent, false), callbacks)
                TYPE_SEARCH_BAR -> SearchBarHolder(ItemSearchBarBinding.inflate(inflater, parent, false), callbacks.search, config)
                TYPE_SEARCH_HISTORY -> SearchHistoryHolder(ItemSearchHistoryBinding.inflate(inflater, parent, false), callbacks.search, rowStates)
                TYPE_TILE_SKELETON -> TileSkeletonRowHolder(ItemTileSkeletonRowBinding.inflate(inflater, parent, false))
                TYPE_ROW -> RowHolder(
                    inflater.inflate(R.layout.item_row, parent, false) as RecyclerView,
                    callbacks,
                    cardPool,
                    rowStates,
                )
                TYPE_GRID_CARD -> GridCardHolder(ItemCardBinding.inflate(inflater, parent, false))
                TYPE_THEME_CARD -> ThemeHolder(ItemThemeCardBinding.inflate(inflater, parent, false))
                TYPE_SHOW_MORE -> ShowMoreHolder(ItemShowMoreBinding.inflate(inflater, parent, false))
                TYPE_FEATURED -> FeaturedHolder(
                    ItemFeaturedBinding.inflate(inflater, parent, false),
                    callbacks,
                    config,
                    { featuredIndex },
                    { featuredIndex = it },
                    rowStates,
                )
                TYPE_ACTORS -> ActorsHolder(ItemActorsRowBinding.inflate(inflater, parent, false), callbacks, rowStates)
                TYPE_HERO -> HeroHolder(ItemPosterHeroBinding.inflate(inflater, parent, false), callbacks, config)
                TYPE_STALE -> StaleHolder(ItemStaleBannerBinding.inflate(inflater, parent, false))
                TYPE_ERROR -> ErrorHolder(ItemErrorBinding.inflate(inflater, parent, false), callbacks, config)
                TYPE_LOADER -> LoaderHolder(ItemLoaderBinding.inflate(inflater, parent, false))
                TYPE_PROMPT -> PromptHolder(ItemPromptCardBinding.inflate(inflater, parent, false), callbacks)
                TYPE_SPOTLIGHT -> SpotlightHolder(inflater.inflate(R.layout.item_row, parent, false) as RecyclerView, callbacks, rowStates)
                TYPE_STYLED_ROW -> StyledRowHolder(inflater.inflate(R.layout.item_row, parent, false) as RecyclerView, callbacks, rowStates)
                TYPE_CHIP_ROW -> ChipRowHolder(inflater.inflate(R.layout.item_row, parent, false) as RecyclerView, callbacks, rowStates)
                TYPE_COLLECTION -> CollectionBannerHolder(ItemCollectionBannerBinding.inflate(inflater, parent, false), callbacks)
                else -> SimpleHolder(ItemSpacerBinding.inflate(inflater, parent, false).root)
            }
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int): Unit = traced(TRACE_BIND) {
        when (val item = getItem(position)) {
            is ScreenItem.Header -> {
                if (holder is HeaderActionsHolder) holder.bind(item) else (holder.itemView as TextView).text = item.title
            }

            is ScreenItem.LoadingFooter -> Unit
            is ScreenItem.Empty -> (holder as EmptyHolder).bind(item)
            is ScreenItem.WatchSummary -> (holder as WatchSummaryHolder).bind(item)
            is ScreenItem.ActorInfo -> (holder as ActorInfoHolder).bind(item)
            is ScreenItem.SearchBar -> (holder as SearchBarHolder).bind(item)
            is ScreenItem.SearchHistory -> (holder as SearchHistoryHolder).bind(item)
            is ScreenItem.TileSkeletonRow -> (holder as TileSkeletonRowHolder).bind(item)
            is ScreenItem.Row -> (holder as RowHolder).bind(item)
            is ScreenItem.GridCard -> {
                (holder as GridCardHolder).bind(item.card, callbacks)
                // The last card of an auto-paging section asks for the next page when it shows up.
                item.loadsNextPageOf?.let { holder.itemView.post { callbacks.onLoadNextPage(it) } }
            }
            is ScreenItem.ThemeCard -> (holder as ThemeHolder).bind(item, callbacks)
            is ScreenItem.ShowMore -> (holder as ShowMoreHolder).bind(item, callbacks)
            is ScreenItem.Featured -> (holder as FeaturedHolder).bind(item)
            is ScreenItem.ActorsRow -> (holder as ActorsHolder).bind(item)
            is ScreenItem.Hero -> (holder as HeroHolder).bind(item.hero)
            ScreenItem.StaleBanner -> (holder as StaleHolder).bind()
            ScreenItem.Error -> (holder as ErrorHolder).bind()
            is ScreenItem.Loader -> {
                (holder as LoaderHolder).bind(item)
                // The sentinel asks for the next generated row once it is bound, once per row count.
                if (item.rowCount != lastRequestedRowCount) {
                    lastRequestedRowCount = item.rowCount
                    callbacks.onNeedNextRow(item.rowCount)
                }
            }
            is ScreenItem.TopSpacer -> holder.itemView.setHeightPx(item.heightPx)
            is ScreenItem.Prompt -> (holder as PromptHolder).bind(item)
            is ScreenItem.Spotlight -> (holder as SpotlightHolder).bind(item)
            is ScreenItem.StyledRow -> (holder as StyledRowHolder).bind(item)
            is ScreenItem.CollectionBanner -> (holder as CollectionBannerHolder).bind(item)
            is ScreenItem.ChipRow -> (holder as ChipRowHolder).bind(item)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is FeaturedHolder) holder.stop()
        if (holder is RowStateHolder) rowStates.save(holder)
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        if (holder is FeaturedHolder) holder.start()
        if (holder is SpotlightHolder) holder.start()
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        if (holder is FeaturedHolder) holder.stop()
        if (holder is SpotlightHolder) holder.stop()
    }

    /** Spans of the 5 column grid (Compose `GridCells.Fixed(5)`). */
    fun spanSizeAt(position: Int): Int = when (getItem(position)) {
        is ScreenItem.GridCard, is ScreenItem.ThemeCard, is ScreenItem.ShowMore -> 1
        else -> SPAN_COUNT
    }

    /** Position of the top-level item holding [focusKey], or -1. */
    fun positionOfFocusKey(focusKey: String): Int = currentList.indexOfFirst { it.containsFocusKey(focusKey) }

    object ScreenDiff : DiffUtil.ItemCallback<ScreenItem>() {
        override fun areItemsTheSame(oldItem: ScreenItem, newItem: ScreenItem) = oldItem.key == newItem.key
        override fun areContentsTheSame(oldItem: ScreenItem, newItem: ScreenItem) = oldItem == newItem
    }

    companion object {
        const val SPAN_COUNT = 5
        private const val TYPE_HEADER = 1
        private const val TYPE_ROW = 2
        private const val TYPE_GRID_CARD = 3
        private const val TYPE_THEME_CARD = 4
        private const val TYPE_SHOW_MORE = 5
        private const val TYPE_FEATURED = 6
        private const val TYPE_ACTORS = 7
        private const val TYPE_HERO = 8
        private const val TYPE_STALE = 9
        private const val TYPE_ERROR = 10
        private const val TYPE_LOADER = 11
        private const val TYPE_SPACER = 12
        private const val TYPE_HEADER_ACTIONS = 13
        private const val TYPE_LOADING_FOOTER = 14
        private const val TYPE_EMPTY = 15
        private const val TYPE_WATCH_SUMMARY = 16
        private const val TYPE_ACTOR_INFO = 17
        private const val TYPE_SEARCH_BAR = 18
        private const val TYPE_SEARCH_HISTORY = 19
        private const val TYPE_TILE_SKELETON = 20
        private const val TYPE_PROMPT = 21
        private const val TYPE_SPOTLIGHT = 22
        private const val TYPE_STYLED_ROW = 23
        private const val TYPE_COLLECTION = 24
        private const val TYPE_CHIP_ROW = 26
    }
}

internal fun ScreenItem.containsFocusKey(focusKey: String): Boolean = when (this) {
    is ScreenItem.Row -> cards.any { it.focusKey == focusKey }
    is ScreenItem.ActorsRow -> cards.any { it.focusKey == focusKey }
    is ScreenItem.GridCard -> card.focusKey == focusKey
    is ScreenItem.ThemeCard -> card.focusKey == focusKey
    is ScreenItem.Featured -> posters.any { it.card.focusKey == focusKey }
    is ScreenItem.Spotlight -> slides.any { it.card.focusKey == focusKey }
    is ScreenItem.StyledRow -> cards.any { it.focusKey == focusKey }
    is ScreenItem.CollectionBanner -> card.focusKey == focusKey
    is ScreenItem.ChipRow -> chips.any { it.focusKey == focusKey }
    is ScreenItem.Header -> actions.any { it.id == focusKey }
    is ScreenItem.SearchBar -> focusKey == SearchFocusKeys.FIELD || focusKey == SearchFocusKeys.CLEAR || focusKey == SearchFocusKeys.FILTER
    is ScreenItem.SearchHistory -> queries.any { SearchFocusKeys.history(it) == focusKey }
    else -> false
}

/** Whether D-pad focus can land in [this] item. */
internal fun ScreenItem?.isFocusable(): Boolean = when (this) {
    null, is ScreenItem.Loader, is ScreenItem.TopSpacer, is ScreenItem.LoadingFooter, is ScreenItem.TileSkeletonRow -> false
    is ScreenItem.Header -> actions.isNotEmpty()
    is ScreenItem.Empty -> actionText != null
    else -> true
}

private class SimpleHolder(view: View) : RecyclerView.ViewHolder(view)

internal class RowHolder(
    private val rv: RecyclerView,
    private val callbacks: ScreenCallbacks,
    pool: RecyclerView.RecycledViewPool,
    private val rowStates: RowStates,
) : RecyclerView.ViewHolder(rv), FocusSection, RowStateHolder {
    private var kind: RowKind? = null
    private var adapter: CardRowAdapter? = null
    private val row = RowFocus(rv)
    override var stateKey: String? = null

    init {
        rv.layoutManager = CenteringLinearLayoutManager(rv.context, RecyclerView.HORIZONTAL)
        rv.setRecycledViewPool(pool)
        rv.setHasFixedSize(false)
        rv.isNestedScrollingEnabled = false
        rv.addItemDecoration(SpacingDecoration(rv.dp(32)))
    }

    fun bind(item: ScreenItem.Row) {
        if (kind != item.kind) {
            kind = item.kind
            adapter = CardRowAdapter(item.kind.widthDp, callbacks)
            rv.adapter = adapter
        }
        adapter?.submitList(item.cards)
        rowStates.bindRow(this, item.key, rv)
    }

    override val lineCount = 1
    override val wrapsHorizontally = true
    override fun itemCount(line: Int) = row.itemCount()
    override fun locate(focused: View) = row.indexOf(focused)?.let { 0 to it }
    override fun focus(line: Int, index: Int) = row.focus(index)
    override fun saveState() = rv.layoutManager?.onSaveInstanceState()
    override fun entryIndex(line: Int) = rowStates.focusedIndex(this)
    override fun onLeave(line: Int, index: Int) = rowStates.rememberFocusedIndex(this, index)

    fun focusCard(focusKey: String): Boolean {
        val index = adapter?.currentList?.indexOfFirst { it.focusKey == focusKey } ?: -1
        if (index < 0) return false
        focusPosition(rv, index)
        return true
    }
}

internal class ActorsHolder(
    private val b: ItemActorsRowBinding,
    callbacks: ScreenCallbacks,
    private val rowStates: RowStates,
) : RecyclerView.ViewHolder(b.root), FocusSection, RowStateHolder {
    private val adapter = ActorRowAdapter(callbacks)
    private val row = RowFocus(b.actors)
    override var stateKey: String? = null

    init {
        b.actors.layoutManager = CenteringLinearLayoutManager(b.root.context, RecyclerView.HORIZONTAL)
        b.actors.adapter = adapter
        b.actors.isNestedScrollingEnabled = false
        b.actors.addItemDecoration(SpacingDecoration(b.root.dp(32)))
    }

    fun bind(item: ScreenItem.ActorsRow) {
        b.label.text = item.title
        adapter.submitList(item.cards)
        rowStates.bindRow(this, item.key, b.actors)
    }

    override val lineCount = 1
    override val wrapsHorizontally = true
    override fun itemCount(line: Int) = row.itemCount()
    override fun locate(focused: View) = row.indexOf(focused)?.let { 0 to it }
    override fun focus(line: Int, index: Int) = row.focus(index)
    override fun saveState() = b.actors.layoutManager?.onSaveInstanceState()
    override fun entryIndex(line: Int) = rowStates.focusedIndex(this)
    override fun onLeave(line: Int, index: Int) = rowStates.rememberFocusedIndex(this, index)

    fun focusCard(focusKey: String): Boolean {
        val index = adapter.currentList.indexOfFirst { it.focusKey == focusKey }
        if (index < 0) return false
        focusPosition(b.actors, index)
        return true
    }
}

private class GridCardHolder(private val b: ItemCardBinding) : RecyclerView.ViewHolder(b.root) {
    fun bind(card: CardUi, callbacks: ScreenCallbacks) = b.bindCard(card, callbacks)
}

private class ThemeHolder(private val b: ItemThemeCardBinding) : RecyclerView.ViewHolder(b.root) {
    fun bind(item: ScreenItem.ThemeCard, callbacks: ScreenCallbacks) {
        b.gradient.aspectRatio = 1.5f
        b.gradient.setImageDrawable(themeGradient(item.index))
        b.label.text = item.card.title
        b.card.setOnClickListener { callbacks.onCardClick(item.card) }
    }
}

private class ShowMoreHolder(private val b: ItemShowMoreBinding) : RecyclerView.ViewHolder(b.root) {
    init {
        b.placeholder.aspectRatio = 0.75f
        b.card.setOnFocusChangeListener { _, focused ->
            b.card.setBackgroundColor(
                ContextCompat.getColor(
                    b.root.context,
                    if (focused) R.color.tiwi_on_surface else R.color.tiwi_surface_variant,
                ),
            )
            b.label.setTextColor(
                ContextCompat.getColor(
                    b.root.context,
                    if (focused) R.color.tiwi_surface else R.color.tiwi_on_surface_variant,
                ),
            )
        }
        b.card.setBackgroundColor(ContextCompat.getColor(b.root.context, R.color.tiwi_surface_variant))
        b.label.setTextColor(ContextCompat.getColor(b.root.context, R.color.tiwi_on_surface_variant))
    }

    fun bind(item: ScreenItem.ShowMore, callbacks: ScreenCallbacks) {
        b.card.setOnClickListener { callbacks.onShowMore(item) }
    }
}

private class StaleHolder(private val b: ItemStaleBannerBinding) : RecyclerView.ViewHolder(b.root), FocusSection {
    private var dismissed = false

    override val lineCount get() = if (dismissed) 0 else 1
    override fun itemCount(line: Int) = 1
    override fun locate(focused: View) = if (focused === b.banner) 0 to 0 else null
    override fun focus(line: Int, index: Int) = !dismissed && b.banner.requestFocus()

    fun bind() {
        b.root.visibility = if (dismissed) View.GONE else View.VISIBLE
        b.banner.setBackgroundColor(ContextCompat.getColor(b.root.context, R.color.tiwi_error_container_80))
        b.banner.setOnFocusChangeListener { v, focused ->
            v.setBackgroundColor(
                ContextCompat.getColor(
                    v.context,
                    if (focused) R.color.tiwi_error_container else R.color.tiwi_error_container_80,
                ),
            )
        }
        b.banner.setOnClickListener {
            dismissed = true
            b.root.layoutParams = b.root.layoutParams.apply { height = 0 }
            b.root.visibility = View.GONE
        }
    }
}

private class ErrorHolder(
    private val b: ItemErrorBinding,
    private val callbacks: ScreenCallbacks,
    private val config: ScreenConfig,
) : RecyclerView.ViewHolder(b.root), FocusSection {
    override val lineCount = 1
    override fun itemCount(line: Int) = 1
    override fun locate(focused: View) = if (focused === b.retry) 0 to 0 else null
    override fun focus(line: Int, index: Int) = b.retry.requestFocus()

    fun bind() {
        b.root.layoutParams = b.root.layoutParams.apply { height = config.screenHeightPx }
        b.root.setPadding(0, config.topPaddingPx, 0, 0)
        b.retry.bind(
            text = b.root.context.getString(UiR.string.refresh),
            iconRes = null,
            newColors = TiwiButtonView.surfaceColors(b.root.context),
        )
        b.retry.setOnClickListener { callbacks.onRetry() }
        b.retry.post { b.retry.requestFocus() }
    }
}

/** Section title with icon buttons (filter, reset) as a single line of focusable items. */
internal class HeaderActionsHolder(
    private val b: ItemHeaderActionsBinding,
    private val callbacks: ScreenCallbacks,
) : RecyclerView.ViewHolder(b.root), FocusSection {
    private var actions: List<HeaderAction> = emptyList()
    private val buttons = mutableListOf<TiwiButtonView>()

    fun bind(item: ScreenItem.Header) {
        b.title.text = item.title
        actions = item.actions
        val context = b.root.context
        while (buttons.size < actions.size) {
            buttons += TiwiButtonView(context).also { button ->
                button.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = b.root.dp(16) }
                b.actions.addView(button)
            }
        }
        buttons.forEachIndexed { index, button ->
            val action = actions.getOrNull(index)
            button.visibility = if (action == null) View.GONE else View.VISIBLE
            if (action == null) return@forEachIndexed
            val content = ContextCompat.getColor(context, if (action.highlighted) R.color.tiwi_primary else R.color.tiwi_on_surface)
            val surface = ContextCompat.getColor(context, R.color.tiwi_surface)
            button.bind(
                text = null,
                iconRes = action.iconRes,
                newColors = TiwiButtonView.Colors(surface, surface, content, content),
                circle = false,
                iconOnly = true,
            )
            // Compose uses `ButtonScale.None` with a pulsing border for these buttons.
            button.focusedScale = 1f
            button.contentDescription = action.contentDescription
            button.setOnClickListener { callbacks.onHeaderAction(action) }
        }
    }

    override val lineCount get() = if (actions.isEmpty()) 0 else 1
    override fun itemCount(line: Int) = actions.size
    override fun locate(focused: View) = buttons.indexOf(focused).takeIf { it in actions.indices }?.let { 0 to it }
    override fun focus(line: Int, index: Int) = buttons.getOrNull(index)?.takeIf { index in actions.indices }?.requestFocus() == true

    fun focusAction(id: String): Boolean {
        val index = actions.indexOfFirst { it.id == id }
        return index >= 0 && focus(0, index)
    }
}

/** Empty state, focusable through its button when it has one. */
private class EmptyHolder(
    private val b: ItemEmptyBinding,
    private val callbacks: ScreenCallbacks,
) : RecyclerView.ViewHolder(b.root), FocusSection {
    private var hasAction = false

    fun bind(item: ScreenItem.Empty) {
        b.message.text = item.message
        hasAction = item.actionText != null
        b.action.visibility = if (hasAction) View.VISIBLE else View.GONE
        if (hasAction) {
            b.action.bind(
                text = item.actionText,
                iconRes = item.actionIconRes,
                newColors = TiwiButtonView.surfaceVariantColors(b.root.context),
            )
            b.action.setOnClickListener { callbacks.onEmptyAction(item) }
        }
    }

    override val lineCount get() = if (hasAction) 1 else 0
    override fun itemCount(line: Int) = 1
    override fun locate(focused: View) = if (focused === b.action) 0 to 0 else null
    override fun focus(line: Int, index: Int) = hasAction && b.action.requestFocus()
}

/** Totals of the watch history; its only focusable view is the clear-history button. */
private class WatchSummaryHolder(
    private val b: ItemWatchSummaryBinding,
    private val callbacks: ScreenCallbacks,
) : RecyclerView.ViewHolder(b.root), FocusSection {
    init {
        val context = b.root.context
        b.clearButton.bind(
            text = null,
            iconRes = UiR.drawable.ic_delete,
            newColors = TiwiButtonView.Colors(
                container = ContextCompat.getColor(context, R.color.tiwi_surface_variant),
                focusedContainer = ContextCompat.getColor(context, R.color.tiwi_error),
                content = ContextCompat.getColor(context, R.color.tiwi_on_surface),
                focusedContent = ContextCompat.getColor(context, R.color.tiwi_on_error),
            ),
            iconOnly = true,
        )
        b.clearButton.setOnClickListener { callbacks.onClearHistory() }
    }

    fun bind(item: ScreenItem.WatchSummary) {
        b.totalTime.text = item.totalTime
        b.moviesCount.text = item.moviesCount.toString()
        b.episodesCount.text = item.episodesCount.toString()
    }

    override val lineCount = 1
    override fun itemCount(line: Int) = 1
    override fun locate(focused: View) = if (focused === b.clearButton) 0 to 0 else null
    override fun focus(line: Int, index: Int) = b.clearButton.requestFocus()
}

/**
 * Actor header. Focus goes to the expandable description; without one the whole header takes focus
 * (no visible highlight), like the focusable Compose box, so moving up still reveals it.
 */
private class ActorInfoHolder(
    private val b: ItemActorInfoBinding,
    private val callbacks: ScreenCallbacks,
) : RecyclerView.ViewHolder(b.root), FocusSection {
    private val context = b.root.context
    private var hasDescription = false
    private var avatarUrl: String? = null

    init {
        b.avatar.aspectRatio = 0.75f
        b.avatar.clipToRoundRect(b.root.dp(12).toFloat())
        b.ratingStar.setImageResource(UiR.drawable.ic_star)
    }

    fun bind(item: ScreenItem.ActorInfo) {
        if (avatarUrl != item.avatarUrl || b.avatar.drawable == null) {
            avatarUrl = item.avatarUrl
            if (item.avatarUrl.isNullOrEmpty()) b.avatar.setImageResource(UiR.drawable.ic_person) else b.avatar.loadImage(item.avatarUrl, size = 200)
        }
        b.ratingBox.visibility = if (item.rating == null) View.GONE else View.VISIBLE
        item.rating?.let { b.ratingValue.text = "%.1f".format(it) }
        b.name.text = item.name
        bindFacts(item.facts)

        b.followButton.bind(
            text = context.getString(if (item.isFollowed) UiR.string.person_following else UiR.string.person_follow),
            iconRes = if (item.isFollowed) UiR.drawable.ic_check else UiR.drawable.ic_person_add,
            newColors = if (item.isFollowed) TiwiButtonView.translucentColors(context) else TiwiButtonView.primaryColors(context),
        )
        b.followButton.setOnClickListener { callbacks.onFollowToggle() }

        val description = item.description?.takeIf { it.isNotEmpty() }
        hasDescription = description != null
        b.descriptionBox.visibility = if (hasDescription) View.VISIBLE else View.GONE
        b.description.text = description
        b.description.maxLines = if (item.descriptionExpanded) Int.MAX_VALUE else 3
        b.descriptionToggle.text = context.getString(
            if (item.descriptionExpanded) UiR.string.common_show_less else UiR.string.common_read_more,
        )
        b.descriptionBox.setOnClickListener { callbacks.onDescriptionToggle(!item.descriptionExpanded) }
    }

    private fun bindFacts(facts: List<ActorFact>) {
        val row = b.facts
        row.removeAllViews()
        row.visibility = if (facts.isEmpty()) View.GONE else View.VISIBLE
        val variant = ContextCompat.getColor(context, R.color.tiwi_on_surface_variant)
        facts.forEachIndexed { index, fact ->
            if (index > 0) {
                row.addView(
                    TextView(context).apply {
                        TextViewCompat.setTextAppearance(this, R.style.TiwiText_BodySmall)
                        setTextColor(ContextCompat.getColor(context, R.color.tiwi_on_background))
                        text = "•"
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { marginEnd = b.root.dp(8) }
                    },
                )
            }
            row.addView(
                ImageView(context).apply {
                    setImageResource(fact.iconRes)
                    setColorFilter(variant)
                    layoutParams = LinearLayout.LayoutParams(b.root.dp(16), b.root.dp(16)).apply { marginEnd = b.root.dp(4) }
                },
            )
            row.addView(
                TextView(context).apply {
                    TextViewCompat.setTextAppearance(this, R.style.TiwiText_BodySmall)
                    setTextColor(variant)
                    text = fact.label
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = b.root.dp(8) }
                },
            )
        }
    }

    /** The follow button, then the description (when there is one). */
    override val lineCount get() = if (hasDescription) 2 else 1
    override fun itemCount(line: Int) = 1
    override fun locate(focused: View) = when {
        focused === b.followButton -> 0 to 0
        focused === b.descriptionBox -> 1 to 0
        else -> null
    }

    override fun focus(line: Int, index: Int) =
        if (line == 1 && hasDescription) b.descriptionBox.requestFocus() else b.followButton.requestFocus()
}

/**
 * Home prompt card. Its buttons are stacked, so each one is its own focus line; focus entering
 * the card lands on the first button.
 */
private class PromptHolder(
    private val b: ItemPromptCardBinding,
    private val callbacks: ScreenCallbacks,
) : RecyclerView.ViewHolder(b.root), FocusSection {
    private var hasSecondary = false
    private var hasTertiary = false
    private var imageUrl: String? = null
    private var backgroundUrls: List<String> = emptyList()
    private val backdrops = listOf(b.backdrop1, b.backdrop2, b.backdrop3, b.backdrop4)

    init {
        b.card.clipToRoundRect(b.root.dp(16).toFloat())
        b.poster.clipToRoundRect(b.root.dp(12).toFloat())
        b.poster.setBackgroundColor(ContextCompat.getColor(b.root.context, R.color.tiwi_on_surface_10))
        // Tiny images scaled up already look soft; on Android 12+ a real blur smooths them further
        // and blends neighbouring backdrops into one mashup.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val blur = b.root.dp(32).toFloat()
            b.backdropLayer.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        }
    }

    fun bind(item: ScreenItem.Prompt) {
        val context = b.root.context
        b.title.text = item.title
        b.innerTitle.text = item.title
        b.title.visibility = if (item.centered) View.GONE else View.VISIBLE
        b.innerTitle.visibility = if (item.centered) View.VISIBLE else View.GONE
        b.subtitle.text = item.subtitle
        b.subtitle.visibility = if (item.subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
        b.description.text = item.description
        b.description.visibility = if (item.description.isNullOrBlank()) View.GONE else View.VISIBLE
        bindLayout(item.centered)
        bindImages(item)

        b.primary.bind(
            text = item.primaryLabel,
            iconRes = item.primaryIconRes,
            newColors = TiwiButtonView.primaryColors(context),
            enabled = !item.isBusy,
        )
        b.primary.setOnClickListener { callbacks.onPromptPrimary(item) }

        hasSecondary = item.secondaryLabel != null
        b.secondary.visibility = if (hasSecondary) View.VISIBLE else View.GONE
        if (hasSecondary) {
            b.secondary.bind(
                text = item.secondaryLabel,
                iconRes = item.secondaryIconRes,
                newColors = TiwiButtonView.translucentColors(context),
            )
            b.secondary.setOnClickListener { callbacks.onPromptSecondary(item) }
        }

        hasTertiary = item.tertiaryLabel != null
        b.tertiary.visibility = if (hasTertiary) View.VISIBLE else View.GONE
        if (hasTertiary) {
            b.tertiary.bind(
                text = item.tertiaryLabel,
                iconRes = item.tertiaryIconRes,
                newColors = TiwiButtonView.translucentColors(context),
            )
            b.tertiary.setOnClickListener { callbacks.onPromptTertiary(item) }
        }

        b.dismiss.bind(
            text = null,
            iconRes = UiR.drawable.ic_close,
            newColors = TiwiButtonView.translucentColors(context),
            iconOnly = true,
        )
        val dismissLabel = context.getString(UiR.string.home_prompt_dismiss)
        b.dismiss.contentDescription = dismissLabel
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) b.dismiss.tooltipText = dismissLabel
        b.dismiss.setOnClickListener { callbacks.onPromptDismiss(item) }
    }

    /** Side by side (image and text) or everything centered in one column. */
    private fun bindLayout(centered: Boolean) {
        b.content.gravity = if (centered) Gravity.CENTER else Gravity.CENTER_VERTICAL
        b.textColumn.gravity = if (centered) Gravity.CENTER_HORIZONTAL else Gravity.START
        b.description.gravity = if (centered) Gravity.CENTER_HORIZONTAL else Gravity.START
        (b.textColumn.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (centered) ViewGroup.LayoutParams.WRAP_CONTENT else 0
            weight = if (centered) 0f else 1f
            marginStart = if (centered) 0 else b.root.resources.getDimensionPixelSize(R.dimen.spacing_xl)
            b.textColumn.layoutParams = this
        }
    }

    private fun bindImages(item: ScreenItem.Prompt) {
        val context = b.root.context
        b.poster.visibility = if (item.imageUrl.isNullOrBlank()) View.GONE else View.VISIBLE
        if (item.imageUrl != imageUrl || (item.imageUrl != null && b.poster.drawable == null)) {
            imageUrl = item.imageUrl
            if (item.imageUrl.isNullOrBlank()) b.poster.setImageDrawable(null) else b.poster.loadImage(item.imageUrl, size = 600)
        }

        val hasBackground = item.backgroundUrls.isNotEmpty()
        b.backdropLayer.visibility = if (hasBackground) View.VISIBLE else View.GONE
        b.backdropScrim.visibility = if (hasBackground) View.VISIBLE else View.GONE
        val inner = if (hasBackground) context.resources.getDimensionPixelSize(R.dimen.spacing_l) else 0
        // The Surprise me card is centered, so it gets more room above and below its text.
        val vertical = if (hasBackground && item.centered) context.resources.getDimensionPixelSize(R.dimen.spacing_xxl) else inner
        // Keeps the text clear of the close button in the top right corner.
        val end = inner + b.root.dp(DISMISS_CLEARANCE_DP)
        b.content.setPadding(inner, vertical, end, vertical)
        if (item.backgroundUrls != backgroundUrls) {
            backgroundUrls = item.backgroundUrls
            backdrops.forEachIndexed { index, view ->
                val url = item.backgroundUrls.getOrNull(index)
                view.visibility = if (url != null) View.VISIBLE else View.GONE
                if (url != null) view.loadImage(url, size = BLUR_SOURCE_PX) else view.setImageDrawable(null)
            }
        }
    }

    private fun buttons(): List<View> = listOfNotNull(b.primary, b.secondary.takeIf { hasSecondary }, b.tertiary.takeIf { hasTertiary })

    // One line: the action buttons, then the close button, so Right from the last action button
    // reaches it. Focus enters on the first action button.
    private fun line(): List<View> = buttons() + b.dismiss

    override val lineCount get() = 1
    override fun itemCount(line: Int) = if (line == 0) line().size else 0
    override fun locate(focused: View) = line().indexOf(focused).takeIf { it >= 0 }?.let { 0 to it }
    override fun focus(line: Int, index: Int) =
        line == 0 && line().getOrNull(index.coerceIn(0, line().lastIndex))?.requestFocus() == true

    private companion object {
        const val BLUR_SOURCE_PX = 48
        const val DISMISS_CLEARANCE_DP = 40
    }
}

private class LoaderHolder(private val b: ItemLoaderBinding) : RecyclerView.ViewHolder(b.root) {
    fun bind(item: ScreenItem.Loader) {
        b.spinner.visibility = if (item.isGenerating) View.VISIBLE else View.INVISIBLE
    }
}

internal class SpacingDecoration(private val gapPx: Int) : RecyclerView.ItemDecoration() {
    override fun getItemOffsets(outRect: android.graphics.Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        if (parent.getChildAdapterPosition(view) > 0) outRect.left = gapPx
    }
}

/** Featured carousel: backdrop plus info for the focused poster; advances every 10 seconds. */
internal class FeaturedHolder(
    private val b: ItemFeaturedBinding,
    private val callbacks: ScreenCallbacks,
    private val config: ScreenConfig,
    private val getIndex: () -> Int,
    private val setIndex: (Int) -> Unit,
    private val rowStates: RowStates,
) : RecyclerView.ViewHolder(b.root), FocusSection, RowStateHolder {
    private var posters: List<FeaturedPoster> = emptyList()
    private val row = RowFocus(b.posters)
    override var stateKey: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val adapter = FeaturedPosterAdapter(callbacks) { index -> show(index) }
    private val advance = object : Runnable {
        override fun run() {
            if (posters.isEmpty()) return
            val next = (getIndex() + 1) % posters.size
            if (b.root.hasFocus()) adapter.focusPoster(next) else {
                show(next)
                b.posters.smoothScrollToPosition(next)
            }
            handler.postDelayed(this, ADVANCE_MS)
        }
    }

    init {
        b.posters.layoutManager = CenteringLinearLayoutManager(b.root.context, RecyclerView.HORIZONTAL)
        b.posters.adapter = adapter
        b.posters.addItemDecoration(SpacingDecoration(b.root.dp(24)))
        b.posters.isNestedScrollingEnabled = false
    }

    fun bind(item: ScreenItem.Featured) {
        val height = (config.screenHeightPx * 0.9f).toInt()
        // The backdrop and its gradient are `fill` children of the FillFrameLayout root, so they
        // cover the whole section.
        b.root.setHeightPx(height)
        b.info.setPadding(
            b.info.paddingLeft,
            config.topPaddingPx,
            b.info.paddingRight,
            config.bottomPaddingPx + b.root.dp(160) + b.root.dp(24),
        )
        posters = item.posters
        adapter.submitList(item.posters)
        rowStates.bindRow(this, item.key, b.posters)
        show(getIndex().coerceIn(0, (posters.size - 1).coerceAtLeast(0)))
        restart()
    }

    private fun show(index: Int) {
        val poster = posters.getOrNull(index) ?: return
        val changed = getIndex() != index
        setIndex(index)
        if (changed || b.titleText.text.isNullOrEmpty() && b.logo.visibility != View.VISIBLE) {
            b.backdrop.loadImage(poster.backdropUrl, size = 800, crossfadeMs = 300)
        }
        val hasLogo = !poster.logoUrl.isNullOrBlank()
        b.logo.visibility = if (hasLogo) View.VISIBLE else View.GONE
        b.titleText.visibility = if (hasLogo) View.GONE else View.VISIBLE
        if (hasLogo) b.logo.loadImage(poster.logoUrl, size = 600) else b.titleText.text = poster.title
        b.certification.text = poster.certification
        b.certification.visibility = if (poster.certification.isNullOrBlank()) View.GONE else View.VISIBLE
        b.description.text = poster.description
        restart()
    }

    private fun restart() {
        handler.removeCallbacks(advance)
        if (posters.size > 1 && b.root.isAttachedToWindow) handler.postDelayed(advance, ADVANCE_MS)
    }

    fun start() = restart()

    override val lineCount = 1
    override val wrapsHorizontally = true
    override fun itemCount(line: Int) = row.itemCount()
    override fun locate(focused: View) = row.indexOf(focused)?.let { 0 to it }
    override fun focus(line: Int, index: Int) = row.focus(index)
    override fun saveState() = b.posters.layoutManager?.onSaveInstanceState()

    /** The poster on screen: where focus was left, or where the carousel advanced to since. */
    override fun entryIndex(line: Int) = getIndex()

    fun stop() = handler.removeCallbacks(advance)

    fun focusCard(focusKey: String): Boolean {
        val index = posters.indexOfFirst { it.card.focusKey == focusKey }
        if (index < 0) return false
        adapter.focusPoster(index)
        return true
    }

    private companion object {
        const val ADVANCE_MS = 10_000L
    }
}

internal class HeroHolder(
    private val b: ItemPosterHeroBinding,
    private val callbacks: ScreenCallbacks,
    private val config: ScreenConfig,
) : RecyclerView.ViewHolder(b.root), FocusSection {
    private val context = b.root.context
    private var lastHero: HeroUi? = null

    fun bind(hero: HeroUi) {
        val previous = lastHero
        lastHero = hero
        b.root.minimumHeight = (config.screenHeightPx * 0.9f).toInt()
        b.info.setPadding(b.info.paddingLeft, config.topPaddingPx + b.root.dp(24), b.info.paddingRight, b.root.dp(24))

        if (previous?.url != hero.url || previous.backdropUrl != hero.backdropUrl) {
            b.backdrop.loadImage(hero.backdropUrl, size = 600)
        }
        b.titleText.text = hero.title
        bindMeta(hero)
        bindCategories(hero.categories)
        bindDescription(hero)

        b.watchButton.bind(
            text = hero.watchText,
            iconRes = UiR.drawable.ic_play,
            newColors = TiwiButtonView.primaryColors(context),
            enabled = hero.watchEnabled,
        )
        b.watchButton.setOnClickListener { callbacks.onWatchClick() }
        b.trailerButton.bind(
            text = context.getString(UiR.string.common_watch_trailer),
            iconRes = UiR.drawable.ic_trailer,
            newColors = TiwiButtonView.translucentColors(context),
        )
        b.trailerButton.setOnClickListener { callbacks.onTrailerClick() }
        b.moreButton.bind(
            text = null,
            iconRes = UiR.drawable.ic_more_vert,
            newColors = TiwiButtonView.translucentColors(context),
            iconOnly = true,
        )
        b.moreButton.setOnClickListener { callbacks.onMoreOptionsClick() }
        b.nextRandomButton.visibility = if (hero.nextRandomText != null) View.VISIBLE else View.GONE
        b.nextRandomButton.bind(
            text = hero.nextRandomText,
            iconRes = UiR.drawable.ic_casino,
            newColors = TiwiButtonView.tertiaryColors(context),
        )
        // bind() resets the alpha, which would show the button over a playing trailer.
        if (chromeHidden) b.nextRandomButton.alpha = 0f
        b.nextRandomButton.setOnClickListener { callbacks.onNextRandomClick() }
        // No focus request here: a holder recreated on return would pull the list up to the hero.
        // The first focus goes to the watch button through ScreenRecyclerView.preferHeroFocus.
    }

    /** The watch button, or "next random" on a page that button opened. */
    fun focusMainButton(): Boolean =
        (lastHero?.focusNextRandom == true && b.nextRandomButton.requestFocus()) ||
            b.watchButton.requestFocus() || b.trailerButton.requestFocus()

    private var videoShown = false
    private var chromeHidden = false

    /**
     * Shows the trailer drawn behind the list through the hero: the backdrop fades out once the
     * video has frames, and while [hidden] everything but the title fades too. Only the alpha
     * changes, so the buttons stay in place and keep the focus.
     */
    fun setTrailerMode(shown: Boolean, hidden: Boolean) {
        val targetHidden = shown && hidden
        if (shown == videoShown && targetHidden == chromeHidden) return
        videoShown = shown
        chromeHidden = targetHidden
        b.backdrop.animate().alpha(if (shown) 0f else BACKDROP_ALPHA).setDuration(800).start()
        b.scrim.animate().alpha(if (shown) TRAILER_SCRIM_ALPHA else 1f).setDuration(800).start()
        val chromeAlpha = if (chromeHidden) 0f else 1f
        listOf(b.metaRow, b.categoryRow, b.descriptionBox, b.buttonsRow, b.nextRandomButton).forEach {
            it.animate().alpha(chromeAlpha).setDuration(700).start()
        }
        // The title moves down to where the buttons end, the bottom of the video. Only drawn
        // there: the layout stays, so the hidden buttons keep their place and the focus.
        val titleShift = if (chromeHidden) (b.buttonsRow.bottom - b.titleText.bottom).toFloat() else 0f
        b.titleText.animate().translationY(titleShift.coerceAtLeast(0f)).setDuration(700).start()
    }

    /** "Next random" in the top corner (when shown), the description (when shown), the buttons. */
    private fun lines(): List<List<View>> = buildList {
        if (b.nextRandomButton.visibility == View.VISIBLE) add(listOf(b.nextRandomButton))
        if (b.descriptionBox.visibility == View.VISIBLE) add(listOf(b.descriptionBox))
        add(listOf(b.watchButton, b.trailerButton, b.moreButton).filter { it.visibility == View.VISIBLE })
    }

    override val lineCount get() = lines().size
    override val entryLine get() = lines().lastIndex
    override fun itemCount(line: Int) = lines().getOrNull(line)?.size ?: 0
    override fun locate(focused: View): Pair<Int, Int>? {
        lines().forEachIndexed { line, views ->
            val index = views.indexOf(focused)
            if (index >= 0) return line to index
        }
        return null
    }

    override fun focus(line: Int, index: Int) = lines().getOrNull(line)?.getOrNull(index)?.requestFocus() == true

    override fun isBesideNavigationBar(line: Int) = lines().getOrNull(line)?.firstOrNull() === b.nextRandomButton

    private fun bindDescription(hero: HeroUi) {
        val has = hero.description.isNotEmpty()
        b.descriptionBox.visibility = if (has) View.VISIBLE else View.GONE
        b.description.text = hero.description
        b.description.maxLines = if (hero.descriptionExpanded) Int.MAX_VALUE else 3
        b.descriptionToggle.text = context.getString(
            if (hero.descriptionExpanded) UiR.string.common_show_less else UiR.string.common_read_more,
        )
        b.descriptionBox.setOnClickListener { callbacks.onDescriptionToggle(!hero.descriptionExpanded) }
    }

    private fun bindMeta(hero: HeroUi) {
        val row = b.metaRow
        row.removeAllViews()
        hero.releaseBadge?.let { badge ->
            row.addView(
                text(badge, R.style.TiwiText_LabelSmall).apply {
                    setBackgroundResource(R.drawable.bg_rating_chip)
                    setTextColor(ContextCompat.getColor(context, R.color.tiwi_inverse_on_surface))
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                },
            )
        }
        val hasTail = hero.duration != null || hero.year != null || hero.countries.isNotEmpty()
        val rating = hero.imdbRating ?: hero.tiwiRating
        if (hero.imdbRating != null) {
            row.addView(
                text(context.getString(UiR.string.common_imdb), R.style.TiwiText_LabelSmall).apply {
                    setBackgroundResource(R.drawable.bg_imdb)
                    setTextColor(0xFF000000.toInt())
                    typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                },
            )
        } else if (hero.tiwiRating != null) {
            row.addView(
                ImageView(context).apply {
                    setImageResource(UiR.drawable.ic_star_filled)
                    setColorFilter(ContextCompat.getColor(context, R.color.tiwi_imdb))
                    layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
                },
            )
        }
        if (rating != null) {
            row.addView(
                text("%.1f".format(rating), R.style.TiwiText_BodyMedium).apply {
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                },
            )
            row.addView(separator())
        }
        hero.seasonsNumber?.let {
            row.addView(
                text(
                    context.resources.getQuantityString(UiR.plurals.common_n_seasons, it, it),
                    R.style.TiwiText_BodySmall,
                ),
            )
            if (hero.duration != null || hero.year != null || hero.countries.isNotEmpty()) row.addView(separator())
        }
        hero.duration?.let {
            row.addView(text(it, R.style.TiwiText_BodySmall))
            if (hero.year != null || hero.countries.isNotEmpty()) row.addView(separator())
        }
        hero.year?.let {
            row.addView(text(it.toString(), R.style.TiwiText_BodySmall))
            if (hero.countries.isNotEmpty()) row.addView(separator())
        }
        if (hero.countries.isNotEmpty()) row.addView(text(hero.countries.joinToString(), R.style.TiwiText_BodySmall))
        if (!hasTail && hero.releaseBadge == null && rating == null && hero.seasonsNumber == null) row.visibility = View.GONE else row.visibility = View.VISIBLE
    }

    private fun bindCategories(categories: List<String>) {
        val row = b.categoryRow
        row.removeAllViews()
        row.visibility = if (categories.isEmpty()) View.GONE else View.VISIBLE
        (categories.take(3) + listOfNotNull(categories.size.takeIf { it > 3 }?.let { "+${it - 3}" }))
            .forEach { label ->
                row.addView(
                    text(label, R.style.TiwiText_BodyMedium).apply {
                        setBackgroundResource(R.drawable.bg_chip)
                        setPadding(dp(16), dp(8), dp(16), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { marginEnd = dp(8) }
                    },
                )
            }
    }

    private fun separator() = text("•", R.style.TiwiText_BodySmall)

    private fun text(value: String, style: Int) = TextView(context).apply {
        TextViewCompat.setTextAppearance(this, style)
        text = value
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(8) }
    }

    private fun dp(value: Int) = b.root.dp(value)

    private companion object {
        /** Alpha of the backdrop in item_poster_hero.xml. */
        const val BACKDROP_ALPHA = 0.5f

        /** The bottom gradient stays, lighter, so the title is readable over the video. */
        /**
         * The hero's top-to-bottom gradient over the video is kept light; the video fades to
         * black at the bottom on its own (see the details screen), so the edge to the next
         * section is not visible.
         */
        const val TRAILER_SCRIM_ALPHA = 0.35f
    }
}

/** A holder with a horizontal list whose scroll position survives recycling and screen recreation. */
internal interface RowStateHolder {
    var stateKey: String?
    fun saveState(): Parcelable?
}

internal class RowStates {
    private val states = HashMap<String, Parcelable>()
    private val focusedIndices = HashMap<String, Int>()

    /** Index of the card a row was left on, so coming back to it continues from there. */
    fun focusedIndex(holder: RowStateHolder): Int = holder.stateKey?.let(focusedIndices::get) ?: 0

    fun rememberFocusedIndex(holder: RowStateHolder, index: Int) {
        holder.stateKey?.let { focusedIndices[it] = index }
    }

    fun save(holder: RowStateHolder) {
        val key = holder.stateKey ?: return
        holder.saveState()?.let { states[key] = it }
    }

    /**
     * Called on bind. A holder reused for another row restores that row's position (or starts at
     * the beginning) instead of keeping the previous row's scroll offset.
     */
    fun bindRow(holder: RowStateHolder, key: String, rv: RecyclerView) {
        if (holder.stateKey == key) return
        holder.stateKey?.let { previous -> holder.saveState()?.let { states[previous] = it } }
        holder.stateKey = key
        val saved = states[key]
        if (saved != null) rv.layoutManager?.onRestoreInstanceState(saved) else rv.scrollToPosition(0)
    }

    fun writeTo(bundle: Bundle) {
        states.forEach { (key, state) -> bundle.putParcelable(ROW_PREFIX + key, state) }
        focusedIndices.forEach { (key, index) -> bundle.putInt(FOCUS_PREFIX + key, index) }
    }

    @Suppress("DEPRECATION")
    fun readFrom(bundle: Bundle) {
        bundle.keySet().filter { it.startsWith(ROW_PREFIX) }.forEach { key ->
            (bundle.getParcelable<Parcelable>(key))?.let { states[key.removePrefix(ROW_PREFIX)] = it }
        }
        bundle.keySet().filter { it.startsWith(FOCUS_PREFIX) }.forEach { key ->
            focusedIndices[key.removePrefix(FOCUS_PREFIX)] = bundle.getInt(key)
        }
    }

    private companion object {
        const val ROW_PREFIX = "row:"
        const val FOCUS_PREFIX = "focus:"
    }
}
