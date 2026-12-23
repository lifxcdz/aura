package id.aura.experience.lock

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import dagger.hilt.android.AndroidEntryPoint
import id.aura.experience.data.*
import id.aura.experience.gallery.formatDate
import id.aura.experience.system.Notice
import id.aura.experience.system.SystemHub
import id.aura.experience.system.Torch
import id.aura.experience.system.fire
import id.aura.experience.system.open
import id.aura.experience.ui.*
import java.io.File
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val ClockColors = listOf(Color.White, Color(0xFF9FD8FF), Color(0xFFFFB3C7), Color(0xFFFFE08A), Color(0xFFB8F5C8))
val ClockColorNames = listOf("Putih", "Biru", "Pink", "Kuning", "Mint")
val ClockFontNames = listOf("Tebal", "Tipis", "Serif", "Mono")
private val clockFonts = listOf(
    FontFamily.SansSerif to FontWeight.Bold,
    FontFamily.SansSerif to FontWeight.Thin,
    FontFamily.Serif to FontWeight.Normal,
    FontFamily.Monospace to FontWeight.Normal,
)

/**
 * Lapisan lock screen di atas kunci asli Android. PIN, pola, dan sidik jari tetap
 * ditangani sistem: menggeser ke atas memunculkan kunci asli.
 */
@AndroidEntryPoint
class LockActivity : ComponentActivity() {
    @Inject
    lateinit var prefs: Prefs

    @Inject
    lateinit var weather: WeatherRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            val config by prefs.config.collectAsStateWithLifecycle(Config())
            AuraTheme(2) {
                LockScreen(
                    config = config,
                    weatherRepository = weather,
                    onUnlock = { unlock(null) },
                    onNotice = { notice -> unlock { notice.open?.fire(this@LockActivity) } },
                    onCamera = { camera() },
                )
            }
        }
    }

    private fun unlock(after: (() -> Unit)?) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) {
            after?.invoke()
            finish()
            return
        }
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    after?.invoke()
                    finish()
                }
            },
        )
    }

    private fun camera() {
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val action = if (locked) {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE
        } else {
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        }
        if (open(Intent(action))) finish()
    }
}

/** Efek kedalaman: wallpaper bergeser sedikit mengikuti kemiringan HP. */
@Composable
private fun rememberTilt(): State<Offset> {
    val context = LocalContext.current
    val tilt = remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(Unit) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val target = Offset(
                    event.values[0].coerceIn(-5f, 5f) * 6f,
                    -(event.values[1] - 5f).coerceIn(-5f, 5f) * 4f,
                )
                tilt.value = tilt.value * 0.85f + target * 0.15f
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose { sensors.unregisterListener(listener) }
    }
    return tilt
}

