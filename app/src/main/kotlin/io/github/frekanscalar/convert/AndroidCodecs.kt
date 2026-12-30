package io.github.frekanscalar.convert

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.floor

/** AAC: MediaCodec + MediaMuxer. MP3: LAME. FLAC/WAV: kendi yazıcımız. */
class AndroidCodecs(private val context: Context) : Codecs {
    override fun encode(source: PcmSource, format: OutputFormat, tags: Tags, file: File, progress: (Long) -> Unit) {
        when (format) {
            OutputFormat.FLAC -> writeFlac(source, file, tags, progress)
            OutputFormat.WAV -> writeWav(source, file, progress)
            OutputFormat.MP3 -> writeMp3(source, format.kbps, tags, file, progress)
            else -> {
                writeAac(source, format.kbps, file, progress)
                writeMp4Tags(file, tags)
            }
        }
    }

    override fun decode(file: File, format: OutputFormat): PcmSource =
        if (format == OutputFormat.WAV) WavSource(file.inputStream().buffered())
        else MediaSource(context, Uri.fromFile(file))

    companion object {
        /** Cihazın AAC kodlayıcısı bu bit hızını veriyor mu? */
        fun aacSupported(kbps: Int): Boolean = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
            codec.isEncoder && codec.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_AUDIO_AAC, true) } &&
                codec.getCapabilitiesForType(MediaFormat.MIMETYPE_AUDIO_AAC)
                    .audioCapabilities?.bitrateRange?.contains(kbps * 1000) == true
        }
    }
}

private fun writeMp3(source: PcmSource, kbps: Int, tags: Tags, file: File, progress: (Long) -> Unit) {
    val handle = Native.lameOpen(source.sampleRate, source.channels, kbps)
    if (handle == 0L) throw ConvertException("MP3 kodlayıcı açılamadı.")
    try {
        file.outputStream().buffered().use { out ->
            val id3 = tags.id3v23()
            out.write(id3)
            val pcm = FloatArray(4096 * source.channels)
            val encoded = ByteArray(4096 * 5 / 4 + 7200)
            fun emit(size: Int) {
                if (size < 0) throw ConvertException("MP3 kodlanamadı ($size).")
                out.write(encoded, 0, size)
            }
            var frames = 0L
            while (true) {
                val n = source.read(pcm)
                if (n < 0) break
                emit(Native.lameEncode(handle, pcm, n, encoded))
                frames += n
                progress(frames)
            }
            emit(Native.lameFlush(handle, encoded))
        }
        // Baştaki boş çerçevenin yerine Info çerçevesi (gecikme/dolgu bilgisi).
        val frame = ByteArray(2880)
        val size = Native.lameTagFrame(handle, frame)
        if (size in 1..frame.size) {
            RandomAccessFile(file, "rw").use {
                it.seek(tags.id3v23().size.toLong())
                it.write(frame, 0, size)
            }
        }
    } finally {
        Native.lameClose(handle)
    }
}

/**
 * Android'in AAC kodlayıcısı akış sonunda gecikme kadar sesi (~2500 örnek)
 * boşaltmıyor; son ~50 ms kaybolmasın diye sona sessizlik eklenir.
 */
private const val TAIL_PADDING = 3072

private fun writeAac(source: PcmSource, kbps: Int, file: File, progress: (Long) -> Unit) {
    val rate = source.sampleRate
    val channels = source.channels
    val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    var muxer: MediaMuxer? = null
    var track = -1
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        file.delete()
        val writer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = writer
        val floats = FloatArray(2048 * channels)
        var held = 0 // floats içindeki kare
        var sent = 0 // bunların kodlayıcıya verilen kısmı
        var frames = 0L
        var inputDone = false
        var padding = TAIL_PADDING
        var idle = 0
        val dither = Random(7)
        val info = MediaCodec.BufferInfo()
        while (true) {
            if (!inputDone) {
                if (sent == held) {
                    held = source.read(floats).coerceAtLeast(0)
                    sent = 0
                    if (held == 0 && padding > 0) {
                        held = minOf(padding, floats.size / channels)
                        floats.fill(0f, 0, held * channels)
                        padding -= held
                    }
                }
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val time = frames * 1_000_000 / rate
                    if (held == 0) {
                        codec.queueInputBuffer(index, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        val buffer = codec.getInputBuffer(index)!!.order(ByteOrder.nativeOrder())
                        buffer.clear()
                        val n = minOf(held - sent, buffer.remaining() / (2 * channels))
                        for (i in sent * channels until (sent + n) * channels) {
                            // 16 bite TPDF dither ile
                            val value = floats[i] * 32768f + dither.nextFloat() - dither.nextFloat()
                            buffer.putShort(floor(value + 0.5f).toInt().coerceIn(-32768, 32767).toShort())
                        }
                        codec.queueInputBuffer(index, 0, n * 2 * channels, time, 0)
                        sent += n
                        frames += n
                        progress(frames)
                    }
                }
            }
            val index = codec.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = writer.addTrack(codec.outputFormat)
                writer.start()
            } else if (index >= 0) {
                idle = 0
                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (!config && info.size > 0) writer.writeSampleData(track, codec.getOutputBuffer(index)!!, info)
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } else if (inputDone && ++idle > 500) {
                throw ConvertException("AAC kodlayıcı yanıt vermiyor.")
            }
        }
        writer.stop() // moov burada yazılır; hata başarı sayılmaz
    } catch (e: ConvertException) {
        throw e
    } catch (e: MediaCodec.CodecException) {
        throw ConvertException("AAC $kbps kbps bu cihazda kodlanamadı; 256 seçin.")
    } finally {
        runCatching { codec.stop() }
        codec.release()
        runCatching { muxer?.release() }
    }
}
