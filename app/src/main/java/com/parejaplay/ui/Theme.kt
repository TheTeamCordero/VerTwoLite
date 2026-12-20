package com.parejaplay.ui

import android.content.Context
import android.content.res.Configuration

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
