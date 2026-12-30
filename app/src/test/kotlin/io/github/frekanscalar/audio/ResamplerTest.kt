package io.github.frekanscalar.audio

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal const val SR = 44100
private val R432 = Ratio(54, 55)

internal fun sine(hz: Double, frames: Int, amplitude: Double = 0.5, sr: Int = SR) =
    FloatArray(frames) { (amplitude * sin(2 * PI * hz * it / sr)).toFloat() }

/** En iyi sinüsü (en küçük kareler) çıkarır: (kalan dB, genlik). Masaüstü residual_db ile aynı. */
internal fun fit(x: FloatArray, hz: Double, sr: Int = SR, block: Int = 4410): Pair<Double, Double> {
    val w = 2 * PI * hz / sr
    val c = DoubleArray(block) { cos(w * it) }
    val s = DoubleArray(block) { sin(w * it) }
    var cc = 0.0; var ss = 0.0; var cs = 0.0
    for (i in 0 until block) { cc += c[i] * c[i]; ss += s[i] * s[i]; cs += c[i] * s[i] }
    val det = cc * ss - cs * cs
    var total = 0.0; var rest = 0.0; var amplitude = 0.0; var blocks = 0
    var start = 0
    while (start + block <= x.size) {
        var xc = 0.0; var xs = 0.0
        for (i in 0 until block) { xc += x[start + i] * c[i]; xs += x[start + i] * s[i] }
        val a = (xc * ss - xs * cs) / det
        val b = (xs * cc - xc * cs) / det
        for (i in 0 until block) {
            val model = a * c[i] + b * s[i]
            total += model * model
            rest += (x[start + i] - model) * (x[start + i] - model)
        }
        amplitude += sqrt(a * a + b * b); blocks++
        start += block
    }
    return 10 * log10(rest / total + 1e-30) to amplitude / blocks
}

/** Hann pencereli güç en büyük olan frekans (üçlü arama). */
internal fun dominant(x: FloatArray, around: Double, sr: Int = SR): Double {
    val windowed = DoubleArray(x.size) { x[it] * (0.5 - 0.5 * cos(2 * PI * it / x.size)) }
    fun power(hz: Double): Double {
        var re = 0.0; var im = 0.0
        val w = 2 * PI * hz / sr
        for (i in windowed.indices) { re += windowed[i] * cos(w * i); im += windowed[i] * sin(w * i) }
        return re * re + im * im
    }
    var low = around - 0.4
    var high = around + 0.4
    repeat(30) {
        val a = low + (high - low) / 3
        val b = high - (high - low) / 3
        if (power(a) < power(b)) low = a else high = b
    }
    return (low + high) / 2
}

private fun resample(input: FloatArray, ratio: Ratio, channels: Int = 1, chunk: Int = 1000): FloatArray {
    val resampler = SincResampler(ratio, channels)
    val total = input.size / channels
    val out = ArrayList<FloatArray>()
    var done = 0
    var buffer = FloatArray(0)
    while (done < total) {
        val n = minOf(chunk, total - done)
        buffer = FloatArray(resampler.maxOutputFrames(n) * channels)
        resampler.push(input.copyOfRange(done * channels, (done + n) * channels), n)
        out.add(buffer.copyOf(resampler.pull(buffer) * channels))
        done += n
    }
    buffer = FloatArray(resampler.maxOutputFrames(0) * channels)
    out.add(buffer.copyOf(resampler.drain(buffer) * channels))
    val result = FloatArray(out.sumOf { it.size })
    var at = 0
    for (part in out) { part.copyInto(result, at); at += part.size }
    return result
}

/** Kenar geçişlerini at. */
private fun FloatArray.middle() = copyOfRange(SR / 2, size - SR / 2)

class ResamplerTest {
    @Test
    fun ratioAndTuning() {
        assertEquals(R432, Ratio.of(432.0 / 440.0))
        assertEquals(R432, Ratio.of((432f / 440f).toDouble()))
        assertEquals(Ratio.ONE, Ratio.of(1.0))
        assertEquals(R432.value, tuning(432.0).ratio, 1e-12)
        assertEquals(432.0, tuning(432.0).a4, 1e-9)
        val t = tuning(528.0)
        assertEquals("C5 (Do)", t.note)
        assertEquals(528.0 / 523.2511306, t.ratio, 1e-8)
    }

    @Test
    fun sine440BecomesExactly432AndStaysClean() {
        val out = resample(sine(440.0, SR * 5), R432)
        assertEquals(ceil(SR * 5 * 55 / 54.0).toInt(), out.size)
        val x = out.middle()
        val hz = dominant(x, 432.0)
        val (residual, amplitude) = fit(x, 440.0 * 54 / 55)
        println("float giriş: %.4f Hz, kalan %.1f dB, genlik %.6f".format(hz, residual, amplitude))
        assertEquals(432.0, hz, 0.1)
        assertTrue("kalan $residual dB", residual < -130)
        assertEquals(0.5, amplitude, 1e-5)
    }

