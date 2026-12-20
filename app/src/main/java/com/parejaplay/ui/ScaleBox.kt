package com.parejaplay.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup

/** Contenedor que muestra a su hijo escalado (la ventana crece o se encoge completa, como una ventana flotante). */
class ScaleBox(ctx: Context) : ViewGroup(ctx) {
    var scale = 1f
        set(v) { field = v; requestLayout(); invalidate() }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val c = getChildAt(0)
        if (c == null || c.visibility == View.GONE) { setMeasuredDimension(0, 0); return }
        c.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        c.pivotX = 0f; c.pivotY = 0f; c.scaleX = scale; c.scaleY = scale
        setMeasuredDimension((c.measuredWidth * scale).toInt(), (c.measuredHeight * scale).toInt())
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val c = getChildAt(0) ?: return
        c.layout(0, 0, c.measuredWidth, c.measuredHeight)
    }
}
