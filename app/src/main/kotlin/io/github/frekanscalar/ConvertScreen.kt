package io.github.frekanscalar

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.frekanscalar.audio.Evidence
import io.github.frekanscalar.audio.PRESETS
import io.github.frekanscalar.audio.Tuning
import io.github.frekanscalar.audio.formatHz
import io.github.frekanscalar.audio.tuning
import io.github.frekanscalar.convert.AndroidCodecs
import io.github.frekanscalar.convert.ConvertService
import io.github.frekanscalar.convert.ConvertState
import io.github.frekanscalar.convert.Item
import io.github.frekanscalar.convert.Job
import io.github.frekanscalar.convert.Method
import io.github.frekanscalar.convert.OutputFormat
import io.github.frekanscalar.convert.Status
import io.github.frekanscalar.convert.displayName
import io.github.frekanscalar.convert.readMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun number(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()

private fun prefs(context: Context) = context.getSharedPreferences("convert", Context.MODE_PRIVATE)

/** Seçili çıktı klasörü; izin kalktıysa varsayılana döner. */
private fun savedFolder(context: Context): Uri? {
    val uri = prefs(context).getString("folder", null)?.let(Uri::parse) ?: return null
    return uri.takeIf { context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvertScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var folder by remember { mutableStateOf(savedFolder(context)) }
    var advanced by remember { mutableStateOf(ConvertState.format == OutputFormat.WAV) }
    val supports320 = remember { AndroidCodecs.aacSupported(320) }

    val target = if (ConvertState.preset != 0) ConvertState.preset.toDouble() else number(ConvertState.customHz)
    val source = number(ConvertState.sourceA4)
    val tune: Result<Tuning> = runCatching {
        requireNotNull(target) { "Hedef frekansı yazın (Hz)." }
        requireNotNull(source) { "Kaynak A4 değerini yazın (Hz)." }
        tuning(target, source)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.filter { uri -> ConvertState.items.none { it.uri == uri } }
                    .map { Item(it, displayName(context, it), readMetadata(context, it).second) }
            }
            ConvertState.items.removeAll { it.status == Status.DONE }
            ConvertState.items.addAll(added)
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            prefs(context).edit().putString("folder", uri.toString()).apply()
            folder = uri
        }
    }

    fun start() {
        val value = tune.getOrNull() ?: return
        val waiting = ConvertState.items.map { it.copy(status = Status.WAITING, message = "") }
        ConvertState.items.clear()
        ConvertState.items.addAll(waiting)
        ConvertService.start(
            context,
            Job(waiting, value.targetHz, value.sourceA4, ConvertState.method, ConvertState.format, folder),
        )
    }
    val writeAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) start() }

    var licenses by remember { mutableStateOf(false) }
    if (licenses) Licenses { licenses = false }

    Column(Modifier.fillMaxSize()) {
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text("Dosyayı seçilen frekansa çevirip yeni dosya olarak kaydeder. Özgün dosya değişmez.")
            Button(
                onClick = { picker.launch(arrayOf("audio/*", "video/*")) },
                enabled = !ConvertState.running,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("Dosya seç (ses ya da video, çoklu)") }
        }
        items(ConvertState.items, key = { it.uri.toString() }) { item ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(item.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (!ConvertState.running) {
                            TextButton(onClick = { ConvertState.items.remove(item) }) { Text("Çıkar") }
                        }
                    }
                    if (item.durationMs > 0) {
                        val ratio = tune.getOrNull()?.ratio
                        val after = when {
                            ratio == null -> ""
                            ConvertState.method == Method.KEEP -> " → ${time(item.durationMs)}"
                            else -> " → ${time((item.durationMs / ratio).toLong())}"
                        }
                        Text("Süre ${time(item.durationMs)}$after", style = MaterialTheme.typography.bodySmall)
                    }
                    val status = when (item.status) {
                        Status.WAITING -> ""
                        Status.RUNNING -> "Çevriliyor…"
                        Status.DONE -> "Kaydedildi: ${item.message}"
                        Status.FAILED -> "Hata: ${item.message}"
                        Status.CANCELLED -> item.message
                    }
                    if (status.isNotEmpty()) {
                        Text(
                            status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (item.status == Status.FAILED) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        item {
            Section("Hedef frekans (Hz)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (PRESETS + 0).forEach { hz ->
                    FilterChip(
                        selected = ConvertState.preset == hz,
                        onClick = { ConvertState.preset = hz },
                        label = { Text(if (hz == 0) "Özel" else "$hz") },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ConvertState.preset == 0) {
                    NumberField("Özel Hz", ConvertState.customHz, Modifier.weight(1f)) { ConvertState.customHz = it }
                }
                NumberField("Kaynak A4", ConvertState.sourceA4, Modifier.weight(1f)) { ConvertState.sourceA4 = it }
            }
            Text(
                tune.fold(
                    {
                        "Nota: ${it.note} · karşılık gelen A4 = ${formatHz(it.a4)} Hz · %+.1f sent".format(it.cents)
                    },
                    { it.message.orEmpty() },
                ),
                color = if (tune.isSuccess) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        item {
            Section("Yöntem")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Method.entries.forEach {
                    FilterChip(ConvertState.method == it, { ConvertState.method = it }, { Text(it.label) })
                }
            }
            Text(
                if (ConvertState.method == Method.CLEAN) "En az bozulma; süre perdeyle birlikte değişir."
                else "Süre aynı kalır; perde kaydırma en temiz moda göre daha fazla bozulma ekler.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item {
            Section("Biçim")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutputFormat.entries.filter { it != OutputFormat.WAV || advanced }.forEach {
                    FilterChip(
                        selected = ConvertState.format == it,
                        enabled = it != OutputFormat.AAC320 || supports320,
                        onClick = { ConvertState.format = it },
                        label = { Text(it.label) },
                    )
                }
            }
            if (!advanced) TextButton(onClick = { advanced = true }) { Text("Gelişmiş") }
            Section("Çıktı klasörü")
            Text(folder?.let { it.lastPathSegment?.substringAfter(':') } ?: "Music/Frekans")
            Row {
                TextButton(onClick = { folderPicker.launch(null) }, enabled = !ConvertState.running) { Text("Değiştir") }
                if (folder != null) {
                    TextButton(
                        onClick = {
                            prefs(context).edit().remove("folder").apply()
                            folder = null
                        },
                        enabled = !ConvertState.running,
                    ) { Text("Varsayılan") }
                }
            }
        }
        item {
            tune.getOrNull()?.let {
                Card(Modifier.fillMaxWidth()) { Text(Evidence.text(it.targetHz), Modifier.padding(12.dp)) }
            }
        }
        item {
            TextButton(onClick = { licenses = true }) { Text("Açık kaynak lisansları") }
        }
    }

    // Ana eylem her zaman görünür (listeyle birlikte kaymaz).
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (ConvertState.running) {
                LinearProgressIndicator(progress = { ConvertState.progress }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = ConvertService::cancel, modifier = Modifier.fillMaxWidth()) { Text("İptal") }
            } else {
                Button(
                    onClick = {
                        val needsWrite = Build.VERSION.SDK_INT < 29 && folder == null &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                            PackageManager.PERMISSION_GRANTED
                        if (needsWrite) writeAccess.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else start()
                    },
                    enabled = ConvertState.items.isNotEmpty() && tune.isSuccess,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Çevir ve kaydet") }
            }
    }
    }
}

@Composable
private fun Licenses(close: () -> Unit) {
    val context = LocalContext.current
    val text = remember {
        "MP3: LAME 3.100 (LGPL), ayrı libmp3lame.so olarak dinamik bağlanır. " +
            "Kaynağı: github.com/crashc-k/frekans-calar, lame.sourceforge.io\n\n" +
            "Süre aynı: Signalsmith Stretch ve Linear (MIT).\n\n" +
            context.assets.list("licenses").orEmpty().joinToString("\n\n") { name ->
                "--- $name ---\n" + context.assets.open("licenses/$name").bufferedReader().use { it.readText() }
            }
    }
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(onClick = close) { Text("Kapat") } },
        title = { Text("Lisanslar") },
        text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
    )
}

@Composable
private fun Section(title: String) {
    Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}
