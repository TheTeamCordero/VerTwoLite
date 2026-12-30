package com.parejaplay.net

import android.media.projection.MediaProjection
import com.parejaplay.domain.ShareQuality
import org.webrtc.VideoTrack

/** Transmisión de la pantalla del celular a la pareja. */
interface ScreenShare {
    val sharing: Boolean
    /** false si el celular no dejó capturar el sonido (por ejemplo, algunas apps lo bloquean). */
    val screenAudioActive: Boolean
    /** La pareja empezó a transmitir: llega su pista de video. */
    var onRemoteScreen: ((VideoTrack) -> Unit)?
    /** La transmisión se cortó sola (el sistema o el usuario la detuvo desde fuera de la app). */
    var onScreenShareStopped: (() -> Unit)?

    fun startScreenShare(projection: MediaProjection, width: Int, height: Int, dpi: Int, quality: ShareQuality, withAudio: Boolean): Boolean
    fun resizeScreenShare(width: Int, height: Int)
    fun stopScreenShare()
}
