package io.github.frekanscalar.convert

import io.github.frekanscalar.audio.formatHz

/** CLEAN: hız+perde birlikte (süre değişir). KEEP: yalnız perde (süre aynı). */
enum class Method(val label: String) {
    CLEAN("En temiz (hız+perde)"),
    KEEP("Süre aynı (yalnız perde)"),
}

enum class OutputFormat(
    val label: String,
    val extension: String,
    val mime: String,
    val kbps: Int = 0,
) {
    AAC256("AAC M4A 256", "m4a", "audio/mp4", 256),
    AAC192("AAC M4A 192", "m4a", "audio/mp4", 192),
    AAC320("AAC M4A 320", "m4a", "audio/mp4", 320),
    MP3("MP3 320", "mp3", "audio/mpeg", 320),
    FLAC("FLAC 24 bit (kayıpsız)", "flac", "audio/flac"),
    WAV("WAV 24 bit (kayıpsız, büyük)", "wav", "audio/x-wav");

    val lossy get() = kbps > 0

    /** Kodlanacak en yüksek tepe (dBFS). Kayıplıda kodlayıcı taşmasına pay bırakılır. */
    val ceilingDb get() = if (lossy) -1.0 else -0.1

    /** Biçimin izin verdiği en yakın örnekleme hızı; 44,1/48 kHz korunur. */
    fun outputRate(sampleRate: Int): Int {
        if (!lossy) return sampleRate
        if (sampleRate == 44100 || sampleRate == 48000) return sampleRate
        return if (sampleRate % 11025 == 0) 44100 else 48000
    }

    val maxChannels get() = if (lossy) 2 else 8
}

fun suffix(targetHz: Double): String = "_${formatHz(targetHz)}Hz"

/** Var olan dosyanın üstüne yazmayan ilk ad (masaüstündeki gibi " (2)"). */
fun freeName(stem: String, extension: String, exists: (String) -> Boolean): String {
    var name = "$stem.$extension"
    var n = 2
    while (exists(name)) {
        name = "$stem ($n).$extension"
        n++
    }
    return name
}

private val CONVERTED_NAME = Regex("_\\d+(\\.\\d+)?Hz( \\(\\d+\\))?(\\.[A-Za-z0-9]+)?$")

/** Adı çevrilmiş dosya eki taşıyor mu? Böyle dosyaya anlık çevirme uygulanmaz. */
fun looksConverted(fileName: String): Boolean = CONVERTED_NAME.containsMatchIn(fileName)

class ConvertException(message: String) : Exception(message)
