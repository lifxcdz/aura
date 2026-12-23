@file:OptIn(ExperimentalFoundationApi::class)

package id.aura.experience.launcher

import android.app.ActivityOptions
import android.graphics.Rect as AndroidRect
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.aura.experience.system.ControlCenter
import id.aura.experience.ui.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

typealias OpenApp = (AppInfo, AndroidRect) -> Unit
typealias AppMenu = List<Pair<String, () -> Unit>>

private fun without(pages: List<List<Entry>>, key: String): List<List<Entry>> = pages.map { page ->
    page.mapNotNull { entry ->
        when (entry) {
            is Entry.App -> if (entry.key == key) null else entry
            is Entry.Folder -> {
                val keys = entry.keys - key
                if (keys.isEmpty()) null else entry.copy(keys = keys)
            }
        }
    }
}

private fun append(pages: List<List<Entry>>, entry: Entry): List<List<Entry>> =
    if (pages.isEmpty()) listOf(listOf(entry)) else pages.dropLast(1) + listOf(pages.last() + entry)

private fun renameFolder(layout: HomeLayout, page: Int, index: Int, name: String): HomeLayout {
    val pages = layout.pages.map { it.toMutableList() }
    val entry = pages.getOrNull(page)?.getOrNull(index) as? Entry.Folder ?: return layout
    pages[page][index] = entry.copy(name = name)
    return layout.copy(pages = pages)
}

/** Hasil geser ikon: tata letak baru dan halaman tujuan. */
private fun drop(
    layout: HomeLayout,
    page: Int,
    index: Int,
    x: Float,
    y: Float,
    cellWidth: Float,
    cellHeight: Float,
): Pair<HomeLayout, Int> {
    val pages = layout.pages.map { it.toMutableList() }.toMutableList()
    val entry = pages.getOrNull(page)?.getOrNull(index) ?: return layout to page

    if (x < cellWidth * 0.25f && page > 0) {
        pages[page].removeAt(index)
        val position = minOf(pages[page - 1].size, capacity(page - 1) - 1)
        pages[page - 1].add(position, entry)
        return layout.copy(pages = pages) to page - 1
    }
    if (x > cellWidth * 3.75f) {
        pages[page].removeAt(index)
        if (page + 1 == pages.size) pages.add(mutableListOf())
        pages[page + 1].add(0, entry)
        val target = if (pages[page].isEmpty()) page else page + 1
        return layout.copy(pages = pages) to target
    }
    if (y > cellHeight * 6f && entry is Entry.App && layout.dock.size < 4) {
        pages[page].removeAt(index)
        return layout.copy(pages = pages, dock = layout.dock + entry.key) to page
    }

    val topRows = if (page == 0) 2 else 0
    val column = (x / cellWidth).toInt().coerceIn(0, 3)
    val row = ((y / cellHeight).toInt() - topRows).coerceAtLeast(0)
    val target = row * 4 + column
    val other = pages[page].getOrNull(target)
    val onCenter = abs(x - (column + 0.5f) * cellWidth) < cellWidth * 0.22f &&
        abs(y - (row + topRows + 0.5f) * cellHeight) < cellHeight * 0.22f

    if (other != null && target != index && onCenter && entry is Entry.App) {
        // Dijatuhkan tepat di atas ikon lain: buat atau isi folder.
        pages[page][target] = when (other) {
            is Entry.App -> Entry.Folder("Folder", listOf(other.key, entry.key))
            is Entry.Folder -> other.copy(keys = other.keys + entry.key)
        }
        pages[page].removeAt(index)
    } else {
        pages[page].removeAt(index)
        pages[page].add(target.coerceIn(0, pages[page].size), entry)
    }
    return layout.copy(pages = pages) to page
}

