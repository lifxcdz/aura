package id.aura.experience.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import id.aura.experience.data.Config
import id.aura.experience.data.Prefs
import id.aura.experience.data.WeatherRepository
import id.aura.experience.ui.AuraTheme
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class HomeViewModel @Inject constructor(
    val repo: AppsRepository,
    private val prefs: Prefs,
    val weather: WeatherRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    // null = belum dimuat, supaya tata letak tersimpan tidak tertimpa nilai kosong.
    val config: StateFlow<Config?> = prefs.config.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val layout: StateFlow<HomeLayout?> = combine(prefs.config, repo.apps) { config, apps ->
        if (apps.isEmpty()) {
            null
        } else {
            val visible = apps.filter { it.key !in config.hiddenApps }
            reconcile(HomeLayout.parse(config.layout), visible, repo.defaultDock(visible))
        }
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val callback = repo.watch { reloadApps() }

    init {
        viewModelScope.launch {
            prefs.config.map { it.iconPack }.distinctUntilChanged().collect { repo.reload(it) }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val config = prefs.config.first()
            if (repo.apps.value.isEmpty()) repo.reload(config.iconPack)
            weather.refresh(config.city)
        }
    }

    private fun reloadApps() {
        viewModelScope.launch { repo.reload(prefs.config.first().iconPack) }
    }

    fun save(layout: HomeLayout) {
        viewModelScope.launch { prefs.update { it.copy(layout = normalize(layout).toJson()) } }
    }

    fun hide(key: String) {
        viewModelScope.launch { prefs.update { it.copy(hiddenApps = it.hiddenApps + key) } }
    }

    fun toggleDark() {
        viewModelScope.launch { prefs.update { it.copy(theme = if (it.theme == 2) 1 else 2) } }
    }

    override fun onCleared() = repo.unwatch(callback)
}

@AndroidEntryPoint
class HomeActivity : ComponentActivity() {
    private val home: HomeViewModel by viewModels()
    private val homeSignal = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            AuraTheme(2) { HomeScreen(home, homeSignal.intValue) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        homeSignal.intValue++
    }

    override fun onStart() {
        super.onStart()
        home.refresh()
    }
}
