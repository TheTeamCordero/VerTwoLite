package com.parejaplay

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.*

class MainActivity : Activity() {
    private val peer get() = (application as App).peer
    private var mode = ""
    private lateinit var tvStep: TextView
    private lateinit var tvStatus: TextView
    private lateinit var etIn: EditText
    private lateinit var etOut: EditText
    private lateinit var btnGo: Button
    private lateinit var btnShare: Button

    private val listener: (String) -> Unit = { s ->
        runOnUiThread {
            tvStatus.text = when (s) {
                "connected" -> "✅ Conectados. Abre Claro video y usa la burbuja 🎬 flotante."
                "lost" -> "⚠️ Conexión inestable, reintentando…"
                "failed" -> "❌ No se pudo conectar. Intenten de nuevo (mejor con la misma red Wi‑Fi)."
                else -> s
            }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val d = resources.displayMetrics.density
        fun pad(v: Int) = (v * d).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad(20), pad(32), pad(20), pad(20)) }
        col.addView(TextView(this).apply { text = "🎬 Cine en Pareja"; textSize = 26f })
        tvStatus = TextView(this).apply { text = "Sin conexión"; textSize = 15f; setPadding(0, pad(8), 0, pad(12)) }
        col.addView(tvStatus)

        val btnHost = Button(this).apply { text = "Crear sala (yo invito)" }
        val btnGuest = Button(this).apply { text = "Unirme (mi pareja me invitó)" }
        tvStep = TextView(this).apply { textSize = 15f; setPadding(0, pad(12), 0, pad(4)) }
        etOut = EditText(this).apply { visibility = View.GONE; textSize = 11f; maxLines = 4; keyListener = null }
        btnShare = Button(this).apply { text = "Enviar código por WhatsApp"; visibility = View.GONE }
        etIn = EditText(this).apply { visibility = View.GONE; textSize = 11f; maxLines = 4 }
        btnGo = Button(this).apply { visibility = View.GONE }
        listOf(btnHost, btnGuest, tvStep, etOut, btnShare, etIn, btnGo).forEach { col.addView(it) }
        setContentView(ScrollView(this).apply { addView(col) })

        btnHost.setOnClickListener {
            if (!ready()) return@setOnClickListener
            mode = "host"; startSession()
            tvStep.text = "1) Espera unos segundos y envía este código a tu pareja:"
            etOut.setText("Generando…"); etOut.visibility = View.VISIBLE
            peer.createOffer { code ->
                runOnUiThread {
                    etOut.setText(code); btnShare.visibility = View.VISIBLE
                    tvStep.text = "1) Envía este código. 2) Cuando tu pareja te responda, pégalo abajo:"
                    etIn.hint = "Pega aquí la respuesta de tu pareja"; etIn.visibility = View.VISIBLE
                    btnGo.text = "Conectar"; btnGo.visibility = View.VISIBLE
                }
            }
        }
        btnGuest.setOnClickListener {
            if (!ready()) return@setOnClickListener
            mode = "guest"; startSession()
            tvStep.text = "Pega el código que te envió tu pareja:"
            etIn.hint = "Código de tu pareja"; etIn.visibility = View.VISIBLE
            btnGo.text = "Generar mi respuesta"; btnGo.visibility = View.VISIBLE
        }
        btnGo.setOnClickListener {
            val code = etIn.text.toString()
            try {
                if (mode == "host") {
                    peer.acceptAnswer(code); tvStatus.text = "Conectando…"
                } else {
                    tvStatus.text = "Generando respuesta…"
                    peer.acceptOffer(code) { ans ->
                        runOnUiThread {
                            etOut.setText(ans); etOut.visibility = View.VISIBLE; btnShare.visibility = View.VISIBLE
                            tvStep.text = "Envía esta respuesta a tu pareja. Se conectará solo. Ya puedes abrir Claro video."
                            tvStatus.text = "Esperando a tu pareja…"
                        }
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Código inválido. Cópialo completo.", Toast.LENGTH_LONG).show()
            }
        }
        btnShare.setOnClickListener {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(Intent.EXTRA_TEXT, etOut.text.toString())
            }, "Enviar código"))
        }
        peer.addStateListener(listener)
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
