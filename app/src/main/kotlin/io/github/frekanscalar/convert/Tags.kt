package io.github.frekanscalar.convert

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** Korunan etiketler (masaüstündeki TAG_KEYS). */
data class Tags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val composer: String? = null,
    val genre: String? = null,
    val date: String? = null,
    val track: String? = null,
    val disc: String? = null,
) {
    fun vorbisComment(): ByteArray {
        val entries = listOfNotNull(
            title?.let { "TITLE=$it" }, artist?.let { "ARTIST=$it" }, album?.let { "ALBUM=$it" },
            albumArtist?.let { "ALBUMARTIST=$it" }, composer?.let { "COMPOSER=$it" },
            genre?.let { "GENRE=$it" }, date?.let { "DATE=$it" },
            track?.let { "TRACKNUMBER=$it" }, disc?.let { "DISCNUMBER=$it" },
        )
        val out = ByteArrayOutputStream()
        fun string(text: String) {
            val bytes = text.toByteArray()
            for (shift in 0..24 step 8) out.write(bytes.size shr shift)
            out.write(bytes)
        }
        string("Frekans Calar")
        for (shift in 0..24 step 8) out.write(entries.size shr shift)
        entries.forEach(::string)
        return out.toByteArray()
    }

    /** ID3v2.3 etiketi (UTF-16). Etiket yoksa boş dizi. */
    fun id3v23(): ByteArray {
        val frames = ByteArrayOutputStream()
        listOf(
            "TIT2" to title, "TPE1" to artist, "TALB" to album, "TPE2" to albumArtist,
            "TCOM" to composer, "TCON" to genre, "TYER" to date?.take(4), "TRCK" to track, "TPOS" to disc,
        ).forEach { (id, value) ->
            if (value.isNullOrBlank()) return@forEach
            val text = byteArrayOf(1) + value.toByteArray(Charsets.UTF_16) // BOM'lu UTF-16
            frames.write(id.toByteArray())
            frames.write(ByteBuffer.allocate(4).putInt(text.size).array())
            frames.write(0)
            frames.write(0)
            frames.write(text)
        }
        if (frames.size() == 0) return ByteArray(0)
        val size = frames.size()
        val header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0,
            (size shr 21 and 0x7f).toByte(), (size shr 14 and 0x7f).toByte(),
            (size shr 7 and 0x7f).toByte(), (size and 0x7f).toByte(),
        )
        return header + frames.toByteArray()
    }

    /** MP4 `udta` kutusu (iTunes biçimi). Etiket yoksa boş dizi. */
    fun mp4UserData(): ByteArray {
        val items = ByteArrayOutputStream()
        fun text(name: String, value: String?) {
            if (value.isNullOrBlank()) return
            items.write(box(name, box("data", int(1) + int(0) + value.toByteArray())))
        }
        fun number(name: String, value: String?, trailing: Int) {
            val parts = value?.split('/') ?: return
            val index = parts[0].trim().toIntOrNull() ?: return
            val count = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
            val body = byteArrayOf(0, 0, (index shr 8).toByte(), index.toByte(), (count shr 8).toByte(), count.toByte()) +
                ByteArray(trailing)
            items.write(box(name, box("data", int(0) + int(0) + body)))
        }
        text("\u00a9nam", title)
        text("\u00a9ART", artist)
        text("\u00a9alb", album)
        text("aART", albumArtist)
        text("\u00a9wrt", composer)
        text("\u00a9gen", genre)
        text("\u00a9day", date)
        number("trkn", track, 2)
        number("disk", disc, 0)
        if (items.size() == 0) return ByteArray(0)
        val handler = box("hdlr", int(0) + int(0) + "mdirappl".toByteArray(Charsets.ISO_8859_1) + ByteArray(9))
        return box("udta", box("meta", int(0) + handler + box("ilst", items.toByteArray())))
    }
}

private fun int(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

internal fun box(type: String, body: ByteArray): ByteArray =
    int(8 + body.size) + type.toByteArray(Charsets.ISO_8859_1) + body

private class Atom(val type: String, val start: Long, val size: Long)

private fun atoms(file: RandomAccessFile): List<Atom> {
    val found = ArrayList<Atom>()
    var at = 0L
    while (at + 8 <= file.length()) {
        file.seek(at)
        var size = file.readInt().toLong() and 0xffffffffL
        val type = ByteArray(4).also { file.readFully(it) }.toString(Charsets.ISO_8859_1)
        if (size == 1L) size = file.readLong()
        if (size == 0L) size = file.length() - at
        if (size < 8) throw ConvertException("M4A yapısı okunamadı.")
        found.add(Atom(type, at, size))
        at += size
    }
    return found
}

/** moov içindeki parça konumlarını (stco/co64), [from] sonrasındakiler için [delta] kaydırır. */
private fun shiftOffsets(moov: ByteBuffer, start: Int, end: Int, from: Long, delta: Int) {
    var at = start
    while (at + 8 <= end) {
        val size = moov.getInt(at)
        if (size < 8 || at + size > end) return
        val type = String(ByteArray(4) { moov.get(at + 4 + it) }, Charsets.ISO_8859_1)
        when (type) {
            "trak", "mdia", "minf", "stbl" -> shiftOffsets(moov, at + 8, at + size, from, delta)
            "stco" -> for (i in 0 until moov.getInt(at + 12)) {
                val position = at + 16 + i * 4
                val value = moov.getInt(position).toLong() and 0xffffffffL
                if (value >= from) moov.putInt(position, (value + delta).toInt())
            }
            "co64" -> for (i in 0 until moov.getInt(at + 12)) {
                val position = at + 16 + i * 8
                val value = moov.getLong(position)
                if (value >= from) moov.putLong(position, value + delta)
            }
        }
        at += size
    }
}

/** MediaMuxer etiket yazamadığı için `udta` kutusunu moov'a ekler. */
fun writeMp4Tags(file: File, tags: Tags) {
    val userData = tags.mp4UserData()
    if (userData.isEmpty()) return
    RandomAccessFile(file, "rw").use { raf ->
        val moov = atoms(raf).lastOrNull { it.type == "moov" } ?: throw ConvertException("M4A yapısı okunamadı.")
        val moovEnd = moov.start + moov.size
        val content = ByteArray(moov.size.toInt()).also {
            raf.seek(moov.start)
            raf.readFully(it)
        }
        val tail = ByteArray((raf.length() - moovEnd).toInt()).also { raf.readFully(it) }
        val updated = content + userData
        val buffer = ByteBuffer.wrap(updated)
        buffer.putInt(0, updated.size)
        shiftOffsets(buffer, 8, content.size, moovEnd, userData.size)
        raf.seek(moov.start)
        raf.write(updated)
        raf.write(tail)
    }
}
