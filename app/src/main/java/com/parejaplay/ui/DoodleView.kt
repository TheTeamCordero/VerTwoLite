package com.parejaplay.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.parejaplay.R

/** Garabatos decorativos del fondo (corazones, destellos, claquetas). Solo dibujo, no intercepta toques. */
class DoodleView(ctx: Context, private val color: Int) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = this@DoodleView.color
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = this@DoodleView.color }
    private val clap = ctx.getDrawable(R.drawable.ic_clapper_ink)?.mutate()?.also { it.setTint(color) }

    init { isClickable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    private fun heart(c: Canvas, cx: Float, cy: Float, s: Float, paint: Paint) {
        val p = Path()
        p.moveTo(cx, cy + s * 0.9f)
        p.cubicTo(cx - s * 1.4f, cy - s * 0.1f, cx - s * 0.5f, cy - s * 1.1f, cx, cy - s * 0.35f)
        p.cubicTo(cx + s * 0.5f, cy - s * 1.1f, cx + s * 1.4f, cy - s * 0.1f, cx, cy + s * 0.9f)
        p.close(); c.drawPath(p, paint)
    }

    private fun sparkle(c: Canvas, cx: Float, cy: Float, s: Float) {
        val p = Path()
        p.moveTo(cx, cy - s); p.quadTo(cx, cy, cx + s, cy); p.quadTo(cx, cy, cx, cy + s)
        p.quadTo(cx, cy, cx - s, cy); p.quadTo(cx, cy, cx, cy - s); p.close(); c.drawPath(p, line)
    }

    private fun dashes(c: Canvas, cx: Float, cy: Float, ang: Float, n: Int) {
        c.save(); c.rotate(ang, cx, cy)
        for (i in 0 until n) { val y = cy + (i - (n - 1) / 2f) * 6f * d; c.drawLine(cx - 5f * d, y, cx + 5f * d, y, line) }
        c.restore()
    }

    private fun clapper(c: Canvas, cx: Float, cy: Float, sizeDp: Int, rot: Float) {
        val dr = clap ?: return
        val s = (sizeDp * d).toInt()
        c.save(); c.rotate(rot, cx, cy)
        dr.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt()); dr.draw(c)
        c.restore()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        heart(c, w * 0.14f, h * 0.415f, 7 * d, line)
        sparkle(c, w * 0.09f, h * 0.434f, 8 * d)
        c.drawCircle(w * 0.16f, h * 0.450f, 2f * d, solid)
        dashes(c, w * 0.065f, h * 0.462f, 35f, 2)
        clapper(c, w * 0.894f, h * 0.440f, 44, 10f)
        sparkle(c, w * 0.83f, h * 0.407f, 6 * d)
        heart(c, w * 0.80f, h * 0.458f, 5 * d, solid)
        dashes(c, w * 0.955f, h * 0.473f, -40f, 3)

        c.drawCircle(w * 0.052f, h * 0.735f, 3f * d, line)
        clapper(c, w * 0.115f, h * 0.759f, 44, -10f)
        c.drawCircle(w * 0.174f, h * 0.743f, 3f * d, line)
        c.drawCircle(w * 0.943f, h * 0.740f, 3f * d, line)
        dashes(c, w * 0.836f, h * 0.748f, 70f, 3)
        heart(c, w * 0.873f, h * 0.768f, 7 * d, line)
        dashes(c, w * 0.918f, h * 0.761f, -25f, 3)
    }
}
