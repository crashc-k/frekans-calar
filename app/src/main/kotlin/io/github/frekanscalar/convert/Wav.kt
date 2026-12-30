package io.github.frekanscalar.convert

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * WAV okuyucu: 8/16/24/32 bit tam sayı ve 32/64 bit float. 24 bit, cihaz
 * çözücüsünden geçmeden tam duyarlıkla okunur.
 */
class WavSource(private val input: InputStream) : PcmSource {
    override var sampleRate = 0
        private set
    override var channels = 0
        private set
    override var durationUs = 0L
        private set
    private var bits = 0
    private var float = false
    private var remaining = 0L
    private var bytes = ByteArray(0)

    init {
        val header = ByteArray(12)
        if (input.readFully(header) < 12 || String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") {
            throw ConvertException("WAV dosyası okunamadı.")
        }
        while (true) {
            val chunk = ByteArray(8)
            if (input.readFully(chunk) < 8) throw ConvertException("WAV dosyasında ses bölümü yok.")
            val id = String(chunk, 0, 4)
            val size = ByteBuffer.wrap(chunk, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
            if (id == "data") {
                if (channels == 0) throw ConvertException("WAV biçim bilgisi yok.")
                remaining = size
                durationUs = size / (channels * bits / 8) * 1_000_000 / sampleRate
                break
            }
            val body = ByteArray(minOf(size + (size and 1), 1L shl 20).toInt())
            if (id == "fmt " && size >= 16) {
                input.readFully(body)
                val fmt = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
                var tag = fmt.getShort(0).toInt() and 0xffff
                channels = fmt.getShort(2).toInt()
                sampleRate = fmt.getInt(4)
                bits = fmt.getShort(14).toInt()
                if (tag == 0xfffe && size >= 26) tag = fmt.getShort(24).toInt()
                float = tag == 3
                val supported = (tag == 1 && bits in listOf(8, 16, 24, 32)) || (tag == 3 && bits in listOf(32, 64))
                if (!supported || channels !in 1..8 || sampleRate <= 0) {
                    throw ConvertException("Bu WAV türü desteklenmiyor.")
                }
            } else {
                skip(size + (size and 1))
            }
        }
    }

    private fun skip(count: Long) {
        var left = count
        val buffer = ByteArray(8192)
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw ConvertException("WAV dosyası eksik.")
            left -= n
        }
    }

    override fun read(buffer: FloatArray): Int {
        val frameBytes = channels * bits / 8
        val wanted = minOf((buffer.size / channels).toLong() * frameBytes, remaining).toInt()
        if (wanted < frameBytes) return -1
        if (bytes.size < wanted) bytes = ByteArray(wanted)
        val got = input.readFully(bytes, wanted)
        remaining -= got
        val frames = got / frameBytes
        if (frames == 0) return -1
        val data = ByteBuffer.wrap(bytes, 0, got).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames * channels) {
            buffer[i] = when {
                float && bits == 32 -> data.float
                float -> data.double.toFloat()
                bits == 8 -> ((data.get().toInt() and 0xff) - 128) / 128f
                bits == 16 -> data.short / 32768f
                bits == 24 -> {
                    val value = (data.get().toInt() and 0xff) or
                        ((data.get().toInt() and 0xff) shl 8) or (data.get().toInt() shl 16)
                    value / 8388608f
                }
                else -> (data.int / 2147483648.0).toFloat()
            }
        }
        return frames
    }

    override fun close() = input.close()
}

fun to24Bit(sample: Float): Int = (sample * 8388608f).roundToInt().coerceIn(-8388608, 8388607)

/** 24 bit WAV yazar. */
fun writeWav(source: PcmSource, file: File, progress: (Long) -> Unit) {
    RandomAccessFile(file, "rw").use { out ->
        out.setLength(0)
        out.write(ByteArray(44))
        val floats = FloatArray(4096 * source.channels)
        val bytes = ByteArray(floats.size * 3)
        var frames = 0L
        while (true) {
            val n = source.read(floats)
            if (n < 0) break
            var at = 0
            for (i in 0 until n * source.channels) {
                val v = to24Bit(floats[i])
                bytes[at++] = v.toByte()
                bytes[at++] = (v shr 8).toByte()
                bytes[at++] = (v shr 16).toByte()
            }
            out.write(bytes, 0, at)
            frames += n
            progress(frames)
        }
        val data = frames * source.channels * 3
        if (data > 0xffffffffL - 44) throw ConvertException("WAV 4 GB sınırını aşıyor; FLAC seçin.")
        if (data % 2 == 1L) out.write(0)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt((36 + data + data % 2).toInt()).put("WAVE".toByteArray())
        header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(source.channels.toShort())
        header.putInt(source.sampleRate).putInt(source.sampleRate * source.channels * 3)
        header.putShort((source.channels * 3).toShort()).putShort(24)
        header.put("data".toByteArray()).putInt(data.toInt())
        out.seek(0)
        out.write(header.array())
    }
}
