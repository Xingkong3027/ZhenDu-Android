package com.xingkong3027.zhendu

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.util.Base64
import android.util.LruCache
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal class GalleryThumbnails(context: Context, scope: CoroutineScope) {
    private data class Key(val video: GalleryVideo, val pixels: Int)

    private val resolver = context.contentResolver
    private val folder = File(context.cacheDir, "gallery-thumbnails")
    private val memory = object : LruCache<Key, Bitmap>((Runtime.getRuntime().maxMemory() / 12)
        .coerceIn(12L * 1024 * 1024, 32L * 1024 * 1024).toInt()) {
        override fun sizeOf(key: Key, value: Bitmap) = value.allocationByteCount
    }
    private val diskReads = Semaphore(2)
    private val generations = Semaphore(2)
    private val diskWrites = Channel<Pair<File, Bitmap>>(6)

    init {
        scope.launch(Dispatchers.IO) {
            var writesUntilPrune = 1
            for ((file, bitmap) in diskWrites) {
                runCatching { save(file, bitmap) }
                if (--writesUntilPrune == 0) {
                    writesUntilPrune = 32
                    runCatching { prune() }
                }
            }
        }
    }

    fun cached(video: GalleryVideo, pixels: Int): Bitmap? = memory.get(Key(video, pixels))

    suspend fun load(video: GalleryVideo, pixels: Int, prefetch: Boolean = false): Bitmap? {
        val key = Key(video, pixels)
        memory.get(key)?.let { return it }
        val disk = diskReads.withPermit {
            withContext(Dispatchers.IO) {
                val file = diskFile(key)
                file to if (file.isFile) runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() else null
            }
        }
        disk.second?.let {
            memory.put(key, it)
            return it
        }

        if (!prefetch) return generations.withPermit { generate(key, disk.first) }
        // A speculative request may use an idle slot, leaving capacity for visible cells.
        if (generations.availablePermits < 2 || !generations.tryAcquire()) return null
        return try {
            generate(key, disk.first)
        } finally {
            generations.release()
        }
    }

    private suspend fun generate(key: Key, file: File): Bitmap? {
        memory.get(key)?.let { return it }
        val (video, pixels) = key
        val bitmap = try {
            withContext(Dispatchers.IO) {
                val aspect = if (video.width > 0 && video.height > 0)
                    video.width.toDouble() / video.height else 16.0 / 9.0
                // Request enough pixels on the short side for the square center crop.
                val longEdge = (pixels * maxOf(aspect, 1 / aspect).coerceAtMost(3.0)).roundToInt()
                val thumbnail = loadGalleryThumbnail(resolver, video.uri, longEdge)
                val edge = minOf(thumbnail.width, thumbnail.height)
                val outputEdge = minOf(edge, pixels)
                if (thumbnail.width == outputEdge && thumbnail.height == outputEdge) thumbnail
                else {
                    val left = (thumbnail.width - edge) / 2
                    val top = (thumbnail.height - edge) / 2
                    // Preserve the provider's colors and leave upscaling to the view for low-resolution sources.
                    val source = if (thumbnail.config == Bitmap.Config.HARDWARE)
                        thumbnail.copy(Bitmap.Config.ARGB_8888, false) else thumbnail
                    Bitmap.createBitmap(outputEdge, outputEdge, Bitmap.Config.ARGB_8888, false,
                        source.colorSpace ?: android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)).also {
                        Canvas(it).drawBitmap(source, Rect(left, top, left + edge, top + edge),
                            Rect(0, 0, outputEdge, outputEdge), Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        currentCoroutineContext().ensureActive()
        memory.put(key, bitmap)
        diskWrites.trySend(file to bitmap)
        return bitmap
    }

    private fun diskFile(key: Key): File {
        val (video, pixels) = key
        val signature = "${video.key}|${video.added}|${video.modified}|${video.bytes}|${video.width}|${video.height}|$pixels"
        val digest = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
        val hash = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        return File(folder, "$hash.webp")
    }

    private fun save(file: File, bitmap: Bitmap) {
        if (file.isFile) return
        folder.mkdirs()
        val temporary = File(folder, file.nameWithoutExtension + ".tmp")
        try {
            val software = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
            val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS
                else Bitmap.CompressFormat.PNG
            val written = temporary.outputStream().use { software.compress(format, 0, it) }
            if (written) temporary.renameTo(file)
        } finally {
            temporary.delete()
        }
    }

    private fun prune() {
        var bytes = 0L
        folder.listFiles().orEmpty().filter { it.extension == "webp" || it.extension == "jpg" }.sortedByDescending(File::lastModified)
            .forEachIndexed { index, cached ->
                bytes += cached.length()
                if (index >= 512 || bytes > 24L * 1024 * 1024) cached.delete()
            }
    }
}
