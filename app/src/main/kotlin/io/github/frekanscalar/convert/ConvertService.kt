package io.github.frekanscalar.convert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.frekanscalar.MainActivity
import io.github.frekanscalar.R
import io.github.frekanscalar.audio.tuning
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread

/** Tek dosyayı çevirip kaydeder. Servis ve cihaz testleri aynı yolu kullanır. */
fun convertAndSave(
    context: Context,
    item: Item,
    job: Job,
    progress: (Float) -> Unit = {},
    checkCancelled: () -> Unit = {},
): Pair<Saved, Converted> {
    val work = File(context.cacheDir, "convert").apply { mkdirs() }
    val tune = tuning(job.targetHz, job.sourceA4)
    val (tags, _) = readMetadata(context, item.uri)
    val isWav = item.name.endsWith(".wav", ignoreCase = true)
    val open: () -> PcmSource = {
        // WAV kendi okuyucumuzla: 24 bit duyarlık korunur.
        val wav = if (isWav) {
            runCatching {
                context.contentResolver.openInputStream(item.uri)?.buffered()?.let { stream ->
                    runCatching { WavSource(stream) }.onFailure { stream.close() }.getOrNull()
                }
            }.getOrNull()
        } else {
            null
        }
        wav ?: MediaSource(context, item.uri)
    }
    val converted = Engine.convert(
        open, tune, job.method, job.format, tags, work, AndroidCodecs(context),
        { source, factor -> Stretched(source, factor) }, progress, checkCancelled,
    )
    try {
        val stem = item.name.substringBeforeLast('.').ifBlank { "ses" } + suffix(job.targetHz)
        val saved = save(context, converted.file, job.folder, stem, job.format)
        Records.add(context, Record(saved.uri, saved.name, job.targetHz, converted.durationMs))
        return saved to converted
    } finally {
        converted.file.delete()
    }
}

class ConvertService : Service() {
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            ConvertState.cancelRequested = true
            if (worker == null) stopSelf()
            return START_NOT_STICKY
        }
        val job = ConvertState.job
        if (job == null || worker != null) {
            if (worker == null) stopSelf()
            return START_NOT_STICKY
        }
        manager().createNotificationChannel(
            NotificationChannel(CHANNEL, "Dönüştürme", NotificationManager.IMPORTANCE_LOW),
        )
        ServiceCompat.startForeground(
            this, NOTIFICATION, notification(0, job.items.size),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        worker = thread(name = "convert") { run(job) }
        return START_NOT_STICKY
    }

    private fun run(job: Job) {
        val wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "frekans:convert")
        wake.acquire(6 * 60 * 60 * 1000L)
        try {
            File(cacheDir, "convert").listFiles()?.forEach { it.delete() } // yarım kalanlar
            job.items.forEachIndexed { index, item ->
                if (ConvertState.cancelRequested) {
                    ConvertState.update(item.uri, Status.CANCELLED, "İptal edildi")
                    return@forEachIndexed
                }
                ConvertState.update(item.uri, Status.RUNNING)
                manager().notify(NOTIFICATION, notification(index, job.items.size))
                try {
                    val (saved, result) = convertAndSave(
                        this, item, job,
                        { ConvertState.progress = (index + it) / job.items.size },
                        { if (ConvertState.cancelRequested) throw CancellationException() },
                    )
                    ConvertState.update(item.uri, Status.DONE, (listOf(saved.name) + result.notes).joinToString("\n"))
                    ConvertState.version++
                } catch (e: CancellationException) {
                    ConvertState.update(item.uri, Status.CANCELLED, "İptal edildi")
                } catch (e: ConvertException) {
                    ConvertState.update(item.uri, Status.FAILED, e.message.orEmpty())
                } catch (e: Throwable) { // bellek ya da native yükleme hatası da görünür olsun
                    ConvertState.update(item.uri, Status.FAILED, "Çevrilemedi: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
                }
            }
        } finally {
            if (wake.isHeld) wake.release()
            ConvertState.running = false
            ConvertState.job = null
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            worker = null
            stopSelf()
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        ConvertState.cancelRequested = true
    }

    override fun onDestroy() {
        if (worker != null) ConvertState.cancelRequested = true
        super.onDestroy()
    }

    private fun manager() = getSystemService(NotificationManager::class.java)

    private fun notification(index: Int, total: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val cancel = PendingIntent.getService(
            this, 2, Intent(this, ConvertService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Frekans çevriliyor")
            .setContentText("${index + 1} / $total")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "İptal", cancel)
            .build()
    }

    companion object {
        private const val CHANNEL = "convert"
        private const val NOTIFICATION = 42
        private const val ACTION_CANCEL = "cancel"

        fun start(context: Context, job: Job) {
            ConvertState.job = job
            ConvertState.cancelRequested = false
            ConvertState.running = true
            ConvertState.progress = 0f
            context.startForegroundService(Intent(context, ConvertService::class.java))
        }

        fun cancel() {
            ConvertState.cancelRequested = true
        }
    }
}