@Composable
private fun LockScreen(
    config: Config,
    weatherRepository: WeatherRepository,
    onUnlock: () -> Unit,
    onNotice: (Notice) -> Unit,
    onCamera: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = rememberNow()
    val weather by weatherRepository.current.collectAsState()
    val battery by remember { batteryFlow(context) }.collectAsState(Battery())
    val events by produceState(emptyList<CalEvent>(), now / 60_000) { value = upcomingEvents(context, 1) }
    val notices by SystemHub.notices.collectAsState()
    val torch by Torch.on.collectAsState()
    val tilt = rememberTilt()
    val secure = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
    val appear = remember { Animatable(0f) }
    var resumes by remember { mutableIntStateOf(0) }
    var charging by remember { mutableStateOf(false) }
    var swipe by remember { mutableFloatStateOf(0f) }
    val unlock by rememberUpdatedState(onUnlock)

    LaunchedEffect(Unit) { Torch.init(context) }
    LaunchedEffect(config.city) { weatherRepository.refresh(config.city) }
    LifecycleResumeEffect(Unit) {
        resumes++
        swipe = 0f
        scope.launch {
            appear.snapTo(0f)
            appear.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 180f))
        }
        onPauseOrDispose { }
    }
    LaunchedEffect(battery.charging, resumes) {
        if (battery.charging) {
            charging = true
            delay(2800)
        }
        charging = false
    }
    BackHandler { onUnlock() }

    val color = ClockColors[config.clockColor.mod(ClockColors.size)]
    val (family, weight) = clockFonts[config.clockFont.mod(clockFonts.size)]

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (swipe < -size.height * 0.15f) unlock()
                        swipe = 0f
                    },
                    onDragCancel = { swipe = 0f },
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        swipe = (swipe + amount).coerceAtMost(0f)
                    },
                )
            },
    ) {
        Wallpaper(
            config,
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = 1.14f - appear.value * 0.06f
                    scaleY = 1.14f - appear.value * 0.06f
                    translationX = tilt.value.x
                    translationY = tilt.value.y
                }
                .blur(config.lockBlur.dp),
        )
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)))

        // Jam berada di belakang lapisan depan (depth).
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 28.dp)
                .offset { IntOffset(0, (swipe * 0.6f).roundToInt()) }
                .alpha(appear.value.coerceIn(0f, 1f)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(formatDate(now, "EEEE, d MMMM"), color = color, fontSize = 20.sp)
            Text(
                formatDate(now, "HH:mm"),
                color = color,
                fontSize = 92.sp,
                fontFamily = family,
                fontWeight = weight,
            )
        }

        if (config.lockDepth.isNotEmpty()) {
            AsyncImage(
                model = File(config.lockDepth),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    translationX = -tilt.value.x
                    translationY = -tilt.value.y
                    scaleX = 1.04f
                    scaleY = 1.04f
                },
            )
        }

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .offset { IntOffset(0, swipe.roundToInt()) }
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(190.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("${battery.level}%", "Baterai", Modifier.weight(1f))
                val current = weather
                Chip(
                    if (current == null) "—" else "${current.temperature}°",
                    current?.description ?: "Cuaca",
                    Modifier.weight(1f),
                )
                val event = events.firstOrNull()
                Chip(
                    if (event == null) formatDate(now, "d MMM") else formatDate(event.begin, "HH:mm"),
                    event?.title ?: "Tidak ada acara",
                    Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(notices.filter { !it.secret }, key = { it.key }) { notice ->
                    val hide = secure && !config.lockShowContent
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White.copy(alpha = 0.22f))
                            .clickable { onNotice(notice) }
                            .padding(14.dp),
                    ) {
                        Text(notice.app, color = Color.White, fontSize = 12.sp)
                        Text(
                            if (hide) "Notifikasi" else notice.title,
                            color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1,
                        )
                        if (!hide && notice.text.isNotEmpty()) {
                            Text(notice.text, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Round(Icons.Filled.FlashlightOn, "Senter", torch) { Torch.toggle(context) }
                Text(
                    "Geser ke atas untuk membuka",
                    color = Color.White,
                    fontSize = 12.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                Round(Icons.Filled.PhotoCamera, "Kamera", false, onCamera)
            }
        }

        AnimatedVisibility(
            visible = charging,
            enter = scaleIn(spring(dampingRatio = 0.6f)) + fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val level by animateFloatAsState(if (charging) battery.level / 100f else 0f, tween(1200), label = "charge")
            Box(
                Modifier.size(200.dp).background(Color.Black.copy(alpha = 0.8f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    progress = { level },
                    color = Color(0xFF34C759),
                    strokeWidth = 10.dp,
                    modifier = Modifier.size(170.dp),
                )
                Text("⚡ ${battery.level}%", color = Color.White, fontSize = 30.sp)
            }
        }
    }
}

@Composable
private fun Chip(value: String, label: String, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.2f))
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = Color.White, fontSize = 18.sp, maxLines = 1)
        Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Round(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(52.dp)
            .springClick(onClick = onClick)
            .clip(CircleShape)
            .background(if (active) Color.White else Color.Black.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = if (active) Color.Black else Color.White)
    }
}
