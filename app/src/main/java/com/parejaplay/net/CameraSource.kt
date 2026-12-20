package com.parejaplay.net

import android.content.Context
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.CapturerObserver
import org.webrtc.EglBase
import org.webrtc.SurfaceTextureHelper

/** Ciclo de vida de la cámara frontal. 240p a 15 fps: poco CPU, poca batería y poco internet. */
class CameraSource(
    private val ctx: Context,
    private val egl: EglBase,
    private val observer: CapturerObserver
) {
    private var capturer: CameraVideoCapturer? = null
    private var helper: SurfaceTextureHelper? = null

    /** Enciende la cámara. Devuelve false si no hay cámara o falló al abrirla. */
    fun start(): Boolean {
        if (capturer != null) return true
        try {
            val en = Camera2Enumerator(ctx)
            val name = en.deviceNames.firstOrNull { en.isFrontFacing(it) }
                ?: en.deviceNames.firstOrNull()
                ?: return false
            val c = en.createCapturer(name, null) ?: return false
            capturer = c
            val h = SurfaceTextureHelper.create("cap", egl.eglBaseContext)
            helper = h
            c.initialize(h, ctx, observer)
            c.startCapture(WIDTH, HEIGHT, FPS)
            return true
        } catch (e: Exception) {
            stop()
            return false
        }
    }

    fun stop() {
        try { capturer?.stopCapture() } catch (e: Exception) { }
        try { capturer?.dispose() } catch (e: Exception) { }
        try { helper?.dispose() } catch (e: Exception) { }
        capturer = null
        helper = null
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 240
        const val FPS = 15
    }
}
