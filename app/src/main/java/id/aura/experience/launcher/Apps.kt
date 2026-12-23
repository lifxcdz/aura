package id.aura.experience.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.provider.MediaStore
import android.util.Xml
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

data class AppInfo(val key: String, val label: String, val component: ComponentName, val category: String)

/** Membaca icon pack berformat appfilter.xml (standar ADW / Nova). */
private class IconPack(context: Context, private val packageName: String) {
    private val resources: Resources = context.packageManager.getResourcesForApplication(packageName)
    private val map = HashMap<String, String>()

    init {
        val id = resources.getIdentifier("appfilter", "xml", packageName)
        if (id != 0) {
            read(resources.getXml(id))
        } else {
            resources.assets.open("appfilter.xml").use { stream ->
                val parser = Xml.newPullParser()
                parser.setInput(stream, "utf-8")
                read(parser)
            }
        }
    }

    private fun read(parser: XmlPullParser) {
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "item") {
                val component = parser.getAttributeValue(null, "component")
                val drawable = parser.getAttributeValue(null, "drawable")
                if (component != null && drawable != null) {
                    map[component.removePrefix("ComponentInfo{").removeSuffix("}")] = drawable
                }
            }
            event = parser.next()
        }
    }

    fun icon(component: ComponentName): Drawable? {
        val name = map[component.flattenToString()] ?: return null
        val id = resources.getIdentifier(name, "drawable", packageName)
        return if (id != 0) resources.getDrawable(id, null) else null
    }
}

private const val ICON_SIZE = 144

private fun squareIcon(drawable: Drawable): Bitmap {
    val out = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    if (drawable is AdaptiveIconDrawable) {
        val inset = ICON_SIZE / 4
        listOfNotNull(drawable.background, drawable.foreground).forEach {
            it.setBounds(-inset, -inset, ICON_SIZE + inset, ICON_SIZE + inset)
            it.draw(canvas)
        }
    } else {
        canvas.drawColor(Color.WHITE)
        drawable.setBounds(14, 14, ICON_SIZE - 14, ICON_SIZE - 14)
        drawable.draw(canvas)
    }
    return out
}

private fun categoryOf(info: ApplicationInfo): String {
    val name = info.packageName.lowercase()
    fun has(vararg words: String) = words.any { name.contains(it) }
    return when {
        has("bank", "wallet", "id.dana", "ovo.id", "bca", "brimo", "finance") -> "Keuangan"
        has("shop", "tokopedia", "lazada", "bukalapak") -> "Belanja"
        has("whatsapp", "telegram", "instagram", "facebook", "twitter", "tiktok", "messag", "discord", "chat") -> "Sosial"
        info.category == ApplicationInfo.CATEGORY_GAME -> "Game"
        info.category == ApplicationInfo.CATEGORY_SOCIAL -> "Sosial"
        info.category == ApplicationInfo.CATEGORY_AUDIO || info.category == ApplicationInfo.CATEGORY_VIDEO ||
            has("youtube", "music", "spotify", "netflix") -> "Hiburan"
        info.category == ApplicationInfo.CATEGORY_IMAGE || has("camera", "gallery", "photo") -> "Foto & Video"
        info.category == ApplicationInfo.CATEGORY_MAPS || has("maps", "gojek", "grab", "travel") -> "Perjalanan"
        info.category == ApplicationInfo.CATEGORY_PRODUCTIVITY ||
            has("docs", "office", "mail", "calendar", "drive", "note") -> "Produktivitas"
        info.category == ApplicationInfo.CATEGORY_NEWS -> "Berita"
        info.flags and ApplicationInfo.FLAG_SYSTEM != 0 -> "Utilitas"
        else -> "Lainnya"
    }
}

