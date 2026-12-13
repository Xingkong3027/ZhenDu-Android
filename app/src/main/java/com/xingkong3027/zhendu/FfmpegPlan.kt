package com.xingkong3027.zhendu

import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

enum class SplitMode { Count, Duration, Size }
enum class Codec(val title: String, val encoder: String, val maxCrf: Int) {
    H264("H.264", "libx264", 51), HEVC("H.265", "libx265", 51),
    VP9("VP9", "libvpx-vp9", 63), AV1("AV1", "libaom-av1", 63)
}
enum class Audio { Copy, Encode, Remove }
enum class ColorRange { Source, Limited, Full }
enum class Container(val extension: String) {
    Auto(""), MP4("mp4"), MKV("mkv"), WebM("webm"), MOV("mov"), TS("ts"), Copy("")
}

val presets = listOf("ultrafast", "veryfast", "fast", "medium", "slow", "veryslow")

data class ExportSpec(
    val compress: Boolean = true,
    val codec: Codec = Codec.H264,
    val crf: Int = 23,
    val preset: String = "medium",
    val longEdge: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Double = 0.0,
    val customFps: Boolean = false,
    val color: ColorRange = ColorRange.Source,
    val audio: Audio = Audio.Copy,
    val audioKbps: Int = 128,
    val container: Container = Container.Auto,
    val copySubtitles: Boolean = true,
    val trim: Boolean = false,
    val startMs: Long = 0,
    val endMs: Long = 0,
    val preciseTrim: Boolean = false,
    val allowTrimReencode: Boolean = false,
    val throughEnd: Boolean = true,
    val split: Boolean = false,
    val splitMode: SplitMode = SplitMode.Count,
    val count: Int = 2,
    val segmentMs: Long = 30_000,
    val sizeMiB: Double = 100.0,
    val sizeSafe: Boolean = true
) {
    fun summary(en: Boolean): String = buildList {
        add(if (compress) choose(en, "${codec.title} 重编码 · CRF $crf", "${codec.title} re-encode · CRF $crf")
            else if (trim && preciseTrim) choose(en, "精确截取 · 按需编码", "Precise trim · encode as needed")
            else if (audio == Audio.Encode) choose(en, "视频流复制", "Video stream copy")
            else choose(en, "视频流复制 · 无重新编码", "Video stream copy · no re-encoding"))
        if (audio == Audio.Remove) add(choose(en, "移除音频", "Remove audio"))
        if (audio == Audio.Encode) add(choose(en, "音频转码 · $audioKbps kbps", "Audio encode · $audioKbps kbps"))
        if (trim) add(if (split) choose(en, "先截取 A/B", "Trim A/B first") else choose(en, "截取 A/B", "Trim A/B"))
        if (split) add(when (splitMode) {
            SplitMode.Count -> choose(en, "分割 · $count 段", "Split · $count parts")
            SplitMode.Duration -> choose(en, "分割 · ${compact(segmentMs / 1000.0)} 秒/段", "Split · ${compact(segmentMs / 1000.0)} s/part")
            SplitMode.Size -> choose(en, "分割 · ${compact(sizeMiB)} MiB/段", "Split · ${compact(sizeMiB)} MiB/part")
        }.let { if (trim) choose(en, "再$it", "then $it") else it })
    }.joinToString(" · ")

    fun containerFor(sourceExtension: String): String {
        val supported = setOf("mp4", "mkv", "mov", "webm", "ts", "m4v", "avi", "flv", "wmv", "mpg", "mpeg", "m2ts", "mts")
        return when (container) {
            Container.Copy -> sourceExtension.takeIf { it in supported }
                ?: throw EditorError("无法复制源容器，请手动选择输出容器。", "The source container cannot be copied. Select an output container.")
            Container.Auto -> if (compress) when (codec) {
                Codec.VP9 -> "webm"
                Codec.AV1 -> "mkv"
                else -> "mp4"
            } else sourceExtension.takeIf { it in supported } ?: "mkv"
            else -> container.extension
        }
    }
}

