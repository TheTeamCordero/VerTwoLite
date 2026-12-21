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
    fun close()
}
