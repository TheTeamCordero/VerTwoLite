package com.parejaplay.net

import android.util.Base64
import org.webrtc.SessionDescription
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Convierte la descripción de sesión en un código corto para enviar por WhatsApp. */
object SessionCode {
    private const val FLAGS = Base64.NO_WRAP or Base64.URL_SAFE

    fun encode(d: SessionDescription): String {
        val raw = (d.type.canonicalForm() + "\n" + d.description).toByteArray()
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(raw) }
        return Base64.encodeToString(bos.toByteArray(), FLAGS)
    }

    fun decode(code: String): SessionDescription {
        val clean = code.filter { !it.isWhitespace() }
        val bytes = Base64.decode(clean, FLAGS)
        val txt = GZIPInputStream(ByteArrayInputStream(bytes)).readBytes().decodeToString()
        val i = txt.indexOf('\n')
        return SessionDescription(
            SessionDescription.Type.fromCanonicalForm(txt.substring(0, i)),
            txt.substring(i + 1)
        )
    }
}
