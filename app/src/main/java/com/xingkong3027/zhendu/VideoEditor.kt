package com.xingkong3027.zhendu

import android.app.Application
import android.content.ContentValues
import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.CancellationSignal
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.util.Size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.UUID
import kotlin.math.roundToLong

data class Source(val uri: Uri, val name: String, val duration: Long, val width: Int, val height: Int, val bytes: Long?,
                  val fps: Double, val location: String = "", val dateMs: Long = 0, val dateTaken: Boolean = false,
                  val origin: Uri = uri, val fromLibrary: Boolean = false)
data class Output(val uri: Uri, val name: String, val bytes: Long, val durationMs: Long, val mime: String)

class VideoEditor @JvmOverloads constructor(
    private val app: Application,
    queueFilename: String = "video-jobs.json",
    private val completionFeedback: (Application) -> Unit = Haptics::success
) : AndroidViewModel(app) {
    val settings = EditorSettings(app)
    private val catalog = lazy { GalleryCatalog(app) }
    internal val galleryCatalog by catalog
    internal val galleryThumbnails by lazy { GalleryThumbnails(app, viewModelScope) }

    internal fun prepareGallery() {
        val access = galleryAccess(app)
        if (access == GalleryAccess.All) viewModelScope.launch {
            try {
                galleryCatalog.read(access)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.d("ZhenDu", "Could not preload gallery", error)
            }
        }
    }
    var language by mutableStateOf(settings.language)
        private set
    var hapticsEnabled by mutableStateOf(settings.hapticsEnabled)
        private set
    var importAction by mutableStateOf(settings.importAction)
        private set
    var galleryPicker by mutableStateOf(settings.galleryPicker)
        private set
    var interfaceMotion by mutableStateOf(settings.interfaceMotion)
        private set
    var importPromptCount by mutableStateOf(0)
        private set
    private var importDecision: CompletableDeferred<ImportAction?>? = null
    val english get() = settings.english
    var savedPresets by mutableStateOf(settings.readPresets())
        private set
    var crfRange by mutableStateOf(settings.crfRange(settings.readSpec().codec))
        private set
    var completion by mutableStateOf(false)
    var warning by mutableStateOf("")
        private set
    private fun t(zh: String, en: String) = choose(english, zh, en)
    var source by mutableStateOf<Source?>(null)
        private set
    var outputs by mutableStateOf<List<Output>>(emptyList())
        private set
    var status by mutableStateOf("")
        private set
    var progress by mutableStateOf<Int?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var exporting by mutableStateOf(false)
        private set
    var cancelling by mutableStateOf(false)
        private set
    var spec by mutableStateOf(settings.readSpec())
        private set
    private val stopRequested = AtomicBoolean()
    @Volatile private var session: FFmpegSession? = null
    @Volatile private var inputCancellation: CancellationSignal? = null
    private var cancelPulse: Job? = null
    private val packetProbe = PacketProbe(app, ::checkRunning)
    private val queueStore = QueueStore(app, queueFilename)
    private val snapshots = Channel<List<VideoJob>>(Channel.CONFLATED)
    private data class ImportRequest(val uris: List<Uri>, val fromLibrary: Boolean)
    private val imports = Channel<ImportRequest>(Channel.UNLIMITED)
    private val sourceAccess = Mutex()
    var jobs by mutableStateOf<List<VideoJob>>(emptyList())
        private set
    var activeId by mutableStateOf<String?>(null)
        private set
    var importMessage by mutableStateOf("")
        private set
    private var workerRunning = false
    private var exportDetail = ""
    private var trimMode = ""
    private val importedFiles = File(app.filesDir, "imports")
    private val covers = File(app.cacheDir, "video-covers")
    val drafts get() = jobs.filter { it.state == QueueState.Draft }
    val runningJobs get() = jobs.filter { it.state in setOf(QueueState.Queued, QueueState.Running) }.sortedBy { it.submitted }
    val history get() = jobs.asReversed().filter { it.finished != 0L }.sortedByDescending { it.finished }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            for (snapshot in snapshots) runCatching { queueStore.write(snapshot) }
                .onFailure { Log.w("ZhenDu", "Could not save task history", it) }
        }
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) { queueStore.read() }
            jobs = restored.map {
                if (it.state == QueueState.Queued || it.state == QueueState.Running)
                    it.copy(state = QueueState.Interrupted, finished = System.currentTimeMillis(),
                        message = t("任务中断，可重试。", "Task interrupted. Retry to start again."))
                else it
            }
            if (restored != jobs) persist()
            if (source == null) drafts.firstOrNull()?.let { select(it.id) }
            for ((uris, fromLibrary) in imports) {
                loading = true
                try {
                    val action = if (drafts.isEmpty()) ImportAction.Add else importAction
                    val resolved = if (action == ImportAction.Ask) askHowToImport(uris.size) else action
                    if (resolved != null) importVideos(uris, replace = resolved == ImportAction.Replace, fromLibrary)
                } finally {
                    loading = false
                }
            }
        }
    }

    private fun persist() { snapshots.trySend(jobs) }

    private fun changeJob(id: String, save: Boolean = true, change: (VideoJob) -> VideoJob) {
        jobs = jobs.map { if (it.id == id) change(it) else it }
        if (save) persist()
    }

    fun select(id: String) {
        val item = drafts.firstOrNull { it.id == id } ?: return
        activeId = id
        source = item.source
        spec = item.spec
        crfRange = settings.crfRange(spec.codec)
    }

    private fun selectNext() {
        val next = drafts.firstOrNull()
        if (next != null) select(next.id)
        else {
            activeId = null
            source = null
        }
    }

    fun choose(uri: Uri) {
        accept(listOf(uri))
    }

    fun accept(uris: List<Uri>) = enqueueImport(uris, fromLibrary = false)

    internal fun acceptLibrary(uris: List<Uri>) = enqueueImport(uris, fromLibrary = true)

    private fun enqueueImport(uris: List<Uri>, fromLibrary: Boolean) {
        if (uris.isEmpty()) return
        loading = true
        imports.trySend(ImportRequest(uris.distinct(), fromLibrary))
    }

    fun decideImport(action: ImportAction?) {
        importDecision?.complete(action)
    }

    private suspend fun askHowToImport(count: Int): ImportAction? {
        val decision = CompletableDeferred<ImportAction?>()
        importDecision = decision
        importPromptCount = count
        return try {
            decision.await()
        } finally {
            importPromptCount = 0
            importDecision = null
        }
    }

    private suspend fun importVideos(uris: List<Uri>, replace: Boolean, fromLibrary: Boolean) {
        importMessage = t("正在读取视频…", "Reading videos…")
        val defaults = settings.readSpec()
        var failed = 0
        val incoming = mutableListOf<VideoJob>()
        val previousDrafts = drafts.associateBy { it.source.origin }
        for (uri in uris) {
            val existing = previousDrafts[uri]
            if (existing != null) {
                if (replace) incoming += existing.copy(selected = true)
                continue
            }
            if (runningJobs.any { it.source.origin == uri }) continue
            val id = UUID.randomUUID().toString()
            try {
                val source = withContext(Dispatchers.IO) { sourceAccess.withLock { importSource(id, uri, fromLibrary) } }
                incoming += VideoJob(id, source, defaults.copy(trim = false, startMs = 0, endMs = source.duration,
                    preciseTrim = false, allowTrimReencode = false))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed++
                Log.w("ZhenDu", "Cannot read video", error)
            }
        }
        if (incoming.isNotEmpty()) {
            val replaced = if (replace) drafts else emptyList()
            jobs = (if (replace) jobs.filterNot { it.state == QueueState.Draft } else jobs) + incoming
            persist()
            if (activeId == null || replace) selectNext()
            val unused = unusedSources(replaced)
            if (unused.isNotEmpty()) withContext(Dispatchers.IO) {
                sourceAccess.withLock { unused.forEach(::releaseSource) }
            }
        }
        importMessage = when {
            failed > 0 -> t("已导入 ${incoming.size} 个视频，$failed 个无法读取。", "Imported ${incoming.size} videos. Could not read $failed.")
            incoming.isEmpty() -> t("所选视频已在列表中。", "The selected videos are already in the list.")
            else -> ""
        }
    }

    private fun importSource(id: String, uri: Uri, fromLibrary: Boolean): Source {
        val metadata = readSource(uri)
        if (fromLibrary) return metadata.copy(fromLibrary = true)
        if (uri.scheme != "content" || app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) {
            return metadata
        }
        val persistent = runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        if (persistent) return metadata
        importedFiles.mkdirs()
        val local = File(importedFiles, id)
        try {
            checkNotNull(app.contentResolver.openInputStream(uri)).use { input ->
                local.outputStream().use { input.copyTo(it, 256 * 1024) }
            }
            check(local.length() > 0)
            return metadata.copy(uri = Uri.fromFile(local))
        } catch (error: Exception) {
            local.delete()
            throw error
        }
    }

    private fun readSource(uri: Uri): Source {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(app, uri)
            fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0
            val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            check(duration > 0 && width > 0 && height > 0)
            val rotated = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
            var name = uri.lastPathSegment?.takeIf { uri.scheme == "file" } ?: t("所选视频", "Selected video")
            var bytes: Long? = null
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0) ?: name
                    if (!it.isNull(1)) bytes = it.getLong(1).takeIf { value -> value > 0 }
                }
            }
            fun column(key: String): String? = runCatching {
                app.contentResolver.query(uri, arrayOf(key), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull()
            val taken = column(MediaStore.Video.Media.DATE_TAKEN)?.toLongOrNull()?.takeIf { it > 0 }
            val modified = column(MediaStore.Video.Media.DATE_MODIFIED)?.toLongOrNull()?.takeIf { it > 0 }?.times(1000)
                ?: column(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED)?.toLongOrNull()
            val location = column(MediaStore.Video.Media.DATA)?.takeIf { it.isNotBlank() }
                ?: column(MediaStore.Video.Media.RELATIVE_PATH)?.takeIf { it.isNotBlank() }?.let { it + name }.orEmpty()
            val frames = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
            val fps = if (android.os.Build.VERSION.SDK_INT >= 29) {
                val extractor = android.media.MediaExtractor()
                try {
                    extractor.setDataSource(app, uri, null)
                    val track = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                        .firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                    runCatching { track?.getNumber(android.media.MediaFormat.KEY_FRAME_RATE)?.toDouble() }.getOrNull()
                } catch (_: Exception) { null } finally { extractor.release() }
            } else null
            return Source(uri, name, duration, if (rotated) height else width, if (rotated) width else height,
                bytes, fps ?: frames * 1000.0 / duration, location, taken ?: modified ?: 0, taken != null)
        } finally {
            retriever.release()
        }
    }

    fun update(change: (ExportSpec) -> ExportSpec) {
        if (!loading && activeId != null) {
            val next = change(spec)
            if (spec.codec != next.codec) crfRange = settings.crfRange(next.codec)
            spec = next.copy(crf = next.crf.coerceIn(0, next.codec.maxCrf))
            settings.saveSpec(spec)
            activeId?.let { id -> changeJob(id) { it.copy(spec = spec) } }
        }
    }

    fun changeLanguage(value: Language) {
        settings.language = value
        language = value
        if (!exporting) status = ""
    }

    fun changeHaptics(enabled: Boolean) {
        settings.hapticsEnabled = enabled
        hapticsEnabled = enabled
    }

    fun changeImportAction(action: ImportAction) {
        settings.importAction = action
        importAction = action
    }

    fun changeGalleryPicker(value: GalleryPicker) {
        settings.galleryPicker = value
        galleryPicker = value
    }

    fun changeInterfaceMotion(enabled: Boolean) {
        settings.interfaceMotion = enabled
        interfaceMotion = enabled
    }

    fun setRange(min: Int, max: Int) {
        settings.saveCrfRange(spec.codec, min, max)
        crfRange = min..max
        update { it.copy(crf = it.crf.coerceIn(min, max)) }
    }

    fun savePreset(name: String, replace: SavedPreset? = null) {
        savedPresets = (savedPresets.filterNot { it.name == (replace?.name ?: name) } +
            SavedPreset(name, replace?.spec ?: spec)).sortedBy { it.name.lowercase() }
        settings.savePresets(savedPresets)
    }

    fun removePreset(name: String) {
        savedPresets = savedPresets.filterNot { it.name == name }
        settings.savePresets(savedPresets)
    }

    fun applyPreset(preset: SavedPreset) {
        update { active -> preset.spec.copy(trim = active.trim, startMs = active.startMs, endMs = active.endMs,
            throughEnd = active.throughEnd, preciseTrim = active.preciseTrim, allowTrimReencode = active.allowTrimReencode) }
    }

    fun mark(position: Long, start: Boolean): Boolean {
        val duration = source?.duration ?: return false
        val point = position.coerceIn(0, duration)
        if (activeId == null || loading || (start && point >= spec.endMs) || (!start && point <= spec.startMs)) return false
        update { if (start) it.copy(trim = true, startMs = point) else it.copy(trim = true, endMs = point, throughEnd = false) }
        return true
    }

    fun sync(section: EditSection) {
        val id = activeId ?: return
        val current = spec
        val skipped = mutableListOf<String>()
        var changed = 0
        jobs = jobs.map { job ->
            if (job.state != QueueState.Draft || job.id == id || !job.selected) return@map job
            val former = job.spec
            val next = when (section) {
                EditSection.Compression -> former.copy(compress = current.compress, codec = current.codec, crf = current.crf,
                    preset = current.preset, longEdge = current.longEdge, width = current.width, height = current.height,
                    fps = current.fps, customFps = current.customFps, color = current.color, audio = current.audio,
                    audioKbps = current.audioKbps, container = current.container, copySubtitles = current.copySubtitles)
                EditSection.Trim -> {
                    val end = if (current.throughEnd) job.source.duration else current.endMs
                    if (current.trim && (current.startMs >= end || end > job.source.duration)) {
                        skipped += job.source.name
                        return@map job
                    }
                    former.copy(trim = current.trim, startMs = if (current.trim) current.startMs else 0,
                        endMs = if (current.trim) end else job.source.duration, throughEnd = !current.trim || current.throughEnd,
                        preciseTrim = current.preciseTrim, allowTrimReencode = current.allowTrimReencode)
                }
                EditSection.Split -> former.copy(split = current.split, splitMode = current.splitMode, count = current.count,
                    segmentMs = current.segmentMs, sizeMiB = current.sizeMiB, sizeSafe = current.sizeSafe)
            }
            changed++
            job.copy(spec = next)
        }
        persist()
        importMessage = t("已同步 $changed 个勾选视频。", "Synced $changed checked videos.")
        if (skipped.isNotEmpty()) importMessage += " " + t("时长不足，已跳过：", "Skipped shorter videos: ") +
            skipped.take(5).joinToString(" · ") + (if (skipped.size > 5) " … (${skipped.size})" else "")
    }

    fun setSelected(id: String, selected: Boolean) = changeJob(id) { it.copy(selected = selected) }

    fun selectDrafts(invert: Boolean) {
        jobs = jobs.map { if (it.state == QueueState.Draft) it.copy(selected = !invert || !it.selected) else it }
        persist()
    }

    fun removeDraft(id: String) {
        if (loading) return
        val removed = drafts.firstOrNull { it.id == id } ?: return
        removeJobs(listOf(removed))
        if (activeId == id) selectNext()
    }

    fun clearDrafts() {
        if (loading) return
        removeJobs(drafts)
        selectNext()
        importMessage = ""
    }

    fun clearHistory() {
        if (loading) return
        removeJobs(history)
    }

    private fun removeJobs(removed: List<VideoJob>) {
        val ids = removed.mapTo(hashSetOf(), VideoJob::id)
        jobs = jobs.filterNot { it.id in ids }
        persist()
        val unused = unusedSources(removed)
        if (unused.isNotEmpty()) viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            sourceAccess.withLock { withContext(Dispatchers.IO) { unused.forEach(::releaseSource) } }
        }
    }

    private fun unusedSources(removed: List<VideoJob>): List<Source> {
        val stillUsed = jobs.mapTo(hashSetOf()) { it.source.uri }
        return removed.map { it.source }.distinctBy(Source::uri).filterNot { it.uri in stillUsed }
    }

    fun resetDraftSpecs() {
        if (loading || drafts.isEmpty()) return
        val defaults = ExportSpec()
        jobs = jobs.map { if (it.state == QueueState.Draft) it.copy(spec = defaults.copy(endMs = it.source.duration)) else it }
        settings.saveSpec(defaults)
        activeId?.let(::select)
        persist()
        importMessage = t("已恢复待处理视频的默认参数。", "Restored default settings for pending videos.")
    }

    private fun releaseSource(source: Source) {
        if (source.uri.scheme == "file") {
            val file = source.uri.path?.let(::File)
            if (file?.parentFile == importedFiles) file.delete()
        } else if (!source.fromLibrary) {
            runCatching { app.contentResolver.releasePersistableUriPermission(source.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    suspend fun thumbnail(source: Source): Bitmap? = withContext(Dispatchers.IO) {
        covers.mkdirs()
        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest("${source.uri}|${source.bytes}|${source.dateMs}".toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        val cache = File(covers, "$key.jpg")
        BitmapFactory.decodeFile(cache.absolutePath)?.let { return@withContext it }
        val image = runCatching { app.contentResolver.loadThumbnail(source.uri, Size(240, 144), null) }.getOrNull()
            ?: runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(app, source.uri)
                    retriever.getScaledFrameAtTime(minOf(3000, (source.duration - 1).coerceAtLeast(0)) * 1000,
                        MediaMetadataRetriever.OPTION_CLOSEST, 240, 144)
                } finally { retriever.release() }
            }.getOrNull()
        if (image != null) runCatching { cache.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 84, it) } }
        image
    }

    fun retry(id: String) {
        if (loading) return
        val item = history.firstOrNull { it.id == id && it.state != QueueState.Done } ?: return
        val draft = item.copy(id = UUID.randomUUID().toString(), state = QueueState.Draft, selected = true, submitted = 0,
            finished = 0, progress = null, bytes = 0, parts = 0, message = "", error = "", outputs = emptyList())
        jobs = jobs + draft
        persist()
        select(draft.id)
    }

    fun export() {
        if (loading || cancelling) return
        val selected = drafts.filter { it.selected }
        if (selected.isEmpty()) return
        val waiting = selected.map { it.id }.toSet()
        val submitted = System.currentTimeMillis()
        jobs = jobs.map { if (it.id in waiting) it.copy(state = QueueState.Queued, submitted = submitted) else it }
        if (activeId in waiting) selectNext()
        persist()
        if (workerRunning) return
        workerRunning = true
        exporting = true
        viewModelScope.launch {
            val completed = mutableListOf<Output>()
            var hasFinishedJob = false
            try {
                while (true) {
                    val job = runningJobs.firstOrNull { it.state == QueueState.Queued } ?: break
                    if (exportJob(job)) hasFinishedJob = true
                    completed += outputs
                }
                outputs = completed
                completion = completed.isNotEmpty()
                if (hasFinishedJob && hapticsEnabled) completionFeedback(app)
            } finally {
                workerRunning = false
                exporting = false
            }
        }
    }

    private suspend fun exportJob(job: VideoJob): Boolean {
        val input = job.source
        val options = job.spec
        exporting = true
        cancelling = false
        outputs = emptyList()
        completion = false
        warning = ""
        progress = null
        status = t("正在准备视频…", "Preparing video…")
        exportDetail = ""
        trimMode = ""
        stopRequested.set(false)
        changeJob(job.id) { it.copy(state = QueueState.Running, message = status) }
            var directory: File? = null
            return try {
                directory = withContext(Dispatchers.IO) {
                    java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "zhendu-").toFile()
                }
                val task = directory
                val local = withContext(Dispatchers.IO) {
                    val output = File(task, "source.media")
                    val signal = CancellationSignal()
                    inputCancellation = signal
                    try {
                        checkRunning()
                        val descriptor = try {
                            checkNotNull(app.contentResolver.openAssetFileDescriptor(input.uri, "r", signal))
                        } catch (error: Exception) {
                            checkRunning()
                            if (input.fromLibrary) throw EditorError("无法读取相册中的源视频，请重新授权或重新选择该视频。",
                                "Cannot read the source from the gallery. Restore access or select this video again.")
                            throw error
                        }
                        descriptor.use {
                            descriptor.createInputStream().use { from ->
                                output.outputStream().use { to ->
                                    val buffer = ByteArray(256 * 1024)
                                    while (true) {
                                        checkRunning()
                                        val count = from.read(buffer)
                                        if (count < 0) break
                                        to.write(buffer, 0, count)
                                    }
                                }
                            }
                        }
                    } finally {
                        inputCancellation = null
                    }
                    output
                }
                val extension = options.containerFor(input.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT))
                val inputProbe = withContext(Dispatchers.IO) { inspect(local) }
                val subtitles = if (options.copySubtitles) inputProbe.compatibleSubtitles(extension) else emptySet()
                if (options.copySubtitles && subtitles.size < inputProbe.subtitles.size) warning =
                    t("已跳过与输出容器不兼容的字幕轨。", "Subtitle tracks incompatible with the output container were skipped.")
                val bySize = options.split && options.splitMode == SplitMode.Size
                val output = File(task, (if (options.split) "part%03d" else "export") + ".$extension")
                val position = AtomicLong()
                val prepared = if (options.trim && !options.compress && options.preciseTrim) {
                    status = t("正在分析精确截取边界…", "Checking precise trim boundaries…")
                    changeJob(job.id, save = false) { it.copy(message = status) }
                    withContext(Dispatchers.IO) {
                        PreciseTrim(::checkRunning, { runPlan(it, position) }, ::inspect, packetProbe::write).prepare(local, inputProbe, options, task,
                            extension in setOf("mp4", "mov", "m4v") &&
                                input.name.substringAfterLast('.').lowercase() in setOf("mp4", "m4v", "mov"),
                            ::systemRecognizesVideo)
                    }
                } else null
                val tag = "avc3".takeIf { prepared?.mode == PreparedTrim.Mode.Smart }
                val trimmed = if (prepared != null) {
                    trimMode = prepared.label(english)
                    val result = if (options.split) File(task, "range.$extension") else output
                    withContext(Dispatchers.IO) {
                        val text = if (subtitles.isNotEmpty()) {
                            val container = when (extension) {
                                "mp4", "m4v", "mov" -> "mp4"
                                "ts", "m2ts", "mts" -> "ts"
                                else -> extension
                            }
                            val target = File(task, "precise/subtitles.$container")
                            val args = FfmpegPlan.base + listOf("-i", local.absolutePath) +
                                subtitleCopyArgs(subtitles, 0) +
                                listOf("-bsf:s", subtitleWindow(prepared.start, prepared.length), target.absolutePath)
                            runPlan(FfmpegPlan(args, prepared.length), position)
                            target
                        } else null
                        val audio = if (options.audio != Audio.Remove && inputProbe.audioIndices.isNotEmpty()) {
                            val target = File(task, "precise/audio.mka")
                            val seek = listOf("-ss", decimal(prepared.start, 9))
                            val args = buildList {
                                addAll(FfmpegPlan.base)
                                if (options.audio == Audio.Encode) addAll(seek)
                                addAll(listOf("-i", local.absolutePath))
                                if (options.audio == Audio.Copy) addAll(seek)
                                addAll(listOf("-map", "0:a", "-vn", "-sn"))
                                if (options.audio == Audio.Copy) addAll(listOf("-c:a", "copy"))
                                else addAll(listOf("-c:a", if (extension == "webm") "libopus" else "aac", "-b:a", "${options.audioKbps}k"))
                                addAll(listOf("-t", decimal(prepared.length, 9), "-avoid_negative_ts", "disabled", target.absolutePath))
                            }
                            runPlan(FfmpegPlan(args, prepared.length), position)
                            target
                        } else null
                        val args = buildList {
                            addAll(FfmpegPlan.base + listOf("-i", prepared.video.absolutePath, "-i", local.absolutePath))
                            if (audio != null) addAll(listOf("-i", audio.absolutePath))
                            if (text != null) addAll(listOf("-i", text.absolutePath))
                            addAll(listOf("-map", "0:v:0"))
                            if (audio != null) addAll(listOf("-map", "2:a?"))
                            if (text != null) addAll(listOf("-map", if (audio == null) "2:s?" else "3:s?"))
                            addAll(listOf("-map_metadata", "1", "-map_chapters", "-1", "-c", "copy"))
                            if (tag != null) addAll(listOf("-tag:v", tag))
                            addAll(listOf("-flush_packets", "1", result.absolutePath))
                        }
                        runPlan(FfmpegPlan(args, prepared.length), position)
                    }
                    result
                } else null
                val stageInput = if (prepared != null && options.split) checkNotNull(trimmed) else local
                val probe = if (stageInput == local) inputProbe else withContext(Dispatchers.IO) { inspect(stageInput) }
                val stageOptions = if (stageInput == local) options else options.copy(trim = false, preciseTrim = false,
                    audio = if (options.audio == Audio.Remove) Audio.Remove else Audio.Copy)
                // On Android, x265 can stall when the segment muxer drains its output directly.
                val stageHevc = options.compress && options.codec == Codec.HEVC && options.split && !bySize
                val encoded = File(task, "encoding.$extension")
                val alreadyTrimmed = prepared != null && !options.split
                val plan = if (bySize || alreadyTrimmed) null else FfmpegPlan.create(stageInput.absolutePath,
                    if (stageHevc) encoded else output, probe, stageOptions, fastStart = !stageHevc,
                    encodeBeforeSplit = stageHevc, videoTag = tag)
                val mediaProgress = AtomicLong(-1)
                val remuxing = AtomicBoolean()
                status = t("正在处理…", "Processing…")
                coroutineScope {
                    val tick = launch {
                        while (true) {
                            if (!stopRequested.get()) {
                                val (bytes, count) = withContext(Dispatchers.IO) {
                                    val generated = task.listFiles().orEmpty().filter { it.extension == extension &&
                                        (it.name.startsWith("part") || it.name.startsWith("export")) }
                                    val bytes = generated.sumOf(File::length).takeIf { generated.isNotEmpty() } ?: encoded.length()
                                    bytes to generated.count { it.length() > 64 }
                                }
                                if (stopRequested.get()) break
                                status = if (remuxing.get()) t("正在分段封装…", "Muxing segments…")
                                    else t("正在处理…", "Processing…")
                                progress = if (remuxing.get()) null else mediaProgress.get().takeIf { it >= 0 }?.toInt()
                                changeJob(job.id, save = false) {
                                    it.copy(message = status, progress = progress, bytes = bytes, parts = count)
                                }
                            }
                            delay(350)
                        }
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            if (plan != null) {
                                runPlan(plan, position) { ms ->
                                    mediaProgress.set(exportProgress(ms, plan.duration * 1000))
                                }
                                if (stageHevc) {
                                    remuxing.set(true)
                                    val staged = inspect(encoded)
                                    val cuts = if (options.splitMode == SplitMode.Count)
                                        (1 until options.count).map { plan.duration * it / options.count } else null
                                    val remux = options.copy(compress = false, trim = false,
                                        audio = if (options.audio == Audio.Remove) Audio.Remove else Audio.Copy)
                                    runPlan(FfmpegPlan.create(encoded.absolutePath, output, staged, remux, sizeCuts = cuts),
                                        AtomicLong())
                                    encoded.delete()
                                }
                            } else if (bySize) SizeExport(task, extension, ::checkRunning,
                                { step, onTime -> runPlan(step, position, onTime) }, ::inspect, packetProbe::write, tag) { elapsed, duration ->
                                mediaProgress.set(exportProgress(elapsed, duration))
                            }
                                .process(stageInput, probe, stageOptions)
                        }
                    } finally {
                        tick.cancel()
                    }
                }
                checkRunning()
                progress = null
                status = t("正在检查成品…", "Checking output…")
                changeJob(job.id, save = false) { it.copy(message = status, progress = null) }
                val files = withContext(Dispatchers.IO) {
                    task.listFiles().orEmpty().filter { it.extension == extension &&
                        (it.name.startsWith("part") || it.name.startsWith("export")) }
                        .sortedBy { if (options.split) it.nameWithoutExtension.removePrefix("part").toIntOrNull() ?: 0 else 0 }.map {
                        checkRunning()
                        if (it.length() == 0L) throw EditorError("导出文件为空。", "An output file is empty.")
                        if (prepared != null) runPlan(FfmpegPlan(listOf("-v", "error", "-xerror", "-i", it.absolutePath,
                            "-map", "0:v:0", "-fps_mode", "passthrough", "-f", "null", "-"), 0.0), position)
                        it to (inspect(it).duration * 1000).roundToLong()
                    }.also { if (it.isEmpty()) throw EditorError("未生成成品。", "No output was generated.") }
                }
                if (bySize) {
                    val maximum = files.maxOf { it.first.length() }
                    if (maximum > (options.sizeMiB * 1048576).toLong()) {
                        val msg = if (!options.compress) EditorError(
                            "最大分段为 ${formatBytes(maximum)}，超过目标。关键帧间隔可能过大，请提高每段 MiB 或启用压缩。",
                            "A part reached ${formatBytes(maximum)} and exceeded the target. A keyframe gap may be too large. Increase the limit or enable compression."
                        ) else EditorError("最大分段为 ${formatBytes(maximum)}，超过目标。", "A part reached ${formatBytes(maximum)} and exceeded the target.")
                        if (options.sizeSafe) throw msg
                        warning = listOf(warning, t(msg.zh, msg.en)).filter(String::isNotBlank).joinToString(" · ")
                    }
                }
                status = t("正在保存到相册…", "Saving to gallery…")
                changeJob(job.id, save = false) {
                    it.copy(message = status, bytes = files.sumOf { pair -> pair.first.length() }, parts = files.size)
                }
                val published = withContext(Dispatchers.IO) { publish(files, options.split) }
                val missingFromGallery = prepared?.mode == PreparedTrim.Mode.Smart && withContext(Dispatchers.IO) {
                    published.any { !isIndexedAsVideo(it.uri) }
                }
                if (stopRequested.get()) {
                    withContext(Dispatchers.IO) {
                        published.forEach { runCatching { app.contentResolver.delete(it.uri, null, null) } }
                    }
                    checkRunning()
                }
                outputs = published
                status = if (missingFromGallery) {
                    t("已保存到「帧渡」文件夹 · 系统相册可能无法识别。可在历史记录中预览或分享。",
                        "Saved to the ZhenDu folder · the gallery may not recognize this format. Preview or share it from History.")
                } else t("已保存到相册 · ${outputs.size} 个视频", "Saved to gallery · ${outputs.size} videos")
                changeJob(job.id) { it.copy(state = QueueState.Done, progress = 100, bytes = outputs.sumOf(Output::bytes),
                    parts = outputs.size, outputs = outputs, message = listOf(status, trimMode, warning)
                        .filter(String::isNotBlank).joinToString(" · "), finished = System.currentTimeMillis()) }
                true
            } catch (cancelled: CancellationException) {
                status = t("已取消导出。", "Export cancelled.")
                changeJob(job.id, change = ::cancelledJob)
                if (!stopRequested.get()) throw cancelled
                false
            } catch (error: Exception) {
                if (!stopRequested.get()) Log.w("ZhenDu", "Export failed", error)
                status = if (stopRequested.get()) t("已取消导出。", "Export cancelled.")
                    else if (error is EditorError) t(error.zh, error.en)
                    else t("导出失败，请检查视频和手机剩余空间。", "Export failed. Check the source video and available storage.")
                failedJob(job.id, error)
            } catch (error: LinkageError) {
                Log.w("ZhenDu", "Could not load FFmpeg", error)
                status = t("无法加载 FFmpeg，请确认安装了对应架构的 APK。", "Could not load FFmpeg. Check the APK architecture.")
                failedJob(job.id, error)
            } finally {
                directory?.let { dir -> withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { dir.deleteRecursively() } }
                cancelPulse?.cancel()
                cancelPulse = null
                progress = null
                cancelling = false
            }
    }

    private fun failedJob(id: String, error: Throwable): Boolean {
        val failed = !stopRequested.get()
        changeJob(id) { if (!failed) cancelledJob(it) else it.copy(state = QueueState.Failed,
            message = status, error = listOf(status, error.message.orEmpty(), exportDetail).filter(String::isNotBlank)
                .distinct().joinToString("\n\n"), finished = System.currentTimeMillis()) }
        return failed
    }

    fun dismissCompletion() {
        completion = false
    }

    private fun runPlan(plan: FfmpegPlan, position: AtomicLong, onTime: (Double) -> Unit = {}) {
        val worker = FFmpegSession.create(plan.arguments.toTypedArray(), null, null) { stats ->
            position.set(stats.time.toLong())
            onTime(stats.time)
        }
        session = worker
        position.set(0)
        try {
            checkRunning()
            FFmpegKitConfig.ffmpegExecute(worker)
            checkRunning()
            // FFmpegKit may propagate AVERROR_EOF when -fs closes a completed muxer.
            // The size splitter still probes the file and checks its byte count.
            val limitedEof = "-fs" in plan.arguments && worker.returnCode?.value == -541478725
                && File(plan.arguments.last()).length() > 0
            if (!ReturnCode.isSuccess(worker.returnCode) && !limitedEof) {
                exportDetail = worker.output.orEmpty().takeLast(2500)
                Log.w("ZhenDu", "FFmpeg exit ${worker.returnCode}: ${plan.arguments} · ${worker.output.orEmpty().takeLast(2500)}")
                throw EditorError("FFmpeg 导出失败。请检查源文件、编码或输出容器。",
                    "FFmpeg export failed. Check the source, encoder or output container.")
            }
        } finally { session = null }
    }

    private fun inspect(file: File): VideoProbe {
        checkRunning()
        val json = probeToFile(file, listOf("-show_streams", "-show_format", "-of", "json"),
            File(file.parentFile, "stream-info.json"), ::checkRunning)
        val data = try {
            val text = json.readText()
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end <= start) throw EditorError("无法读取视频检查信息。", "Could not read video verification data.")
            JSONObject(text.substring(start, end + 1))
        } finally { json.delete() }
        val streams = data.getJSONArray("streams").let { (0 until it.length()).map(it::getJSONObject) }
        val video = streams.firstOrNull {
            it.optString("codec_type") == "video" && it.optJSONObject("disposition")?.optInt("attached_pic") != 1
        }
        val format = data.optJSONObject("format")
        val duration = format?.optString("duration")?.toDoubleOrNull()?.takeIf { it > 0 }
            ?: video?.optString("duration")?.toDoubleOrNull() ?: 0.0
        if (video == null || !duration.isFinite() || duration <= 0)
            throw EditorError("无法读取有效视频和时长。", "Could not read a valid video and duration.")
        val rate = video.optString("avg_frame_rate").split('/')
        val fps = if (rate.size == 2) (rate[0].toDoubleOrNull() ?: 0.0) / (rate[1].toDoubleOrNull() ?: 0.0) else 0.0
        val rotation = video.optJSONArray("side_data_list")?.let { entries ->
            (0 until entries.length()).firstNotNullOfOrNull { entries.optJSONObject(it)?.takeIf { item -> item.has("rotation") }?.optInt("rotation") }
        } ?: 0
        val width = video.optInt("width")
        val height = video.optInt("height")
        return VideoProbe(video.getInt("index"), duration, fps.takeIf { it.isFinite() && it > 0 } ?: 0.0,
            if (rotation % 180 != 0) height else width, if (rotation % 180 != 0) width else height,
            format?.optString("start_time")?.toDoubleOrNull() ?: 0.0, video.optString("codec_name"),
            streams.filter { it.optString("codec_type") == "audio" }.map { it.getInt("index") }.toSet(),
            video.optString("duration").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: duration,
            video.optString("color_space"), video.optString("pix_fmt"), video.optString("time_base"),
            video.optInt("nal_length_size"), video.optString("field_order"), video.optString("color_transfer"),
            video.optString("sample_aspect_ratio"), rotation,
            streams.filter { it.optString("codec_type") == "subtitle" }.associate { it.getInt("index") to it.optString("codec_name") })
    }

    private fun systemRecognizesVideo(file: File): Boolean {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        } catch (error: RuntimeException) {
            Log.d("ZhenDu", "System media reader could not identify the precise trim output", error)
            false
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun isIndexedAsVideo(uri: Uri): Boolean = runCatching {
        val column = MediaStore.Files.FileColumns.MEDIA_TYPE
        app.contentResolver.query(uri, arrayOf(column), null, null, null)?.use {
            it.moveToFirst() && it.getInt(0) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        } ?: true
    }.getOrDefault(true)

    private fun publish(files: List<Pair<File, Long>>, split: Boolean): List<Output> {
        val resolver = app.contentResolver
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val inserted = mutableListOf<Uri>()
        val stamp = System.currentTimeMillis()
        try {
            val results = files.map { (file, duration) ->
                checkRunning()
                val suffix = if (split) "_${file.nameWithoutExtension}" else ""
                val name = "ZhenDu_$stamp$suffix.${file.extension}"
                val mime = when (file.extension) {
                    "mkv" -> "video/x-matroska"
                    "webm" -> "video/webm"
                    "mov" -> "video/quicktime"
                    "ts", "mts", "m2ts" -> "video/mp2t"
                    "avi" -> "video/x-msvideo"
                    "flv" -> "video/x-flv"
                    "wmv" -> "video/x-ms-wmv"
                    "mpg", "mpeg" -> "video/mpeg"
                    else -> "video/mp4"
                }
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, mime)
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/帧渡")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = checkNotNull(resolver.insert(collection, values))
                inserted += uri
                checkNotNull(resolver.openOutputStream(uri)).use { output ->
                    file.inputStream().use { from ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            checkRunning()
                            val count = from.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                Output(uri, name, file.length(), duration, mime)
            }
            checkRunning()
            val visible = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            for (uri in inserted) {
                checkRunning()
                check(resolver.update(uri, visible, null, null) == 1)
            }
            checkRunning()
            return results.map { output ->
                val fileUri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, ContentUris.parseId(output.uri))
                // Some vendor media scanners classify avc3 MP4 files as audio-only. The
                // Files URI follows the same row regardless of its indexed media type.
                output.copy(uri = fileUri)
            }
        } catch (error: Exception) {
            inserted.forEach { runCatching { resolver.delete(it, null, null) } }
            throw error
        }
    }

    private fun checkRunning() {
        if (stopRequested.get()) throw CancellationException("Export cancelled")
    }

    private fun cancelRunning(job: VideoJob) {
        if (cancelling) return
        stopRequested.set(true)
        cancelling = true
        status = t("正在取消…", "Cancelling…")
        changeJob(job.id, save = false) { it.copy(message = status) }
        cancelPulse = viewModelScope.launch(Dispatchers.IO) {
            inputCancellation?.cancel()
            while (true) {
                stopEncoding()
                delay(50)
            }
        }
    }

    private fun stopEncoding() {
        session?.takeIf { it.state == SessionState.RUNNING }?.let { FFmpegKit.cancel(it.sessionId) }
    }

    private fun cancelledJob(job: VideoJob) = job.copy(state = QueueState.Cancelled,
        message = t("已取消导出。", "Export cancelled."), progress = null, bytes = 0, parts = 0,
        finished = System.currentTimeMillis())

    fun cancelQueued(id: String) {
        val job = runningJobs.firstOrNull { it.id == id } ?: return
        if (job.state == QueueState.Running) cancelRunning(job)
        else changeJob(id, change = ::cancelledJob)
    }

    fun cancelAll() {
        val running = runningJobs.firstOrNull { it.state == QueueState.Running }
        jobs = jobs.map { if (it.state == QueueState.Queued) cancelledJob(it) else it }
        persist()
        if (running != null) cancelRunning(running)
    }

    override fun onCleared() {
        if (catalog.isInitialized()) galleryCatalog.close()
        stopRequested.set(true)
        stopEncoding()
    }
}

fun formatBytes(size: Long): String = when {
    size >= 1024 * 1024 -> "%.1f MiB".format(size / 1048576.0)
    size >= 1024 -> "%.1f KiB".format(size / 1024.0)
    else -> "$size B"
}
