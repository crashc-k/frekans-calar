package io.github.frekanscalar.convert

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream

fun displayName(context: Context, uri: Uri): String {
    if (uri.scheme == "file") return File(uri.path!!).name
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "ses"
}

fun readMetadata(context: Context, uri: Uri): Pair<Tags, Long> {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        fun get(key: Int) = retriever.extractMetadata(key)?.takeIf { it.isNotBlank() }
        Tags(
            title = get(MediaMetadataRetriever.METADATA_KEY_TITLE),
            artist = get(MediaMetadataRetriever.METADATA_KEY_ARTIST),
            album = get(MediaMetadataRetriever.METADATA_KEY_ALBUM),
            albumArtist = get(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
            composer = get(MediaMetadataRetriever.METADATA_KEY_COMPOSER),
            genre = get(MediaMetadataRetriever.METADATA_KEY_GENRE),
            date = get(MediaMetadataRetriever.METADATA_KEY_YEAR),
            track = get(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
            disc = get(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
        ) to (get(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L)
    } catch (e: Exception) {
        Tags() to 0L
    } finally {
        retriever.release()
    }
}

data class Saved(val uri: Uri, val name: String)

private fun copy(file: File, out: OutputStream?): Long =
    out?.use { target -> file.inputStream().use { it.copyTo(target) } }
        ?: throw ConvertException("Çıktı dosyası açılamadı.")

/** Sonucu seçilen klasöre (yoksa Music/Frekans) üstüne yazmadan kaydeder. */
fun save(context: Context, file: File, folder: Uri?, stem: String, format: OutputFormat): Saved {
    val clean = stem.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(120)
    return when {
        folder != null -> saveToTree(context, file, folder, clean, format)
        Build.VERSION.SDK_INT >= 29 -> saveToMediaStore(context, file, clean, format)
        else -> saveToMusicDir(context, file, clean, format)
    }
}

private fun saveToTree(context: Context, file: File, tree: Uri, stem: String, format: OutputFormat): Saved {
    val resolver = context.contentResolver
    val parentId = DocumentsContract.getTreeDocumentId(tree)
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
    val names = HashSet<String>()
    resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
        while (it.moveToNext()) names.add(it.getString(0).lowercase())
    } ?: throw ConvertException("Çıktı klasörü açılamadı; yeniden seçin.")
    val name = freeName(stem, format.extension) { it.lowercase() in names }
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
    val target = DocumentsContract.createDocument(resolver, parent, format.mime, name)
        ?: throw ConvertException("Klasöre yazılamadı.")
    try {
        if (copy(file, resolver.openOutputStream(target)) != file.length()) throw ConvertException("Dosya eksik yazıldı.")
    } catch (e: Exception) {
        runCatching { DocumentsContract.deleteDocument(resolver, target) }
        throw e
    }
    return Saved(target, displayName(context, target))
}

private fun saveToMediaStore(context: Context, file: File, stem: String, format: OutputFormat): Saved {
    val resolver = context.contentResolver
    val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val path = "${Environment.DIRECTORY_MUSIC}/Frekans/"
    val name = freeName(stem, format.extension) { candidate ->
        File(Environment.getExternalStorageDirectory(), path + candidate).exists() ||
            resolver.query(
                collection, arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ?",
                arrayOf(candidate, path), null,
            )?.use { it.count > 0 } == true
    }
    val values = ContentValues().apply {
        put(MediaStore.Audio.Media.DISPLAY_NAME, name)
        put(MediaStore.Audio.Media.MIME_TYPE, format.mime)
        put(MediaStore.Audio.Media.RELATIVE_PATH, path)
        put(MediaStore.Audio.Media.IS_PENDING, 1)
    }
    val target = resolver.insert(collection, values) ?: throw ConvertException("Music/Frekans klasörüne yazılamadı.")
    try {
        if (copy(file, resolver.openOutputStream(target)) != file.length()) throw ConvertException("Dosya eksik yazıldı.")
        resolver.update(target, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        runCatching { resolver.delete(target, null, null) }
        throw e
    }
    return Saved(target, displayName(context, target))
}

/** Android 8-9: doğrudan dosya yolu (yazma izni gerekir). */
private fun saveToMusicDir(context: Context, file: File, stem: String, format: OutputFormat): Saved {
    @Suppress("DEPRECATION")
    val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Frekans")
    if (!folder.isDirectory && !folder.mkdirs()) throw ConvertException("Music/Frekans klasörü oluşturulamadı (izin?).")
    val target = File(folder, freeName(stem, format.extension) { File(folder, it).exists() })
    try {
        file.copyTo(target, overwrite = false)
    } catch (e: Exception) {
        target.delete()
        throw ConvertException("Dosya yazılamadı: ${e.message}")
    }
    var scanned: Uri? = null
    val lock = Object()
    MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf(format.mime)) { _, uri ->
        synchronized(lock) {
            scanned = uri
            lock.notifyAll()
        }
    }
    synchronized(lock) { if (scanned == null) lock.wait(5000) }
    return Saved(scanned ?: Uri.fromFile(target), target.name)
}

/** "Çevrilenler" listesi. */
data class Record(val uri: Uri, val name: String, val hz: Double, val durationMs: Long)

object Records {
    private fun file(context: Context) = File(context.filesDir, "converted.json")

    @Synchronized
    private fun readAll(context: Context): List<Record> = runCatching {
        val array = JSONArray(file(context).readText())
        List(array.length()) {
            val item = array.getJSONObject(it)
            Record(Uri.parse(item.getString("uri")), item.getString("name"), item.getDouble("hz"), item.getLong("ms"))
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun add(context: Context, record: Record) {
        val array = JSONArray()
        (listOf(record) + readAll(context).filter { it.uri != record.uri }).forEach {
            array.put(JSONObject().put("uri", it.uri.toString()).put("name", it.name).put("hz", it.hz).put("ms", it.durationMs))
        }
        val temp = File(context.filesDir, "converted.tmp")
        temp.writeText(array.toString())
        if (!temp.renameTo(file(context))) throw ConvertException("Çevrilenler listesi yazılamadı.")
    }

    /** Silinmiş ya da erişilemeyen dosyalar listede gösterilmez. */
    fun existing(context: Context): List<Record> = readAll(context).filter { record ->
        runCatching { context.contentResolver.openFileDescriptor(record.uri, "r")?.use { true } }.getOrNull() == true
    }
}
