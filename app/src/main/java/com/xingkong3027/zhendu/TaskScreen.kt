package com.xingkong3027.zhendu

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

internal enum class TaskTab { Pending, Processing, History }

@Composable
internal fun TaskScreen(editor: VideoEditor, tab: TaskTab, changeTab: (TaskTab) -> Unit, detail: VideoJob?,
                        parts: VideoJob?, back: () -> Unit, edit: (String) -> Unit, showDetail: (String) -> Unit,
                        showParts: (String) -> Unit, preview: (Output) -> Unit, share: (List<Output>) -> Unit,
                        importGallery: () -> Unit, importFiles: () -> Unit) {
    val context = LocalContext.current
    var clear by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    val rows = when (tab) {
        TaskTab.Pending -> editor.drafts
        TaskTab.Processing -> editor.runningJobs
        TaskTab.History -> editor.history
    }
    val running = editor.runningJobs.size
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
    Column(Modifier.fillMaxSize().screenEntrance(detail?.id ?: parts?.id ?: "tasks").background(MaterialTheme.colorScheme.background)
        .statusBarsPadding().displayCutoutPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphButton(Glyph.Back, tr("返回", "Back")) { back() }
            Text(when {
                detail != null -> tr("任务详情", "Task details")
                parts != null -> tr("导出成品", "Exported videos")
                else -> tr("任务列表", "Tasks")
            }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (detail == null && parts == null && rows.isNotEmpty()) {
                if (tab == TaskTab.Processing) {
                    GlyphButton(Glyph.StopAll, tr("取消全部", "Cancel all"),
                        enabled = !editor.cancelling || rows.any { it.state == QueueState.Queued }) { confirmStop = true }
                } else if (tab == TaskTab.Pending) {
                    GlyphButton(Glyph.SelectAll, tr("全选", "Select all"), enabled = rows.any { !it.selected }) {
                        editor.selectDrafts(invert = false)
                    }
                    GlyphButton(Glyph.InvertSelection, tr("反选", "Invert selection")) { editor.selectDrafts(invert = true) }
                    GlyphButton(Glyph.Clear, tr("清空所有", "Clear all"), enabled = !editor.loading) { clear = tab.name }
                } else TextButton({ clear = tab.name }, enabled = !editor.loading) {
                    ControlIcon(Glyph.Clear)
                    Spacer(Modifier.width(4.dp))
                    Text(tr("清空历史", "Clear history"), maxLines = 1)
                }
            }
        }
        if (detail != null) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    VideoRow(editor, detail.source)
                    SelectionText(detail.source.name, MaterialTheme.typography.titleMedium)
                    if (detail.source.location.isNotBlank()) SelectionText(detail.source.location)
                    Text(tr("来源", "Source"))
                    SelectionText(detail.source.origin.toString())
                    if (detail.source.dateMs > 0) Text(
                        tr(if (detail.source.dateTaken) "拍摄时间" else "修改时间", if (detail.source.dateTaken) "Captured" else "Modified") +
                            " · " + sourceDate(detail.source))
                    Text(detail.spec.summary(LocalEnglish.current))
                    if (detail.message.isNotBlank()) Text(detail.message)
                    if (detail.error.isNotBlank()) {
                        SelectionText(detail.error)
                        TextButton({ context.copyText(detail.error) }) { Text(tr("复制错误详情", "Copy error details")) }
                    }
                }
            }
        } else if (parts != null) {
            if (parts.outputs.isNotEmpty()) ShareButton(tr("分享全部", "Share all")) { share(parts.outputs) }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(parts.outputs, key = { it.uri.toString() }) { result ->
                    SettingsCard {
                        VideoRow(editor, Source(result.uri, result.name, result.durationMs,
                            parts.source.width, parts.source.height, result.bytes, parts.source.fps), showResolution = false)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ preview(result) }) { Text(tr("预览", "Preview")) }
                            ShareButton(tr("分享", "Share")) { share(listOf(result)) }
                        }
                    }
                }
            }
        } else {
            val labels = listOf(tr("待处理", "Pending"), tr("正在处理", "Processing"), tr("历史处理", "History"))
            PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                TaskTab.entries.forEach { page ->
                    Tab(tab == page, { changeTab(page) }, text = { Text(labels[page.ordinal], maxLines = 1) })
                }
            }
            LazyColumn(Modifier.weight(1f).screenEntrance(tab), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rows.isEmpty()) item { Text(tr("这里还没有视频。", "No videos here yet.")) }
                items(rows, key = VideoJob::id) { job ->
                    SettingsCard {
                        VideoRow(editor, job.source, open = { showDetail(job.id) })
                        when (job.state) {
                            QueueState.Draft -> Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(job.selected, withFeedback { editor.setSelected(job.id, it) }, enabled = !editor.loading)
                                TextButton({ edit(job.id) }, enabled = !editor.loading) { Text(tr("编辑", "Edit")) }
                                TextButton({ editor.removeDraft(job.id) }, enabled = !editor.loading) {
                                    ControlIcon(Glyph.Remove)
                                    Spacer(Modifier.width(4.dp))
                                    Text(tr("移除", "Remove"))
                                }
                            }
                            QueueState.Queued, QueueState.Running -> {
                                Text(job.message.ifBlank { tr("等待处理", "Waiting") }, style = MaterialTheme.typography.bodySmall)
                                if (job.state == QueueState.Running) {
                                    val progress = job.progress
                                    if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    else LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                                    val progressText = if (progress == null) "" else "$progress% · "
                                    Text(progressText + tr("已输出 ${formatBytes(job.bytes)} · ${job.parts} 个视频",
                                        "${formatBytes(job.bytes)} written · ${job.parts} videos"), style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton({ editor.cancelQueued(job.id) }, enabled = !editor.cancelling || job.state == QueueState.Queued) {
                                    Text(tr("取消", "Cancel"))
                                }
                            }
                            QueueState.Done -> {
                                Text(tr("已完成 · 100% · ${formatBytes(job.outputs.sumOf(Output::bytes))} · ${job.outputs.size} 个视频",
                                    "Done · 100% · ${formatBytes(job.outputs.sumOf(Output::bytes))} · ${job.outputs.size} videos"),
                                    style = MaterialTheme.typography.bodySmall)
                                Text(job.message, style = MaterialTheme.typography.bodySmall)
                                Row {
                                    val output = job.outputs.singleOrNull()
                                    if (output != null) {
                                        TextButton({ preview(output) }) { Text(tr("预览", "Preview")) }
                                        ShareButton(tr("分享", "Share")) { share(listOf(output)) }
                                    } else if (job.outputs.size > 1) {
                                        TextButton({ showParts(job.id) }) {
                                            Text(tr("查看 ${job.outputs.size} 个成品", "View ${job.outputs.size} outputs"))
                                        }
                                    }
                                }
                            }
                            else -> {
                                Text(job.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton({ showDetail(job.id) }) { Text(tr("查看详情", "Details")) }
                                    TextButton({ editor.retry(job.id); changeTab(TaskTab.Pending) }, enabled = !editor.loading) {
                                        Text(tr("重试", "Retry"))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (tab == TaskTab.Pending) {
                if (editor.importMessage.isNotBlank()) Text(editor.importMessage,
                    Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(importGallery, Modifier.weight(1f), enabled = !editor.loading) {
                        Text(tr("从相册导入", "Import from gallery"), maxLines = 1)
                    }
                    OutlinedButton(importFiles, Modifier.weight(1f), enabled = !editor.loading) {
                        Text(tr("从文件导入", "Import from files"), maxLines = 1)
                    }
                }
                val count = rows.count { it.selected }
                Button({ editor.export(); changeTab(TaskTab.Processing) }, enabled = count > 0 && !editor.loading,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Text(tr("导出已选 ($count)", "Export selected ($count)"))
                }
            }
        }
        if (running > 0) Text(tr("正在处理 $running 个视频，请保持帧渡在前台并勿锁屏。",
            "Processing $running videos. Keep ZhenDu open and the screen on."), Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall)
    }
    }
    if (confirmStop) ConfirmListAction(
        tr("取消全部导出？", "Cancel all exports?"),
        tr("停止当前导出，取消排队任务。已经导出的成品会保留。",
            "Stop the current export and cancel queued jobs. Finished videos are kept."),
        tr("取消全部", "Cancel all"), { confirmStop = false }, tr("继续处理", "Keep processing")
    ) {
        editor.cancelAll()
        confirmStop = false
    }
    clear?.let { action ->
        val pending = action == TaskTab.Pending.name
        ConfirmListAction(
            if (pending) tr("清空所有待处理视频？", "Clear all pending videos?") else tr("清空历史记录？", "Clear history?"),
            if (pending) tr("只移除待处理列表中的条目。源视频和已提交任务会保留。",
                "This clears the pending list. Source files and submitted jobs are kept.")
            else tr("只清除帧渡的历史记录。相册里的成品会保留。",
                "This clears ZhenDu’s history. Exported videos stay in the gallery."),
            tr("清空", "Clear"), { clear = null }
        ) {
            if (pending) editor.clearDrafts() else editor.clearHistory()
            clear = null
        }
    }
}

@Composable
internal fun ConfirmListAction(title: String, text: String, confirm: String, dismiss: () -> Unit,
                               dismissLabel: String = tr("取消", "Cancel"), apply: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(apply) { Text(confirm) } },
        dismissButton = { TextButton(dismiss) { Text(dismissLabel) } })
}

@Composable
internal fun VideoRow(editor: VideoEditor, source: Source, showResolution: Boolean = true, open: (() -> Unit)? = null) {
    val bitmap by produceState<Bitmap?>(null, source.uri) { value = editor.thumbnail(source) }
    val tap = if (open == null) Modifier else Modifier.clickable(onClick = open)
    Row(Modifier.fillMaxWidth().then(tap).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(Modifier.size(width = 84.dp, height = 54.dp), shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant) {
            val image = bitmap
            if (image == null) Box(contentAlignment = Alignment.Center) { ControlIcon(Glyph.Play) }
            else Image(image.asImageBitmap(), null, Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
        }
        Column(Modifier.weight(1f)) {
            Text(source.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(listOfNotNull(clock(source.duration), source.bytes?.let(::formatBytes),
                "${source.width} × ${source.height}".takeIf { showResolution }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall)
            if (source.dateMs > 0) Text(sourceDate(source), style = MaterialTheme.typography.bodySmall)
            if (source.location.isNotBlank()) Text(source.location, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun sourceDate(source: Source) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(source.dateMs))

@Composable
private fun SelectionText(value: String, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    androidx.compose.foundation.text.selection.SelectionContainer { Text(value, style = style) }
}

@Composable
internal fun ShareButton(label: String, action: () -> Unit) {
    TextButton(action) {
        ControlIcon(Glyph.Share)
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

private fun Context.copyText(value: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ZhenDu", value))
}
