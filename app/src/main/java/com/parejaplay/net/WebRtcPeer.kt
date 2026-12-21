package com.parejaplay.net

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import com.parejaplay.domain.Handshake
import com.parejaplay.domain.LinkState
import com.parejaplay.domain.Protocol
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

/** Conexión directa entre las dos parejas: audio, video ligero y canal de datos (chat/sync). */
class WebRtcPeer(private val ctx: Context) : CallSession, Handshake {
    private val main = Handler(Looper.getMainLooper())
    private val egl = EglBase.create()
    override val eglContext: EglBase.Context get() = egl.eglBaseContext

    private val factory: PeerConnectionFactory
    private val audioTrack: AudioTrack
    private val videoSource: VideoSource
    private val videoTrack: VideoTrack
    private val camera: CameraSource

    private var pc: PeerConnection? = null
    private var dc: DataChannel? = null
    private var onMsg: ((String, String) -> Unit)? = null
    @Volatile private var gatherCb: (() -> Unit)? = null
    @Volatile private var gatherTimeout: Runnable? = null
    @Volatile private var generation = 0
    @Volatile private var up = false
    @Volatile private var remoteAudio: AudioTrack? = null
    @Volatile private var playbackGain = 3.0
    private var localSink: VideoSink? = null
    private val stateListeners = CopyOnWriteArrayList<(LinkState) -> Unit>()

    override var onRemoteVideo: ((VideoTrack) -> Unit)? = null
    override val connected: Boolean get() = up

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
        videoTrack = factory.createVideoTrack("v0", videoSource)
        videoTrack.setEnabled(false) // cámara apagada por defecto = menos datos
        camera = CameraSource(ctx.applicationContext, egl, videoSource.capturerObserver)
    }

    // ---- Estado del enlace ----

    override fun addStateListener(l: (LinkState) -> Unit) { stateListeners.addIfAbsent(l) }
    override fun removeStateListener(l: (LinkState) -> Unit) { stateListeners.remove(l) }

    private fun notifyState(s: LinkState) {
        main.post { stateListeners.forEach { it(s) } }
    }

    // ---- Mensajes (chat, sincronía, cámara, corazón) ----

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
            override fun onStateChange() {}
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

    override fun setMic(on: Boolean) { audioTrack.setEnabled(on) }

    override fun setPlaybackGain(gain: Double) {
        playbackGain = gain.coerceIn(0.0, 10.0)
        remoteAudio?.setVolume(playbackGain)
    }

    override fun setLocalPreview(sink: VideoSink?) {
        localSink?.let { videoTrack.removeSink(it) }
        localSink = sink
        sink?.let { videoTrack.addSink(it) }
    }

    override fun setCamera(on: Boolean): Boolean {
        val active = if (on) camera.start() else { camera.stop(); false }
        videoTrack.setEnabled(active)
        return active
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
                        main.post { limitBitrate() }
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
                val t = r?.track()
                if (gen != generation) return
                if (t is VideoTrack) main.post { onRemoteVideo?.invoke(t) }
                if (t is AudioTrack) { remoteAudio = t; t.setVolume(playbackGain) }
            }
        })!!
        p.addTrack(audioTrack, listOf("s"))
        p.addTrack(videoTrack, listOf("s"))
        return p
    }

    /** Tope de datos: video 150 kbps, audio 32 kbps. */
    private fun limitBitrate() {
        try {
            pc?.senders?.forEach { s ->
                val t = s.track() ?: return@forEach
                val params = s.parameters
                val max = if (t.kind() == "video") 150_000 else 32_000
                params.encodings.forEach { it.maxBitrateBps = max }
                s.setParameters(params)
            }
        } catch (e: Exception) { }
    }

    override fun close() {
        cancelGather()
        generation++
        camera.stop()
        videoTrack.setEnabled(false)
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
    }
}
