@file:OptIn(
    ExperimentalSharedTransitionApi::class,
    ExperimentalFoundationApi::class,
)

package id.aura.experience.gallery

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import id.aura.experience.hasFullMediaAccess
import id.aura.experience.ui.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Tab { Library, Albums, Search }

private val Indonesian = Locale("id", "ID")

fun formatDate(millis: Long, pattern: String): String =
    SimpleDateFormat(pattern, Indonesian).format(Date(millis))

fun formatDuration(millis: Long): String {
    val seconds = millis / 1000
    return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
}

class MediaActions(
    val share: (List<Media>) -> Unit,
    val trash: (List<Media>) -> Unit,
    val restore: (List<Media>) -> Unit,
    val destroy: (List<Media>) -> Unit,
)

@Composable
private fun rememberMediaActions(vm: GalleryViewModel): MediaActions {
    val context = LocalContext.current
    var retry by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            retry.forEach { uri -> runCatching { context.contentResolver.delete(uri, null, null) } }
            vm.reload()
        }
        retry = emptyList()
    }

    fun ask(sender: android.content.IntentSender) = launcher.launch(IntentSenderRequest.Builder(sender).build())

    return MediaActions(
        share = { list ->
            val uris = ArrayList<Uri>(vm.repo.allUris(list))
            if (uris.isNotEmpty()) {
                val intent = if (uris.size == 1) {
                    Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                } else {
                    Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
                intent.type = when {
                    list.all { it.isVideo } -> "video/*"
                    list.all { !it.isVideo && it.pairedVideo == null } -> "image/*"
                    else -> "*/*"
                }
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(intent, "Bagikan"))
            }
        },
        trash = { list ->
            if (list.isNotEmpty()) {
                if (Build.VERSION.SDK_INT >= 30) {
                    ask(MediaStore.createTrashRequest(context.contentResolver, vm.repo.allUris(list), true).intentSender)
                } else {
                    vm.appTrash(list, true)
                }
            }
        },
        restore = { list ->
            if (list.isNotEmpty()) {
                if (Build.VERSION.SDK_INT >= 30 && list.any { it.systemTrashed }) {
                    ask(MediaStore.createTrashRequest(context.contentResolver, vm.repo.allUris(list), false).intentSender)
                }
                vm.appTrash(list, false)
            }
        },
        destroy = { list ->
            if (list.isNotEmpty()) {
                if (Build.VERSION.SDK_INT >= 30) {
                    ask(MediaStore.createDeleteRequest(context.contentResolver, vm.repo.allUris(list)).intentSender)
                } else {
                    val uris = vm.repo.allUris(list)
                    try {
                        uris.forEach { context.contentResolver.delete(it, null, null) }
                        vm.reload()
                    } catch (e: SecurityException) {
                        val sender = (e as? RecoverableSecurityException)?.userAction?.actionIntent?.intentSender
                        if (sender != null) {
                            retry = uris
                            ask(sender)
                        }
                    }
                }
            }
        },
    )
}

private val fixedAlbums = listOf(
    "Terbaru", "Favorit", "Video", "Selfie", "Live Photo", "Screenshot", "Tersembunyi", "Baru Dihapus",
)

private fun albumItems(key: String, all: List<Media>): List<Media> {
    val normal = all.filter { !it.hidden && !it.trashed }
    return when (key) {
        "Terbaru" -> normal
        "Favorit" -> normal.filter { it.favorite }
        "Video" -> normal.filter { it.isVideo }
        "Selfie" -> normal.filter { it.selfie }
        "Live Photo" -> normal.filter { it.isLive }
        "Screenshot" -> normal.filter { it.isScreenshot }
        "Tersembunyi" -> all.filter { it.hidden && !it.trashed }
        "Baru Dihapus" -> all.filter { it.trashed }
        else -> normal.filter { it.album == key.removePrefix("folder:") }
    }
}

