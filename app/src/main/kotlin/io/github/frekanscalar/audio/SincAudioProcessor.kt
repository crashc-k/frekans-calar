package io.github.frekanscalar.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * Hız ve perdeyi birlikte değiştirir ("En temiz" mod). Her zaman float çıkış
 * verir; böylece 16 bit kaynağa ikinci bir nicemleme eklenmez. Oran 1 iken
 * örnekler aynen geçer.
 */
@UnstableApi
class SincAudioProcessor : BaseAudioProcessor() {
    /** Bir sonraki flush'ta geçerli olur. */
    var ratio: Ratio = Ratio.ONE

    private var activeRatio = Ratio.ONE
    private var resampler: SincResampler? = null
    private var resamplerChannels = 0
    private var input = FloatArray(0)
    private var output = FloatArray(0)
    private var tailPending = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return AudioProcessor.AudioFormat(
            inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT,
        )
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        tailPending = false
        val channels = inputAudioFormat.channelCount
        if (ratio == Ratio.ONE) {
            resampler = null
        } else if (resampler == null || ratio != activeRatio || channels != resamplerChannels) {
            resampler = SincResampler(ratio, channels)
            resamplerChannels = channels
        } else {
            resampler?.reset()
        }
        activeRatio = ratio
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val sampleBytes = if (isFloat) 4 else 2
        // Büyük tamponlar parça parça işlenir; kalan bir sonraki çağrıda alınır.
        val count = minOf(inputBuffer.remaining() / (sampleBytes * channels), MAX_FRAMES)
        if (count == 0) return
        val samples = count * channels
        if (input.size < samples) input = FloatArray(samples)
        if (isFloat) {
            for (i in 0 until samples) input[i] = inputBuffer.float
        } else {
            for (i in 0 until samples) input[i] = inputBuffer.short / 32768f
        }
        val current = resampler
        if (current == null) {
            write(input, samples)
        } else {
            ensureOutput(current.maxOutputFrames(count) * channels)
            current.push(input, count)
            write(output, current.pull(output) * channels)
        }
    }

    override fun onQueueEndOfStream() {
        tailPending = resampler != null
    }

    override fun getOutput(): ByteBuffer {
        // Kuyruk ancak önceki çıktı tüketildikten sonra yazılır (aynı tampon).
        val ready = super.getOutput()
        if (ready.hasRemaining() || !tailPending) return ready
        val current = resampler ?: return ready
        val channels = inputAudioFormat.channelCount
        ensureOutput(current.maxOutputFrames(0) * channels)
        write(output, current.drain(output) * channels)
        tailPending = false
        return super.getOutput()
    }

    override fun isEnded(): Boolean = !tailPending && super.isEnded()

    override fun getDurationAfterProcessorApplied(durationUs: Long): Long =
        (durationUs / activeRatio.value).toLong()

    override fun onReset() {
        resampler = null
        input = FloatArray(0)
        output = FloatArray(0)
        tailPending = false
        activeRatio = Ratio.ONE
    }

    private fun ensureOutput(samples: Int) {
        if (output.size < samples) output = FloatArray(samples)
    }

    private fun write(samples: FloatArray, count: Int) {
        if (count == 0) return
        val buffer = replaceOutputBuffer(count * 4)
        for (i in 0 until count) buffer.putFloat(samples[i])
        buffer.flip()
    }

    private companion object {
        const val MAX_FRAMES = 4096
    }
}
