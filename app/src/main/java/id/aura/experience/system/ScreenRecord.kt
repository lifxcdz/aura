package id.aura.experience.system

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

private const val ACTION_STOP = "id.aura.experience.STOP_RECORDING"

/** Meminta persetujuan rekam layar dari sistem, lalu memulai layanan perekam. */
class RecordRequestActivity : ComponentActivity() {
    private val request = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val intent = Intent(this, ScreenRecordService::class.java)
                .putExtra("code", result.resultCode)
                .putExtra("data", data)
            ContextCompat.startForegroundService(this, intent)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            request.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        }
    }
}

/** Merekam video layar (tanpa audio) ke folder Movies/Aura. */
class ScreenRecordService : Service() {
    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var display: VirtualDisplay? = null
    private var output: Uri? = null
    private var file: ParcelFileDescriptor? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (recorder != null) return START_NOT_STICKY
        val data = IntentCompat.getParcelableExtra(intent, "data", Intent::class.java)
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(this, 1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        try {
            start(intent.getIntExtra("code", Activity.RESULT_CANCELED), data)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal merekam: ${e.message}", Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("record", "Perekaman layar", NotificationManager.IMPORTANCE_LOW),
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, ScreenRecordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, "record")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Merekam layar")
            .addAction(0, "Berhenti", stop)
            .setOngoing(true)
            .build()
    }

    private fun start(code: Int, data: Intent) {
        val session = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
            ?: error("Izin ditolak")
        projection = session
        session.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            },
            Handler(Looper.getMainLooper()),
        )

        val metrics = resources.displayMetrics
        val scale = minOf(1f, 720f / minOf(metrics.widthPixels, metrics.heightPixels))
        val width = (metrics.widthPixels * scale).toInt() / 16 * 16
        val height = (metrics.heightPixels * scale).toInt() / 16 * 16

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "Aura_${System.currentTimeMillis()}.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Aura")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Tidak bisa membuat file")
        output = uri
        val descriptor = contentResolver.openFileDescriptor(uri, "w") ?: error("Tidak bisa membuka file")
        file = descriptor

        @Suppress("DEPRECATION")
        val media = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        media.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        media.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        media.setVideoSize(width, height)
        media.setVideoFrameRate(30)
        media.setVideoEncodingBitRate(6_000_000)
        media.setOutputFile(descriptor.fileDescriptor)
        media.prepare()
        display = session.createVirtualDisplay(
            "aura-record", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, media.surface, null, null,
        )
        media.start()
        recorder = media
        SystemHub.recordingSince.value = System.currentTimeMillis()
    }

    override fun onDestroy() {
        val saved = recorder != null && runCatching { recorder?.stop() }.isSuccess
        recorder?.release()
        display?.release()
        projection?.stop()
        file?.close()
        recorder = null
        display = null
        projection = null
        file = null
        val uri = output
        if (uri != null) {
            if (saved) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(uri, done, null, null)
                Toast.makeText(this, "Rekaman tersimpan di Movies/Aura", Toast.LENGTH_SHORT).show()
            } else {
                contentResolver.delete(uri, null, null)
            }
        }
        output = null
        SystemHub.recordingSince.value = 0
        super.onDestroy()
    }
}
