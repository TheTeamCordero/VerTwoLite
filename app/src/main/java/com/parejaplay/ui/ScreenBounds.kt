package com.parejaplay.ui

import android.view.WindowManager

/** Tamaño actual de la pantalla (se actualiza solo al rotar). */
class ScreenBounds(private val wm: WindowManager) {
    val width: Int get() = wm.currentWindowMetrics.bounds.width()
    val height: Int get() = wm.currentWindowMetrics.bounds.height()
}
