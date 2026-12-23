package id.aura.experience.gallery

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.BaseColumns
import android.provider.MediaStore
import android.util.Size
import androidx.core.graphics.drawable.toDrawable
import androidx.exifinterface.media.ExifInterface
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.Options
import dagger.hilt.android.qualifiers.ApplicationContext
import id.aura.experience.data.MediaDao
import id.aura.experience.data.MediaFlag
import id.aura.experience.data.MediaScan
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

data class Thumb(val uri: Uri, val modified: Long)

class ThumbKeyer : Keyer<Thumb> {
    override fun key(data: Thumb, options: Options): String = "${data.uri}:${data.modified}"
}

class ThumbFetcher(private val data: Thumb, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val bitmap = options.context.contentResolver.loadThumbnail(data.uri, Size(384, 384), null)
        return DrawableResult(
            drawable = bitmap.toDrawable(options.context.resources),
            isSampled = true,
            dataSource = DataSource.DISK,
        )
    }

    class Factory : Fetcher.Factory<Thumb> {
        override fun create(data: Thumb, options: Options, imageLoader: ImageLoader): Fetcher =
            ThumbFetcher(data, options)
    }
}

data class Media(
    val id: Long,
    val uri: Uri,
    val name: String,
    val date: Long,
    val modified: Long,
    val size: Long,
    val width: Int,
    val height: Int,
    val duration: Long,
    val mime: String,
    val album: String,
    val path: String,
    val isVideo: Boolean,
    val systemTrashed: Boolean = false,
    val favorite: Boolean = false,
    val hidden: Boolean = false,
    val appTrashed: Boolean = false,
    val motionOffset: Long = 0,
    val motionLength: Long = 0,
    val pairedVideo: Uri? = null,
    val selfie: Boolean = false,
    val keyPhoto: String? = null,
    val loopMode: Int = 0,
) {
    val trashed: Boolean get() = systemTrashed || appTrashed
    val isScreenshot: Boolean
        get() = !isVideo && (path.contains("screenshot", true) || name.startsWith("Screenshot", true))
    val isLive: Boolean get() = !isVideo && (pairedVideo != null || motionLength > 0)
    val kind: String
        get() = when {
            isVideo -> "Video"
            pairedVideo != null -> "Live Photo (pasangan foto dan video)"
            motionLength > 0 -> "Motion Photo Android"
            isScreenshot -> "Screenshot"
            else -> "Foto"
        }
    val thumbnail: Any get() = keyPhoto?.let { File(it) } ?: Thumb(uri, modified)
}

/** Mencari video MP4 yang benar-benar tertanam di dalam Motion Photo. */
object MotionPhoto {
    private val brands = setOf(
        "mp41", "mp42", "isom", "iso2", "iso4", "iso5", "iso6", "avc1", "msnv", "3gp4", "3gp5", "M4V ",
    )
    private val boxes = setOf(
        "ftyp", "moov", "mdat", "free", "skip", "wide", "udta", "meta", "uuid", "moof", "mfra", "pdin",
    )

    fun detect(resolver: ContentResolver, media: Media): Pair<Long, Long>? {
        if (media.mime !in listOf("image/jpeg", "image/heic", "image/heif")) return null
        return runCatching {
            val descriptor = resolver.openFileDescriptor(media.uri, "r") ?: return null
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { find(it.channel) }
        }.getOrNull()
    }

    private fun find(channel: FileChannel): Pair<Long, Long>? {
        val size = channel.size()
        val head = read(channel, 0, minOf(size, 262_144L).toInt())
        var hinted = head.contains("MotionPhoto") || head.contains("MicroVideo")
        if (!hinted) {
            val from = maxOf(0L, size - 4096)
            val tail = read(channel, from, (size - from).toInt())
            hinted = tail.contains("SEFT") || tail.contains("MotionPhoto_Data")
        }
        if (!hinted) return null

        var position = 8L
        while (position < size) {
            val chunk = read(channel, position, minOf(size - position, 131_072L).toInt())
            var index = chunk.indexOf("ftyp")
            while (index >= 0) {
                val start = position + index - 4
                val brand = index + 4
                if (start > 0 && brand + 4 <= chunk.length && chunk.substring(brand, brand + 4) in brands) {
                    val length = mp4Length(channel, start)
                    if (length > 0) return start to length
                }
                index = chunk.indexOf("ftyp", index + 4)
            }
            if (position + chunk.length >= size) break
            position += (chunk.length - 16).coerceAtLeast(1)
        }
        return null
    }

