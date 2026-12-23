package id.aura.experience.ui

import android.app.Activity
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import id.aura.experience.data.Config
import java.io.File
import kotlin.math.roundToInt
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val Blue = Color(0xFF0A84FF)

object Haptics {
    var enabled = true
}

fun View.tick(strong: Boolean = false) {
    if (Haptics.enabled) {
        performHapticFeedback(
            if (strong) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.CLOCK_TICK,
        )
    }
}

@Composable
fun AuraTheme(mode: Int, content: @Composable () -> Unit) {
    val dark = when (mode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !dark
    }
    val scheme = if (dark) {
        darkColorScheme(
            primary = Blue, onPrimary = Color.White,
            background = Color.Black, surface = Color.Black, surfaceVariant = Color(0xFF1C1C1E),
            onBackground = Color.White, onSurface = Color.White,
            secondaryContainer = Color(0xFF3A3A3C), onSecondaryContainer = Color.White,
        )
    } else {
        lightColorScheme(
            primary = Blue, onPrimary = Color.White,
            background = Color(0xFFF2F2F7), surface = Color(0xFFF2F2F7), surfaceVariant = Color.White,
            onBackground = Color.Black, onSurface = Color.Black,
            secondaryContainer = Color(0xFFE5E5EA), onSecondaryContainer = Color.Black,
        )
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}

/** Klik dengan efek pegas dan getaran halus. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.springClick(onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f),
        label = "press",
    )
    val view = LocalView.current
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .combinedClickable(
            interactionSource = source,
            indication = null,
            onLongClick = onLongClick?.let { action ->
                {
                    view.tick(true)
                    action()
                }
            },
            onClick = {
                view.tick()
                onClick()
            },
        )
}

val WallpaperNames = listOf("Senja", "Laguna", "Aurora", "Malam")
val WallpaperColors = listOf(
    listOf(Color(0xFF0B1F4D), Color(0xFF5B2A86), Color(0xFFFF7E5F)),
    listOf(Color(0xFF012A36), Color(0xFF0A6C74), Color(0xFF9BE7C4)),
    listOf(Color(0xFF2B1055), Color(0xFF4568DC), Color(0xFFFFA6E0)),
    listOf(Color(0xFF000000), Color(0xFF16163A), Color(0xFF3D4A8A)),
)

@Composable
fun PresetWallpaper(index: Int, modifier: Modifier = Modifier) {
    val colors = WallpaperColors[index.mod(WallpaperColors.size)]
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(colors))
        val top = Offset(size.width * 0.9f, size.height * 0.25f)
        drawCircle(
            Brush.radialGradient(listOf(colors[2], Color.Transparent), top, size.width * 0.8f),
            radius = size.width * 0.8f, center = top,
        )
        val bottom = Offset(0f, size.height * 0.75f)
        drawCircle(
            Brush.radialGradient(listOf(colors[1], Color.Transparent), bottom, size.width),
            radius = size.width, center = bottom,
        )
    }
}

@Composable
fun Wallpaper(config: Config, modifier: Modifier = Modifier) {
    if (config.wallpaperFile.isNotEmpty()) {
        AsyncImage(
            model = File(config.wallpaperFile),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        PresetWallpaper(config.wallpaper, modifier)
    }
}

@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    return now
}

/** Geser dari tepi kiri (atau gestur kembali) secara interaktif. */
@Composable
fun SwipeBack(onBack: () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(1) }
    val back by rememberUpdatedState(onBack)

    PredictiveBackHandler { events ->
        try {
            events.collect { offset.snapTo(it.progress * width * 0.6f) }
            back()
        } catch (e: CancellationException) {
            scope.launch { offset.animateTo(0f, spring()) }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .offset { IntOffset(offset.value.roundToInt(), 0) },
    ) {
        content()
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .width(20.dp)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (offset.value > width * 0.3f) {
                                back()
                            } else {
                                scope.launch { offset.animateTo(0f, spring()) }
                            }
                        },
                        onDragCancel = { scope.launch { offset.animateTo(0f, spring()) } },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            scope.launch { offset.snapTo((offset.value + amount).coerceAtLeast(0f)) }
                        },
                    )
                },
        )
    }
}

@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (title != null) {
            Text(
                title.uppercase(),
                fontSize = 12.sp,
                color = Color.Gray,
                modifier = Modifier.padding(start = 14.dp, bottom = 6.dp),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            content = content,
        )
    }
}

@Composable
fun Item(
    title: String,
    value: String = "",
    icon: ImageVector? = null,
    tint: Color = Blue,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(tint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
        }
        Text(title, Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, color = Color.Gray)
        if (onClick != null) Icon(Icons.Filled.ChevronRight, null, tint = Color.Gray)
    }
}

@Composable
fun SwitchItem(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF34C759)),
        )
    }
}

@Composable
fun SliderItem(title: String, value: Float, range: ClosedFloatingPointRange<Float>, onDone: (Float) -> Unit) {
    var local by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text(title)
        Slider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onDone(local) },
            valueRange = range,
        )
    }
}

@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val view = LocalView.current
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Gray.copy(alpha = 0.28f))
            .padding(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val active = index == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable {
                        view.tick()
                        onSelect(index)
                    }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}
