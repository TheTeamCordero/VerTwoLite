package com.parejaplay.data

import android.content.Context
import android.content.SharedPreferences
import com.parejaplay.domain.BubbleSize
import com.parejaplay.domain.FxVolume
import com.parejaplay.domain.Level
import com.parejaplay.domain.ShareQuality
import com.parejaplay.domain.UserSettings

/** Guarda y lee los ajustes del usuario. Quien quiera enterarse de cambios en vivo se registra con observe(). */
class SettingsStore(ctx: Context) {
    private val sp: SharedPreferences = ctx.applicationContext.getSharedPreferences("pp_settings", Context.MODE_PRIVATE)

    fun load(): UserSettings {
        val d = UserSettings()
        return UserSettings(
            bubble = BubbleSize.values().getOrElse(sp.getInt("bubble", d.bubble.ordinal)) { d.bubble },
            quality = ShareQuality.values().getOrElse(sp.getInt("quality", d.quality.ordinal)) { d.quality },
            shareAudio = sp.getBoolean("shareAudio", d.shareAudio),
            fx = FxVolume.values().getOrElse(sp.getInt("fx", d.fx.ordinal)) { d.fx },
            voiceLevel = Level.values().getOrElse(sp.getInt("voice", d.voiceLevel.ordinal)) { d.voiceLevel },
            screenLevel = Level.values().getOrElse(sp.getInt("screen", d.screenLevel.ordinal)) { d.screenLevel },
            controlPlayer = sp.getBoolean("controlPlayer", d.controlPlayer)
        )
    }

    fun save(s: UserSettings) {
        sp.edit()
            .putInt("bubble", s.bubble.ordinal)
            .putInt("quality", s.quality.ordinal)
            .putBoolean("shareAudio", s.shareAudio)
            .putInt("fx", s.fx.ordinal)
            .putInt("voice", s.voiceLevel.ordinal)
            .putInt("screen", s.screenLevel.ordinal)
            .putBoolean("controlPlayer", s.controlPlayer)
            .apply()
    }

    /** Devuelve el listener: hay que guardarlo en una variable (SharedPreferences solo lo guarda con referencia débil). */
    fun observe(onChange: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
        sp.registerOnSharedPreferenceChangeListener(l)
        return l
    }

    fun stopObserving(l: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.unregisterOnSharedPreferenceChangeListener(l)
    }
}