    private fun mp4Length(channel: FileChannel, start: Long): Long {
        var position = start
        var hasMovie = false
        val header = ByteBuffer.allocate(16)
        while (position + 8 <= channel.size()) {
            header.clear()
            channel.read(header, position)
            if (header.position() < 8) break
            var box = header.getInt(0).toLong() and 0xffffffffL
            val type = String(
                byteArrayOf(header.get(4), header.get(5), header.get(6), header.get(7)),
                Charsets.ISO_8859_1,
            )
            if (type !in boxes) break
            if (box == 1L) {
                if (header.position() < 16) break
                box = header.getLong(8)
            }
            if (box == 0L) box = channel.size() - position
            if (box < 8 || position + box > channel.size()) break
            if (type == "moov") hasMovie = true
            position += box
        }
        return if (hasMovie) position - start else 0
    }

    private fun read(channel: FileChannel, from: Long, length: Int): String {
        val buffer = ByteBuffer.allocate(length)
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, from + buffer.position()) < 0) break
        }
        return String(buffer.array(), 0, buffer.position(), Charsets.ISO_8859_1)
    }

    fun extract(context: Context, media: Media): File? = runCatching {
        val out = File(context.cacheDir, "motion-${media.id}-${media.modified}.mp4")
        if (out.length() != media.motionLength) {
            val descriptor = context.contentResolver.openFileDescriptor(media.uri, "r")!!
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                FileOutputStream(out).use { output ->
                    var done = 0L
                    while (done < media.motionLength) {
                        val copied = input.channel.transferTo(
                            media.motionOffset + done, media.motionLength - done, output.channel,
                        )
                        if (copied <= 0) break
                        done += copied
                    }
                }
            }
        }
        out
    }.getOrNull()
}

