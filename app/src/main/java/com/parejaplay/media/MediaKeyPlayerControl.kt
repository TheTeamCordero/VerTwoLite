package com.parejaplay.media

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import com.parejaplay.domain.PlayAction
import com.parejaplay.domain.PlayerControl

/**
 * Manda la tecla "pausa" o "play" de los audífonos/multimedia al reproductor activo del celular
 * (YouTube, reproductor de la galería, etc.). Si ninguna app de video tiene una sesión activa, no pasa nada.
 */
class MediaKeyPlayerControl(ctx: Context, private val enabled: () -> Boolean) : PlayerControl {
    private val audio = ctx.getSystemService(AudioManager::class.java)

    override fun perform(action: String) {
        if (!enabled()) return
        val code = when (action) {
            PlayAction.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            PlayAction.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            else -> return
        }
        try {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        } catch (e: Exception) { }
    }
}
