package io.github.frekanscalar.convert

import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** İç içe (interleaved) float ses akışı. */
interface PcmSource : Closeable {
    val sampleRate: Int
    val channels: Int

    /** Bilinmiyorsa 0. */
    val durationUs: Long

    /** [buffer] içine tam kareler yazar, kare sayısını döndürür; akış bittiyse -1. */
    fun read(buffer: FloatArray): Int
}

/** İşlenmiş sesin geçici dosyası: ham float32 LE. */
class PcmFile(val file: File, val sampleRate: Int, val channels: Int, val frames: Long, val peak: Float) {
    fun open(gain: Float): PcmSource = object : PcmSource {
        private val input: InputStream = FileInputStream(file)
        private var bytes = ByteArray(0)
        override val sampleRate get() = this@PcmFile.sampleRate
        override val channels get() = this@PcmFile.channels
        override val durationUs get() = frames * 1_000_000 / sampleRate

        override fun read(buffer: FloatArray): Int {
            val frameBytes = channels * 4
            val wanted = buffer.size / channels * frameBytes
            if (bytes.size < wanted) bytes = ByteArray(wanted)
            val got = input.readFully(bytes, wanted)
            if (got < frameBytes) return -1
            val floats = ByteBuffer.wrap(bytes, 0, got).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val samples = got / frameBytes * channels
            floats.get(buffer, 0, samples)
            for (i in 0 until samples) buffer[i] *= gain
            return samples / channels
        }

        override fun close() = input.close()
    }
}

/** En çok [length] bayt okur; yalnız akış sonunda daha az döner. */
fun InputStream.readFully(target: ByteArray, length: Int = target.size): Int {
    var done = 0
    while (done < length) {
        val n = read(target, done, length - done)
        if (n < 0) break
        done += n
    }
    return done
}
