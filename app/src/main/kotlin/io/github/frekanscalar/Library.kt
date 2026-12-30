package io.github.frekanscalar

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import io.github.frekanscalar.convert.looksConverted

data class Song(
    val id: String,
    val uri: Uri,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val converted: Boolean = false,
) {
    fun toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setArtist(artist).setExtras(Mode.extras(converted)).build(),
        )
        .build()
}

/** Cihazdaki müzik dosyaları (MediaStore). Sorgu başarısızsa istisna fırlatır. */
fun loadSongs(context: Context): List<Song> {
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val columns = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DISPLAY_NAME,
    )
    val cursor = context.contentResolver.query(
        collection, columns, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
        "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
    ) ?: error("Müzik kitaplığı açılamadı.")
    return cursor.use {
        buildList {
            while (it.moveToNext()) {
                val id = it.getLong(0)
                val artist = it.getString(2)?.takeUnless { name -> name == MediaStore.UNKNOWN_STRING }
                add(
                    Song(
                        id = id.toString(),
                        uri = ContentUris.withAppendedId(collection, id),
                        title = it.getString(1) ?: "Adsız",
                        artist = artist ?: "Bilinmeyen sanatçı",
                        durationMs = it.getLong(3),
                        converted = looksConverted(it.getString(4).orEmpty()),
                    ),
                )
            }
        }
    }
}
