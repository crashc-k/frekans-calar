package io.github.frekanscalar.convert

import io.github.frekanscalar.audio.SR
import io.github.frekanscalar.audio.dominant
import io.github.frekanscalar.audio.fit
import io.github.frekanscalar.audio.sine
import io.github.frekanscalar.audio.tuning
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.ceil

private class Memory(
    private val data: FloatArray,
    override val sampleRate: Int = SR,
    override val channels: Int = 1,
    private val chunk: Int = Int.MAX_VALUE,
) : PcmSource {
    private var at = 0
    override val durationUs = data.size / channels * 1_000_000L / sampleRate
    override fun read(buffer: FloatArray): Int {
        val n = minOf(chunk, buffer.size / channels, (data.size - at) / channels)
        if (n == 0) return -1
        System.arraycopy(data, at, buffer, 0, n * channels)
        at += n * channels
        return n
    }

    override fun close() {}
}

private fun ffmpegAvailable() = runCatching {
    ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start().apply { inputStream.readBytes() }.waitFor() == 0
}.getOrDefault(false)

private fun ffmpeg(vararg args: String) {
    val process = ProcessBuilder(listOf("ffmpeg", "-v", "error", "-y") + args).redirectErrorStream(true).start()
    val log = process.inputStream.bufferedReader().readText()
    check(process.waitFor() == 0 && log.isBlank()) { log }
}

private fun readAll(source: PcmSource): FloatArray = source.use {
    val out = ArrayList<Float>()
    val buffer = FloatArray(1024 * it.channels)
    while (true) {
        val n = it.read(buffer)
        if (n < 0) break
        for (i in 0 until n * it.channels) out.add(buffer[i])
    }
    out.toFloatArray()
}

private object Lossless : Codecs {
    override fun encode(source: PcmSource, format: OutputFormat, tags: Tags, file: File, progress: (Long) -> Unit) {
        if (format == OutputFormat.FLAC) writeFlac(source, file, tags, progress) else writeWav(source, file, progress)
    }

    override fun decode(file: File, format: OutputFormat): PcmSource {
        if (format != OutputFormat.FLAC) return WavSource(file.inputStream().buffered())
        val wav = File(file.path + ".wav")
        ffmpeg("-i", file.path, "-c:a", "pcm_s24le", wav.path)
        return WavSource(wav.inputStream().buffered())
    }
}

/** Kodlayıcı taşmasını ve 16 bit çözücünün kırpmasını taklit eder. */
private class Overshooting(private val factor: Float) : Codecs {
    var encodes = 0
    override fun encode(source: PcmSource, format: OutputFormat, tags: Tags, file: File, progress: (Long) -> Unit) {
        encodes++
        writeWav(source, file, progress)
    }

    override fun decode(file: File, format: OutputFormat): PcmSource {
        val data = readAll(WavSource(file.inputStream().buffered()))
        for (i in data.indices) data[i] = (data[i] * factor).coerceIn(-1f, 32767 / 32768f)
        return Memory(data)
    }
}

private val noStretch = StretcherFactory { source, _ -> source }

class EngineTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun convert(
        input: FloatArray,
        target: Double,
        format: OutputFormat = OutputFormat.WAV,
        codecs: Codecs = Lossless,
        rate: Int = SR,
        channels: Int = 1,
        tags: Tags = Tags(),
    ) = Engine.convert(
        { Memory(input, rate, channels, chunk = 777) }, tuning(target), Method.CLEAN, format, tags,
        folder.newFolder(), codecs, noStretch,
    )

    private fun decoded(result: Converted) = readAll(WavSource(result.file.inputStream().buffered()))

    private fun FloatArray.middle() = copyOfRange(SR / 2, size - SR / 2)

    @Test
    fun presetsMoveASineToTheExpectedFrequency() {
        // 432: A4; 528 ve 963: en yakın nota o frekansa oturtulur (masaüstü testiyle aynı)
        for ((target, noteHz) in listOf(432.0 to 440.0, 528.0 to 523.2511306, 963.0 to 987.7666025)) {
            val result = convert(sine(440.0, SR * 4), target)
            val expected = 440 * target / noteHz
            val x = decoded(result).middle()
            val hz = dominant(x, expected)
            val residual = fit(x, expected).first
            println("%.0f: 440 -> %.4f Hz (beklenen %.4f), kalan %.1f dB".format(target, hz, expected, residual))
            assertEquals(expected, hz, 0.1)
            assertTrue(residual < -110)
            assertEquals(ceil(SR * 4 / tuning(target).ratio), result.frames.toDouble(), 1.0)
            assertEquals(0.0, result.gainDb, 0.0)
        }
    }

    @Test
    fun fullScaleInputIsTurnedDownInsteadOfClipping() {
        val result = convert(sine(440.0, SR, amplitude = 1.2), 432.0)
        val peak = decoded(result).maxOf { abs(it) }
        assertTrue(result.gainDb < -1.5)
        assertEquals(-0.1, toDb(peak), 0.01)
        assertTrue(result.notes.first().startsWith("Kırpılmayı"))
    }

    @Test
    fun lossyOvershootIsMeasuredAndReEncoded() {
        val codecs = Overshooting(1.25f)
        val result = convert(sine(440.0, SR, amplitude = 1.0), 432.0, OutputFormat.AAC256, codecs)
        assertTrue("yeniden kodlama yok", codecs.encodes >= 2)
        assertTrue(result.gainDb < -1.9)
        val peak = readAll(codecs.decode(result.file, OutputFormat.AAC256)).maxOf { abs(it) }
        assertTrue(peak < 32767 / 32768f)
    }

    @Test
    fun hopelessOvershootFailsAndLeavesNoFile() {
        val work = folder.newFolder("work")
        val error = runCatching {
            Engine.convert(
                { Memory(sine(440.0, SR)) }, tuning(432.0), Method.CLEAN, OutputFormat.AAC256, Tags(),
                work, Overshooting(1000f), noStretch,
            )
        }.exceptionOrNull()
        assertTrue(error is ConvertException)
        assertEquals(emptyList<String>(), work.list()!!.toList())
    }

    @Test
    fun cancellationLeavesNoFile() {
        val work = folder.newFolder("work")
        var checks = 0
        val error = runCatching {
            Engine.convert(
                { Memory(sine(440.0, SR)) }, tuning(432.0), Method.CLEAN, OutputFormat.WAV, Tags(),
                work, Lossless, noStretch, checkCancelled = { if (++checks > 3) throw InterruptedException() },
            )
        }.exceptionOrNull()
        assertTrue(error is InterruptedException)
        assertEquals(emptyList<String>(), work.list()!!.toList())
    }

    @Test
    fun highSampleRatesAreReducedOnlyForLossyFormats() {
        assertEquals(48000, OutputFormat.MP3.outputRate(96000))
        assertEquals(44100, OutputFormat.AAC256.outputRate(88200))
        assertEquals(44100, OutputFormat.AAC256.outputRate(44100))
        assertEquals(48000, OutputFormat.AAC256.outputRate(22000))
        assertEquals(96000, OutputFormat.FLAC.outputRate(96000))
    }

    @Test
    fun namesNeverOverwrite() {
        val taken = setOf("a_432Hz.m4a", "a_432Hz (2).m4a")
        assertEquals("a_432Hz (3).m4a", freeName("a" + suffix(432.0), "m4a") { it in taken })
        assertEquals("_432.5Hz", suffix(432.5))
        assertTrue(looksConverted("şarkı_432Hz.mp3"))
        assertTrue(looksConverted("x_528Hz (2).flac"))
        assertFalse(looksConverted("432 Hz mix.mp3"))
    }

    @Test
    fun wav24BitRoundTripIsExact() {
        val samples = FloatArray(5000) { ((it * 7919 % 16777216) - 8388608) / 8388608f }
        val file = folder.newFile("a.wav")
        writeWav(Memory(samples), file) {}
        assertArrayEquals(samples, readAll(WavSource(file.inputStream())), 0f)
    }

    @Test
    fun flacIsBitExactAndKeepsTags() {
        assumeTrue("ffmpeg yok", ffmpegAvailable())
        // stereo: sinüs + tam ölçek gürültü, son blok kısa, 128'den fazla kare
        val random = java.util.Random(1)
        val frames = 4096 * 140 + 123
        val tone = sine(440.0, frames)
        val samples = FloatArray(frames * 2) {
            if (it % 2 == 0) to24Bit(tone[it / 2]) / 8388608f
            else (random.nextInt(16777216) - 8388608) / 8388608f
        }
        val file = folder.newFile("a.flac")
        writeFlac(Memory(samples, channels = 2, chunk = 1000), file, Tags(title = "Şarkı", track = "3")) {}
        val wav = File(folder.root, "back.wav")
        ffmpeg("-i", file.path, "-c:a", "pcm_s24le", wav.path)
        assertArrayEquals(samples, readAll(WavSource(wav.inputStream().buffered())), 0f)
        ffmpeg("-i", file.path, "-f", "ffmetadata", File(folder.root, "meta.txt").path)
        val meta = File(folder.root, "meta.txt").readText()
        assertTrue(meta, meta.contains("Şarkı"))
    }

    @Test
    fun convertsToFlac() {
        assumeTrue("ffmpeg yok", ffmpegAvailable())
        val result = convert(sine(440.0, SR * 2), 432.0, OutputFormat.FLAC)
        val x = readAll(Lossless.decode(result.file, OutputFormat.FLAC))
        assertEquals(result.frames.toInt(), x.size)
        assertEquals(432.0, dominant(x.copyOfRange(SR / 4, x.size - SR / 4), 432.0), 0.1)
    }

    @Test
    fun mp4TagsShiftChunkOffsetsWhenMoovComesFirst() {
        fun int(v: Int) = ByteBuffer.allocate(4).putInt(v).array()
        fun moov(offset: Int) = box("moov", box("trak", box("mdia", box("minf", box("stbl", box("stco", int(0) + int(1) + int(offset)))))))
        val ftyp = box("ftyp", "M4A ".toByteArray())
        val payload = "SES".toByteArray()
        val oldOffset = ftyp.size + moov(0).size + 8
        val file = folder.newFile("a.m4a")
        file.writeBytes(ftyp + moov(oldOffset) + box("mdat", payload))
        writeMp4Tags(file, Tags(title = "Ad"))
        val bytes = file.readBytes()
        val stco = String(bytes, Charsets.ISO_8859_1).indexOf("stco")
        val offset = RandomAccessFile(file, "r").use { it.seek(stco + 12L); it.readInt() }
        assertEquals("SES", String(bytes, offset, 3))
        assertTrue(offset > oldOffset)
    }

    @Test
    fun id3IsVersion23() {
        val tag = Tags(title = "Ç", artist = "B").id3v23()
        assertEquals("ID3", String(tag, 0, 3))
        assertEquals(3, tag[3].toInt())
        assertEquals(tag.size - 10, tag[9].toInt() + (tag[8].toInt() shl 7))
        assertEquals(0, Tags().id3v23().size)
    }
}
