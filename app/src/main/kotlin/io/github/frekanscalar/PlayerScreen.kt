package io.github.frekanscalar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import kotlinx.coroutines.delay

// Kaynak: masaüstü Frekans Dönüştürücü, kanit.py.
private const val EVIDENCE =
    "Kanıt (432 Hz): zayıf. Küçük çalışmalarda nabız, solunum ve tansiyonda hafif düşüş. " +
        "Bir şarkıyı bu frekansa kaydırmak, saf ton dinletmekle aynı şey değildir.\n\n" +
        "Bu uygulama sağlık iddiasında bulunmaz."

/** Oynatıcının o anki durumu; her olayda yeniden okunur. */
private data class Now(
    val mediaId: String? = null,
    val title: String = "",
    val artist: String = "",
    val playing: Boolean = false,
    val showPlay: Boolean = true,
    val on432: Boolean = false,
    val durationMs: Long = 0,
    val error: String? = null,
)

private fun Player.snapshot() = Now(
    mediaId = currentMediaItem?.mediaId,
    title = mediaMetadata.title?.toString().orEmpty(),
    artist = mediaMetadata.artist?.toString().orEmpty(),
    playing = isPlaying,
    showPlay = !playWhenReady || playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED,
    on432 = Mode.isOn(playbackParameters),
    durationMs = duration.takeIf { it != C.TIME_UNSET } ?: 0,
    error = playerError?.let { "Çalınamadı: ${it.errorCodeName}" },
)

@Composable
private fun rememberNow(player: Player?): Now {
    var now by remember { mutableStateOf(Now()) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                now = player.snapshot()
            }

            override fun onPlayerError(error: PlaybackException) {
                now = now.copy(error = "Çalınamadı: ${error.errorCodeName}")
            }
        }
        now = player?.snapshot() ?: Now()
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    return now
}

private fun time(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
fun PlayerScreen(
    granted: Boolean,
    library: Result<List<Song>>?,
    controller: Player?,
    connectError: String?,
    onRequestPermission: () -> Unit,
) {
    val now = rememberNow(controller)
    Scaffold(
        topBar = { Header(now, controller) },
        bottomBar = { if (controller != null && now.mediaId != null) PlayerBar(now, controller) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            (connectError ?: now.error)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            val songs = library?.getOrNull()
            when {
                !granted -> Message("Cihazdaki müzikleri listelemek için ses dosyası izni gerekiyor.") {
                    Button(onClick = onRequestPermission) { Text("İzin ver") }
                }
                library == null -> Message("Yükleniyor…")
                songs == null -> Message("Müzikler okunamadı: ${library.exceptionOrNull()?.message}")
                songs.isEmpty() -> Message("Cihazda müzik dosyası bulunamadı.")
                else -> SongList(songs, now.mediaId, controller)
            }
        }
    }
}

@Composable
private fun Header(now: Now, controller: Player?) {
    var showEvidence by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun select(on: Boolean) {
        Mode.save(context, on)
        controller?.playbackParameters = Mode.parameters(on)
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("Frekans Çalar", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = controller != null && !now.on432,
                    enabled = controller != null,
                    onClick = { select(false) },
                    label = { Text("Kapalı") },
                )
                FilterChip(
                    selected = now.on432,
                    enabled = controller != null,
                    onClick = { select(true) },
                    label = { Text("432 Hz · En temiz") },
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { showEvidence = true }) { Text("Bilgi") }
            }
            Text(
                if (now.on432) "440 → 432 Hz. Perde ve hız birlikte iner; süre yaklaşık %1,9 uzar."
                else "Özgün akort; ses değiştirilmiyor.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (showEvidence) {
        AlertDialog(
            onDismissRequest = { showEvidence = false },
            confirmButton = { TextButton(onClick = { showEvidence = false }) { Text("Tamam") } },
            title = { Text("432 Hz") },
            text = { Text(EVIDENCE) },
        )
    }
}

@Composable
private fun Message(text: String, action: @Composable () -> Unit = {}) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(text, textAlign = TextAlign.Center)
            action()
        }
    }
}

@Composable
private fun SongList(songs: List<Song>, currentId: String?, controller: Player?) {
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
            val current = song.id.toString() == currentId
            ListItem(
                headlineContent = { Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingContent = { Text(time(song.durationMs)) },
                colors = if (current) {
                    ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                } else {
                    ListItemDefaults.colors()
                },
                modifier = Modifier.clickable(enabled = controller != null) {
                    controller?.run {
                        setMediaItems(songs.map(Song::toMediaItem), index, 0L)
                        prepare()
                        play()
                    }
                },
            )
        }
    }
}

@Composable
private fun PlayerBar(now: Now, controller: Player) {
    var position by remember { mutableStateOf(0L) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(controller, now) {
        while (true) {
            position = controller.currentPosition
            if (!now.playing) break
            delay(500)
        }
    }
    val duration = now.durationMs.coerceAtLeast(1)
    val shown = dragging?.toLong() ?: position
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(now.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            Text(now.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            Slider(
                value = shown.coerceIn(0, duration).toFloat(),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let {
                        controller.seekTo(it.toLong())
                        position = it.toLong()
                    }
                    dragging = null
                },
                valueRange = 0f..duration.toFloat(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(time(shown), style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { controller.seekToPrevious() }) {
                    Icon(painterResource(R.drawable.ic_previous), "Önceki")
                }
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = {
                        if (now.showPlay) {
                            if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
                            if (controller.playbackState == Player.STATE_ENDED) controller.seekToDefaultPosition()
                            controller.play()
                        } else {
                            controller.pause()
                        }
                    },
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(
                        painterResource(if (now.showPlay) R.drawable.ic_play else R.drawable.ic_pause),
                        if (now.showPlay) "Çal" else "Duraklat",
                    )
                }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { controller.seekToNext() }) {
                    Icon(painterResource(R.drawable.ic_next), "Sonraki")
                }
                Spacer(Modifier.weight(1f))
                Text(time(now.durationMs), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