@Composable
fun HomeScreen(vm: HomeViewModel, homeSignal: Int) {
    val config by vm.config.collectAsStateWithLifecycle()
    val layout by vm.layout.collectAsStateWithLifecycle()
    val apps by vm.repo.apps.collectAsStateWithLifecycle()
    val icons by vm.repo.icons.collectAsStateWithLifecycle()
    val weather by vm.weather.current.collectAsStateWithLifecycle()
    val cfg = config
    if (cfg == null) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }

    val home = layout ?: HomeLayout()
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val byKey = remember(apps) { apps.associateBy { it.key } }
    val visibleApps = apps.filter { it.key !in cfg.hiddenApps }
    var editing by remember { mutableStateOf(false) }
    var folderPage by remember { mutableIntStateOf(0) }
    var folderIndex by remember { mutableIntStateOf(0) }
    var folderVisible by remember { mutableStateOf(false) }
    var spotlight by remember { mutableStateOf(false) }
    var control by remember { mutableStateOf(false) }
    val pageCount = home.pages.size.coerceAtLeast(1) + 2
    val pager = rememberPagerState(initialPage = 1) { pageCount }

    val open: OpenApp = { app, r ->
        val options = ActivityOptions.makeClipRevealAnimation(view, r.left, r.top, r.width(), r.height())
        vm.repo.launch(app, AndroidRect(r), options.toBundle())
        spotlight = false
        folderVisible = false
    }

    fun menuFor(app: AppInfo, inDock: Boolean): AppMenu {
        val dockItem: Pair<String, () -> Unit> = if (inDock) {
            "Keluarkan dari Dock" to {
                vm.save(home.copy(dock = home.dock - app.key, pages = append(home.pages, Entry.App(app.key))))
            }
        } else {
            "Tambah ke Dock" to {
                vm.save(HomeLayout(without(home.pages, app.key), home.dock + app.key))
            }
        }
        return listOfNotNull(
            "Edit Layar Utama" to { editing = true },
            dockItem.takeIf { inDock || home.dock.size < 4 },
            "Info Aplikasi" to { vm.repo.details(app) },
            "Sembunyikan" to { vm.hide(app.key) },
            "Hapus Instalan" to { vm.repo.uninstall(app) },
        )
    }

    // Tombol Home ditekan saat launcher sudah terbuka.
    LaunchedEffect(homeSignal) {
        if (homeSignal > 0) {
            editing = false
            folderVisible = false
            spotlight = false
            control = false
            pager.animateScrollToPage(1)
        }
    }

    BackHandler {
        when {
            control -> control = false
            spotlight -> spotlight = false
            folderVisible -> folderVisible = false
            editing -> editing = false
            else -> scope.launch { pager.animateScrollToPage(1) }
        }
        Unit
    }

    // Animasi "menutup aplikasi" saat kembali ke layar utama.
    val appear = remember { Animatable(1f) }
    LifecycleResumeEffect(Unit) {
        scope.launch {
            appear.snapTo(1.1f)
            appear.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 300f))
        }
        vm.refresh()
        onPauseOrDispose { }
    }

    val covered = spotlight || folderVisible || control

    Box(Modifier.fillMaxSize()) {
        Wallpaper(cfg, Modifier.fillMaxSize().blur(if (covered) 28.dp else 0.dp))

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .graphicsLayer {
                    scaleX = appear.value
                    scaleY = appear.value
                },
        ) {
            if (editing) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                    Button(onClick = { editing = false }) { Text("Selesai") }
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                when (page) {
                    0 -> TodayView(weather)
                    pageCount - 1 -> AppLibrary(visibleApps, icons, open) { menuFor(it, false) }
                    else -> {
                        val index = page - 1
                        HomePage(
                            pageIndex = index,
                            entries = home.pages.getOrElse(index) { emptyList() },
                            byKey = byKey,
                            icons = icons,
                            editing = editing,
                            onOpen = open,
                            onFolder = {
                                folderPage = index
                                folderIndex = it
                                folderVisible = true
                            },
                            menu = { menuFor(it, false) },
                            onDrop = { from, x, y, w, h ->
                                val (next, target) = drop(home, index, from, x, y, w, h)
                                vm.save(next)
                                if (target != index) scope.launch { pager.animateScrollToPage(target + 1) }
                            },
                            widgets = { WidgetGrid(weather, it) },
                            modifier = Modifier.pointerInput(editing, cfg.controlCenter) {
                                if (!editing) {
                                    var total = 0f
                                    var startX = 0f
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            total = 0f
                                            startX = it.x
                                        },
                                        onDragEnd = {
                                            if (total > 90.dp.toPx()) {
                                                val right = startX > size.width * 0.66f && cfg.controlCenter
                                                control = right
                                                spotlight = !right
                                            }
                                        },
                                        onVerticalDrag = { change, amount ->
                                            change.consume()
                                            total += amount
                                        },
                                    )
                                }
                            },
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.Center) {
                repeat(pageCount) { i ->
                    Box(
                        Modifier
                            .padding(3.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (pager.currentPage == i) 1f else 0.4f)),
                    )
                }
            }

            AnimatedVisibility(pager.currentPage in 1..pageCount - 2) {
                Row(
                    Modifier
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(32.dp))
                        .background(Color.White.copy(alpha = 0.22f))
                        .padding(vertical = 14.dp)
                        .heightIn(min = 60.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    home.dock.mapNotNull { byKey[it] }.forEach { app ->
                        AppIcon(
                            app = app,
                            icon = icons[app.key],
                            size = 60.dp,
                            showLabel = false,
                            onOpen = open,
                            menu = menuFor(app, true),
                        )
                    }
                }
            }
        }

        val folder = home.pages.getOrNull(folderPage)?.getOrNull(folderIndex) as? Entry.Folder
        val origin = TransformOrigin(
            ((folderIndex % 4) + 0.5f) / 4f,
            (((folderIndex / 4) + (if (folderPage == 0) 2 else 0) + 0.5f) / 6f).coerceIn(0f, 1f),
        )
        AnimatedVisibility(
            visible = folderVisible,
            enter = scaleIn(spring(dampingRatio = 0.75f, stiffness = 400f), 0.3f, origin) + fadeIn(),
            exit = scaleOut(targetScale = 0.3f, transformOrigin = origin) + fadeOut(),
        ) {
            if (folder != null) {
                FolderPanel(
                    folder = folder,
                    byKey = byKey,
                    icons = icons,
                    onOpen = open,
                    onRename = { name ->
                        if (name != folder.name) vm.save(renameFolder(home, folderPage, folderIndex, name))
                    },
                    onRemove = { key ->
                        folderVisible = false
                        vm.save(home.copy(pages = append(without(home.pages, key), Entry.App(key))))
                    },
                    onClose = { folderVisible = false },
                )
            }
        }

        AnimatedVisibility(
            visible = spotlight,
            enter = fadeIn() + slideInVertically { -it / 6 },
            exit = fadeOut(),
        ) {
            Spotlight(visibleApps, icons, open) { spotlight = false }
        }

        if (control) {
            ControlCenter(theme = cfg.theme, onClose = { control = false }, onToggleDark = { vm.toggleDark() })
        }
    }
}

