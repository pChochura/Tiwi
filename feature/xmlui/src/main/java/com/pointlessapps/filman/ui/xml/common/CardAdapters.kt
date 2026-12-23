package com.pointlessapps.filman.ui.xml.common

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import com.pointlessapps.filman.ui.xml.databinding.ItemActorBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemCardBinding
import com.pointlessapps.filman.ui.xml.databinding.ItemFeaturedPosterBinding

internal object CardDiff : DiffUtil.ItemCallback<CardUi>() {
    override fun areItemsTheSame(oldItem: CardUi, newItem: CardUi) = oldItem.key == newItem.key
    override fun areContentsTheSame(oldItem: CardUi, newItem: CardUi) = oldItem == newItem
}

/** Binds the shared media card layout (poster cards, landscape cards, grid cards). */
internal fun ItemCardBinding.bindCard(card: CardUi, callbacks: ScreenCallbacks) {
    poster.aspectRatio = card.aspect
    poster.loadThumbnail(card.imageUrl)
    title.text = card.title
    badge.text = card.badge?.uppercase()
    badge.visibility = if (card.badge != null) View.VISIBLE else View.GONE
    releasePill.text = card.releaseBadge
    releasePill.visibility = if (card.releaseBadge != null) View.VISIBLE else View.GONE
    ratingChip.visibility = if (card.rating != null) View.VISIBLE else View.GONE
    ratingText.text = card.rating?.let { "%.1f".format(it) }
    bindOverlay(card.overlay, card.progress)
    this.card.setOnClickListener {
        // This click opens the quick actions instead of the title.
        if (card.source == CardSource.FOLLOWED_UPCOMING) it.anchorQuickActions()
        callbacks.onCardClick(card)
    }
    this.card.setOnLongClickListener {
        it.anchorQuickActions()
        callbacks.onCardLongClick(card)
        true
    }
}

private fun ItemCardBinding.bindOverlay(overlay: Overlay, value: Float) {
    progress.visibility = if (overlay == Overlay.PROGRESS) View.VISIBLE else View.GONE
    progress.progress = value
    watched.visibility = if (overlay == Overlay.WATCHED) View.VISIBLE else View.GONE
}

