package id.aura.experience.data

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class Battery(val level: Int = 0, val charging: Boolean = false)

fun batteryFlow(context: Context): Flow<Battery> = callbackFlow {
    fun parse(intent: Intent): Battery {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return Battery(level * 100 / scale, intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (intent != null) trySend(parse(intent))
        }
    }
    val sticky = ContextCompat.registerReceiver(
        context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    if (sticky != null) trySend(parse(sticky))
    awaitClose { context.unregisterReceiver(receiver) }
}.distinctUntilChanged()

data class CalEvent(val title: String, val begin: Long)

suspend fun upcomingEvents(context: Context, limit: Int): List<CalEvent> = withContext(Dispatchers.IO) {
    val events = ArrayList<CalEvent>()
    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR)
    if (granted == PackageManager.PERMISSION_GRANTED) {
        runCatching {
            val now = System.currentTimeMillis()
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(uri, now)
            ContentUris.appendId(uri, now + 7L * 24 * 60 * 60 * 1000)
            context.contentResolver.query(
                uri.build(),
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN),
                null, null, CalendarContract.Instances.BEGIN + " ASC",
            )?.use { c ->
                while (events.size < limit && c.moveToNext()) {
                    events.add(CalEvent(c.getString(0) ?: "Acara", c.getLong(1)))
                }
            }
        }
    }
    events
}

data class Weather(val city: String, val temperature: Int, val high: Int, val low: Int, val code: Int) {
    val description: String
        get() = when (code) {
            0 -> "Cerah"
            1, 2 -> "Cerah berawan"
            3 -> "Berawan"
            45, 48 -> "Berkabut"
            in 51..57 -> "Gerimis"
            in 61..67, in 80..82 -> "Hujan"
            in 71..77, 85, 86 -> "Salju"
            in 95..99 -> "Badai petir"
            else -> "Tidak diketahui"
        }
}

/** Cuaca dari Open-Meteo (tanpa API key). Hanya nama kota yang dikirim. */
@Singleton
class WeatherRepository @Inject constructor() {
    private val state = MutableStateFlow<Weather?>(null)
    val current: StateFlow<Weather?> = state
    private var lastCity = ""
    private var fetchedAt = 0L

    suspend fun refresh(city: String): Unit = withContext(Dispatchers.IO) {
        if (city.isBlank()) {
            state.value = null
        } else if (city != lastCity || System.currentTimeMillis() - fetchedAt > 30 * 60_000L) {
            runCatching {
                val search = get(
                    "https://geocoding-api.open-meteo.com/v1/search?count=1&language=id&name=" +
                        URLEncoder.encode(city, "UTF-8"),
                )
                val place = search.getJSONArray("results").getJSONObject(0)
                val forecast = get(
                    "https://api.open-meteo.com/v1/forecast?latitude=${place.getDouble("latitude")}" +
                        "&longitude=${place.getDouble("longitude")}&current=temperature_2m,weather_code" +
                        "&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1",
                )
                val now = forecast.getJSONObject("current")
                val daily = forecast.getJSONObject("daily")
                state.value = Weather(
                    city = place.getString("name"),
                    temperature = now.getDouble("temperature_2m").roundToInt(),
                    high = daily.getJSONArray("temperature_2m_max").getDouble(0).roundToInt(),
                    low = daily.getJSONArray("temperature_2m_min").getDouble(0).roundToInt(),
                    code = now.getInt("weather_code"),
                )
                lastCity = city
                fetchedAt = System.currentTimeMillis()
            }
        }
    }

    private fun get(url: String): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        return try {
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }
}

/** Menyalin gambar pilihan Photo Picker ke penyimpanan privat aplikasi. */
suspend fun importImage(context: Context, uri: Uri, prefix: String): String? = withContext(Dispatchers.IO) {
    runCatching {
        context.filesDir.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
        val target = File(context.filesDir, "$prefix-${System.currentTimeMillis()}")
        context.contentResolver.openInputStream(uri)!!.use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        target.absolutePath
    }.getOrNull()
}
