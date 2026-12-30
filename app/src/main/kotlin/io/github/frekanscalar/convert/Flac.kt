package io.github.frekanscalar.convert

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Küçük, kayıpsız FLAC kodlayıcı: 24 bit, sabit öngörücüler (0-4) ve Rice
 * kodlama. Android'in yerleşik kodlayıcısı her cihazda 24 bit vermediği için.
 */
private const val BLOCK = 4096
private const val BITS = 24

private class BitWriter {
    val bytes = ByteArrayOutputStream(BLOCK * 8)
    private var accumulator = 0L
    private var count = 0

    fun write(value: Long, bits: Int) {
        var left = bits
        while (left > 0) {
            val take = minOf(left, 32)
            accumulator = (accumulator shl take) or ((value ushr (left - take)) and ((1L shl take) - 1))
            count += take
            left -= take
            while (count >= 8) {
                count -= 8
                bytes.write((accumulator ushr count).toInt() and 0xff)
            }
        }
    }

    fun unary(zeros: Long) {
        var left = zeros
        while (left >= 32) {
            write(0, 32)
            left -= 32
        }
        write(1, left.toInt() + 1)
    }

    fun align() {
        if (count > 0) write(0, 8 - count)
    }
}

private fun crc(data: ByteArray, polynomial: Int, width: Int): Int {
    val top = 1 shl (width - 1)
    val mask = (1 shl width) - 1
    var value = 0
    for (byte in data) {
        value = value xor ((byte.toInt() and 0xff) shl (width - 8))
        repeat(8) { value = if (value and top != 0) (value shl 1) xor polynomial else value shl 1 }
        value = value and mask
    }
    return value
}

private fun residuals(samples: IntArray, n: Int, order: Int, out: IntArray) {
    for (i in order until n) {
        out[i] = when (order) {
            0 -> samples[i]
            1 -> samples[i] - samples[i - 1]
            2 -> samples[i] - 2 * samples[i - 1] + samples[i - 2]
            3 -> samples[i] - 3 * samples[i - 1] + 3 * samples[i - 2] - samples[i - 3]
            else -> samples[i] - 4 * samples[i - 1] + 6 * samples[i - 2] - 4 * samples[i - 3] + samples[i - 4]
        }
    }
}

private fun fold(v: Int): Long = if (v >= 0) v.toLong() shl 1 else (-(v.toLong()) shl 1) - 1

private fun BitWriter.subframe(samples: IntArray, n: Int, work: IntArray) {
    var order = 0
    var best = Long.MAX_VALUE
    for (candidate in 0..minOf(4, n - 1)) {
        residuals(samples, n, candidate, work)
        var sum = 0L
        for (i in candidate until n) sum += Math.abs(work[i].toLong())
        if (sum < best) {
            best = sum
            order = candidate
        }
    }
    residuals(samples, n, order, work)
    write((0b00010000 or (order shl 1)).toLong(), 8) // SUBFRAME_FIXED
    for (i in 0 until order) write(samples[i].toLong(), BITS)

    // Rice bölümleri: 64 örneklik dilimlerde ayrı parametre (yalnız tam blokta).
    var partitionOrder = 0
    while (partitionOrder < 6 && n % (2 shl partitionOrder) == 0 && (n shr (partitionOrder + 1)) > order + 16) {
        partitionOrder++
    }
    write(1, 2) // 5 bit parametreli Rice
    write(partitionOrder.toLong(), 4)
    val size = n shr partitionOrder
    var start = order
    for (p in 0 until (1 shl partitionOrder)) {
        val end = (p + 1) * size
        var sum = 0L
        for (i in start until end) sum += fold(work[i])
        val length = (end - start).coerceAtLeast(1)
        var k = 0
        while (k < 30 && (length.toLong() shl (k + 1)) <= sum) k++
        write(k.toLong(), 5)
        for (i in start until end) {
            val u = fold(work[i])
            unary(u ushr k)
            if (k > 0) write(u, k)
        }
        start = end
    }
}

