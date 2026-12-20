package com.parejaplay

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.parejaplay.net.NtfySignaling
import com.parejaplay.net.PrivateSignaling
import com.parejaplay.net.RoomCoordinator
import com.parejaplay.net.SignalingChannel
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private companion object {
        val BLUE = 0xFF3A5BD9.toInt()
        val PURPLE = 0xFF8E3FD1.toInt()
        val DEEP = 0xFF2B2A6B.toInt()
        val GRAY = 0xFF6B7280.toInt()
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
    }

    private enum class S { HOME, HOST, GUEST, LIVE }

    private val peer get() = (application as App).peer
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private lateinit var coord: RoomCoordinator
    private lateinit var tvMode: TextView

    private fun serverUrl() = prefs.getString("server", "") ?: ""

    private fun newCoord(): RoomCoordinator {
        val u = serverUrl()
        val sig: SignalingChannel = if (u.isEmpty()) NtfySignaling() else PrivateSignaling(u)
        return RoomCoordinator(peer, sig)
    }

    private fun refreshMode() {
        tvMode.text = if (serverUrl().isEmpty()) "Conexión: servicio público" else "Conexión: servidor privado 🔒"
    }

    private fun showServerDialog() {
        val et = EditText(this).apply {
            hint = "https://tu-dominio.ngrok-free.app"; setText(serverUrl())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true; setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        AlertDialog.Builder(this)
            .setTitle("Servidor privado")
            .setMessage("Escribe la dirección que muestra el programa Servidor Cordero en tu PC. Los dos celulares deben usar la misma.")
            .setView(et)
            .setPositiveButton("Guardar") { _, _ ->
                var u = et.text.toString().trim().trimEnd('/')
                if (u.isNotEmpty() && !u.startsWith("http")) u = "https://$u"
                prefs.edit().putString("server", u).apply()
                coord = newCoord(); refreshMode()
                if (u.isNotEmpty()) thread {
                    val ok = PrivateSignaling(u).health()
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (ok) "✅ Servidor privado conectado" else "⚠️ Guardado, pero no responde. ¿Está abierto en tu PC?",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .setNeutralButton("Usar público") { _, _ ->
                prefs.edit().remove("server").apply(); coord = newCoord(); refreshMode()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
    private var state = S.HOME

    private lateinit var tvStatus: TextView
    private lateinit var secHome: LinearLayout
    private lateinit var secHost: LinearLayout
    private lateinit var secGuest: LinearLayout
    private lateinit var secLive: LinearLayout
    private lateinit var tvCode: TextView
    private lateinit var btnShare: Button
    private lateinit var etCode: EditText

    private val listener: (String) -> Unit = { s ->
        runOnUiThread {
            when (s) {
                "connected" -> { render(S.LIVE); setStatus("") }
                "lost" -> setStatus("⚠️ Conexión inestable, reintentando…")
                "failed" -> { reset(); setStatus("❌ No se pudo conectar. Prueben con la misma red Wi‑Fi.") }
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat(); setColor(color)
        if (stroke != null) setStroke(dp(2), stroke)
    }

    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun primary(t: String) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 16f; setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD; stateListAnimator = null
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(BLUE, PURPLE))
            .apply { cornerRadius = dp(28).toFloat() }
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(56)).apply { topMargin = dp(12) }
    }

    private fun secondary(t: String) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 16f; setTextColor(PURPLE)
        typeface = Typeface.DEFAULT_BOLD; stateListAnimator = null
        background = rounded(Color.WHITE, 28, PURPLE)
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(56)).apply { topMargin = dp(12) }
    }

    private fun section() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        coord = newCoord()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF2F4FD8.toInt(), 0xFF6B3FD4.toInt(), 0xFF9C3AC2.toInt())
            )
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, dp(24))
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = rounded(Color.WHITE, 28)
            elevation = dp(6).toFloat()
        }
        col.addView(logo, LinearLayout.LayoutParams(dp(96), dp(96)))
        col.addView(text("Cine en Pareja", 28f, Color.WHITE, true).apply { setPadding(0, dp(16), 0, 0) })
        col.addView(text("Vean juntos, aunque estén lejos", 14f, 0xCCFFFFFF.toInt()))

        // Tarjeta blanca
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.WHITE, 28)
            elevation = dp(10).toFloat()
            setPadding(dp(22), dp(22), dp(22), dp(22))
        }
        col.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            setMargins(dp(24), dp(28), dp(24), 0)
        })

        tvStatus = text("", 14f, DEEP).apply {
            background = rounded(0xFFF1EEFF.toInt(), 16)
            setPadding(dp(12), dp(10), dp(12), dp(10)); visibility = View.GONE
        }
        card.addView(tvStatus, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })

        // --- Inicio ---
        secHome = section()
        val btnHost = primary("🎬  Crear sala")
        val btnGuest = secondary("🔑  Unirme con un código")
        secHome.addView(btnHost); secHome.addView(btnGuest)
        secHome.addView(text("Uno crea la sala y el otro se une con el código de 6 letras.", 13f, GRAY)
            .apply { setPadding(0, dp(16), 0, 0) })
        tvMode = text("", 12f, GRAY).apply { setPadding(0, dp(18), 0, 0) }
        secHome.addView(tvMode)
        secHome.addView(text("⚙️ Configurar servidor privado", 13f, PURPLE, true).apply {
            setPadding(dp(8), dp(8), dp(8), dp(4)); setOnClickListener { showServerDialog() }
        })

        // --- Anfitrión ---
        secHost = section()
        tvCode = text("······", 40f, DEEP, true).apply { letterSpacing = 0.15f; setPadding(0, dp(6), 0, dp(6)) }
        btnShare = primary("📤  Compartir código")
        secHost.addView(text("Tu código de sala", 14f, GRAY))
        secHost.addView(tvCode)
        secHost.addView(text("Envíaselo a tu pareja por WhatsApp o díctaselo.", 13f, GRAY))
        secHost.addView(btnShare)
        secHost.addView(secondary("Cancelar").apply { setOnClickListener { reset() } })

        // --- Invitado ---
        secGuest = section()
        etCode = EditText(this).apply {
            hint = "ABC-123"; textSize = 26f; gravity = Gravity.CENTER
            setTextColor(DEEP); setHintTextColor(0xFF9CA3AF.toInt())
            typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(7)); isSingleLine = true
            background = rounded(0xFFF3F4F6.toInt(), 18)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val btnJoin = primary("Conectar")
        secGuest.addView(text("Escribe el código de tu pareja", 14f, GRAY).apply { setPadding(0, 0, 0, dp(10)) })
        secGuest.addView(etCode, LinearLayout.LayoutParams(MATCH, WRAP))
        secGuest.addView(btnJoin)
        secGuest.addView(secondary("Cancelar").apply { setOnClickListener { reset() } })

        // --- Conectados ---
        secLive = section()
        secLive.addView(text("✅", 44f, DEEP))
        secLive.addView(text("¡Conectados!", 22f, DEEP, true))
        secLive.addView(text("Abre Claro video y usa la burbuja 🎬 flotante para el chat, la cámara y la pausa sincronizada.", 14f, GRAY)
            .apply { setPadding(0, dp(8), 0, dp(8)) })
        secLive.addView(secondary("Terminar sesión").apply { setOnClickListener { reset() } })

        listOf(secHome, secHost, secGuest, secLive).forEach { card.addView(it) }

        val scroll = ScrollView(this).apply { isFillViewport = true; addView(col) }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(text("The Team Cordero", 13f, 0xB3FFFFFF.toInt(), true).apply {
            letterSpacing = 0.1f; setPadding(0, dp(10), 0, dp(14))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)

        // --- Acciones ---
        btnHost.setOnClickListener {
            if (!ready()) return@setOnClickListener
            startSession()
            tvCode.text = "······"; btnShare.isEnabled = false
            render(S.HOST)
            coord.host(
                onCode = { code -> tvCode.text = fmt(code); btnShare.isEnabled = true },
                onStatus = { setStatus(it) },
                onError = { reset(); setStatus(it) }
            )
        }
        btnGuest.setOnClickListener {
            if (!ready()) return@setOnClickListener
            startSession(); etCode.setText(""); render(S.GUEST); etCode.requestFocus()
        }
        btnJoin.setOnClickListener {
            val code = etCode.text.toString().uppercase().filter { it.isLetterOrDigit() }
            if (code.length != 6) { setStatus("El código tiene 6 caracteres."); return@setOnClickListener }
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(etCode.windowToken, 0)
            coord.join(code, onStatus = { setStatus(it) }, onError = { reset(); setStatus(it) })
        }
        btnShare.setOnClickListener {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "🎬 Cine en Pareja: entra a mi sala con el código ${tvCode.text}")
            }, "Compartir código"))
        }

        peer.addStateListener(listener)
        render(if (peer.connected) S.LIVE else S.HOME)
        refreshMode()
    }

    override fun onResume() {
        super.onResume()
        if (state == S.LIVE && !peer.connected) { render(S.HOME); setStatus("") }
        else if (state != S.LIVE && peer.connected) render(S.LIVE)
    }

    private fun fmt(code: String) = code.substring(0, 3) + "-" + code.substring(3)

    private fun setStatus(t: String) {
        tvStatus.text = t
        tvStatus.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun render(s: S) {
        state = s
        secHome.visibility = if (s == S.HOME) View.VISIBLE else View.GONE
        secHost.visibility = if (s == S.HOST) View.VISIBLE else View.GONE
        secGuest.visibility = if (s == S.GUEST) View.VISIBLE else View.GONE
        secLive.visibility = if (s == S.LIVE) View.VISIBLE else View.GONE
    }

    private fun reset() {
        coord.cancel()
        stopService(Intent(this, CallService::class.java))
        render(S.HOME); setStatus("")
    }

    private fun startSession() { startForegroundService(Intent(this, CallService::class.java)) }

    private fun ready(): Boolean {
        val need = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), 1)
            Toast.makeText(this, "Acepta los permisos y toca de nuevo", Toast.LENGTH_LONG).show()
            return false
        }
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "Activa \"Mostrar sobre otras apps\" y vuelve", Toast.LENGTH_LONG).show()
            return false
        }
        return true
    }

    override fun onDestroy() { peer.removeStateListener(listener); super.onDestroy() }
}
