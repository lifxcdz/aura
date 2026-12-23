package id.aura.experience.settings

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as Sys
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import id.aura.experience.data.*
import id.aura.experience.launcher.AppsRepository
import id.aura.experience.lock.ClockColorNames
import id.aura.experience.lock.ClockFontNames
import id.aura.experience.lock.LockActivity
import id.aura.experience.mediaPermissions
import id.aura.experience.hasMediaAccess
import id.aura.experience.system.Controls
import id.aura.experience.system.Notice
import id.aura.experience.system.OverlayService
import id.aura.experience.system.SystemHub
import id.aura.experience.system.open
import id.aura.experience.ui.*
import javax.inject.Inject
import kotlinx.coroutines.launch

private typealias Update = ((Config) -> Config) -> Unit

@AndroidEntryPoint
class SettingsActivity : ComponentActivity() {
    @Inject
    lateinit var prefs: Prefs

    @Inject
    lateinit var apps: AppsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val first = intent.getStringExtra("route") ?: "root"
        val update: Update = { change -> lifecycleScope.launch { prefs.update(change) } }
        setContent {
            val config by prefs.config.collectAsStateWithLifecycle(Config())
            AuraTheme(config.theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SettingsScreen(config, apps, first, update)
                }
            }
        }
    }
}

private val titles = mapOf(
    "root" to "Setelan",
    "setup" to "Izin dan Penyiapan",
    "wallpaper" to "Wallpaper",
    "display" to "Display & Brightness",
    "sounds" to "Sounds & Haptics",
    "notifications" to "Notifications",
    "focus" to "Focus",
    "battery" to "Battery",
    "general" to "General",
    "about" to "About",
    "gallery" to "Gallery Settings",
    "launcher" to "Launcher Settings",
    "hidden" to "Aplikasi Tersembunyi",
    "island" to "Dynamic Island Settings",
    "lock" to "Lock Screen",
    "theme" to "Theme Settings",
)

@Composable
private fun SettingsScreen(config: Config, apps: AppsRepository, first: String, update: Update) {
    var route by rememberSaveable { mutableStateOf(first) }
    Box(Modifier.fillMaxSize()) {
        Page("root", config, apps, update, null) { route = it }
        if (route != "root") {
            val parent = if (route == "hidden") "launcher" else "root"
            SwipeBack(onBack = { route = parent }) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Page(route, config, apps, update, { route = parent }) { route = it }
                }
            }
        }
    }
}

@Composable
private fun Page(
    route: String,
    config: Config,
    apps: AppsRepository,
    update: Update,
    onBack: (() -> Unit)?,
    go: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding(),
    ) {
        if (onBack != null) {
            TextButton(onClick = onBack) { Text("‹ Kembali", fontSize = 17.sp) }
        }
        Text(
            titles[route] ?: route,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        when (route) {
            "root" -> Root(go)
            "setup" -> Setup()
            "wallpaper" -> WallpaperPage(config, update)
            "display" -> Display(config, update)
            "sounds" -> Sounds(config, update)
            "notifications" -> Notifications(config, update)
            "focus" -> Focus()
            "battery" -> BatteryPage()
            "general" -> General()
            "about" -> About()
            "gallery" -> GallerySettings(config, update)
            "launcher" -> LauncherSettings(config, apps, update, go)
            "hidden" -> Hidden(config, apps, update)
            "island" -> IslandSettings(config, update)
            "lock" -> LockSettings(config, update)
            "theme" -> Theme(config, update)
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 30.dp, vertical = 4.dp))
}