class EditorError(val zh: String, val en: String) : IllegalStateException(en)
fun choose(english: Boolean, zh: String, en: String) = if (english) en else zh

data class VideoProbe(
    val streamIndex: Int, val duration: Double, val fps: Double, val width: Int, val height: Int,
    val startTime: Double = 0.0, val videoCodec: String = "", val audioIndices: Set<Int> = emptySet(),
    val videoDuration: Double = duration, val colorSpace: String = "", val pixelFormat: String = "",
    val timeBase: String = "", val nalLength: Int = 0, val fieldOrder: String = "",
    val transfer: String = "", val aspectRatio: String = "", val rotation: Int = 0,
    val subtitles: Map<Int, String> = emptyMap()
) {
    fun compatibleSubtitles(extension: String): Set<Int> {
        val codecs = when (extension) {
            "mp4", "m4v", "mov" -> setOf("mov_text")
            "mkv" -> setOf("subrip", "srt", "text", "ass", "ssa", "webvtt", "hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle")
            "webm" -> setOf("webvtt")
            "ts", "mts", "m2ts" -> setOf("dvb_subtitle", "dvb_teletext")
            else -> emptySet()
        }
        return subtitles.filterValues { it in codecs }.keys
    }
}

data class FfmpegPlan(val arguments: List<String>, val duration: Double) {
    companion object {
        val base = listOf("-hide_banner", "-loglevel", "warning", "-nostdin", "-y")

        fun create(input: String, output: File, source: VideoProbe, spec: ExportSpec, sizeCuts: List<Double>? = null,
                   fileLimit: Long? = null, endLimit: Double? = null, fastStart: Boolean = true,
                   encodeBeforeSplit: Boolean = false, videoTag: String? = null): FfmpegPlan {
            val start = if (spec.trim) spec.startMs / 1000.0 else 0.0
            val end = endLimit ?: if (spec.trim) minOf(spec.endMs / 1000.0, source.duration) else source.duration
            val length = end - start
            if (length <= 0.0) throw EditorError("B 点必须晚于 A 点。", "Point B must be after A.")
            if (spec.split && spec.splitMode == SplitMode.Duration && length / (spec.segmentMs / 1000.0) > 1000) {
                throw EditorError("预计超过 1000 段，请提高每段时长。", "More than 1,000 parts. Increase the segment duration.")
            }
            val extension = output.extension.lowercase(Locale.ROOT)
            if (extension == "webm" && (if (spec.compress) spec.codec !in listOf(Codec.VP9, Codec.AV1)
                else source.videoCodec !in setOf("vp8", "vp9", "av1"))) {
                throw EditorError("WebM 仅支持 VP8、VP9、AV1，请更换容器或编码。", "WebM requires VP8, VP9 or AV1. Choose a different container or codec.")
            }
            val segmented = sizeCuts?.isNotEmpty() ?: spec.split
            val args = buildList {
                addAll(base)
                if (start > 0) addAll(listOf("-ss", decimal(start)))
                addAll(listOf("-i", input, "-map", "0:${source.streamIndex}"))
                if (spec.audio != Audio.Remove) addAll(listOf("-map", "0:a?"))
                if (spec.copySubtitles) addAll(subtitleCopyArgs(source.compatibleSubtitles(extension), 0))
                addAll(listOf("-map_metadata", "0", "-map_chapters", if (spec.trim || spec.split) "-1" else "0"))
                if (spec.compress) {
                    val speed = presets.indexOf(spec.preset).coerceAtLeast(0)
                    addAll(listOf("-c:v", spec.codec.encoder, "-crf", spec.crf.toString()))
                    if (spec.codec in listOf(Codec.H264, Codec.HEVC)) addAll(listOf("-preset", presets[speed]))
                    else {
                        val cpu = listOf(8, 7, 5, 3, 2, 0)[speed]
                        val used = if (spec.codec == Codec.AV1) maxOf(7, cpu) else minOf(5, cpu)
                        addAll(listOf("-cpu-used", used.toString(), "-b:v", "0", "-threads", "1", "-row-mt", "0", "-lag-in-frames", "0"))
                        if (spec.codec == Codec.VP9) {
                            // VP9 profile 0 stores 4:2:0 YUV and cannot signal an RGB matrix.
                            val matrix = source.colorSpace.takeIf { it in setOf("bt709", "bt470bg", "smpte170m",
                                "smpte240m", "bt2020nc", "bt2020c") } ?: "bt709"
                            addAll(listOf("-deadline", "good", "-auto-alt-ref", "0", "-pix_fmt", "yuv420p",
                                "-colorspace", matrix))
                        } else addAll(listOf("-usage", "realtime"))
                    }
                    if (spec.codec == Codec.HEVC) addAll(listOf("-x265-params", "pools=none:frame-threads=1"))
                    var width = spec.width.takeIf { spec.longEdge == -1 } ?: 0
                    var height = spec.height.takeIf { spec.longEdge == -1 } ?: 0
                    val long = maxOf(source.width, source.height)
                    if (spec.longEdge in 1 until long) {
                        val scale = spec.longEdge.toDouble() / long
                        width = (source.width * scale / 2).roundToInt().coerceAtLeast(1) * 2
                        height = (source.height * scale / 2).roundToInt().coerceAtLeast(1) * 2
                    }
                    if (width > 0 || height > 0 || spec.color != ColorRange.Source) {
                        var scale = if (width > 0 || height > 0) "scale=${if (width > 0) width else -2}:${if (height > 0) height else -2}" else "scale=iw:ih"
                        if (spec.color != ColorRange.Source) {
                            val range = if (spec.color == ColorRange.Limited) "tv" else "pc"
                            scale += ":in_range=auto:out_range=$range"
                            addAll(listOf("-color_range", range))
                        }
                        addAll(listOf("-vf", scale))
                    }
                    if (spec.fps > 0) addAll(listOf("-r", decimal(spec.fps)))
                } else addAll(listOf("-c:v", "copy"))
                if (videoTag != null && extension in setOf("mp4", "mov", "m4v")) addAll(listOf("-tag:v", videoTag))
                addAll(when (spec.audio) {
                    Audio.Copy -> listOf("-c:a", "copy")
                    Audio.Encode -> listOf("-c:a", if (extension == "webm") "libopus" else "aac", "-b:a", "${spec.audioKbps}k")
                    Audio.Remove -> listOf("-an")
                })
                if (sizeCuts == null) addAll(listOf("-t", decimal(length)))
                if (fileLimit != null) addAll(listOf("-fs", fileLimit.toString()))
                if ((!spec.compress && sizeCuts == null) || fileLimit != null) addAll(listOf("-avoid_negative_ts", "make_zero"))
                if (segmented && spec.compress) {
                    val interval = if (spec.splitMode == SplitMode.Count) length / spec.count else spec.segmentMs / 1000.0
                    val forced = if (spec.splitMode == SplitMode.Count) {
                        (1 until spec.count).joinToString(",") { decimal(interval * it) }
                    } else if (spec.codec == Codec.HEVC) {
                        val count = kotlin.math.ceil(length / interval).toInt()
                        (1 until count).joinToString(",") { decimal(interval * it) }
                    } else "expr:gte(t,n_forced*${decimal(interval)})"
                    if (forced.isNotEmpty()) addAll(listOf("-force_key_frames", forced))
                }
                if (segmented && !encodeBeforeSplit) {
                    val byCount = spec.splitMode == SplitMode.Count
                    val interval = if (byCount) length / spec.count else spec.segmentMs / 1000.0
                    val cuts = sizeCuts?.joinToString(",") { decimal(it) }
                        ?: (1 until spec.count).joinToString(",") { decimal(interval * it) }
                    addAll(listOf("-f", "segment", "-reset_timestamps", "1", "-segment_start_number", "1", "-reference_stream", "v:0"))
                    val fps = spec.fps.takeIf { spec.compress && it > 0 } ?: source.fps
                    if (fps > 0) addAll(listOf("-segment_time_delta", decimal(0.5 / fps, 9)))
                    addAll(if (sizeCuts != null || byCount) listOf("-segment_times", cuts)
                        else listOf("-segment_time", decimal(interval)))
                    addAll(listOf("-segment_format_options", "flush_packets=1"))
                } else {
                    if (fastStart && extension in setOf("mp4", "mov", "m4v")) addAll(listOf("-movflags", "+faststart"))
                    addAll(listOf("-flush_packets", "1"))
                }
                add(output.absolutePath)
            }
            return FfmpegPlan(args, length)
        }
    }
}

