package com.parejaplay.net

import android.media.projection.MediaProjection
import com.parejaplay.domain.ShareQuality
import org.webrtc.VideoTrack

/** Transmisión de la pantalla del celular a la pareja. */
interface ScreenShare {
    val sharing: Boolean
    /** false si esta versión de WebRTC no permite mezclar el sonido de la pantalla. */
    val screenAudioSupported: Boolean
    /** La pareja empezó a transmitir: llega su pista de video. */
    var onRemoteScreen: ((VideoTrack) -> Unit)?
    /** La transmisión se cortó sola (el sistema o el usuario la detuvo desde fuera de la app). */
    var onScreenShareStopped: (() -> Unit)?

    fun startScreenShare(projection: MediaProjection, width: Int, height: Int, dpi: Int, quality: ShareQuality, withAudio: Boolean): Boolean
    fun resizeScreenShare(width: Int, height: Int)
    fun stopScreenShare()

    /** Lo que pide el receptor: cuánto se oye el sonido de la pantalla frente a la voz (0 a 2). */
    fun setScreenAudioGain(gain: Float)
}
