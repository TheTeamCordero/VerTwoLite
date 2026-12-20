package com.parejaplay.ui

import android.content.Context
import android.graphics.Outline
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
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.parejaplay.domain.PlaybackSync
import com.parejaplay.domain.SyncUi
import com.parejaplay.net.WebRtcPeer
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import kotlin.math.abs

/** Burbuja flotante + panel de videollamada (cámara con esquinas redondeadas, controles, chat, pausa/play sincronizado). */
class OverlayController(
    private val ctx: Context,
    private val peer: WebRtcPeer,
    private val onStop: () -> Unit
) : SyncUi {
    var sync: PlaybackSync? = null

    private val p = Theme.palette(ctx)
    private val ui = Ui(ctx, p)
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val h = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = ui.dp(v)

    private data class Msg(val mine: Boolean, val text: String, val at: Long = System.currentTimeMillis())

    // --- Burbuja ---
    private val bubbleBg = ui.raised(p.card, p.line, 0f, p.accentShadow, 2.5f, 4, oval = true)
    private val bubbleFace = bubbleBg.getDrawable(1) as GradientDrawable
    private val bubbleLogo = ui.iconView(Ic.CAT, 38)
    private val bubbleNum = ui.tv("", 22f, 0xFFFFFFFF.toInt(), 800).apply { visibility = View.GONE }
    private val badge = View(ctx).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.accent); setStroke(dp(2), p.card) }
        visibility = View.GONE
    }
    private val bubble = FrameLayout(ctx).apply {
        background = bubbleBg
        setPadding(0, 0, dp(4), dp(4))
        addView(bubbleLogo, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER))
        addView(bubbleNum, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(badge, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP or Gravity.END).apply { topMargin = dp(2); rightMargin = dp(6) })
        layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply { gravity = Gravity.END }
    }

    // --- Panel ---
    private val panel = LinearLayout(ctx)
    private val scaleBox = ScaleBox(ctx)
    private val host = FrameLayout(ctx)
    private val prefs = ctx.getSharedPreferences("pp_overlay", Context.MODE_PRIVATE)
    private var winScale = prefs.getFloat("scale", 1f).coerceIn(0.55f, 1.5f)
    private val banner = ui.tv("", 14f, p.text, 800)
    private val statusDot = View(ctx)
    private val statusText = ui.tv("Conectados", 11f, p.textSoft, 600, center = false)
    private val videoTile = FrameLayout(ctx)
    private val video = SurfaceViewRenderer(ctx)
    private val placeholder = LinearLayout(ctx)
    private val chatLog = LinearLayout(ctx)
    private val chatRow = LinearLayout(ctx)
    private val input = EditText(ctx)
    private val root = LinearLayout(ctx)
    private val msgs = ArrayDeque<Msg>()
    private var track: VideoTrack? = null
    private var shown = false
    private var micOn = true
    private var camOn = false

    private lateinit var btnMic: Ui.IconBtn
    private lateinit var btnCam: Ui.IconBtn
    private lateinit var btnChat: Ui.IconBtn

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.END; x = dp(8); y = dp(120) }

    private fun roundOutline(radiusDp: Int) = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(radiusDp).toFloat()) }
    }

    private fun setOff(b: Ui.IconBtn, off: Boolean) {
        b.face.setColor(if (off) p.dangerSoft else p.softBg)
    }

    init {
        val tileRadius = 22

        // Cámara de la pareja: esquinas redondeadas + borde
        video.init(peer.eglContext, null)
        video.setMirror(false)
        video.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        video.setZOrderMediaOverlay(true)
        video.clipToOutline = true
        video.outlineProvider = roundOutline(tileRadius)
        video.visibility = View.GONE

        placeholder.apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = dp(tileRadius).toFloat(); setColor(p.softBg) }
            addView(ui.iconView(Ic.CAT, 64))
            addView(ui.tv("Cámara apagada", 12f, p.textSoft, 600).apply { setPadding(0, dp(8), 0, 0) })
        }

        val nameChip = ui.tv("Tu pareja", 11f, 0xFFFFFFFF.toInt(), 700).apply {
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(0x99000000.toInt()) }
            setPadding(dp(10), dp(5), dp(10), dp(5))
        }

        videoTile.apply {
            clipToOutline = true
            outlineProvider = roundOutline(tileRadius)
            addView(placeholder, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(video, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(nameChip, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.BOTTOM).apply { setMargins(dp(10), 0, 0, dp(10)) })
            foreground = GradientDrawable().apply { cornerRadius = dp(tileRadius).toFloat(); setStroke(dp(2), p.line); setColor(0) }
        }

        // Cabecera
        statusDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.ok) }
        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.tv("Cine en Pareja", 14f, p.text, 800, center = false))
            val st = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, 0) }
            st.addView(statusDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(5) })
            st.addView(statusText)
            addView(st)
        }
        val btnHeart = ui.iconButton(Ic.HEART, 36, "Enviar un corazón") { sendHeart() }
        val btnHide = ui.iconButton(Ic.WINDOW, 36, "Ocultar panel") { togglePanel() }
        val btnClose = ui.iconButton(Ic.CLOSE, 36, "Terminar sesión") { onStop() }
        btnClose.face.setColor(p.dangerSoft)
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(ui.logoView(32), LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(8) })
            addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(btnHeart.root); addView(btnHide.root, LinearLayout.LayoutParams(dp(39), dp(39)).apply { leftMargin = dp(4) })
            addView(btnClose.root, LinearLayout.LayoutParams(dp(39), dp(39)).apply { leftMargin = dp(4) })
        }

        // Aviso de cuenta regresiva
        banner.apply {
            visibility = View.GONE; setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        // Chat
        chatLog.apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        input.apply {
            hint = "Escribe un mensaje"; textSize = 14f; setTextColor(p.text); setHintTextColor(p.textSoft)
            typeface = ui.font(500)
            inputType = InputType.TYPE_CLASS_TEXT; maxLines = 1; isSingleLine = true
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(p.inputBg); setStroke(dp(2), p.line) }
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val btnSend = ui.iconButton(Ic.SEND, 40, "Enviar") { sendChat() }
        chatRow.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            addView(input, LinearLayout.LayoutParams(0, dp(42), 1f))
            addView(btnSend.root, LinearLayout.LayoutParams(dp(43), dp(43)).apply { leftMargin = dp(8) })
        }

        // Barra de controles
        btnMic = ui.iconButton(Ic.MIC, 46, "Micrófono") {
            micOn = !micOn; peer.setMic(micOn)
            btnMic.slash.visibility = if (micOn) View.GONE else View.VISIBLE; setOff(btnMic, !micOn)
        }
        btnCam = ui.iconButton(Ic.BLOCK, 46, "Cámara") {
            camOn = !camOn; peer.setCamera(camOn); peer.send("CAM", if (camOn) "1" else "0")
            btnCam.image.setImageDrawable(ui.icon(if (camOn) Ic.CAMERA else Ic.BLOCK)); setOff(btnCam, !camOn)
        }
        setOff(btnCam, true)
        btnChat = ui.iconButton(Ic.CHAT, 46, "Chat") { toggleChat() }
        val btnPause = ui.iconButton(Ic.PAUSE, 46, "Pausar a la vez") { sync?.request("PAUSE") }
        val btnPlay = ui.iconButton(Ic.PLAY, 46, "Reanudar a la vez") { sync?.request("PLAY") }

        fun slot(b: Ui.IconBtn) = FrameLayout(ctx).apply {
            addView(b.root, FrameLayout.LayoutParams(dp(49), dp(49), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
        }
        val divider = View(ctx).apply { setBackgroundColor(p.line and 0x00FFFFFF or 0x55000000) }
        val dock = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(slot(btnMic)); addView(slot(btnCam)); addView(slot(btnChat))
            addView(divider, LinearLayout.LayoutParams(dp(2), dp(28)).apply { setMargins(dp(2), 0, dp(2), 0) })
            addView(slot(btnPause)); addView(slot(btnPlay))
        }

        val off = 5
        panel.apply {
            orientation = LinearLayout.VERTICAL
            background = ui.raised(p.card, p.line, 28f, p.shadow, 2.5f, off)
            setPadding(dp(14), dp(14), dp(14 + off), dp(14 + off))
            layoutParams = FrameLayout.LayoutParams(dp(322), FrameLayout.LayoutParams.WRAP_CONTENT)
            addView(header)
            addView(banner, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            addView(videoTile, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(176)).apply { topMargin = dp(12) })
            addView(chatLog, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            addView(chatRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            addView(dock, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        }

        root.apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            addView(bubble); addView(scaleBox)
        }

        // Ventana redimensionable: arrastra el tirador de la esquina inferior izquierda
        val grip = ui.iconView(Ic.GRIP, 18, p.textSoft).apply {
            contentDescription = "Cambiar tamaño"
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        host.addView(panel)
        host.addView(grip, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.BOTTOM or Gravity.START).apply { leftMargin = dp(2); bottomMargin = dp(1) })
        scaleBox.addView(host)
        scaleBox.scale = winScale
        scaleBox.visibility = View.GONE
        grip.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var s0 = 1f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; s0 = winScale }
                    MotionEvent.ACTION_MOVE -> {
                        val d = ((sx - e.rawX) + (e.rawY - sy)) / 2f
                        winScale = (s0 + d / dp(322)).coerceIn(0.55f, 1.5f)
                        scaleBox.scale = winScale
                        if (shown) wm.updateViewLayout(root, lp)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> prefs.edit().putFloat("scale", winScale).apply()
                }
                return true
            }
        })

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
        val open = scaleBox.visibility != View.VISIBLE
        scaleBox.visibility = if (open) View.VISIBLE else View.GONE
        panel.visibility = View.VISIBLE
        if (open) badge.visibility = View.GONE
        else { chatRow.visibility = View.GONE; clearChat(); setFocusable(false) }
    }

    private fun toggleChat() {
        val open = chatRow.visibility != View.VISIBLE
        chatRow.visibility = if (open) View.VISIBLE else View.GONE
        setFocusable(open)
        if (open) input.requestFocus() else clearChat()
    }

    private fun setFocusable(f: Boolean) {
        lp.flags = if (f) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (shown) wm.updateViewLayout(root, lp)
    }

    private fun sendChat() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText(""); addMsg(true, t); peer.send("CHAT", t)
    }

    private fun addMsg(mine: Boolean, t: String) {
        msgs.addLast(Msg(mine, t)); while (msgs.size > 3) msgs.removeFirst()
        h.removeCallbacks(prune); h.postDelayed(prune, 1000)
        renderChat()
    }

    private val lifeMs: Long = 7000L

    /** Quita los mensajes viejos para que no tapen la película. */
    private val prune: Runnable = Runnable { pruneTick() }

    private fun pruneTick() {
        val now = System.currentTimeMillis()
        msgs.removeAll { now - it.at >= lifeMs }
        renderChat()
        if (msgs.isNotEmpty()) h.postDelayed(prune, 1000)
    }

    private fun clearChat() { h.removeCallbacks(prune); msgs.clear(); renderChat() }

    private fun renderChat() {
        chatLog.removeAllViews()
        if (msgs.isEmpty()) { chatLog.visibility = View.GONE; return }
        msgs.forEach { m ->
            val b = ui.tv(m.text, 13f, if (m.mine) p.onAccent else p.text, 500, center = false).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat(); setColor(if (m.mine) p.accent else p.softBg)
                    if (!m.mine) setStroke(dp(1), p.line)
                }
                setPadding(dp(12), dp(7), dp(12), dp(7)); maxWidth = dp(230)
            }
            chatLog.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = if (m.mine) Gravity.END else Gravity.START; topMargin = dp(4)
            })
        }
        chatLog.visibility = View.VISIBLE
    }

    private fun sendHeart() {
        peer.send("HEART", "1")
        flash("Corazón enviado", p.softBg, p.text, 1500)
    }

    private fun flash(text: String, bg: Int, fg: Int, ms: Long) {
        banner.text = text; banner.setTextColor(fg)
        banner.background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(bg) }
        banner.visibility = View.VISIBLE
        h.removeCallbacks(hideBanner); h.postDelayed(hideBanner, ms)
    }

    private val hideBanner: Runnable = Runnable { banner.visibility = View.GONE }

    fun onChat(text: String) {
        addMsg(false, text)
        if (scaleBox.visibility != View.VISIBLE) { badge.visibility = View.VISIBLE; vibrate(60) }
    }

    fun onHeart() {
        if (scaleBox.visibility != View.VISIBLE) badge.visibility = View.VISIBLE
        flash("Tu pareja te envió un corazón", p.softBg, p.text, 2500); vibrate(120)
    }

    fun onRemoteCam(on: Boolean) {
        video.visibility = if (on) View.VISIBLE else View.GONE
        placeholder.visibility = if (on) View.GONE else View.VISIBLE
    }

    fun onRemoteVideo(t: VideoTrack) { track?.removeSink(video); track = t; t.addSink(video) }

    private fun setBubble(num: String?, color: Int?) {
        bubbleNum.visibility = if (num == null) View.GONE else View.VISIBLE
        bubbleLogo.visibility = if (num == null) View.VISIBLE else View.GONE
        bubbleNum.text = num ?: ""
        bubbleFace.setColor(color ?: p.card)
    }

    override fun showCountdown(action: String, n: Int) {
        val pause = action == "PAUSE"
        flash((if (pause) "Pausa en " else "Play en ") + n, if (pause) p.dangerSoft else p.okSoft, if (pause) p.danger else p.ok, 1500)
        setBubble(n.toString(), if (pause) 0xFFD92D3A.toInt() else 0xFF1F8A4C.toInt())
        vibrate(40)
    }

    override fun showGo(action: String) {
        val pause = action == "PAUSE"
        flash(if (pause) "¡Pausa ya!" else "¡Play ya!", if (pause) p.dangerSoft else p.okSoft, if (pause) p.danger else p.ok, 2500)
        setBubble("¡YA!", if (pause) 0xFFD92D3A.toInt() else 0xFF1F8A4C.toInt())
        bubbleNum.textSize = 14f; vibrate(300)
        h.postDelayed({ setBubble(null, null); bubbleNum.textSize = 22f }, 2500)
    }

    private fun vibrate(ms: Long) {
        try {
            val v = (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) {}
    }
}
