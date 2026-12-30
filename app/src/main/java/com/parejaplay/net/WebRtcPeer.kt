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
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

/** Conexión directa entre las dos parejas: voz, cámara, pantalla, sonido de pantalla y canal de mensajes. */
class WebRtcPeer(private val ctx: Context) : CallSession, ScreenShare, Handshake {
    private val main = Handler(Looper.getMainLooper())
    private val egl = EglBase.create()
    override val eglContext: EglBase.Context get() = egl.eglBaseContext

    private val factory: PeerConnectionFactory
    private val audioTrack: AudioTrack
    private val videoSource: VideoSource
    private val videoTrack: VideoTrack
    private val screenSource: VideoSource
    private val screenTrack: VideoTrack
    private val camera: CameraSource

    private var pc: PeerConnection? = null
    private var dc: DataChannel? = null          // mensajes (chat, sincronía, estado)
    private var audioDc: DataChannel? = null     // sonido de la pantalla compartida
    private var onMsg: ((String, String) -> Unit)? = null
    @Volatile private var gatherCb: (() -> Unit)? = null
    @Volatile private var gatherTimeout: Runnable? = null
    @Volatile private var generation = 0
    @Volatile private var up = false
    @Volatile private var remoteAudio: AudioTrack? = null
    @Volatile private var playbackGain = 3.0
    @Volatile private var screenBitrate = 700_000
    @Volatile private var audioSeq = 0
    private var localSink: VideoSink? = null
    private var localScreenSink: VideoSink? = null
    private val stateListeners = CopyOnWriteArrayList<(LinkState) -> Unit>()

    // pantalla compartida
    private var screenCapturer: ScreenCaptureSource? = null
    private var screenHelper: SurfaceTextureHelper? = null
    private var projectionRef: MediaProjection? = null
    private var screenFps = 15
    @Volatile private var shareOn = false
    @Volatile private var shareAudioOn = false
    private val audioSender = ScreenAudioSender { frame -> sendAudio(frame) }
    private val audioPlayer = ScreenAudioPlayer()

