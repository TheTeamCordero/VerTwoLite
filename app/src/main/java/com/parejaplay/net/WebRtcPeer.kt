package com.parejaplay.net

import android.content.Context
import android.media.AudioAttributes
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import com.parejaplay.domain.Handshake
import com.parejaplay.domain.LinkState
import com.parejaplay.domain.Protocol
import com.parejaplay.domain.ShareQuality
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

/** Conexión directa entre las dos parejas: audio, cámara, pantalla y canal de datos (chat/sync). */
class WebRtcPeer(private val ctx: Context) : CallSession, ScreenShare, Handshake {
    private val main = Handler(Looper.getMainLooper())
    private val egl = EglBase.create()
    override val eglContext: EglBase.Context get() = egl.eglBaseContext

    private val mixer = ScreenAudioMixer()
    private val factory: PeerConnectionFactory
    private val audioTrack: AudioTrack
    private val videoSource: VideoSource
    private val videoTrack: VideoTrack
    private val screenSource: VideoSource
    private val screenTrack: VideoTrack
    private val camera: CameraSource
    @Volatile private var audioHook = false

    private var pc: PeerConnection? = null
    private var dc: DataChannel? = null
    private var onMsg: ((String, String) -> Unit)? = null
    @Volatile private var gatherCb: (() -> Unit)? = null
    @Volatile private var gatherTimeout: Runnable? = null
    @Volatile private var generation = 0
    @Volatile private var up = false
    @Volatile private var micOn = true
    @Volatile private var remoteAudio: AudioTrack? = null
    @Volatile private var playbackGain = 3.0
    @Volatile private var screenBitrate = 700_000
    @Volatile private var audioBitrate = 32_000
    private var localSink: VideoSink? = null
    private var localScreenSink: VideoSink? = null
    private val stateListeners = CopyOnWriteArrayList<(LinkState) -> Unit>()

    // pantalla compartida
    private var screenCapturer: ScreenCaptureSource? = null
    private var screenHelper: SurfaceTextureHelper? = null
    private var projectionRef: MediaProjection? = null
    private var screenFps = 15
    @Volatile private var shareOn = false

