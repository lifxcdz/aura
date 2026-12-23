package id.aura.experience

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import coil.memory.MemoryCache
import dagger.hilt.android.HiltAndroidApp
import id.aura.experience.data.Prefs
import id.aura.experience.gallery.ThumbFetcher
import id.aura.experience.gallery.ThumbKeyer
import id.aura.experience.ui.Haptics
import javax.inject.Inject
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

@HiltAndroidApp
class App : Application(), ImageLoaderFactory {
    @Inject
    lateinit var prefs: Prefs

    override fun onCreate() {
        super.onCreate()
        MainScope().launch { prefs.config.collect { Haptics.enabled = it.haptics } }
    }

    // Thumbnail memakai cache bawaan MediaStore, memori dibatasi agar HP RAM kecil tetap lancar.
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(ThumbKeyer())
            add(ThumbFetcher.Factory())
            add(VideoFrameDecoder.Factory())
        }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.2).build() }
        .crossfade(true)
        .build()
}
