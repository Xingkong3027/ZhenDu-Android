package com.xingkong3027.zhendu

import android.content.Context
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

enum class Language { Auto, Chinese, English }
enum class ImportAction { Ask, Add, Replace }
enum class GalleryPicker { Auto, System, BuiltIn }
data class SavedPreset(val name: String, val spec: ExportSpec)

class EditorSettings(context: Context) {
    private val preferences = context.getSharedPreferences("editor-v1", Context.MODE_PRIVATE)
    var language: Language
        get() = readEnum(preferences.getString("language", null), Language.Auto)
        set(value) { preferences.edit().putString("language", value.name).apply() }

    var hapticsEnabled: Boolean
        get() = preferences.getBoolean("haptics-enabled", true)
        set(value) { preferences.edit().putBoolean("haptics-enabled", value).apply() }

    var importAction: ImportAction
        get() = readEnum(preferences.getString("import-action", null), ImportAction.Ask)
        set(value) { preferences.edit().putString("import-action", value.name).apply() }

    var galleryPicker: GalleryPicker
        get() = readEnum(preferences.getString("gallery-picker", null), GalleryPicker.Auto)
        set(value) { preferences.edit().putString("gallery-picker", value.name).apply() }

    var interfaceMotion: Boolean
        get() = preferences.getBoolean("interface-motion", true)
        set(value) { preferences.edit().putBoolean("interface-motion", value).apply() }

    val english: Boolean
        get() = when (language) {
            Language.Auto -> Locale.getDefault().language != "zh"
            Language.Chinese -> false
            Language.English -> true
        }

    fun crfRange(codec: Codec): IntRange {
        val min = preferences.getInt("${codec.name}-min", 18).coerceIn(0, codec.maxCrf - 1)
        val max = preferences.getInt("${codec.name}-max", 28).coerceIn(min + 1, codec.maxCrf)
        return min..max
    }

    fun saveCrfRange(codec: Codec, min: Int, max: Int) {
        preferences.edit().putInt("${codec.name}-min", min).putInt("${codec.name}-max", max).apply()
    }

    fun readSpec(): ExportSpec = runCatching { JSONObject(preferences.getString("last", "{}")!!).asSpec() }.getOrDefault(ExportSpec())
    fun saveSpec(value: ExportSpec) { preferences.edit().putString("last", value.toJson().toString()).apply() }

    fun readPresets(): List<SavedPreset> = runCatching {
        val array = JSONArray(preferences.getString("presets", "[]"))
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            SavedPreset(item.getString("name"), item.getJSONObject("spec").asSpec())
        }
    }.getOrDefault(emptyList())

    fun savePresets(items: List<SavedPreset>) {
        val array = JSONArray()
        for (item in items) array.put(JSONObject().put("name", item.name).put("spec", item.spec.toJson()))
        preferences.edit().putString("presets", array.toString()).apply()
    }
}

// A/B belongs to the source being edited, not to a reusable preset.
internal fun ExportSpec.toJson() = JSONObject()
    .put("compress", compress).put("codec", codec.name).put("crf", crf).put("preset", preset)
    .put("edge", longEdge).put("width", width).put("height", height).put("fps", fps)
    .put("customFps", customFps).put("color", color.name).put("audio", audio.name)
    .put("audioKbps", audioKbps).put("container", container.name).put("copySubtitles", copySubtitles)
    .put("preciseTrim", preciseTrim).put("allowTrimReencode", allowTrimReencode)
    .put("split", split).put("splitMode", splitMode.name).put("count", count)
    .put("segmentMs", segmentMs).put("sizeMiB", sizeMiB).put("sizeSafe", sizeSafe)

internal fun JSONObject.asSpec(): ExportSpec {
    val codec = readEnum(optString("codec"), Codec.H264)
    return ExportSpec(
        compress = optBoolean("compress", true), codec = codec, crf = optInt("crf", 23).coerceIn(0, codec.maxCrf),
        preset = optString("preset").takeIf { it in presets } ?: "medium",
        longEdge = optInt("edge").takeIf { it in listOf(-1, 0, 640, 960, 1280, 1920) } ?: 0,
        width = optInt("width"), height = optInt("height"), fps = optDouble("fps", 0.0),
        customFps = optBoolean("customFps"), color = readEnum(optString("color"), ColorRange.Source),
        audio = readEnum(optString("audio"), Audio.Copy), audioKbps = optInt("audioKbps", 128),
        container = readEnum(optString("container"), Container.Auto), copySubtitles = optBoolean("copySubtitles", true),
        split = optBoolean("split"),
        splitMode = readEnum(optString("splitMode"), SplitMode.Count), count = optInt("count", 2),
        segmentMs = optLong("segmentMs", 30_000), sizeMiB = optDouble("sizeMiB", 100.0),
        sizeSafe = optBoolean("sizeSafe", true), preciseTrim = optBoolean("preciseTrim"),
        allowTrimReencode = optBoolean("allowTrimReencode")
    )
}

private inline fun <reified T : Enum<T>> readEnum(raw: String?, default: T) =
    enumValues<T>().firstOrNull { it.name == raw } ?: default
