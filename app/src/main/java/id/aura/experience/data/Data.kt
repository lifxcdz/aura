package id.aura.experience.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class Config(
    val theme: Int = 0,
    val haptics: Boolean = true,
    val wallpaper: Int = 0,
    val wallpaperFile: String = "",
    val iconPack: String = "",
    val hiddenApps: Set<String> = emptySet(),
    val layout: String = "",
    val island: Boolean = true,
    val islandY: Int = 6,
    val islandWidth: Int = 120,
    val controlCenter: Boolean = true,
    val lockScreen: Boolean = false,
    val lockBlur: Int = 0,
    val lockDepth: String = "",
    val lockShowContent: Boolean = false,
    val clockColor: Int = 0,
    val clockFont: Int = 0,
    val city: String = "",
    val columns: Int = 3,
)

private val Context.dataStore by preferencesDataStore("aura")

private val THEME = intPreferencesKey("theme")
private val HAPTICS = booleanPreferencesKey("haptics")
private val WALLPAPER = intPreferencesKey("wallpaper")
private val WALLPAPER_FILE = stringPreferencesKey("wallpaperFile")
private val ICON_PACK = stringPreferencesKey("iconPack")
private val HIDDEN = stringSetPreferencesKey("hiddenApps")
private val LAYOUT = stringPreferencesKey("layout")
private val ISLAND = booleanPreferencesKey("island")
private val ISLAND_Y = intPreferencesKey("islandY")
private val ISLAND_WIDTH = intPreferencesKey("islandWidth")
private val CONTROL = booleanPreferencesKey("controlCenter")
private val LOCK = booleanPreferencesKey("lockScreen")
private val LOCK_BLUR = intPreferencesKey("lockBlur")
private val LOCK_DEPTH = stringPreferencesKey("lockDepth")
private val LOCK_CONTENT = booleanPreferencesKey("lockShowContent")
private val CLOCK_COLOR = intPreferencesKey("clockColor")
private val CLOCK_FONT = intPreferencesKey("clockFont")
private val CITY = stringPreferencesKey("city")
private val COLUMNS = intPreferencesKey("columns")

private fun Preferences.toConfig(): Config {
    val d = Config()
    return Config(
        theme = this[THEME] ?: d.theme,
        haptics = this[HAPTICS] ?: d.haptics,
        wallpaper = this[WALLPAPER] ?: d.wallpaper,
        wallpaperFile = this[WALLPAPER_FILE] ?: d.wallpaperFile,
        iconPack = this[ICON_PACK] ?: d.iconPack,
        hiddenApps = this[HIDDEN] ?: d.hiddenApps,
        layout = this[LAYOUT] ?: d.layout,
        island = this[ISLAND] ?: d.island,
        islandY = this[ISLAND_Y] ?: d.islandY,
        islandWidth = this[ISLAND_WIDTH] ?: d.islandWidth,
        controlCenter = this[CONTROL] ?: d.controlCenter,
        lockScreen = this[LOCK] ?: d.lockScreen,
        lockBlur = this[LOCK_BLUR] ?: d.lockBlur,
        lockDepth = this[LOCK_DEPTH] ?: d.lockDepth,
        lockShowContent = this[LOCK_CONTENT] ?: d.lockShowContent,
        clockColor = this[CLOCK_COLOR] ?: d.clockColor,
        clockFont = this[CLOCK_FONT] ?: d.clockFont,
        city = this[CITY] ?: d.city,
        columns = this[COLUMNS] ?: d.columns,
    )
}

private fun MutablePreferences.write(c: Config) {
    this[THEME] = c.theme
    this[HAPTICS] = c.haptics
    this[WALLPAPER] = c.wallpaper
    this[WALLPAPER_FILE] = c.wallpaperFile
    this[ICON_PACK] = c.iconPack
    this[HIDDEN] = c.hiddenApps
    this[LAYOUT] = c.layout
    this[ISLAND] = c.island
    this[ISLAND_Y] = c.islandY
    this[ISLAND_WIDTH] = c.islandWidth
    this[CONTROL] = c.controlCenter
    this[LOCK] = c.lockScreen
    this[LOCK_BLUR] = c.lockBlur
    this[LOCK_DEPTH] = c.lockDepth
    this[LOCK_CONTENT] = c.lockShowContent
    this[CLOCK_COLOR] = c.clockColor
    this[CLOCK_FONT] = c.clockFont
    this[CITY] = c.city
    this[COLUMNS] = c.columns
}

@Singleton
class Prefs @Inject constructor(@ApplicationContext private val context: Context) {
    val config: Flow<Config> = context.dataStore.data.map { it.toConfig() }

    suspend fun update(change: (Config) -> Config) {
        context.dataStore.edit { it.write(change(it.toConfig())) }
    }
}

@Entity(tableName = "flags")
data class MediaFlag(
    @PrimaryKey val mediaId: Long,
    val favorite: Boolean = false,
    val hidden: Boolean = false,
    val trashedAt: Long = 0,
    val keyPhotoPath: String? = null,
    val loopMode: Int = 0,
)

@Entity(tableName = "scans")
data class MediaScan(
    @PrimaryKey val mediaId: Long,
    val modified: Long,
    val motionOffset: Long = 0,
    val motionLength: Long = 0,
    val selfie: Boolean = false,
)

@Dao
interface MediaDao {
    @Query("SELECT * FROM flags")
    fun flags(): Flow<List<MediaFlag>>

    @Query("SELECT * FROM flags WHERE mediaId = :id")
    suspend fun flag(id: Long): MediaFlag?

    @Upsert
    suspend fun save(flag: MediaFlag)

    @Query("SELECT * FROM scans")
    fun scans(): Flow<List<MediaScan>>

    @Query("SELECT * FROM scans")
    suspend fun scansNow(): List<MediaScan>

    @Upsert
    suspend fun saveScans(scans: List<MediaScan>)
}

@Database(entities = [MediaFlag::class, MediaScan::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun media(): MediaDao
}

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "aura.db").build()

    @Provides
    fun mediaDao(database: AppDatabase): MediaDao = database.media()
}
