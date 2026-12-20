package com.parejaplay

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import android.widget.Toast
import com.parejaplay.domain.LinkState
import com.parejaplay.domain.PlaybackSync
import com.parejaplay.domain.Protocol
import com.parejaplay.net.CallSession
import com.parejaplay.sync.ManualCountdownSync
import com.parejaplay.ui.OverlayController

/** Servicio en primer plano: mantiene micrófono, cámara y la burbuja vivos sobre la app de video. */
class CallService : Service() {
    private var overlay: OverlayController? = null
    private var sync: PlaybackSync? = null

    private val stateL: (LinkState) -> Unit = { s ->
        when (s) {
            LinkState.CONNECTED -> { overlay?.show(); overlay?.setLink(true) }
            LinkState.LOST -> overlay?.setLink(false)
            LinkState.FAILED -> {
                Toast.makeText(this, "Se perdió la conexión con tu pareja", Toast.LENGTH_LONG).show()
                stopSelf()
            }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!startAsForeground()) { stopSelf(); return }

        val peer: CallSession = (application as App).peer
        val ov = OverlayController(this, peer) { stopSelf() }
        val sy: PlaybackSync = ManualCountdownSync(peer, ov)
        ov.sync = sy
        overlay = ov
        sync = sy
        peer.onRemoteVideo = { ov.onRemoteVideo(it) }
        peer.setOnMessage { type, payload ->
            when (type) {
                Protocol.CHAT -> ov.onChat(payload)
                Protocol.SYNC -> sy.onRemote(payload)
                Protocol.CAM -> ov.onRemoteCam(payload == "1")
                Protocol.HEART -> ov.onHeart()
                else -> Unit
            }
        }
        peer.addStateListener(stateL)
        if (peer.connected) { ov.show(); ov.setLink(true) }
    }

    /** Notificación obligatoria + tipo de servicio. La cámara solo se declara si el permiso está concedido. */
    private fun startAsForeground(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sesión de cine", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CallService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Cine en Pareja activo")
            .setContentText("Toca para abrir")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_delete), "Terminar", stop).build())
            .build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        return try {
            startForeground(NOTIF_ID, n, type)
            true
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo iniciar: revisa los permisos de micrófono y cámara", Toast.LENGTH_LONG).show()
            false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        sync?.cancel(); sync = null
        overlay?.dismiss(); overlay = null
        (application as App).peerIfCreated?.let { peer ->
            peer.removeStateListener(stateL)
            peer.onRemoteVideo = null
            peer.setOnMessage { _, _ -> }
            peer.close()
        }
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "call"
        const val ACTION_STOP = "STOP"
        const val NOTIF_ID = 1
    }
}
