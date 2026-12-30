package io.github.frekanscalar.convert

import io.github.frekanscalar.audio.SincResampler
import io.github.frekanscalar.audio.Tuning
import java.io.BufferedOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/** Perdeyi koruyarak süreyi [factor] katına getiren işlemci ("Süre aynı" için). */
fun interface StretcherFactory {
    fun create(source: PcmSource, factor: Double): PcmSource
}

/** Kodlama ve çıktının doğrulama için geri çözülmesi. */
interface Codecs {
    fun encode(source: PcmSource, format: OutputFormat, tags: Tags, file: File, progress: (Long) -> Unit)
    fun decode(file: File, format: OutputFormat): PcmSource
}

data class Converted(
    val file: File,
    val frames: Long,
    val sampleRate: Int,
    val channels: Int,
    val gainDb: Double,
    val notes: List<String>,
) {
    val durationMs get() = frames * 1000 / sampleRate
}

fun toDb(amplitude: Float): Double = 20 * log10(amplitude.toDouble())

/** Kayıttaki en yüksek mutlak örnek ve kare sayısı. */
fun measure(source: PcmSource, checkCancelled: () -> Unit = {}): Pair<Float, Long> {
    val buffer = FloatArray(4096 * source.channels)
    var peak = 0f
    var frames = 0L
    while (true) {
        checkCancelled()
        val n = source.read(buffer)
        if (n < 0) break
        for (i in 0 until n * source.channels) peak = max(peak, abs(buffer[i]))
        frames += n
    }
    return peak to frames
}

/** Kaynağı [step] adımıyla yeniden örnekler (step = tüketilen giriş / çıkış). */
class Resampled(private val source: PcmSource, step: Double, outputRate: Int) : PcmSource {
    private val resampler = SincResampler(step, source.channels)
    override val sampleRate = outputRate
    override val channels = source.channels
    override val durationUs = (source.durationUs / step * source.sampleRate / outputRate).toLong()
    private val input = FloatArray(4096 * channels)
    private var output = FloatArray(0)
    private var available = 0
    private var used = 0
    private var drained = false

    override fun read(buffer: FloatArray): Int {
        while (used == available) {
            if (drained) return -1
            val n = source.read(input)
            val needed = resampler.maxOutputFrames(max(n, 0)) * channels
            if (output.size < needed) output = FloatArray(needed)
            available = if (n < 0) {
                drained = true
                resampler.drain(output)
            } else {
                resampler.push(input, n)
                resampler.pull(output)
            }
            used = 0
        }
        val n = minOf(available - used, buffer.size / channels)
        System.arraycopy(output, used * channels, buffer, 0, n * channels)
        used += n
        return n
    }

    override fun close() = source.close()
}

object Engine {
    private const val ATTEMPTS = 4
    private const val FULL_SCALE = 0.99996f // 16 bit çözücüde kırpılmış örnek

    /** Frekans çevirme + örnekleme hızını biçime uydurma. */
    fun processed(
        source: PcmSource,
        tune: Tuning,
        method: Method,
        outputRate: Int,
        stretcher: StretcherFactory,
    ): PcmSource {
        val step = tune.ratio * source.sampleRate / outputRate
        // Süre aynı: önce süre oranla çarpılır, yeniden örnekleme geri alırken perdeyi taşır.
        val input = if (method == Method.KEEP) stretcher.create(source, tune.ratio) else source
        return Resampled(input, step, outputRate)
    }

