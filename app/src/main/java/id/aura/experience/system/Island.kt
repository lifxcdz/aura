@file:OptIn(ExperimentalFoundationApi::class)

package id.aura.experience.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import id.aura.experience.data.Config
import id.aura.experience.data.batteryFlow
import id.aura.experience.gallery.formatDuration
import id.aura.experience.ui.rememberNow
import id.aura.experience.ui.tick
import kotlinx.coroutines.delay

/** Informasi singkat yang muncul lalu hilang sendiri. */
private sealed interface Flash {
    data class Message(val notice: Notice) : Flash
    data class Charging(val level: Int) : Flash
    data class Device(val name: String) : Flash
    data class Volume(val fraction: Float) : Flash
}

private val headphoneTypes = listOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
)

private val Green = Color(0xFF34C759)

@Composable
fun Island(config: Config) {
    val context = LocalContext.current
    val view = LocalView.current
    var flash by remember { mutableStateOf<Flash?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val media by SystemHub.media.collectAsState()
    val recording by SystemHub.recordingSince.collectAsState()
    val timerEnd by SystemHub.timerEnd.collectAsState()
    val notices by SystemHub.notices.collectAsState()
    val now = rememberNow()

    LaunchedEffect(Unit) { SystemHub.posted.collect { flash = Flash.Message(it) } }
    LaunchedEffect(Unit) {
        var wasCharging: Boolean? = null
        batteryFlow(context).collect {
            if (wasCharging == false && it.charging) flash = Flash.Charging(it.level)
            wasCharging = it.charging
        }
    }
    DisposableEffect(Unit) {
        val audio = context.getSystemService(AudioManager::class.java)
        val since = SystemClock.elapsedRealtime()
        val devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                // Panggilan pertama hanya berisi perangkat yang sudah ada.
                if (SystemClock.elapsedRealtime() - since < 1500) return
                val device = addedDevices?.firstOrNull { it.isSink && it.type in headphoneTypes }
                if (device != null) flash = Flash.Device(device.productName.toString())
            }
        }
        audio.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))

        var last = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val volume = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val value = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (value != last) {
                    last = value
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    flash = Flash.Volume(value.toFloat() / max)
                }
            }
        }
        ContextCompat.registerReceiver(
            context, volume, IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            audio.unregisterAudioDeviceCallback(devices)
            context.unregisterReceiver(volume)
        }
    }
    LaunchedEffect(flash) {
        val current = flash
        if (current != null) {
            delay(if (current is Flash.Message) 4500L else 2500L)
            flash = null
        }
    }
    LaunchedEffect(expanded) {
        if (expanded) {
            delay(8000)
            expanded = false
        }
    }

    val call = notices.firstOrNull { it.isCall }
    val playing = media
    val remaining = if (timerEnd > now) timerEnd - now else 0L
    val current = flash
    val large = call != null || current is Flash.Message || expanded

    Box(
        Modifier
            .padding(horizontal = 6.dp)
            .clip(RoundedCornerShape(if (large) 30.dp else 20.dp))
            .background(Color.Black)
            .combinedClickable(
                onClick = {
                    when {
                        call != null -> call.open?.fire(context)
                        current is Flash.Message -> current.notice.open?.fire(context)
                        !expanded && playing != null -> playing.controller.sessionActivity?.fire(context)
                        else -> expanded = !expanded
                    }
                    Unit
                },
                onLongClick = {
                    view.tick(true)
                    flash = null
                    expanded = !expanded
                },
            )
            .animateContentSize(spring(dampingRatio = 0.68f, stiffness = 380f)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            call != null -> Column(Modifier.width(320.dp).padding(16.dp)) {
                Text(call.app, color = Color.Gray, fontSize = 12.sp)
                Text(call.title, color = Color.White, fontSize = 18.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    call.actions.take(3).forEach { (label, action) ->
                        TextButton(onClick = { action.fire(context) }) { Text(label) }
                    }
                }
            }

            current is Flash.Message -> NoticeRow(current.notice, Modifier.width(330.dp).padding(12.dp))

            current is Flash.Charging -> Strip {
                Text("Mengisi daya", color = Color.White, modifier = Modifier.weight(1f))
                Icon(Icons.Filled.BatteryChargingFull, null, tint = Green)
                Text("${current.level}%", color = Green)
            }

            current is Flash.Device -> Strip {
                Icon(Icons.Filled.Headphones, null, tint = Color.White)
                Text(
                    current.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Text("Terhubung", color = Green, fontSize = 12.sp)
            }

            current is Flash.Volume -> Strip {
                Icon(Icons.Filled.VolumeUp, null, tint = Color.White)
                Spacer(Modifier.width(10.dp))
                LinearProgressIndicator(
                    progress = { current.fraction },
                    color = Color.White,
                    modifier = Modifier.weight(1f),
                )
            }

            expanded -> Column(Modifier.width(330.dp).padding(16.dp)) {
                if (playing != null) MediaCard(playing)
                if (remaining > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Timer ${formatDuration(remaining)}", color = Color.White, modifier = Modifier.weight(1f))
                        TextButton(onClick = { SystemHub.timerEnd.value = 0 }) { Text("Batalkan") }
                    }
                }
                if (recording > 0) {
                    TextButton(onClick = { context.stopService(Intent(context, ScreenRecordService::class.java)) }) {
                        Text("Hentikan rekaman", color = Color.Red)
                    }
                }
                notices.take(2).forEach { NoticeRow(it, Modifier.fillMaxWidth().padding(vertical = 4.dp)) }
                if (playing == null && remaining == 0L && recording == 0L && notices.isEmpty()) {
                    Text("Tidak ada aktivitas", color = Color.Gray)
                }
            }

            recording > 0 -> Strip {
                Icon(Icons.Filled.FiberManualRecord, "Merekam", tint = Color.Red, modifier = Modifier.size(16.dp))
                Spacer(Modifier.weight(1f))
                Text(formatDuration(now - recording), color = Color.Red)
            }

            remaining > 0 -> Strip {
                CircularProgressIndicator(
                    progress = { remaining.toFloat() / SystemHub.timerLength.coerceAtLeast(1) },
                    color = Color(0xFFFF9F0A),
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.weight(1f))
                Text(formatDuration(remaining), color = Color(0xFFFF9F0A))
            }

            playing != null && playing.playing -> Strip {
                Art(playing, 22.dp)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Filled.GraphicEq, "Memutar musik", tint = Green, modifier = Modifier.size(20.dp))
            }

            else -> Spacer(Modifier.size(config.islandWidth.dp, 32.dp))
        }
    }
}