    @Test
    fun irrationalRatiosUseInterpolatedPhases() {
        for (target in listOf(528.0, 963.0, 174.0)) {
            val step = tuning(target).ratio
            val resampler = SincResampler(step, 1)
            val input = sine(1000.0, SR * 3)
            val buffer = FloatArray(resampler.maxOutputFrames(input.size))
            resampler.push(input, input.size)
            val x = buffer.copyOf(resampler.pull(buffer)).middle()
            val (residual, amplitude) = fit(x, 1000.0 * step)
            println("%.0f: kalan %.1f dB, seviye %+.5f dB".format(target, residual, 20 * log10(amplitude / 0.5)))
            assertTrue("$target kalan $residual dB", residual < -110) // yakın kesirde ~1e-8 frekans farkı ölçüme yansır
        }
    }

    @Test
    fun highFrequenciesStayFlatAndAliasFree() {
        for (hz in listOf(50.0, 1000.0, 10000.0, 15000.0, 19000.0, 20000.0)) {
            val (residual, amplitude) = fit(resample(sine(hz, SR * 3), R432).middle(), hz * 54 / 55)
            val level = 20 * log10(amplitude / 0.5)
            println("%.0f Hz: kalan %.1f dB, seviye %+.5f dB".format(hz, residual, level))
            assertTrue("$hz Hz kalan $residual dB", residual < -110)
            assertTrue("$hz Hz seviye $level dB", abs(level) < 0.01)
        }
    }

    @Test
    fun stereoChannelsDoNotLeakAndChunkingDoesNotMatter() {
        val frames = SR * 2
        val left = sine(440.0, frames)
        val stereo = FloatArray(frames * 2) { if (it % 2 == 0) left[it / 2] else 0f }
        val out = resample(stereo, R432, channels = 2)
        assertTrue((1 until out.size step 2).all { out[it] == 0f })
        assertArrayEquals(out, resample(stereo, R432, channels = 2, chunk = 7), 0f)
    }

    private fun run(processor: SincAudioProcessor, pcm: ShortArray): FloatArray {
        val input = ByteBuffer.allocateDirect(pcm.size * 2).order(ByteOrder.nativeOrder())
        pcm.forEach { input.putShort(it) }
        input.flip()
        val out = ArrayList<Float>(pcm.size * 2)
        fun collect() {
            val buffer = processor.output
            while (buffer.hasRemaining()) out.add(buffer.float)
        }
        while (input.hasRemaining()) {
            processor.queueInput(input)
            collect()
        }
        processor.queueEndOfStream()
        var guard = 0
        while (!processor.isEnded) {
            collect()
            assertTrue("işlemci bitmiyor", ++guard < 100)
        }
        return out.toFloatArray()
    }

    private fun prepared(speed: Float, pitch: Float = speed): Triple<SincAudioProcessor, SincProcessorChain, PlaybackParameters> {
        val processor = SincAudioProcessor()
        val chain = SincProcessorChain(processor)
        val applied = chain.applyPlaybackParameters(PlaybackParameters(speed, pitch))
        val format = processor.configure(AudioProcessor.AudioFormat(SR, 1, C.ENCODING_PCM_16BIT))
        assertEquals(C.ENCODING_PCM_FLOAT, format.encoding)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        return Triple(processor, chain, applied)
    }

    @Test
    fun processorFrom16BitPcm() {
        val pcm = sine(440.0, SR * 5).map { (it * 32768).roundToInt().toShort() }.toShortArray()
        val (processor, chain, applied) = prepared(432f / 440f)
        assertEquals(432f / 440f, applied.speed, 0f)
        val out = run(processor, pcm)
        assertEquals(ceil(SR * 5 * 55 / 54.0).toInt(), out.size)
        val x = out.middle()
        val hz = dominant(x, 432.0)
        val (residual, _) = fit(x, 440.0 * 54 / 55)
        val (source, _) = fit(FloatArray(pcm.size) { pcm[it] / 32768f }.middle(), 440.0)
        println("16 bit giriş: %.4f Hz, kalan %.1f dB (kaynağın kendisi %.1f dB)".format(hz, residual, source))
        assertEquals(432.0, hz, 0.1)
        assertTrue("kalan $residual dB", residual < -92)
        assertTrue("kaynaktan kötü: $residual / $source", residual < source + 1)
        assertEquals(54_000_000L, chain.getMediaDuration(55_000_000L))
    }

    @Test
    fun processorOffPassesSamplesUnchanged() {
        val pcm = ShortArray(20_000) { (it * 37 % 65536 - 32768).toShort() }
        val (processor, _, _) = prepared(1f)
        assertArrayEquals(FloatArray(pcm.size) { pcm[it] / 32768f }, run(processor, pcm), 0f)
    }

    @Test
    fun unsupportedParametersAreReportedAsOff() {
        val (_, chain, applied) = prepared(1f, 432f / 440f)
        assertEquals(PlaybackParameters.DEFAULT, applied)
        assertEquals(1000L, chain.getMediaDuration(1000L))
    }
}