    override var onRemoteVideo: ((VideoTrack) -> Unit)? = null
    override var onChannelOpen: (() -> Unit)? = null
    override var onRemoteScreen: ((VideoTrack) -> Unit)? = null
    override var onScreenShareStopped: (() -> Unit)? = null
    override val connected: Boolean get() = up
    override val sharing: Boolean get() = shareOn
    override val screenAudioActive: Boolean get() = shareAudioOn

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions()
        )
        // La voz de la pareja sale como "multimedia" (altavoz y botones de volumen normales),
        // no como llamada telefónica (auricular, volumen aparte y muy bajo).
        val adm = JavaAudioDeviceModule.builder(ctx.applicationContext)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .createAudioDeviceModule()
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
            private var winStart = 0L
            private var winCount = 0
            override fun onBufferedAmountChange(p: Long) {}
            override fun onStateChange() {
                if (ch.state() == DataChannel.State.OPEN) main.post { onChannelOpen?.invoke() }
            }
            override fun onMessage(b: DataChannel.Buffer?) {
                b ?: return
                if (b.binary) return
                // Límite contra inundación: la pareja no puede mandar más de 60 mensajes por segundo.
                val now = System.nanoTime() / 1_000_000L
                if (now - winStart > 1000L) { winStart = now; winCount = 0 }
                winCount++
                if (winCount > MAX_MSGS_PER_SEC) return
                if (b.data.remaining() > Protocol.MAX_PAYLOAD + 16) return
                val bytes = ByteArray(b.data.remaining())
                b.data.get(bytes)
                val msg = Protocol.decode(String(bytes)) ?: return
                main.post { onMsg?.invoke(msg.first, msg.second) }
            }
        })
    }

    private fun attachAudio(ch: DataChannel) {
        ch.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(p: Long) {}
            override fun onStateChange() {}
            override fun onMessage(b: DataChannel.Buffer?) {
                b ?: return
                if (!b.binary) return
                val n = b.data.remaining()
                if (n < 4 || n > 4096) return
                val bytes = ByteArray(n)
                b.data.get(bytes)
                audioPlayer.feed(bytes)
            }
        })
    }

    /** Envía un trozo del sonido de la pantalla; si el canal va atrasado se descarta (mejor perder un trozo que ir con retraso). */
    private fun sendAudio(frame: ByteArray) {
        val d = audioDc ?: return
        if (d.state() != DataChannel.State.OPEN || d.bufferedAmount() > 65536L) return
        val seq = audioSeq
        audioSeq = (seq + 1) and 0xFFFF
        val out = ByteArray(frame.size + 2)
        out[0] = (seq shr 8).toByte()
        out[1] = seq.toByte()
        System.arraycopy(frame, 0, out, 2, frame.size)
        d.send(DataChannel.Buffer(ByteBuffer.wrap(out), true))
    }

    // ---- Medios locales ----

    override fun setMic(on: Boolean) { audioTrack.setEnabled(on) }

    override fun setPlaybackGain(gain: Double) {
        playbackGain = gain.coerceIn(0.0, 10.0)
        remoteAudio?.setVolume(playbackGain)
    }

    override fun setScreenPlaybackGain(gain: Float) {
        audioPlayer.gain = gain.coerceIn(0f, 4f)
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
            audioSeq = 0
            shareAudioOn = withAudio && audioSender.start(projection)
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
        shareAudioOn = false
        audioSender.stop()
        try { screenCapturer?.stopCapture() } catch (e: Exception) { }
        screenCapturer = null
        try { screenHelper?.dispose() } catch (e: Exception) { }
        screenHelper = null
        try { projectionRef?.stop() } catch (e: Exception) { }
        projectionRef = null
        screenTrack.setEnabled(false)
        main.post { applyBitrates() }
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
        dc = p.createDataChannel(SYNC_LABEL, DataChannel.Init())?.also { attach(it) }
        val audioInit = DataChannel.Init()
        audioInit.ordered = false      // el sonido no espera a los trozos perdidos
        audioInit.maxRetransmits = 0
        audioDc = p.createDataChannel(AUDIO_LABEL, audioInit)?.also { attachAudio(it) }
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
        // Cada lado manda dos videos (cámara y pantalla). Llegan en el mismo orden en que se agregaron.
        val videoSeen = intArrayOf(0)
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
                if (gen != generation || ch == null) return
                if (ch.label() == AUDIO_LABEL) { audioDc = ch; attachAudio(ch) }
                else { dc = ch; attach(ch) }
            }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) {
                if (gen != generation) return
                val t = r?.track()
                if (t is VideoTrack) {
                    // Se reconoce por el nombre de la pista; si el nombre no viene, por el orden (primero cámara, luego pantalla).
                    val idx = videoSeen[0]
                    videoSeen[0] = idx + 1
                    val isScreen = when (t.id()) {
                        SCREEN_ID -> true
                        CAMERA_ID -> false
                        else -> idx >= 1
                    }
                    if (isScreen) main.post { onRemoteScreen?.invoke(t) }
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

    /** Topes de datos: cámara 150 kbps, voz 32 kbps y pantalla según la calidad elegida. */
    private fun applyBitrates() {
        try {
            pc?.senders?.forEach { s ->
                val t = s.track() ?: return@forEach
                val params = s.parameters
                val max = when {
                    t.kind() == "audio" -> 32_000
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
        audioPlayer.stop()
        camera.stop()
        videoTrack.setEnabled(false)
        audioTrack.setEnabled(true)
        remoteAudio = null
        try { dc?.close(); dc?.dispose() } catch (e: Exception) { }
        dc = null
        try { audioDc?.close(); audioDc?.dispose() } catch (e: Exception) { }
        audioDc = null
        try { pc?.close(); pc?.dispose() } catch (e: Exception) { }
        pc = null
        up = false
    }

    private companion object {
        const val GATHER_TIMEOUT_MS = 6000L
        const val CAMERA_ID = "v0"
        const val SCREEN_ID = "v1"
        const val SYNC_LABEL = "sync"
        const val AUDIO_LABEL = "audio"
        const val MAX_MSGS_PER_SEC = 60
    }
}
