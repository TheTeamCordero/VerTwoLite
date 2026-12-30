package com.parejaplay

import android.Manifest
import android.animation.ObjectAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.LinearInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.parejaplay.data.SettingsStore
import com.parejaplay.domain.BubbleSize
import com.parejaplay.domain.FxVolume
import com.parejaplay.domain.LinkState
import com.parejaplay.domain.Level
import com.parejaplay.domain.ShareQuality
import com.parejaplay.ui.DoodleView
import com.parejaplay.ui.Ic
import com.parejaplay.ui.Theme
import com.parejaplay.ui.Ui

class MainActivity : Activity() {
    private companion object {
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        const val REQ_PERMS = 1
    }

    private enum class S { HOME, HOST, GUEST, LIVE, SETTINGS }

    private val app get() = application as App
    private val coord get() = app.coordinator
    private var askedOptional = false
    private var state = S.HOME
    private var currentCode = ""
    private var statusText = ""
    private var statusError = false

    private lateinit var ui: Ui
    private lateinit var tvStatus: TextView
    private lateinit var secHome: LinearLayout
    private lateinit var secHost: LinearLayout
    private lateinit var secGuest: LinearLayout
    private lateinit var secLive: LinearLayout
    private lateinit var secSettings: LinearLayout
    private val store by lazy { SettingsStore(this) }
    private var settingsBack = S.HOME
    private lateinit var codeCells: List<TextView>
    private lateinit var waitingCat: View
    private lateinit var etCode: EditText
    private lateinit var btnShare: View
    private var pulse: ObjectAnimator? = null

