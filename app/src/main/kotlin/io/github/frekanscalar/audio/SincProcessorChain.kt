package io.github.frekanscalar.audio

import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.util.UnstableApi

/**
 * Media3'ün Sonic zincirinin yerine geçer. Yalnız hız == perde desteklenir;
 * başka bir istek 1.0'a döner (oynatıcı gerçek durumu gösterir).
 */
@UnstableApi
class SincProcessorChain(private val processor: SincAudioProcessor = SincAudioProcessor()) : AudioProcessorChain {
    override fun getAudioProcessors(): Array<AudioProcessor> = arrayOf(processor)

    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        val supported = playbackParameters.speed == playbackParameters.pitch && playbackParameters.speed in 0.5f..2f
        processor.ratio = if (supported) Ratio.of(playbackParameters.speed.toDouble()) else Ratio.ONE
        return if (supported) playbackParameters else PlaybackParameters.DEFAULT
    }

    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean = false

    override fun getMediaDuration(playoutDuration: Long): Long = (playoutDuration * processor.ratio.value).toLong()

    override fun getSkippedOutputFrameCount(): Long = 0L
}
