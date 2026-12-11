package com.pointlessapps.filman.ui.xml.views

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout

/**
 * FrameLayout whose children tagged `fill` always cover its final size (Compose `matchParentSize`).
 *
 * A plain FrameLayout in a RecyclerView row is measured with a wrap_content height; its
 * match_parent children then do not reliably follow a height that comes from `minHeight` or from
 * other children, so the backdrop and its gradient could end above the bottom of the section.
 */
class FillFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val width = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        val height = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility != View.GONE && child.tag == TAG_FILL) child.measure(width, height)
        }
    }

    private companion object {
        const val TAG_FILL = "fill"
    }
}
