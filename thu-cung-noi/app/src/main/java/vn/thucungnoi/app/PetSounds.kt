package vn.thucungnoi.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Tiếng kêu được tổng hợp bằng phép tính, không dùng tệp âm thanh nào. */
object PetVoice {
    const val RATE = 22050

    fun synth(species: Species, event: PetEvent): ShortArray = when (event) {
        PetEvent.PURR -> purr()
        PetEvent.DIZZY -> tone(0.7f, 0.22f) { t -> 620f - 380f * t + 60f * sin(t * 50f) }
        PetEvent.CALL -> when (species) {
            Species.CAT -> tone(0.48f, 0.3f, bright = 0.55f) { t -> if (t < 0.3f) 520f + 900f * t else 790f - 480f * (t - 0.3f) }
            Species.DOG -> join(bark(), silence(0.07f), bark())
            Species.CAPYBARA -> tone(0.26f, 0.2f, bright = 0.1f) { t -> 900f + 700f * t }
            Species.PIG -> join(grunt(0.16f), silence(0.06f), grunt(0.24f))
            Species.PENGUIN -> tone(0.36f, 0.26f, bright = 0.8f) { t -> 330f + 40f * sin(t * 120f) - 60f * t }
            Species.RACCOON -> join(*Array(5) { i -> join(tone(0.05f, 0.22f, 0.4f) { t -> 780f + 40f * i - 200f * t }, silence(0.03f)) })
        }
    }

    /** [bright] là độ lớn của các họa âm; [pitch] nhận thời gian đã chuẩn hóa 0..1 và trả về Hz. */
    private fun tone(sec: Float, gain: Float, bright: Float = 0.3f, pitch: (Float) -> Float): ShortArray {
        val n = (sec * RATE).toInt()
        var ph = 0.0
        return ShortArray(n) { i ->
            val t = i / n.toFloat()
            ph += 2 * PI * pitch(t) / RATE
            val v = sin(ph) + bright * sin(2 * ph) + bright * 0.6 * sin(3 * ph) + bright * 0.3 * sin(4 * ph)
            sample(v / (1 + 1.9 * bright) * gain * envelope(t))
        }
    }

    private fun bark(): ShortArray {
        val n = (0.13f * RATE).toInt()
        val r = Random(7)
        var ph = 0.0
        return ShortArray(n) { i ->
            val t = i / n.toFloat()
            ph += 2 * PI * (430 - 230 * t) / RATE
            val v = 0.6 * sin(ph) + 0.35 * sin(2 * ph) + 0.25 * (r.nextDouble() * 2 - 1) * exp(-5.0 * t)
            sample(v * 0.38 * envelope(t))
        }
    }

    private fun grunt(sec: Float): ShortArray {
        val n = (sec * RATE).toInt()
        val r = Random(3)
        var ph = 0.0
        var low = 0.0
        return ShortArray(n) { i ->
            val t = i / n.toFloat()
            ph += 2 * PI * (120 + 30 * sin(t * PI)) / RATE
            low += 0.25 * ((r.nextDouble() * 2 - 1) - low)
            val buzz = sin(ph) + 0.7 * sin(2 * ph) + 0.6 * sin(3 * ph) + 0.4 * sin(5 * ph)
            sample((buzz * 0.3 + low * 0.9) * 0.4 * envelope(t))
        }
    }

    private fun purr(): ShortArray {
        val n = (1.2f * RATE).toInt()
        val r = Random(5)
        var low = 0.0
        return ShortArray(n) { i ->
            val s = i / RATE.toDouble()
            low += 0.09 * ((r.nextDouble() * 2 - 1) - low)
            val beat = 0.5 + 0.5 * sin(2 * PI * 24 * s)
            sample(low * beat * beat * 0.9 * envelope(i / n.toFloat()))
        }
    }

    private fun silence(sec: Float) = ShortArray((sec * RATE).toInt())
    private fun join(vararg parts: ShortArray) = parts.fold(ShortArray(0)) { a, b -> a + b }
    private fun envelope(t: Float) = minOf(1f, t / 0.08f, (1f - t) / 0.25f).coerceAtLeast(0f)
    private fun sample(v: Double) = (v.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
}

class PetSounds {
    private val worker = Executors.newSingleThreadExecutor()
    private var lastAt = 0L

    fun play(species: Species, event: PetEvent) {
        val now = System.currentTimeMillis()
        if (now - lastAt < 250) return
        lastAt = now
        worker.execute {
            // Thiếu tiếng thì con vật vẫn chạy, nên chỉ ghi lại lỗi.
            try { playNow(PetVoice.synth(species, event)) } catch (e: Exception) { Log.w("PetSounds", "Không phát được tiếng", e) }
        }
    }

    private fun playNow(pcm: ShortArray) {
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(PetVoice.RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep(pcm.size * 1000L / PetVoice.RATE + 80)
        } finally {
            track.release()
        }
    }

    fun close() { worker.shutdownNow() }
}
