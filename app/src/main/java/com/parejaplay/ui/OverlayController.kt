package com.parejaplay.ui

import android.content.ComponentCallbacks
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.Manifest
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Toast
import com.parejaplay.R
import com.parejaplay.audio.Sound
import com.parejaplay.audio.SoundEffectManager
import com.parejaplay.domain.BubbleSize
import com.parejaplay.domain.PlayAction
import com.parejaplay.domain.PlaybackSync
import com.parejaplay.domain.Protocol
import com.parejaplay.domain.SyncUi
import com.parejaplay.domain.UserSettings
import com.parejaplay.net.CallSession
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import kotlin.math.abs

/**
 * Burbuja flotante + panel de videollamada. Solo se ocupa de la ventana y de dibujar: la red vive en CallSession,
 * el chat en ChatBuffer y los sonidos en SoundEffectManager. Todo lo que cambia (micrófono, cámara, pantalla,
 * lo mismo de la pareja) está en un único ViewState y se pinta en un solo render().
 */
class OverlayController(
    private val ctx: Context,
    private val peer: CallSession,
    private val fx: SoundEffectManager,
    settings: UserSettings,
    private val onStop: () -> Unit,
    private val onShareToggle: (Boolean) -> Unit
) : SyncUi {
    var sync: PlaybackSync? = null

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val PANEL_W_DP = 336
        const val MIN_SCALE = 0.55f
        const val MAX_SCALE = 1.5f
        const val COMPACT_SCALE = 0.6f
        const val TILE_RADIUS_DP = 22
        const val CHAT_LIFE_MS = 7000L
        const val CHAT_MAX = 3
        const val CHAT_MAX_CHARS = 200
        const val PEEK_MS = 6000L
        const val MAX_GAIN = 6.0
        const val COLOR_PAUSE = 0xFFD92D3A.toInt()
        const val COLOR_PLAY = 0xFF1F8A4C.toInt()
    }

    /** Todo lo que cambia en pantalla. Se modifica con update() y se pinta en render(). */
    private data class ViewState(
        val micOn: Boolean = true,
        val camOn: Boolean = false,
        val sharing: Boolean = false,
        val remoteMicOn: Boolean = true,
        val remoteCamOn: Boolean = false,
        val remoteSharing: Boolean = false
    )

    private val p = Theme.palette(ctx)
    private val ui = Ui(ctx, p)
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val screen = ScreenBounds(wm)
    private val haptics = Haptics(ctx)
    private val imm = ctx.getSystemService(InputMethodManager::class.java)
    private val h = Handler(Looper.getMainLooper())
    private val chat = ChatBuffer(CHAT_MAX, CHAT_LIFE_MS)
    private fun dp(v: Int) = ui.dp(v)

    private var st = ViewState()
    private var bubbleDp = settings.bubble.dp

    // --- Insignia de micrófono silenciado (arriba a la derecha de cada recuadro) ---
    private fun micBadge(): FrameLayout {
        val f = FrameLayout(ctx)
        f.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.card); setStroke(dp(2), p.danger) }
        f.visibility = View.GONE
        f.contentDescription = "Micrófono silenciado"
        f.addView(ui.iconView(Ic.MIC, 16, p.danger, p.dangerSoft), FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        f.addView(ui.iconView(Ic.SLASH, 22, p.danger), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        return f
    }
    private val partnerMic = micBadge()
    private val selfMic = micBadge()

    // --- Burbuja ---
    private val bubbleBg = ui.raised(p.card, p.line, 0f, p.accentShadow, 2.5f, 4, oval = true)
    private val bubbleFace = bubbleBg.getDrawable(1) as GradientDrawable
    private val bubbleLogo = ui.iconView(Ic.CAT, 38)
    // Ojos de corazón: dos corazones puestos justo sobre los ojos del gatito (en el dibujo de 96x96 están en x=35 y x=61, y=50)
    private val eyeLeft = ImageView(ctx).apply { setImageResource(R.drawable.ic_heart_eye) }
    private val eyeRight = ImageView(ctx).apply { setImageResource(R.drawable.ic_heart_eye) }
    private val eyes = FrameLayout(ctx).apply { visibility = View.GONE; addView(eyeLeft); addView(eyeRight) }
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
        addView(eyes, FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER))
        addView(bubbleNum, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(badge, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP or Gravity.END).apply { topMargin = dp(2); rightMargin = dp(6) })
    }

    // --- Panel ---
    private val panel = LinearLayout(ctx)
    private val scaleBox = ScaleBox(ctx)
    private val host = FrameLayout(ctx)
    private val prefs = ctx.getSharedPreferences("pp_overlay", Context.MODE_PRIVATE)
    private var winScale = prefs.getFloat("scale", 1f).coerceIn(MIN_SCALE, MAX_SCALE)
    private var anchorRight = prefs.getBoolean("anchorRight", true)   // la burbuja pega al borde derecho o al izquierdo
    private var yFrac = prefs.getFloat("yFrac", 0.15f).coerceIn(0f, 0.95f) // altura como parte de la pantalla
    private val banner = ui.tv("", 14f, p.text, 800)
    private val statusDotBg = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.ok) }
    private val statusDot = View(ctx).apply { background = statusDotBg }
    private val statusText = ui.tv("Conectados", 11f, p.textSoft, 600, center = false)
    private val videoTile = LinearLayout(ctx)
    private val partnerTile = FrameLayout(ctx)
    private val selfTile = FrameLayout(ctx)
    private val video = SurfaceViewRenderer(ctx)        // cámara de la pareja
    private val screenVideo = SurfaceViewRenderer(ctx)  // pantalla de la pareja
    private val placeholder = LinearLayout(ctx)
    private val selfVideo = SurfaceViewRenderer(ctx)    // tu cámara
    private val selfScreen = SurfaceViewRenderer(ctx)   // tu pantalla transmitida
    private val selfPlaceholder = LinearLayout(ctx)
    private val volumeBar = SeekBar(ctx)
    private val screenVolBar = SeekBar(ctx)
    private val volumeRow = LinearLayout(ctx)
    private val screenVolRow = LinearLayout(ctx)
    private val chatLog = LinearLayout(ctx)
    private val chatRow = LinearLayout(ctx)
    private val input = EditText(ctx)
    private val root = LinearLayout(ctx)
    private val grip = ui.iconView(Ic.GRIP, 18, p.textSoft)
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
    private val hideLove: Runnable = Runnable { eyes.visibility = View.GONE }

    private var camTrack: VideoTrack? = null
    private var camSink = false
    private var scrTrack: VideoTrack? = null
    private var scrSink = false
    private var selfCamPreview = false
    private var selfScrPreview = false
    private var camIconOn: Boolean? = null
    private var shown = false

    private lateinit var btnMic: Ui.IconBtn
    private lateinit var btnCam: Ui.IconBtn
    private lateinit var btnShare: Ui.IconBtn
    private lateinit var btnChat: Ui.IconBtn

    // FLAG_NOT_TOUCH_MODAL: aunque la ventana tome el foco (para el teclado), los toques fuera de ella siguen llegando a la película.
    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
    }

    private val cfgCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) { root.post { fit() } }
        override fun onLowMemory() {}
    }

    private fun setOff(b: Ui.IconBtn, off: Boolean) {
        b.face.setColor(if (off) p.dangerSoft else p.softBg)
    }

    private fun update(change: (ViewState) -> ViewState) {
        st = change(st)
        render()
    }

    private fun initRenderer(r: SurfaceViewRenderer, fit: Boolean, mirror: Boolean) {
        r.init(peer.eglContext, null)
        r.setMirror(mirror)
        r.setScalingType(if (fit) RendererCommon.ScalingType.SCALE_ASPECT_FIT else RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        r.setZOrderMediaOverlay(true)
        r.visibility = View.GONE
    }

    init {
        // Cuatro lienzos de video; solo se ven (y solo gastan) los que están en uso.
        initRenderer(video, false, false)
        initRenderer(screenVideo, true, false)
        initRenderer(selfVideo, false, true)
        initRenderer(selfScreen, true, false)

        fun emptyTile(l: LinearLayout, label: String) {
            l.orientation = LinearLayout.VERTICAL
            l.gravity = Gravity.CENTER
            l.setBackgroundColor(p.softBg)
            l.addView(ui.iconView(Ic.CAT, 48))
            l.addView(ui.tv(label, 12f, p.textSoft, 600).apply { setPadding(0, dp(4), 0, 0) })
        }
        fun chip(text: String) = ui.tv(text, 11f, 0xFFFFFFFF.toInt(), 700).apply {
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(0x99000000.toInt()) }
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        fun chipLp() = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.START or Gravity.BOTTOM).apply { setMargins(dp(10), 0, 0, dp(8)) }
        fun micLp() = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(8), dp(8), 0) }

        // Arriba la pareja, abajo tú. Cada recuadro muestra: pantalla > cámara > gatito.
        emptyTile(placeholder, "Cámara apagada")
        emptyTile(selfPlaceholder, "Tu cámara")
        partnerTile.apply {
            addView(placeholder, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(video, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(screenVideo, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(chip("Tu pareja"), chipLp())
            addView(partnerMic, micLp())
        }
        selfTile.apply {
            addView(selfPlaceholder, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(selfVideo, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(selfScreen, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(chip("Tú"), chipLp())
            addView(selfMic, micLp())
        }
        videoTile.apply {
            orientation = LinearLayout.VERTICAL
            addView(partnerTile, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(View(ctx).apply { setBackgroundColor(p.line) }, LinearLayout.LayoutParams(MATCH, dp(2)))
            addView(selfTile, LinearLayout.LayoutParams(MATCH, 0, 1f))
            foreground = RoundedMask(dp(TILE_RADIUS_DP).toFloat(), p.card, p.line, dp(2).toFloat())
        }

        // Volumen de la voz de la pareja (0 a 6 veces; así llega mucho más fuerte)
        volumeBar.apply {
            max = 100
            progress = settings.voiceLevel.voice
            contentDescription = "Volumen de la voz"
            styleBar(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) { applyVolume(v) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        applyVolume(volumeBar.progress)
        volumeRow.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(ui.tv("Voz", 12f, p.textSoft, 600, center = false), LinearLayout.LayoutParams(dp(58), WRAP))
            addView(volumeBar, LinearLayout.LayoutParams(0, dp(48), 1f))
        }

        // Volumen del sonido de la pantalla de la pareja: se lo pide a ella, que lo ajusta antes de enviarlo
        screenVolBar.apply {
            max = 100
            progress = settings.screenLevel.screen
            contentDescription = "Volumen de la pantalla de tu pareja"
            styleBar(this)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) { applyScreenVolume(v) }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        applyScreenVolume(screenVolBar.progress)
        screenVolRow.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            addView(ui.tv("Pantalla", 12f, p.textSoft, 600, center = false), LinearLayout.LayoutParams(dp(58), WRAP))
            addView(screenVolBar, LinearLayout.LayoutParams(0, dp(48), 1f))
        }

        // Cabecera (botones de 48 dp de toque)
        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.tv("Cine en Pareja", 14f, p.text, 800, center = false).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            val sl = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, 0) }
            sl.addView(statusDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(5) })
            sl.addView(statusText)
            addView(sl)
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

        // Barra de controles: micrófono, cámara, PANTALLA (en medio), chat | pausa, play
        btnMic = ui.iconButton(Ic.MIC, 44, "Micrófono activado") {
            val on = !st.micOn
            peer.setMic(on)
            peer.send(Protocol.MIC, if (on) "1" else "0")
            update { it.copy(micOn = on) }
        }
        btnCam = ui.iconButton(Ic.BLOCK, 44, "Cámara apagada") { toggleCamera() }
        btnShare = ui.iconButton(Ic.SHARE, 44, "Compartir pantalla") { onShareToggle(!st.sharing) }
        btnChat = ui.iconButton(Ic.CHAT, 44, "Chat") { toggleChat() }
        val btnPause = ui.iconButton(Ic.PAUSE, 44, "Pausar a la vez") { sync?.request(PlayAction.PAUSE) }
        val btnPlay = ui.iconButton(Ic.PLAY, 44, "Reanudar a la vez") { sync?.request(PlayAction.PLAY) }

        fun slot(b: Ui.IconBtn) = FrameLayout(ctx).apply {
            addView(b.root, FrameLayout.LayoutParams(dp(47), dp(47), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
        }
        val divider = View(ctx).apply { setBackgroundColor(p.line and 0x00FFFFFF or 0x55000000) }
        val dock = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(slot(btnMic)); addView(slot(btnCam)); addView(slot(btnShare)); addView(slot(btnChat))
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
            addView(screenVolRow, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(dock, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        }

        root.apply {
            orientation = LinearLayout.VERTICAL
            addView(bubble)
            addView(peek, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) })
            // Con medidas explícitas: el valor por defecto de un LinearLayout vertical es MATCH_PARENT de ancho,
            // y con la ventana en WRAP_CONTENT eso encogía todo al ancho de la burbuja y recortaba el panel.
            addView(scaleBox, LinearLayout.LayoutParams(WRAP, WRAP))
        }

        // Ventana redimensionable: arrastra el tirador de la esquina inferior izquierda
        grip.apply {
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
                            lp.x = (if (anchorRight) ox - dx else ox + dx).toInt()
                            lp.y = (oy + dy).toInt()
                            clampPosition()
                            wm.updateViewLayout(root, lp)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) v.performClick() else dropBubble()
                    MotionEvent.ACTION_CANCEL -> if (moved) dropBubble()
                }
                return true
            }
        })

        applyBubbleSize(settings.bubble)
        render()
    }

    private fun styleBar(b: SeekBar) {
        b.progressTintList = ColorStateList.valueOf(p.accent)
        b.thumbTintList = ColorStateList.valueOf(p.accent)
        b.progressBackgroundTintList = ColorStateList.valueOf(p.softLine)
    }

    private fun applyVolume(v: Int) { peer.setPlaybackGain(v / 100.0 * MAX_GAIN) }

    /** Volumen del sonido de la pantalla de la pareja, solo en este celular (0 a 2,5 veces). */
    private fun applyScreenVolume(v: Int) { peer.setScreenPlaybackGain(v / 100f * 2.5f) }

    // ---------------- Pintado del estado ----------------

    private val compact: Boolean get() = st.sharing || st.remoteSharing

    private fun render() {
        // Recuadro de arriba (pareja): pantalla > cámara > gatito
        val scr = st.remoteSharing
        val cam = st.remoteCamOn && !scr
        screenVideo.visibility = if (scr) View.VISIBLE else View.GONE
        video.visibility = if (cam) View.VISIBLE else View.GONE
        placeholder.visibility = if (scr || cam) View.GONE else View.VISIBLE
        partnerMic.visibility = if (st.remoteMicOn) View.GONE else View.VISIBLE
        screenVolRow.visibility = if (scr) View.VISIBLE else View.GONE
        syncSinks()

        // Recuadro de abajo (tú): tu pantalla > tu cámara > gatito
        val selfCam = st.camOn && !st.sharing
        selfScreen.visibility = if (st.sharing) View.VISIBLE else View.GONE
        selfVideo.visibility = if (selfCam) View.VISIBLE else View.GONE
        selfPlaceholder.visibility = if (st.sharing || selfCam) View.GONE else View.VISIBLE
        selfMic.visibility = if (st.micOn) View.GONE else View.VISIBLE
        if (selfCam != selfCamPreview) { selfCamPreview = selfCam; peer.setLocalPreview(if (selfCam) selfVideo else null) }
        if (st.sharing != selfScrPreview) { selfScrPreview = st.sharing; peer.setLocalScreenPreview(if (st.sharing) selfScreen else null) }

        // Botones
        btnMic.slash.visibility = if (st.micOn) View.GONE else View.VISIBLE
        btnMic.root.contentDescription = if (st.micOn) "Micrófono activado" else "Micrófono silenciado"
        setOff(btnMic, !st.micOn)
        if (camIconOn != st.camOn) {
            camIconOn = st.camOn
            btnCam.image.setImageDrawable(ui.icon(if (st.camOn) Ic.CAMERA else Ic.BLOCK))
        }
        btnCam.root.contentDescription = if (st.camOn) "Cámara encendida" else "Cámara apagada"
        setOff(btnCam, !st.camOn)
        btnShare.root.contentDescription = if (st.sharing) "Dejar de compartir pantalla" else "Compartir pantalla"
        setOff(btnShare, st.sharing)
        bubbleFace.setColor(bubbleBase())

        // Modo compacto mientras alguien transmite: ventana pequeña para no estorbar el contenido
        volumeRow.visibility = if (compact) View.GONE else View.VISIBLE
        grip.visibility = if (compact) View.GONE else View.VISIBLE
        scaleBox.scale = effectiveScale()
        if (shown) root.post { fit() }
    }

    private fun effectiveScale(): Float = if (compact) minOf(winScale, COMPACT_SCALE) else winScale

    private fun bubbleBase(): Int = if (st.sharing) p.dangerSoft else p.card

    /** Solo se dibuja el video de la pareja mientras su cámara/pantalla está en uso (ahorra CPU y batería). */
    private fun syncSinks() {
        val wantCam = st.remoteCamOn && !st.remoteSharing
        val ct = camTrack
        if (ct != null) {
            if (wantCam && !camSink) { ct.addSink(video); camSink = true }
            else if (!wantCam && camSink) { ct.removeSink(video); camSink = false }
        }
        val wantScr = st.remoteSharing
        val stk = scrTrack
        if (stk != null) {
            if (wantScr && !scrSink) { stk.addSink(screenVideo); scrSink = true }
            else if (!wantScr && scrSink) { stk.removeSink(screenVideo); scrSink = false }
        }
    }

    // ---------------- Ventana ----------------

    fun show() {
        if (shown) return
        try {
            placeWindow()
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
        if (camSink) camTrack?.removeSink(video)
        if (scrSink) scrTrack?.removeSink(screenVideo)
        camSink = false; scrSink = false
        camTrack = null; scrTrack = null
        peer.setLocalPreview(null)
        peer.setLocalScreenPreview(null)
        video.release(); screenVideo.release(); selfVideo.release(); selfScreen.release()
    }

    /** Cambia el tamaño del círculo del gatito (también en vivo, desde los ajustes). */
    fun applySettings(s: UserSettings) {
        applyBubbleSize(s.bubble)
    }

    private fun applyBubbleSize(bs: BubbleSize) {
        bubbleDp = bs.dp
        bubble.layoutParams = LinearLayout.LayoutParams(dp(bs.dp), dp(bs.dp))
        val logo = dp(bs.dp * 3 / 5)
        bubbleLogo.layoutParams = FrameLayout.LayoutParams(logo, logo, Gravity.CENTER)
        eyes.layoutParams = FrameLayout.LayoutParams(logo, logo, Gravity.CENTER)
        val hs = maxOf((logo * 0.21f).toInt(), dp(8))
        placeEye(eyeLeft, logo, 35f, hs)
        placeEye(eyeRight, logo, 61f, hs)
        if (shown) root.post { fit() }
    }

    private fun placeEye(v: ImageView, logo: Int, cx: Float, size: Int) {
        v.layoutParams = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.START).apply {
            leftMargin = (cx / 96f * logo - size / 2f).toInt()
            topMargin = (50.2f / 96f * logo - size / 2f).toInt()
        }
    }

    /** El gatito pone ojos de corazón unos segundos. */
    private fun showLove() {
        eyes.visibility = View.VISIBLE
        h.removeCallbacks(hideLove)
        h.postDelayed(hideLove, 2500)
    }

    private fun panelHeightPx(): Int = if (host.height > 0) host.height else dp(560)

    /** Escala máxima para que el panel (y la burbuja) quepan siempre en la pantalla actual. */
    private fun maxScale(): Float {
        val byW = (screen.width - dp(16)).toFloat() / dp(PANEL_W_DP)
        val byH = (screen.height - dp(120)).toFloat() / panelHeightPx()
        return minOf(MAX_SCALE, byW, byH).coerceAtLeast(MIN_SCALE)
    }

    private fun clampPosition() {
        val w = if (root.width > 0) root.width else dp(bubbleDp)
        val hh = if (root.height > 0) root.height else dp(bubbleDp)
        lp.x = lp.x.coerceIn(0, (screen.width - w).coerceAtLeast(0))
        lp.y = lp.y.coerceIn(0, (screen.height - hh - dp(24)).coerceAtLeast(0))
    }

    private fun fit() {
        if (!shown) return
        winScale = winScale.coerceIn(MIN_SCALE, maxScale())
        scaleBox.scale = effectiveScale()
        placeWindow()
        try { wm.updateViewLayout(root, lp) } catch (e: Exception) { }
    }

    /** Coloca la ventana según el lado y la altura recordados (así sigue en su sitio al girar el celular). */
    private fun placeWindow() {
        val side = if (anchorRight) Gravity.END else Gravity.START
        lp.gravity = Gravity.TOP or side
        root.gravity = side
        lp.x = dp(6)
        lp.y = (yFrac * screen.height).toInt()
        clampPosition()
    }

    /** Al soltar la burbuja se pega al borde más cercano (izquierdo o derecho) y recuerda la altura. */
    private fun dropBubble() {
        val loc = IntArray(2)
        bubble.getLocationOnScreen(loc)
        anchorRight = loc[0] + bubble.width / 2 > screen.width / 2
        yFrac = (lp.y.toFloat() / screen.height).coerceIn(0f, 0.95f)
        prefs.edit().putBoolean("anchorRight", anchorRight).putFloat("yFrac", yFrac).apply()
        placeWindow()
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

    fun onChat(raw: String) {
        val text = raw.filter { !it.isISOControl() }.take(CHAT_MAX_CHARS)
        if (text.isBlank()) return
        addMsg(false, text)
        if (scaleBox.visibility != View.VISIBLE) {
            // Con el panel oculto el mensaje se ve junto a la burbuja unos segundos
            badge.visibility = View.VISIBLE
            peek.text = text; peek.visibility = View.VISIBLE
            h.removeCallbacks(hidePeek); h.postDelayed(hidePeek, PEEK_MS)
            haptics.pulse(60)
        }
    }

    // ---------------- Corazón, cámara, micrófono y pantalla ----------------

    private fun sendHeart() {
        peer.send(Protocol.HEART, "1")
        fx.play(Sound.HEART)
        showLove()
        flash("Corazón enviado", p.softBg, p.text, 1500)
    }

    fun onHeart() {
        if (scaleBox.visibility != View.VISIBLE) badge.visibility = View.VISIBLE
        fx.play(Sound.HEART)
        showLove()
        flash("Tu pareja te envió un corazón", p.softBg, p.text, 2500)
        haptics.pulse(120)
    }

    private fun toggleCamera() {
        if (!st.camOn && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            flash("Activa el permiso de cámara en Ajustes", p.dangerSoft, p.danger, 3000)
            return
        }
        val on = peer.setCamera(!st.camOn)
        peer.send(Protocol.CAM, if (on) "1" else "0")
        update { it.copy(camOn = on) }
    }

    fun onRemoteCam(on: Boolean) = update { it.copy(remoteCamOn = on) }

    fun onRemoteMic(on: Boolean) = update { it.copy(remoteMicOn = on) }

    /** La pareja empezó o terminó de transmitir su pantalla. */
    fun onRemoteShare(on: Boolean) {
        update { it.copy(remoteSharing = on) }
        if (on && scaleBox.visibility != View.VISIBLE) togglePanel() // para poder verla
    }

    /** Yo empecé o terminé de transmitir (lo decide el servicio, que es quien tiene el permiso de captura). */
    fun setSharing(on: Boolean) = update { it.copy(sharing = on) }

    fun onRemoteVideo(t: VideoTrack) {
        if (camSink) camTrack?.removeSink(video)
        camSink = false
        camTrack = t
        syncSinks()
    }

    fun onRemoteScreen(t: VideoTrack) {
        if (scrSink) scrTrack?.removeSink(screenVideo)
        scrSink = false
        scrTrack = t
        syncSinks()
    }

    /** Al abrirse el canal, cada uno le cuenta al otro cómo está (micrófono, cámara, pantalla). */
    fun resendState() {
        peer.send(Protocol.MIC, if (st.micOn) "1" else "0")
        peer.send(Protocol.CAM, if (st.camOn) "1" else "0")
        peer.send(Protocol.SHARE, if (st.sharing) "1" else "0")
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

    private fun bigSp(): Float = bubbleDp * 22f / 64f

    private fun setBubble(num: String?, color: Int?) {
        bubbleNum.visibility = if (num == null) View.GONE else View.VISIBLE
        if (num != null) eyes.visibility = View.GONE
        bubbleLogo.visibility = if (num == null) View.VISIBLE else View.GONE
        bubbleNum.text = num ?: ""
        bubbleFace.setColor(color ?: bubbleBase())
    }

    override fun showCountdown(action: String, n: Int) {
        val pause = action == PlayAction.PAUSE
        flash((if (pause) "Pausa en " else "Play en ") + n, if (pause) p.dangerSoft else p.okSoft, if (pause) p.danger else p.ok, 1500)
        bubbleNum.textSize = bigSp()
        setBubble(n.toString(), if (pause) COLOR_PAUSE else COLOR_PLAY)
        fx.play(Sound.TICK)
        haptics.pulse(40)
    }

    override fun showGo(action: String) {
        val pause = action == PlayAction.PAUSE
        flash(if (pause) "¡Pausa ya!" else "¡Play ya!", if (pause) p.dangerSoft else p.okSoft, if (pause) p.danger else p.ok, 2500)
        setBubble("¡YA!", if (pause) COLOR_PAUSE else COLOR_PLAY)
        bubbleNum.textSize = bigSp() * 0.65f
        fx.play(if (pause) Sound.GO_PAUSE else Sound.GO_PLAY)
        haptics.pulse(300)
        h.postDelayed({ bubbleNum.textSize = bigSp(); setBubble(null, null) }, 2500)
    }
}
