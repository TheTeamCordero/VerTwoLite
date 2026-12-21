package com.parejaplay.ui

import android.Manifest
import android.content.ComponentCallbacks
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Toast
import com.parejaplay.domain.PlayAction
import com.parejaplay.domain.PlaybackSync
import com.parejaplay.domain.Protocol
import com.parejaplay.domain.SyncUi
import com.parejaplay.net.CallSession
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import kotlin.math.abs

/**
 * Burbuja flotante + panel de videollamada (cámara con esquinas redondeadas, controles, chat, pausa/play sincronizado).
 * Solo se ocupa de la ventana flotante: la lógica de red vive en CallSession y la de chat en ChatBuffer.
 */
class OverlayController(
    private val ctx: Context,
    private val peer: CallSession,
    private val onStop: () -> Unit
) : SyncUi {
    var sync: PlaybackSync? = null

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val PANEL_W_DP = 336
        const val MIN_SCALE = 0.55f
        const val MAX_SCALE = 1.5f
        const val TILE_RADIUS_DP = 22
        const val CHAT_LIFE_MS = 7000L
        const val CHAT_MAX = 3
        const val CHAT_MAX_CHARS = 200
        const val PEEK_MS = 6000L
        const val MAX_GAIN = 6.0
        const val COLOR_PAUSE = 0xFFD92D3A.toInt()
        const val COLOR_PLAY = 0xFF1F8A4C.toInt()
    }

    private val p = Theme.palette(ctx)
    private val ui = Ui(ctx, p)
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val screen = ScreenBounds(wm)
    private val haptics = Haptics(ctx)
    private val imm = ctx.getSystemService(InputMethodManager::class.java)
    private val h = Handler(Looper.getMainLooper())
    private val chat = ChatBuffer(CHAT_MAX, CHAT_LIFE_MS)
    private fun dp(v: Int) = ui.dp(v)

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
        contentDescription = "Abrir o cerrar Cine en Pareja"
        setPadding(0, 0, dp(4), dp(4))
        addView(bubbleLogo, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER))
        addView(bubbleNum, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(badge, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP or Gravity.END).apply { topMargin = dp(2); rightMargin = dp(6) })
        layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply { gravity = Gravity.END }
    }

    // --- Panel ---
    private val panel = LinearLayout(ctx)
    private val scaleBox = ScaleBox(ctx)
    private val host = FrameLayout(ctx)
    private val prefs = ctx.getSharedPreferences("pp_overlay", Context.MODE_PRIVATE)
    private var winScale = prefs.getFloat("scale", 1f).coerceIn(MIN_SCALE, MAX_SCALE)
    private val banner = ui.tv("", 14f, p.text, 800)
    private val statusDotBg = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.ok) }
    private val statusDot = View(ctx).apply { background = statusDotBg }
    private val statusText = ui.tv("Conectados", 11f, p.textSoft, 600, center = false)
    private val videoTile = LinearLayout(ctx)
    private val partnerTile = FrameLayout(ctx)
    private val selfTile = FrameLayout(ctx)
    private val selfVideo = SurfaceViewRenderer(ctx)
    private val selfPlaceholder = LinearLayout(ctx)
    private val volumeBar = SeekBar(ctx)
    private val video = SurfaceViewRenderer(ctx)
    private val placeholder = LinearLayout(ctx)
    private val chatLog = LinearLayout(ctx)
    private val chatRow = LinearLayout(ctx)
    private val input = EditText(ctx)
    private val root = LinearLayout(ctx)
    private val peek = ui.tv("", 12f, p.text, 600, center = false).apply {
        visibility = View.GONE
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(220)
        background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(p.card); setStroke(dp(2), p.line) }
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setOnClickListener { togglePanel() }
    }

    // --- Tareas diferidas (después de los elementos que usan y antes del init) ---
    private val prune: Runnable = Runnable { pruneTick() }
    private val hideBanner: Runnable = Runnable { banner.visibility = View.GONE }
    private val hidePeek: Runnable = Runnable { peek.visibility = View.GONE }

    private var track: VideoTrack? = null
    private var sinkAttached = false
    private var remoteCamOn = false
    private var shown = false
    private var micOn = true
    private var camOn = false

    private lateinit var btnMic: Ui.IconBtn
    private lateinit var btnCam: Ui.IconBtn
    private lateinit var btnChat: Ui.IconBtn

    // FLAG_NOT_TOUCH_MODAL: aunque la ventana tome el foco (para el teclado), los toques fuera de ella siguen llegando a la película.
    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        x = dp(8); y = dp(120)
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
    }

    private val cfgCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) { root.post { fit() } }
        override fun onLowMemory() {}
    }

    private fun setOff(b: Ui.IconBtn, off: Boolean) {
        b.face.setColor(if (off) p.dangerSoft else p.softBg)
    }

    init {
        // Dos recuadros apilados, como en una videollamada: tu pareja arriba y tú abajo.
        // Las esquinas redondeadas las pone RoundedMask (foreground del contenedor).
        video.init(peer.eglContext, null)
        video.setMirror(false)
        video.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        video.setZOrderMediaOverlay(true)
        video.visibility = View.GONE
        selfVideo.init(peer.eglContext, null)
        selfVideo.setMirror(true)
        selfVideo.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        selfVideo.setZOrderMediaOverlay(true)
        selfVideo.visibility = View.GONE

        fun emptyTile(l: LinearLayout, label: String): LinearLayout {
            l.orientation = LinearLayout.VERTICAL
            l.gravity = Gravity.CENTER
            l.setBackgroundColor(p.softBg)
            l.addView(ui.iconView(Ic.CAT, 48))
            l.addView(ui.tv(label, 12f, p.textSoft, 600).apply { setPadding(0, dp(4), 0, 0) })
            return l
        }
        fun chip(text: String) = ui.tv(text, 11f, 0xFFFFFFFF.toInt(), 700).apply {
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(0x99000000.toInt()) }
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        fun chipLp() = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.START or Gravity.BOTTOM).apply { setMargins(dp(10), 0, 0, dp(8)) }

        partnerTile.apply {
            addView(emptyTile(placeholder, "Cámara apagada"), FrameLayout.LayoutParams(MATCH, MATCH))
            addView(video, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(chip("Tu pareja"), chipLp())
        }
        selfTile.apply {
            addView(emptyTile(selfPlaceholder, "Tu cámara"), FrameLayout.LayoutParams(MATCH, MATCH))
            addView(selfVideo, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(chip("Tú"), chipLp())
        }
        videoTile.apply {
            orientation = LinearLayout.VERTICAL
            addView(partnerTile, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(View(ctx).apply { setBackgroundColor(p.line) }, LinearLayout.LayoutParams(MATCH, dp(2)))
            addView(selfTile, LinearLayout.LayoutParams(MATCH, 0, 1f))
            foreground = RoundedMask(dp(TILE_RADIUS_DP).toFloat(), p.card, p.line, dp(2).toFloat())
        }

        // Barra de volumen de la llamada (0 a 6 veces; 50 % = 3 veces, porque la voz suele llegar baja)
        volumeBar.apply {
            max = 100
            progress = prefs.getInt("vol", 50)
            contentDescription = "Volumen de la llamada"
            progressTintList = ColorStateList.valueOf(p.accent)
            thumbTintList = ColorStateList.valueOf(p.accent)
            progressBackgroundTintList = ColorStateList.valueOf(p.softLine)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) { applyVolume(v) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { prefs.edit().putInt("vol", progress).apply() }
            })
        }
        applyVolume(volumeBar.progress)
        val volumeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(ui.tv("Volumen", 12f, p.textSoft, 600, center = false), LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(6) })
            addView(volumeBar, LinearLayout.LayoutParams(0, dp(48), 1f))
        }

        // Cabecera (botones de 48 dp de toque)
        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.tv("Cine en Pareja", 14f, p.text, 800, center = false).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            val st = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, 0) }
            st.addView(statusDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(5) })
            st.addView(statusText)
            addView(st)
        }
        val btnHeart = ui.iconButton(Ic.HEART, 45, "Enviar un corazón") { sendHeart() }
        val btnHide = ui.iconButton(Ic.WINDOW, 45, "Ocultar panel") { togglePanel() }
        val btnClose = ui.iconButton(Ic.CLOSE, 45, "Terminar sesión") { onStop() }
        btnClose.face.setColor(p.dangerSoft)
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(ui.logoView(28), LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(6) })
            addView(titleCol, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(btnHeart.root)
            addView(btnHide.root, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(4) })
            addView(btnClose.root, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(4) })
        }

        banner.apply { visibility = View.GONE; setPadding(dp(12), dp(8), dp(12), dp(8)) }

        // Chat
        chatLog.apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        input.apply {
            hint = "Escribe un mensaje"; textSize = 14f; setTextColor(p.text); setHintTextColor(p.textSoft)
            typeface = ui.font(500)
            inputType = InputType.TYPE_CLASS_TEXT; maxLines = 1; isSingleLine = true
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(CHAT_MAX_CHARS))
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(p.inputBg); setStroke(dp(2), p.line) }
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) { sendChat(); true } else false
            }
        }
        val btnSend = ui.iconButton(Ic.SEND, 45, "Enviar") { sendChat() }
        chatRow.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            addView(input, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(btnSend.root, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8) })
        }

        // Barra de controles
        btnMic = ui.iconButton(Ic.MIC, 46, "Micrófono activado") {
            micOn = !micOn; peer.setMic(micOn)
            btnMic.slash.visibility = if (micOn) View.GONE else View.VISIBLE
            btnMic.root.contentDescription = if (micOn) "Micrófono activado" else "Micrófono silenciado"
            setOff(btnMic, !micOn)
        }
        btnCam = ui.iconButton(Ic.BLOCK, 46, "Cámara apagada") { toggleCamera() }
        setOff(btnCam, true)
        btnChat = ui.iconButton(Ic.CHAT, 46, "Chat") { toggleChat() }
        val btnPause = ui.iconButton(Ic.PAUSE, 46, "Pausar a la vez") { sync?.request(PlayAction.PAUSE) }
        val btnPlay = ui.iconButton(Ic.PLAY, 46, "Reanudar a la vez") { sync?.request(PlayAction.PLAY) }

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
            setPadding(dp(14), dp(14), dp(14 + off), dp(14 + off + 14)) // franja inferior: tirador de tamaño
            layoutParams = FrameLayout.LayoutParams(dp(PANEL_W_DP), WRAP)
            addView(header)
            addView(banner, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
            addView(videoTile, LinearLayout.LayoutParams(MATCH, dp(236)).apply { topMargin = dp(12) })
            addView(chatLog, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
            addView(chatRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
            addView(volumeRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
            addView(dock, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        }

        root.apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            addView(bubble)
            addView(peek, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END; topMargin = dp(6) })
            // Con medidas explícitas: el valor por defecto de un LinearLayout vertical es MATCH_PARENT de ancho,
            // y con la ventana en WRAP_CONTENT eso encogía todo al ancho de la burbuja y recortaba el panel.
            addView(scaleBox, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END })
        }

        // Ventana redimensionable: arrastra el tirador de la esquina inferior izquierda
        val grip = ui.iconView(Ic.GRIP, 18, p.textSoft).apply {
            contentDescription = "Cambiar tamaño"
            setPadding(dp(5), dp(5), dp(5), dp(5))
        }
        host.addView(panel)
        host.addView(grip, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.BOTTOM or Gravity.START).apply { leftMargin = dp(4); bottomMargin = dp(3) })
        scaleBox.addView(host)
        scaleBox.scale = winScale
        scaleBox.visibility = View.GONE
        grip.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var s0 = 1f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; s0 = winScale }
                    MotionEvent.ACTION_MOVE -> {
                        val d = ((sx - e.rawX) + (e.rawY - sy)) / 2f
                        winScale = (s0 + d / dp(PANEL_W_DP)).coerceIn(MIN_SCALE, maxScale())
                        scaleBox.scale = winScale
                        if (shown) wm.updateViewLayout(root, lp)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        prefs.edit().putFloat("scale", winScale).apply()
                        root.post { fit() }
                    }
                }
                return true
            }
        })

        // Arrastrar la burbuja (sin salirse de la pantalla). Un toque abre/cierra el panel.
        bubble.setOnClickListener { togglePanel() }
        bubble.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - sx; val dy = e.rawY - sy
                        if (abs(dx) > 12 || abs(dy) > 12) moved = true
                        if (moved && shown) {
                            lp.x = (ox - dx).toInt(); lp.y = (oy + dy).toInt()
                            clampPosition()
                            wm.updateViewLayout(root, lp)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) v.performClick()
                }
                return true
            }
        })
    }

    // ---------------- Ventana ----------------

    fun show() {
        if (shown) return
        try {
            wm.addView(root, lp)
            shown = true
            ctx.registerComponentCallbacks(cfgCallbacks)
            root.post { fit() }
        } catch (e: Exception) {
            Toast.makeText(ctx, "Activa «Mostrar sobre otras apps» para ver la burbuja", Toast.LENGTH_LONG).show()
        }
    }

    fun dismiss() {
        h.removeCallbacksAndMessages(null)
        if (shown) {
            try { ctx.unregisterComponentCallbacks(cfgCallbacks) } catch (e: Exception) { }
            try { wm.removeView(root) } catch (e: Exception) { }
            shown = false
        }
        if (sinkAttached) track?.removeSink(video)
        sinkAttached = false
        track = null
        peer.setLocalPreview(null)
        video.release()
        selfVideo.release()
    }

    private fun applyVolume(v: Int) { peer.setPlaybackGain(v / 100.0 * MAX_GAIN) }

    private fun panelHeightPx(): Int = if (host.height > 0) host.height else dp(540)

    /** Escala máxima para que el panel (y la burbuja) quepan siempre en la pantalla actual. */
    private fun maxScale(): Float {
        val byW = (screen.width - dp(16)).toFloat() / dp(PANEL_W_DP)
        val byH = (screen.height - dp(120)).toFloat() / panelHeightPx()
        return minOf(MAX_SCALE, byW, byH).coerceAtLeast(MIN_SCALE)
    }

    private fun clampPosition() {
        val w = if (root.width > 0) root.width else dp(64)
        val hh = if (root.height > 0) root.height else dp(64)
        lp.x = lp.x.coerceIn(0, (screen.width - w).coerceAtLeast(0))
        lp.y = lp.y.coerceIn(0, (screen.height - hh - dp(24)).coerceAtLeast(0))
    }

    private fun fit() {
        if (!shown) return
        winScale = winScale.coerceIn(MIN_SCALE, maxScale())
        scaleBox.scale = winScale
        clampPosition()
        try { wm.updateViewLayout(root, lp) } catch (e: Exception) { }
    }

    private fun setWindowFocusable(f: Boolean) {
        lp.flags = if (f) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (shown) wm.updateViewLayout(root, lp)
    }

    private fun togglePanel() {
        val open = scaleBox.visibility != View.VISIBLE
        scaleBox.visibility = if (open) View.VISIBLE else View.GONE
        if (open) {
            badge.visibility = View.GONE
            h.removeCallbacks(hidePeek); peek.visibility = View.GONE
            root.post { fit() }
        } else {
            closeChat()
        }
    }

    // ---------------- Chat ----------------

    private fun toggleChat() {
        if (chatRow.visibility == View.VISIBLE) { closeChat(); return }
        chatRow.visibility = View.VISIBLE
        setWindowFocusable(true)
        input.requestFocus()
        input.postDelayed({ imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }, 150)
        root.post { fit() }
    }

    private fun closeChat() {
        chatRow.visibility = View.GONE
        input.windowToken?.let { imm.hideSoftInputFromWindow(it, 0) }
        input.clearFocus()
        setWindowFocusable(false)
        clearChat()
    }

    private fun sendChat() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        addMsg(true, t)
        peer.send(Protocol.CHAT, t)
    }

    private fun addMsg(mine: Boolean, t: String) {
        chat.add(mine, t)
        h.removeCallbacks(prune); h.postDelayed(prune, 1000)
        renderChat()
    }

    /** Quita los mensajes viejos para que no tapen la película. */
    private fun pruneTick() {
        if (chat.prune()) renderChat()
        if (!chat.isEmpty) h.postDelayed(prune, 1000)
    }

    private fun clearChat() { h.removeCallbacks(prune); chat.clear(); renderChat() }

    private fun renderChat() {
        chatLog.removeAllViews()
        if (chat.isEmpty) { chatLog.visibility = View.GONE; return }
        chat.messages.forEach { m ->
            val b = ui.tv(m.text, 13f, if (m.mine) p.onAccent else p.text, 500, center = false).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat(); setColor(if (m.mine) p.accent else p.softBg)
                    if (!m.mine) setStroke(dp(1), p.line)
                }
                setPadding(dp(12), dp(7), dp(12), dp(7)); maxWidth = dp(230)
            }
            chatLog.addView(b, LinearLayout.LayoutParams(WRAP, WRAP).apply {
                gravity = if (m.mine) Gravity.END else Gravity.START; topMargin = dp(4)
            })
        }
        chatLog.visibility = View.VISIBLE
    }

    fun onChat(text: String) {
        addMsg(false, text)
        if (scaleBox.visibility != View.VISIBLE) {
            // Con el panel oculto el mensaje se ve junto a la burbuja unos segundos
            badge.visibility = View.VISIBLE
            peek.text = text; peek.visibility = View.VISIBLE
            h.removeCallbacks(hidePeek); h.postDelayed(hidePeek, PEEK_MS)
            haptics.pulse(60)
        }
    }

    // ---------------- Corazón, cámara y estado ----------------

    private fun sendHeart() {
        peer.send(Protocol.HEART, "1")
        flash("Corazón enviado", p.softBg, p.text, 1500)
    }

    fun onHeart() {
        if (scaleBox.visibility != View.VISIBLE) badge.visibility = View.VISIBLE
        flash("Tu pareja te envió un corazón", p.softBg, p.text, 2500)
        haptics.pulse(120)
    }

    private fun toggleCamera() {
        if (!camOn && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            flash("Activa el permiso de cámara en Ajustes", p.dangerSoft, p.danger, 3000)
            return
        }
        camOn = peer.setCamera(!camOn)
        setSelfPreview(camOn)
        peer.send(Protocol.CAM, if (camOn) "1" else "0")
        btnCam.image.setImageDrawable(ui.icon(if (camOn) Ic.CAMERA else Ic.BLOCK))
        btnCam.root.contentDescription = if (camOn) "Cámara encendida" else "Cámara apagada"
        setOff(btnCam, !camOn)
    }

    /** Tu cámara solo se dibuja mientras está encendida. */
    private fun setSelfPreview(on: Boolean) {
        selfVideo.visibility = if (on) View.VISIBLE else View.GONE
        selfPlaceholder.visibility = if (on) View.GONE else View.VISIBLE
        peer.setLocalPreview(if (on) selfVideo else null)
    }

    fun onRemoteCam(on: Boolean) {
        remoteCamOn = on
        video.visibility = if (on) View.VISIBLE else View.GONE
        placeholder.visibility = if (on) View.GONE else View.VISIBLE
        syncSink()
    }

    fun onRemoteVideo(t: VideoTrack) {
        if (sinkAttached) track?.removeSink(video)
        sinkAttached = false
        track = t
        syncSink()
    }

    /** Solo decodifica/dibuja el video de la pareja mientras su cámara está encendida (ahorra CPU y batería). */
    private fun syncSink() {
        val t = track ?: return
        if (remoteCamOn && !sinkAttached) { t.addSink(video); sinkAttached = true }
        else if (!remoteCamOn && sinkAttached) { t.removeSink(video); sinkAttached = false }
    }

    fun setLink(ok: Boolean) {
        statusDotBg.setColor(if (ok) p.ok else p.danger)
        statusText.text = if (ok) "Conectados" else "Reconectando…"
    }

    // ---------------- Cuenta regresiva (SyncUi) ----------------

    private fun flash(text: String, bg: Int, fg: Int, ms: Long) {
        banner.text = text; banner.setTextColor(fg)
        banner.background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(bg) }
        banner.visibility = View.VISIBLE
        h.removeCallbacks(hideBanner); h.postDelayed(hideBanner, ms)
    }

    private fun setBubble(num: String?, color: Int?) {
        bubbleNum.visibility = if (num == null) View.GONE else View.VISIBLE
        bubbleLogo.visibility = if (num == null) View.VISIBLE else View.GONE
        bubbleNum.text = num ?: ""
        bubbleFace.setColor(color ?: p.card)
    }

    override fun showCountdown(action: String, n: Int) {
        val pause = action == PlayAction.PAUSE
        flash((if (pause) "Pausa en " else "Play en ") + n, if (pause) p.dangerSoft else p.okSoft, if (pause) p.danger else p.ok, 1500)
        bubbleNum.textSize = 22f
        setBubble(n.toString(), if (pause) COLOR_PAUSE else COLOR_PLAY)
        haptics.pulse(40)
    }

    override fun showGo(action: String) {
        val pause = action == PlayAction.PAUSE
        flash(if (pause) "¡Pausa ya!" else "¡Play ya!", if (pause) p.dangerSoft else p.okSoft, if (pause) p.danger else p.ok, 2500)
        setBubble("¡YA!", if (pause) COLOR_PAUSE else COLOR_PLAY)
        bubbleNum.textSize = 14f
        haptics.pulse(300)
        h.postDelayed({ bubbleNum.textSize = 22f; setBubble(null, null) }, 2500)
    }
}