@Singleton
class MediaRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: MediaDao,
) {
    private val raw = MutableStateFlow<List<Media>>(emptyList())
    private val scanLock = Mutex()

    val items: Flow<List<Media>> =
        combine(raw, dao.flags(), dao.scans()) { list, flags, scans -> merge(list, flags, scans) }
            .flowOn(Dispatchers.Default)

    suspend fun reload(): Unit = withContext(Dispatchers.IO) {
        val normal = query(video = false, trashed = false) + query(video = true, trashed = false)
        val trashed = if (Build.VERSION.SDK_INT >= 30) {
            query(video = false, trashed = true) + query(video = true, trashed = true)
        } else {
            emptyList()
        }
        raw.value = (normal + trashed).sortedByDescending { it.date }
    }

    private fun query(video: Boolean, trashed: Boolean): List<Media> {
        val collection = if (video) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val columns = arrayListOf(
            BaseColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
        )
        if (video) columns.add(MediaStore.MediaColumns.DURATION)
        val args = Bundle()
        if (trashed && Build.VERSION.SDK_INT >= 30) {
            args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        val result = ArrayList<Media>()
        runCatching {
            context.contentResolver.query(collection, columns.toTypedArray(), args, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val modified = c.getLong(3)
                    result.add(
                        Media(
                            id = id,
                            uri = ContentUris.withAppendedId(collection, id),
                            name = c.getString(1) ?: "",
                            date = c.getLong(2).takeIf { it > 0 } ?: (modified * 1000),
                            modified = modified,
                            size = c.getLong(4),
                            width = c.getInt(5),
                            height = c.getInt(6),
                            mime = c.getString(7) ?: "",
                            album = c.getString(8) ?: "Lainnya",
                            path = c.getString(9) ?: "",
                            duration = if (video) c.getLong(10) else 0L,
                            isVideo = video,
                            systemTrashed = trashed,
                        ),
                    )
                }
            }
        }
        return result
    }

    private fun pairKey(media: Media) = media.path + media.name.substringBeforeLast('.').lowercase()

    private fun merge(list: List<Media>, flags: List<MediaFlag>, scans: List<MediaScan>): List<Media> {
        val flagMap = flags.associateBy { it.mediaId }
        val scanMap = scans.associateBy { it.mediaId }
        val stills = list.filter { !it.isVideo }.associateBy { pairKey(it) }
        val paired = HashMap<Long, Uri>()
        val consumed = HashSet<Long>()
        // Live Photo iPhone: nama dan folder sama, video pendek.
        for (video in list) {
            if (!video.isVideo || video.duration !in 1L..6000L) continue
            val photo = stills[pairKey(video)] ?: continue
            if (photo.systemTrashed != video.systemTrashed) continue
            val heic = photo.name.endsWith(".heic", true) || photo.name.endsWith(".heif", true)
            if (video.name.endsWith(".mov", true) || heic) {
                paired[photo.id] = video.uri
                consumed.add(video.id)
            }
        }
        return list.filter { it.id !in consumed }.map { media ->
            val flag = flagMap[media.id]
            val scan = scanMap[media.id]?.takeIf { it.modified == media.modified }
            media.copy(
                favorite = flag?.favorite == true,
                hidden = flag?.hidden == true,
                appTrashed = (flag?.trashedAt ?: 0L) > 0L,
                keyPhoto = flag?.keyPhotoPath?.takeIf { File(it).exists() },
                loopMode = flag?.loopMode ?: 0,
                motionOffset = scan?.motionOffset ?: 0L,
                motionLength = scan?.motionLength ?: 0L,
                selfie = scan?.selfie == true,
                pairedVideo = paired[media.id],
            )
        }
    }

    /** Memeriksa foto yang belum pernah dipindai; hasilnya disimpan di Room. */
    suspend fun scan(): Unit = scanLock.withLock {
        withContext(Dispatchers.IO) {
            val done = dao.scansNow().associate { it.mediaId to it.modified }
            val pending = raw.value.filter { !it.isVideo && done[it.id] != it.modified }
            for (chunk in pending.chunked(40)) {
                dao.saveScans(chunk.map { inspect(it) })
                yield()
            }
        }
    }

    private fun inspect(media: Media): MediaScan {
        val motion = MotionPhoto.detect(context.contentResolver, media)
        var selfie = media.path.contains("selfie", true) || media.name.contains("selfie", true)
        if (!selfie) {
            runCatching {
                context.contentResolver.openInputStream(media.uri)?.use { stream ->
                    val lens = ExifInterface(stream).getAttribute(ExifInterface.TAG_LENS_MODEL)
                    selfie = lens?.contains("front", true) == true
                }
            }
        }
        return MediaScan(media.id, media.modified, motion?.first ?: 0L, motion?.second ?: 0L, selfie)
    }

    fun allUris(list: List<Media>): List<Uri> = list.flatMap { listOfNotNull(it.uri, it.pairedVideo) }

    private suspend fun edit(list: List<Media>, change: (MediaFlag) -> MediaFlag) {
        for (media in list) dao.save(change(dao.flag(media.id) ?: MediaFlag(media.id)))
    }

    suspend fun setFavorite(list: List<Media>, value: Boolean) = edit(list) { it.copy(favorite = value) }
    suspend fun setHidden(list: List<Media>, value: Boolean) = edit(list) { it.copy(hidden = value) }
    suspend fun setAppTrashed(list: List<Media>, value: Boolean) =
        edit(list) { it.copy(trashedAt = if (value) System.currentTimeMillis() else 0L) }
    suspend fun setKeyPhoto(media: Media, path: String?) = edit(listOf(media)) { it.copy(keyPhotoPath = path) }
    suspend fun setLoop(media: Media, mode: Int) = edit(listOf(media)) { it.copy(loopMode = mode) }

    suspend fun liveSource(media: Media): Uri? {
        if (media.pairedVideo != null) return media.pairedVideo
        if (media.motionLength <= 0) return null
        return withContext(Dispatchers.IO) { MotionPhoto.extract(context, media)?.let { Uri.fromFile(it) } }
    }

    suspend fun saveBitmap(bitmap: Bitmap, name: String): Boolean = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Aura")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            false
        } else {
            runCatching {
                resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it) }
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }.onFailure { resolver.delete(uri, null, null) }.isSuccess
        }
    }
}
