package io.github.frekanscalar

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.frekanscalar.convert.AndroidCodecs
import io.github.frekanscalar.convert.ConvertState
import io.github.frekanscalar.convert.ConvertService
import io.github.frekanscalar.convert.Item
import io.github.frekanscalar.convert.Job
import io.github.frekanscalar.convert.MediaSource
import io.github.frekanscalar.convert.Method
import io.github.frekanscalar.convert.OutputFormat
import io.github.frekanscalar.convert.PcmSource
import io.github.frekanscalar.convert.Records
import io.github.frekanscalar.convert.Status
import io.github.frekanscalar.convert.WavSource
import io.github.frekanscalar.convert.convertAndSave
import io.github.frekanscalar.convert.readMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/** İlk kanalın örnekleri ve örnekleme hızı. */
private fun firstChannel(source: PcmSource): Pair<FloatArray, Int> = source.use {
    val out = ArrayList<Float>()
    val buffer = FloatArray(4096 * it.channels)
    while (true) {
        val n = it.read(buffer)
        if (n < 0) break
        for (i in 0 until n) out.add(buffer[i * it.channels])
    }
    out.toFloatArray() to it.sampleRate
}

private fun dominant(x: FloatArray, around: Double, sr: Int): Double {
    val windowed = DoubleArray(x.size) { x[it] * (0.5 - 0.5 * cos(2 * PI * it / x.size)) }
    fun power(hz: Double): Double {
        var re = 0.0
        var im = 0.0
        val w = 2 * PI * hz / sr
        for (i in windowed.indices) {
            re += windowed[i] * cos(w * i)
            im += windowed[i] * sin(w * i)
        }
        return re * re + im * im
    }
    var low = around - 0.4
    var high = around + 0.4
    repeat(24) {
        val a = low + (high - low) / 3
        val b = high - (high - low) / 3
        if (power(a) < power(b)) low = a else high = b
    }
    return (low + high) / 2
}