private fun frame(channels: Array<IntArray>, n: Int, number: Int, work: IntArray): ByteArray {
    val header = BitWriter()
    header.write(0xFFF8, 16)
    header.write(0b0111, 4) // blok boyu: başlık sonunda 16 bit
    header.write(0, 4) // örnekleme hızı STREAMINFO'da
    header.write((channels.size - 1).toLong(), 4)
    header.write(0b110, 3) // 24 bit
    header.write(0, 1)
    // kare numarası, UTF-8 biçiminde
    if (number < 0x80) {
        header.write(number.toLong(), 8)
    } else {
        var extra = 1
        while (number.toLong() >= (1L shl (5 * extra + 6))) extra++
        header.write(((0xFF shl (7 - extra)) and 0xFF).toLong() or (number.toLong() ushr (6 * extra)), 8)
        for (i in extra - 1 downTo 0) header.write(0x80L or ((number.toLong() ushr (6 * i)) and 0x3F), 8)
    }
    header.write((n - 1).toLong(), 16)
    header.write(crc(header.bytes.toByteArray(), 0x07, 8).toLong(), 8)
    for (channel in channels) header.subframe(channel, n, work)
    header.align()
    val body = header.bytes.toByteArray()
    val footer = crc(body, 0x8005, 16)
    return body + byteArrayOf((footer shr 8).toByte(), footer.toByte())
}

fun writeFlac(source: PcmSource, file: File, tags: Tags, progress: (Long) -> Unit) {
    val channelCount = source.channels
    val md5 = MessageDigest.getInstance("MD5")
    val floats = FloatArray(BLOCK * channelCount)
    val chunk = FloatArray(BLOCK * channelCount)
    val channels = Array(channelCount) { IntArray(BLOCK) }
    val raw = ByteArray(BLOCK * channelCount * 3)
    val work = IntArray(BLOCK)
    var total = 0L
    var minFrame = Int.MAX_VALUE
    var maxFrame = 0
    file.delete()
    BufferedOutputStream(file.outputStream()).use { out ->
        out.write("fLaC".toByteArray())
        out.write(byteArrayOf(0, 0, 0, 34))
        out.write(ByteArray(34)) // STREAMINFO sonda doldurulur
        val comment = tags.vorbisComment()
        out.write(byteArrayOf(0x84.toByte(), (comment.size shr 16).toByte(), (comment.size shr 8).toByte(), comment.size.toByte()))
        out.write(comment)
        var number = 0
        var available = 0 // chunk içindeki kare
        var used = 0
        var ended = false
        while (!ended) {
            var filled = 0
            while (filled < BLOCK) {
                if (used == available) {
                    available = source.read(chunk)
                    used = 0
                    if (available < 0) {
                        available = 0
                        ended = true
                        break
                    }
                }
                val n = minOf(available - used, BLOCK - filled)
                System.arraycopy(chunk, used * channelCount, floats, filled * channelCount, n * channelCount)
                used += n
                filled += n
            }
            if (filled == 0) break
            var at = 0
            for (i in 0 until filled) {
                for (c in 0 until channelCount) {
                    val v = to24Bit(floats[i * channelCount + c])
                    channels[c][i] = v
                    raw[at++] = v.toByte()
                    raw[at++] = (v shr 8).toByte()
                    raw[at++] = (v shr 16).toByte()
                }
            }
            md5.update(raw, 0, at)
            val encoded = frame(channels, filled, number++, work)
            out.write(encoded)
            minFrame = minOf(minFrame, encoded.size)
            maxFrame = maxOf(maxFrame, encoded.size)
            total += filled
            progress(total)
        }
    }
    val info = BitWriter()
    info.write(BLOCK.toLong(), 16)
    info.write(BLOCK.toLong(), 16)
    info.write(if (total == 0L) 0 else minFrame.toLong(), 24)
    info.write(maxFrame.toLong(), 24)
    info.write(source.sampleRate.toLong(), 20)
    info.write((channelCount - 1).toLong(), 3)
    info.write((BITS - 1).toLong(), 5)
    info.write(total, 36)
    RandomAccessFile(file, "rw").use {
        it.seek(8)
        it.write(info.bytes.toByteArray())
        it.write(md5.digest())
    }
}
