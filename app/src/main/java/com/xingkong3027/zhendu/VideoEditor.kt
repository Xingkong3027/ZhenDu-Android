package com.xingkong3027.zhendu

import android.app.Application
import android.content.ContentValues
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong

data class Source(val uri: Uri, val name: String, val duration: Long, val width: Int, val height: Int, val bytes: Long?, val fps: Double)
data class Output(val uri: Uri, val name: String, val bytes: Long, val durationMs: Long, val mime: String)

class VideoEditor(private val app: Application) : AndroidViewModel(app) {
    val settings = EditorSettings(app)
    var language by mutableStateOf(settings.language)
        private set
    val english get() = settings.english
    var savedPresets by mutableStateOf(settings.readPresets())
        private set
    var crfRange by mutableStateOf(settings.crfRange(settings.readSpec().codec))
        private set
    var completion by mutableStateOf(false)
    var warning by mutableStateOf("")
        private set
    private var pendingInput: Uri? = null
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

    fun choose(uri: Uri) {
        if (loading || exporting) return
        viewModelScope.launch {
            loading = true
            status = t("正在读取视频…", "Reading video…")
            try {
                val selected = withContext(Dispatchers.IO) { readSource(uri) }
                source = selected
                outputs = emptyList()
                completion = false
                spec = spec.copy(trim = false, startMs = 0, endMs = selected.duration)
                status = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("ZhenDu", "Cannot read video", error)
                status = t("无法读取此视频，请选择手机里的视频文件。", "Could not read this video. Select a local video file.")
            } finally {
                loading = false
                takePending()
            }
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
                bytes, fps ?: frames * 1000.0 / duration)
        } finally {
            retriever.release()
        }
    }

    fun update(change: (ExportSpec) -> ExportSpec) {
        if (!exporting && !loading) {
            val next = change(spec)
            if (spec.codec != next.codec) crfRange = settings.crfRange(next.codec)
            spec = next.copy(crf = next.crf.coerceIn(0, next.codec.maxCrf))
            settings.saveSpec(spec)
        }
    }

    fun accept(uri: Uri) {
        if (exporting || loading || completion) pendingInput = uri else choose(uri)
    }

    private fun takePending() {
        if (!loading && !exporting) pendingInput?.let { pendingInput = null; choose(it) }
    }

    fun changeLanguage(value: Language) {
        settings.language = value
        language = value
        if (!exporting) status = ""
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
        update { active -> preset.spec.copy(trim = active.trim, startMs = active.startMs, endMs = active.endMs) }
    }

    fun mark(position: Long, start: Boolean): Boolean {
        val duration = source?.duration ?: return false
        val point = position.coerceIn(0, duration)
        if (exporting || loading || (start && point >= spec.endMs) || (!start && point <= spec.startMs)) return false
        spec = if (start) spec.copy(trim = true, startMs = point) else spec.copy(trim = true, endMs = point)
        return true
    }

    fun export() {
        val input = source ?: return
        if (exporting || loading) return
        val options = spec
        exporting = true
        cancelling = false
        outputs = emptyList()
        completion = false
        warning = ""
        progress = null
        status = t("正在准备视频…", "Preparing video…")
        stopRequested.set(false)
        viewModelScope.launch {
            var directory: File? = null
            try {
                directory = withContext(Dispatchers.IO) {
                    java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "zhendu-").toFile()
                }
                val task = directory
                val local = withContext(Dispatchers.IO) {
                    val output = File(task, "source.media")
                    checkNotNull(app.contentResolver.openInputStream(input.uri)).use { from ->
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
                    output
                }
                val probe = withContext(Dispatchers.IO) { inspect(local) }
                val extension = options.containerFor(input.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT))
                val bySize = options.split && options.splitMode == SplitMode.Size
                val output = File(task, (if (options.split) "part%03d" else "export") + ".$extension")
                // On Android, x265 can stall when the segment muxer drains its output directly.
                val stageHevc = options.compress && options.codec == Codec.HEVC && options.split && !bySize
                val encoded = File(task, "encoding.$extension")
                val plan = if (bySize) null else FfmpegPlan.create(local.absolutePath,
                    if (stageHevc) encoded else output, probe, options, fastStart = !stageHevc,
                    encodeBeforeSplit = stageHevc)
                val position = AtomicLong()
                status = t("正在处理…", "Processing…")
                coroutineScope {
                    val tick = launch {
                        while (true) {
                            if (stopRequested.get()) session?.let { FFmpegKit.cancel(it.sessionId) }
                            else {
                                val bytes = withContext(Dispatchers.IO) {
                                    task.listFiles().orEmpty().filter { it.extension == extension &&
                                        (it.name.startsWith("part") || it.name.startsWith("export") || it.name.startsWith("encoding")) }
                                        .sumOf(File::length)
                                }
                                status = t("正在处理 · ${formatBytes(bytes)}", "Processing · ${formatBytes(bytes)}")
                                progress = plan?.let { (position.get() / (10 * it.duration)).toInt().coerceIn(0, 99) }
                            }
                            delay(350)
                        }
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            if (plan != null) {
                                runPlan(plan, position)
                                if (stageHevc) {
                                    val staged = inspect(encoded)
                                    val cuts = if (options.splitMode == SplitMode.Count)
                                        (1 until options.count).map { plan.duration * it / options.count } else null
                                    val remux = options.copy(compress = false, trim = false,
                                        audio = if (options.audio == Audio.Remove) Audio.Remove else Audio.Copy)
                                    runPlan(FfmpegPlan.create(encoded.absolutePath, output, staged, remux, sizeCuts = cuts),
                                        AtomicLong())
                                    encoded.delete()
                                }
                            } else SizeExport(task, extension, ::checkRunning, { runPlan(it, position) }, ::inspect)
                                .process(local, probe, options)
                        }
                    } finally {
                        session = null
                        tick.cancel()
                    }
                }
                progress = null
                status = t("正在检查成品…", "Checking output…")
                val files = withContext(Dispatchers.IO) {
                    task.listFiles().orEmpty().filter { it.extension == extension &&
                        (it.name.startsWith("part") || it.name.startsWith("export")) }
                        .sortedBy { if (options.split) it.nameWithoutExtension.removePrefix("part").toIntOrNull() ?: 0 else 0 }.map {
                        checkRunning()
                        if (it.length() == 0L) throw EditorError("导出文件为空。", "An output file is empty.")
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
                        warning = t(msg.zh, msg.en)
                    }
                }
                status = t("正在保存到相册…", "Saving to gallery…")
                outputs = withContext(Dispatchers.IO) { publish(files, options.split) }
                status = t("已保存到相册 · ${outputs.size} 个视频", "Saved to gallery · ${outputs.size} videos")
                completion = true
            } catch (cancelled: CancellationException) {
                status = t("已取消导出。", "Export cancelled.")
                if (!stopRequested.get()) throw cancelled
            } catch (error: Exception) {
                Log.w("ZhenDu", "Export failed", error)
                status = if (stopRequested.get()) t("已取消导出。", "Export cancelled.")
                    else if (error is EditorError) t(error.zh, error.en)
                    else t("导出失败，请检查视频和手机剩余空间。", "Export failed. Check the source video and available storage.")
            } catch (error: LinkageError) {
                Log.w("ZhenDu", "Could not load FFmpeg", error)
                status = t("无法加载 FFmpeg，请确认安装了对应架构的 APK。", "Could not load FFmpeg. Check the APK architecture.")
            } finally {
                directory?.let { dir -> withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { dir.deleteRecursively() } }
                progress = null
                cancelling = false
                exporting = false
                if (!completion) takePending()
            }
        }
    }

    fun dismissCompletion() {
        completion = false
        takePending()
    }

    private fun runPlan(plan: FfmpegPlan, position: AtomicLong) {
        val worker = FFmpegSession.create(plan.arguments.toTypedArray(), null, null) { stats -> position.set(stats.time.toLong()) }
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
                Log.w("ZhenDu", "FFmpeg exit ${worker.returnCode}: ${plan.arguments} · ${worker.output.orEmpty().takeLast(2500)}")
                throw EditorError("FFmpeg 导出失败。请检查源文件、编码或输出容器。",
                    "FFmpeg export failed. Check the source, encoder or output container.")
            }
        } finally { session = null }
    }

    private fun inspect(file: File): VideoProbe {
        checkRunning()
        val json = probeToFile(file, listOf("-show_streams", "-show_format", "-of", "json"), "stream-info.json", ::checkRunning)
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
            video.optString("color_space"))
    }

    private fun publish(files: List<Pair<File, Long>>, split: Boolean): List<Output> {
        val resolver = app.contentResolver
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
                val uri = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values))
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
            return results
        } catch (error: Exception) {
            inserted.forEach { runCatching { resolver.delete(it, null, null) } }
            throw error
        }
    }

    private fun checkRunning() {
        if (stopRequested.get()) throw CancellationException("Export cancelled")
    }

    fun cancel() {
        if (!exporting) return
        stopRequested.set(true)
        cancelling = true
        status = t("正在取消…", "Cancelling…")
        session?.let { FFmpegKit.cancel(it.sessionId) }
    }

    override fun onCleared() {
        stopRequested.set(true)
        session?.let { FFmpegKit.cancel(it.sessionId) }
    }
}

fun formatBytes(size: Long): String = when {
    size >= 1024 * 1024 -> "%.1f MiB".format(size / 1048576.0)
    size >= 1024 -> "%.1f KiB".format(size / 1024.0)
    else -> "$size B"
}
