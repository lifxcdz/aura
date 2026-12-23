package id.aura.experience.system

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dagger.hilt.android.AndroidEntryPoint
import id.aura.experience.data.Config
import id.aura.experience.data.Prefs
import id.aura.experience.lock.LockActivity
import id.aura.experience.ui.AuraTheme
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Compose di luar Activity membutuhkan pemilik siklus hidup sendiri. */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    fun start() {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun stop() {
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

/**
 * Menampilkan Dynamic Island dan Control Center. Layanan aksesibilitas dipilih karena
 * hanya jenis jendela ini yang bisa digambar di atas status bar. Isi layar tidak dibaca.
 */
@AndroidEntryPoint
class OverlayService : AccessibilityService() {
    @Inject
    lateinit var prefs: Prefs

    private var scope: CoroutineScope? = null
    private var owner: OverlayOwner? = null
    private var config by mutableStateOf(Config())
    private var island: View? = null
    private var islandY = -1
    private var strip: View? = null
    private var center: View? = null
    private var screenReceiver: BroadcastReceiver? = null

    private val windows: WindowManager get() = getSystemService(WindowManager::class.java)

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        owner = OverlayOwner().also { it.start() }
        val main = MainScope()
        scope = main
        main.launch {
            prefs.config.collect {
                config = it
                sync()
            }
        }
        main.launch {
            SystemHub.timerEnd.collectLatest { end ->
                if (end > 0) {
                    delay(end - System.currentTimeMillis())
                    ring()
                }
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                hideCenter()
                if (config.lockScreen) showLock()
            }
        }
        ContextCompat.registerReceiver(
            this, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenReceiver = receiver
    }

    private fun ring() {
        getSystemService(Vibrator::class.java)?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 500, 300, 500, 300, 500), -1),
        )
        SystemHub.posted.tryEmit(
            Notice("timer", packageName, "Timer", "Timer selesai", "", null, null, emptyList(), false, false,
                System.currentTimeMillis()),
        )
        SystemHub.timerEnd.value = 0
    }

    private fun showLock() {
        // Jangan menutupi layar saat ada panggilan.
        if (getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL) return
        open(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    private fun sync() {
        if (config.island) {
            showIsland()
        } else {
            remove(island)
            island = null
        }
        if (config.controlCenter) {
            showStrip()
        } else {
            remove(strip)
            strip = null
            hideCenter()
        }
    }

    private fun params(width: Int, height: Int) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }

    private fun compose(content: @Composable () -> Unit): ComposeView {
        val view = ComposeView(this)
        val current = owner!!
        view.setViewTreeLifecycleOwner(current)
        view.setViewTreeViewModelStoreOwner(current)
        view.setViewTreeSavedStateRegistryOwner(current)
        view.setContent { AuraTheme(2, content) }
        return view
    }

    private fun showIsland() {
        val y = dp(config.islandY)
        val existing = island
        if (existing != null) {
            if (y != islandY) {
                val layout = existing.layoutParams as WindowManager.LayoutParams
                layout.y = y
                windows.updateViewLayout(existing, layout)
                islandY = y
            }
            return
        }
        val view = compose { Island(config) }
        val layout = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        layout.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        layout.y = y
        windows.addView(view, layout)
        island = view
        islandY = y
    }

    /** Area tak terlihat di kanan atas: geser ke bawah untuk membuka Control Center. */
    @SuppressLint("ClickableViewAccessibility")
    private fun showStrip() {
        if (strip != null) return
        val view = View(this)
        var startY = 0f
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> startY = event.rawY
                MotionEvent.ACTION_MOVE -> if (event.rawY - startY > dp(24)) showCenter()
            }
            true
        }
        val layout = params(resources.displayMetrics.widthPixels / 3, dp(32))
        layout.gravity = Gravity.TOP or Gravity.END
        windows.addView(view, layout)
        strip = view
    }

    fun showCenter() {
        if (center != null) return
        val view = compose {
            ControlCenter(
                theme = config.theme,
                onClose = { hideCenter() },
                onToggleDark = {
                    scope?.launch { prefs.update { it.copy(theme = if (it.theme == 2) 1 else 2) } }
                },
            )
        }
        val layout = params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        if (Build.VERSION.SDK_INT >= 31) {
            layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            layout.blurBehindRadius = 80
        }
        windows.addView(view, layout)
        center = view
    }

    fun hideCenter() {
        remove(center)
        center = null
    }

    private fun remove(view: View?) {
        if (view != null) runCatching { windows.removeView(view) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        remove(island)
        remove(strip)
        remove(center)
        island = null
        strip = null
        center = null
        screenReceiver?.let { unregisterReceiver(it) }
        screenReceiver = null
        scope?.cancel()
        owner?.stop()
        super.onDestroy()
    }

    companion object {
        var instance: OverlayService? = null
    }
}