@Composable
private fun Root(go: (String) -> Unit) {
    val context = LocalContext.current
    Group {
        Item("Izin dan Penyiapan", icon = Icons.Filled.VerifiedUser, tint = Color(0xFF34C759)) { go("setup") }
    }
    Group {
        Item("Wi-Fi", icon = Icons.Filled.Wifi) { context.open(Intent(Sys.ACTION_WIFI_SETTINGS)) }
        Item("Bluetooth", icon = Icons.Filled.Bluetooth) { context.open(Intent(Sys.ACTION_BLUETOOTH_SETTINGS)) }
    }
    Group {
        Item("Notifications", icon = Icons.Filled.Notifications, tint = Color.Red) { go("notifications") }
        Item("Sounds & Haptics", icon = Icons.Filled.VolumeUp, tint = Color(0xFFFF2D55)) { go("sounds") }
        Item("Focus", icon = Icons.Filled.Bedtime, tint = Color(0xFF5E5CE6)) { go("focus") }
    }
    Group {
        Item("General", icon = Icons.Filled.Settings, tint = Color.Gray) { go("general") }
        Item("Display & Brightness", icon = Icons.Filled.LightMode) { go("display") }
        Item("Wallpaper", icon = Icons.Filled.Wallpaper, tint = Color(0xFF32ADE6)) { go("wallpaper") }
        Item("Battery", icon = Icons.Filled.BatteryFull, tint = Color(0xFF34C759)) { go("battery") }
        Item("About", icon = Icons.Filled.Info, tint = Color.Gray) { go("about") }
    }
    Group("Aura") {
        Item("Launcher Settings", icon = Icons.Filled.Apps) { go("launcher") }
        Item("Lock Screen", icon = Icons.Filled.Lock, tint = Color.Gray) { go("lock") }
        Item("Dynamic Island Settings", icon = Icons.Filled.Circle, tint = Color.Black) { go("island") }
        Item("Gallery Settings", icon = Icons.Filled.Photo, tint = Color(0xFFFF9F0A)) { go("gallery") }
        Item("Theme Settings", icon = Icons.Filled.Palette, tint = Color(0xFFAF52DE)) { go("theme") }
    }
}

