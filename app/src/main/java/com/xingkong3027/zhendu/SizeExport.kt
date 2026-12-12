package com.xingkong3027.zhendu

import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFprobeSession
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import kotlin.math.roundToLong

class SizeExport(
    private val directory: File,
    private val extension: String,
    private val check: () -> Unit,
    private val run: (FfmpegPlan) -> Unit,
    private val probe: (File) -> VideoProbe
) {
    private fun part(number: Int) = File(directory, "part${number.toString().padStart(3, '0')}.$extension")

    fun process(input: File, info: VideoProbe, spec: ExportSpec) {
        val target = (spec.sizeMiB * 1048576).toLong()
        if (spec.compress) encodeParts(input, info, spec, target) else copyParts(input, info, spec, target)
    }

    private fun copyParts(input: File, info: VideoProbe, spec: ExportSpec, target: Long) {
        var source = input
        var actual = info
        if (spec.trim) {
            source = File(directory, "range.mkv")
            val prepare = spec.copy(split = false, audio = if (spec.audio == Audio.Remove) Audio.Remove else Audio.Copy)
            run(FfmpegPlan.create(input.absolutePath, source, info, prepare, fastStart = false))
            actual = probe(source)
        }
        val packetList = packetFile(source, "packet-index.txt", "stream_index,pts_time,dts_time,size,flags")
        try {
            val scanInfo = if (spec.audio == Audio.Remove) actual.copy(audioIndices = emptySet()) else actual
            val cuts = packetList.useLines { keyframeCuts(it, scanInfo, target, spec.sizeSafe, check) }
            if (cuts.size >= 1000) throw tooMany()
            val output = if (cuts.isEmpty()) part(1) else File(directory, "part%03d.$extension")
            run(FfmpegPlan.create(source.absolutePath, output, actual, spec.copy(trim = false), sizeCuts = cuts, fastStart = false))
        } finally {
            packetList.delete()
            if (source != input) source.delete()
        }
    }

    private fun encodeParts(input: File, info: VideoProbe, spec: ExportSpec, target: Long) {
        val start = if (spec.trim) spec.startMs / 1000.0 else 0.0
        val end = if (spec.trim) minOf(spec.endMs / 1000.0, info.videoDuration) else info.videoDuration
        val temporary = File(directory, "encoding.$extension")
        var position = start
        var threshold = sizeThreshold(target, spec.sizeSafe)
        var index = 1
        val tail = if (info.fps > 0) minOf(0.04, 0.5 / info.fps) else 0.02
        while (position < end - tail || index == 1 && position < end) {
            check()
            if (index > 1000) throw tooMany()
            val output = part(index)
            var attempt = 0
            var duration: Double
            while (true) {
                val partSpec = spec.copy(trim = true, split = false, startMs = (position * 1000).roundToLong())
                run(FfmpegPlan.create(input.absolutePath, temporary, info, partSpec, fileLimit = threshold,
                    endLimit = end, fastStart = false))
                val (first, span) = videoSpan(temporary)
                if (span < 0.01) throw EditorError("分段时长异常，请提高目标大小。", "Invalid segment duration. Increase the target size.")
                duration = span
                val args = FfmpegPlan.base + listOf("-i", temporary.absolutePath, "-map", "0", "-c", "copy", "-t",
                    decimal(first + span), "-avoid_negative_ts", "make_zero", "-flush_packets", "1", output.absolutePath)
                run(FfmpegPlan(args, span))
                if (!spec.sizeSafe || output.length() <= target) break
                if (++attempt >= 4) throw EditorError("分段重试后仍超出目标，请提高每段 MiB。", "A segment still exceeds the limit after retries. Increase the MiB per part.")
                threshold = maxOf(256 * 1024L, (threshold * minOf(0.85, target.toDouble() / output.length() * 0.92)).toLong())
            }
            temporary.delete()
            position += duration
            index++
        }
    }

    private fun videoSpan(input: File): Pair<Double, Double> {
        val packets = packetFile(input, "video-span.txt", "pts_time,duration_time", "v:0")
        try {
            var first = Double.POSITIVE_INFINITY
            var end = Double.NEGATIVE_INFINITY
            var previous: Double? = null
            var step = 0.0
            packets.useLines { lines -> lines.forEach { line ->
                check()
                val fields = packetFields(line)
                val pts = fields["pts_time"]?.toDoubleOrNull() ?: return@forEach
                previous?.let { if (pts > it) step = pts - it }
                previous = pts
                first = minOf(first, pts)
                end = maxOf(end, pts + (fields["duration_time"]?.toDoubleOrNull() ?: 0.0))
            } }
            if (!first.isFinite()) throw EditorError("未生成有效视频帧。", "No valid video frames were written.")
            return first to (if (end > first) end - first else step)
        } finally { packets.delete() }
    }

    private fun packetFile(input: File, name: String, fields: String, stream: String? = null): File {
        val arguments = buildList {
            if (stream != null) addAll(listOf("-select_streams", stream))
            addAll(listOf("-show_packets", "-show_entries", "packet=$fields", "-of", "compact=p=0:nk=0"))
        }
        return probeToFile(input, arguments, name, check)
    }

    private fun tooMany() = EditorError("预计超过 1000 段，请提高目标大小。", "More than 1,000 parts. Increase the target size.")
}

fun probeToFile(input: File, args: List<String>, name: String, check: () -> Unit): File {
    val output = File(input.parentFile, name)
    check()
    output.bufferedWriter().use { writer ->
        val session = FFprobeSession.create((listOf("-v", "quiet") + args + input.absolutePath).toTypedArray(), null) { log ->
            writer.write(log.message)
        }
        FFmpegKitConfig.ffprobeExecute(session)
        // Wait for the last log callbacks before closing the spool file.
        session.getAllLogs(5000)
        check()
        if (!ReturnCode.isSuccess(session.returnCode)) {
            android.util.Log.w("ZhenDu", "ffprobe: ${session.returnCode} ${session.output.orEmpty().takeLast(1000)} ${session.failStackTrace}")
            throw EditorError("无法读取视频检查信息。", "Could not read video verification data.")
        }
    }
    if (output.length() == 0L) throw EditorError("无法读取视频检查信息。", "Could not read video verification data.")
    return output
}
