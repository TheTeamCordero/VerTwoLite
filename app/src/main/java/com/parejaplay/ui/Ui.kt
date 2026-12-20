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

/** Paleta completa de un tema. Todas las pantallas leen de aquí, nunca colores sueltos. */
class Palette(
    val dark: Boolean,
    val bgTop: Int, val bgBottom: Int,
    val card: Int, val line: Int, val shadow: Int,
    val ink: Int, val fill: Int,
    val text: Int, val textSoft: Int,
    val accent: Int, val accentShadow: Int, val onAccent: Int, val accentLine: Int,
    val softBg: Int, val softLine: Int, val inputBg: Int,
    val doodle: Int,
    val ok: Int, val okSoft: Int, val danger: Int, val dangerSoft: Int
)

object Theme {
    const val AUTO = 0
    const val LIGHT = 1
    const val DARK = 2

    private val LIGHT_P = Palette(
        dark = false,
        bgTop = 0xFFF8F6FF.toInt(), bgBottom = 0xFFE9E2FF.toInt(),
        card = 0xFFFFFFFF.toInt(), line = 0xFF1B2433.toInt(), shadow = 0xFFD6C9F7.toInt(),
        ink = 0xFF1B2433.toInt(), fill = 0xFFD6C9F7.toInt(),
        text = 0xFF1B2433.toInt(), textSoft = 0xFF5B6275.toInt(),
        accent = 0xFF7C5CF0.toInt(), accentShadow = 0xFFB9A6F5.toInt(), onAccent = 0xFFFFFFFF.toInt(), accentLine = 0xFF1B2433.toInt(),
        softBg = 0xFFEFEAFF.toInt(), softLine = 0xFF1B2433.toInt(), inputBg = 0xFFF6F3FF.toInt(),
        doodle = 0x80A58BEB.toInt(),
        ok = 0xFF1F8A4C.toInt(), okSoft = 0xFFDDF5E6.toInt(), danger = 0xFFD92D3A.toInt(), dangerSoft = 0xFFFFE1E3.toInt()
    )

    private val DARK_P = Palette(
        dark = true,
        bgTop = 0xFF15141F.toInt(), bgBottom = 0xFF0B0B13.toInt(),
        card = 0xFF1C1B2C.toInt(), line = 0xFF3A3862.toInt(), shadow = 0xFF25233E.toInt(),
        ink = 0xFFE9E5FF.toInt(), fill = 0xFF7C5CF0.toInt(),
        text = 0xFFF3F1FF.toInt(), textSoft = 0xFFA9A5C4.toInt(),
        accent = 0xFF8B6CFF.toInt(), accentShadow = 0xFF4B3DA8.toInt(), onAccent = 0xFFFFFFFF.toInt(), accentLine = 0xFF1A1440.toInt(),
        softBg = 0xFF24223A.toInt(), softLine = 0xFFA99BFF.toInt(), inputBg = 0xFF13121E.toInt(),
        doodle = 0x667C6BD6.toInt(),
        ok = 0xFF4ADE80.toInt(), okSoft = 0xFF16352A.toInt(), danger = 0xFFFF7B84.toInt(), dangerSoft = 0xFF3F1F27.toInt()
    )

    private const val PREFS = "pp_theme"
    private const val KEY = "mode"

    fun saved(ctx: Context): Int = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, AUTO)
    fun save(ctx: Context, mode: Int) { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, mode).apply() }

    fun isDark(ctx: Context): Boolean = when (saved(ctx)) {
        LIGHT -> false
        DARK -> true
        else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    fun palette(ctx: Context): Palette = if (isDark(ctx)) DARK_P else LIGHT_P
}

/** Iconos (cada uno son dos capas: contorno + relleno lavanda desplazado). */
enum class Ic(val ink: Int, val fill: Int?) {
    MIC(R.drawable.ic_mic_ink, R.drawable.ic_mic_fill),
    CAMERA(R.drawable.ic_camera_ink, R.drawable.ic_camera_fill),
    CHAT(R.drawable.ic_chat_ink, R.drawable.ic_chat_fill),
    PAUSE(R.drawable.ic_pause_ink, R.drawable.ic_pause_fill),
    PLAY(R.drawable.ic_play_ink, R.drawable.ic_play_fill),
    WINDOW(R.drawable.ic_window_ink, R.drawable.ic_window_fill),
    CLOSE(R.drawable.ic_close_ink, R.drawable.ic_close_fill),
    KEY(R.drawable.ic_key_ink, R.drawable.ic_key_fill),
    CLAPPER(R.drawable.ic_clapper_ink, R.drawable.ic_clapper_fill),
    CAT(R.drawable.ic_cat_ink, R.drawable.ic_cat_fill),
    BLOCK(R.drawable.ic_block_ink, R.drawable.ic_block_fill),
    HEART(R.drawable.ic_heart_ink, R.drawable.ic_heart_fill),
    SEND(R.drawable.ic_send_ink, R.drawable.ic_send_fill),
    BOOKMARK(R.drawable.ic_bookmark_ink, R.drawable.ic_bookmark_fill),
    LOGO(R.drawable.ic_logo_ink, R.drawable.ic_logo_fill),
    SUN(R.drawable.ic_sun_ink, R.drawable.ic_sun_fill),
    MOON(R.drawable.ic_moon_ink, R.drawable.ic_moon_fill),
    SLASH(R.drawable.ic_slash_ink, null),
    GRIP(R.drawable.ic_grip_ink, null)
}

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
