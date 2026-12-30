package io.github.frekanscalar.convert

/**
 * Signalsmith Stretch ile perde değişmeden süreyi [factor] katına getirir.
 * Gecikme baştaki "output seek" ve sondaki "flush" ile giderilir; çıktı tam
 * round(N * factor) karedir ve girdiyle hizalıdır.
 */
class Stretched(private val source: PcmSource, private val factor: Double) : PcmSource {
    override val sampleRate = source.sampleRate
    override val channels = source.channels
    override val durationUs = (source.durationUs * factor).toLong()

    private val rate = 1 / factor // tüketilen giriş / çıkış
    private val handle = Native.stretchCreate(channels, sampleRate)
    private val latency = Native.stretchLatency(handle, rate)
    private val input = FloatArray(4096 * channels)
    private var inputFrames = 0
    private var inputUsed = 0
    private var inputEnded = false
    private var realFrames = 0L // okunan gerçek giriş
    private var consumed = 0L // hizalamadan sonra işlenen giriş
    private var produced = 0L

    private val block = FloatArray(4096 * channels)
    private var output = FloatArray(0)
    private var available = 0
    private var used = 0
    private var started = false
    private var flushed = false
    private var closed = false

    /** [target] içine [frames] kare giriş toplar; dönen: gerçek kare sayısı. */
    private fun fill(target: FloatArray, frames: Int): Int {
        var filled = 0
        while (filled < frames) {
            if (inputUsed == inputFrames) {
                if (inputEnded) break
                val n = source.read(input)
                if (n < 0) {
                    inputEnded = true
                    break
                }
                inputFrames = n
                inputUsed = 0
                realFrames += n
            }
            val n = minOf(inputFrames - inputUsed, frames - filled)
            System.arraycopy(input, inputUsed * channels, target, filled * channels, n * channels)
            inputUsed += n
            filled += n
        }
        return filled
    }

    private fun reserve(frames: Int) {
        if (output.size < frames * channels) output = FloatArray(frames * channels)
    }

    private fun produce() {
        if (!started) {
            val first = FloatArray(latency * channels) // kısa kayıtta kalanı sıfır
            fill(first, latency)
            Native.stretchSeek(handle, first, latency)
            started = true
        }
        val n = fill(block, 4096)
        if (n > 0) {
            consumed += n
            val frames = (Math.round(consumed * factor) - produced).toInt()
            reserve(frames)
            Native.stretchProcess(handle, block, n, output, frames)
            available = frames
        } else {
            val frames = (Math.round(realFrames * factor) - produced).coerceAtLeast(0).toInt()
            reserve(frames)
            if (frames > 0) Native.stretchFlush(handle, output, frames, rate)
            available = frames
            flushed = true
        }
        produced += available
        used = 0
    }

    override fun read(buffer: FloatArray): Int {
        while (used == available) {
            if (flushed) return -1
            produce()
        }
        val n = minOf(available - used, buffer.size / channels)
        System.arraycopy(output, used * channels, buffer, 0, n * channels)
        used += n
        return n
    }

    override fun close() {
        if (!closed) {
            closed = true
            Native.stretchDestroy(handle)
        }
        source.close()
    }
}