internal fun subtitleCopyArgs(streams: Set<Int>, input: Int): List<String> = buildList {
    if (streams.isEmpty()) return@buildList
    streams.forEach { addAll(listOf("-map", "$input:$it")) }
    addAll(listOf("-c:s", "copy"))
}

internal fun exportProgress(elapsedMs: Double, durationMs: Double): Long {
    if (!elapsedMs.isFinite() || !durationMs.isFinite() || durationMs <= 0 || elapsedMs >= durationMs) return -1
    return (100 * elapsedMs.coerceAtLeast(0.0) / durationMs).toLong()
}

internal fun subtitleWindow(start: Double, length: Double): String {
    val a = decimal(start, 9)
    val b = decimal(start + length, 9)
    return "noise=amount=0:drop=lte((pts+duration)*tb\\,$a)+gte(pts*tb\\,$b)," +
        "setts=pts=max(PTS-$a/TB\\,0):dts=max(DTS-$a/TB\\,0):" +
        "duration=min(PTS+DURATION\\,$b/TB)-max(PTS\\,$a/TB)"
}

fun sizeThreshold(bytes: Long, safe: Boolean): Long = (bytes * when {
    !safe -> 0.99
    bytes < 8L * 1048576 -> 0.70
    bytes < 32L * 1048576 -> 0.88
    else -> 0.96
}).toLong()

