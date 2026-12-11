package com.pointlessapps.filman.ui.xml.views

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView

/** Image whose height follows its width: height = width / [aspectRatio] (Compose `aspectRatio`). */
class AspectRatioImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ImageView(context, attrs) {
    var aspectRatio: Float = 0.75f
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec((width / aspectRatio).toInt(), MeasureSpec.EXACTLY),
        )
    }
}
