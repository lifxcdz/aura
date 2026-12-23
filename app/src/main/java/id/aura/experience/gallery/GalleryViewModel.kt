package id.aura.experience.gallery

import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import id.aura.experience.data.Config
import id.aura.experience.data.Prefs
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class GalleryViewModel @Inject constructor(
    val repo: MediaRepository,
    prefs: Prefs,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val items: StateFlow<List<Media>> =
        repo.items.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val config: StateFlow<Config> =
        prefs.config.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Config())

    private var observing = false
    private var job: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            reload(500)
        }
    }

    fun start() {
        if (!observing) {
            context.contentResolver.registerContentObserver(
                MediaStore.Files.getContentUri("external"), true, observer,
            )
            observing = true
        }
        reload()
    }

    fun reload(wait: Long = 0) {
        job?.cancel()
        job = viewModelScope.launch {
            delay(wait)
            repo.reload()
            repo.scan()
        }
    }

    override fun onCleared() {
        if (observing) context.contentResolver.unregisterContentObserver(observer)
    }

    fun favorite(list: List<Media>, value: Boolean) {
        viewModelScope.launch { repo.setFavorite(list, value) }
    }

    fun hide(list: List<Media>, value: Boolean) {
        viewModelScope.launch { repo.setHidden(list, value) }
    }

    fun appTrash(list: List<Media>, value: Boolean) {
        viewModelScope.launch { repo.setAppTrashed(list, value) }
    }

    fun loop(media: Media, mode: Int) {
        viewModelScope.launch { repo.setLoop(media, mode) }
    }

    fun keyPhoto(media: Media, frame: Bitmap?) {
        viewModelScope.launch {
            val path = if (frame == null) {
                null
            } else {
                withContext(Dispatchers.IO) {
                    val file = File(context.filesDir, "key-${media.id}-${System.currentTimeMillis()}.jpg")
                    file.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    file.absolutePath
                }
            }
            repo.setKeyPhoto(media, path)
        }
    }

    fun save(bitmap: Bitmap, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = repo.saveBitmap(bitmap, "Aura_${System.currentTimeMillis()}")
            onDone(ok)
            reload()
        }
    }
}