    override var onRemoteVideo: ((VideoTrack) -> Unit)? = null
    override var onChannelOpen: (() -> Unit)? = null
    override var onRemoteScreen: ((VideoTrack) -> Unit)? = null
    override var onScreenShareStopped: (() -> Unit)? = null
    override val connected: Boolean get() = up
    override val sharing: Boolean get() = shareOn
    override val screenAudioSupported: Boolean get() = audioHook

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions()
        )
        // La voz de la pareja sale como "multimedia" (altavoz y botones de volumen normales),
        // no como llamada telefónica (auricular, volumen aparte y muy bajo).
        val admBuilder = JavaAudioDeviceModule.builder(ctx.applicationContext)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        audioHook = installMixerHook(admBuilder)
        val adm = admBuilder.createAudioDeviceModule()
        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        audioTrack = factory.createAudioTrack("a0", factory.createAudioSource(MediaConstraints()))
        videoSource = factory.createVideoSource(false)
        videoTrack = factory.createVideoTrack(CAMERA_ID, videoSource)
        videoTrack.setEnabled(false) // cámara apagada por defecto = menos datos
        screenSource = factory.createVideoSource(true)
        screenTrack = factory.createVideoTrack(SCREEN_ID, screenSource)
        screenTrack.setEnabled(false)
        camera = CameraSource(ctx.applicationContext, egl, videoSource.capturerObserver)
    }

    /**
     * Engancha el mezclador al audio del micrófono. Se hace por reflexión a propósito: si esta versión de WebRTC
     * no trae ese gancho, la app compila igual y simplemente transmite la pantalla sin sonido.
     */
    private fun installMixerHook(builder: JavaAudioDeviceModule.Builder): Boolean {
        return try {
            val cbClass = Class.forName("org.webrtc.audio.JavaAudioDeviceModule\$AudioBufferCallback")
            val handler = InvocationHandler { _, method, args ->
                when (method.name) {
                    "onBuffer" -> {
                        val a = args ?: arrayOf<Any?>()
                        var buf: ByteBuffer? = null
                        val ints = ArrayList<Int>()
                        var stamp = 0L
                        for (x in a) {
                            if (x is ByteBuffer) buf = x
                            else if (x is Int) ints.add(x)
                            else if (x is Long) stamp = x
                        }
                        // orden de los enteros: formato, canales, frecuencia, bytes leídos
                        if (buf != null && ints.size >= 4) {
                            try { mixer.mix(buf, ints[3], ints[2], ints[1]) } catch (e: Exception) { }
                        }
                        stamp
                    }
                    "hashCode" -> 0
                    "equals" -> false
                    else -> null
                }
            }
            val proxy = Proxy.newProxyInstance(cbClass.classLoader, arrayOf(cbClass), handler)
            builder.javaClass.getMethod("setAudioBufferCallback", cbClass).invoke(builder, proxy)
            true
        } catch (e: Throwable) {
            false
        }
    }

    // ---- Estado del enlace ----

    override fun addStateListener(l: (LinkState) -> Unit) { stateListeners.addIfAbsent(l) }
    override fun removeStateListener(l: (LinkState) -> Unit) { stateListeners.remove(l) }

    private fun notifyState(s: LinkState) {
        main.post { stateListeners.forEach { it(s) } }
    }

    // ---- Mensajes (chat, sincronía, cámara, micrófono, corazón…) ----

    override fun setOnMessage(l: (String, String) -> Unit) { onMsg = l }

    override fun send(type: String, payload: String) {
        val d = dc ?: return
        if (d.state() != DataChannel.State.OPEN) return
        val bytes = Protocol.encode(type, payload.take(Protocol.MAX_PAYLOAD)).toByteArray()
        d.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
    }

    private fun attach(ch: DataChannel) {
        ch.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(p: Long) {}
            override fun onStateChange() {
                if (ch.state() == DataChannel.State.OPEN) main.post { onChannelOpen?.invoke() }
            }
            override fun onMessage(b: DataChannel.Buffer?) {
                b ?: return
                val bytes = ByteArray(b.data.remaining())
                b.data.get(bytes)
                val msg = Protocol.decode(String(bytes)) ?: return
                main.post { onMsg?.invoke(msg.first, msg.second) }
            }
        })
    }

    // ---- Medios locales ----

    override fun setMic(on: Boolean) {
        micOn = on
        mixer.micMuted = !on
        // Mientras se comparte el sonido de la pantalla la pista debe seguir viva; el silencio lo aplica el mezclador.
        audioTrack.setEnabled(on || mixer.active)
    }

    override fun setPlaybackGain(gain: Double) {
        playbackGain = gain.coerceIn(0.0, 10.0)
        remoteAudio?.setVolume(playbackGain)
    }

    override fun setLocalPreview(sink: VideoSink?) {
        localSink?.let { videoTrack.removeSink(it) }
        localSink = sink
        sink?.let { videoTrack.addSink(it) }
    }

    override fun setLocalScreenPreview(sink: VideoSink?) {
        localScreenSink?.let { screenTrack.removeSink(it) }
        localScreenSink = sink
        sink?.let { screenTrack.addSink(it) }
    }

    override fun setCamera(on: Boolean): Boolean {
        val active = if (on) camera.start() else { camera.stop(); false }
        videoTrack.setEnabled(active)
        return active
    }

    // ---- Pantalla compartida ----

    override fun startScreenShare(
        projection: MediaProjection, width: Int, height: Int, dpi: Int, quality: ShareQuality, withAudio: Boolean
    ): Boolean {
        if (shareOn) return true
        try {
            val cap = ScreenCaptureSource(projection, dpi) {
                main.post {
                    if (shareOn) {
                        stopScreenShare()
                        onScreenShareStopped?.invoke()
                    }
                }
            }
            val h = SurfaceTextureHelper.create("screen", egl.eglBaseContext)
            screenHelper = h
            screenCapturer = cap
            projectionRef = projection
            cap.initialize(h, ctx.applicationContext, screenSource.capturerObserver)
            screenFps = quality.fps
            cap.startCapture(width, height, quality.fps)
            screenTrack.setEnabled(true)
            screenBitrate = quality.bitrate
            if (withAudio && audioHook && mixer.start(projection)) {
                mixer.micMuted = !micOn
                audioTrack.setEnabled(true)
                audioBitrate = 64_000
            }
            shareOn = true
            main.post { applyBitrates() }
            return true
        } catch (e: Exception) {
            stopScreenShare()
            return false
        }
    }

    override fun resizeScreenShare(width: Int, height: Int) {
        screenCapturer?.changeCaptureFormat(width, height, screenFps)
    }

    override fun stopScreenShare() {
        if (!shareOn && screenCapturer == null) return
        shareOn = false
        try { screenCapturer?.stopCapture() } catch (e: Exception) { }
        screenCapturer = null
        try { screenHelper?.dispose() } catch (e: Exception) { }
        screenHelper = null
        try { projectionRef?.stop() } catch (e: Exception) { }
        projectionRef = null
        mixer.stop()
        audioBitrate = 32_000
        audioTrack.setEnabled(micOn)
        screenTrack.setEnabled(false)
        main.post { applyBitrates() }
    }

    override fun setScreenAudioGain(gain: Float) {
        mixer.gain = gain.coerceIn(0f, 3f)
    }

    // ---- Señalización (el intercambio de textos lo hace RoomCoordinator) ----

    /** Observador de SDP que avisa del fallo en vez de ignorarlo. */
    private open inner class FailAwareSdp : SdpObserver {
        override fun onCreateSuccess(d: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(e: String?) { notifyState(LinkState.FAILED) }
        override fun onSetFailure(e: String?) { notifyState(LinkState.FAILED) }
    }

    override fun createOffer(cb: (String) -> Unit) {
        close()
        val p = newPc()
        pc = p
        dc = p.createDataChannel("sync", DataChannel.Init())?.also { attach(it) }
        p.createOffer(object : FailAwareSdp() {
            override fun onCreateSuccess(d: SessionDescription?) {
                gather(cb)
                p.setLocalDescription(FailAwareSdp(), d)
            }
        }, MediaConstraints())
    }

    override fun acceptOffer(code: String, cb: (String) -> Unit) {
        val offer = SessionCode.decode(code)
        close()
        val p = newPc()
        pc = p
        p.setRemoteDescription(object : FailAwareSdp() {
            override fun onSetSuccess() {
                p.createAnswer(object : FailAwareSdp() {
                    override fun onCreateSuccess(d: SessionDescription?) {
                        gather(cb)
                        p.setLocalDescription(FailAwareSdp(), d)
                    }
                }, MediaConstraints())
            }
        }, offer)
    }

    override fun acceptAnswer(code: String) {
        pc?.setRemoteDescription(FailAwareSdp(), SessionCode.decode(code))
    }

    /** Espera a que termine de reunir candidatos ICE (máx. 6 s) y entrega el código completo. */
    private fun gather(cb: (String) -> Unit) {
        cancelGather()
        var done = false
        val fire: () -> Unit = {
            if (!done) {
                done = true
                cancelGather()
                pc?.localDescription?.let { cb(SessionCode.encode(it)) }
            }
        }
        val timeout = Runnable { fire() }
        gatherCb = fire
        gatherTimeout = timeout
        main.postDelayed(timeout, GATHER_TIMEOUT_MS)
    }

    private fun cancelGather() {
        gatherTimeout?.let { main.removeCallbacks(it) }
        gatherTimeout = null
        gatherCb = null
    }

    private fun newPc(): PeerConnection {
        val gen = ++generation
        val cfg = PeerConnection.RTCConfiguration(
            listOf(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
            )
        ).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }

        val p = factory.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {
                if (gen != generation) return // evento de una conexión anterior
                when (s) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        up = true
                        main.post { applyBitrates() }
                        notifyState(LinkState.CONNECTED)
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> notifyState(LinkState.LOST)
                    PeerConnection.IceConnectionState.FAILED -> { up = false; notifyState(LinkState.FAILED) }
                    else -> {}
                }
            }
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {
                if (gen == generation && s == PeerConnection.IceGatheringState.COMPLETE) main.post { gatherCb?.invoke() }
            }
            override fun onIceCandidate(c: IceCandidate?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onDataChannel(ch: DataChannel?) {
                if (gen != generation) return
                ch?.let { dc = it; attach(it) }
            }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) {
                if (gen != generation) return
                val t = r?.track()
                if (t is VideoTrack) {
                    // Cada lado manda dos videos: la cámara y la pantalla; se distinguen por el nombre de la pista.
                    if (t.id() == SCREEN_ID) main.post { onRemoteScreen?.invoke(t) }
                    else main.post { onRemoteVideo?.invoke(t) }
                }
                if (t is AudioTrack) { remoteAudio = t; t.setVolume(playbackGain) }
            }
        })!!
        p.addTrack(audioTrack, listOf("s"))
        p.addTrack(videoTrack, listOf("s"))
        p.addTrack(screenTrack, listOf("s"))
        return p
    }

    /** Topes de datos: cámara 150 kbps, voz 32 kbps (64 si se comparte sonido) y pantalla según la calidad elegida. */
    private fun applyBitrates() {
        try {
            pc?.senders?.forEach { s ->
                val t = s.track() ?: return@forEach
                val params = s.parameters
                val max = when {
                    t.kind() == "audio" -> audioBitrate
                    t.id() == SCREEN_ID -> screenBitrate
                    else -> 150_000
                }
                params.encodings.forEach { it.maxBitrateBps = max }
                s.setParameters(params)
            }
        } catch (e: Exception) { }
    }

    override fun close() {
        cancelGather()
        generation++
        stopScreenShare()
        camera.stop()
        videoTrack.setEnabled(false)
        micOn = true
        mixer.micMuted = false
        audioTrack.setEnabled(true)
        remoteAudio = null
        try { dc?.close(); dc?.dispose() } catch (e: Exception) { }
        dc = null
        try { pc?.close(); pc?.dispose() } catch (e: Exception) { }
        pc = null
        up = false
    }

    private companion object {
        const val GATHER_TIMEOUT_MS = 6000L
        const val CAMERA_ID = "v0"
        const val SCREEN_ID = "v1"
    }
}
