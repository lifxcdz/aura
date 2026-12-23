@file:OptIn(ExperimentalFoundationApi::class)

package id.aura.experience.launcher

import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings as Sys
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import id.aura.experience.MainActivity
import id.aura.experience.data.Battery
import id.aura.experience.data.CalEvent
import id.aura.experience.data.Weather
import id.aura.experience.data.batteryFlow
import id.aura.experience.data.upcomingEvents
import id.aura.experience.gallery.formatDate
import id.aura.experience.settings.SettingsActivity
import id.aura.experience.system.open
import id.aura.experience.ui.rememberNow
import id.aura.experience.ui.springClick

@Composable
private fun Glass(modifier: Modifier, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .padding(5.dp)
            .springClick(onClick = onClick)
            .clip(RoundedCornerShape(22.dp))
            .background(Color.White.copy(alpha = 0.2f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

@Composable
private fun ClockWidget(modifier: Modifier) {
    val context = LocalContext.current
    val now = rememberNow()
    Glass(modifier, { context.open(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }) {
        Text(formatDate(now, "HH:mm"), fontSize = 32.sp, color = Color.White, fontWeight = FontWeight.Light)
        Text(formatDate(now, "EEEE, d MMM"), fontSize = 12.sp, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun WeatherWidget(weather: Weather?, modifier: Modifier) {
    val context = LocalContext.current
    Glass(modifier, {
        context.open(Intent(context, SettingsActivity::class.java).putExtra("route", "launcher"))
    }) {
        if (weather == null) {
            Text("Cuaca", color = Color.White, fontWeight = FontWeight.Bold)
            Text("Atur kota di Setelan", color = Color.White, fontSize = 12.sp)
        } else {
            Text(weather.city, color = Color.White, fontSize = 13.sp, maxLines = 1)
            Text("${weather.temperature}°", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Light)
            Text(
                "${weather.description} · ${weather.high}°/${weather.low}°",
                color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CalendarWidget(modifier: Modifier, limit: Int) {
    val context = LocalContext.current
    val now = rememberNow()
    val events by produceState(emptyList<CalEvent>(), now / 60_000) { value = upcomingEvents(context, limit) }
    Glass(modifier, {
        val uri = CalendarContract.CONTENT_URI.buildUpon()
            .appendPath("time").appendPath(System.currentTimeMillis().toString()).build()
        context.open(Intent(Intent.ACTION_VIEW, uri))
    }) {
        Text(formatDate(now, "EEEE").uppercase(), color = Color(0xFFFF6961), fontSize = 11.sp)
        Text(formatDate(now, "d"), color = Color.White, fontSize = 24.sp)
        if (events.isEmpty()) {
            Text("Tidak ada acara", color = Color.White, fontSize = 11.sp)
        } else {
            events.forEach {
                Text(
                    "${formatDate(it.begin, "HH:mm")} ${it.title}",
                    color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun BatteryWidget(modifier: Modifier) {
    val context = LocalContext.current
    val battery by remember { batteryFlow(context) }.collectAsState(Battery())
    Glass(modifier, { context.open(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }) {
        Text("Baterai", color = Color.White, fontSize = 12.sp)
        Text("${battery.level}%", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Light)
        LinearProgressIndicator(
            progress = { battery.level / 100f },
            color = if (battery.charging || battery.level > 20) Color(0xFF34C759) else Color.Red,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun WidgetGrid(weather: Weather?, modifier: Modifier) {
    Column(modifier) {
        Row(Modifier.weight(1f)) {
            ClockWidget(Modifier.weight(1f).fillMaxHeight())
            WeatherWidget(weather, Modifier.weight(1f).fillMaxHeight())
        }
        Row(Modifier.weight(1f)) {
            CalendarWidget(Modifier.weight(1f).fillMaxHeight(), 1)
            BatteryWidget(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
fun TodayView(weather: Weather?) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            Text(
                "Hari Ini", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(8.dp),
            )
        }
        item { ClockWidget(Modifier.fillMaxWidth().height(120.dp)) }
        item { WeatherWidget(weather, Modifier.fillMaxWidth().height(140.dp)) }
        item { CalendarWidget(Modifier.fillMaxWidth().height(180.dp), 4) }
        item { BatteryWidget(Modifier.fillMaxWidth().height(120.dp)) }
    }
}

@Composable
private fun SearchField(value: String, hint: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier,
    )
}

@Composable
private fun AppRow(
    app: AppInfo,
    icon: ImageBitmap?,
    onOpen: OpenApp,
    menu: AppMenu,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(app = app, icon = icon, size = 46.dp, showLabel = false, onOpen = onOpen, menu = menu)
        Text(
            app.label,
            color = Color.White,
            modifier = Modifier
                .weight(1f)
                .clickable { onOpen(app, android.graphics.Rect()) }
                .padding(12.dp),
        )
    }
}

@Composable
fun AppLibrary(
    apps: List<AppInfo>,
    icons: Map<String, ImageBitmap>,
    onOpen: OpenApp,
    menu: (AppInfo) -> AppMenu,
) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    val groups = remember(apps) { apps.groupBy { it.category }.toList().sortedByDescending { it.second.size } }
    BackHandler(enabled = category != null) { category = null }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        SearchField(query, "App Library", Modifier.fillMaxWidth().padding(vertical = 8.dp)) { query = it }
        val chosen = category
        if (query.isNotBlank() || chosen != null) {
            if (query.isBlank() && chosen != null) {
                TextButton(onClick = { category = null }) { Text("‹ $chosen", color = Color.White, fontSize = 20.sp) }
            }
            val list = if (query.isNotBlank()) {
                apps.filter { it.label.contains(query, true) }
            } else {
                apps.filter { it.category == chosen }
            }
            LazyColumn {
                items(list, key = { it.key }) { AppRow(it, icons[it.key], onOpen, menu(it)) }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(groups, key = { it.first }) { (name, list) ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(24.dp))
                                .background(Color.White.copy(alpha = 0.18f))
                                .clickable { category = name }
                                .padding(10.dp),
                        ) {
                            list.take(4).chunked(2).forEach { row ->
                                Row(Modifier.weight(1f).fillMaxWidth()) {
                                    row.forEach { app ->
                                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                            AppIcon(app, icons[app.key], 52.dp, false, onOpen, menu(app))
                                        }
                                    }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                            if (list.size <= 2) Spacer(Modifier.weight(1f))
                        }
                        Text("$name (${list.size})", color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private val settingShortcuts = listOf(
    "Wi-Fi" to Sys.ACTION_WIFI_SETTINGS,
    "Bluetooth" to Sys.ACTION_BLUETOOTH_SETTINGS,
    "Layar" to Sys.ACTION_DISPLAY_SETTINGS,
    "Suara" to Sys.ACTION_SOUND_SETTINGS,
    "Baterai" to Intent.ACTION_POWER_USAGE_SUMMARY,
    "Aplikasi" to Sys.ACTION_APPLICATION_SETTINGS,
    "Penyimpanan" to Sys.ACTION_INTERNAL_STORAGE_SETTINGS,
)

@Composable
fun Spotlight(
    apps: List<AppInfo>,
    icons: Map<String, ImageBitmap>,
    onOpen: OpenApp,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .statusBarsPadding()
            .imePadding()
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SearchField(query, "Cari", Modifier.weight(1f).focusRequester(focus)) { query = it }
            TextButton(onClick = onClose) { Text("Batal") }
        }
        val found = if (query.isBlank()) apps.take(6) else apps.filter { it.label.contains(query, true) }
        LazyColumn {
            items(found, key = { it.key }) { AppRow(it, icons[it.key], onOpen, emptyList()) }
            if (query.isNotBlank()) {
                items(settingShortcuts.filter { it.first.contains(query, true) }) { (label, action) ->
                    TextButton(onClick = { context.open(Intent(action)) }) { Text("Setelan: $label") }
                }
                item {
                    TextButton(onClick = {
                        val url = "https://www.google.com/search?q=" + Uri.encode(query)
                        context.open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        onClose()
                    }) { Text("Cari \"$query\" di web") }
                }
                item {
                    TextButton(onClick = {
                        context.open(Intent(context, MainActivity::class.java))
                        onClose()
                    }) { Text("Buka Aura Foto") }
                }
            }
        }
    }
}
