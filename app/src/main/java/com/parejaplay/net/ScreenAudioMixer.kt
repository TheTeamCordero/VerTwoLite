package com.parejaplay.net

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Captura el sonido que reproduce el celular (película, serie, redes) y lo mezcla con el audio del micrófono
 * que WebRTC va a enviar. Excluye el sonido de esta misma app para no devolverle a la pareja su propia voz.
 */
class ScreenAudioMixer {
    /** Cuánto se oye el sonido de la pantalla (lo fija el receptor). 1.0 = igual que lo captado. */
    @Volatile var gain = 1.2f
    /** Mientras se comparte, "silenciar" se hace aquí (apagar la pista cortaría también la película). */
    @Volatile var micMuted = false
    @Volatile var active = false
        private set

    private var record: AudioRecord? = null
    private val lock = Any()
    private val ring = ShortArray(RING_SIZE)
    private var head = 0
    private var count = 0
    private val tmp = ShortArray(CHUNK)
    private var view: ByteBuffer? = null
    private var viewSrc: ByteBuffer? = null

    fun start(projection: MediaProjection): Boolean {
        if (active) return true
        try {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .excludeUid(Process.myUid())
                .build()
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(maxOf(min * 2, 8192))
                .setAudioPlaybackCaptureConfig(cfg)
                .build()
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            synchronized(lock) { head = 0; count = 0 }
            rec.startRecording()
            record = rec
            active = true
            val t = Thread { loop(rec) }
            t.isDaemon = true
            t.name = "pp-screen-audio"
            t.start()
            return true
        } catch (e: Exception) {
            stop()
            return false
        }
    }

    fun stop() {
        active = false
        val rec = record
        record = null
        try { rec?.stop() } catch (e: Exception) { }
        try { rec?.release() } catch (e: Exception) { }
        synchronized(lock) { head = 0; count = 0 }
        view = null
        viewSrc = null
    }

    private fun loop(rec: AudioRecord) {
        val buf = ShortArray(CHUNK)
        while (active) {
            val n = rec.read(buf, 0, buf.size)
            if (n < 0) break
            if (n == 0) { Thread.sleep(5); continue }
            push(buf, n)
        }
    }

    private fun push(src: ShortArray, n: Int) {
        synchronized(lock) {
            for (i in 0 until n) {
                if (count == RING_SIZE) { head = (head + 1) % RING_SIZE; count-- }
                ring[(head + count) % RING_SIZE] = src[i]
                count++
            }
            val over = count - MAX_LATENCY // se descarta lo más viejo para no ir atrasado
            if (over > 0) { head = (head + over) % RING_SIZE; count -= over }
        }
    }

    private fun pull(dst: ShortArray, n: Int): Int {
        synchronized(lock) {
            val k = minOf(n, count)
            for (i in 0 until k) dst[i] = ring[(head + i) % RING_SIZE]
            head = (head + k) % RING_SIZE
            count -= k
            return k
        }
    }

    private fun viewOf(b: ByteBuffer): ByteBuffer {
        val cur = view
        if (cur != null && viewSrc === b) return cur
        val nv = b.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        nv.clear()
        view = nv
        viewSrc = b
        return nv
    }

    /** WebRTC lo llama cada ~10 ms con el audio del micrófono (16 bits). Aquí se le suma el sonido de la pantalla. */
    fun mix(buffer: ByteBuffer, bytesRead: Int, sampleRate: Int, channels: Int) {
        if (!active || sampleRate != RATE || channels != 1) return
        val v = viewOf(buffer)
        val total = minOf(bytesRead, v.capacity()) / 2
        val g = gain
        val muted = micMuted
        var done = 0
        while (done < total) {
            val take = minOf(CHUNK, total - done)
            val got = pull(tmp, take)
            for (i in 0 until take) {
                val idx = (done + i) * 2
                val mic = if (muted) 0 else v.getShort(idx).toInt()
                val sys = if (i < got) (tmp[i] * g).toInt() else 0
                val sum = mic + sys
                v.putShort(idx, (if (sum > 32767) 32767 else if (sum < -32768) -32768 else sum).toShort())
            }
            done += take
        }
    }

    private companion object {
        const val RATE = 48000
        const val CHUNK = 960
        const val RING_SIZE = 24000
        const val MAX_LATENCY = 9600
    }
}
