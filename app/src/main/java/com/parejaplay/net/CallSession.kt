package com.parejaplay.net

import com.parejaplay.domain.CallControls
import com.parejaplay.domain.LinkStateSource
import com.parejaplay.domain.SyncChannel
import org.webrtc.EglBase
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

/** Lo que necesitan el servicio y la burbuja de una llamada, sin conocer la clase concreta de WebRTC. */
interface CallSession : SyncChannel, CallControls, LinkStateSource {
    val eglContext: EglBase.Context
    var onRemoteVideo: ((VideoTrack) -> Unit)?
    /** Muestra tu propia cámara en pantalla (null la quita). */
    fun setLocalPreview(sink: VideoSink?)
    /** Muestra tu propia pantalla transmitida (null la quita). */
    fun setLocalScreenPreview(sink: VideoSink?)
    /** Se abrió el canal de mensajes: es el momento de reenviar el estado (micrófono, cámara, pantalla). */
    var onChannelOpen: (() -> Unit)?
    fun close()
}
