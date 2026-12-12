package com.xingkong3027.zhendu

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class FfmpegPlanTest {
    private val source = VideoProbe(2, 18.0, 30.0, 640, 360)

    @Test fun copyTrimAndSplitPreservesTracksAndUsesTrimmedLength() {
        val plan = FfmpegPlan.create("source with spaces.mp4", File("part%03d.mp4"), source,
            ExportSpec(compress = false, longEdge = 640, trim = true, startMs = 2000,
                endMs = 10000, split = true, count = 2))
        val args = plan.arguments
        assertEquals("2.000000", args[args.indexOf("-ss") + 1])
        assertEquals("8.000000", args[args.indexOf("-t") + 1])
        assertEquals("0:2", args[args.indexOf("-map") + 1])
        assertEquals("copy", args[args.indexOf("-c:v") + 1])
        assertEquals("copy", args[args.indexOf("-c:a") + 1])
        assertEquals("4.000000", args[args.indexOf("-segment_times") + 1])
        assertFalse(args.any { it in listOf("-vf", "-crf", "-force_key_frames") })
    }

    @Test fun crfAndTimedSplitUseX264AndForceCutFrames() {
        val args = FfmpegPlan.create("source.mp4", File("part%03d.mp4"), source,
            ExportSpec(crf = 28, audio = Audio.Remove, split = true, splitMode = SplitMode.Duration, segmentMs = 4000)).arguments
        assertEquals("libx264", args[args.indexOf("-c:v") + 1])
        assertEquals("28", args[args.indexOf("-crf") + 1])
        assertEquals("expr:gte(t,n_forced*4.000000)", args[args.indexOf("-force_key_frames") + 1])
        assertTrue("-an" in args)
    }

    @Test fun copySizeWithoutCutUsesOneOutputAndNeverEncodes() {
        val plan = FfmpegPlan.create("input.mp4", File("part001.mp4"), source,
            ExportSpec(compress = false, split = true, splitMode = SplitMode.Size), sizeCuts = emptyList())
        assertFalse(plan.arguments.any { it == "-f" || it == "-t" || it == "-crf" })
        assertEquals("copy", plan.arguments[plan.arguments.indexOf("-c:v") + 1])
    }

    @Test fun vp9ProfileZeroUsesYuvColorMatrix() {
        fun args(matrix: String) = FfmpegPlan.create("input.mp4", File("output.webm"),
            source.copy(colorSpace = matrix), ExportSpec(codec = Codec.VP9, audio = Audio.Encode)).arguments
        val unspecified = args("")
        assertEquals("yuv420p", unspecified[unspecified.indexOf("-pix_fmt") + 1])
        assertEquals("bt709", unspecified[unspecified.indexOf("-colorspace") + 1])
        val explicit = args("bt2020nc")
        assertEquals("bt2020nc", explicit[explicit.indexOf("-colorspace") + 1])
    }
}
