package com.pointlessapps.filman.ui.xml.common

import android.graphics.Outline
import android.os.Trace
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import coil.imageLoader
import coil.request.ImageRequest

/** Trace section names; the benchmarks read them with `TraceSectionMetric`. */
internal const val TRACE_INFLATE = "Tiwi.Inflate"
internal const val TRACE_BIND = "Tiwi.Bind"

internal inline fun <T> traced(section: String, block: () -> T): T {
    Trace.beginSection(section)
    try {
        return block()
    } finally {
        Trace.endSection()
    }
}

/** Same request the Compose cards build: `size(200)` thumbnails, no crossfade. */
internal fun ImageView.loadThumbnail(url: String?, size: Int = 200, crossfade: Boolean = false) {
    val request = ImageRequest.Builder(context)
        .data(url)
        .size(size)
        .crossfade(crossfade)
        .target(this)
        .build()
    context.imageLoader.enqueue(request)
}

internal fun ImageView.loadImage(url: String?, size: Int, crossfadeMs: Int = 0) {
    val request = ImageRequest.Builder(context)
        .data(url)
        .size(size)
        .apply { if (crossfadeMs > 0) crossfade(crossfadeMs) }
        .target(this)
        .build()
    context.imageLoader.enqueue(request)
}

internal fun View.clipToRoundRect(radiusPx: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
        }
    }
    clipToOutline = true
}

internal fun View.clipToCircle() {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setOval(0, 0, view.width, view.height)
        }
    }
    clipToOutline = true
}

internal fun View.setHeightPx(heightPx: Int) {
    val lp = layoutParams ?: return
    if (lp.height != heightPx) {
        lp.height = heightPx
        layoutParams = lp
    }
}

internal fun View.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

internal fun ViewGroup.MarginLayoutParams.setMargins(start: Int = this.marginStart, top: Int = this.topMargin, end: Int = this.marginEnd, bottom: Int = this.bottomMargin) {
    marginStart = start
    topMargin = top
    marginEnd = end
    bottomMargin = bottom
}

internal fun android.content.Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
