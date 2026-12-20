package com.parejaplay

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import com.parejaplay.domain.PlaybackSync
import com.parejaplay.sync.ManualCountdownSync
import com.parejaplay.ui.OverlayController

/** Servicio en primer plano: mantiene micrófono, cámara y la burbuja vivos sobre Claro video. */
class CallService : Service() {
    private var overlay: OverlayController? = null
    private val stateL: (String) -> Unit = { s -> if (s == "connected") overlay?.show() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("call", "Sesión de cine", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CallService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "call")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Cine en Pareja activo")
            .setContentText("Toca para abrir")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_delete), "Terminar", stop).build())
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)

        val peer = (application as App).peer
        val ov = OverlayController(this, peer) { stopSelf() }
        val sync: PlaybackSync = ManualCountdownSync(peer, ov)
        ov.sync = sync
        overlay = ov
        peer.onRemoteVideo = { ov.onRemoteVideo(it) }
        peer.setOnMessage { type, payload ->
            when (type) {
                "CHAT" -> ov.onChat(payload)
                "SYNC" -> sync.onRemote(payload)
                "CAM" -> ov.onRemoteCam(payload == "1")
                "HEART" -> ov.onHeart()
            }
        }
        peer.addStateListener(stateL)
        if (peer.connected) ov.show()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val peer = (application as App).peer
        peer.removeStateListener(stateL)
        peer.onRemoteVideo = null
        overlay?.dismiss(); overlay = null
        peer.close()
        super.onDestroy()
    }
}
