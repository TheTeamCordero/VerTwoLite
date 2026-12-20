package com.parejaplay.net

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.parejaplay.domain.SyncChannel
import org.webrtc.*
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

open class SdpAdapter : SdpObserver {
    override fun onCreateSuccess(d: SessionDescription?) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(e: String?) {}
    override fun onSetFailure(e: String?) {}
}

/** Conexión directa entre las dos parejas: audio, video ligero y canal de datos (chat/sync). */
class WebRtcPeer(private val ctx: Context) : SyncChannel {
    private val main = Handler(Looper.getMainLooper())
    private val egl = EglBase.create()
    val eglContext: EglBase.Context get() = egl.eglBaseContext

    private val factory: PeerConnectionFactory
    private val audioTrack: AudioTrack
    private val videoSource: VideoSource
    private val videoTrack: VideoTrack
    private var capturer: CameraVideoCapturer? = null
    private var helper: SurfaceTextureHelper? = null

    private var pc: PeerConnection? = null
    private var dc: DataChannel? = null
    private var onMsg: ((String, String) -> Unit)? = null
    private var gatherCb: (() -> Unit)? = null
    private val stateListeners = CopyOnWriteArrayList<(String) -> Unit>()
    var onRemoteVideo: ((VideoTrack) -> Unit)? = null
    @Volatile var connected = false

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext).createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        audioTrack = factory.createAudioTrack("a0", factory.createAudioSource(MediaConstraints()))
        videoSource = factory.createVideoSource(false)
        videoTrack = factory.createVideoTrack("v0", videoSource)
        videoTrack.setEnabled(false) // cámara apagada por defecto = menos datos
    }

    fun addStateListener(l: (String) -> Unit) { stateListeners.add(l) }
    fun removeStateListener(l: (String) -> Unit) { stateListeners.remove(l) }
    private fun notifyState(s: String) = main.post { stateListeners.forEach { it(s) } }

    override fun setOnMessage(l: (String, String) -> Unit) { onMsg = l }

    override fun send(type: String, payload: String) {
        val d = dc ?: return
        if (d.state() != DataChannel.State.OPEN) return
        d.send(DataChannel.Buffer(ByteBuffer.wrap("$type|$payload".toByteArray()), false))
    }

    fun setMic(on: Boolean) { audioTrack.setEnabled(on) }

    fun setCamera(on: Boolean) {
        if (on) {
            if (capturer == null) {
                val en = Camera2Enumerator(ctx)
                val name = en.deviceNames.firstOrNull { en.isFrontFacing(it) }
                    ?: en.deviceNames.firstOrNull() ?: return
                val c = en.createCapturer(name, null)
                helper = SurfaceTextureHelper.create("cap", egl.eglBaseContext)
                c.initialize(helper, ctx, videoSource.capturerObserver)
                c.startCapture(320, 240, 15) // 240p, 15 fps: poco internet
                capturer = c
            }
        } else {
            try { capturer?.stopCapture() } catch (e: Exception) {}
            capturer?.dispose(); helper?.dispose()
            capturer = null; helper = null
        }
        videoTrack.setEnabled(on)
    }

    // ---- Señalización manual (códigos por WhatsApp, sin servidor) ----

    fun createOffer(cb: (String) -> Unit) {
        close()
        val p = newPc(); pc = p
        dc = p.createDataChannel("sync", DataChannel.Init()).also { attach(it) }
        p.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(d: SessionDescription?) {
                gather(cb); p.setLocalDescription(SdpAdapter(), d)
            }
        }, MediaConstraints())
    }

    fun acceptOffer(code: String, cb: (String) -> Unit) {
        val offer = SessionCode.decode(code)
        close()
        val p = newPc(); pc = p
        p.setRemoteDescription(object : SdpAdapter() {
            override fun onSetSuccess() {
                p.createAnswer(object : SdpAdapter() {
                    override fun onCreateSuccess(d: SessionDescription?) {
                        gather(cb); p.setLocalDescription(SdpAdapter(), d)
                    }
                }, MediaConstraints())
            }
        }, offer)
    }

    fun acceptAnswer(code: String) {
        pc?.setRemoteDescription(SdpAdapter(), SessionCode.decode(code))
    }

    private fun gather(cb: (String) -> Unit) {
        var done = false
        val fire = {
            if (!done) { done = true; pc?.localDescription?.let { cb(SessionCode.encode(it)) } }
        }
        gatherCb = fire
        main.postDelayed({ fire() }, 6000)
    }

    private fun newPc(): PeerConnection {
        val cfg = PeerConnection.RTCConfiguration(
            listOf(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
            )
        ).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }

        val p = factory.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {
                when (s) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> { connected = true; main.post { limitBitrate() }; notifyState("connected") }
                    PeerConnection.IceConnectionState.DISCONNECTED -> notifyState("lost")
                    PeerConnection.IceConnectionState.FAILED -> notifyState("failed")
                    else -> {}
                }
            }
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {
                if (s == PeerConnection.IceGatheringState.COMPLETE) main.post { gatherCb?.invoke() }
            }
            override fun onIceCandidate(c: IceCandidate?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onDataChannel(ch: DataChannel?) { ch?.let { dc = it; attach(it) } }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) {
                val t = r?.track()
                if (t is VideoTrack) main.post { onRemoteVideo?.invoke(t) }
            }
        })!!
        p.addTrack(audioTrack, listOf("s"))
        p.addTrack(videoTrack, listOf("s"))
        return p
    }

    private fun limitBitrate() {
        try {
            pc?.senders?.forEach { s ->
                val t = s.track() ?: return@forEach
                val params = s.parameters
                val max = if (t.kind() == "video") 150_000 else 32_000
                params.encodings.forEach { it.maxBitrateBps = max }
                s.setParameters(params)
            }
        } catch (e: Exception) {}
    }

    private fun attach(ch: DataChannel) {
        ch.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(p: Long) {}
            override fun onStateChange() {}
            override fun onMessage(b: DataChannel.Buffer?) {
                b ?: return
                val bytes = ByteArray(b.data.remaining()); b.data.get(bytes)
                val s = String(bytes); val i = s.indexOf('|')
                if (i < 0) return
                main.post { onMsg?.invoke(s.substring(0, i), s.substring(i + 1)) }
            }
        })
    }

    fun close() {
        setCamera(false); setMic(true)
        dc?.close(); dc = null
        pc?.close(); pc?.dispose(); pc = null
        gatherCb = null; connected = false
    }
}
