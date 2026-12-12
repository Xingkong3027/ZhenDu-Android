package com.xingkong3027.zhendu

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File

class ExportDeviceTest {
    private val preferences get() = InstrumentationRegistry.getInstrumentation().targetContext
        .getSharedPreferences("editor-v1", Context.MODE_PRIVATE)
    private var previousSpec: String? = null

    @Before fun rememberEditorSpec() {
        previousSpec = preferences.getString("last", null)
    }

    @After fun restoreEditorSpec() {
        preferences.edit().putString("last", previousSpec).commit()
    }

    @Test fun addPickerFixture() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(app.filesDir, "zhendu-test-source.mp4")
        assertTrue(source.isFile)
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "ZhenDu-ARM64-test-20261212.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/帧渡")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values))
        try {
            resolver.openOutputStream(uri)!!.use { to -> source.inputStream().use { it.copyTo(to) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            assertEquals(1, resolver.update(uri, values, null, null))
            File(app.filesDir, "zhendu-picker-fixture.txt").writeText(uri.toString())
        } catch (error: Throwable) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    @Test fun removePickerFixture() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val record = File(app.filesDir, "zhendu-picker-fixture.txt")
        if (record.isFile) {
            app.contentResolver.delete(Uri.parse(record.readText()), null, null)
            record.delete()
        }
    }

    @Test fun compareExports() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val source = File(app.filesDir, "zhendu-test-source.mp4")
        assertEquals(6192903L, source.length())
        val encoder = FFmpegKit.executeWithArguments(arrayOf("-hide_banner", "-encoders"))
        assertTrue(ReturnCode.isSuccess(encoder.returnCode))
        Codec.entries.forEach { assertTrue(it.encoder, encoder.output.contains(it.encoder)) }
        val editor = VideoEditor(app)
        instrumentation.runOnMainSync { editor.choose(Uri.fromFile(source)) }
        waitUntil { !editor.loading }
        val duration = onMain { editor.source?.duration }
        assertNotNull(onMain { editor.status }, duration)
        val configs = mapOf(
            "crf23" to ExportSpec(crf = 23),
            "copy-ab" to ExportSpec(compress = false, trim = true, startMs = 2000, endMs = 10000),
            "copy-ab-split" to ExportSpec(compress = false, trim = true, startMs = 2000, endMs = 10000, split = true),
            "copy-duration" to ExportSpec(compress = false, split = true, splitMode = SplitMode.Duration, segmentMs = 6000),
            "copy-size" to ExportSpec(compress = false, trim = true, startMs = 2000, endMs = 10000,
                split = true, splitMode = SplitMode.Size, sizeMiB = 1.0),
            "encode-size" to ExportSpec(crf = 23, split = true, splitMode = SplitMode.Size, sizeMiB = 1.0),
            "hevc" to ExportSpec(codec = Codec.HEVC, trim = true, endMs = 1500),
            "vp9" to ExportSpec(codec = Codec.VP9, trim = true, endMs = 1500, preset = "veryfast", audio = Audio.Encode),
            "av1" to ExportSpec(codec = Codec.AV1, trim = true, endMs = 1500, preset = "veryfast"),
            "triple-h264" to ExportSpec(crf = 23, trim = true, startMs = 2000, endMs = 10000, split = true),
            "triple-hevc" to ExportSpec(codec = Codec.HEVC, crf = 26, preset = "fast",
                trim = true, startMs = 1000, endMs = 7000, split = true, splitMode = SplitMode.Duration, segmentMs = 2000),
            "triple-custom" to ExportSpec(crf = 25, longEdge = -1, width = 480, height = 270, fps = 24.0,
                color = ColorRange.Limited, audio = Audio.Encode, audioKbps = 96, container = Container.MKV,
                trim = true, startMs = 1000, endMs = 9000, split = true, count = 4)
        )
        val selected = InstrumentationRegistry.getArguments().getString("exportCases")?.split(",")
        for ((label, config) in configs.filterKeys { selected == null || it in selected }) {
            println("ZHENDU_CASE $label")
            val started = System.nanoTime()
            instrumentation.runOnMainSync {
                editor.dismissCompletion()
                editor.update { config.copy(endMs = if (config.trim) config.endMs else duration!!) }
                editor.export()
            }
            waitUntil { !editor.exporting }
            val results = onMain { editor.outputs }
            if (config.splitMode == SplitMode.Size) {
                assertTrue("$label: ${onMain { editor.status }}", results.size > 1)
                assertTrue(results.all { it.bytes in 1..1048576 })
            } else assertEquals("$label: ${onMain { editor.status }}", when (label) {
                "copy-ab-split", "triple-h264" -> 2
                "copy-duration", "triple-hevc" -> 3
                "triple-custom" -> 4
                else -> 1
            }, results.size)
            results.forEachIndexed { index, item ->
                val output = File(app.filesDir, "zhendu-test-$label-$index.${item.name.substringAfterLast('.')}")
                try {
                    app.contentResolver.openInputStream(item.uri)!!.use { input ->
                        output.outputStream().use { input.copyTo(it) }
                    }
                } finally {
                    app.contentResolver.delete(item.uri, null, null)
                }
                println("ZHENDU_RESULT $label $index ${item.durationMs} ${item.bytes} elapsed_ms=${(System.nanoTime() - started) / 1_000_000}")
            }
        }
    }

    @Test fun rejectsOversizedStreamCopyWhenSafe() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val source = File(app.filesDir, "zhendu-test-sparse.mp4")
        assertTrue(source.isFile)
        val editor = VideoEditor(app)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { editor.choose(Uri.fromFile(source)) }
        waitUntil { !editor.loading }
        assertNotNull(onMain { editor.source })
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            editor.update { it.copy(compress = false, split = true, splitMode = SplitMode.Size, sizeMiB = 1.0) }
            editor.export()
        }
        waitUntil { !editor.exporting }
        assertTrue(onMain { editor.outputs }.isEmpty())
        val status = onMain { editor.status }
        assertTrue(status, status.contains("关键帧") || status.contains("keyframe"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            editor.update { it.copy(sizeSafe = false) }
            editor.export()
        }
        waitUntil { !editor.exporting }
        val results = onMain { editor.outputs }
        try {
            assertTrue(onMain { editor.status }, results.any { it.bytes > 1048576 })
            assertTrue(onMain { editor.warning }.isNotBlank())
        } finally {
            results.forEach { app.contentResolver.delete(it.uri, null, null) }
        }
    }

    private fun waitUntil(ready: () -> Boolean) {
        repeat(600) {
            if (onMain(ready)) return
            Thread.sleep(100)
        }
        fail("Timed out waiting for editor")
    }

    private fun <T> onMain(value: () -> T): T {
        var result = Result.failure<T>(IllegalStateException("Not executed"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(value) }
        return result.getOrThrow()
    }
}
