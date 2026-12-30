package io.github.frekanscalar.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Bant sınırlı yeniden örnekleme: Kaiser pencereli sinc, çok fazlı.
 *
 * Oran rasyonel olduğu için her faz tam olarak tabloda bulunur (432/440 = 54/55
 * için 55 faz); fazlar arası ara değerleme hatası yoktur. Çıkış örneği n, giriş
 * zamanı n * num / den anına karşılık gelir; gecikme eklenmez.
 *
 * Girdi ve çıktı kanalları iç içe (interleaved) float dizilerdir.
 */
class SincResampler(private val ratio: Ratio, private val channels: Int) {
    private val cutoff = CUTOFF * min(1.0, 1.0 / ratio.value)

    /** Yarım süzgeç uzunluğu (giriş örneği). Hızlandırmada süzgeç uzar. */
    private val half = ceil(BASE_HALF_TAPS * maxOf(1.0, ratio.value)).toInt()
    private val taps = 2 * half
    private val table: Array<FloatArray> = Array(ratio.den) { phase -> kernel(phase.toDouble() / ratio.den) }

    private var buffer = FloatArray((taps + 8192) * channels)
    private var frames = 0 // tampondaki kare sayısı
    private var position = 0 // sıradaki çıktının tam giriş konumu (tamponda)
    private var phase = 0
    private var dropped = 0L // tampondan atılan kare sayısı
    private var realFrames = 0L // alınan gerçek giriş (ön doldurma hariç)

    init {
        reset()
    }

    fun reset() {
        frames = half - 1
        buffer.fill(0f, 0, frames * channels)
        position = half - 1
        phase = 0
        dropped = 0L
        realFrames = 0L
    }

    /** [inputFrames] kare eklendiğinde üretilebilecek en çok çıktı karesi. */
    fun maxOutputFrames(inputFrames: Int): Int =
        (((frames + inputFrames + half).toLong() * ratio.den) / ratio.num).toInt() + 2

    fun push(input: FloatArray, inputFrames: Int) {
        reserve(inputFrames)
        System.arraycopy(input, 0, buffer, frames * channels, inputFrames * channels)
        frames += inputFrames
        realFrames += inputFrames
    }

    /** Hazır olan çıktıyı yazar, kare sayısını döndürür. */
    fun pull(output: FloatArray): Int = produce(output, Long.MAX_VALUE)

    /** Akış sonu: eksik geleceği sıfır sayıp kalan çıktıyı yazar. */
    fun drain(output: FloatArray): Int {
        reserve(half)
        buffer.fill(0f, frames * channels, (frames + half) * channels)
        frames += half
        val end = half - 1 + realFrames // son gerçek örnekten sonrası çıktı üretmez
        val count = produce(output, end)
        return count
    }

    private fun produce(output: FloatArray, endPosition: Long): Int {
        var count = 0
        val capacity = output.size / channels
        while (position + half < frames && dropped + position < endPosition && count < capacity) {
            val coefficients = table[phase]
            val first = (position - half + 1) * channels
            for (channel in 0 until channels) {
                var sum = 0.0
                var index = first + channel
                for (k in 0 until taps) {
                    sum += (buffer[index] * coefficients[k]).toDouble()
                    index += channels
                }
                output[count * channels + channel] = sum.toFloat()
            }
            count++
            phase += ratio.num
            position += phase / ratio.den
            phase %= ratio.den
        }
        compact()
        return count
    }

    private fun compact() {
        val unused = min(position - half + 1, frames)
        if (unused <= 0) return
        System.arraycopy(buffer, unused * channels, buffer, 0, (frames - unused) * channels)
        frames -= unused
        position -= unused
        dropped += unused
    }

    private fun reserve(extra: Int) {
        val needed = (frames + extra) * channels
        if (needed > buffer.size) buffer = buffer.copyOf(maxOf(needed, buffer.size * 2))
    }

    private fun kernel(fraction: Double): FloatArray {
        val values = DoubleArray(taps) { k ->
            val x = k - half + 1 - fraction
            val edge = x / half
            val window = if (edge * edge >= 1.0) 0.0 else bessel0(BETA * sqrt(1 - edge * edge)) / bessel0(BETA)
            val arg = PI * cutoff * x
            val sinc = if (arg == 0.0) 1.0 else sin(arg) / arg
            cutoff * sinc * window
        }
        val gain = values.sum() // her fazda DC kazancı tam 1
        return FloatArray(taps) { (values[it] / gain).toFloat() }
    }

    private fun bessel0(x: Double): Double {
        var sum = 1.0
        var term = 1.0
        var k = 1
        while (term > sum * 1e-17) {
            term *= (x / (2 * k)) * (x / (2 * k))
            sum += term
            k++
        }
        return sum
    }

    companion object {
        const val BASE_HALF_TAPS = 128
        const val CUTOFF = 0.96 // Nyquist'e oranla
        const val BETA = 12.27 // Kaiser, yaklaşık 120 dB bastırma
    }
}
