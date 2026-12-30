package io.github.frekanscalar.convert

/**
 * Signalsmith Stretch ile perde kaydırma. Gecikme baştaki "output seek" ve
 * sondaki "flush" ile giderilir: çıktı girdiyle aynı sayıda ve hizada.
 */
class Stretched(private val source: PcmSource, ratio: Double) : PcmSource {
    override val sampleRate = source.sampleRate
    override val channels = source.channels
    override val durationUs = source.durationUs

    private val handle = Native.stretchCreate(channels, sampleRate, ratio)
    private val latency = Native.stretchLatency(handle)
    private val input = FloatArray(4096 * channels)
    private var inputFrames = 0
    private var inputUsed = 0
    private var inputEnded = false
    private var realFrames = 0L // okunan gerçek giriş
    private var written = 0L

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

    private fun produce() {
        if (!started) {
            val first = FloatArray(latency * channels) // kısa kayıtta kalanı sıfır
            fill(first, latency)
            Native.stretchSeek(handle, first, latency)
            started = true
        }
        val block = FloatArray(4096 * channels)
        val n = fill(block, 4096)
        if (n > 0) {
            if (output.size < n * channels) output = FloatArray(block.size)
            Native.stretchProcess(handle, block, n, output)
            available = n
        } else {
            output = FloatArray(latency * channels)
            Native.stretchFlush(handle, output, latency)
            available = latency
            flushed = true
        }
        used = 0
    }

    override fun read(buffer: FloatArray): Int {
        while (used == available) {
            if (flushed) return -1
            produce()
        }
        var n = minOf(available - used, buffer.size / channels)
        if (inputEnded) n = minOf(n.toLong(), realFrames - written).toInt()
        if (n <= 0) return -1
        System.arraycopy(output, used * channels, buffer, 0, n * channels)
        used += n
        written += n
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
