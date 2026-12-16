package com.xingkong3027.zhendu

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.EmptyCoroutineContext

internal enum class GalleryAccess { None, Selected, All }

internal fun galleryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT == 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

internal fun galleryAccess(context: Context): GalleryAccess {
    fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    return when {
        granted(galleryPermissions().first()) -> GalleryAccess.All
        Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> GalleryAccess.Selected
        else -> GalleryAccess.None
    }
}

@Immutable
internal data class GalleryVideo(val uri: Uri, val name: String, val duration: Long, val time: Long,
                                 val modified: Long, val folder: String, val folderName: String, val path: String,
                                 val added: Long, val bytes: Long, val width: Int, val height: Int) {
    val key: String = uri.toString()
}
internal data class GalleryAlbum(val key: String, val videos: List<GalleryVideo>) {
    val cover get() = videos.first()
    val name get() = cover.folderName
}
internal data class GalleryLibrary(val videos: List<GalleryVideo>, val albums: List<GalleryAlbum>) {
    val byUri = videos.associateBy(GalleryVideo::key)
}

internal val galleryCollection: Uri get() = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

internal class GalleryCatalog(private val context: Context) {
    private val resolver = context.contentResolver
    private val update = MutableStateFlow(0L)
    val revision = update.asStateFlow()
    private val readLock = Mutex()
    private var cached: Pair<Long, GalleryLibrary>? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { update.value++ }
    }

    init {
        resolver.registerContentObserver(galleryCollection, true, observer)
    }

    fun current(access: GalleryAccess): GalleryLibrary? =
        if (access == GalleryAccess.All) cached?.takeIf { it.first == revision.value }?.second else null

    // Called from the editor's main-thread scope. Limited access always starts with a new query.
    suspend fun read(access: GalleryAccess): GalleryLibrary = readLock.withLock {
        val current = revision.value
        if (access == GalleryAccess.All && galleryAccess(context) == GalleryAccess.All) {
            current(access)?.let { return@withLock it }
        } else cached = null

        queryGallery(resolver).also {
            if (access == GalleryAccess.All && galleryAccess(context) == GalleryAccess.All && revision.value == current) {
                cached = current to it
            }
        }
    }

    fun close() = resolver.unregisterContentObserver(observer)
}

internal fun gallerySortTime(takenMillis: Long, modifiedMillis: Long, addedMillis: Long): Long =
    takenMillis.takeIf { it > 0 }
        ?: modifiedMillis.takeIf { it > 0 }
        ?: addedMillis.coerceAtLeast(0)

internal suspend fun queryGallery(resolver: ContentResolver): GalleryLibrary = galleryIo { signal ->
    val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DURATION, MediaStore.Video.Media.DATE_TAKEN, MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.DATE_MODIFIED, MediaStore.Video.Media.BUCKET_ID, MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        MediaStore.Video.Media.VOLUME_NAME, MediaStore.Video.Media.RELATIVE_PATH, MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT)
    val videos = buildList {
        val cursor = resolver.query(galleryCollection, columns, "${MediaStore.Video.Media.IS_PENDING}=0", null,
            "${MediaStore.Video.Media._ID} ASC", signal)
        checkNotNull(cursor).use {
            while (it.moveToNext()) {
                signal.throwIfCanceled()
                val volume = it.getString(8) ?: MediaStore.VOLUME_EXTERNAL
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.getContentUri(volume), it.getLong(0))
                val path = it.getString(9).orEmpty().trimEnd('/')
                val folder = "$volume:${path.ifEmpty { it.getString(6).orEmpty() }}"
                val modified = it.getLong(5) * 1000
                val added = it.getLong(4) * 1000
                // A migration can give many older clips the same date added.
                val date = gallerySortTime(it.getLong(3), modified, added)
                add(GalleryVideo(uri, it.getString(1).orEmpty(), it.getLong(2), date, modified, folder,
                    it.getString(7).orEmpty().ifBlank { path.substringAfterLast('/') }, path, added,
                    it.getLong(10), it.getInt(11), it.getInt(12)))
            }
        }
    }.sortedWith(compareByDescending<GalleryVideo> { it.time }.thenBy(GalleryVideo::key))
    GalleryLibrary(videos, videos.groupBy { it.folder }.map { (key, items) -> GalleryAlbum(key, items) })
}

internal suspend fun loadGalleryThumbnail(resolver: ContentResolver, uri: Uri, pixels: Int) =
    galleryIo { signal -> resolver.loadThumbnail(uri, Size(pixels, pixels), signal) }

private suspend fun <T> galleryIo(operation: (CancellationSignal) -> T): T = withContext(Dispatchers.IO) {
    suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation {
            // Cancellation may contact the media provider over Binder.
            Dispatchers.IO.dispatch(EmptyCoroutineContext) { signal.cancel() }
        }
        continuation.resumeWith(runCatching { operation(signal) })
    }
}
