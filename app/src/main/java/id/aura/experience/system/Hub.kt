package id.aura.experience.system

import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.session.MediaController
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings as Sys
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

data class Notice(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    val icon: Bitmap?,
    val open: PendingIntent?,
    val actions: List<Pair<String, PendingIntent>>,
    val isCall: Boolean,
    val secret: Boolean,
    val time: Long,
)

data class NowPlaying(
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val playing: Boolean,
    val controller: MediaController,
)

/** Jembatan data antara layanan notifikasi, overlay, lock screen, dan Control Center. */
object SystemHub {
    val notices = MutableStateFlow<List<Notice>>(emptyList())
    val posted = MutableSharedFlow<Notice>(extraBufferCapacity = 8)
    val media = MutableStateFlow<NowPlaying?>(null)
    val recordingSince = MutableStateFlow(0L)
    val timerEnd = MutableStateFlow(0L)
    var timerLength = 0L

    fun startTimer(minutes: Int) {
        timerLength = minutes * 60_000L
        timerEnd.value = System.currentTimeMillis() + timerLength
    }
}

fun Context.open(intent: Intent): Boolean =
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

fun PendingIntent.fire(context: Context) {
    runCatching {
        if (Build.VERSION.SDK_INT >= 34) {
            val options = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                )
            send(context, 0, null, null, null, null, options.toBundle())
        } else {
            send()
        }
    }
}

object Torch {
    val on = MutableStateFlow(false)
    private var manager: CameraManager? = null
    private var cameraId: String? = null

    fun init(context: Context) {
        if (manager != null) return
        runCatching {
            val cameras = context.applicationContext.getSystemService(CameraManager::class.java)
            val id = cameras.cameraIdList.firstOrNull {
                cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cameras.registerTorchCallback(
                object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (cameraId == id) on.value = enabled
                    }
                },
                Handler(Looper.getMainLooper()),
            )
            manager = cameras
            cameraId = id
        }
    }

    fun toggle(context: Context) {
        init(context)
        val id = cameraId ?: return
        runCatching { manager?.setTorchMode(id, !on.value) }
    }
}

data class ControlState(
    val wifi: Boolean = false,
    val bluetooth: Boolean = false,
    val mobile: Boolean = false,
    val airplane: Boolean = false,
    val rotationLocked: Boolean = false,
    val powerSave: Boolean = false,
    val filter: Int = NotificationManager.INTERRUPTION_FILTER_ALL,
    val brightness: Float = 0.5f,
    val volume: Float = 0.5f,
    val network: String = "",
)

object Controls {
    fun read(context: Context): ControlState {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val audio = app.getSystemService(AudioManager::class.java)
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        val network = when {
            capabilities == null -> "Offline"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Seluler"
            else -> "Terhubung"
        }
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return ControlState(
            wifi = runCatching { app.getSystemService(WifiManager::class.java).isWifiEnabled }.getOrDefault(false),
            bluetooth = runCatching {
                app.getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true
            }.getOrDefault(false),
            mobile = runCatching { app.getSystemService(TelephonyManager::class.java).isDataEnabled }
                .getOrDefault(false),
            airplane = Sys.Global.getInt(resolver, Sys.Global.AIRPLANE_MODE_ON, 0) == 1,
            rotationLocked = Sys.System.getInt(resolver, Sys.System.ACCELEROMETER_ROTATION, 1) == 0,
            powerSave = app.getSystemService(PowerManager::class.java).isPowerSaveMode,
            filter = app.getSystemService(NotificationManager::class.java).currentInterruptionFilter,
            brightness = Sys.System.getInt(resolver, Sys.System.SCREEN_BRIGHTNESS, 128) / 255f,
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max,
            network = network,
        )
    }

    private fun writeSettingsScreen(context: Context) {
        context.open(
            Intent(Sys.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:${context.packageName}")),
        )
    }

    /** Mengembalikan false jika izin belum ada (layar izin dibuka). */
    fun setBrightness(context: Context, value: Float): Boolean {
        if (!Sys.System.canWrite(context)) {
            writeSettingsScreen(context)
            return false
        }
        val resolver = context.contentResolver
        Sys.System.putInt(resolver, Sys.System.SCREEN_BRIGHTNESS_MODE, Sys.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Sys.System.putInt(resolver, Sys.System.SCREEN_BRIGHTNESS, (value * 255).toInt().coerceIn(1, 255))
        return true
    }

    fun setRotationLocked(context: Context, locked: Boolean): Boolean {
        if (!Sys.System.canWrite(context)) {
            writeSettingsScreen(context)
            return false
        }
        Sys.System.putInt(context.contentResolver, Sys.System.ACCELEROMETER_ROTATION, if (locked) 0 else 1)
        return true
    }

    fun setVolume(context: Context, value: Float, stream: Int = AudioManager.STREAM_MUSIC) {
        val audio = context.getSystemService(AudioManager::class.java)
        runCatching {
            audio.setStreamVolume(stream, (value * audio.getStreamMaxVolume(stream) + 0.5f).toInt(), 0)
        }
    }

    fun setFilter(context: Context, filter: Int): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.isNotificationPolicyAccessGranted) {
            context.open(Intent(Sys.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return false
        }
        manager.setInterruptionFilter(filter)
        return true
    }
}
