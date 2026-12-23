@file:OptIn(ExperimentalLayoutApi::class)

package id.aura.experience.system

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings as Sys
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import id.aura.experience.data.Battery
import id.aura.experience.data.batteryFlow
import id.aura.experience.ui.Blue
import id.aura.experience.ui.springClick
import kotlinx.coroutines.delay

private val Panel = Color.White.copy(alpha = 0.16f)

@Composable
fun ControlCenter(theme: Int, onClose: () -> Unit, onToggleDark: () -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf(Controls.read(context)) }
    val torch by Torch.on.collectAsState()
    val playing by SystemHub.media.collectAsState()
    val recording by SystemHub.recordingSince.collectAsState()
    val battery by remember { batteryFlow(context) }.collectAsState(Battery())
    var shown by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)

    LaunchedEffect(Unit) {
        shown = true
        Torch.init(context)
        while (true) {
            state = Controls.read(context)
            delay(700)
        }
    }

    fun system(action: String) {
        context.open(Intent(action))
        close()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .pointerInput(Unit) { detectTapGestures { close() } }
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, amount ->
                    change.consume()
                    if (amount < -18f) close()
                }
            },
    ) {
        AnimatedVisibility(
            visible = shown,
            enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = 380f)) { -it } + fadeIn(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Column(
                Modifier
                    .statusBarsPadding()
                    .padding(16.dp)
                    .widthIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(Modifier.fillMaxWidth()) {
                    Text(state.network, color = Color.White, modifier = Modifier.weight(1f))
                    Text(
                        (if (battery.charging) "⚡ " else "") + "${battery.level}%",
                        color = Color.White,
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    maxItemsInEachRow = 4,
                ) {
                    // Android 10+ tidak mengizinkan aplikasi mengubah radio, jadi panel sistem dibuka.
                    Tile(Icons.Filled.Wifi, "Wi-Fi", state.wifi) {
                        system(Sys.Panel.ACTION_WIFI)
                    }
                    Tile(Icons.Filled.Bluetooth, "Bluetooth", state.bluetooth) {
                        system(Sys.ACTION_BLUETOOTH_SETTINGS)
                    }
                    Tile(Icons.Filled.SignalCellularAlt, "Data Seluler", state.mobile, Color(0xFF34C759)) {
                        system(Sys.Panel.ACTION_INTERNET_CONNECTIVITY)
                    }
                    Tile(Icons.Filled.AirplanemodeActive, "Pesawat", state.airplane, Color(0xFFFF9F0A)) {
                        system(Sys.ACTION_AIRPLANE_MODE_SETTINGS)
                    }
                    Tile(Icons.Filled.FlashlightOn, "Senter", torch, Color(0xFFFF9F0A)) {
                        Torch.toggle(context)
                    }
                    Tile(Icons.Filled.ScreenLockRotation, "Kunci Rotasi", state.rotationLocked, Color.Red) {
                        if (!Controls.setRotationLocked(context, !state.rotationLocked)) close()
                    }
                    Tile(
                        Icons.Filled.DarkMode, "Gelap (Aura)", theme == 2, Color(0xFF5E5CE6),
                        onLong = { system(Sys.ACTION_DISPLAY_SETTINGS) },
                    ) { onToggleDark() }
                    Tile(Icons.Filled.BatterySaver, "Hemat Baterai", state.powerSave, Color(0xFFFFD60A)) {
                        system(Sys.ACTION_BATTERY_SAVER_SETTINGS)
                    }
                    val dnd = state.filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
                        state.filter == NotificationManager.INTERRUPTION_FILTER_ALARMS
                    Tile(Icons.Filled.DoNotDisturbOn, "Jangan Ganggu", dnd, Color(0xFF5E5CE6)) {
                        val next = if (dnd) {
                            NotificationManager.INTERRUPTION_FILTER_ALL
                        } else {
                            NotificationManager.INTERRUPTION_FILTER_ALARMS
                        }
                        if (!Controls.setFilter(context, next)) close()
                    }
                    val focus = state.filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    Tile(Icons.Filled.Bedtime, "Fokus", focus, Color(0xFF5E5CE6)) {
                        val next = if (focus) {
                            NotificationManager.INTERRUPTION_FILTER_ALL
                        } else {
                            NotificationManager.INTERRUPTION_FILTER_PRIORITY
                        }
                        if (!Controls.setFilter(context, next)) close()
                    }
                    Tile(Icons.Filled.FiberManualRecord, "Rekam Layar", recording > 0, Color.Red) {
                        if (recording > 0) {
                            context.stopService(Intent(context, ScreenRecordService::class.java))
                        } else {
                            context.open(Intent(context, RecordRequestActivity::class.java))
                            close()
                        }
                    }
                    Tile(Icons.Filled.Screenshot, "Screenshot", false) {
                        val service = OverlayService.instance
                        if (service == null) {
                            Toast.makeText(context, "Aktifkan layanan overlay Aura", Toast.LENGTH_SHORT).show()
                        } else {
                            close()
                            Handler(Looper.getMainLooper()).postDelayed({
                                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                            }, 500)
                        }
                    }
                    Tile(Icons.Filled.Lock, "Kunci Layar", false) {
                        val service = OverlayService.instance
                        if (service == null) {
                            Toast.makeText(context, "Aktifkan layanan overlay Aura", Toast.LENGTH_SHORT).show()
                        } else {
                            close()
                            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    LevelBar(Icons.Filled.LightMode, "Kecerahan", state.brightness) {
                        if (!Controls.setBrightness(context, it)) close()
                    }
                    LevelBar(Icons.Filled.VolumeUp, "Volume", state.volume) {
                        Controls.setVolume(context, it)
                    }
                }

                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Panel).padding(14.dp)) {
                    val current = playing
                    if (current != null) {
                        MediaCard(current)
                    } else {
                        Text("Tidak ada musik yang diputar", color = Color.White)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Timer, null, tint = Color.White)
                    listOf(1, 5, 10, 30).forEach { minutes ->
                        TextButton(onClick = {
                            if (OverlayService.instance == null) {
                                Toast.makeText(context, "Aktifkan layanan overlay Aura", Toast.LENGTH_SHORT).show()
                            } else {
                                SystemHub.startTimer(minutes)
                                close()
                            }
                        }) { Text("$minutes mnt") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    color: Color = Blue,
    onLong: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Column(Modifier.width(78.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(62.dp)
                .springClick(onLong, onClick)
                .clip(CircleShape)
                .background(if (active) color else Panel),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = Color.White)
        }
        Text(label, fontSize = 11.sp, color = Color.White, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** Slider vertikal tebal ala Control Center. */
@Composable
private fun LevelBar(icon: ImageVector, label: String, value: Float, onChange: (Float) -> Unit) {
    var height by remember { mutableIntStateOf(1) }
    var local by remember { mutableFloatStateOf(value) }
    var dragging by remember { mutableStateOf(false) }
    val change by rememberUpdatedState(onChange)
    LaunchedEffect(value) { if (!dragging) local = value }

    Box(
        Modifier
            .size(76.dp, 160.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(Panel)
            .onSizeChanged { height = it.height.coerceAtLeast(1) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onVerticalDrag = { event, amount ->
                        event.consume()
                        local = (local - amount / height).coerceIn(0f, 1f)
                        change(local)
                    },
                )
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(local).background(Color.White))
        Icon(icon, label, tint = Color.Gray, modifier = Modifier.padding(bottom = 14.dp))
    }
}
