package com.pointlessapps.filman.ui.xml.views

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import com.pointlessapps.filman.ui.xml.R

/**
 * Counterpart of `TiwiButton` / `TiwiIconButton`: pill button with an optional icon and label whose
 * container and content colors switch with focus.
 */
class TiwiButtonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : PulseFrameLayout(context, attrs) {

    data class Colors(
        @ColorInt val container: Int,
        @ColorInt val focusedContainer: Int,
        @ColorInt val content: Int,
        @ColorInt val focusedContent: Int,
    )

    private val density = resources.displayMetrics.density
    private val row = LinearLayout(context)
    private val icon = ImageView(context)
    private val label = TextView(context)
    private val background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE }
    private var colors = primaryColors(context)

    /**
     * Whether a click does anything. Unlike [isEnabled], a button without an action stays focusable
     * (D-pad focus can rest on it), it is only dimmed and ignores clicks.
     */
    var actionEnabled: Boolean = true
        private set

    init {
        focusedScale = 1.05f
        clipChildren = false
        row.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        setRowPadding(iconOnly = false)
        icon.layoutParams = LinearLayout.LayoutParams((24 * density).toInt(), (24 * density).toInt()).apply {
            marginEnd = (4 * density).toInt()
        }
        TextViewCompat.setTextAppearance(label, R.style.TiwiText_BodyMedium)
        label.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        label.maxLines = 1
        row.addView(icon)
        row.addView(label)
        addView(row)
        setBackground(background)
        applyColors()
    }

    fun bind(
        text: String?,
        @DrawableRes iconRes: Int?,
        newColors: Colors = colors,
        circle: Boolean = true,
        enabled: Boolean = true,
        iconOnly: Boolean = false,
    ) {
        setRowPadding(iconOnly)
        colors = newColors
        label.text = text
        label.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        if (iconRes != null) {
            icon.setImageResource(iconRes)
            icon.visibility = View.VISIBLE
            (icon.layoutParams as LinearLayout.LayoutParams).marginEnd =
                if (text.isNullOrEmpty()) 0 else (4 * density).toInt()
        } else {
            icon.visibility = View.GONE
        }
        val radius = if (circle) 1000f * density else 12f * density
        cornerRadiusPx = radius
        background.cornerRadius = radius
        actionEnabled = enabled
        alpha = if (enabled) 1f else 0.38f
        applyColors()
    }

    private fun setRowPadding(iconOnly: Boolean) {
        val side = if (iconOnly) 12 else 16
        val vertical = if (iconOnly) 12 else 8
        row.setPadding((side * density).toInt(), (vertical * density).toInt(), (side * density).toInt(), (vertical * density).toInt())
        row.layoutParams = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            ((if (iconOnly) 48 else 40) * density).toInt(),
        )
    }

    override fun performClick(): Boolean = if (actionEnabled) super.performClick() else false

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        applyColors()
    }

    private fun applyColors() {
        val focused = isFocused
        background.setColor(if (focused) colors.focusedContainer else colors.container)
        val content = if (focused) colors.focusedContent else colors.content
        label.setTextColor(content)
        icon.setColorFilter(content)
    }

    companion object {
        fun primaryColors(context: Context) = Colors(
            container = ContextCompat.getColor(context, R.color.tiwi_on_surface_70),
            focusedContainer = ContextCompat.getColor(context, R.color.tiwi_on_background),
            content = ContextCompat.getColor(context, R.color.tiwi_surface),
            focusedContent = ContextCompat.getColor(context, R.color.tiwi_surface),
        )

        fun translucentColors(context: Context) = Colors(
            container = ContextCompat.getColor(context, R.color.tiwi_on_surface_20),
            focusedContainer = ContextCompat.getColor(context, R.color.tiwi_on_background),
            content = ContextCompat.getColor(context, R.color.tiwi_on_background),
            focusedContent = ContextCompat.getColor(context, R.color.tiwi_surface),
        )

        /** No container until focused: for actions that should not compete with the main buttons. */
        fun tertiaryColors(context: Context) = translucentColors(context).copy(container = Color.TRANSPARENT)

        /** `TiwiButton` with surfaceVariant / onSurface, focused primary / onPrimary. */
        fun surfaceVariantColors(context: Context) = Colors(
            container = ContextCompat.getColor(context, R.color.tiwi_surface_variant),
            focusedContainer = ContextCompat.getColor(context, R.color.tiwi_primary),
            content = ContextCompat.getColor(context, R.color.tiwi_on_surface),
            focusedContent = ContextCompat.getColor(context, R.color.tiwi_on_primary),
        )

        fun surfaceColors(context: Context) = Colors(
            container = ContextCompat.getColor(context, R.color.tiwi_surface),
            focusedContainer = ContextCompat.getColor(context, R.color.tiwi_primary),
            content = ContextCompat.getColor(context, R.color.tiwi_on_surface),
            focusedContent = ContextCompat.getColor(context, R.color.tiwi_on_primary),
        )
    }
}