@Singleton
class AppsRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val appState = MutableStateFlow<List<AppInfo>>(emptyList())
    private val iconState = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val apps: StateFlow<List<AppInfo>> = appState
    val icons: StateFlow<Map<String, ImageBitmap>> = iconState

    suspend fun reload(iconPack: String): Unit = withContext(Dispatchers.IO) {
        val pack = if (iconPack.isBlank()) null else runCatching { IconPack(context, iconPack) }.getOrNull()
        val icons = HashMap<String, ImageBitmap>()
        val list = launcherApps.getActivityList(null, Process.myUserHandle()).map { activity ->
            val component = activity.componentName
            val key = component.flattenToString()
            runCatching {
                val custom = pack?.icon(component)
                val bitmap = custom?.toBitmap(ICON_SIZE, ICON_SIZE) ?: squareIcon(activity.getIcon(0))
                icons[key] = bitmap.asImageBitmap()
            }
            AppInfo(key, activity.label.toString(), component, categoryOf(activity.applicationInfo))
        }.sortedBy { it.label.lowercase() }
        iconState.value = icons
        appState.value = list
    }

    fun launch(app: AppInfo, bounds: Rect?, options: Bundle?) {
        runCatching { launcherApps.startMainActivity(app.component, Process.myUserHandle(), bounds, options) }
    }

    fun details(app: AppInfo) {
        runCatching { launcherApps.startAppDetailsActivity(app.component, Process.myUserHandle(), null, null) }
    }

    fun uninstall(app: AppInfo) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.component.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun iconPacks(): List<Pair<String, String>> {
        val manager = context.packageManager
        return listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME")
            .flatMap { manager.queryIntentActivities(Intent(it), 0) }
            .map { it.activityInfo.packageName to it.loadLabel(manager).toString() }
            .distinctBy { it.first }
    }

    fun watch(onChange: () -> Unit): LauncherApps.Callback {
        val callback = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String?, user: UserHandle?) = onChange()
            override fun onPackageAdded(packageName: String?, user: UserHandle?) = onChange()
            override fun onPackageChanged(packageName: String?, user: UserHandle?) = onChange()
            override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) =
                onChange()
            override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) =
                onChange()
        }
        launcherApps.registerCallback(callback)
        return callback
    }

    fun unwatch(callback: LauncherApps.Callback) = launcherApps.unregisterCallback(callback)

    /** Aplikasi bawaan untuk Dock: telepon, pesan, browser, kamera. */
    fun defaultDock(list: List<AppInfo>): List<String> {
        val intents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        )
        return intents.mapNotNull { intent ->
            val pkg = context.packageManager
                .resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            list.firstOrNull { it.component.packageName == pkg }?.key
        }
    }
}

sealed interface Entry {
    data class App(val key: String) : Entry
    data class Folder(val name: String, val keys: List<String>) : Entry
}

/** 4 kolom x 6 baris; halaman pertama memakai 2 baris untuk widget. */
fun capacity(page: Int): Int = if (page == 0) 16 else 24

data class HomeLayout(val pages: List<List<Entry>> = emptyList(), val dock: List<String> = emptyList()) {
    fun toJson(): String {
        val pageArray = JSONArray()
        pages.forEach { page ->
            val array = JSONArray()
            page.forEach { entry ->
                val item = JSONObject()
                when (entry) {
                    is Entry.App -> item.put("a", entry.key)
                    is Entry.Folder -> item.put("f", entry.name).put("k", JSONArray(entry.keys))
                }
                array.put(item)
            }
            pageArray.put(array)
        }
        return JSONObject().put("pages", pageArray).put("dock", JSONArray(dock)).toString()
    }

    companion object {
        private fun strings(array: JSONArray) = List(array.length()) { array.getString(it) }

        fun parse(text: String): HomeLayout? = runCatching {
            val root = JSONObject(text)
            val pageArray = root.getJSONArray("pages")
            val pages = List(pageArray.length()) { p ->
                val array = pageArray.getJSONArray(p)
                List<Entry>(array.length()) { i ->
                    val item = array.getJSONObject(i)
                    if (item.has("a")) {
                        Entry.App(item.getString("a"))
                    } else {
                        Entry.Folder(item.getString("f"), strings(item.getJSONArray("k")))
                    }
                }
            }
            HomeLayout(pages, strings(root.getJSONArray("dock")))
        }.getOrNull()
    }
}

/** Memindahkan kelebihan isi halaman ke halaman berikutnya dan membuang halaman kosong. */
fun normalize(layout: HomeLayout): HomeLayout {
    val pages = layout.pages.filter { it.isNotEmpty() }.map { it.toMutableList() }.toMutableList()
    var index = 0
    while (index < pages.size) {
        while (pages[index].size > capacity(index)) {
            if (index + 1 == pages.size) pages.add(mutableListOf())
            pages[index + 1].add(0, pages[index].removeAt(pages[index].lastIndex))
        }
        index++
    }
    return layout.copy(pages = pages)
}

/** Menyamakan tata letak tersimpan dengan aplikasi yang terpasang. */
fun reconcile(saved: HomeLayout?, apps: List<AppInfo>, defaults: List<String>): HomeLayout {
    val installed = apps.map { it.key }.toSet()
    if (saved == null) {
        val dock = defaults.filter { it in installed }.distinct().take(4)
        val rest: List<Entry> = apps.filter { it.key !in dock }.map { Entry.App(it.key) }
        return normalize(HomeLayout(listOf(rest), dock))
    }
    val dock = saved.dock.filter { it in installed }
    val placed = HashSet<String>(dock)
    val pages: MutableList<List<Entry>> = saved.pages.map { page ->
        page.mapNotNull { entry ->
            when (entry) {
                is Entry.App -> if (entry.key in installed && placed.add(entry.key)) entry else null
                is Entry.Folder -> {
                    val keys = entry.keys.filter { it in installed && placed.add(it) }
                    if (keys.isEmpty()) null else entry.copy(keys = keys)
                }
            }
        }
    }.toMutableList()
    val fresh: List<Entry> = apps.filter { it.key !in placed }.map { Entry.App(it.key) }
    if (fresh.isNotEmpty()) {
        if (pages.isEmpty()) pages.add(fresh) else pages[pages.lastIndex] = pages.last() + fresh
    }
    return normalize(HomeLayout(pages, dock))
}
