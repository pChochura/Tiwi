package com.pointlessapps.filman.ui.player

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.OptIn
import androidx.compose.runtime.withFrameNanos
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.pointlessapps.filman.data.telemetry.runCatchingReporting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Swaps the live video for a still of its current frame. The video sits in its own window layer
 * (SurfaceView) and cannot fade with the screen, while the still is an ordinary view that can.
 */
@OptIn(UnstableApi::class)
internal class PlayerFrameFreezer {
    var playerView: PlayerView? = null
    private var still: ImageView? = null
    private var hiddenSurface: SurfaceView? = null

    /** Returns once the still is on screen. Falls back to black when the frame cannot be read. */
    suspend fun freeze() {
        val view = playerView ?: return
        val surface = view.videoSurfaceView as? SurfaceView ?: return
        val frame = view.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame) ?: return
        if (still != null) return

        val bitmap = surface.copyFrame()
        val image = ImageView(view.context).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            setBackgroundColor(Color.BLACK)
            setImageBitmap(bitmap)
        }
        still = image
        // Right above the surface, so it shares its aspect ratio and stays below the subtitles.
        frame.addView(
            image,
            frame.indexOfChild(surface) + 1,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        // The still must be drawn before the surface goes away, otherwise the video blinks.
        repeat(2) { withFrameNanos { } }
        // A visible SurfaceView cuts a hole in the window, which would show through the fade.
        surface.visibility = View.INVISIBLE
        hiddenSurface = surface
    }

    fun thaw() {
        hiddenSurface?.visibility = View.VISIBLE
        hiddenSurface = null
        still?.let { (it.parent as? ViewGroup)?.removeView(it) }
        still = null
    }

    private suspend fun SurfaceView.copyFrame(): Bitmap? {
        if (width <= 0 || height <= 0 || !holder.surface.isValid) return null
        val scale = minOf(1f, MAX_STILL_WIDTH / width.toFloat())
        val copied = CompletableDeferred<Bitmap?>()
        runCatchingReporting("PlayerFrameFreezer", "Reading the current video frame failed") {
            val bitmap = Bitmap.createBitmap(
                (width * scale).toInt().coerceAtLeast(1),
                (height * scale).toInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            PixelCopy.request(
                this,
                bitmap,
                { result -> copied.complete(bitmap.takeIf { result == PixelCopy.SUCCESS }) },
                Handler(Looper.getMainLooper()),
            )
        }.onFailure { copied.complete(null) }
        return withTimeoutOrNull(COPY_TIMEOUT_MS) { copied.await() }
    }

    private companion object {
        const val MAX_STILL_WIDTH = 1920

        /** Leaving the player must never feel stuck, so a slow copy gives way to black. */
        const val COPY_TIMEOUT_MS = 250L
    }
}
