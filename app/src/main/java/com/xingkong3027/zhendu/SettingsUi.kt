package com.xingkong3027.zhendu

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val edges = listOf(0, 640, 960, 1280, 1920, -1)
private val rates = listOf(0, 24, 30, 60, 120, 144, 240, -1)

@Composable
fun CompressionPage(source: Source, editor: VideoEditor, enabled: Boolean) {
    val spec = editor.spec
    val update = editor::update
    var advanced by rememberSaveable { mutableStateOf(false) }
    var adjustRange by rememberSaveable { mutableStateOf(false) }
    val range = editor.crfRange
    SettingsCard {
        SwitchRow(tr("启用压缩", "Enable compression"), spec.compress, enabled) { value -> update { it.copy(compress = value) } }
        InterfaceReveal(spec.compress) {
            Choice(tr("编码格式", "Video codec"), spec.codec, Codec.entries, Codec::title, enabled) { value ->
                update { it.copy(codec = value) }
            }
            val crfHelp = tr("CRF 越小，画质通常越高，文件也可能越大。拖动滑块或点击数值输入。可在高级选项中更改滑块范围。",
                "Lower CRF usually means higher quality and a larger file. Drag the slider or tap the value to enter it. Change the slider range in Advanced options.")
            NumberRow("CRF", spec.crf.toString(), "0–${spec.codec.maxCrf}", enabled, KeyboardType.Number, crfHelp) { raw ->
                val value = raw.toIntOrNull()?.takeIf { it in 0..spec.codec.maxCrf } ?: return@NumberRow false
                update { it.copy(crf = value) }
                true
            }
            val crf = spec.crf.coerceIn(range)
            val crfInteractions = remember { MutableInteractionSource() }
            val crfDragged by crfInteractions.collectIsDraggedAsState()
            val crfTicks = rememberSliderTicks()
            Slider(crf.toFloat(), { value ->
                val next = value.roundToInt()
                val spacing = maxOf(1, (range.last - range.first + 9) / 10).toFloat()
                crfTicks?.changed(crfDragged, crf.toFloat(), next.toFloat(), spacing, range.first.toFloat())
                update { it.copy(crf = next) }
            }, valueRange = range.first.toFloat()..range.last.toFloat(), enabled = enabled, interactionSource = crfInteractions)
            if (spec.crf !in range) Text(tr("已使用输入值，超出滑块范围。", "Using the entered value outside the slider range."),
                style = MaterialTheme.typography.bodySmall)
            val presetLabel = tr("编码预设", "Encoder preset")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("$presetLabel · ${spec.preset}", Modifier.weight(1f))
                SettingHelp(presetLabel, tr("较快的预设缩短编码时间。较慢的预设会用更多时间提高压缩效率。在相同 CRF 下，输出大小仍可能不同。",
                    "Faster presets reduce encoding time. Slower presets spend more time improving compression efficiency. File size can still vary at the same CRF."))
            }
            IndexSlider(presets.indexOf(spec.preset), presets.size, enabled) { index -> update { it.copy(preset = presets[index]) } }
        }
        TextButton({ advanced = !advanced }) {
            Text(if (advanced) tr("收起高级选项", "Hide advanced options") else tr("展开高级选项", "Advanced options"))
        }
        InterfaceReveal(advanced) {
            InterfaceReveal(spec.compress) {
                TextButton({ adjustRange = true }, enabled = enabled) { Text(tr("设置 CRF 滑块范围", "CRF slider range")) }
                val edge = spec.longEdge
                Text(tr("长边上限", "Long edge") + " · " + when (edge) {
                    -1 -> tr("自定义", "Custom")
                    0 -> tr("保持原始", "Original")
                    else -> "$edge px"
                })
                IndexSlider(edges.indexOf(edge), edges.size, enabled) { i -> update { it.copy(longEdge = edges[i]) } }
                InterfaceReveal(edge == -1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InlineNumber(tr("目标宽度", "Width"), spec.width.takeIf { it > 0 }?.toString().orEmpty(), source.width.toString(),
                            enabled, Modifier.weight(1f), KeyboardType.Number, ::dimension) { v -> update { it.copy(width = v?.toInt() ?: 0) } }
                        InlineNumber(tr("目标高度", "Height"), spec.height.takeIf { it > 0 }?.toString().orEmpty(), source.height.toString(),
                            enabled, Modifier.weight(1f), KeyboardType.Number, ::dimension) { v -> update { it.copy(height = v?.toInt() ?: 0) } }
                    }
                    Text(tr("均留空保留原尺寸，只填一项则按比例计算另一项。", "Leave both blank to keep the original size. Set one side to keep the aspect ratio."),
                        style = MaterialTheme.typography.bodySmall)
                }
                val fpsIndex = if (spec.customFps) rates.lastIndex else rates.indexOf(spec.fps.toInt()).coerceAtLeast(0)
                Text(tr("帧率", "Frame rate") + " · " + when {
                    spec.customFps -> tr("自定义", "Custom")
                    spec.fps == 0.0 -> tr("保持原始", "Original")
                    else -> "${compact(spec.fps)} fps"
                })
                IndexSlider(fpsIndex, rates.size, enabled) { i ->
                    update { it.copy(customFps = rates[i] == -1, fps = if (rates[i] == -1) 0.0 else rates[i].toDouble()) }
                }
                InterfaceReveal(spec.customFps) { InlineNumber(tr("目标帧率", "Target fps"), spec.fps.takeIf { it > 0 }?.let(::compact).orEmpty(),
                    source.fps.takeIf { it > 0 }?.let(::compact) ?: tr("保持原始", "Original"),
                    enabled, Modifier.fillMaxWidth(), KeyboardType.Decimal, { it in 1.0..240.0 }) { v ->
                    update { it.copy(fps = v ?: 0.0) }
                } }
                Text(tr("色彩范围", "Color range") + " · " + when (spec.color) {
                    ColorRange.Source -> tr("保持原始", "Original")
                    ColorRange.Limited -> tr("有限范围", "Limited")
                    ColorRange.Full -> tr("全范围", "Full")
                })
                IndexSlider(spec.color.ordinal, 3, enabled) { i -> update { it.copy(color = ColorRange.entries[i]) } }
            }
            val audioNames = listOf(tr("直接复制", "Stream copy"), tr("转码音频", "Encode audio"), tr("移除音频", "Remove audio"))
            Choice(tr("音频处理", "Audio"), spec.audio, Audio.entries, { audioNames[it.ordinal] }, enabled) { value ->
                update { it.copy(audio = value) }
            }
            InterfaceReveal(spec.audio == Audio.Encode) { InlineNumber(tr("音频码率（kbps）", "Audio bitrate (kbps)"), spec.audioKbps.toString(),
                "128", enabled, Modifier.fillMaxWidth(), KeyboardType.Number, { it in 8.0..1536.0 && it % 1 == 0.0 }) { value ->
                update { it.copy(audioKbps = value?.toInt() ?: 128) }
            } }
            val containerNames = listOf(tr("自动", "Auto"), "MP4", "MKV", "WebM", "MOV", "TS", tr("复制源容器", "Same as input"))
            Choice(tr("输出容器", "Output container"), spec.container, Container.entries,
                { containerNames[it.ordinal] }, enabled) { value -> update { it.copy(container = value) } }
            SwitchRow(tr("复制字幕（需容器兼容）", "Copy subtitles (when compatible)"), spec.copySubtitles, enabled) { value ->
                update { it.copy(copySubtitles = value) }
            }
        }
    }
    if (adjustRange) {
        val minHint = tr("最小值", "Minimum")
        val maxHint = tr("最大值", "Maximum")
        var low by rememberSaveable { mutableStateOf(range.first.toString()) }
        var high by rememberSaveable { mutableStateOf(range.last.toString()) }
        val min = low.toIntOrNull()
        val max = high.toIntOrNull()
        val valid = min != null && max != null && min >= 0 && min < max && max <= spec.codec.maxCrf
        AlertDialog(onDismissRequest = { adjustRange = false }, title = { Text(tr("CRF 滑块范围", "CRF slider range")) },
            text = { Column {
                OutlinedTextField(low, { low = it }, label = { Text(minHint) }, singleLine = true, keyboardOptions = integerInput)
                OutlinedTextField(high, { high = it }, label = { Text(maxHint) }, singleLine = true, keyboardOptions = integerInput)
                Text("0 ≤ min < max ≤ ${spec.codec.maxCrf}")
            } }, confirmButton = { TextButton({ editor.setRange(min!!, max!!); adjustRange = false }, enabled = valid) {
                Text(tr("保存", "Save"))
            } }, dismissButton = { TextButton({ adjustRange = false }) { Text(tr("取消", "Cancel")) } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimPage(source: Source, spec: ExportSpec, enabled: Boolean, player: ExoPlayer,
             update: ((ExportSpec) -> ExportSpec) -> Unit, mark: (Boolean) -> Unit) {
    SettingsCard {
        SwitchRow(tr("启用 A/B 截取", "Enable A/B trim"), spec.trim, enabled) { value -> update { it.copy(trim = value) } }
        InterfaceReveal(spec.trim) {
            if (!spec.compress) {
                val preciseLabel = tr("精确截取", "Precise trim")
                val preciseHelp = tr(
                    "尽量只重编码边界，复制中间原始视频流。区间太短或没有可安全复制的关键帧时，可以允许仅重编码所选区间。部分手机相册无法识别混合拼接的视频，开启重编码选项可生成兼容成品。",
                    "Encode the boundaries as needed and copy the original video between them. Allow re-encoding the selected range if it is too short or lacks safe keyframes. Some galleries cannot read mixed AVC streams. The re-encoding option can produce a compatible output.")
                SwitchRow(preciseLabel, spec.preciseTrim, enabled, help = preciseHelp) { value ->
                    update { it.copy(preciseTrim = value) }
                }
                InterfaceReveal(spec.preciseTrim) {
                    SwitchRow(tr("必要时允许重编码所选区间", "Allow re-encoding the selected range when needed"),
                        spec.allowTrimReencode, enabled) { value -> update { it.copy(allowTrimReencode = value) } }
                }
            }
            val startInteractions = remember { MutableInteractionSource() }
            val endInteractions = remember { MutableInteractionSource() }
            val draggingStart by startInteractions.collectIsDraggedAsState()
            val draggingEnd by endInteractions.collectIsDraggedAsState()
            val ticks = rememberSliderTicks()
            RangeSlider((spec.startMs / source.duration.toFloat())..(spec.endMs / source.duration.toFloat()),
                { range ->
                    val start = (range.start * source.duration).roundToLong().coerceIn(0, source.duration)
                    val end = (range.endInclusive * source.duration).roundToLong().coerceIn(0, source.duration)
                    if (end > start) {
                        val spacing = maxOf(500f, source.duration / 20f)
                        if (draggingStart) ticks?.changed(true, spec.startMs.toFloat(), start.toFloat(), spacing)
                        if (draggingEnd) ticks?.changed(true, spec.endMs.toFloat(), end.toFloat(), spacing)
                        update { it.copy(startMs = start, endMs = end, throughEnd = if (end != spec.endMs) end == source.duration else it.throughEnd) }
                        player.pause()
                        player.seekTo((if (start != spec.startMs) start else end).coerceAtMost(source.duration - 1))
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled,
                startInteractionSource = startInteractions, endInteractionSource = endInteractions,
                startThumb = { SliderDefaults.Thumb(startInteractions, enabled = enabled) },
                endThumb = { SliderDefaults.Thumb(endInteractions, enabled = enabled) })
            NumberRow(tr("A 点（秒）", "A (seconds)"), compact(spec.startMs / 1000.0), "0 ≤ A < B", enabled) { raw ->
                parseSeconds(raw)?.takeIf { it in 0 until spec.endMs }?.let { value -> update { it.copy(startMs = value) }; true } ?: false
            }
            NumberRow(tr("B 点（秒）", "B (seconds)"), compact(spec.endMs / 1000.0),
                tr("A < B ≤ 视频时长", "A < B ≤ video duration"), enabled) { raw ->
                parseSeconds(raw)?.takeIf { it > spec.startMs && it <= source.duration }
                    ?.let { value -> update { it.copy(endMs = value, throughEnd = false) }; true } ?: false
            }
            TextButton({ update { it.copy(endMs = source.duration, throughEnd = true) } }, enabled = enabled) {
                Text(tr("设 B 为片尾", "Set B to end"))
            }
            TextButton({ update { it.copy(startMs = 0, endMs = source.duration, throughEnd = true) } }, enabled = enabled) {
                Text(tr("重置范围", "Reset range"))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalButton({ mark(true) }, enabled = enabled) { Text(tr("当前画面设 A", "Set A here")) }
            FilledTonalButton({ mark(false) }, enabled = enabled) { Text(tr("当前画面设 B", "Set B here")) }
        }
        if (spec.trim && !spec.compress && !spec.preciseTrim) Text(tr("流复制按关键帧切入，可能带上 A 点之前的画面。", "Stream copy starts at a keyframe and may include frames before A."),
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun SplitPage(spec: ExportSpec, enabled: Boolean, update: ((ExportSpec) -> ExportSpec) -> Unit) {
    SettingsCard {
        SwitchRow(tr("启用分割", "Enable splitting"), spec.split, enabled) { value -> update { it.copy(split = value) } }
        InterfaceReveal(spec.split) {
        val modes = listOf(tr("按段数", "Part count"), tr("按时长", "Duration"), tr("按大小", "Target size"))
        Choice(tr("分割方式", "Split by"), spec.splitMode, SplitMode.entries, { modes[it.ordinal] }, enabled) { value ->
            update { it.copy(splitMode = value) }
        }
        when (spec.splitMode) {
            SplitMode.Count -> NumberRow(tr("目标段数", "Part count"), spec.count.toString(), "2–1000", enabled, KeyboardType.Number) { raw ->
                raw.toIntOrNull()?.takeIf { it in 2..1000 }?.let { value -> update { it.copy(count = value) }; true } ?: false
            }
            SplitMode.Duration -> NumberRow(tr("每段秒数", "Seconds per part"), compact(spec.segmentMs / 1000.0), "> 0", enabled) { raw ->
                parseSeconds(raw)?.takeIf { it > 0 }?.let { value -> update { it.copy(segmentMs = value) }; true } ?: false
            }
            SplitMode.Size -> {
                NumberRow(tr("每段上限（MiB）", "MiB per part"), compact(spec.sizeMiB), "1–4096", enabled) { raw ->
                    parseNumber(raw)?.takeIf { it in 1.0..4096.0 }?.let { value -> update { it.copy(sizeMiB = value) }; true } ?: false
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(spec.sizeSafe, withFeedback { value -> update { it.copy(sizeSafe = value) } }, enabled = enabled)
                    Text(tr("保守处理并验证不超过目标大小", "Use a safety margin and verify the size limit"))
                }
            }
        }
        if (spec.trim) Text(tr("先截取 A/B，再按截取后的范围分割。", "Trim A/B first, then split the selected range."))
        if (!spec.compress) Text(tr("流复制受关键帧限制，实际段数和时长可能不同。", "Keyframes may change the actual number and duration of parts."),
            style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun PreferencesScreen(editor: VideoEditor, close: () -> Unit) {
    val view = LocalView.current
    var about by rememberSaveable { mutableStateOf(false) }
    var presetsExpanded by rememberSaveable { mutableStateOf(false) }
    var nameDialog by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<SavedPreset?>(null) }
    var remove by remember { mutableStateOf<SavedPreset?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    val busy = editor.exporting || editor.loading
    Surface(Modifier.fillMaxSize().screenEntrance(), color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().statusBarsPadding().displayCutoutPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Glyph.Back, tr("返回", "Back"), action = close)
                Text(tr("设置", "Settings"), style = MaterialTheme.typography.titleLarge)
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsCard {
                    val labels = listOf(tr("自动选择", "System default"), "简体中文", "English")
                    Choice(tr("语言", "Language"), editor.language, Language.entries, { labels[it.ordinal] }, !busy, editor::changeLanguage)
                    val importLabels = listOf(tr("每次弹窗", "Ask every time"), tr("添加视频", "Add videos"), tr("移除现有", "Replace pending"))
                    Choice(tr("再次导入", "Repeat import"),
                        editor.importAction, ImportAction.entries, { importLabels[it.ordinal] }, !editor.loading,
                        editor::changeImportAction)
                    val pickers = listOf(tr("自动", "Auto"), tr("系统内置", "System"), tr("程序内置", "In-app"))
                    Choice(tr("相册选择器", "Gallery picker"), editor.galleryPicker, GalleryPicker.entries,
                        { pickers[it.ordinal] }, !editor.loading, editor::changeGalleryPicker)
                    SwitchRow(tr("振动反馈", "Haptic feedback"), editor.hapticsEnabled, true, feedback = false) { enabled ->
                        editor.changeHaptics(enabled)
                        if (enabled) Haptics.click(view)
                    }
                    SwitchRow(tr("界面动态效果", "Interface animations"), editor.interfaceMotion,
                        true, change = editor::changeInterfaceMotion)
                }
                SettingsCard {
                    TextButton({ presetsExpanded = !presetsExpanded }, Modifier.fillMaxWidth()) {
                        Text(if (presetsExpanded) tr("收起预设管理 ▴", "Hide presets ▴") else tr("展开预设管理 ▾", "Manage presets ▾"))
                    }
                    InterfaceReveal(presetsExpanded) {
                        TextButton({ rename = null; name = ""; nameDialog = true }, enabled = !busy) {
                            Text(tr("保存当前配置", "Save current settings"))
                        }
                        for (preset in editor.savedPresets) {
                            HorizontalDivider()
                            Text(preset.name, style = MaterialTheme.typography.titleSmall)
                            Row {
                                TextButton({ editor.applyPreset(preset); close() }, enabled = !busy) { Text(tr("应用", "Apply")) }
                                TextButton({ rename = preset; name = preset.name; nameDialog = true }, enabled = !busy) { Text(tr("重命名", "Rename")) }
                                TextButton({ remove = preset }, enabled = !busy) { Text(tr("删除", "Delete")) }
                            }
                        }
                    }
                }
                OutlinedButton({ about = true }, Modifier.fillMaxWidth()) {
                    ControlIcon(Glyph.Info)
                    Spacer(Modifier.width(8.dp))
                    Text(tr("关于", "About"))
                }
            }
        }
    }
    if (about) AboutDialog { about = false }
    if (nameDialog) {
        val valid = name.trim().isNotEmpty() && editor.savedPresets.none { it.name.equals(name.trim(), true) && it != rename }
        AlertDialog(onDismissRequest = { nameDialog = false },
            title = { Text(if (rename == null) tr("保存预设", "Save preset") else tr("重命名预设", "Rename preset")) },
            text = { OutlinedTextField(name, { name = it.take(48) }, singleLine = true, label = { Text(tr("名称", "Name")) }) },
            confirmButton = { TextButton({ editor.savePreset(name.trim(), rename); nameDialog = false }, enabled = valid) {
                Text(tr("保存", "Save"))
            } }, dismissButton = { TextButton({ nameDialog = false }) { Text(tr("取消", "Cancel")) } })
    }
    remove?.let { preset ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text(tr("删除预设", "Delete preset")) },
            text = { Text(preset.name) }, confirmButton = { TextButton({ editor.removePreset(preset.name); remove = null }) {
                Text(tr("删除", "Delete"))
            } }, dismissButton = { TextButton({ remove = null }) { Text(tr("取消", "Cancel")) } })
    }
}

@Composable
private fun AboutDialog(close: () -> Unit) {
    val context = LocalContext.current
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    val repository = "https://github.com/Xingkong3027/ZhenDu-Android"
    AlertDialog(onDismissRequest = close, title = { Text(tr("关于帧渡", "About ZhenDu")) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("版本 $version · ARM64 测试版", "Version $version · ARM64 test build"))
            Text("GPL-3.0-only")
            TextButton({ context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repository))) }) {
                Text(tr("GitHub 源码", "Source on GitHub"))
            }
            Text(repository, style = MaterialTheme.typography.bodySmall)
        } }, confirmButton = { TextButton(close) { Text(tr("返回", "Back")) } })
}

private val integerInput = KeyboardOptions(keyboardType = KeyboardType.Number)
private fun parseNumber(value: String) = value.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
private fun parseSeconds(value: String) = parseNumber(value)?.takeIf { it in 0.0..2592000.0 }?.let { (it * 1000).roundToLong() }
private fun dimension(value: Double) = value in 2.0..16384.0 && value % 2 == 0.0

@Composable
private fun InlineNumber(label: String, value: String, placeholder: String, enabled: Boolean, modifier: Modifier,
                         type: KeyboardType, valid: (Double) -> Boolean, commit: (Double?) -> Unit) {
    var draft by rememberSaveable { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (draft.isBlank() || parseNumber(draft)?.let(valid) != false) draft = value
    }
    val error = draft.isNotBlank() && parseNumber(draft)?.let(valid) != true
    OutlinedTextField(draft, {
        draft = it.take(16)
        if (draft.isBlank()) commit(null) else parseNumber(draft)?.takeIf(valid)?.let(commit)
    }, modifier = modifier, enabled = enabled, singleLine = true, isError = error,
        label = { Text(label) }, placeholder = { Text(placeholder) }, keyboardOptions = KeyboardOptions(keyboardType = type),
        supportingText = if (error) { { Text(tr("数值无效，沿用上次有效值", "Invalid. Last valid value is kept.")) } } else null)
}

@Composable
private fun IndexSlider(index: Int, size: Int, enabled: Boolean, change: (Int) -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val dragging by interactions.collectIsDraggedAsState()
    val ticks = rememberSliderTicks()
    Slider(index.toFloat().coerceAtLeast(0f), {
        val next = it.roundToInt().coerceIn(0, size - 1)
        ticks?.changed(dragging, index.toFloat(), next.toFloat(), 1f)
        change(next)
    }, valueRange = 0f..(size - 1).toFloat(), enabled = enabled, steps = size - 2, interactionSource = interactions)
}

@Composable
private fun <T> Choice(label: String, value: T, choices: List<T>, title: (T) -> String, enabled: Boolean, pick: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                Text(title(value) + " ▾")
            }
        }
        Box(Modifier.align(Alignment.BottomEnd)) {
            DropdownMenu(expanded, { expanded = false }) {
                choices.forEach { option ->
                    DropdownMenuItem(text = { Text((if (option == value) "✓  " else "") + title(option)) },
                        onClick = { expanded = false; pick(option) })
                }
            }
        }
    }
}

