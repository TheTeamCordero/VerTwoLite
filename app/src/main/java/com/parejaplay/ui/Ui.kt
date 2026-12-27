package com.parejaplay.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.parejaplay.R


/** Constructor de componentes con el estilo de la app. Sirve a la Activity y a la burbuja flotante. */
class Ui(val ctx: Context, val p: Palette) {
    private val density = ctx.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()
    fun dpf(v: Float) = v * density

    /** Si existe res/font/fredoka.ttf (o .otf) se usa para todo el texto; si no, la fuente del sistema. */
    private val baseFont: Typeface by lazy {
        val id = ctx.resources.getIdentifier("fredoka", "font", ctx.packageName)
        try { if (id != 0) ctx.resources.getFont(id) else Typeface.DEFAULT } catch (e: Exception) { Typeface.DEFAULT }
    }

    fun font(weight: Int): Typeface = Typeface.create(baseFont, weight, false)

    fun tv(t: String, sp: Float, color: Int, weight: Int = 400, center: Boolean = true) = TextView(ctx).apply {
        text = t; textSize = sp; setTextColor(color); typeface = font(weight)
        gravity = if (center) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
        includeFontPadding = false
    }

    fun icon(ic: Ic, ink: Int = p.ink, fill: Int = p.fill): Drawable {
        val i = ctx.getDrawable(ic.ink)!!.mutate().also { it.setTint(ink) }
        val fId = ic.fill ?: return i
        val f = ctx.getDrawable(fId)!!.mutate().also { it.setTint(fill) }
        return LayerDrawable(arrayOf(f, i))
    }

    fun iconView(ic: Ic, sizeDp: Int, ink: Int = p.ink, fill: Int = p.fill) = ImageView(ctx).apply {
        setImageDrawable(icon(ic, ink, fill))
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    /** Logo de los gatitos: vector en claro, PNG con relleno blanco en oscuro. */
    fun logoView(sizeDp: Int) = ImageView(ctx).apply {
        if (p.dark) setImageResource(R.drawable.logo_dark) else setImageDrawable(icon(Ic.LOGO, p.ink, p.fill))
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    /** Superficie "pegatina": relleno + contorno + sombra lavanda desplazada. La capa superior es el último layer. */
    fun raised(
        fill: Int, stroke: Int, radiusDp: Float, shadow: Int?,
        strokeDp: Float = 2f, offDp: Int = 4, oval: Boolean = false
    ): LayerDrawable {
        fun shape(c: Int, s: Int?) = GradientDrawable().apply {
            if (oval) shape = GradientDrawable.OVAL else cornerRadius = dpf(radiusDp)
            setColor(c)
            if (s != null) setStroke(dpf(strokeDp).toInt().coerceAtLeast(1), s)
        }
        if (shadow == null) return LayerDrawable(arrayOf(shape(fill, stroke)))
        val ld = LayerDrawable(arrayOf(shape(shadow, null), shape(fill, stroke)))
        val o = dp(offDp)
        ld.setLayerInset(0, o, o, 0, 0)
        ld.setLayerInset(1, 0, 0, o, o)
        return ld
    }

    /** Hundimiento al presionar (efecto botón físico). */
    fun press(v: View, travelDp: Int = 2) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().translationX(dpf(travelDp.toFloat())).translationY(dpf(travelDp.toFloat())).setDuration(60).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate().translationX(0f).translationY(0f).setDuration(90).start()
            }
            false
        }
    }

    /** Botón grande en forma de píldora. */
    fun button(label: String, ic: Ic?, primary: Boolean, onClick: () -> Unit): View {
        val off = 4
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            isClickable = true; isFocusable = true; contentDescription = label
            background = if (primary) raised(p.accent, p.accentLine, 28f, p.accentShadow, 2.5f, off)
            else raised(p.softBg, p.softLine, 28f, p.shadow, 2.5f, off)
            setPadding(dp(18), 0, dp(18 + off), dp(off))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56 + off)).apply { topMargin = dp(12) }
            setOnClickListener { onClick() }
        }
        if (ic != null) {
            val ink = if (primary) p.onAccent else p.ink
            val fill = if (primary) 0x55FFFFFF else p.fill
            row.addView(iconView(ic, 26, ink, fill).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(10) })
        }
        row.addView(tv(label, 17f, if (primary) p.onAccent else p.text, 700))
        press(row)
        return row
    }

    /** Fila de opciones tipo "píldora" (una sola elegida). Cada opción mide 48 dp de alto. */
    fun segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val cells = ArrayList<TextView>()
        fun paint(sel: Int) {
            for (i in cells.indices) {
                val on = i == sel
                cells[i].background = raised(if (on) p.accent else p.softBg, if (on) p.accentLine else p.softLine, 14f, null, 2f)
                cells[i].setTextColor(if (on) p.onAccent else p.text)
            }
        }
        for (i in options.indices) {
            val c = tv(options[i], 13f, p.text, 700)
            c.isClickable = true
            c.isFocusable = true
            c.contentDescription = options[i]
            c.setOnClickListener { paint(i); onSelect(i) }
            cells.add(c)
            row.addView(c, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) })
        }
        paint(selected)
        return row
    }

    /** Botón cuadrado con icono (barra de la burbuja). Devuelve contenedor + capas para cambiar de estado. */
    class IconBtn(val root: FrameLayout, val face: GradientDrawable, val image: ImageView, val slash: ImageView)

    fun iconButton(ic: Ic, sizeDp: Int, desc: String, onClick: () -> Unit): IconBtn {
        val off = 3
        val bg = raised(p.softBg, p.line, 16f, p.shadow, 2f, off)
        val top = bg.getDrawable(1) as GradientDrawable
        val img = ImageView(ctx).apply {
            setImageDrawable(icon(ic)); scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(dp(sizeDp - 18), dp(sizeDp - 18), Gravity.CENTER)
        }
        val slash = ImageView(ctx).apply {
            setImageDrawable(icon(Ic.SLASH, p.danger)); scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(dp(sizeDp - 14), dp(sizeDp - 14), Gravity.CENTER); visibility = View.GONE
        }
        val root = FrameLayout(ctx).apply {
            background = bg; isClickable = true; isFocusable = true; contentDescription = desc
            // el contenido se centra en la cara, no en la sombra
            setPadding(0, 0, dp(off), dp(off))
            addView(img); addView(slash)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp + off), dp(sizeDp + off))
            setOnClickListener { onClick() }
        }
        press(root)
        return IconBtn(root, top, img, slash)
    }
}