@Composable
private fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.width(230.dp).height(34.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun NoticeRow(notice: Notice, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val icon = notice.icon
        if (icon != null) {
            Image(icon.asImageBitmap(), null, Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)))
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(notice.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (notice.text.isNotEmpty()) {
                Text(notice.text, color = Color.Gray, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Art(playing: NowPlaying, size: Dp) {
    val art = playing.art
    if (art != null) {
        Image(art.asImageBitmap(), null, Modifier.size(size).clip(RoundedCornerShape(6.dp)))
    } else {
        Icon(Icons.Filled.MusicNote, null, tint = Color.White, modifier = Modifier.size(size))
    }
}

@Composable
fun MediaCard(playing: NowPlaying) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Art(playing, 48.dp)
            Column(Modifier.padding(start = 10.dp)) {
                Text(playing.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(playing.artist, color = Color.Gray, fontSize = 13.sp, maxLines = 1)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            val controls = playing.controller.transportControls
            IconButton(onClick = { controls.skipToPrevious() }) {
                Icon(Icons.Filled.SkipPrevious, "Sebelumnya", tint = Color.White)
            }
            IconButton(onClick = { if (playing.playing) controls.pause() else controls.play() }) {
                Icon(
                    if (playing.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    "Putar atau jeda",
                    tint = Color.White,
                )
            }
            IconButton(onClick = { controls.skipToNext() }) {
                Icon(Icons.Filled.SkipNext, "Berikutnya", tint = Color.White)
            }
        }
    }
}
