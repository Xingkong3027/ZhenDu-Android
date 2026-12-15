package com.xingkong3027.zhendu

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

internal data class PreparedTrim(val video: File, val start: Double, val length: Double, val mode: Mode) {
    enum class Mode { Copy, Smart, Reencoded, GalleryCompatible }

    fun label(en: Boolean) = when (mode) {
        Mode.Copy -> choose(en, "精确流复制", "Precise stream copy")
        Mode.Smart -> choose(en, "仅重编码边界", "Boundary-only encoding")
        Mode.Reencoded -> choose(en, "所选区间已重编码", "Selected range re-encoded")
        Mode.GalleryCompatible -> choose(en, "所选区间已重编码以兼容系统相册", "Selected range re-encoded for gallery compatibility")
    }
}

internal class PreciseTrim(private val check: () -> Unit, private val run: (FfmpegPlan) -> Unit,
                           private val probe: (File) -> VideoProbe,
                           private val scanPackets: (File, List<String>, File) -> File) {
    private data class Packet(val pts: Double, val offset: Long, val bytes: Long, val key: Boolean)

    private fun readPackets(file: File, index: Int, consume: (Packet) -> Unit) {
        val list = scanPackets(file, listOf("-select_streams", index.toString(), "-show_packets",
            "-show_entries", "packet=pts_time,pos,size,flags", "-of", "compact=p=0:nk=0"), File(file.parentFile, "precise-packets.txt"))
        try {
            list.useLines { lines ->
                lines.forEach { line ->
                    check()
                    val fields = packetFields(line)
                    val pts = fields["pts_time"]?.toDoubleOrNull() ?: return@forEach
                    consume(Packet(pts, fields["pos"]?.toLongOrNull() ?: -1,
                        fields["size"]?.toLongOrNull() ?: 0, fields["flags"].orEmpty().contains('K')))
                }
            }
        } finally { list.delete() }
    }

    private fun isIdr(file: RandomAccessFile, packet: Packet, width: Int): Boolean {
        if (packet.offset < 0 || packet.bytes < width + 1) return false
        file.seek(packet.offset)
        var remaining = packet.bytes
        while (remaining >= width + 1) {
            var length = 0L
            repeat(width) { length = length * 256 + file.readUnsignedByte() }
            if (length !in 1..remaining - width) return false
            val unit = file.readUnsignedByte() and 31
            if (unit in 1..5) return unit == 5
            file.seek(file.filePointer + length - 1)
            remaining -= width + length
        }
        return false
    }

    fun prepare(source: File, info: VideoProbe, spec: ExportSpec, directory: File, canSplice: Boolean,
                galleryRecognizesVideo: (File) -> Boolean): PreparedTrim {
        val origin = info.startTime
        val start = spec.startMs / 1000.0 + origin
        val end = minOf(spec.endMs / 1000.0, info.videoDuration) + origin
        val epsilon = 0.000001
        val sourceEnd = info.videoDuration + origin
        val shots = mutableListOf<Double>()
        val idrs = mutableListOf<Double>()
        var endIsKey = false
        var pastEndInDecodeOrder = false
        var prefixIsIndependent = true
        RandomAccessFile(source, "r").use { raw ->
            readPackets(source, info.streamIndex) { packet ->
                val selected = packet.pts >= start - epsilon && packet.pts < end - epsilon
                if (selected) shots += packet.pts
                if (packet.pts >= end - epsilon) pastEndInDecodeOrder = true
                if (selected && pastEndInDecodeOrder) prefixIsIndependent = false
                if (canSplice && info.nalLength in setOf(1, 2, 4) && packet.key &&
                    (selected || abs(packet.pts - end) < epsilon) && isIdr(raw, packet, info.nalLength)) {
                    if (selected) idrs += packet.pts else endIsKey = true
                }
            }
        }
        val selected = shots.distinct().sorted()
        if (selected.isEmpty()) throw EditorError("范围内没有可导出的视频帧。", "No video frames in the selected range.")
        val first = selected.first()
        val length = end - first
        val timescale = info.timeBase.removePrefix("1/").toIntOrNull() ?: 0
        val cfr = info.fps > 0 && selected.zipWithNext().all { (a, b) -> abs(b - a - 1 / info.fps) < 0.0001 }
        val supported = canSplice && info.videoCodec == "h264" && info.pixelFormat == "yuv420p" &&
            info.fieldOrder in setOf("", "unknown", "progressive") && info.transfer !in setOf("smpte2084", "arib-std-b67") &&
            info.aspectRatio in setOf("", "N/A", "0:1", "1:1") && info.rotation % 360 == 0 && timescale > 0 && cfr

        fun render(output: File, at: Double, count: Int, encoder: String, boundary: Boolean = false) {
            val args = buildList {
                addAll(FfmpegPlan.base)
                if (encoder != "copy") addAll(listOf("-noautorotate", "-threads", "1"))
                addAll(listOf("-ss", decimal(at - origin, 9), "-i", source.absolutePath,
                    "-map", "0:${info.streamIndex}", "-an", "-sn", "-frames:v", count.toString(), "-c:v", encoder))
                if (encoder != "copy") addAll(listOf("-crf", "16", "-fps_mode", "passthrough"))
                if (encoder in setOf("libx264", "libx265")) addAll(listOf("-preset", "fast"))
                if (encoder == "libx265") addAll(listOf("-x265-params", "pools=none:frame-threads=1"))
                if (encoder == "libvpx-vp9") addAll(listOf("-b:v", "0", "-threads", "1", "-pix_fmt", "yuv420p",
                    "-colorspace", info.colorSpace.takeIf { it in setOf("bt709", "smpte170m", "bt2020nc") } ?: "bt709"))
                if (encoder == "libaom-av1") addAll(listOf("-b:v", "0", "-threads", "1", "-usage", "realtime", "-cpu-used", "7"))
                if (boundary) addAll(listOf("-pix_fmt", "yuv420p"))
                if (output.extension == "mp4") addAll(listOf("-video_track_timescale", timescale.toString()))
                add(output.absolutePath)
            }
            run(FfmpegPlan(args, length))
        }

        fun verify(file: File) {
            val result = probe(file)
            val actual = mutableListOf<Double>()
            readPackets(file, result.streamIndex) { actual += it.pts }
            actual.sort()
            check(actual.size == selected.size && actual.indices.all {
                abs(actual[it] - actual.first() - (selected[it] - first)) < 0.002
            }) { "Output frame count or timestamps do not match the selected range." }
            run(FfmpegPlan(listOf("-hide_banner", "-loglevel", "error", "-xerror", "-nostdin", "-i", file.absolutePath,
                "-map", "0:v:0", "-fps_mode", "passthrough", "-f", "null", "-"), length))
        }

        val folder = File(directory, "precise").apply { mkdir() }
        val spliced = try {
            check(supported) { "The source stream is outside the supported H.264 MP4 splice formats." }
            check(idrs.isNotEmpty()) { "No independent H.264 keyframe was found in the selected range." }
            val headEnd = idrs.min()
            val tailStart = if (endIsKey || end >= sourceEnd - epsilon) end else idrs.max()
            val head = selected.count { it < headEnd - epsilon }
            // Inside a single GOP, an IDR-aligned prefix may also be cut without re-encoding.
            // The final verification rejects a prefix whose B-frame dependencies cross the cut.
            val copyEnd = if (head == 0 && tailStart == headEnd && prefixIsIndependent) end else tailStart
            val middle = selected.count { it >= headEnd - epsilon && it < copyEnd - epsilon }
            val tail = selected.size - head - middle
            check(middle > 0) { "No complete independently decodable GOP is available to copy." }
            val parts = mutableListOf<File>()
            if (head > 0) parts += File(folder, "head.mp4").also { render(it, first, head, "libx264", true) }
            parts += File(folder, "middle.mp4").also { render(it, headEnd, middle, "copy") }
            if (tail > 0) parts += File(folder, "tail.mp4").also { render(it, tailStart, tail, "libx264", true) }
            val joined = if (parts.size == 1) parts.single() else {
                val script = File(folder, "concat.txt").apply {
                    writeText("ffconcat version 1.0\n" + parts.joinToString("") { "file ${it.name}\n" })
                }
                File(folder, "video.mp4").also {
                    run(FfmpegPlan(FfmpegPlan.base + listOf("-f", "concat", "-safe", "1", "-i", script.absolutePath,
                        "-c:v", "copy", "-tag:v", "avc3", it.absolutePath), length))
                }
            }
            verify(joined)
            PreparedTrim(joined, first - origin, length, if (parts.size > 1) PreparedTrim.Mode.Smart else PreparedTrim.Mode.Copy)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!spec.allowTrimReencode) throw EditorError(
                "无法安全完成精确拼接。可允许整段重编码，或关闭精确截取。\n${error.message.orEmpty()}",
                "Could not produce a safe precise splice. Allow full re-encoding or turn off precise trim.\n${error.message.orEmpty()}")
            null
        }
        val needsGalleryEncode = spliced?.mode == PreparedTrim.Mode.Smart && spec.allowTrimReencode &&
            !galleryRecognizesVideo(spliced.video)
        if (spliced != null && !needsGalleryEncode) return spliced
        val encoder = when (info.videoCodec) {
            "h264" -> Codec.H264.encoder
            "hevc" -> Codec.HEVC.encoder
            "vp9" -> Codec.VP9.encoder
            "av1" -> Codec.AV1.encoder
            else -> throw EditorError("此源编码暂不支持精确截取重编码，请开启压缩并选择输出编码。",
                "Enable compression and choose an output codec for this source.")
        }
        val encoded = File(folder, "encoded.mkv")
        render(encoded, first, selected.size, encoder, boundary = needsGalleryEncode)
        verify(encoded)
        return PreparedTrim(encoded, first - origin, length,
            if (needsGalleryEncode) PreparedTrim.Mode.GalleryCompatible else PreparedTrim.Mode.Reencoded)
    }
}
