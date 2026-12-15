package com.xingkong3027.zhendu

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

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

internal data class GalleryVideo(val uri: Uri, val name: String, val duration: Long, val time: Long,
                                 val modified: Long, val folder: String, val folderName: String, val path: String)
internal data class GalleryAlbum(val key: String, val videos: List<GalleryVideo>) {
    val cover get() = videos.first()
    val name get() = cover.folderName
}
internal data class GalleryLibrary(val videos: List<GalleryVideo>, val albums: List<GalleryAlbum>) {
    val byUri = videos.associateBy { it.uri.toString() }
}

internal val galleryCollection: Uri get() = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

internal fun gallerySortTime(takenMillis: Long, modifiedMillis: Long, addedMillis: Long): Long =
    takenMillis.takeIf { it > 0 }
        ?: modifiedMillis.takeIf { it > 0 }
        ?: addedMillis.coerceAtLeast(0)

internal suspend fun queryGallery(resolver: ContentResolver): GalleryLibrary = galleryIo { signal ->
    val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DURATION, MediaStore.Video.Media.DATE_TAKEN, MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.DATE_MODIFIED, MediaStore.Video.Media.BUCKET_ID, MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        MediaStore.Video.Media.VOLUME_NAME, MediaStore.Video.Media.RELATIVE_PATH)
    val videos = buildList {
        val cursor = resolver.query(galleryCollection, columns, "${MediaStore.Video.Media.IS_PENDING}=0", null, null, signal)
        checkNotNull(cursor).use {
            while (it.moveToNext()) {
                signal.throwIfCanceled()
                val volume = it.getString(8) ?: MediaStore.VOLUME_EXTERNAL
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.getContentUri(volume), it.getLong(0))
                val path = it.getString(9).orEmpty().trimEnd('/')
                val folder = "$volume:${path.ifEmpty { it.getString(6).orEmpty() }}"
                val modified = it.getLong(5) * 1000
                // A migration can give many older clips the same date added.
                val date = gallerySortTime(it.getLong(3), modified, it.getLong(4) * 1000)
                add(GalleryVideo(uri, it.getString(1).orEmpty(), it.getLong(2), date, modified, folder,
                    it.getString(7).orEmpty().ifBlank { path.substringAfterLast('/') }, path))
            }
        }
    }.sortedWith(compareByDescending<GalleryVideo> { it.time }.thenBy { it.uri.toString() })
    GalleryLibrary(videos, videos.groupBy { it.folder }.map { (key, items) -> GalleryAlbum(key, items) })
}

internal suspend fun loadGalleryThumbnail(resolver: ContentResolver, uri: Uri, pixels: Int) =
    galleryIo { signal -> resolver.loadThumbnail(uri, Size(pixels, pixels), signal) }

private suspend fun <T> galleryIo(operation: (CancellationSignal) -> T): T = withContext(Dispatchers.IO) {
    suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        continuation.resumeWith(runCatching { operation(signal) })
    }
}
