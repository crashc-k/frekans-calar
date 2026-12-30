package io.github.frekanscalar

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.frekanscalar.audio.SincProcessorChain

/** Arka planda çalma, bildirim, kilit ekranı ve kulaklık tuşları. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessorChain(SincProcessorChain())
                .build()
        }
        val player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.playbackParameters = Mode.wanted(this, null)
        player.addListener(object : Player.Listener {
            // Ses yolu modu uygulayamazsa (ör. passthrough) oynatıcı 1.0'a döner;
            // kullanıcının seçimi sonraki parçada yeniden uygulanır.
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val wanted = Mode.wanted(this@PlaybackService, mediaItem)
                if (player.playbackParameters != wanted) player.playbackParameters = wanted
            }
        })
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(Callback(this))
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private class Callback(private val context: Context) : MediaSession.Callback {
        // Servis dışa açık: yalnız MediaStore ve kullanıcının seçtiği çıktı klasörü kabul edilir.
        private fun allowed(uri: Uri) = uri.scheme == "content" &&
            (uri.authority == MediaStore.AUTHORITY ||
                context.contentResolver.persistedUriPermissions.any { it.uri.authority == uri.authority })

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(
            mediaItems.mapNotNull { item ->
                val uri = item.requestMetadata.mediaUri
                if (uri != null && allowed(uri)) {
                    item.buildUpon().setUri(uri).build()
                } else {
                    null
                }
            },
        )
    }
}
