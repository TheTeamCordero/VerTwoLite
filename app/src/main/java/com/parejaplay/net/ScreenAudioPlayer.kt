package com.parejaplay.net

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Reproduce el sonido de la pantalla de la pareja. Cada trozo llega como: 2 bytes de número de orden + audio AAC.
 * El volumen es de este celular (por eso quien recibe lo sube o baja sin molestar a quien transmite).
 * Se enciende solo al llegar sonido y se libera solo tras unos segundos de silencio.
 */
class ScreenAudioPlayer {
    /** 1.0 = tal cual llega; hasta 4.0 para amplificar. */
    @Volatile var gain = 1.5f

    private val queue = LinkedBlockingQueue<ByteArray>(MAX_QUEUE)
    private var running = false
    private var lastSeq = -1
    @Volatile private var stale = false

    /** Lo llama el hilo de WebRTC con cada mensaje del canal de sonido. */
    fun feed(frame: ByteArray) {
        if (frame.size < 4 || frame.size > MAX_FRAME) return
        val seq = ((frame[0].toInt() and 0xFF) shl 8) or (frame[1].toInt() and 0xFF)
        synchronized(this) {
            if (stale) { lastSeq = -1; stale = false }
            if (lastSeq >= 0) {
                val diff = (seq - lastSeq) and 0xFFFF
                if (diff == 0 || diff > 0x8000) return // repetido o llegó tarde
            }
            lastSeq = seq
            if (!running) {
                running = true
                lastSeq = seq
                queue.clear()
                val t = Thread { loop() }
                t.isDaemon = true
                t.name = "pp-screen-audio-rx"
                t.start()
            }
        }
        if (!queue.offer(frame)) {
            queue.poll() // si se atrasa, se pierde lo más viejo
            queue.offer(frame)
        }
    }

    fun stop() {
        synchronized(this) {
            running = false
            lastSeq = -1
        }
        queue.clear()
    }

    private fun isRunning(): Boolean = synchronized(this) { running }

    private fun loop() {
        var dec: MediaCodec? = null
        var track: AudioTrack? = null
        try {
            val d = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1)
            // AAC-LC, 48 kHz, mono
            f.setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0x11, 0x88.toByte())))
            d.configure(f, null, null, 0)
            d.start()
            dec = d
            val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val at = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(min, RATE / 5 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            at.play()
            track = at
            val info = MediaCodec.BufferInfo()
            var idle = 0
            var ptsUs = 0L
            while (isRunning()) {
                val frame = queue.poll(500, TimeUnit.MILLISECONDS)
                if (frame == null) {
                    stale = true
                    idle++
                    if (idle > 12) break // unos 6 s sin sonido: se libera
                    continue
                }
                idle = 0
                val idx = d.dequeueInputBuffer(10_000)
                if (idx >= 0) {
                    val ib = d.getInputBuffer(idx)
                    val len = frame.size - 2
                    if (ib != null && len <= ib.capacity()) {
                        ib.clear()
                        ib.put(frame, 2, len)
                        d.queueInputBuffer(idx, 0, len, ptsUs, 0)
                        ptsUs += 21_333L
                    } else {
                        d.queueInputBuffer(idx, 0, 0, ptsUs, 0)
                    }
                }
                drain(d, at, info)
            }
        } catch (e: Exception) {
            // si el celular no puede decodificar, simplemente no hay sonido de pantalla
        } finally {
            try { track?.stop() } catch (e: Exception) { }
            try { track?.release() } catch (e: Exception) { }
            try { dec?.stop() } catch (e: Exception) { }
            try { dec?.release() } catch (e: Exception) { }
            synchronized(this) { running = false }
        }
    }

    private fun drain(d: MediaCodec, at: AudioTrack, info: MediaCodec.BufferInfo) {
        while (true) {
            val out = d.dequeueOutputBuffer(info, 0)
            if (out == MediaCodec.INFO_TRY_AGAIN_LATER) return
            if (out < 0) continue
            val ob = d.getOutputBuffer(out)
            if (ob != null && info.size > 0) {
                val bytes = ByteArray(info.size)
                ob.position(info.offset)
                ob.limit(info.offset + info.size)
                ob.get(bytes)
                applyGain(bytes)
                at.write(bytes, 0, bytes.size)
            }
            d.releaseOutputBuffer(out, false)
        }
    }

    private fun applyGain(b: ByteArray) {
        val g = gain
        if (g == 1f) return
        var i = 0
        while (i + 1 < b.size) {
            val s = (b[i].toInt() and 0xFF) or (b[i + 1].toInt() shl 8)
            val v = (s * g).toInt()
            val c = if (v > 32767) 32767 else if (v < -32768) -32768 else v
            b[i] = c.toByte()
            b[i + 1] = (c shr 8).toByte()
            i += 2
        }
    }

    private companion object {
        const val RATE = 48000
        const val MAX_QUEUE = 20      // unos 400 ms como máximo
        const val MAX_FRAME = 4096
    }
}
