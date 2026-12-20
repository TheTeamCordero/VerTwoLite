package com.parejaplay.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Esquinas redondeadas para la cámara SIN depender de clipToOutline (que no es fiable con SurfaceView):
 * pinta del color de la tarjeta lo que queda fuera del rectángulo redondeado y dibuja el borde encima.
 * Se usa como foreground del contenedor, que se dibuja después del video.
 */
class RoundedMask(
    private val radius: Float,
    maskColor: Int,
    strokeColor: Int,
    private val strokePx: Float
) : Drawable() {
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = maskColor
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = strokeColor
        strokeWidth = strokePx
    }
    private val outside = Path()

    override fun onBoundsChange(b: Rect) {
        outside.reset()
        outside.addRoundRect(RectF(b), radius, radius, Path.Direction.CW)
        outside.fillType = Path.FillType.INVERSE_EVEN_ODD
    }

    override fun draw(c: Canvas) {
        val saved = c.save()
        c.clipRect(bounds)
        c.drawPath(outside, maskPaint)
        c.restoreToCount(saved)
        val half = strokePx / 2f
        val r = RectF(bounds)
        r.inset(half, half)
        c.drawRoundRect(r, radius - half, radius - half, strokePaint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
