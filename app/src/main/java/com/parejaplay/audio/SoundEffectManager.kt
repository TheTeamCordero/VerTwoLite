package com.parejaplay.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

enum class Sound { JOIN, LEAVE, TICK, GO_PLAY, GO_PAUSE, HEART }

/**
 * Efectos suaves y cortos, generados por código (no hay archivos de audio que pesen) y precargados en un SoundPool
 * para que suenen al instante. Usan el canal de "sonificación": respetan el modo silencio y no entran al micrófono
 * ni a la pantalla compartida.
 */
class SoundEffectManager(ctx: Context, private val volume: () -> Float) {
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
    private val ids = HashMap<Sound, Int>()

    init {
        for (s in Sound.values()) {
            try {
                val f = File(ctx.cacheDir, "fx_" + s.name.lowercase() + ".wav")
                if (!f.exists()) f.writeBytes(wav(synth(s)))
                ids[s] = pool.load(f.absolutePath, 1)
            } catch (e: Exception) { }
        }
    }

    fun play(s: Sound) {
        val v = volume()
        if (v <= 0f) return
        val id = ids[s] ?: return
        try { pool.play(id, v, v, 1, 0, 1f) } catch (e: Exception) { }
    }

    fun release() {
        try { pool.release() } catch (e: Exception) { }
    }

    private fun synth(s: Sound): ShortArray = when (s) {
        Sound.JOIN -> seq(listOf(523.3 to 0.10, 659.3 to 0.10, 784.0 to 0.22))
        Sound.LEAVE -> seq(listOf(784.0 to 0.10, 659.3 to 0.10, 523.3 to 0.24))
        Sound.TICK -> seq(listOf(880.0 to 0.07))
        Sound.GO_PLAY -> tone(listOf(784.0, 1046.5, 1318.5), 0.35)
        Sound.GO_PAUSE -> tone(listOf(523.3, 392.0, 261.6), 0.35)
        Sound.HEART -> seq(listOf(784.0 to 0.09, 1046.5 to 0.20))
    }

    private fun tone(freqs: List<Double>, sec: Double): ShortArray {
        val n = (RATE * sec).toInt()
        val out = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            val env = min(1.0, i / (RATE * 0.005)) * exp(-3.5 * t / sec) // ataque de 5 ms y caída suave
            var v = 0.0
            for (f in freqs) v += sin(2.0 * PI * f * t)
            out[i] = (v / freqs.size * env * 0.45 * 32767.0).toInt().toShort()
        }
        return out
    }

    private fun seq(notes: List<Pair<Double, Double>>): ShortArray {
        val parts = notes.map { tone(listOf(it.first), it.second) }
        var total = 0
        for (p in parts) total += p.size
        val out = ShortArray(total)
        var pos = 0
        for (p in parts) { System.arraycopy(p, 0, out, pos, p.size); pos += p.size }
        return out
    }

    private fun wav(pcm: ShortArray): ByteArray {
        val dataLen = pcm.size * 2
        val b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + dataLen); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16)
        b.putShort(1); b.putShort(1); b.putInt(RATE); b.putInt(RATE * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataLen)
        for (v in pcm) b.putShort(v)
        return b.array()
    }

    private companion object {
        const val RATE = 22050
    }
}