@Composable
fun GalleryApp(vm: GalleryViewModel, onManageAccess: () -> Unit, onSettings: () -> Unit) {
    val all by vm.items.collectAsStateWithLifecycle()
    val config by vm.config.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Library) }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableIntStateOf(3) }
    var columnChoice by rememberSaveable { mutableIntStateOf(0) }
    var openId by remember { mutableStateOf<Long?>(null) }
    var openList by remember { mutableStateOf<List<Long>>(emptyList()) }
    var startId by remember { mutableLongStateOf(0L) }
    var editing by remember { mutableStateOf<Media?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    val actions = rememberMediaActions(vm)

    val columns = if (columnChoice > 0) columnChoice else config.columns
    val visible = remember(all) { all.filter { !it.hidden && !it.trashed } }
    val byId = remember(all) { all.associateBy { it.id } }

    fun clearSelection() {
        selecting = false
        selected = emptySet()
    }

    fun open(list: List<Media>, media: Media) {
        openList = list.map { it.id }
        startId = media.id
        openId = media.id
    }

    fun toggle(media: Media) {
        selecting = true
        selected = if (media.id in selected) selected - media.id else selected + media.id
    }

    SharedTransitionLayout {
        val cellShared: @Composable (Long) -> Modifier = { id ->
            Modifier.sharedElementWithCallerManagedVisibility(rememberSharedContentState("m$id"), openId != id)
        }

        @Composable
        fun Grid(list: List<Media>, grouped: Boolean, state: LazyGridState) {
            val view = LocalView.current
            val groups = remember(list, grouped) {
                if (grouped) list.groupBy { formatDate(it.date, "EEEE, d MMMM yyyy") } else emptyMap()
            }
            val step by rememberUpdatedState { delta: Int ->
                view.tick()
                columnChoice = (columns + delta).coerceIn(1, 7)
            }
            val cell: @Composable (Media) -> Unit = { media ->
                Cell(
                    media = media,
                    selecting = selecting,
                    selected = media.id in selected,
                    shared = cellShared(media.id),
                    onClick = { if (selecting) toggle(media) else open(list, media) },
                    onLongClick = {
                        view.tick(true)
                        toggle(media)
                    },
                )
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = state,
                contentPadding = PaddingValues(bottom = 150.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            var zoom = 1f
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.count { it.pressed } >= 2) {
                                    zoom *= event.calculateZoom()
                                    if (zoom > 1.3f) {
                                        step(-1)
                                        zoom = 1f
                                    } else if (zoom < 0.77f) {
                                        step(1)
                                        zoom = 1f
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
            ) {
                if (grouped) {
                    groups.forEach { (label, group) ->
                        item(key = label, span = { GridItemSpan(maxLineSpan) }) {
                            Text(label, fontWeight = FontWeight.Bold, modifier = Modifier.padding(12.dp, 16.dp, 12.dp, 8.dp))
                        }
                        items(group, key = { it.id }) { cell(it) }
                    }
                } else {
                    items(list, key = { it.id }) { cell(it) }
                }
            }
        }

        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        when (tab) {
                            Tab.Library -> "Library"
                            Tab.Albums -> "Albums"
                            Tab.Search -> "Search"
                        },
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (tab == Tab.Library) {
                        TextButton(onClick = { if (selecting) clearSelection() else selecting = true }) {
                            Text(if (selecting) "Batal" else "Pilih")
                        }
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Setelan", tint = Blue) }
                }
                if (Build.VERSION.SDK_INT >= 34) {
                    val context = LocalContext.current
                    if (!hasFullMediaAccess(context)) {
                        TextButton(onClick = onManageAccess) { Text("Akses foto terbatas. Kelola akses") }
                    }
                }
                when (tab) {
                    Tab.Library -> LibraryTab(
                        visible = visible,
                        mode = mode,
                        onMode = { mode = it },
                    ) { grouped, state -> Grid(visible, grouped, state) }

                    Tab.Albums -> AlbumsTab(all) {
                        clearSelection()
                        album = it
                    }

                    Tab.Search -> SearchTab(visible) { results ->
                        val state = rememberLazyGridState()
                        Grid(results, false, state)
                    }
                }
            }

            NavigationBar(
                modifier = Modifier.align(Alignment.BottomCenter),
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.94f),
            ) {
                val icons = listOf(Icons.Filled.Photo, Icons.Filled.Collections, Icons.Filled.Search)
                Tab.entries.forEachIndexed { index, entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = {
                            tab = entry
                            clearSelection()
                        },
                        icon = { Icon(icons[index], entry.name) },
                        label = { Text(entry.name) },
                    )
                }
            }

            val current = album
            if (current != null) {
                SwipeBack(onBack = {
                    album = null
                    clearSelection()
                }) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                            val list = remember(all, current) { albumItems(current, all) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = {
                                    album = null
                                    clearSelection()
                                }) { Icon(Icons.Filled.ArrowBack, "Kembali", tint = Blue) }
                                Text(
                                    current.removePrefix("folder:"),
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { if (selecting) clearSelection() else selecting = true }) {
                                    Text(if (selecting) "Batal" else "Pilih")
                                }
                            }
                            if (current == "Tersembunyi") {
                                Text(
                                    "Hanya disembunyikan di Aura Foto. Aplikasi lain tetap bisa melihatnya.",
                                    fontSize = 12.sp,
                                    color = Color.Gray,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                            if (list.isEmpty()) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("Belum ada item", color = Color.Gray)
                                }
                            } else {
                                val state = rememberLazyGridState()
                                Grid(list, false, state)
                            }
                        }
                    }
                }
            }

            if (selecting) {
                val chosen = selected.mapNotNull { byId[it] }
                SelectionBar(
                    count = chosen.size,
                    inTrash = album == "Baru Dihapus",
                    inHidden = album == "Tersembunyi",
                    modifier = Modifier.align(Alignment.BottomCenter),
                    onShare = { actions.share(chosen) },
                    onFavorite = {
                        vm.favorite(chosen, chosen.any { !it.favorite })
                        clearSelection()
                    },
                    onHide = {
                        vm.hide(chosen, album != "Tersembunyi")
                        clearSelection()
                    },
                    onDelete = {
                        if (album == "Baru Dihapus") actions.destroy(chosen) else actions.trash(chosen)
                        clearSelection()
                    },
                    onRestore = {
                        actions.restore(chosen)
                        clearSelection()
                    },
                )
            }

            AnimatedVisibility(visible = openId != null, enter = fadeIn(), exit = fadeOut()) {
                val animated = this
                val pages = openList.mapNotNull { byId[it] }
                ViewerScreen(
                    vm = vm,
                    pages = pages,
                    startId = startId,
                    shared = { id -> Modifier.sharedElement(rememberSharedContentState("m$id"), animated) },
                    onPage = { if (openId != null) openId = it },
                    onShare = { actions.share(listOf(it)) },
                    onDelete = { if (it.trashed) actions.destroy(listOf(it)) else actions.trash(listOf(it)) },
                    onRestore = { actions.restore(listOf(it)) },
                    onEdit = { editing = it },
                    onClose = { openId = null },
                )
            }

            editing?.let { media ->
                EditorScreen(vm, media) { editing = null }
            }
        }
    }

    BackHandler(enabled = selecting && openId == null) { clearSelection() }
}

