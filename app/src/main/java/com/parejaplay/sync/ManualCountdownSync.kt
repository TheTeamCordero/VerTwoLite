package com.parejaplay.sync

import android.os.Handler
import android.os.Looper
import com.parejaplay.domain.PlayAction
import com.parejaplay.domain.PlaybackSync
import com.parejaplay.domain.PlayerControl
import com.parejaplay.domain.Protocol
import com.parejaplay.domain.SyncChannel
import com.parejaplay.domain.SyncUi

/**
 * Avisa a la pareja y ambos hacen cuenta regresiva 3-2-1; al llegar a cero cada celular pausa o reanuda su propio
 * reproductor, así que quedan sincronizados.
 */
class ManualCountdownSync(
    private val channel: SyncChannel,
    private val ui: SyncUi,
    private val player: PlayerControl
) : PlaybackSync {
    private val h = Handler(Looper.getMainLooper())

    override fun request(action: String) {
        if (!PlayAction.isValid(action)) return
        channel.send(Protocol.SYNC, action)
        start(action)
    }

    override fun onRemote(action: String) {
        if (PlayAction.isValid(action)) start(action)
    }

    override fun cancel() = h.removeCallbacksAndMessages(null)

    private fun start(action: String) {
        h.removeCallbacksAndMessages(null)
        for (i in 3 downTo 1) h.postDelayed({ ui.showCountdown(action, i) }, (3 - i) * 1000L)
        h.postDelayed({ ui.showGo(action); player.perform(action) }, 3000L)
    }
}
