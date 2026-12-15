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
import java.util.UUID

class ExportDeviceTest {
    private val preferences get() = InstrumentationRegistry.getInstrumentation().targetContext
        .getSharedPreferences("editor-v1", Context.MODE_PRIVATE)
    private var previousSpec: String? = null
    private var previousImportAction: String? = null
    private var previousHaptics: Boolean? = null

    @Before fun rememberEditorSpec() {
        previousSpec = preferences.getString("last", null)
        previousImportAction = preferences.getString("import-action", null)
        previousHaptics = preferences.getBoolean("haptics-enabled", true).takeIf { preferences.contains("haptics-enabled") }
        preferences.edit().remove("import-action").putBoolean("haptics-enabled", false).commit()
    }

    @After fun restoreEditorSpec() {
        val edit = preferences.edit().putString("last", previousSpec).putString("import-action", previousImportAction)
        previousHaptics?.let { edit.putBoolean("haptics-enabled", it) } ?: edit.remove("haptics-enabled")
        edit.commit()
    }

    @Test fun addPickerFixture() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val useSubtitles = InstrumentationRegistry.getArguments().getString("fixture") == "subtitles"
        val source = File(app.filesDir, if (useSubtitles) "zhendu-test-subtitles.mp4" else "zhendu-test-source.mp4")
        assertTrue(source.isFile)
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, if (useSubtitles)
                "ZhenDu-QA-embedded-subtitles-with-a-very-long-file-name-for-horizontal-buttons.mp4"
                else "ZhenDu-ARM64-test-20261212.mp4")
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
            File(app.filesDir, if (useSubtitles) "zhendu-caption-fixture.txt" else "zhendu-picker-fixture.txt")
                .writeText(uri.toString())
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

    @Test fun importsMultipleMediaUris() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val files = listOf("zhendu-precise-fixture.mp4", "zhendu-test-short-batch.mp4")
        val shared = files.mapIndexed { index, name ->
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "ZhenDu-QA-picker-${index + 1}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/帧渡")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = app.contentResolver
            val uri = checkNotNull(resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
            resolver.openOutputStream(uri)!!.use { output -> File(app.filesDir, name).inputStream().use { it.copyTo(output) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            uri
        }
        File(app.filesDir, "zhendu-batch-picker-fixtures.txt").writeText(shared.joinToString("\n"))
        val editor = onMain { newEditor(app) }
        onMain { editor.accept(shared + shared.first()) }
        waitUntil { !editor.loading }
        assertEquals(2, onMain { editor.drafts.size })
    }

    @Test fun repeatImportCanAskAppendReplaceOrCancel() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val first = app.filesDir.resolve("zhendu-test-short-batch.mp4")
        val second = app.filesDir.resolve("zhendu-test-batch-third.mp4")
        val missing = app.filesDir.resolve("zhendu-missing-import-fixture.mp4")
        assertTrue(first.isFile && second.isFile)
        val editor = onMain { newEditor(app) }
        assertEquals(ImportAction.Ask, onMain { editor.importAction })
        onMain { editor.choose(Uri.fromFile(first)) }
        waitUntil { !editor.loading }
        val original = onMain { editor.drafts.single() }

        onMain { editor.choose(Uri.fromFile(second)) }
        waitUntil { editor.importPromptCount == 1 }
        onMain { editor.decideImport(null) }
        waitUntil { !editor.loading }
        assertEquals(listOf(original), onMain { editor.drafts })

        onMain { editor.choose(Uri.fromFile(second)) }
        waitUntil { editor.importPromptCount == 1 }
        onMain { editor.decideImport(ImportAction.Add) }
        waitUntil { !editor.loading }
        assertEquals(listOf(first.name, second.name), onMain { editor.drafts.map { it.source.name } })

        onMain { editor.changeImportAction(ImportAction.Replace); editor.choose(Uri.fromFile(missing)) }
        waitUntil { !editor.loading }
        assertEquals(2, onMain { editor.drafts.size })
        onMain { editor.choose(Uri.fromFile(second)) }
        waitUntil { !editor.loading }
        assertEquals(second.name, onMain { editor.drafts.single().source.name })

        onMain { editor.changeImportAction(ImportAction.Add); editor.choose(Uri.fromFile(first)) }
        waitUntil { !editor.loading }
        assertEquals(listOf(second.name, first.name), onMain { editor.drafts.map { it.source.name } })
        assertTrue(first.isFile && second.isFile)
        assertEquals(ImportAction.Add, onMain { EditorSettings(app).importAction })
        onMain { editor.changeHaptics(true) }
        assertTrue(EditorSettings(app).hapticsEnabled)
    }

    @Test fun inAppGalleryGroupsVideosAndImportsInSelectionOrderWithoutCopying() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val resolver = app.contentResolver
        val source = app.filesDir.resolve("zhendu-test-short-batch.mp4")
        assertTrue(source.isFile)
        val folder = "Movies/ZhenDu-Gallery-Test-${UUID.randomUUID()}"
        val testUris = mutableListOf<Uri>()
        val queueFilename = "test-queue-${UUID.randomUUID()}.json"
        val editor = onMain { VideoEditor(app, queueFilename) }
        try {
            val times = listOf(1700000000000L, 1650000000000L, 1600000000000L)
            val names = listOf("First source.mp4", "Second source.mp4", "Oldest source.mp4")
            names.forEachIndexed { index, name ->
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.DATE_TAKEN, times[index])
                    put(MediaStore.Video.Media.RELATIVE_PATH, "$folder/" + if (index == 1) "B" else "A")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = checkNotNull(resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
                testUris.add(uri)
                resolver.openOutputStream(uri)!!.use { to -> source.inputStream().use { it.copyTo(to) } }
            }
            fun library() = kotlinx.coroutines.runBlocking { queryGallery(resolver) }
            assertFalse(library().videos.any { it.uri in testUris })
            testUris.forEach {
                resolver.update(it, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            }
            val snapshot = library()
            assertEquals(names, snapshot.videos.filter { it.uri in testUris }.map { it.name })
            val albums = snapshot.albums.filter { it.cover.path.startsWith(folder) }
            assertEquals(listOf("A", "B"), albums.map { it.name })
            assertEquals(listOf(2, 1), albums.map { it.videos.size })
            assertEquals(testUris.first(), albums.first().cover.uri)
            val chosen = listOf(testUris[1], testUris[2])
            onMain { editor.acceptLibrary(chosen) }
            waitUntil { !editor.loading }
            assertEquals(chosen, onMain { editor.drafts.map { it.source.uri } })
            assertTrue(onMain { editor.drafts.all { it.source.fromLibrary } })
            waitUntil { QueueStore(app, queueFilename).read().size == chosen.size }
            assertTrue(QueueStore(app, queueFilename).read().all { it.source.fromLibrary })
            onMain { editor.update { it.copy(compress = false) }; editor.export() }
            waitUntil { !editor.exporting }
            assertEquals(List(chosen.size) { QueueState.Done }, onMain { editor.history.map { it.state } })
        } finally {
            (testUris + onMain { editor.history }.flatMap { it.outputs }.map { it.uri }).forEach {
                runCatching { resolver.delete(it, null, null) }
            }
        }
    }

    @Test fun batchFeedbackPlaysOnceForMixedAndFailedBatches() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val first = Uri.fromFile(app.filesDir.resolve("zhendu-test-short-batch.mp4"))
        val second = Uri.fromFile(app.filesDir.resolve("zhendu-test-batch-third.mp4"))
        var feedback = 0
        val editor = onMain { VideoEditor(app, "test-queue-${UUID.randomUUID()}.json") { feedback++ } }
        val good = ExportSpec(compress = false)
        val invalid = ExportSpec(compress = false, container = Container.WebM)
        fun run(vararg entries: Pair<Uri, ExportSpec>): List<QueueState> {
            onMain { editor.accept(entries.map { it.first }) }
            waitUntil { !editor.loading }
            val submitted = onMain {
                val drafts = editor.drafts
                drafts.zip(entries).forEach { (job, entry) -> editor.select(job.id); editor.update { entry.second } }
                editor.export()
                drafts.map { it.id }
            }
            waitUntil { !editor.exporting }
            return onMain { submitted.map { id -> editor.history.first { it.id == id }.state } }
        }
        try {
            assertEquals(listOf(QueueState.Done), run(first to good))
            assertEquals(0, onMain { feedback })
            onMain { editor.changeHaptics(true) }
            assertEquals(listOf(QueueState.Done, QueueState.Failed), run(first to good, second to invalid))
            assertEquals(1, onMain { feedback })
            assertEquals(listOf(QueueState.Failed), run(second to invalid))
            assertEquals(2, onMain { feedback })
        } finally {
            onMain { editor.history }.flatMap { it.outputs }.forEach {
                runCatching { app.contentResolver.delete(it.uri, null, null) }
            }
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
        val editor = onMain { newEditor(app) }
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
            if (onMain { editor.source } == null) {
                onMain { editor.choose(Uri.fromFile(source)) }
                waitUntil { !editor.loading }
            }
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
        val editor = onMain { newEditor(app) }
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
        onMain { editor.choose(Uri.fromFile(source)) }
        waitUntil { !editor.loading }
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

    @Test fun preciseAndBatchQueue() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val source = File(app.filesDir, "zhendu-precise-fixture.mp4")
        val second = File(app.filesDir, "zhendu-test-short-batch.mp4")
        val third = File(app.filesDir, "zhendu-test-batch-third.mp4")
        assertTrue(source.isFile && second.isFile && third.isFile)
        val editor = onMain { newEditor(app) }
        onMain { editor.accept(listOf(Uri.fromFile(source), Uri.fromFile(second), Uri.fromFile(third), Uri.fromFile(source))) }
        waitUntil { !editor.loading }
        val ids = onMain { editor.drafts.map(VideoJob::id) }
        assertEquals(3, ids.size)
        onMain {
            editor.selectDrafts(invert = true)
            assertTrue(editor.drafts.none { it.selected })
            editor.selectDrafts(invert = false)
            assertTrue(editor.drafts.all { it.selected })
            editor.setSelected(ids[1], false)
            editor.update { ExportSpec(compress = false, trim = true, startMs = 2317, endMs = 9683,
                preciseTrim = true, throughEnd = false, split = true, splitMode = SplitMode.Count, count = 2) }
            val unchecked = editor.drafts[1].spec
            editor.sync(EditSection.Compression)
            editor.sync(EditSection.Trim)
            editor.sync(EditSection.Split)
            assertEquals(unchecked, editor.drafts[1].spec)
            assertFalse(editor.drafts[2].spec.compress)
            assertFalse(editor.drafts[1].spec.trim)
            assertTrue(editor.drafts[2].spec.preciseTrim)
            assertTrue(editor.drafts[2].spec.split)
            editor.update { it.copy(split = false) }
            editor.setSelected(ids[1], true)
            editor.select(ids[1])
            editor.update { it.copy(compress = false, trim = true, startMs = 317, endMs = 683, preciseTrim = true) }
            editor.export()
        }
        waitUntil { !editor.exporting }
        val history = onMain {
            assertEquals(ids.reversed(), editor.history.map(VideoJob::id))
            editor.history.asReversed()
        }
        try {
            assertEquals(ids, history.map(VideoJob::id))
            assertEquals(history.joinToString { it.error }, listOf(QueueState.Done, QueueState.Failed, QueueState.Done),
                history.map(VideoJob::state))
            assertEquals(listOf(1, 0, 2), history.map { it.outputs.size })
            for ((jobIndex, job) in history.withIndex()) for ((part, output) in job.outputs.withIndex()) {
                assertTrue(job.message, job.message.contains("仅重编码边界") || job.message.contains("Boundary-only"))
                copyOutput(app, output, File(app.filesDir, "zhendu-precise-result-$jobIndex-$part.mp4"))
            }
            onMain { editor.retry(ids[1]); assertEquals(1, editor.drafts.size) }
        } finally {
            history.flatMap { it.outputs }.forEach { runCatching { app.contentResolver.delete(it.uri, null, null) } }
        }
    }

    @Test fun cancelAllStopsRunningAndQueuedJobsAndPreservesHistory() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val short = File(app.filesDir, "zhendu-test-short-batch.mp4")
        val slow = File(app.filesDir, "zhendu-cancel-fixture.mp4")
        val third = File(app.filesDir, "zhendu-test-batch-third.mp4")
        assertTrue(short.isFile && slow.isFile && third.isFile)
        val editor = onMain { newEditor(app) }
        onMain { editor.choose(Uri.fromFile(short)) }
        waitUntil { !editor.loading }
        onMain {
            editor.update { ExportSpec(compress = false) }
            editor.export()
        }
        waitUntil { !editor.exporting }
        val previous = onMain { editor.history.single() }
        try {
            assertEquals(QueueState.Done, previous.state)
            onMain { editor.accept(listOf(Uri.fromFile(slow), Uri.fromFile(third))) }
            waitUntil { !editor.loading }
            val active = onMain {
                editor.update { ExportSpec(codec = Codec.H264, crf = 18, preset = "veryslow") }
                editor.export()
                editor.runningJobs.first().id
            }
            waitUntil { editor.runningJobs.any { it.id == active && it.progress != null } }
            val started = android.os.SystemClock.elapsedRealtime()
            onMain {
                editor.cancelAll()
                assertTrue(editor.cancelling)
                assertTrue(editor.runningJobs.none { it.state == QueueState.Queued })
                assertEquals(1, editor.history.count { it.state == QueueState.Cancelled })
            }
            waitUntil { !editor.exporting }
            val elapsed = android.os.SystemClock.elapsedRealtime() - started
            println("ZHENDU_CANCEL_ENCODING ms=$elapsed")
            assertTrue("Cancellation took ${elapsed}ms", elapsed < 5000)
            val history = onMain { editor.history }
            assertEquals(active, history.first().id)
            assertEquals(listOf(QueueState.Cancelled, QueueState.Cancelled, QueueState.Done), history.map { it.state })
            assertTrue(history.take(2).all { it.outputs.isEmpty() })
            for (out in previous.outputs) app.contentResolver.openInputStream(out.uri)!!.use { assertTrue(it.read() >= 0) }
        } finally {
            onMain { editor.cancelAll() }
            onMain { editor.history }.flatMap { it.outputs }.forEach {
                runCatching { app.contentResolver.delete(it.uri, null, null) }
            }
        }
    }

    @Test fun cancelPacketScanAndRunAnotherScan() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val source = File(app.filesDir, "zhendu-test-short-batch.mp4")
        assertTrue(source.isFile)
        val workspace = app.cacheDir.resolve("test-cancel-scan-${UUID.randomUUID()}").apply { mkdir() }
        val blocked = workspace.resolve("blocked")
        assertEquals(0, ProcessBuilder("/system/bin/toybox", "mkfifo", blocked.absolutePath).start().waitFor())
        val cancel = java.util.concurrent.atomic.AtomicBoolean()
        val scan = PacketProbe(app) { if (cancel.get()) throw kotlinx.coroutines.CancellationException() }
        val arguments = listOf("-show_packets", "-show_entries", "packet=pts_time", "-of", "compact=p=0:nk=0")
        val result = java.util.concurrent.FutureTask { runCatching { scan.write(blocked, arguments, workspace.resolve("blocked.txt")) } }
        Thread(result).apply { isDaemon = true; start() }
        try {
            val activities = app.getSystemService(android.app.ActivityManager::class.java)
            val deadline = android.os.SystemClock.elapsedRealtime() + 3000
            while (activities.runningAppProcesses.orEmpty().none { it.processName.endsWith(":packetProbe") } &&
                android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(30)
            }
            Thread.sleep(250)
            assertFalse("Probe should still be blocked", result.isDone)
            val started = android.os.SystemClock.elapsedRealtime()
            cancel.set(true)
            val cancelled = result.get(3, java.util.concurrent.TimeUnit.SECONDS)
            assertTrue(cancelled.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            println("ZHENDU_CANCEL_PACKET_SCAN ms=${android.os.SystemClock.elapsedRealtime() - started}")
            val verified = PacketProbe(app) {}.write(source, arguments, workspace.resolve("verified.txt"))
            assertTrue(verified.length() > 0)
        } finally {
            cancel.set(true)
            workspace.deleteRecursively()
        }
    }

    @Test fun progressContinuesAfterOutputGrowsBeyondTheInputSize() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val input = File(app.filesDir, "zhendu-cancel-fixture.mp4")
        val source = File(app.filesDir, "zhendu-small-progress-input.mp4")
        assertTrue(input.isFile)
        val makeSource = FFmpegKit.executeWithArguments(arrayOf("-y", "-i", input.absolutePath,
            "-an", "-c:v", "libx264", "-crf", "43", "-preset", "ultrafast", source.absolutePath))
        assertTrue(ReturnCode.isSuccess(makeSource.returnCode))
        val editor = onMain { newEditor(app) }
        onMain { editor.choose(Uri.fromFile(source)) }
        waitUntil { !editor.loading }
        onMain {
            editor.update { ExportSpec(codec = Codec.H264, crf = 4, preset = "slow") }
            editor.export()
        }
        val readings = mutableListOf<Pair<Int, Long>>()
        try {
            val sourceSize = source.length()
            waitUntil {
                val running = editor.runningJobs.firstOrNull()
                val progress = running?.progress
                if (progress != null && running.bytes > sourceSize) readings.add(progress to running.bytes)
                !editor.exporting
            }
            val output = onMain { editor.history.single().outputs.single() }
            assertTrue(output.bytes > sourceSize)
            assertTrue("Expected increasing time progress after output exceeded input: $readings",
                readings.map { it.first }.distinct().size >= 2 && readings.any { it.first < 95 })
            println("ZHENDU_PROGRESS_INPUT $sourceSize OUTPUT ${output.bytes} PERCENT ${readings.map { it.first }.distinct()}")
        } finally {
            onMain { editor.cancelAll() }
            onMain { editor.history }.flatMap { it.outputs }.forEach {
                runCatching { app.contentResolver.delete(it.uri, null, null) }
            }
            source.delete()
        }
    }

    @Test fun preciseSplitAndFallback() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val source = File(app.filesDir, "zhendu-precise-fixture.mp4")
        assertTrue(source.isFile)
        val prefixSource = File(app.cacheDir, "zhendu-prefix-${UUID.randomUUID()}.mp4")
        val prefixFixture = FFmpegKit.executeWithArguments(arrayOf("-y", "-i", source.absolutePath,
            "-t", "3", "-an", "-c:v", "libx264", "-bf", "0", "-g", "60", "-sc_threshold", "0", prefixSource.absolutePath))
        assertTrue(ReturnCode.isSuccess(prefixFixture.returnCode))
        val editor = onMain { newEditor(app) }
        val trim = ExportSpec(compress = false, trim = true, startMs = 2317, endMs = 9683, preciseTrim = true, throughEnd = false)
        val cases = mapOf(
            "aligned" to trim.copy(startMs = 4000, endMs = 8000),
            "short-prefix" to trim.copy(startMs = 2000, endMs = 2500),
            "timed" to trim.copy(split = true, splitMode = SplitMode.Duration, segmentMs = 2000),
            "size" to trim.copy(split = true, splitMode = SplitMode.Size, sizeMiB = 1.0),
            "fallback" to trim.copy(endMs = 2683, allowTrimReencode = true)
        )
        for ((name, spec) in cases) {
            onMain { editor.choose(Uri.fromFile(if (name == "short-prefix") prefixSource else source)) }
            waitUntil { !editor.loading }
            onMain { editor.update { spec }; editor.export() }
            waitUntil { !editor.exporting }
            val job = onMain { editor.history.first() }
            try {
                assertEquals("$name: ${job.error}", QueueState.Done, job.state)
                assertEquals(name, when (name) { "timed" -> 3; "size" -> 2; else -> 1 }, job.outputs.size)
                if (name == "size") assertTrue(job.outputs.all { it.bytes <= 1048576 })
                if (name == "short-prefix") {
                    assertTrue(job.message, job.message.contains("精确流复制") || job.message.contains("Precise stream copy"))
                    assertTrue(job.outputs.single().durationMs in 490..510)
                }
                job.outputs.forEachIndexed { part, output ->
                    copyOutput(app, output, File(app.filesDir, "zhendu-precise-$name-$part.mp4"))
                }
            } finally { job.outputs.forEach { app.contentResolver.delete(it.uri, null, null) } }
        }
        prefixSource.delete()
    }

    @Test fun preciseTrimCanUseGalleryCompatibleFallbackWhenAllowed() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val source = app.filesDir.resolve("zhendu-precise-fixture.mp4")
        assertTrue(source.isFile)
        val editor = onMain { newEditor(app) }
        val spec = ExportSpec(compress = false, trim = true, startMs = 2317, endMs = 9683, throughEnd = false, preciseTrim = true)
        try {
            for (fallback in listOf(false, true)) {
                onMain { editor.choose(Uri.fromFile(source)) }
                waitUntil { !editor.loading }
                onMain { editor.update { spec.copy(allowTrimReencode = fallback) }; editor.export() }
                waitUntil { !editor.exporting }
                val job = onMain { editor.history.first() }
                assertEquals(job.error, QueueState.Done, job.state)
                val output = job.outputs.single()
                assertTrue(output.durationMs in 7300..7500)
                val column = MediaStore.Files.FileColumns.MEDIA_TYPE
                val type = app.contentResolver.query(output.uri, arrayOf(column), null, null, null)!!.use {
                    assertTrue(it.moveToFirst()); it.getInt(0)
                }
                copyOutput(app, output, File(app.filesDir, "test-gallery-precise-$fallback.mp4"))
                println("ZHENDU_GALLERY fallback=$fallback type=$type message=${job.message}")
                if (fallback) assertEquals(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO, type)
                else if (type != MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
                    assertTrue(job.message, job.message.contains("无法识别") || job.message.contains("may not recognize"))
                }
            }
        } finally {
            onMain { editor.history }.flatMap { it.outputs }.forEach {
                runCatching { app.contentResolver.delete(it.uri, null, null) }
            }
        }
    }

    @Test fun exportCopiesCompatibleSubtitleTracksAndClearingKeepsVideos() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val source = File(app.filesDir, "zhendu-test-subtitles.mp4")
        val other = File(app.filesDir, "zhendu-test-subtitles-incompatible.mkv")
        assertTrue(source.isFile && other.isFile)
        val editor = onMain { newEditor(app) }
        val results = mutableListOf<Output>()
        try {
            val cases = listOf(
                Triple(source, ExportSpec(compress = false), true),
                Triple(source, ExportSpec(compress = false, copySubtitles = false), false),
                Triple(other, ExportSpec(compress = false, container = Container.MP4), false),
                Triple(source, ExportSpec(compress = false, split = true), true),
                Triple(source, ExportSpec(compress = false, split = true, splitMode = SplitMode.Size, sizeMiB = 1.0,
                    trim = true, endMs = 10_000), true),
                Triple(source, ExportSpec(compress = false, trim = true, startMs = 2317, endMs = 9683,
                    preciseTrim = true), true)
            )
            for ((index, case) in cases.withIndex()) {
                val (input, spec, expected) = case
                onMain { editor.choose(Uri.fromFile(input)) }
                waitUntil { !editor.loading }
                onMain { editor.update { spec }; editor.export() }
                waitUntil { !editor.exporting }
                val job = onMain { editor.history.first() }
                assertEquals("Case $index: ${job.error}", QueueState.Done, job.state)
                results += job.outputs
                if (index == 2) assertTrue(job.message.contains("不兼容") || job.message.contains("incompatible"))
                for ((part, output) in job.outputs.withIndex()) {
                    val copy = File(app.filesDir, "subtitle-check-$index-$part.mp4")
                    try {
                        copyOutput(app, output, copy)
                        val probe = com.arthenica.ffmpegkit.FFprobeKit.executeWithArguments(
                            arrayOf("-v", "error", "-select_streams", "s", "-show_entries", "stream=codec_name", copy.absolutePath))
                        assertTrue("Case $index: ${probe.output}", ReturnCode.isSuccess(probe.returnCode))
                        assertEquals("Case $index part $part: ${probe.output}", expected, probe.output.contains("mov_text"))
                    } finally { copy.delete() }
                }
            }
            onMain {
                editor.clearHistory()
                assertTrue(editor.history.isEmpty())
                editor.accept(listOf(Uri.fromFile(source), Uri.fromFile(other)))
            }
            waitUntil { !editor.loading }
            onMain {
                editor.update { it.copy(crf = 34, trim = true, split = true, copySubtitles = false) }
                editor.resetDraftSpecs()
                assertTrue(editor.drafts.all {
                    it.spec == ExportSpec(endMs = it.source.duration)
                })
                editor.removeDraft(editor.drafts.first().id)
                assertEquals(1, editor.drafts.size)
                editor.clearDrafts()
                assertTrue(editor.drafts.isEmpty())
            }
            assertTrue(source.isFile && other.isFile)
            for (output in results) app.contentResolver.openInputStream(output.uri)!!.use { assertTrue(it.read() >= 0) }
        } finally {
            results.forEach { runCatching { app.contentResolver.delete(it.uri, null, null) } }
        }
    }

    private fun newEditor(app: Application) = VideoEditor(app, "test-queue-${UUID.randomUUID()}.json")

    private fun copyOutput(app: Application, output: Output, target: File) {
        app.contentResolver.openInputStream(output.uri)!!.use { input ->
            target.outputStream().use { input.copyTo(it) }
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