@Composable
private fun Cell(
    media: Media,
    selecting: Boolean,
    selected: Boolean,
    shared: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        Modifier
            .aspectRatio(1f)
            .padding(1.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        AsyncImage(
            model = media.thumbnail,
            contentDescription = media.name,
            contentScale = ContentScale.Crop,
            modifier = shared.fillMaxSize().background(Color.Gray.copy(alpha = 0.2f)),
        )
        if (media.isLive) {
            Icon(
                Icons.Filled.MotionPhotosOn, "Live Photo", tint = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(18.dp),
            )
        }
        if (media.isVideo) {
            Text(
                formatDuration(media.duration), color = Color.White, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
            )
        }
        if (media.favorite) {
            Icon(
                Icons.Filled.Favorite, "Favorit", tint = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(14.dp),
            )
        }
        if (selecting) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (selected) Blue else Color.Black.copy(alpha = 0.35f))
                    .border(1.5.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun ColumnScope.LibraryTab(
    visible: List<Media>,
    mode: Int,
    onMode: (Int) -> Unit,
    grid: @Composable (Boolean, LazyGridState) -> Unit,
) {
    val gridState = rememberLazyGridState()
    var target by remember { mutableStateOf<String?>(null) }
    val monthList = rememberLazyListState()

    // Lompat ke bulan yang dipilih dari tampilan Bulan.
    LaunchedEffect(mode, target) {
        val month = target
        if (mode == 2 && month != null) {
            var index = 0
            for ((_, group) in visible.groupBy { formatDate(it.date, "EEEE, d MMMM yyyy") }) {
                if (formatDate(group.first().date, "MMMM yyyy") == month) break
                index += group.size + 1
            }
            gridState.scrollToItem(index)
            target = null
        }
    }

    Box(Modifier.weight(1f).fillMaxWidth()) {
        if (visible.isEmpty()) {
            Text("Belum ada foto atau video", color = Color.Gray, modifier = Modifier.align(Alignment.Center))
        } else if (mode >= 2) {
            grid(mode == 2, gridState)
        } else {
            val pattern = if (mode == 0) "yyyy" else "MMMM yyyy"
            val groups = remember(visible, mode) { visible.groupBy { formatDate(it.date, pattern) }.toList() }
            LazyColumn(state = monthList, contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 150.dp)) {
                items(groups, key = { it.first }) { (label, group) ->
                    Box(
                        Modifier
                            .padding(bottom = 12.dp)
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .springClick {
                                if (mode == 1) {
                                    target = label
                                    onMode(2)
                                } else {
                                    onMode(1)
                                }
                            },
                    ) {
                        val cover = group.first()
                        AsyncImage(
                            model = cover.keyPhoto ?: cover.uri,
                            contentDescription = label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Text(
                            "$label · ${group.size}",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(10.dp)
                                .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        Segmented(
            listOf("Tahun", "Bulan", "Hari", "Semua"),
            mode,
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 32.dp, end = 32.dp, bottom = 88.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)),
            onMode,
        )
    }
}

@Composable
private fun AlbumsTab(all: List<Media>, onOpen: (String) -> Unit) {
    val albums = remember(all) {
        val folders = all.filter { !it.hidden && !it.trashed }.map { it.album }.distinct().sorted()
        (fixedAlbums + folders.map { "folder:$it" }).map { it to albumItems(it, all) }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 130.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(albums, key = { it.first }) { (key, list) ->
            Column(Modifier.springClick { onOpen(key) }) {
                Box(
                    Modifier
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    val cover = list.firstOrNull()
                    if (cover == null || key == "Tersembunyi") {
                        Icon(
                            if (key == "Tersembunyi") Icons.Filled.VisibilityOff else Icons.Filled.Folder,
                            null, tint = Color.Gray, modifier = Modifier.size(42.dp),
                        )
                    } else {
                        AsyncImage(
                            model = cover.thumbnail,
                            contentDescription = key,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Text(key.removePrefix("folder:"), maxLines = 1, modifier = Modifier.padding(top = 6.dp))
                Text("${list.size}", color = Color.Gray, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SearchTab(visible: List<Media>, results: @Composable (List<Media>) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val index = remember(visible) {
        visible.map { media ->
            media to listOf(
                media.name,
                media.album,
                media.kind,
                formatDate(media.date, "d MMMM yyyy"),
                formatDate(media.date, "yyyy-MM-dd"),
                formatDate(media.date, "dd/MM/yyyy"),
            ).joinToString("|").lowercase()
        }
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text("Tanggal, bulan, atau nama album") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
    if (query.isBlank()) {
        val months = remember(visible) { visible.map { formatDate(it.date, "MMMM yyyy") }.distinct().take(12) }
        LazyColumn(contentPadding = PaddingValues(bottom = 130.dp)) {
            items(months) { month ->
                Text(month, color = Blue, modifier = Modifier.fillMaxWidth().clickable { query = month }.padding(16.dp, 12.dp))
            }
        }
    } else {
        val found = remember(index, query) {
            index.filter { it.second.contains(query.trim().lowercase()) }.map { it.first }
        }
        Text("${found.size} hasil", color = Color.Gray, modifier = Modifier.padding(horizontal = 16.dp))
        results(found)
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    inTrash: Boolean,
    inHidden: Boolean,
    modifier: Modifier,
    onShare: () -> Unit,
    onFavorite: () -> Unit,
    onHide: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .navigationBarsPadding()
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("$count dipilih", fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            @Composable
            fun Action(icon: ImageVector, label: String, onClick: () -> Unit) {
                IconButton(onClick = onClick, enabled = count > 0) { Icon(icon, label, tint = Blue) }
            }
            if (inTrash) {
                Action(Icons.Filled.Restore, "Pulihkan", onRestore)
            } else {
                Action(Icons.Filled.Share, "Bagikan", onShare)
                Action(Icons.Filled.Favorite, "Favorit", onFavorite)
                Action(
                    if (inHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                    if (inHidden) "Tampilkan" else "Sembunyikan",
                    onHide,
                )
            }
            Action(Icons.Filled.Delete, "Hapus", onDelete)
        }
    }
}
