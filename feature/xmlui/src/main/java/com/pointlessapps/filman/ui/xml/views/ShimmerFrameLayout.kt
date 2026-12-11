package com.pointlessapps.filman.ui.xml.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.pointlessapps.filman.ui.xml.R

/**
 * Sweeps a soft highlight band across its children, like the Compose `rememberShimmerBrush`.
 *
 * The children are drawn into a hardware layer and the band is painted with SRC_ATOP, so it only
 * lights up pixels the children drew (the skeleton bones), never the transparent gaps. Keep the
 * layout itself without a background. The animation runs only while the view is visible and
 * attached, and follows the system animator duration scale.
 */
class ShimmerFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    }
    private val shaderMatrix = Matrix()
    private var shader: LinearGradient? = null
    private var bandWidth = 0f
    private var progress = 0f

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = DURATION_MS
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            progress = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        setWillNotDraw(false)
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bandWidth = w * BAND_FRACTION
        val highlight = ContextCompat.getColor(context, R.color.tiwi_skeleton_highlight)
        val clear = highlight and 0x00FFFFFF
        shader = LinearGradient(
            0f, 0f, bandWidth, 0f,
            intArrayOf(clear, highlight, clear),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val shader = shader ?: return
        // The band is tilted, so it starts and ends fully off screen on both sides.
        val travel = width + height * TILT + bandWidth * 2
        shaderMatrix.setRotate(TILT_DEGREES)
        shaderMatrix.postTranslate(-bandWidth - height * TILT + travel * progress, 0f)
        shader.setLocalMatrix(shaderMatrix)
        paint.shader = shader
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && isAttachedToWindow) start() else animator.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isShown) start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    private fun start() {
        if (!animator.isStarted) animator.start()
    }

    private companion object {
        const val DURATION_MS = 1500L
        const val BAND_FRACTION = 0.35f
        const val TILT_DEGREES = 20f
        const val TILT = 0.36f // tan(20°)
    }
}
