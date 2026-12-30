package io.github.frekanscalar.convert

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Status { WAITING, RUNNING, DONE, FAILED, CANCELLED }

data class Item(
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val status: Status = Status.WAITING,
    val message: String = "",
)

data class Job(
    val items: List<Item>,
    val targetHz: Double,
    val sourceA4: Double,
    val method: Method,
    val format: OutputFormat,
    val folder: Uri?,
)

/** Çevir ekranı ile servisin ortak durumu (süreç boyunca yaşar). */
object ConvertState {
    val items = mutableStateListOf<Item>()
    var preset by mutableIntStateOf(432) // 0: özel
    var customHz by mutableStateOf("")
    var sourceA4 by mutableStateOf("440")
    var method by mutableStateOf(Method.CLEAN)
    var format by mutableStateOf(OutputFormat.AAC256)
    var running by mutableStateOf(false)
    var progress by mutableFloatStateOf(0f)

    /** Her kaydedilen dosyada artar; Çevrilenler listesi yenilenir. */
    var version by mutableIntStateOf(0)

    @Volatile
    var job: Job? = null

    @Volatile
    var cancelRequested = false

    fun update(uri: Uri, status: Status, message: String = "") {
        val index = items.indexOfFirst { it.uri == uri }
        if (index >= 0) items[index] = items[index].copy(status = status, message = message)
    }
}
