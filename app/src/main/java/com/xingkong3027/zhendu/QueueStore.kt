package com.xingkong3027.zhendu

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class QueueState { Draft, Queued, Running, Done, Failed, Interrupted, Cancelled }
enum class EditSection { Compression, Trim, Split }

data class VideoJob(
    val id: String,
    val source: Source,
    val spec: ExportSpec,
    val selected: Boolean = true,
    val state: QueueState = QueueState.Draft,
    val progress: Int? = null,
    val bytes: Long = 0,
    val parts: Int = 0,
    val message: String = "",
    val error: String = "",
    val outputs: List<Output> = emptyList(),
    val submitted: Long = 0,
    val finished: Long = 0
)

internal class QueueStore(context: Context, filename: String) {
    private val file = AtomicFile(File(context.filesDir, filename))

    fun read(): List<VideoJob> = runCatching {
        val rows = JSONArray(file.readFully().toString(Charsets.UTF_8))
        (0 until rows.length()).mapNotNull { position -> runCatching { parse(rows.getJSONObject(position)) }.getOrNull() }
    }.getOrDefault(emptyList())

    fun write(jobs: List<VideoJob>) {
        val data = JSONArray()
        jobs.forEach { job ->
            val source = job.source
            val outputs = JSONArray()
            job.outputs.forEach {
                outputs.put(JSONObject().put("uri", it.uri.toString()).put("name", it.name).put("bytes", it.bytes)
                    .put("duration", it.durationMs).put("mime", it.mime))
            }
            data.put(JSONObject().put("id", job.id).put("uri", source.uri.toString()).put("name", source.name)
                .put("duration", source.duration).put("width", source.width).put("height", source.height)
                .put("size", source.bytes).put("fps", source.fps).put("location", source.location)
                .put("date", source.dateMs).put("dateTaken", source.dateTaken).put("origin", source.origin.toString())
                .put("fromLibrary", source.fromLibrary)
                .put("state", job.state.name).put("selected", job.selected)
                .put("spec", job.spec.toJson().put("trim", job.spec.trim).put("startMs", job.spec.startMs)
                    .put("endMs", job.spec.endMs).put("throughEnd", job.spec.throughEnd))
                .put("error", job.error).put("message", job.message).put("outputs", outputs)
                .put("submitted", job.submitted).put("finished", job.finished))
        }
        val stream = file.startWrite()
        try {
            stream.write(data.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    private fun parse(row: JSONObject): VideoJob {
        val uri = Uri.parse(row.getString("uri"))
        val source = Source(uri, row.getString("name"), row.getLong("duration"), row.getInt("width"),
            row.getInt("height"), row.optLong("size").takeIf { it > 0 }, row.optDouble("fps", 0.0),
            row.optString("location"), row.optLong("date"), row.optBoolean("dateTaken"),
            Uri.parse(row.optString("origin", uri.toString())), row.optBoolean("fromLibrary"))
        val saved = row.getJSONObject("spec")
        val spec = saved.asSpec().copy(trim = saved.optBoolean("trim"), startMs = saved.optLong("startMs"),
            endMs = saved.optLong("endMs", source.duration), throughEnd = saved.optBoolean("throughEnd", true))
        val outputs = row.getJSONArray("outputs")
        return VideoJob(row.getString("id"), source, spec, row.optBoolean("selected", true),
            QueueState.valueOf(row.getString("state")), message = row.optString("message"), error = row.optString("error"),
            outputs = (0 until outputs.length()).map {
                val item = outputs.getJSONObject(it)
                Output(Uri.parse(item.getString("uri")), item.getString("name"), item.getLong("bytes"),
                    item.getLong("duration"), item.getString("mime"))
            }, submitted = row.optLong("submitted"), finished = row.optLong("finished"))
    }
}
