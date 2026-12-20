package com.parejaplay.ui

import android.content.Context
import android.os.VibrationEffect
import android.os.VibratorManager

/** Vibración corta; si el aparato no vibra, no hace nada. */
class Haptics(ctx: Context) {
    private val vibrator = ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator

    fun pulse(ms: Long) {
        try {
            vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) { }
    }
}
