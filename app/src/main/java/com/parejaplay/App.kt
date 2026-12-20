package com.parejaplay

import android.app.Application
import com.parejaplay.net.NtfySignaling
import com.parejaplay.net.RoomCoordinator
import com.parejaplay.net.WebRtcPeer

/**
 * Raíz de composición. WebRTC pesa (motor nativo + memoria), así que NO se crea al abrir la app:
 * solo cuando empieza una sesión. Se accede siempre desde el hilo principal.
 */
class App : Application() {
    private var peerRef: WebRtcPeer? = null
    private var coordRef: RoomCoordinator? = null

    val peer: WebRtcPeer
        get() = peerRef ?: WebRtcPeer(this).also { peerRef = it }

    val peerIfCreated: WebRtcPeer? get() = peerRef

    val coordinator: RoomCoordinator
        get() = coordRef ?: RoomCoordinator(peer, peer, NtfySignaling()).also { coordRef = it }

    val coordinatorIfCreated: RoomCoordinator? get() = coordRef
}
