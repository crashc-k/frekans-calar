package io.github.frekanscalar

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import io.github.frekanscalar.audio.formatHz
import io.github.frekanscalar.convert.ConvertState
import io.github.frekanscalar.convert.Records
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val AUDIO_PERMISSION =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)
    private var connectError by mutableStateOf<String?>(null)
    private var resumeCount by mutableIntStateOf(0)

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            if (future.isCancelled) return@addListener
            runCatching { future.get() }
                .onSuccess { controller = it; connectError = null }
                .onFailure { connectError = "Oynatıcıya bağlanılamadı: ${it.message}" }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        controller = null
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        resumeCount++ // izin ya da dosyalar ayarlardan değişmiş olabilir
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            var permissionResult by remember { mutableIntStateOf(0) }
            var asked by rememberSaveable { mutableStateOf(false) }
            val granted = remember(resumeCount, permissionResult) {
                ContextCompat.checkSelfPermission(context, AUDIO_PERMISSION) == PackageManager.PERMISSION_GRANTED
            }
            val launcher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) { permissionResult++ }
            val permissions = remember {
                buildList {
                    add(AUDIO_PERMISSION)
                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                }.toTypedArray()
            }
            LaunchedEffect(Unit) {
                if (!asked) {
                    asked = true
                    launcher.launch(permissions)
                }
            }
            var library by remember { mutableStateOf<Result<List<Song>>?>(null) }
            LaunchedEffect(granted, resumeCount) {
                if (granted) library = withContext(Dispatchers.IO) { runCatching { loadSongs(applicationContext) } }
            }

            var converted by remember { mutableStateOf(emptyList<Song>()) }
            LaunchedEffect(ConvertState.version, resumeCount) {
                converted = withContext(Dispatchers.IO) {
                    Records.existing(applicationContext).map {
                        Song(
                            "c:${it.uri}", it.uri, it.name, "${formatHz(it.hz)} Hz'e çevrildi",
                            it.durationMs, converted = true,
                        )
                    }
                }
                if (granted) library = withContext(Dispatchers.IO) { runCatching { loadSongs(applicationContext) } }
            }

            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                MainScreen(
                    granted = granted,
                    library = library,
                    converted = converted,
                    controller = controller,
                    connectError = connectError,
                    onRequestPermission = {
                        if (shouldShowRequestPermissionRationale(AUDIO_PERMISSION)) {
                            launcher.launch(permissions)
                        } else {
                            // Kalıcı ret: sistem penceresi açılmaz, ayarlara gidilir.
                            startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null),
                                ),
                            )
                        }
                    },
                )
            }
        }
    }
}
