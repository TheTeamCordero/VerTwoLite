package com.parejaplay

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import com.parejaplay.audio.Sound
import com.parejaplay.audio.SoundEffectManager
import com.parejaplay.data.SettingsStore
import com.parejaplay.domain.LinkState
import com.parejaplay.domain.PlaybackSync
import com.parejaplay.domain.Protocol
import com.parejaplay.domain.ShareQuality
import com.parejaplay.domain.UserSettings
import com.parejaplay.media.MediaKeyPlayerControl
import com.parejaplay.sync.ManualCountdownSync
import com.parejaplay.ui.OverlayController

/** Servicio en primer plano: mantiene micrófono, cámara, pantalla compartida y la burbuja vivos sobre la app de video. */
class CallService : Service() {
    private var overlay: OverlayController? = null
    private var sync: PlaybackSync? = null
    private var notif: Notification? = null
    private var fx: SoundEffectManager? = null
    private var settings = UserSettings()
    private var store: SettingsStore? = null
    private var settingsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var sizeWatcher: ComponentCallbacks? = null
    private var joined = false
    private var leaving = false
    private val h = Handler(Looper.getMainLooper())

    private val stateL: (LinkState) -> Unit = { s ->
        when (s) {
            LinkState.CONNECTED -> {
                if (!joined) { joined = true; fx?.play(Sound.JOIN) }
                overlay?.show()
                overlay?.setLink(true)
            }
            LinkState.LOST -> overlay?.setLink(false)
            LinkState.FAILED -> leave("Se perdió la conexión con tu pareja")
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!startAsForeground()) { stopSelf(); return }

        val st = SettingsStore(this)
        store = st
        settings = st.load()
        val sfx = SoundEffectManager(this) { st.load().fx.gain }
        fx = sfx

        val peer = (application as App).peer
        val ov = OverlayController(this, peer, sfx, settings, { hangup() }, { want -> if (want) requestShare() else stopSharing() })
        val sy: PlaybackSync = ManualCountdownSync(peer, ov, MediaKeyPlayerControl(this) { st.load().controlPlayer })
        ov.sync = sy
        overlay = ov
        sync = sy

        peer.onRemoteVideo = { ov.onRemoteVideo(it) }
        peer.onRemoteScreen = { ov.onRemoteScreen(it) }
        peer.onScreenShareStopped = { stopSharing() }
        peer.onChannelOpen = { ov.resendState() }
        peer.setOnMessage { type, payload ->
            when (type) {
                Protocol.CHAT -> ov.onChat(payload)
                Protocol.SYNC -> sy.onRemote(payload)
                Protocol.CAM -> ov.onRemoteCam(payload == "1")
                Protocol.MIC -> ov.onRemoteMic(payload == "1")
                Protocol.SHARE -> ov.onRemoteShare(payload == "1")
                Protocol.HEART -> ov.onHeart()
                Protocol.BYE -> leave("Tu pareja terminó la llamada")
                else -> Unit
            }
        }
        peer.addStateListener(stateL)
        // Cambios de ajustes en vivo (por ejemplo el tamaño de la burbuja)
        settingsListener = st.observe {
            settings = st.load()
            overlay?.applySettings(settings)
        }
        if (peer.connected) {
            ov.show(); ov.setLink(true)
            if (!joined) { joined = true; sfx.play(Sound.JOIN) }
        }
    }

    // ---------------- Primer plano ----------------

    /** La cámara solo se declara si el permiso está concedido; la proyección de pantalla solo mientras se transmite. */
    private fun foregroundType(projection: Boolean): Int {
        var t = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        if (projection) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        return t
    }