private fun overlayEnabled(context: Context): Boolean {
    val enabled = Sys.Secure.getString(context.contentResolver, Sys.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    return OverlayService.instance != null ||
        enabled?.contains("${context.packageName}/${OverlayService::class.java.name}") == true
}

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@Composable
private fun Setup() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
    }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    val own = Uri.parse("package:${context.packageName}")

    // key(refresh) memaksa status dibaca ulang setelah kembali dari layar izin.
    key(refresh) {
        fun status(ok: Boolean) = if (ok) "Aktif" else "Belum"
        val roles = context.getSystemService(RoleManager::class.java)

        Group("Dasar") {
            Item("Akses foto dan video", status(hasMediaAccess(context))) {
                permissions.launch(mediaPermissions())
            }
            Item("Jadikan Home App", status(roles.isRoleHeld(RoleManager.ROLE_HOME))) {
                if (!roles.isRoleHeld(RoleManager.ROLE_HOME) && roles.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
                } else {
                    context.open(Intent(Sys.ACTION_HOME_SETTINGS))
                }
            }
            Item("Kalender (widget)", status(granted(context, Manifest.permission.READ_CALENDAR))) {
                permissions.launch(arrayOf(Manifest.permission.READ_CALENDAR))
            }
            if (Build.VERSION.SDK_INT >= 33) {
                Item("Notifikasi Aura", status(granted(context, Manifest.permission.POST_NOTIFICATIONS))) {
                    permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                }
            }
        }
        Group("Dynamic Island, Control Center, Lock Screen") {
            Item("Layanan overlay (Aksesibilitas)", status(overlayEnabled(context))) {
                context.open(Intent(Sys.ACTION_ACCESSIBILITY_SETTINGS))
            }
            Item(
                "Akses notifikasi",
                status(context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)),
            ) { context.open(Intent(Sys.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            Item("Ubah setelan sistem", status(Sys.System.canWrite(context))) {
                context.open(Intent(Sys.ACTION_MANAGE_WRITE_SETTINGS, own))
            }
            Item(
                "Akses Jangan Ganggu",
                status(context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted),
            ) { context.open(Intent(Sys.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
            Item("Info aplikasi (izin terbatas)") {
                context.open(Intent(Sys.ACTION_APPLICATION_DETAILS_SETTINGS, own))
            }
        }
        Note(
            "Android 13 ke atas memblokir Aksesibilitas dan Akses notifikasi untuk APK di luar Play Store. " +
                "Buka Info aplikasi, ketuk menu ⋮, pilih Izinkan setelan terbatas, lalu aktifkan lagi.",
        )
        Note("Di Xiaomi, Oppo, atau Vivo, izinkan juga tampil di lock screen dan pop-up dari latar belakang.")
    }
}

@Composable
private fun WallpaperPage(config: Config, update: Update) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val path = importImage(context, uri, "wallpaper")
                if (path != null) update { it.copy(wallpaperFile = path) }
            }
        }
    }
    Wallpaper(
        config,
        Modifier
            .padding(16.dp)
            .size(180.dp, 360.dp)
            .clip(RoundedCornerShape(28.dp)),
    )
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WallpaperNames.forEachIndexed { index, name ->
            Column(
                Modifier.weight(1f).clickable { update { it.copy(wallpaper = index, wallpaperFile = "") } },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PresetWallpaper(index, Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(12.dp)))
                Text(name, fontSize = 12.sp)
            }
        }
    }
    Group {
        Item("Pilih dari Foto") {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
}

@Composable
private fun Display(config: Config, update: Update) {
    val context = LocalContext.current
    Group("Tampilan Aura") {
        Segmented(listOf("Otomatis", "Terang", "Gelap"), config.theme, Modifier.fillMaxWidth().padding(10.dp)) { value ->
            update { it.copy(theme = value) }
        }
    }
    Group("Kecerahan layar") {
        val current = remember { Controls.read(context).brightness }
        SliderItem("Kecerahan", current, 0f..1f) { Controls.setBrightness(context, it) }
    }
    Group {
        Item("Setelan layar Android") { context.open(Intent(Sys.ACTION_DISPLAY_SETTINGS)) }
    }
}

@Composable
private fun Sounds(config: Config, update: Update) {
    val context = LocalContext.current
    val audio = context.getSystemService(AudioManager::class.java)
    fun level(stream: Int) = audio.getStreamVolume(stream).toFloat() / audio.getStreamMaxVolume(stream).coerceAtLeast(1)
    Group("Volume") {
        SliderItem("Media", level(AudioManager.STREAM_MUSIC), 0f..1f) { Controls.setVolume(context, it) }
        SliderItem("Nada dering", level(AudioManager.STREAM_RING), 0f..1f) {
            Controls.setVolume(context, it, AudioManager.STREAM_RING)
        }
        SliderItem("Alarm", level(AudioManager.STREAM_ALARM), 0f..1f) {
            Controls.setVolume(context, it, AudioManager.STREAM_ALARM)
        }
    }
    Group {
        SwitchItem("Haptic feedback", config.haptics) { value -> update { it.copy(haptics = value) } }
        Item("Setelan suara Android") { context.open(Intent(Sys.ACTION_SOUND_SETTINGS)) }
    }
}

@Composable
private fun Notifications(config: Config, update: Update) {
    val context = LocalContext.current
    Group {
        SwitchItem("Tampilkan isi di lock screen", config.lockShowContent) { value ->
            update { it.copy(lockShowContent = value) }
        }
        Item("Akses notifikasi") { context.open(Intent(Sys.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        Item("Setelan notifikasi Aura") {
            context.open(
                Intent(Sys.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Sys.EXTRA_APP_PACKAGE, context.packageName),
            )
        }
    }
    Note("Jika HP memakai PIN atau pola, isi notifikasi disembunyikan kecuali opsi di atas diaktifkan.")
}

@Composable
private fun Focus() {
    val context = LocalContext.current
    var filter by remember { mutableIntStateOf(Controls.read(context).filter) }
    Group {
        listOf(
            "Mati" to NotificationManager.INTERRUPTION_FILTER_ALL,
            "Fokus (hanya prioritas)" to NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            "Jangan Ganggu (hanya alarm)" to NotificationManager.INTERRUPTION_FILTER_ALARMS,
        ).forEach { (label, value) ->
            Item(label, if (filter == value) "✓" else "") {
                if (Controls.setFilter(context, value)) filter = value
            }
        }
    }
    Group {
        Item("Setelan Jangan Ganggu Android") {
            if (!context.open(Intent("android.settings.ZEN_MODE_SETTINGS"))) {
                context.open(Intent(Sys.ACTION_SOUND_SETTINGS))
            }
        }
    }
}

@Composable
private fun BatteryPage() {
    val context = LocalContext.current
    val battery by remember { batteryFlow(context) }.collectAsState(Battery())
    Group {
        Item("Level", "${battery.level}%")
        Item("Status", if (battery.charging) "Terhubung ke daya" else "Memakai baterai")
    }
    Group {
        Item("Hemat baterai") { context.open(Intent(Sys.ACTION_BATTERY_SAVER_SETTINGS)) }
        Item("Pemakaian baterai") { context.open(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }
    }
}

@Composable
private fun General() {
    val context = LocalContext.current
    Group {
        Item("Bahasa") { context.open(Intent(Sys.ACTION_LOCALE_SETTINGS)) }
        Item("Keyboard") { context.open(Intent(Sys.ACTION_INPUT_METHOD_SETTINGS)) }
        Item("Tanggal dan waktu") { context.open(Intent(Sys.ACTION_DATE_SETTINGS)) }
        Item("Penyimpanan") { context.open(Intent(Sys.ACTION_INTERNAL_STORAGE_SETTINGS)) }
        Item("Aplikasi") { context.open(Intent(Sys.ACTION_APPLICATION_SETTINGS)) }
        Item("Aksesibilitas") { context.open(Intent(Sys.ACTION_ACCESSIBILITY_SETTINGS)) }
        Item("Semua setelan Android") { context.open(Intent(Sys.ACTION_SETTINGS)) }
    }
}

@Composable
private fun About() {
    val context = LocalContext.current
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    Group {
        Item("Perangkat", "${Build.MANUFACTURER} ${Build.MODEL}")
        Item("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        Item("RAM", Formatter.formatFileSize(context, memory.totalMem))
        Item("Aura Experience", "1.0")
    }
    Group { Item("Tentang ponsel") { context.open(Intent(Sys.ACTION_DEVICE_INFO_SETTINGS)) } }
    Note("Aura adalah aplikasi independen dan tidak berafiliasi dengan Apple.")
}

@Composable
private fun GallerySettings(config: Config, update: Update) {
    Group("Jumlah kolom grid") {
        Segmented(listOf("2", "3", "4", "5"), config.columns - 2, Modifier.fillMaxWidth().padding(10.dp)) { index ->
            update { it.copy(columns = index + 2) }
        }
    }
    Note("Cubit grid di galeri untuk mengubah kolom sementara.")
}

@Composable
private fun LauncherSettings(config: Config, apps: AppsRepository, update: Update, go: (String) -> Unit) {
    val context = LocalContext.current
    val packs = remember { apps.iconPacks() }
    var city by remember(config.city) { mutableStateOf(config.city) }

    Group {
        Item("Pilih Home App") { context.open(Intent(Sys.ACTION_HOME_SETTINGS)) }
        Item("Aplikasi tersembunyi", "${config.hiddenApps.size}") { go("hidden") }
        Item("Wallpaper") { go("wallpaper") }
        Item("Susun ulang layar utama") { update { it.copy(layout = "") } }
    }
    Group("Icon pack") {
        Item("Ikon asli (bentuk squircle)", if (config.iconPack.isEmpty()) "✓" else "") {
            update { it.copy(iconPack = "") }
        }
        packs.forEach { (pkg, label) ->
            Item(label, if (config.iconPack == pkg) "✓" else "") { update { it.copy(iconPack = pkg) } }
        }
    }
    if (packs.isEmpty()) Note("Belum ada icon pack (format ADW/Nova) yang terpasang.")
    Group("Cuaca") {
        OutlinedTextField(
            value = city,
            onValueChange = { city = it },
            label = { Text("Nama kota") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(12.dp),
        )
        Item("Simpan kota") { update { it.copy(city = city.trim()) } }
    }
    Note("Cuaca memakai Open-Meteo. Hanya nama kota yang dikirim, bukan lokasi GPS atau foto.")
}

@Composable
private fun Hidden(config: Config, apps: AppsRepository, update: Update) {
    val list by apps.apps.collectAsState()
    LaunchedEffect(Unit) { if (list.isEmpty()) apps.reload(config.iconPack) }
    Group {
        list.forEach { app ->
            SwitchItem(app.label, app.key in config.hiddenApps) { hidden ->
                update {
                    it.copy(hiddenApps = if (hidden) it.hiddenApps + app.key else it.hiddenApps - app.key)
                }
            }
        }
    }
    Note("Aktif berarti disembunyikan dari layar utama, App Library, dan pencarian.")
}

@Composable
private fun IslandSettings(config: Config, update: Update) {
    Group {
        SwitchItem("Dynamic Island", config.island) { value -> update { it.copy(island = value) } }
        SwitchItem("Control Center (geser dari kanan atas)", config.controlCenter) { value ->
            update { it.copy(controlCenter = value) }
        }
    }
    Group("Posisi dan ukuran") {
        SliderItem("Jarak dari atas", config.islandY.toFloat(), 0f..60f) { value ->
            update { it.copy(islandY = value.toInt()) }
        }
        SliderItem("Lebar", config.islandWidth.toFloat(), 70f..200f) { value ->
            update { it.copy(islandWidth = value.toInt()) }
        }
    }
    Group {
        Item("Uji notifikasi") {
            SystemHub.posted.tryEmit(
                Notice("test", "", "Aura", "Dynamic Island", "Notifikasi uji berhasil", null, null,
                    emptyList(), false, false, System.currentTimeMillis()),
            )
        }
        Item("Uji timer 1 menit") { SystemHub.startTimer(1) }
    }
    Note("Perlu layanan overlay aktif (lihat Izin dan Penyiapan).")
}

@Composable
private fun LockSettings(config: Config, update: Update) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val path = importImage(context, uri, "depth")
                if (path != null) update { it.copy(lockDepth = path) }
            }
        }
    }
    Group {
        SwitchItem("Lock screen Aura", config.lockScreen) { value -> update { it.copy(lockScreen = value) } }
        Item("Pratinjau") { context.open(Intent(context, LockActivity::class.java)) }
    }
    Note("Lapisan tambahan, bukan pengganti keamanan: PIN atau sidik jari Android tetap dipakai.")
    Group("Warna jam") {
        Segmented(ClockColorNames, config.clockColor, Modifier.fillMaxWidth().padding(10.dp)) { value ->
            update { it.copy(clockColor = value) }
        }
    }
    Group("Font jam") {
        Segmented(ClockFontNames, config.clockFont, Modifier.fillMaxWidth().padding(10.dp)) { value ->
            update { it.copy(clockFont = value) }
        }
    }
    Group("Efek") {
        SliderItem("Blur wallpaper (Android 12+)", config.lockBlur.toFloat(), 0f..30f) { value ->
            update { it.copy(lockBlur = value.toInt()) }
        }
        Item("Lapisan depan (PNG transparan)", if (config.lockDepth.isEmpty()) "Tidak ada" else "Dipakai") {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        if (config.lockDepth.isNotEmpty()) {
            Item("Hapus lapisan depan") { update { it.copy(lockDepth = "") } }
        }
    }
    Note("Untuk efek depth, pilih PNG objek tanpa latar. Gambar itu akan tampil di depan jam.")
}

@Composable
private fun Theme(config: Config, update: Update) {
    Group("Mode") {
        Segmented(listOf("Otomatis", "Terang", "Gelap"), config.theme, Modifier.fillMaxWidth().padding(10.dp)) { value ->
            update { it.copy(theme = value) }
        }
    }
    Group("Wallpaper bawaan") {
        WallpaperNames.forEachIndexed { index, name ->
            Item(name, if (config.wallpaperFile.isEmpty() && config.wallpaper == index) "✓" else "") {
                update { it.copy(wallpaper = index, wallpaperFile = "") }
            }
        }
    }
}