@Composable
fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp), content = content)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean, feedback: Boolean = true, help: String? = null,
                      change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (help != null) SettingHelp(label, help)
        Switch(checked, if (feedback) withFeedback(change) else change, enabled = enabled)
    }
}

@Composable
private fun NumberRow(label: String, value: String, limits: String, enabled: Boolean,
                      keyboard: KeyboardType = KeyboardType.Decimal, help: String? = null, commit: (String) -> Boolean) {
    var edit by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled) {
            draft = value; invalid = false; edit = true
        }, Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(label)
            Text("$value  " + tr("编辑", "Edit"), color = MaterialTheme.colorScheme.primary)
        }
        if (help != null) SettingHelp(label, help)
    }
    if (edit) AlertDialog(onDismissRequest = { edit = false }, title = { Text(label) },
        text = { OutlinedTextField(draft, { draft = it; invalid = false }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard), isError = invalid, supportingText = { Text(limits) }) },
        confirmButton = { TextButton({ if (commit(draft.trim())) edit = false else invalid = true }) { Text(tr("确定", "OK")) } },
        dismissButton = { TextButton({ edit = false }) { Text(tr("取消", "Cancel")) } })
}

@Composable
private fun SettingHelp(title: String, description: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    GlyphButton(Glyph.Help, tr("$title 说明", "$title help"), MaterialTheme.colorScheme.primary) { open = true }
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(title) },
        text = { Text(description) },
        confirmButton = { TextButton({ open = false }) { Text(tr("关闭", "Close")) } })
}
