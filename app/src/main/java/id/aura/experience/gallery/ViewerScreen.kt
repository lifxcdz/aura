@file:OptIn(ExperimentalMaterial3Api::class)

package id.aura.experience.gallery

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.format.Formatter
import android.view.TextureView
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import id.aura.experience.ui.*
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.media3.common.MediaItem as PlayerItem

@Composable
fun ViewerScreen(
    vm: GalleryViewModel,
    pages: List<Media>,
    startId: Long,
    shared: @Composable (Long) -> Modifier,
    onPage: (Long) -> Unit,
    onShare: (Media) -> Unit,
    onDelete: (Media) -> Unit,
    onRestore: (Media) -> Unit,
    onEdit: (Media) -> Unit,
    onClose: () -> Unit,
) {
    if (pages.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(initialPage = pages.indexOfFirst { it.id == startId }.coerceAtLeast(0)) { pages.size }
    val current = pages[pager.currentPage.coerceIn(0, pages.lastIndex)]
    var chrome by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var infoId by remember { mutableStateOf<Long?>(null) }
    var keyId by remember { mutableStateOf<Long?>(null) }
    var drag by remember { mutableFloatStateOf(0f) }
    var back by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(current.id) { onPage(current.id) }

    PredictiveBackHandler { events ->
        try {
            events.collect { back = it.progress }
            onClose()
        } catch (e: CancellationException) {
            back = 0f
        }
    }

    val fade = (1f - abs(drag) / 900f - back * 0.6f).coerceIn(0.2f, 1f)

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = fade))) {
        HorizontalPager(
            state = pager,
            userScrollEnabled = !zoomed,
            key = { pages[it].id },
            pageSpacing = 16.dp,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                translationY = drag
                val scale = 1f - back * 0.15f - abs(drag) / 4000f
                scaleX = scale
                scaleY = scale
            },
        ) { index ->
            val media = pages[index]
            val active = index == pager.currentPage
            MediaPage(
                vm = vm,
                media = media,
                active = active,
                shared = if (active) shared(media.id) else Modifier,
                onTap = { chrome = !chrome },
                onZoom = { if (active) zoomed = it },
                onDrag = { drag += it },
                onDragEnd = {
                    if (drag > 250f) {
                        onClose()
                    } else {
                        if (drag < -150f) infoId = media.id
                        drag = 0f
                    }
                },
            )
        }

        AnimatedVisibility(chrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).statusBarsPadding(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, "Kembali", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(formatDate(current.date, "d MMMM yyyy"), color = Color.White)
                    Text(formatDate(current.date, "HH:mm"), color = Color.LightGray, fontSize = 12.sp)
                }
                if (current.isLive) {
                    TextButton(onClick = { vm.loop(current, (current.loopMode + 1) % 3) }) {
                        Icon(Icons.Filled.MotionPhotosOn, null, tint = Color.White)
                        Text(
                            " " + listOf("LIVE", "LOOP", "LOOP PELAN")[current.loopMode.coerceIn(0, 2)],
                            color = Color.White,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(chrome, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).navigationBarsPadding(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                @Composable
                fun Action(icon: ImageVector, label: String, onClick: () -> Unit) {
                    IconButton(onClick = onClick) { Icon(icon, label, tint = Color.White) }
                }
                if (current.trashed) {
                    Action(Icons.Filled.Restore, "Pulihkan") { onRestore(current) }
                } else {
                    Action(Icons.Filled.Share, "Bagikan") { onShare(current) }
                    Action(
                        if (current.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        "Favorit",
                    ) { vm.favorite(listOf(current), !current.favorite) }
                    if (current.isLive) Action(Icons.Filled.MotionPhotosOn, "Key Photo") { keyId = current.id }
                    if (!current.isVideo) Action(Icons.Filled.Edit, "Edit") { onEdit(current) }
                }
                Action(Icons.Filled.Info, "Info") { infoId = current.id }
                Action(Icons.Filled.Delete, "Hapus") { onDelete(current) }
            }
        }
    }

    pages.firstOrNull { it.id == infoId }?.let { media -> InfoSheet(media) { infoId = null } }
    pages.firstOrNull { it.id == keyId }?.let { media -> KeyPhotoSheet(vm, media) { keyId = null } }
}

@Composable
private fun MediaPage(
    vm: GalleryViewModel,
    media: Media,
    active: Boolean,
    shared: Modifier,
    onTap: () -> Unit,
    onZoom: (Boolean) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var scale by remember(media.id) { mutableFloatStateOf(1f) }
    var offset by remember(media.id) { mutableStateOf(Offset.Zero) }
    var holding by remember(media.id) { mutableStateOf(false) }
    var playVideo by remember(media.id) { mutableStateOf(false) }
    var live by remember(media.id) { mutableStateOf<Uri?>(null) }
    val tap by rememberUpdatedState(onTap)
    val dragBy by rememberUpdatedState(onDrag)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val isLive by rememberUpdatedState(media.isLive)

    LaunchedEffect(media.id, media.motionLength, media.pairedVideo, active) {
        if (active && media.isLive) live = vm.repo.liveSource(media)
    }
    LaunchedEffect(active) {
        if (!active) {
            scale = 1f
            offset = Offset.Zero
            holding = false
            playVideo = false
        }
    }
    LaunchedEffect(active, scale > 1f) { if (active) onZoom(scale > 1f) }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(media.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var travel = Offset.Zero
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 || scale > 1f) {
                            val pan = event.calculatePan()
                            travel += pan
                            if (fingers >= 2 || travel.getDistance() > viewConfiguration.touchSlop) {
                                scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                                val maxX = size.width * (scale - 1f) / 2f
                                val maxY = size.height * (scale - 1f) / 2f
                                val next = offset + pan
                                offset = Offset(next.x.coerceIn(-maxX, maxX), next.y.coerceIn(-maxY, maxY))
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(media.id, scale > 1f) {
                if (scale <= 1f) {
                    detectVerticalDragGestures(
                        onDragEnd = { dragEnd() },
                        onDragCancel = { dragEnd() },
                        onVerticalDrag = { change, amount ->
                            change.consume()
                            dragBy(amount)
                        },
                    )
                }
            }
            .pointerInput(media.id) {
                detectTapGestures(
                    onPress = {
                        tryAwaitRelease()
                        holding = false
                    },
                    onTap = { tap() },
                    onDoubleTap = {
                        scale = if (scale > 1f) 1f else 2.5f
                        offset = Offset.Zero
                    },
                    onLongPress = {
                        if (isLive) {
                            view.tick(true)
                            holding = true
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val model = remember(media.id, media.keyPhoto, media.modified) {
            val data: Any = if (media.isVideo) {
                media.thumbnail
            } else {
                media.keyPhoto?.let { File(it) } ?: media.uri
            }
            ImageRequest.Builder(context)
                .data(data)
                .placeholderMemoryCacheKey("${media.uri}:${media.modified}")
                .size(2048)
                .build()
        }
        AsyncImage(
            model = model,
            contentDescription = media.name,
            contentScale = ContentScale.Fit,
            modifier = shared.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
        )

        val source = live
        if (source != null && active && (holding || media.loopMode > 0)) {
            LivePlayer(
                uri = source,
                loop = media.loopMode > 0,
                speed = if (media.loopMode == 2 && !holding) 0.5f else 1f,
                sound = holding,
                modifier = Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            )
        }

        if (media.isVideo) {
            if (playVideo && active) {
                VideoPlayer(media.uri)
            } else {
                Box(
                    Modifier
                        .size(72.dp)
                        .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                        .clickable { playVideo = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, "Putar", tint = Color.White, modifier = Modifier.size(44.dp))
                }
            }
        }
    }
}

/** Memutar gerakan asli Live Photo / Motion Photo di atas foto diam. */
@Composable
private fun LivePlayer(uri: Uri, loop: Boolean, speed: Float, sound: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    var ratio by remember(uri) { mutableFloatStateOf(0f) }
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(PlayerItem.fromUri(uri))
            prepare()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) {
                    ratio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player, loop, speed, sound) {
        player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.setPlaybackSpeed(speed)
        player.volume = if (sound) 1f else 0f
        player.playWhenReady = true
    }
    AndroidView(
        factory = { TextureView(it).apply { isOpaque = false } },
        update = { player.setVideoTextureView(it) },
        modifier = modifier.then(if (ratio > 0f) Modifier.aspectRatio(ratio) else Modifier.size(1.dp)),
    )
}

@Composable
private fun VideoPlayer(uri: Uri) {
    val context = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(PlayerItem.fromUri(uri))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        factory = { PlayerView(it) },
        update = { it.player = player },
        modifier = Modifier.fillMaxSize().padding(vertical = 90.dp),
    )
}

private suspend fun frameAt(context: Context, uri: Uri, millis: Long): Bitmap? = withContext(Dispatchers.IO) {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        retriever.getFrameAtTime(millis * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
    } catch (e: Exception) {
        null
    } finally {
        retriever.release()
    }
}

private suspend fun durationOf(context: Context, uri: Uri): Long = withContext(Dispatchers.IO) {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (e: Exception) {
        0L
    } finally {
        retriever.release()
    }
}

@Composable
private fun KeyPhotoSheet(vm: GalleryViewModel, media: Media, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var source by remember { mutableStateOf<Uri?>(null) }
    var duration by remember { mutableLongStateOf(0L) }
    var position by remember { mutableFloatStateOf(0.5f) }
    var frame by remember { mutableStateOf<Bitmap?>(null) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(media.id) {
        val uri = vm.repo.liveSource(media)
        if (uri != null) duration = durationOf(context, uri)
        source = uri
    }
    LaunchedEffect(source, duration, position) {
        val uri = source
        if (uri != null) frame = frameAt(context, uri, (position * duration).toLong())
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val shown = frame
            if (shown != null) {
                Image(shown.asImageBitmap(), "Frame terpilih", Modifier.height(280.dp))
            } else {
                Box(Modifier.height(280.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            Slider(value = position, onValueChange = { position = it })
            Button(
                enabled = shown != null,
                onClick = {
                    vm.keyPhoto(media, shown)
                    onDismiss()
                },
            ) { Text("Jadikan Key Photo") }
            OutlinedButton(
                enabled = shown != null,
                onClick = {
                    if (shown != null) vm.save(shown) { message = if (it) "Tersimpan di Pictures/Aura" else "Gagal menyimpan" }
                },
            ) { Text("Simpan frame sebagai foto") }
            TextButton(onClick = {
                vm.keyPhoto(media, null)
                onDismiss()
            }) { Text("Kembalikan foto asli") }
            if (message.isNotEmpty()) Text(message)
            Segmented(listOf("Tanpa loop", "Loop", "Loop pelan"), media.loopMode, Modifier.fillMaxWidth()) {
                vm.loop(media, it)
            }
        }
    }
}

private suspend fun exifRows(context: Context, media: Media): List<Pair<String, String>> = withContext(Dispatchers.IO) {
    if (media.isVideo) {
        emptyList()
    } else {
        runCatching {
            context.contentResolver.openInputStream(media.uri)!!.use { stream ->
                val exif = ExifInterface(stream)
                val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
                listOfNotNull(
                    exif.getAttribute(ExifInterface.TAG_MAKE)?.let { "Merek" to it },
                    exif.getAttribute(ExifInterface.TAG_MODEL)?.let { "Kamera" to it },
                    exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.let { "Lensa" to it },
                    exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "Aperture" to "f/$it" },
                    exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.let { "Shutter" to "$it dtk" },
                    exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { "ISO" to it },
                    if (focal > 0) "Panjang fokus" to "$focal mm" else null,
                )
            }
        }.getOrDefault(emptyList())
    }
}

@Composable
private fun InfoSheet(media: Media, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val exif by produceState(emptyList<Pair<String, String>>(), media.id) { value = exifRows(context, media) }
    val rows = listOf(
        "Nama" to media.name,
        "Tanggal" to formatDate(media.date, "d MMMM yyyy, HH:mm"),
        "Jenis" to media.kind,
        "Resolusi" to "${media.width} × ${media.height}",
        "Ukuran" to Formatter.formatFileSize(context, media.size),
        "Format" to media.mime,
        "Folder" to media.path.ifEmpty { media.album },
    ) + exif
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Group("Info") {
                rows.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth().padding(14.dp, 9.dp)) {
                        Text(label, color = Color.Gray, modifier = Modifier.width(110.dp))
                        Text(value, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
