package id.aura.experience.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import id.aura.experience.ui.AuraTheme
import id.aura.experience.ui.Segmented
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Edit(
    val turns: Int = 0,
    val flip: Boolean = false,
    val aspect: Int = 0,
    val cropPosition: Float = 0.5f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val filter: Int = 0,
)

private val aspects = listOf(0f, 1f, 4f / 5f, 3f / 4f, 16f / 9f)
private val aspectNames = listOf("Asli", "1:1", "4:5", "3:4", "16:9")
private val filterNames = listOf("Asli", "Mono", "Hangat", "Sejuk", "Cerah")

private suspend fun decode(context: Context, uri: Uri, max: Int): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val largest = maxOf(info.size.width, info.size.height)
            if (largest > max) {
                val scale = max.toFloat() / largest
                decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            }
        }
    }.getOrNull()
}

private fun render(source: Bitmap, edit: Edit): Bitmap {
    val matrix = Matrix()
    if (edit.flip) matrix.postScale(-1f, 1f)
    matrix.postRotate(90f * edit.turns)
    val turned = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)

    var width = turned.width
    var height = turned.height
    val ratio = aspects[edit.aspect]
    if (ratio > 0f) {
        if (width.toFloat() / height > ratio) width = (height * ratio).toInt() else height = (width / ratio).toInt()
    }
    width = width.coerceAtLeast(1)
    height = height.coerceAtLeast(1)
    val x = ((turned.width - width) * edit.cropPosition).toInt()
    val y = ((turned.height - height) * edit.cropPosition).toInt()

    val saturation = when (edit.filter) {
        1 -> 0f
        4 -> edit.saturation * 1.35f
        else -> edit.saturation
    }
    val color = ColorMatrix().apply { setSaturation(saturation) }
    val c = edit.contrast
    val light = edit.brightness * 255f + (1f - c) * 128f
    val warmth = when (edit.filter) {
        2 -> 18f
        3 -> -18f
        else -> 0f
    }
    color.postConcat(
        ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, light + warmth,
                0f, c, 0f, 0f, light,
                0f, 0f, c, 0f, light - warmth,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    paint.colorFilter = ColorMatrixColorFilter(color)
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(turned, -x.toFloat(), -y.toFloat(), paint)
    return out
}

@Composable
fun EditorScreen(vm: GalleryViewModel, media: Media, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf(Edit()) }
    var base by remember { mutableStateOf<Bitmap?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(media.id) { base = decode(context, media.uri, 1280) }
    LaunchedEffect(base, edit) {
        val source = base
        if (source != null) preview = withContext(Dispatchers.Default) { render(source, edit) }
    }
    BackHandler { onClose() }

    AuraTheme(2) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("Batal") }
                    Text(message, Modifier.weight(1f), color = Color.Gray, fontSize = 13.sp)
                    Button(
                        enabled = !saving && base != null,
                        onClick = {
                            saving = true
                            message = "Menyimpan…"
                            scope.launch {
                                val full = decode(context, media.uri, 4096)
                                if (full == null) {
                                    saving = false
                                    message = "Gagal membuka foto"
                                } else {
                                    val result = withContext(Dispatchers.Default) { render(full, edit) }
                                    vm.save(result) { ok ->
                                        saving = false
                                        if (ok) onClose() else message = "Gagal menyimpan"
                                    }
                                }
                            }
                        },
                    ) { Text("Simpan salinan") }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val shown = preview
                    if (shown != null) {
                        Image(shown.asImageBitmap(), "Pratinjau", Modifier.fillMaxSize())
                    } else {
                        CircularProgressIndicator()
                    }
                }
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(onClick = { edit = edit.copy(turns = (edit.turns + 1) % 4) }) {
                            Icon(Icons.Filled.Rotate90DegreesCw, "Putar")
                        }
                        IconButton(onClick = { edit = edit.copy(flip = !edit.flip) }) {
                            Icon(Icons.Filled.Flip, "Balik")
                        }
                        TextButton(onClick = { edit = Edit() }) { Text("Reset") }
                    }
                    Segmented(aspectNames, edit.aspect, Modifier.fillMaxWidth()) { edit = edit.copy(aspect = it) }
                    if (edit.aspect > 0) {
                        Text("Posisi crop")
                        Slider(edit.cropPosition, { edit = edit.copy(cropPosition = it) })
                    }
                    Spacer(Modifier.height(8.dp))
                    Segmented(filterNames, edit.filter, Modifier.fillMaxWidth()) { edit = edit.copy(filter = it) }
                    Text("Kecerahan")
                    Slider(edit.brightness, { edit = edit.copy(brightness = it) }, valueRange = -0.4f..0.4f)
                    Text("Kontras")
                    Slider(edit.contrast, { edit = edit.copy(contrast = it) }, valueRange = 0.5f..1.6f)
                    Text("Saturasi")
                    Slider(edit.saturation, { edit = edit.copy(saturation = it) }, valueRange = 0f..2f)
                }
            }
        }
    }
}
