package io.github.frekanscalar

import android.content.Context
import androidx.media3.common.PlaybackParameters
import io.github.frekanscalar.audio.tuning

/** 432 modu: hız ve perde birlikte 432/440. */
object Mode {
    private val ratio432 = tuning(432.0).ratio.toFloat()

    fun parameters(on: Boolean): PlaybackParameters =
        if (on) PlaybackParameters(ratio432, ratio432) else PlaybackParameters.DEFAULT

    fun isOn(parameters: PlaybackParameters): Boolean = parameters.speed < 1f

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(context: Context): Boolean = prefs(context).getBoolean("mode432", true)

    fun save(context: Context, on: Boolean) = prefs(context).edit().putBoolean("mode432", on).apply()
}
