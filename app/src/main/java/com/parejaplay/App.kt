package com.parejaplay

import android.app.Application
import com.parejaplay.net.WebRtcPeer

class App : Application() {
    val peer: WebRtcPeer by lazy { WebRtcPeer(this) }
}
