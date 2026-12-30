package io.github.frekanscalar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import io.github.frekanscalar.audio.Evidence
import io.github.frekanscalar.audio.PRESETS
import kotlinx.coroutines.delay

/** Oynatıcının o anki durumu; her olayda yeniden okunur. */
private data class Now(
    val mediaId: String? = null,
    val title: String = "",
    val artist: String = "",
    val playing: Boolean = false,
    val showPlay: Boolean = true,
    val activeHz: Int = 0,
    val converted: Boolean = false,
    val durationMs: Long = 0,
    val error: String? = null,
)

private fun Player.snapshot() = Now(
    mediaId = currentMediaItem?.mediaId,
    title = mediaMetadata.title?.toString().orEmpty(),
    artist = mediaMetadata.artist?.toString().orEmpty(),
    playing = isPlaying,
    showPlay = !playWhenReady || playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED,
    activeHz = Mode.active(playbackParameters),
    converted = Mode.isConverted(currentMediaItem),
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

internal fun time(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

private val TABS = listOf("Çevir", "Müzik", "Çevrilenler")

@Composable
fun MainScreen(
    granted: Boolean,
    library: Result<List<Song>>?,
    converted: List<Song>,
    controller: Player?,
    connectError: String?,
    onRequestPermission: () -> Unit,
) {
    val now = rememberNow(controller)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                    Text(
                        "Frekans Çalar",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        TABS.forEachIndexed { index, title ->
                            Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title, maxLines = 1) })
                        }
                    }
                }
            }
        },
        bottomBar = { if (controller != null && now.mediaId != null) PlayerBar(now, controller) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            (connectError ?: now.error)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            if (tab == 0) {
                ConvertScreen()
            } else {
                LiveHeader(now, controller)
                if (tab == 1) {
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
                } else if (converted.isEmpty()) {
                    Message("Henüz çevrilen dosya yok. \"Çevir\" sekmesinden dosya seçin.")
                } else {
                    SongList(converted, now.mediaId, controller)
                }
            }
        }
    }
}

/** Anlık modun ne yaptığını açıkça yazar; hızlı frekans seçici. */
@Composable
private fun LiveHeader(now: Now, controller: Player?) {
    var evidence by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var chosen by remember { mutableIntStateOf(Mode.load(context)) }
    fun select(hz: Int) {
        chosen = hz
        Mode.save(context, hz)
        if (controller != null && !now.converted) controller.playbackParameters = Mode.parameters(hz)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            when {
                now.mediaId == null && chosen == 0 -> "Anlık çevirme kapalı: özgün akortla çalacak."
                now.mediaId == null -> "Bir şarkıya dokunun: $chosen Hz olarak çalacak (dosya değişmez)."
                now.converted -> "Bu dosya zaten çevrilmiş; anlık çevirme uygulanmıyor."
                now.activeHz != 0 -> "Şu an ${now.activeHz} Hz olarak çalıyor (dosya değişmez)."
                else -> "Şu an özgün akortla çalıyor."
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(0) + PRESETS).forEach { hz ->
                FilterChip(
                    selected = chosen == hz,
                    onClick = { select(hz) },
                    label = { Text(if (hz == 0) "Kapalı" else "$hz Hz") },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Kalıcı dosya için \"Çevir\" sekmesi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (chosen != 0) TextButton(onClick = { evidence = true }) { Text("Bilgi") }
        }
    }
    if (evidence) {
        AlertDialog(
            onDismissRequest = { evidence = false },
            confirmButton = { TextButton(onClick = { evidence = false }) { Text("Tamam") } },
            title = { Text("$chosen Hz") },
            text = { Text(Evidence.text(chosen.toDouble()) + "\n\nBu uygulama sağlık iddiasında bulunmaz.") },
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
            val current = song.id == currentId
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
            Text(
                when {
                    now.converted -> "Çevrilmiş dosya"
                    now.activeHz != 0 -> "${now.artist} · ${now.activeHz} Hz (anlık)"
                    else -> now.artist
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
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