    private fun promote(projection: Boolean): Boolean {
        val n = notif ?: return false
        return try {
            startForeground(NOTIF_ID, n, foregroundType(projection))
            true
        } catch (e: Exception) {
            false
        }
    }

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
        notif = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Cine en Pareja activo")
            .setContentText("Toca para abrir")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_delete), "Terminar", stop).build())
            .build()
        if (promote(false)) return true
        Toast.makeText(this, "No se pudo iniciar: revisa los permisos de micrófono y cámara", Toast.LENGTH_LONG).show()
        return false
    }

    // ---------------- Colgar ----------------

    /** Cuelga yo: le aviso a mi pareja y suena la despedida en los dos celulares. */
    private fun hangup() {
        if (leaving) return
        (application as App).peerIfCreated?.send(Protocol.BYE, "1")
        leave(null)
    }

    private fun leave(msg: String?) {
        if (leaving) return
        leaving = true
        fx?.play(Sound.LEAVE)
        if (msg != null) Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        h.postDelayed({ stopSelf() }, 700)
    }

    // ---------------- Pantalla compartida ----------------

    /** El botón de la burbuja pide empezar: primero hay que pasar por el permiso del sistema (pantalla transparente). */
    private fun requestShare() {
        try {
            startActivity(Intent(this, ScreenShareActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo abrir el permiso para compartir la pantalla", Toast.LENGTH_LONG).show()
        }
    }

    private fun captureSize(q: ShareQuality): Pair<Int, Int> {
        val b = getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        val longest = maxOf(b.width(), b.height()).toFloat()
        val k = minOf(1f, q.longEdge / longest)
        val w = (b.width() * k).toInt() / 2 * 2
        val hh = (b.height() * k).toInt() / 2 * 2
        return Pair(maxOf(w, 2), maxOf(hh, 2))
    }

    @Suppress("DEPRECATION")
    private fun intentExtra(i: Intent): Intent? = i.getParcelableExtra<Intent>(EXTRA_DATA)

    private fun startSharing(code: Int, data: Intent?) {
        val ov = overlay ?: return
        if (data == null || code != Activity.RESULT_OK) return
        val peer = (application as App).peer
        if (peer.sharing) return
        // Android 14+: el servicio debe declarar el tipo "pantalla" ANTES de crear la proyección.
        if (!promote(true)) {
            Toast.makeText(this, "No se pudo compartir la pantalla", Toast.LENGTH_LONG).show()
            return
        }
        val projection = try {
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
        } catch (e: Exception) {
            null
        }
        if (projection == null) {
            promote(false)
            Toast.makeText(this, "No se pudo compartir la pantalla", Toast.LENGTH_LONG).show()
            return
        }
        val q = settings.quality
        val size = captureSize(q)
        val ok = peer.startScreenShare(projection, size.first, size.second, resources.displayMetrics.densityDpi, q, settings.shareAudio)
        if (!ok) {
            try { projection.stop() } catch (e: Exception) { }
            promote(false)
            Toast.makeText(this, "No se pudo compartir la pantalla", Toast.LENGTH_LONG).show()
            return
        }
        ov.setSharing(true)
        peer.send(Protocol.SHARE, "1")
        if (settings.shareAudio && !peer.screenAudioActive) {
            Toast.makeText(this, "Se comparte la pantalla sin sonido: el celular o la app que usas no permiten capturarlo", Toast.LENGTH_LONG).show()
        }
        watchRotation()
    }

    private fun stopSharing() {
        val peer = (application as App).peerIfCreated ?: return
        if (peer.sharing) peer.stopScreenShare()
        unwatchRotation()
        overlay?.setSharing(false)
        peer.send(Protocol.SHARE, "0")
        promote(false)
    }

    /** Si giras el celular mientras transmites, la imagen se reajusta al nuevo tamaño. */
    private fun watchRotation() {
        if (sizeWatcher != null) return
        val cb = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                val peer = (application as App).peerIfCreated ?: return
                if (peer.sharing) {
                    val s = captureSize(settings.quality)
                    peer.resizeScreenShare(s.first, s.second)
                }
            }
            override fun onLowMemory() {}
        }
        registerComponentCallbacks(cb)
        sizeWatcher = cb
    }

    private fun unwatchRotation() {
        sizeWatcher?.let { try { unregisterComponentCallbacks(it) } catch (e: Exception) { } }
        sizeWatcher = null
    }

    // ---------------- Ciclo de vida ----------------

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val i = intent ?: return START_NOT_STICKY
        when (i.action) {
            ACTION_STOP, ACTION_HANGUP -> hangup()
            ACTION_SHARE -> startSharing(i.getIntExtra(EXTRA_CODE, 0), intentExtra(i))
            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        unwatchRotation()
        settingsListener?.let { store?.stopObserving(it) }
        settingsListener = null
        sync?.cancel(); sync = null
        overlay?.dismiss(); overlay = null
        (application as App).peerIfCreated?.let { peer ->
            peer.removeStateListener(stateL)
            peer.onRemoteVideo = null
            peer.onRemoteScreen = null
            peer.onScreenShareStopped = null
            peer.onChannelOpen = null
            peer.setOnMessage { _, _ -> }
            peer.close() // también detiene la pantalla compartida y su audio
        }
        fx?.release(); fx = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "STOP"
        const val ACTION_HANGUP = "HANGUP"
        const val ACTION_SHARE = "SHARE"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL = "call"
        private const val NOTIF_ID = 1
    }
}
