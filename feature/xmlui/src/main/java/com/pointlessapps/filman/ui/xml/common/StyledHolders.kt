package com.pointlessapps.filman.ui.xml.common

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.pointlessapps.filman.ui.xml.R
import com.pointlessapps.filman.ui.xml.databinding.ItemCollectionBannerBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemSpotlightSlideBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemTopTenBinding
import com.pointlessapps.filman.ui.xml.views.TiwiButtonView
import com.pointlessapps.filman.core.ui.R as UiR

/** Holders of the alternative section layouts: slideshow, styled rows and the collection banner. */

/** Row of cards in one of the [RowStyle]s. Focus works like [RowHolder]. */
internal class StyledRowHolder(
    private val rv: RecyclerView,
    private val callbacks: ScreenCallbacks,
    private val rowStates: RowStates,
) : RecyclerView.ViewHolder(rv), FocusSection, RowStateHolder {
    private var style: RowStyle? = null
    private var adapter: StyledCardAdapter? = null
    private val row = RowFocus(rv)
    override var stateKey: String? = null

    init {
        rv.layoutManager = CenteringLinearLayoutManager(rv.context, RecyclerView.HORIZONTAL)
        rv.isNestedScrollingEnabled = false
    }

    fun bind(item: ScreenItem.StyledRow) {
        if (style != item.style) {
            style = item.style
            adapter = StyledCardAdapter(callbacks)
            rv.adapter = adapter
            while (rv.itemDecorationCount > 0) rv.removeItemDecorationAt(0)
            rv.addItemDecoration(SpacingDecoration(rv.dp(if (item.style == RowStyle.TOP_TEN) 40 else 24)))
        }
        adapter?.submitList(item.cards)
        rowStates.bindRow(this, item.key, rv)
    }

    override val lineCount = 1
    override val wrapsHorizontally = true
    override fun itemCount(line: Int) = row.itemCount()
    override fun locate(focused: View) = row.indexOf(focused)?.let { 0 to it }
    override fun focus(line: Int, index: Int) = row.focus(index)
    override fun saveState(): Parcelable? = rv.layoutManager?.onSaveInstanceState()
    override fun entryIndex(line: Int) = rowStates.focusedIndex(this)
    override fun onLeave(line: Int, index: Int) = rowStates.rememberFocusedIndex(this, index)
}

internal class StyledCardAdapter(
    private val callbacks: ScreenCallbacks,
) : ListAdapter<CardUi, StyledCardAdapter.TopTenHolder>(CardDiff) {

    class TopTenHolder(val b: ItemTopTenBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TopTenHolder {
        val b = ItemTopTenBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        b.root.layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.WRAP_CONTENT, RecyclerView.LayoutParams.WRAP_CONTENT)
        return TopTenHolder(b)
    }

    override fun onBindViewHolder(holder: TopTenHolder, position: Int) {
        val card = getItem(position)
        holder.b.run {
            poster.aspectRatio = TOP_TEN_ASPECT
            poster.loadThumbnail(card.imageUrl, size = 300)
            rank.text = card.rank?.toString()
            // The poster covers the right OVERLAP of the number. The glyphs sit on the baseline,
            // so shifting the text down by its descent puts the digits on the poster's bottom edge.
            val numberWidth = rank.paint.measureText(rank.text.toString())
            (this.card.layoutParams as FrameLayout.LayoutParams).marginStart = (numberWidth * (1f - OVERLAP)).toInt()
            this.card.requestLayout()
            rank.translationY = rank.paint.fontMetrics.descent
            bindClicks(this.card, card)
        }
    }

    private fun bindClicks(view: View, card: CardUi) {
        view.setOnClickListener { callbacks.onCardClick(card) }
        view.setOnLongClickListener {
            it.anchorQuickActions()
            callbacks.onCardLongClick(card)
            true
        }
    }

    private companion object {
        const val TOP_TEN_ASPECT = 0.68f
        const val OVERLAP = 0.4f
    }
}

/**
 * Horizontal slideshow of big backdrops with the content on a gradient. A slide is as wide as
 * [SLIDE_WIDTH_FRACTION] of the screen, so the next one peeks in. It moves on by itself every
 * [ADVANCE_MS] while nothing in it has focus.
 */