fun keyframeCuts(lines: Sequence<String>, source: VideoProbe, target: Long, safe: Boolean, check: () -> Unit): List<Double> {
    val effective = sizeThreshold(target, safe)
    var total = 0L
    var origin = 0L
    var lastTime = 0.0
    var previous: Pair<Double, Long>? = null
    val cuts = mutableListOf<Double>()
    fun cut(point: Pair<Double, Long>) {
        if (point.first > lastTime + 0.02) {
            lastTime = point.first
            origin = point.second
            cuts += lastTime
        }
    }
    for (line in lines) {
        check()
        val fields = packetFields(line)
        val index = fields["stream_index"]?.toIntOrNull() ?: continue
        if (index != source.streamIndex && index !in source.audioIndices && index !in source.subtitles) continue
        total += fields["size"]?.toLongOrNull() ?: 0
        val pts = (fields["pts_time"]?.toDoubleOrNull() ?: fields["dts_time"]?.toDoubleOrNull())
            ?.minus(source.startTime)
        if (safe && total - origin >= effective) {
            previous?.takeIf { it.first > lastTime + 0.02 }?.let { cut(it); previous = null }
        }
        if (index == source.streamIndex && pts != null && pts > lastTime + 0.02 && fields["flags"].orEmpty().contains('K')) {
            val current = pts to total
            if (total - origin >= effective) {
                val chosen = previous?.takeIf { kotlin.math.abs(it.second - origin - effective) <= kotlin.math.abs(total - origin - effective) }
                    ?: current
                cut(chosen)
                previous = current.takeIf { it != chosen }
            } else previous = current
        }
    }
    return cuts.filter { it > 0.02 && it < source.duration - 0.02 }
}

fun packetFields(line: String) = line.split('|').mapNotNull { item ->
    val split = item.indexOf('=')
    if (split < 0) null else item.substring(0, split) to item.substring(split + 1)
}.toMap()

fun decimal(value: Double, digits: Int = 6) = String.format(Locale.ROOT, "%.${digits}f", value)
fun compact(value: Double) = decimal(value, 3).trimEnd('0').trimEnd('.')