    /**
     * Çevirir, kodlar ve çıktıyı geri çözüp doğrular; doğrulanmadan başarı
     * bildirmez. Dönen dosya [workDir] içindedir.
     */
    fun convert(
        open: () -> PcmSource,
        tune: Tuning,
        method: Method,
        format: OutputFormat,
        tags: Tags,
        workDir: File,
        codecs: Codecs,
        stretcher: StretcherFactory,
        progress: (Float) -> Unit = {},
        checkCancelled: () -> Unit = {},
    ): Converted {
        val notes = ArrayList<String>()
        val temp = File.createTempFile("pcm", ".f32", workDir)
        var output: File? = null
        var done = false
        try {
            val pcm = open().use { source ->
                if (source.channels > format.maxChannels) {
                    throw ConvertException("${format.label} en çok ${format.maxChannels} kanal destekler; FLAC seçin.")
                }
                val rate = format.outputRate(source.sampleRate)
                if (rate != source.sampleRate) {
                    notes.add("Bu biçim ${source.sampleRate} Hz desteklemediği için $rate Hz yazıldı.")
                }
                val expectedSeconds = source.durationUs / 1e6 / (if (method == Method.CLEAN) tune.ratio else 1.0)
                checkSpace(workDir, expectedSeconds, rate, source.channels)
                val expected = (expectedSeconds * rate).toLong()
                render(processed(source, tune, method, rate, stretcher), temp, checkCancelled) { frames ->
                    if (expected > 0) progress(0.5f * (frames.toFloat() / expected).coerceAtMost(1f))
                }.also {
                    val seconds = it.frames.toDouble() / rate
                    if (expectedSeconds > 0 && expectedSeconds - seconds > max(1.0, expectedSeconds * 0.02)) {
                        notes.add("Uyarı: çıktı beklenenden kısa; kaynak eksik ya da bozuk olabilir.")
                    }
                }
            }
            if (pcm.frames == 0L) throw ConvertException("Ses çözülemedi (dosya boş ya da çok kısa).")

            val silent = pcm.peak == 0f
            var gainDb = if (silent) 0.0 else minOf(0.0, format.ceilingDb - toDb(pcm.peak))
            val result = File.createTempFile("out", ".${format.extension}", workDir)
            output = result
            var attempt = 0
            while (true) {
                checkCancelled()
                val gain = 10.0.pow(gainDb / 20).toFloat()
                pcm.open(gain).use { source ->
                    codecs.encode(source, format, tags, result) { frames ->
                        checkCancelled()
                        progress(0.5f + 0.35f * (frames.toFloat() / pcm.frames).coerceAtMost(1f))
                    }
                }
                if (result.length() == 0L) throw ConvertException("Çıktı dosyası oluşmadı.")
                var rate = 0
                var channels = 0
                val (peak, count) = codecs.decode(result, format).use {
                    rate = it.sampleRate
                    channels = it.channels
                    measure(it, checkCancelled)
                }
                if (rate != pcm.sampleRate || channels != pcm.channels) {
                    throw ConvertException("Çıktı doğrulanamadı (biçim hatalı).")
                }
                // kayıplıda kodlayıcı dolgusu fazlalık yapabilir; eksiklik kabul edilmez
                val extra = count - pcm.frames
                val allowed = if (format.lossy) -1152L..(rate * 0.2).toLong() else 0L..0L
                if (extra !in allowed) throw ConvertException("Çıktı doğrulanamadı (süre tutmuyor).")
                if (!silent && peak == 0f) throw ConvertException("Çıktı doğrulanamadı (ses boş).")
                if (!format.lossy || peak < FULL_SCALE) break
                if (++attempt == ATTEMPTS) throw ConvertException("Kırpılmasız çıktı üretilemedi.")
                // kayıplı kodlayıcı tepeyi aştı: gerektiği kadar daha kıs
                gainDb -= max(toDb(peak) - format.ceilingDb, 1.0)
            }
            if (gainDb < 0) notes.add(0, "Kırpılmayı önlemek için ses %.2f dB kısıldı.".format(-gainDb))
            progress(1f)
            done = true
            return Converted(result, pcm.frames, pcm.sampleRate, pcm.channels, gainDb, notes)
        } finally {
            temp.delete()
            if (!done) output?.delete()
        }
    }

    private fun checkSpace(dir: File, seconds: Double, rate: Int, channels: Int) {
        // geçici ham ses + çıktı (en büyüğü 24 bit kayıpsız)
        val needed = (seconds * rate * channels * 7).toLong() + 20_000_000
        if (dir.usableSpace in 1 until needed) {
            throw ConvertException("Yeterli boş alan yok (yaklaşık ${needed / 1_000_000} MB gerekiyor).")
        }
    }

    private fun render(source: PcmSource, temp: File, checkCancelled: () -> Unit, progress: (Long) -> Unit): PcmFile {
        val floats = FloatArray(4096 * source.channels)
        val bytes = ByteBuffer.allocate(floats.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        var frames = 0L
        var peak = 0f
        source.use {
            BufferedOutputStream(temp.outputStream()).use { out ->
                while (true) {
                    checkCancelled()
                    val n = it.read(floats)
                    if (n < 0) break
                    bytes.clear()
                    for (i in 0 until n * it.channels) {
                        peak = max(peak, abs(floats[i]))
                        bytes.putFloat(floats[i])
                    }
                    out.write(bytes.array(), 0, bytes.position())
                    frames += n
                    progress(frames)
                }
            }
        }
        if (!peak.isFinite()) throw ConvertException("Ses verisi bozuk.")
        return PcmFile(temp, source.sampleRate, source.channels, frames, peak)
    }
}
