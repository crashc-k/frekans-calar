package io.github.frekanscalar.convert

/** NDK köprüsü: LAME (MP3) ve Signalsmith Stretch (süre aynı). */
object Native {
    init {
        System.loadLibrary("mp3lame")
        System.loadLibrary("frekans")
    }

    external fun lameOpen(sampleRate: Int, channels: Int, kbps: Int): Long
    external fun lameEncode(handle: Long, pcm: FloatArray, frames: Int, out: ByteArray): Int
    external fun lameFlush(handle: Long, out: ByteArray): Int
    external fun lameTagFrame(handle: Long, out: ByteArray): Int
    external fun lameClose(handle: Long)

    external fun stretchCreate(channels: Int, sampleRate: Int): Long
    external fun stretchLatency(handle: Long, rate: Double): Int
    external fun stretchSeek(handle: Long, pcm: FloatArray, frames: Int)
    external fun stretchProcess(handle: Long, pcm: FloatArray, frames: Int, out: FloatArray, outFrames: Int)
    external fun stretchFlush(handle: Long, out: FloatArray, frames: Int, rate: Double)
    external fun stretchDestroy(handle: Long)
}
