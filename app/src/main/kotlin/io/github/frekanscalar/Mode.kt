package io.github.frekanscalar

import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import io.github.frekanscalar.audio.PRESETS
import io.github.frekanscalar.audio.tuning
import kotlin.math.abs

/** Anlık çevirme (çalarken): hız ve perde birlikte; dosya değişmez. 0 Hz = kapalı. */
object Mode {
    private const val CONVERTED = "converted"

    private fun ratio(hz: Int) = tuning(hz.toDouble()).ratio.toFloat()

    fun parameters(hz: Int): PlaybackParameters =
        if (hz == 0) PlaybackParameters.DEFAULT else PlaybackParameters(ratio(hz), ratio(hz))

    /** Oynatıcının gerçekte uyguladığı hazır ayar; uygulanmıyorsa 0. */
    fun active(parameters: PlaybackParameters): Int =
        PRESETS.firstOrNull { abs(ratio(it) - parameters.speed) < 1e-6f } ?: 0

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(context: Context): Int = prefs(context).getInt("hz", 432).let { if (it == 0 || it in PRESETS) it else 432 }

    fun save(context: Context, hz: Int) = prefs(context).edit().putInt("hz", hz).apply()

    /** Zaten çevrilmiş dosya ikinci kez kaydırılmaz. */
    fun extras(converted: Boolean): Bundle = Bundle().apply { putBoolean(CONVERTED, converted) }

    fun isConverted(item: MediaItem?): Boolean = item?.mediaMetadata?.extras?.getBoolean(CONVERTED) == true

    fun wanted(context: Context, item: MediaItem?): PlaybackParameters =
        parameters(if (isConverted(item)) 0 else load(context))
}
