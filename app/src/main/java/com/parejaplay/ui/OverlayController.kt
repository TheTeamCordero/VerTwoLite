package com.parejaplay.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.VibratorManager
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.parejaplay.domain.PlaybackSync
import com.parejaplay.domain.SyncUi
import com.parejaplay.net.WebRtcPeer
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import kotlin.math.abs

/** Burbuja flotante + panel (micrófono, cámara, chat, pausa/play, ocultar). */
class OverlayController(
    private val ctx: Context,
    private val peer: WebRtcPeer,
    private val onStop: () -> Unit
) : SyncUi {
    var sync: PlaybackSync? = null

    private companion object {
        val IDLE = intArrayOf(0xFF3A5BD9.toInt(), 0xFF8E3FD1.toInt())
        val RED = intArrayOf(0xFFE53935.toInt(), 0xFFB71C1C.toInt())
        val GREEN = intArrayOf(0xFF43A047.toInt(), 0xFF1B5E20.toInt())
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val h = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private val bubbleBg = GradientDrawable(GradientDrawable.Orientation.TL_BR, IDLE).apply { shape = GradientDrawable.OVAL }
    private val bubble = TextView(ctx).apply {
        text = "🎬"; textSize = 20f; gravity = Gravity.CENTER
        setTextColor(Color.WHITE); background = bubbleBg
        layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
    }
    private val panel = LinearLayout(ctx)
    private val status = TextView(ctx)
    private val video = SurfaceViewRenderer(ctx)
    private val log = TextView(ctx)
    private val chatBox = LinearLayout(ctx)
    private val input = EditText(ctx)
    private val root = LinearLayout(ctx)
    private val lines = ArrayDeque<String>()
    private var track: VideoTrack? = null
    private var shown = false
    private var micOn = true
    private var camOn = false

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.END; x = dp(8); y = dp(120) }

    private fun btn(t: String, f: (TextView) -> Unit) = TextView(ctx).apply {
        text = t; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        setOnClickListener { f(this) }
    }

    init {
        video.init(peer.eglContext, null)
        video.setMirror(false)
        video.visibility = View.GONE
        video.layoutParams = LinearLayout.LayoutParams(dp(160), dp(120)).apply { gravity = Gravity.CENTER_HORIZONTAL }

        status.apply { setTextColor(Color.YELLOW); textSize = 14f; gravity = Gravity.CENTER; visibility = View.GONE }
        log.apply { setTextColor(Color.WHITE); textSize = 12f }

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btn("🎤") { micOn = !micOn; peer.setMic(micOn); it.text = if (micOn) "🎤" else "🔇" })
            addView(btn("🚫") {
                camOn = !camOn; peer.setCamera(camOn); peer.send("CAM", if (camOn) "1" else "0")
                it.text = if (camOn) "📷" else "🚫"
            })
            addView(btn("💬") { toggleChat() })
            addView(btn("⏸") { sync?.request("PAUSE") })
            addView(btn("▶") { sync?.request("PLAY") })
            addView(btn("➖") { togglePanel() })
            addView(btn("✕") { onStop() })
        }

        input.apply {
            hint = "Mensaje"; textSize = 14f; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT; maxLines = 1
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(0x33FFFFFF) }
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        chatBox.apply {
            orientation = LinearLayout.HORIZONTAL; visibility = View.GONE
            addView(input)
            addView(btn("➤") { sendChat() }.apply { layoutParams = LinearLayout.LayoutParams(dp(44), dp(40)) })
        }

        panel.apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(0xF01B1A4B.toInt()) }
            layoutParams = LinearLayout.LayoutParams(dp(300), LinearLayout.LayoutParams.WRAP_CONTENT)
            addView(status); addView(video); addView(row); addView(chatBox); addView(log)
        }

        root.apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            addView(bubble); addView(panel)
        }

        bubble.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - sx; val dy = e.rawY - sy
                        if (abs(dx) > 12 || abs(dy) > 12) moved = true
                        if (moved) { lp.x = (ox - dx).toInt(); lp.y = (oy + dy).toInt(); wm.updateViewLayout(root, lp) }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) togglePanel()
                }
                return true
            }
        })
    }

    fun show() { if (!shown) { wm.addView(root, lp); shown = true } }

    fun dismiss() {
        h.removeCallbacksAndMessages(null)
        if (shown) { wm.removeView(root); shown = false }
        track?.removeSink(video); track = null
        video.release()
    }

    private fun togglePanel() {
        val open = panel.visibility != View.VISIBLE
        panel.visibility = if (open) View.VISIBLE else View.GONE
        if (open) bubble.text = "🎬" else { chatBox.visibility = View.GONE; setFocusable(false) }
    }

    private fun toggleChat() {
        val open = chatBox.visibility != View.VISIBLE
        chatBox.visibility = if (open) View.VISIBLE else View.GONE
        setFocusable(open)
        if (open) input.requestFocus()
    }

    private fun setFocusable(f: Boolean) {
        lp.flags = if (f) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (shown) wm.updateViewLayout(root, lp)
    }

    private fun sendChat() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText(""); addLine("Yo: $t"); peer.send("CHAT", t)
    }

    private fun addLine(s: String) {
        lines.addLast(s); while (lines.size > 5) lines.removeFirst()
        log.text = lines.joinToString("\n")
    }

    fun onChat(text: String) {
        addLine("Pareja: $text")
        if (panel.visibility != View.VISIBLE) { bubble.text = "💬"; vibrate(60) }
    }

    fun onRemoteCam(on: Boolean) { video.visibility = if (on) View.VISIBLE else View.GONE }

    fun onRemoteVideo(t: VideoTrack) { track?.removeSink(video); track = t; t.addSink(video) }

    override fun showCountdown(action: String, n: Int) {
        val pause = action == "PAUSE"
        status.text = (if (pause) "⏸ PAUSA en " else "▶ PLAY en ") + n
        status.visibility = View.VISIBLE
        bubble.text = n.toString(); bubbleBg.colors = if (pause) RED else GREEN
        vibrate(40)
    }

    override fun showGo(action: String) {
        status.text = if (action == "PAUSE") "⏸ ¡PAUSA YA!" else "▶ ¡PLAY YA!"
        bubble.text = "¡YA!"; vibrate(300)
        h.postDelayed({
            status.visibility = View.GONE; bubble.text = "🎬"; bubbleBg.colors = IDLE
        }, 2500)
    }

    private fun vibrate(ms: Long) {
        try {
            val v = (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) {}
    }
}
