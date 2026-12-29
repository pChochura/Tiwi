package com.pointlessapps.filman.ui.xml.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import com.pointlessapps.filman.ui.xml.R

/**
 * View counterpart of the Compose `selectablePulse` modifier: scales the content while focused and
 * draws a pulsing border. The pulse animator only runs while the view has focus, and the border is
 * drawn in [dispatchDraw], so an unfocused card holds no animation state.
 *
 * Long press: a focused card also treats the remote's MENU key as a long click, like the Compose
 * `handleMenuAsLongClick` modifier.
 */
open class PulseFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var cornerRadiusPx: Float
    var focusedScale: Float
    var pressedScale: Float
    var borderWidthPx: Float
    var borderColor: Int

    /** Bottom area (e.g. a caption) excluded from the border rectangle. */
    var borderBottomInsetPx: Int = 0

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val borderRect = RectF()
    private var pulse = 1f
    private var pulseAnimator: ValueAnimator? = null

    init {
        val density = resources.displayMetrics.density
        val a = context.obtainStyledAttributes(attrs, R.styleable.PulseFrameLayout, defStyleAttr, 0)
        cornerRadiusPx = a.getDimension(R.styleable.PulseFrameLayout_pulseCornerRadius, 12f * density)
        focusedScale = a.getFloat(R.styleable.PulseFrameLayout_pulseFocusedScale, 1.1f)
        pressedScale = a.getFloat(R.styleable.PulseFrameLayout_pulsePressedScale, 1f)
        borderWidthPx = a.getDimension(R.styleable.PulseFrameLayout_pulseBorderWidth, 2f * density)
        borderColor = a.getColor(R.styleable.PulseFrameLayout_pulseBorderColor, 0xFFB3B3B3.toInt())
        val clip = a.getBoolean(R.styleable.PulseFrameLayout_pulseClipToShape, true)
        a.recycle()

        isFocusable = true
        isClickable = true
        clipChildren = clip
        if (clip) {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                }
            }
            clipToOutline = true
        }
        setWillNotDraw(false)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        // Starting a scale replaces the one still running. Never cancel() here: it would also stop
        // the fade a screen runs on this view and leave it (half) transparent.
        animate()
            .scaleX(if (gainFocus) focusedScale else 1f)
            .scaleY(if (gainFocus) focusedScale else 1f)
            .setDuration(SCALE_DURATION_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()
        if (gainFocus && borderWidthPx > 0f) startPulse() else stopPulse()
        invalidate()
    }

    override fun setPressed(pressed: Boolean) {
        val changed = pressed != isPressed
        super.setPressed(pressed)
        if (changed && pressedScale != focusedScale && isFocused) {
            val target = if (pressed) pressedScale else focusedScale
            animate().scaleX(target).scaleY(target).setDuration(PRESS_DURATION_MS).start()
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU && hasOnClickListeners()) {
            return performLongClick()
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun startPulse() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ValueAnimator.ofFloat(1f, 2f).apply {
            duration = PULSE_DURATION_MS
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                pulse = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        pulse = 1f
    }

    override fun onDetachedFromWindow() {
        stopPulse()
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!isFocused || borderWidthPx <= 0f) return
        borderPaint.color = borderColor
        borderPaint.strokeWidth = borderWidthPx * pulse
        borderRect.set(0f, 0f, width.toFloat(), (height - borderBottomInsetPx).toFloat())
        canvas.drawRoundRect(borderRect, cornerRadiusPx, cornerRadiusPx, borderPaint)
    }

    private companion object {
        const val SCALE_DURATION_MS = 180L
        const val PRESS_DURATION_MS = 90L
        const val PULSE_DURATION_MS = 800L
    }
}
