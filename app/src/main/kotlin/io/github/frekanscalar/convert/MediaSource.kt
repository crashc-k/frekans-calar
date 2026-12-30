package io.github.frekanscalar.convert

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Ses ya da video dosyasının ilk ses parçasını cihaz çözücüsüyle okur. */
class MediaSource(context: Context, uri: Uri) : PcmSource {
    private val extractor = MediaExtractor()
    private var codec: MediaCodec? = null
    private val info = MediaCodec.BufferInfo()

    override var sampleRate = 0
        private set
    override var channels = 0
        private set
    override var durationUs = 0L
        private set

    private var encoding = AudioFormat.ENCODING_PCM_16BIT
    private var pending = FloatArray(0)
    private var pendingSamples = 0
    private var pendingUsed = 0
    private var inputDone = false
    private var outputDone = false
    private var closed = false

    init {
        try {
            open(context, uri)
        } catch (e: ConvertException) {
            close()
            throw e
        } catch (e: Exception) {
            close()
            throw ConvertException("Dosya okunamadı (bozuk ya da desteklenmiyor).")
        }
    }

    private fun open(context: Context, uri: Uri) {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw ConvertException("Dosyada ses yok.")
        val format = extractor.getTrackFormat(track)
        extractor.selectTrack(track)
        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        if (format.containsKey(MediaFormat.KEY_DURATION)) durationUs = format.getLong(MediaFormat.KEY_DURATION)
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        if (mime != MediaFormat.MIMETYPE_AUDIO_RAW) {
            // 24 bit kaynaklar için float istenir; çözücü vermezse 16 bit döner.
            // Yalnız Android 10+: 8.1'in OMX MP3 çözücüsü bu istekte çöküyor (SIGSEGV).
            if (Build.VERSION.SDK_INT >= 29) {
                format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
            }
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            encoding = AudioFormat.ENCODING_PCM_16BIT
            decodeMore() // gerçek hız ve kanal sayısı ilk çıktıyla belli olur (ör. HE-AAC)
        }
        if (sampleRate <= 0 || channels !in 1..8) throw ConvertException("Ses bilgisi okunamadı.")
    }

    private fun bytesPerSample() = when (encoding) {
        AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        AudioFormat.ENCODING_PCM_8BIT -> 1
        else -> 2
    }

    private fun store(buffer: ByteBuffer) {
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        val count = buffer.remaining() / bytesPerSample()
        if (pending.size < count) pending = FloatArray(count)
        for (i in 0 until count) {
            pending[i] = when (encoding) {
                AudioFormat.ENCODING_PCM_FLOAT -> buffer.float
                AudioFormat.ENCODING_PCM_32BIT -> (buffer.int / 2147483648.0).toFloat()
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                    val value = (buffer.get().toInt() and 0xff) or
                        ((buffer.get().toInt() and 0xff) shl 8) or (buffer.get().toInt() shl 16)
                    value / 8388608f
                }
                AudioFormat.ENCODING_PCM_8BIT -> ((buffer.get().toInt() and 0xff) - 128) / 128f
                else -> buffer.short / 32768f
            }
        }
        pendingSamples = count
        pendingUsed = 0
    }

    /** Sıradaki PCM parçasını [pending] içine alır; bittiyse false. */
    private fun decodeMore(): Boolean {
        val decoder = codec ?: return readRaw()
        var idle = 0
        while (!outputDone) {
            if (!inputDone) {
                val index = decoder.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val size = extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val index = decoder.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val out = decoder.outputFormat
                sampleRate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                encoding = if (out.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    out.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else {
                    AudioFormat.ENCODING_PCM_16BIT
                }
            } else if (index >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                val size = info.size
                if (size > 0) {
                    val buffer = decoder.getOutputBuffer(index)!!
                    buffer.position(info.offset)
                    buffer.limit(info.offset + size)
                    store(buffer)
                }
                decoder.releaseOutputBuffer(index, false)
                if (size > 0) return true
            } else if (inputDone && ++idle > 500) {
                throw ConvertException("Çözücü yanıt vermiyor.")
            }
        }
        return false
    }

    private val rawBuffer by lazy { ByteBuffer.allocateDirect(1 shl 20) }

    private fun readRaw(): Boolean {
        rawBuffer.clear()
        val size = extractor.readSampleData(rawBuffer, 0)
        if (size < 0) return false
        rawBuffer.limit(size)
        rawBuffer.position(0)
        store(rawBuffer)
        extractor.advance()
        return true
    }

    override fun read(buffer: FloatArray): Int {
        while (pendingSamples - pendingUsed < channels) {
            if (!decodeMore()) return -1
        }
        val frames = minOf((pendingSamples - pendingUsed) / channels, buffer.size / channels)
        System.arraycopy(pending, pendingUsed, buffer, 0, frames * channels)
        pendingUsed += frames * channels
        return frames
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { codec?.stop() }
        codec?.release()
        extractor.release()
    }
}