@Composable
private fun rememberJiggle(): State<Float> {
    val transition = rememberInfiniteTransition(label = "jiggle")
    return transition.animateFloat(
        initialValue = -1.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(tween(130), RepeatMode.Reverse),
        label = "angle",
    )
}

@Composable
private fun HomePage(
    pageIndex: Int,
    entries: List<Entry>,
    byKey: Map<String, AppInfo>,
    icons: Map<String, ImageBitmap>,
    editing: Boolean,
    onOpen: OpenApp,
    onFolder: (Int) -> Unit,
    menu: (AppInfo) -> AppMenu,
    onDrop: (Int, Float, Float, Float, Float) -> Unit,
    widgets: @Composable (Modifier) -> Unit,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        val cellWidth = maxWidth / 4
        val cellHeight = maxHeight / 6
        val iconSize = minOf(cellWidth * 0.68f, cellHeight * 0.62f, 66.dp)
        val widthPx = with(LocalDensity.current) { cellWidth.toPx() }
        val heightPx = with(LocalDensity.current) { cellHeight.toPx() }
        val jiggle = if (editing) rememberJiggle() else null
        val topRows = if (pageIndex == 0) 2 else 0

        if (pageIndex == 0) widgets(Modifier.fillMaxWidth().height(cellHeight * 2))

        entries.forEachIndexed { index, entry ->
            val column = index % 4
            val row = index / 4 + topRows
            key(if (entry is Entry.App) entry.key else "folder$index") {
                var drag by remember { mutableStateOf(Offset.Zero) }
                var dragging by remember { mutableStateOf(false) }
                val currentDrop by rememberUpdatedState(onDrop)
                Box(
                    Modifier
                        .zIndex(if (dragging) 1f else 0f)
                        .offset(cellWidth * column, cellHeight * row)
                        .size(cellWidth, cellHeight)
                        .offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }
                        .then(
                            if (editing) {
                                Modifier.pointerInput(index, entries) {
                                    detectDragGestures(
                                        onDragStart = { dragging = true },
                                        onDragEnd = {
                                            dragging = false
                                            val x = (column + 0.5f) * widthPx + drag.x
                                            val y = (row + 0.5f) * heightPx + drag.y
                                            drag = Offset.Zero
                                            currentDrop(index, x, y, widthPx, heightPx)
                                        },
                                        onDragCancel = {
                                            dragging = false
                                            drag = Offset.Zero
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            drag += amount
                                        },
                                    )
                                }
                            } else {
                                Modifier
                            },
                        )
                        .graphicsLayer { rotationZ = jiggle?.value ?: 0f },
                    contentAlignment = Alignment.Center,
                ) {
                    when (entry) {
                        is Entry.App -> {
                            val app = byKey[entry.key]
                            if (app != null) {
                                AppIcon(
                                    app = app,
                                    icon = icons[app.key],
                                    size = iconSize,
                                    showLabel = true,
                                    onOpen = { a, r -> if (!editing) onOpen(a, r) },
                                    menu = if (editing) emptyList() else menu(app),
                                )
                            }
                        }
                        is Entry.Folder -> FolderIcon(entry, icons, iconSize) { onFolder(index) }
                    }
                }
            }
        }
    }
}