/** En iyi sinüs çıkarıldıktan sonra kalan (dB). */
private fun residual(x: FloatArray, hz: Double, sr: Int): Double {
    val block = sr / 10
    val w = 2 * PI * hz / sr
    val c = DoubleArray(block) { cos(w * it) }
    val s = DoubleArray(block) { sin(w * it) }
    var cc = 0.0
    var ss = 0.0
    var cs = 0.0
    for (i in 0 until block) {
        cc += c[i] * c[i]; ss += s[i] * s[i]; cs += c[i] * s[i]
    }
    val det = cc * ss - cs * cs
    var total = 0.0
    var rest = 0.0
    var start = 0
    while (start + block <= x.size) {
        var xc = 0.0
        var xs = 0.0
        for (i in 0 until block) {
            xc += x[start + i] * c[i]; xs += x[start + i] * s[i]
        }
        val a = (xc * ss - xs * cs) / det
        val b = (xs * cc - xc * cs) / det
        for (i in 0 until block) {
            val model = a * c[i] + b * s[i]
            total += model * model
            rest += (x[start + i] - model) * (x[start + i] - model)
        }
        start += block
    }
    return 10 * log10(rest / total + 1e-30)
}

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    @Before
    fun permissions() = grantPermissions()

    /** Çıktıyı CI artefaktına kopyalar (ayrı araçla da incelenebilsin). */
    private fun keep(uri: Uri, name: String) {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        context.contentResolver.openInputStream(uri)?.use { input ->
            File(folder, name).outputStream().use { input.copyTo(it) }
        }
    }

    private fun keepText(line: String) {
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        File(folder, "olcum.txt").appendText(line + "\n")
    }

    private fun asset(name: String): Uri {
        val file = File(context.cacheDir, name)
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(file)
    }

    private fun check(
        input: String,
        format: OutputFormat,
        method: Method = Method.CLEAN,
        seconds: Double = 6.0,
        limit: Double = -55.0,
    ) {
        val uri = asset(input)
        val item = Item(uri, input, 0)
        val (saved, result) = convertAndSave(context, item, Job(listOf(item), 432.0, 440.0, method, format, null))
        try {
            keep(saved.uri, "${method.name}-${input.substringBefore('.')}-${saved.name}")
            val source = if (format == OutputFormat.WAV) {
                WavSource(context.contentResolver.openInputStream(saved.uri)!!.buffered())
            } else {
                MediaSource(context, saved.uri)
            }
            val (x, rate) = firstChannel(source)
            val middle = x.copyOfRange(rate, x.size - rate)
            val hz = dominant(middle, 432.0, rate)
            val rest = residual(middle, hz, rate)
            val peak = x.maxOf { abs(it) }
            // Sesin sonu kesilmemeli: ilk ve son duyulur örnek arası beklenen süre kadar.
            val audible = (x.indexOfLast { abs(it) > 0.02f } - x.indexOfFirst { abs(it) > 0.02f }).toDouble() / rate
            keepText("sesli ${"%.4f".format(audible)} s | $input ${saved.name} ${method.name} %.4f Hz %.1f dB tepe %.4f kazanc %.2f".format(hz, rest, peak, result.gainDb))
            val expected = if (method == Method.CLEAN) seconds * 440 / 432 else seconds
            println(
                "SONUC $input -> ${saved.name} ${method.name}: %.4f Hz, kalan %.1f dB, tepe %.4f, süre %.3f (beklenen %.3f), kazanç %.2f"
                    .format(hz, rest, peak, result.frames.toDouble() / result.sampleRate, expected, result.gainDb),
            )
            assertEquals(432.0, hz, 0.1)
            assertTrue("ses kesik: $audible s", audible > (if (method == Method.CLEAN) seconds * 440 / 432 else seconds) - 0.015)
            assertTrue("kalan $rest", rest < limit)
            assertTrue("tepe $peak", peak < 0.99996f)
            assertEquals(expected, result.frames.toDouble() / result.sampleRate, 0.1)
            assertTrue(saved.name, saved.name.contains("_432Hz"))
            assertTrue(Records.existing(context).any { it.uri == saved.uri })
        } finally {
            context.contentResolver.delete(saved.uri, null, null)
        }
    }

    @Test fun wav24ToFlac() = check("tone24.wav", OutputFormat.FLAC, limit = -85.0)
    @Test fun wav24ToWav() = check("tone24.wav", OutputFormat.WAV, limit = -110.0)
    @Test fun wavToAac256() = check("tone24.wav", OutputFormat.AAC256, limit = -45.0)
    @Test fun wavToAac192() = check("tone24.wav", OutputFormat.AAC192, limit = -45.0)
    @Test fun wavToMp3() = check("tone24.wav", OutputFormat.MP3)
    @Test fun mp3ToAac() = check("tone.mp3", OutputFormat.AAC256, limit = -45.0)
    @Test fun videoToFlac() = check("video.mp4", OutputFormat.FLAC)
    @Test fun flac96ToMp3() = check("tone96.flac", OutputFormat.MP3, seconds = 4.0)
    @Test fun keepDurationFlac() = check("tone24.wav", OutputFormat.FLAC, Method.KEEP)
    @Test fun keepDurationMp3FromVideo() = check("video.mp4", OutputFormat.MP3, Method.KEEP)

    @Test
    fun aac320IfSupported() {
        if (AndroidCodecs.aacSupported(320)) check("tone24.wav", OutputFormat.AAC320, limit = -45.0)
    }

    @Test
    fun tagsSurviveInM4aAndMp3() {
        for (format in listOf(OutputFormat.AAC256, OutputFormat.MP3, OutputFormat.FLAC)) {
            val item = Item(asset("tone.mp3"), "tone.mp3", 0)
            val (saved, _) = convertAndSave(context, item, Job(listOf(item), 432.0, 440.0, Method.CLEAN, format, null))
            try {
                val tags = readMetadata(context, saved.uri).first
                assertEquals("$format", "Deneme Şarkı", tags.title)
                assertEquals("$format", "Sanatçı", tags.artist)
            } finally {
                context.contentResolver.delete(saved.uri, null, null)
            }
        }
    }

    @Test
    fun serviceConvertsThenPlaysWithLiveModeRules() {
        val item = Item(asset("tone.mp3"), "tone.mp3", 6000)
        instrumentation.runOnMainSync {
            ConvertState.items.clear()
            ConvertState.items.add(item)
        }
        // Ön plan servisi görünür bir etkinlik varken başlatılır (gerçek kullanım).
        val activity = instrumentation.startActivitySync(
            android.content.Intent(context, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        instrumentation.runOnMainSync {
            ConvertService.start(context, Job(listOf(item), 432.0, 440.0, Method.CLEAN, OutputFormat.AAC256, null))
        }
        waitFor("dönüştürme") { !ConvertState.running }
        assertEquals(ConvertState.items[0].message, Status.DONE, ConvertState.items[0].status)
        val record = Records.existing(context).first()

        lateinit var future: com.google.common.util.concurrent.ListenableFuture<MediaController>
        instrumentation.runOnMainSync {
            future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
                .buildAsync()
        }
        val controller = future.get()
        fun <T> main(block: () -> T): T {
            var value: T? = null
            instrumentation.runOnMainSync { value = block() }
            @Suppress("UNCHECKED_CAST")
            return value as T
        }
        try {
            Mode.save(context, 432)
            fun play(song: Song) {
                main {
                    controller.setMediaItems(listOf(song.toMediaItem()))
                    controller.prepare()
                    controller.play()
                }
                waitFor("çalma") {
                    val error = main { controller.playerError }
                    assertTrue("çalma hatası ${error?.errorCodeName}", error == null)
                    main { controller.currentPosition } > 700
                }
            }
            // Özgün dosya: anlık 432 uygulanır (float çıkışlı işlemci zinciri çalışıyor).
            play(Song("a", record.uri, "a", "a", 0, converted = false))
            assertEquals(432, main { Mode.active(controller.playbackParameters) })
            for (hz in listOf(963, 741, 0, 432)) {
                main { controller.playbackParameters = Mode.parameters(hz) }
                Thread.sleep(600)
                assertEquals(hz, main { Mode.active(controller.playbackParameters) })
                assertTrue(main { controller.playerError == null && controller.playbackState == Player.STATE_READY })
            }
            // Çevrilmiş dosya: ikinci kez kaydırılmaz.
            main { controller.stop() }
            play(Song("b", record.uri, "b", "b", 0, converted = true))
            waitFor("kapalı mod") { main { Mode.active(controller.playbackParameters) } == 0 }
        } finally {
            main { controller.stop(); controller.release() }
            activity.finish()
            context.contentResolver.delete(record.uri, null, null)
        }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
        while (!condition()) {
            assertTrue("zaman aşımı: $what", System.currentTimeMillis() < end)
            Thread.sleep(100)
        }
    }
}

fun grantPermissions() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val permissions = buildList {
        if (Build.VERSION.SDK_INT >= 33) {
            add(Manifest.permission.READ_MEDIA_AUDIO)
            add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    // grantRuntimePermission API 28 ile geldi; kabuk komutu eski sürümlerde de çalışır.
    permissions.forEach {
        val command = "pm grant ${instrumentation.targetContext.packageName} $it"
        android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { stream -> stream.readBytes() }
    }
}
