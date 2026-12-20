package com.parejaplay.net

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest

/** Buzón temporal para que los dos celulares se encuentren con un código corto. */
interface SignalingChannel {
    fun publish(room: String, kind: String, data: String)
    fun await(room: String, kind: String, timeoutMs: Long, cancelled: () -> Boolean): String?
    fun abort()
}

/** Implementación con ntfy.sh (servicio público gratuito, sin cuenta). */
class NtfySignaling : SignalingChannel {
    private val base = "https://ntfy.sh/"
    @Volatile private var conn: HttpURLConnection? = null

    private fun topic(room: String, kind: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest("parejaplay:$room".toByteArray())
        return "pp" + h.take(10).joinToString("") { "%02x".format(it) } + kind
    }

    override fun publish(room: String, kind: String, data: String) {
        val c = URL(base + topic(room, kind)).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.outputStream.use { it.write(data.toByteArray()) }
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
        } finally { c.disconnect() }
    }

    override fun await(room: String, kind: String, timeoutMs: Long, cancelled: () -> Boolean): String? {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cancelled() && System.currentTimeMillis() < end) {
            val left = (end - System.currentTimeMillis()).toInt().coerceAtLeast(1000)
            val c = URL(base + topic(room, kind) + "/json?since=all").openConnection() as HttpURLConnection
            conn = c
            try {
                c.connectTimeout = 8000
                c.readTimeout = minOf(left, 60000)
                c.inputStream.bufferedReader().use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.isBlank()) continue
                        val j = JSONObject(line)
                        if (j.optString("event") == "message") return j.optString("message")
                    }
                }
            } catch (e: SocketTimeoutException) {
                // sin mensajes aún, seguimos esperando
            } catch (e: IOException) {
                if (cancelled()) return null
                try { Thread.sleep(2000) } catch (ie: InterruptedException) { return null }
            } finally { c.disconnect() }
        }
        return null
    }

    override fun abort() { conn?.disconnect() }
}