@Composable
fun IconImage(icon: ImageBitmap?, modifier: Modifier) {
    val shape = RoundedCornerShape(23)
    if (icon != null) {
        Image(icon, null, modifier.clip(shape))
    } else {
        Box(modifier.clip(shape).background(Color.Gray))
    }
}

@Composable
fun AppIcon(
    app: AppInfo,
    icon: ImageBitmap?,
    size: Dp,
    showLabel: Boolean,
    onOpen: OpenApp,
    menu: AppMenu,
) {
    var expanded by remember { mutableStateOf(false) }
    val bounds = remember { AndroidRect() }
    val longClick: (() -> Unit)? = if (menu.isEmpty()) null else { { expanded = true } }
    Box {
        Column(
            Modifier.springClick(onLongClick = longClick) { onOpen(app, bounds) },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconImage(
                icon,
                Modifier.size(size).onGloballyPositioned { coordinates ->
                    val b = coordinates.boundsInWindow()
                    bounds.set(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
                },
            )
            if (showLabel) {
                Text(
                    app.label,
                    color = Color.White,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(size + 16.dp),
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            menu.forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        action()
                    },
                )
            }
        }
    }
}

@Composable
private fun FolderIcon(folder: Entry.Folder, icons: Map<String, ImageBitmap>, size: Dp, onClick: () -> Unit) {
    Column(Modifier.springClick(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier
                .size(size)
                .clip(RoundedCornerShape(23))
                .background(Color.White.copy(alpha = 0.28f))
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            folder.keys.take(9).chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    row.forEach { IconImage(icons[it], Modifier.size((size - 16.dp) / 3)) }
                }
            }
        }
        Text(folder.name, color = Color.White, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun FolderPanel(
    folder: Entry.Folder,
    byKey: Map<String, AppInfo>,
    icons: Map<String, ImageBitmap>,
    onOpen: OpenApp,
    onRename: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClose: () -> Unit,
) {
    var name by remember { mutableStateOf(folder.name) }
    val rename by rememberUpdatedState(onRename)
    DisposableEffect(Unit) { onDispose { if (name.isNotBlank()) rename(name) } }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 28.sp, textAlign = TextAlign.Center),
                cursorBrush = SolidColor(Color.White),
                modifier = Modifier.padding(16.dp),
            )
            Column(
                Modifier
                    .clip(RoundedCornerShape(32.dp))
                    .background(Color.White.copy(alpha = 0.22f))
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(14.dp)
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                folder.keys.mapNotNull { byKey[it] }.chunked(3).forEach { row ->
                    Row {
                        row.forEach { app ->
                            Box(Modifier.width(92.dp).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                AppIcon(
                                    app = app,
                                    icon = icons[app.key],
                                    size = 62.dp,
                                    showLabel = true,
                                    onOpen = onOpen,
                                    menu = listOf("Keluarkan dari folder" to { onRemove(app.key) }),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