/** Horizontal row of cards. D-pad movement (including wrapping) is handled by ScreenRecyclerView. */
internal class CardRowAdapter(
    private val widthDp: Int,
    private val callbacks: ScreenCallbacks,
) : ListAdapter<CardUi, CardRowAdapter.Holder>(CardDiff) {

    class Holder(val binding: ItemCardBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = traced(TRACE_INFLATE) {
        val binding = ItemCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.root.layoutParams =
            RecyclerView.LayoutParams(RecyclerView.LayoutParams.WRAP_CONTENT, RecyclerView.LayoutParams.WRAP_CONTENT)
        Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = traced(TRACE_BIND) {
        // Width is set on bind (not create) so poster and landscape rows can share one view pool.
        val lp = holder.itemView.layoutParams
        val widthPx = holder.itemView.dp(widthDp)
        if (lp.width != widthPx) lp.width = widthPx
        holder.binding.bindCard(getItem(position), callbacks)
    }
}

/**
 * Focuses the item at [position]. When it is laid out it gets focus directly and the layout manager
 * scrolls it to the center smoothly; only an item that is not laid out yet is scrolled to first.
 */
internal fun focusPosition(rv: RecyclerView, position: Int) {
    rv.findViewHolderForAdapterPosition(position)?.let { holder ->
        if (holder.itemView.requestFocus()) return
    }
    rv.scrollToPosition(position)
    rv.post {
        rv.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
            ?: rv.post { rv.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus() }
    }
}

/** Portrait cards of the cast and crew: [CardUi.title] is the name, [CardUi.subtitle] the role or character, [CardUi.badge] the group pill. */
internal class ActorRowAdapter(
    private val callbacks: ScreenCallbacks,
) : ListAdapter<CardUi, ActorRowAdapter.Holder>(CardDiff) {

    class Holder(val binding: ItemActorBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = traced(TRACE_INFLATE) {
        val binding = ItemActorBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.root.layoutParams =
            RecyclerView.LayoutParams(
                (160 * parent.resources.displayMetrics.density).toInt(),
                RecyclerView.LayoutParams.WRAP_CONTENT,
            )
        Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = traced(TRACE_BIND) {
        val card = getItem(position)
        val b = holder.binding
        b.avatar.aspectRatio = card.aspect
        b.name.text = card.title
        b.role.text = card.subtitle
        b.role.visibility = if (card.subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
        b.pill.text = card.badge
        b.pill.visibility = if (card.badge.isNullOrBlank()) View.GONE else View.VISIBLE
        val hasPhoto = !card.imageUrl.isNullOrBlank()
        b.initials.visibility = if (hasPhoto) View.GONE else View.VISIBLE
        b.initials.text = card.title.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }
        if (hasPhoto) {
            b.avatar.loadThumbnail(card.imageUrl, size = 320)
        } else {
            // A recycled card may still have the previous person's request in flight.
            b.avatar.dispose()
            b.avatar.setImageDrawable(null)
        }
        b.followedBadge.visibility = if (card.isFollowed) View.VISIBLE else View.GONE
        b.card.setOnClickListener { callbacks.onCardClick(card) }
        b.card.setOnLongClickListener {
            callbacks.onCardLongClick(card)
            true
        }
    }
}

internal class FeaturedPosterAdapter(
    private val callbacks: ScreenCallbacks,
    private val onFocused: (index: Int) -> Unit,
) : ListAdapter<FeaturedPoster, FeaturedPosterAdapter.Holder>(
    object : DiffUtil.ItemCallback<FeaturedPoster>() {
        override fun areItemsTheSame(a: FeaturedPoster, b: FeaturedPoster) = a.card.key == b.card.key
        override fun areContentsTheSame(a: FeaturedPoster, b: FeaturedPoster) = a == b
    },
) {
    private var recyclerView: RecyclerView? = null

    class Holder(val binding: ItemFeaturedPosterBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        this.recyclerView = recyclerView
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        this.recyclerView = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = traced(TRACE_INFLATE) {
        val binding = ItemFeaturedPosterBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.imageBox.clipToRoundRect(12f * parent.resources.displayMetrics.density)
        binding.card.borderBottomInsetPx = parent.dp(28)
        Holder(binding).also { holder ->
            binding.card.setOnFocusChangeListener { _, focused ->
                if (focused) holder.bindingAdapterPosition.takeIf { it >= 0 }?.let(onFocused)
            }
        }
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = traced(TRACE_BIND) {
        val poster = getItem(position)
        val card = poster.card
        val b = holder.binding
        b.poster.loadThumbnail(card.imageUrl)
        b.title.text = card.title
        b.ratingChip.visibility = if (card.rating != null) View.VISIBLE else View.GONE
        b.ratingText.text = card.rating?.let { "%.1f".format(it) }
        b.progress.visibility = if (card.overlay == Overlay.PROGRESS) View.VISIBLE else View.GONE
        b.progress.progress = card.progress
        b.watched.visibility = if (card.overlay == Overlay.WATCHED) View.VISIBLE else View.GONE
        b.card.setOnClickListener { callbacks.onCardClick(card) }
        b.card.setOnLongClickListener {
            it.anchorQuickActions()
            callbacks.onCardLongClick(card)
            true
        }
    }

    fun focusPoster(index: Int) {
        recyclerView?.let { focusPosition(it, index) }
    }
}

/** Gradient tile of the "Explore themes" section: hue derived from the index like the Compose card. */
internal fun themeGradient(index: Int): GradientDrawable {
    val hue1 = (index * 13) % 360f
    val hue2 = (hue1 + 60f) % 360f
    val c1 = ColorUtils.HSLToColor(floatArrayOf(hue1, 0.5f, 0.4f))
    val c2 = ColorUtils.HSLToColor(floatArrayOf(hue2, 0.5f, 0.3f))
    return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2))
}