internal class SpotlightHolder(
    private val rv: RecyclerView,
    callbacks: ScreenCallbacks,
    private val rowStates: RowStates,
) : RecyclerView.ViewHolder(rv), FocusSection, RowStateHolder {
    private val adapter = SpotlightAdapter(callbacks, (rv.resources.displayMetrics.widthPixels * SLIDE_WIDTH_FRACTION).toInt())
    private val row = RowFocus(rv)
    private val handler = Handler(Looper.getMainLooper())
    override var stateKey: String? = null
    private var slideCount = 0
    private var current = 0

    private val advance = object : Runnable {
        override fun run() {
            if (slideCount > 1 && !rv.hasFocus()) {
                current = (current + 1) % slideCount
                rv.smoothScrollToPosition(current)
            }
            handler.postDelayed(this, ADVANCE_MS)
        }
    }

    init {
        rv.layoutManager = CenteringLinearLayoutManager(rv.context, RecyclerView.HORIZONTAL)
        rv.adapter = adapter
        rv.isNestedScrollingEnabled = false
        rv.addItemDecoration(SpacingDecoration(rv.dp(24)))
    }

    fun bind(item: ScreenItem.Spotlight) {
        slideCount = item.slides.size
        adapter.submitList(item.slides)
        rowStates.bindRow(this, item.key, rv)
        restart()
    }

    private fun restart() {
        handler.removeCallbacks(advance)
        if (slideCount > 1 && rv.isAttachedToWindow) handler.postDelayed(advance, ADVANCE_MS)
    }

    fun start() = restart()

    fun stop() = handler.removeCallbacks(advance)

    override val lineCount = 1
    override val wrapsHorizontally = true
    override fun itemCount(line: Int) = row.itemCount()
    override fun locate(focused: View) = row.indexOf(focused)?.also { current = it }?.let { 0 to it }
    override fun focus(line: Int, index: Int) = row.focus(index)
    override fun saveState(): Parcelable? = rv.layoutManager?.onSaveInstanceState()
    override fun entryIndex(line: Int) = rowStates.focusedIndex(this)
    override fun onLeave(line: Int, index: Int) = rowStates.rememberFocusedIndex(this, index)

    private companion object {
        const val SLIDE_WIDTH_FRACTION = 0.78f
        const val ADVANCE_MS = 7_000L
    }
}

private class SpotlightAdapter(
    private val callbacks: ScreenCallbacks,
    private val slideWidthPx: Int,
) : ListAdapter<SpotlightSlide, SpotlightAdapter.Holder>(
    object : DiffUtil.ItemCallback<SpotlightSlide>() {
        override fun areItemsTheSame(a: SpotlightSlide, b: SpotlightSlide) = a.card.key == b.card.key
        override fun areContentsTheSame(a: SpotlightSlide, b: SpotlightSlide) = a == b
    },
) {
    class Holder(val b: ItemSpotlightSlideBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val b = ItemSpotlightSlideBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        b.root.layoutParams = RecyclerView.LayoutParams(slideWidthPx, parent.dp(SLIDE_HEIGHT_DP))
        // The slide is the focus target; the button only shows what pressing it does.
        b.watchButton.isFocusable = false
        b.watchButton.isClickable = false
        b.watchButton.bind(
            text = parent.context.getString(UiR.string.common_watch_now),
            iconRes = UiR.drawable.ic_play,
            newColors = TiwiButtonView.primaryColors(parent.context),
        )
        return Holder(b)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val slide = getItem(position)
        val b = holder.b
        b.backdrop.loadImage(slide.backdropUrl, size = 900)
        b.title.text = slide.card.title
        val rating = slide.imdbRating ?: slide.tiwiRating
        b.imdbBadge.visibility = if (slide.imdbRating != null) View.VISIBLE else View.GONE
        b.ratingStar.visibility = if (slide.imdbRating == null && slide.tiwiRating != null) View.VISIBLE else View.GONE
        b.ratingValue.visibility = if (rating != null) View.VISIBLE else View.GONE
        b.ratingValue.text = rating?.let { "%.1f".format(it) }
        b.metaDot.visibility = if (rating != null && slide.year != null) View.VISIBLE else View.GONE
        b.year.visibility = if (slide.year != null) View.VISIBLE else View.GONE
        b.year.text = slide.year
        b.meta.visibility = if (rating != null || slide.year != null) View.VISIBLE else View.GONE
        b.description.text = slide.description
        b.card.setOnClickListener { callbacks.onCardClick(slide.card) }
        b.card.setOnLongClickListener {
            it.anchorQuickActions()
            callbacks.onCardLongClick(slide.card)
            true
        }
    }

    private companion object {
        const val SLIDE_HEIGHT_DP = 340
    }
}

