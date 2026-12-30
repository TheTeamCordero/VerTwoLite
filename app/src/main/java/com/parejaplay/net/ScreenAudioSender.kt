package com.parejaplay.net

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Process

/**
 * Captura el sonido que reproduce el celular (película, serie, redes) y lo comprime en AAC (48 kbps, mono).
 * Cada trozo comprimido se entrega a onFrame para enviarlo a la pareja por su propio canal.
 * Se excluye el sonido de esta misma app para no devolverle a la pareja su propia voz.
 */
class ScreenAudioSender(private val onFrame: (ByteArray) -> Unit) {
    @Volatile private var active = false
    private var record: AudioRecord? = null
    private var encoder: MediaCodec? = null
    private var thread: Thread? = null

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
                .setBufferSizeInBytes(maxOf(min * 2, FRAME_BYTES * 4))
                .setAudioPlaybackCaptureConfig(cfg)
                .build()
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1)
            mf.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            mf.setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            mf.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_BYTES * 4)
            enc.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            rec.startRecording()
            record = rec
            encoder = enc
            active = true
            val t = Thread { loop(rec, enc) }
            t.isDaemon = true
            t.name = "pp-screen-audio-tx"
            t.start()
            thread = t
            return true
        } catch (e: Exception) {
            stop()
            return false
        }
    }

    fun stop() {
        active = false
        val rec = record
        val enc = encoder
        record = null
        encoder = null
        try { rec?.stop() } catch (e: Exception) { }      // desbloquea la lectura
        try { thread?.join(300) } catch (e: Exception) { }
        thread = null
        try { enc?.stop() } catch (e: Exception) { }
        try { enc?.release() } catch (e: Exception) { }
        try { rec?.release() } catch (e: Exception) { }
    }

    private fun loop(rec: AudioRecord, enc: MediaCodec) {
        val pcm = ByteArray(FRAME_BYTES)
        val info = MediaCodec.BufferInfo()
        var ptsUs = 0L
        try {
            while (active) {
                val n = readFully(rec, pcm)
                if (n <= 0) break
                val idx = enc.dequeueInputBuffer(20_000)
                if (idx >= 0) {
                    val buf = enc.getInputBuffer(idx)
                    if (buf != null) {
                        buf.clear()
                        buf.put(pcm, 0, n)
                    }
                    enc.queueInputBuffer(idx, 0, n, ptsUs, 0)
                    ptsUs += (n / 2) * 1_000_000L / RATE
                }
                drain(enc, info)
            }
        } catch (e: Exception) { }
    }

    private fun readFully(rec: AudioRecord, buf: ByteArray): Int {
        var got = 0
        while (active && got < buf.size) {
            val n = rec.read(buf, got, buf.size - got)
            if (n < 0) return if (got > 0) got else n
            if (n == 0) Thread.sleep(2)
            got += n
        }
        return got
    }

    private fun drain(enc: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val out = enc.dequeueOutputBuffer(info, 0)
            if (out == MediaCodec.INFO_TRY_AGAIN_LATER) return
            if (out < 0) continue
            val ob = enc.getOutputBuffer(out)
            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
            if (ob != null && info.size > 0 && !isConfig) {
                val bytes = ByteArray(info.size)
                ob.position(info.offset)
                ob.limit(info.offset + info.size)
                ob.get(bytes)
                onFrame(bytes)
            }
            enc.releaseOutputBuffer(out, false)
        }
    }

    private companion object {
        const val RATE = 48000
        const val BITRATE = 48000
        const val FRAME_BYTES = 2048 // 1024 muestras de 16 bits = 21 ms
    }
}
