package com.parejaplay.net

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.view.Surface
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer

/**
 * Captura de pantalla para WebRTC. Se escribe aquí (en vez de usar la clase de WebRTC) porque en Android 14+
 * el permiso de captura solo se puede usar una vez, y la misma proyección tiene que servir para video y para audio.
 */
class ScreenCaptureSource(
    private val projection: MediaProjection,
    private val dpi: Int,
    private val onProjectionStopped: () -> Unit
) : VideoCapturer {
    private var helper: SurfaceTextureHelper? = null
    private var observer: CapturerObserver? = null
    private var display: VirtualDisplay? = null
    @Volatile private var surface: Surface? = null
    @Volatile private var stopped = false
    private var width = 0
    private var height = 0

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { onProjectionStopped() }
    }

    override fun initialize(h: SurfaceTextureHelper?, ctx: Context?, obs: CapturerObserver?) {
        helper = h
        observer = obs
    }

    override fun startCapture(w: Int, h: Int, fps: Int) {
        width = w
        height = h
        projection.registerCallback(callback, Handler(Looper.getMainLooper()))
        createDisplay()
        helper?.startListening { frame -> observer?.onFrameCaptured(frame) }
        observer?.onCapturerStarted(true)
    }

    private fun createDisplay() {
        val hp = helper ?: return
        hp.setTextureSize(width, height)
        val sf = Surface(hp.surfaceTexture)
        surface = sf
        display = projection.createVirtualDisplay(
            "pp-screen", width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            sf, null, null
        )
    }

    override fun stopCapture() {
        stopped = true
        helper?.stopListening()
        display?.release()
        display = null
        surface?.release()
        surface = null
        try { projection.unregisterCallback(callback) } catch (e: Exception) { }
        observer?.onCapturerStopped()
    }

    override fun changeCaptureFormat(w: Int, h: Int, fps: Int) {
        width = w
        height = h
        val hp = helper ?: return
        val d = display ?: return
        // Android 14+: una MediaProjection solo admite UN createVirtualDisplay. Se redimensiona el existente.
        hp.handler.post {
            if (stopped) return@post
            try {
                val old = surface
                hp.setTextureSize(w, h)
                d.resize(w, h, dpi)
                val ns = Surface(hp.surfaceTexture)
                d.surface = ns
                surface = ns
                old?.release()
            } catch (e: Exception) {
                onProjectionStopped()
            }
        }
    }

    override fun dispose() {}

    override fun isScreencast(): Boolean = true
}