internal class CollectionBannerHolder(
    private val b: ItemCollectionBannerBinding,
    private val callbacks: ScreenCallbacks,
) : RecyclerView.ViewHolder(b.root), FocusSection {
    private val posters = listOf(b.poster1, b.poster2, b.poster3)

    init {
        posters.forEach { it.clipToRoundRect(it.dp(8).toFloat()) }
        // Blurring the backdrop makes the text and the posters stand out; older versions keep it sharp.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val blur = b.root.dp(12).toFloat()
            b.backdrop.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        }
    }

    fun bind(item: ScreenItem.CollectionBanner) {
        (b.root.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
            val top = b.root.dp(item.topGapDp)
            if (params.topMargin != top) {
                params.topMargin = top
                b.root.layoutParams = params
            }
        }
        b.title.text = item.title
        b.subtitle.text = item.subtitle
        b.backdrop.loadImage(item.backdropUrl, size = 900)
        // Always three posters; a collection with fewer titles repeats them.
        posters.forEachIndexed { index, view ->
            val url = item.posterUrls.takeIf { it.isNotEmpty() }?.let { it[index % it.size] }
            view.visibility = if (url != null) View.VISIBLE else View.GONE
            if (url != null) view.loadThumbnail(url, size = 300)
        }
        b.cta.isFocusable = false
        b.cta.isClickable = false
        b.cta.bind(
            text = b.root.context.getString(UiR.string.common_see_collection),
            iconRes = UiR.drawable.ic_play,
            newColors = TiwiButtonView.primaryColors(b.root.context),
        )
        b.card.setOnClickListener { callbacks.onCardClick(item.card) }
    }

    override val lineCount = 1
    override fun itemCount(line: Int) = 1
    override fun locate(focused: View) = if (focused === b.card) 0 to 0 else null
    override fun focus(line: Int, index: Int) = b.card.requestFocus()
}

/** A row of pill buttons, one per [CardUi] (themes). Focus works like [RowHolder]. */
internal class ChipRowHolder(
    private val rv: RecyclerView,
    private val callbacks: ScreenCallbacks,
    private val rowStates: RowStates,
) : RecyclerView.ViewHolder(rv), FocusSection, RowStateHolder {
    private val adapter = ChipAdapter(callbacks)
    private val row = RowFocus(rv)
    override var stateKey: String? = null

    init {
        rv.layoutManager = CenteringLinearLayoutManager(rv.context, RecyclerView.HORIZONTAL)
        rv.adapter = adapter
        rv.isNestedScrollingEnabled = false
        rv.addItemDecoration(SpacingDecoration(rv.dp(16)))
    }

    fun bind(item: ScreenItem.ChipRow) {
        adapter.submitList(item.chips)
        rowStates.bindRow(this, item.key, rv)
    }

    override val lineCount = 1
    override val wrapsHorizontally = true
    override fun itemCount(line: Int) = row.itemCount()
    override fun locate(focused: View) = row.indexOf(focused)?.let { 0 to it }
    override fun focus(line: Int, index: Int) = row.focus(index)
    override fun saveState(): Parcelable? = rv.layoutManager?.onSaveInstanceState()
    override fun entryIndex(line: Int) = rowStates.focusedIndex(this)
    override fun onLeave(line: Int, index: Int) = rowStates.rememberFocusedIndex(this, index)
}

private class ChipAdapter(
    private val callbacks: ScreenCallbacks,
) : ListAdapter<CardUi, ChipAdapter.Holder>(CardDiff) {
    class Holder(val button: TiwiButtonView) : RecyclerView.ViewHolder(button)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val button = TiwiButtonView(parent.context)
        button.layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.WRAP_CONTENT, RecyclerView.LayoutParams.WRAP_CONTENT)
        return Holder(button)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val chip = getItem(position)
        holder.button.bind(
            text = chip.title,
            iconRes = null,
            newColors = TiwiButtonView.translucentColors(holder.button.context),
        )
        holder.button.setOnClickListener { callbacks.onCardClick(chip) }
    }
}