    private val listener: (LinkState) -> Unit = { s ->
        runOnUiThread {
            when (s) {
                LinkState.CONNECTED -> { render(S.LIVE); setStatus("") }
                LinkState.LOST -> setStatus("Conexión inestable, reintentando…")
                LinkState.FAILED -> { reset(); setStatus("No se pudo conectar. Prueben con la misma red Wi-Fi.", true) }
            }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        try {
            buildUi()
            app.peerIfCreated?.addStateListener(listener)
            render(if (app.peerIfCreated?.connected == true) S.LIVE else S.HOME)
        } catch (e: Throwable) {
            // Si algo falla al dibujar, lo mostramos en pantalla en vez de cerrar la app.
            val t = TextView(this).apply {
                text = "No se pudo abrir la pantalla principal (" + e.javaClass.simpleName + "). Cierra la app y vuelve a abrirla."
                textSize = 12f; setPadding(32, 96, 32, 32); setTextIsSelectable(true)
            }
            setContentView(ScrollView(this).apply { addView(t) })
        }
    }

    /** Se llama al crear y cada vez que cambia el tema (claro/oscuro), conservando el estado de la sesión. */
    private fun buildUi() {
        val p = Theme.palette(this)
        ui = Ui(this, p)
        pulse?.cancel()

        window.setBackgroundDrawable(ColorDrawable(p.bgBottom))
        val root = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(p.bgTop, p.bgBottom))
        }
        root.addView(DoodleView(this, p.doodle), FrameLayout.LayoutParams(MATCH, MATCH))

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))

        // Botón de tema (sol / luna)
        val themeBtn = ui.iconButton(if (p.dark) Ic.SUN else Ic.MOON, 44,
            if (p.dark) "Cambiar a tema claro" else "Cambiar a tema oscuro") {
            Theme.save(this, if (Theme.isDark(this)) Theme.LIGHT else Theme.DARK)
            buildUi(); render(state)
            if (state == S.HOST) setCode(currentCode)
            setStatus(statusText, statusError)
        }
        val themeLp = FrameLayout.LayoutParams(ui.dp(47), ui.dp(47), Gravity.TOP or Gravity.END)
        root.addView(themeBtn.root, themeLp)

        root.setOnApplyWindowInsetsListener { _, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            content.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            themeLp.topMargin = bars.top + ui.dp(12); themeLp.rightMargin = bars.right + ui.dp(16)
            themeBtn.root.layoutParams = themeLp
            WindowInsets.CONSUMED
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(0, ui.dp(56), 0, ui.dp(24))
        }

        // Cabecera
        col.addView(ui.iconView(Ic.CLAPPER, 108), LinearLayout.LayoutParams(ui.dp(108), ui.dp(108)))
        col.addView(ui.tv("Cine en Pareja", 30f, p.text, 800).apply { setPadding(0, ui.dp(18), 0, 0) })
        col.addView(ui.tv("Vean juntos, aunque estén lejos", 15f, p.textSoft, 400).apply { setPadding(0, ui.dp(6), 0, 0) })

        // Tarjeta principal
        val off = 6
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.raised(p.card, p.line, 28f, p.shadow, 2.5f, off)
            setPadding(ui.dp(20), ui.dp(20), ui.dp(20 + off), ui.dp(20 + off))
        }
        col.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            setMargins(ui.dp(24), ui.dp(30), ui.dp(24), 0)
        })

        tvStatus = ui.tv("", 14f, p.text, 500).apply {
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)); visibility = View.GONE
        }
        card.addView(tvStatus, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = ui.dp(6) })

        secHome = section(); secHost = section(); secGuest = section(); secLive = section(); secSettings = section()
        buildHome(p); buildHost(p); buildGuest(p); buildLive(p); buildSettings(p)
        listOf(secHome, secHost, secGuest, secLive, secSettings).forEach { card.addView(it) }

        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(col) }
        content.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // Pie
        val foot = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, ui.dp(8), 0, ui.dp(16)) }
        foot.addView(ui.iconView(Ic.HEART, 14, p.textSoft, p.accent))
        foot.addView(ui.tv("The Team Cordero", 13f, p.textSoft, 600).apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) })
        foot.addView(ui.iconView(Ic.HEART, 14, p.textSoft, p.accent))
        content.addView(foot, LinearLayout.LayoutParams(MATCH, WRAP))

        setContentView(root)

        // Debe ir DESPUÉS de setContentView: antes de eso el decor aún no existe y la app se cierra al abrir.
        try {
            val m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (p.dark) 0 else m, m)
        } catch (e: Exception) { }
    }

    private fun section() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
    }

    private fun buildHome(p: com.parejaplay.ui.Palette) {
        secHome.addView(ui.button("Crear sala", Ic.CLAPPER, true) {
            if (!ready()) return@button
            startSession()
            setCode("")
            render(S.HOST)
            coord.host(
                onCode = { code -> setCode(code) },
                onStatus = { setStatus(it) },
                onError = { reset(); setStatus(it, true) }
            )
        })
        secHome.addView(ui.button("Unirme con un código", Ic.KEY, false) {
            if (!ready()) return@button
            startSession(); etCode.setText(""); render(S.GUEST); etCode.requestFocus()
        })
        secHome.addView(ui.button("Ajustes", Ic.WINDOW, false) { openSettings(S.HOME) })
        secHome.addView(ui.tv("Uno crea la sala y el otro se une con el código de 6 letras.", 13f, p.textSoft, 400)
            .apply { setPadding(ui.dp(4), ui.dp(16), ui.dp(4), 0) })
    }

    private fun buildHost(p: com.parejaplay.ui.Palette) {
        waitingCat = ui.iconView(Ic.CAT, 64)
        secHost.addView(waitingCat, LinearLayout.LayoutParams(ui.dp(64), ui.dp(64)).apply { bottomMargin = ui.dp(8) })
        secHost.addView(ui.tv("Tu código de sala", 14f, p.textSoft, 600))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val cells = ArrayList<TextView>()
        fun cell(): TextView {
            val c = ui.tv("·", 28f, p.text, 800).apply {
                background = ui.raised(p.inputBg, p.line, 14f, p.shadow, 2f, 3)
                setPadding(0, 0, ui.dp(3), ui.dp(3))
            }
            cells += c
            row.addView(c, LinearLayout.LayoutParams(0, ui.dp(58), 1f).apply { setMargins(ui.dp(2), 0, ui.dp(2), 0) })
            return c
        }
        repeat(3) { cell() }
        row.addView(ui.tv("–", 22f, p.textSoft, 700), LinearLayout.LayoutParams(ui.dp(16), WRAP))
        repeat(3) { cell() }
        codeCells = cells
        secHost.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ui.dp(12); bottomMargin = ui.dp(10) })

        secHost.addView(ui.tv("Envíaselo a tu pareja por WhatsApp o díctaselo.", 13f, p.textSoft, 400))
        btnShare = ui.button("Compartir código", Ic.SEND, true) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Cine en Pareja: entra a mi sala con el código ${fmt(currentCode)}")
            }, "Compartir código"))
        }
        secHost.addView(btnShare)
        secHost.addView(ui.button("Cancelar", Ic.CLOSE, false) { reset() })
    }

    private fun buildGuest(p: com.parejaplay.ui.Palette) {
        secGuest.addView(ui.iconView(Ic.KEY, 56), LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)).apply { bottomMargin = ui.dp(8) })
        secGuest.addView(ui.tv("Escribe el código de tu pareja", 14f, p.textSoft, 600).apply { setPadding(0, 0, 0, ui.dp(12)) })
        etCode = EditText(this).apply {
            hint = "ABC-123"; textSize = 28f; gravity = Gravity.CENTER
            setTextColor(p.text); setHintTextColor(p.textSoft and 0x00FFFFFF or 0x66000000)
            typeface = ui.font(800); letterSpacing = 0.15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(7)); isSingleLine = true
            background = ui.raised(p.inputBg, p.line, 18f, null, 2f)
            setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        }
        secGuest.addView(etCode, LinearLayout.LayoutParams(MATCH, WRAP))
        secGuest.addView(ui.button("Conectar", Ic.HEART, true) {
            val code = etCode.text.toString().uppercase().filter { it.isLetterOrDigit() }
            if (code.length != 6) { setStatus("El código tiene 6 caracteres.", true); return@button }
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(etCode.windowToken, 0)
            coord.join(code, onStatus = { setStatus(it) }, onError = { reset(); setStatus(it, true) })
        })
        secGuest.addView(ui.button("Cancelar", Ic.CLOSE, false) { reset() })
    }

    private fun buildLive(p: com.parejaplay.ui.Palette) {
        secLive.addView(ui.logoView(130), LinearLayout.LayoutParams(ui.dp(130), ui.dp(130)))
        secLive.addView(ui.tv("¡Conectados!", 24f, p.text, 800).apply { setPadding(0, ui.dp(4), 0, 0) })
        secLive.addView(ui.tv("Abre el contenido que prefieras (video, serie, juego o redes) y compártelo desde la burbuja flotante: chat, cámara, pantalla y pausa sincronizada.", 14f, p.textSoft, 400)
            .apply { setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(14)) })

        val legend = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf(Ic.MIC to "Mic", Ic.CAMERA to "Cámara", Ic.SHARE to "Pantalla", Ic.CHAT to "Chat", Ic.PAUSE to "Pausa").forEach { (ic, name) ->
            val item = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            item.addView(ui.iconView(ic, 34), LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)))
            item.addView(ui.tv(name, 11f, p.textSoft, 600).apply { setPadding(0, ui.dp(4), 0, 0) })
            legend.addView(item, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        secLive.addView(legend, LinearLayout.LayoutParams(MATCH, WRAP))
        secLive.addView(ui.button("Ajustes", Ic.WINDOW, false) { openSettings(S.LIVE) })
        secLive.addView(ui.button("Terminar sesión", Ic.CLOSE, false) { endSession() })
    }

    private fun openSettings(back: S) {
        settingsBack = back
        render(S.SETTINGS)
    }

    /** Ajustes: se guardan al tocar y se aplican en vivo (el tamaño de la burbuja cambia al instante durante la llamada). */
    private fun buildSettings(p: com.parejaplay.ui.Palette) {
        secSettings.addView(ui.iconView(Ic.WINDOW, 56), LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)).apply { bottomMargin = ui.dp(4) })
        secSettings.addView(ui.tv("Ajustes", 22f, p.text, 800))

        fun row(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
            secSettings.addView(
                ui.tv(title, 14f, p.textSoft, 600, center = false).apply { setPadding(ui.dp(4), ui.dp(16), 0, ui.dp(2)) },
                LinearLayout.LayoutParams(MATCH, WRAP)
            )
            secSettings.addView(ui.segmented(options, selected, onSelect), LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val s = store.load()
        row("Tamaño del círculo del gatito", BubbleSize.values().map { it.label }, s.bubble.ordinal) {
            store.save(store.load().copy(bubble = BubbleSize.values()[it]))
        }
        row("Calidad al compartir pantalla", ShareQuality.values().map { it.label }, s.quality.ordinal) {
            store.save(store.load().copy(quality = ShareQuality.values()[it]))
        }
        row("Compartir también el sonido de tu pantalla", listOf("Sí", "No"), if (s.shareAudio) 0 else 1) {
            store.save(store.load().copy(shareAudio = it == 0))
        }
        row("Volumen de los sonidos de la app", FxVolume.values().map { it.label }, s.fx.ordinal) {
            store.save(store.load().copy(fx = FxVolume.values()[it]))
        }
        row("Pausar y reanudar solo el video (YouTube, galería…)", listOf("Sí", "No"), if (s.controlPlayer) 0 else 1) {
            store.save(store.load().copy(controlPlayer = it == 0))
        }
        row("Volumen de la voz al empezar", Level.values().map { it.label }, s.voiceLevel.ordinal) {
            store.save(store.load().copy(voiceLevel = Level.values()[it]))
        }
        row("Volumen de la pantalla de tu pareja al empezar", Level.values().map { it.label }, s.screenLevel.ordinal) {
            store.save(store.load().copy(screenLevel = Level.values()[it]))
        }
        secSettings.addView(
            ui.tv("La calidad y los volúmenes iniciales se usan en la próxima llamada o transmisión.", 12f, p.textSoft, 400)
                .apply { setPadding(ui.dp(4), ui.dp(14), ui.dp(4), 0) }
        )
        secSettings.addView(ui.button("Listo", Ic.HEART, true) { render(settingsBack) })
    }

    /** Termina la sesión avisándole a tu pareja (suena la despedida en los dos celulares). */
    private fun endSession() {
        app.coordinatorIfCreated?.cancel()
        if (app.peerIfCreated?.connected == true) {
            startService(Intent(this, CallService::class.java).setAction(CallService.ACTION_HANGUP))
        } else {
            stopService(Intent(this, CallService::class.java))
        }
        render(S.HOME); setStatus("")
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (Theme.saved(this) == Theme.AUTO) { buildUi(); render(state); if (state == S.HOST) setCode(currentCode); setStatus(statusText, statusError) }
    }

    override fun onResume() {
        super.onResume()
        val live = app.peerIfCreated?.connected == true
        if (state == S.LIVE && !live) { render(S.HOME); setStatus("") }
        else if (state != S.LIVE && live) render(S.LIVE)
    }

    private fun fmt(code: String) = if (code.length == 6) code.substring(0, 3) + "-" + code.substring(3) else code

    private fun setCode(code: String) {
        currentCode = code
        codeCells.forEachIndexed { i, c -> c.text = code.getOrNull(i)?.toString() ?: "·" }
        btnShare.isEnabled = code.length == 6
        btnShare.alpha = if (code.length == 6) 1f else 0.5f
    }

    private fun setStatus(t: String, error: Boolean = false) {
        statusText = t; statusError = error
        val p = Theme.palette(this)
        tvStatus.text = t
        tvStatus.setTextColor(if (error) p.danger else p.text)
        tvStatus.background = ui.raised(if (error) p.dangerSoft else p.softBg, if (error) p.danger else p.softLine, 16f, null, 1.5f)
        tvStatus.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
        tvStatus.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun render(s: S) {
        state = s
        secHome.visibility = if (s == S.HOME) View.VISIBLE else View.GONE
        secHost.visibility = if (s == S.HOST) View.VISIBLE else View.GONE
        secGuest.visibility = if (s == S.GUEST) View.VISIBLE else View.GONE
        secLive.visibility = if (s == S.LIVE) View.VISIBLE else View.GONE
        secSettings.visibility = if (s == S.SETTINGS) View.VISIBLE else View.GONE
        pulse?.cancel()
        if (s == S.HOST) {
            pulse = ObjectAnimator.ofFloat(waitingCat, View.ALPHA, 1f, 0.45f).apply {
                duration = 900; repeatMode = ObjectAnimator.REVERSE; repeatCount = ObjectAnimator.INFINITE
                interpolator = LinearInterpolator(); start()
            }
        }
    }

    private fun reset() {
        app.coordinatorIfCreated?.cancel()
        stopService(Intent(this, CallService::class.java))
        render(S.HOME); setStatus("")
    }

    private fun startSession() {
        app.peer.addStateListener(listener)   // crea el motor de WebRTC solo ahora
        startForegroundService(Intent(this, CallService::class.java))
    }

    /** El micrófono y "mostrar sobre otras apps" son obligatorios; la cámara y las notificaciones son opcionales. */
    private fun ready(): Boolean {
        val optional = listOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions((listOf(Manifest.permission.RECORD_AUDIO) + optional).toTypedArray(), REQ_PERMS)
            askedOptional = true
            Toast.makeText(this, "Acepta los permisos y toca de nuevo", Toast.LENGTH_LONG).show()
            return false
        }
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "Activa \"Mostrar sobre otras apps\" y vuelve", Toast.LENGTH_LONG).show()
            return false
        }
        if (optional.isNotEmpty() && !askedOptional) {
            askedOptional = true
            requestPermissions(optional.toTypedArray(), REQ_PERMS)
        }
        return true
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != REQ_PERMS) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            setStatus("Permisos listos. Toca de nuevo.")
        } else {
            setStatus("Sin micrófono no podemos hablar. Actívalo en Ajustes > Apps > Cine en Pareja > Permisos.", true)
        }
    }

    override fun onDestroy() {
        pulse?.cancel()
        app.peerIfCreated?.removeStateListener(listener)
        // Si se cierra la app mientras se espera a la pareja, se cancela la sala (no queda nada colgado).
        if (!isChangingConfigurations && (state == S.HOST || state == S.GUEST)) {
            app.coordinatorIfCreated?.cancel()
            stopService(Intent(this, CallService::class.java))
        }
        super.onDestroy()
    }
}
