package id.aura.experience

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import id.aura.experience.gallery.GalleryApp
import id.aura.experience.gallery.GalleryViewModel
import id.aura.experience.settings.SettingsActivity
import id.aura.experience.ui.AuraTheme

fun mediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun isGranted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

fun hasMediaAccess(context: Context): Boolean = mediaPermissions().any { isGranted(context, it) }

fun hasFullMediaAccess(context: Context): Boolean =
    mediaPermissions().filter { !it.endsWith("USER_SELECTED") }.all { isGranted(context, it) }

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val gallery: GalleryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val config by gallery.config.collectAsStateWithLifecycle()
            var granted by remember { mutableStateOf(hasMediaAccess(this@MainActivity)) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                granted = hasMediaAccess(this@MainActivity)
                if (granted) gallery.start()
            }
            LifecycleResumeEffect(Unit) {
                granted = hasMediaAccess(this@MainActivity)
                if (granted) gallery.start()
                onPauseOrDispose { }
            }
            AuraTheme(config.theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (granted) {
                        GalleryApp(
                            vm = gallery,
                            onManageAccess = { ask.launch(mediaPermissions()) },
                            onSettings = { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) },
                        )
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text("Aura Foto", fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Izinkan akses foto dan video untuk menampilkan galerimu. " +
                                    "Data tidak pernah dikirim keluar dari HP.",
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                            Button(onClick = { ask.launch(mediaPermissions()) }) { Text("Izinkan akses") }
                            TextButton(onClick = {
                                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
                            }) { Text("Buka penyiapan Aura") }
                        }
                    }
                }
            }
        }
    }
}
