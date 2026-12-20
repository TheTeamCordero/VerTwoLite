package com.parejaplay.net

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Nombre del buzón: se calcula a partir del código, nadie puede adivinarlo ni listarlo. */
object Topic {
    fun of(room: String, kind: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest("parejaplay:$room".toByteArray())
        return "pp" + h.take(10).joinToString("") { "%02x".format(it) } + kind
    }
}

/** Buzón en tu propio servidor (programa Servidor Cordero en tu PC). */
class PrivateSignaling(private val base: String) : SignalingChannel {
    @Volatile private var conn: HttpURLConnection? = null

    private fun url(path: String) = URL(base.trimEnd('/') + path)

    override fun publish(room: String, kind: String, data: String) {
        val c = url("/r/" + Topic.of(room, kind)).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "PUT"; c.doOutput = true
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
            c.setRequestProperty("ngrok-skip-browser-warning", "1")
            c.outputStream.use { it.write(data.toByteArray()) }
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
        } finally { c.disconnect() }
    }

    override fun await(room: String, kind: String, timeoutMs: Long, cancelled: () -> Boolean): String? {
        val end = System.currentTimeMillis() + timeoutMs
        var answered = false
        var lastErr: IOException? = null
        while (!cancelled() && System.currentTimeMillis() < end) {
            val secs = ((end - System.currentTimeMillis()) / 1000).toInt().coerceIn(1, 25)
            val c = url("/r/" + Topic.of(room, kind) + "?wait=" + secs).openConnection() as HttpURLConnection
            conn = c
            try {
                c.connectTimeout = 8000
                c.readTimeout = (secs + 10) * 1000
                c.setRequestProperty("ngrok-skip-browser-warning", "1")
                when (c.responseCode) {
                    200 -> { answered = true; return c.inputStream.bufferedReader().use { it.readText() } }
                    204 -> answered = true
                    else -> throw IOException("HTTP ${c.responseCode}")
                }
            } catch (e: IOException) {
                lastErr = e
                if (cancelled()) return null
                try { Thread.sleep(2000) } catch (ie: InterruptedException) { return null }
            } finally { c.disconnect() }
        }
        val err = lastErr
        if (!answered && err != null) throw err
        return null
    }

    override fun abort() { conn?.disconnect() }

    fun health(): Boolean = try {
        val c = url("/health").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6000; c.readTimeout = 6000
            c.setRequestProperty("ngrok-skip-browser-warning", "1")
            c.responseCode == 200 && c.inputStream.bufferedReader().use { it.readText() }.trim() == "ok"
        } finally { c.disconnect() }
    } catch (e: Exception) { false }
}
