package com.xingkong3027.zhendu

import android.content.ClipData
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToLong

private val colors = darkColorScheme(
    primary = Color(0xFF79E5CB), onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF174A40), onPrimaryContainer = Color(0xFFA4F4E0),
    secondaryContainer = Color(0xFF24413A), onSecondaryContainer = Color(0xFFD5EFE7),
    background = Color(0xFF101817), onBackground = Color(0xFFE8F2EF),
    surface = Color(0xFF141E1C), surfaceContainer = Color(0xFF1D2A27),
    onSurface = Color(0xFFE8F2EF), onSurfaceVariant = Color(0xFFB4CAC4), outline = Color(0xFF819B92)
)

val LocalEnglish = compositionLocalOf { false }
@Composable fun tr(zh: String, en: String) = choose(LocalEnglish.current, zh, en)

class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incoming = videoUri(intent)
        setContent {
            val editor = viewModel<VideoEditor>()
            val language = editor.language
            val system = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language
            val english = language == Language.English || language == Language.Auto && system != "zh"
            LaunchedEffect(incoming) { incoming?.let { incoming = null; editor.accept(it) } }
            CompositionLocalProvider(LocalEnglish provides english) {
                MaterialTheme(colorScheme = colors) { EditorScreen(editor) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incoming = videoUri(intent)
    }

    @Suppress("DEPRECATION")
    private fun videoUri(intent: Intent): Uri? {
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            else -> null
        }
        return uri?.takeIf { it.scheme == "content" && intent.type?.startsWith("video/") == true }?.also {
            runCatching { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun EditorScreen(editor: VideoEditor) {
    val activity = LocalContext.current as ComponentActivity
    val en = LocalEnglish.current
    fun import(uri: Uri?) {
        uri ?: return
        runCatching { activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        editor.accept(uri)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), ::import)
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), ::import)
    val source = editor.source
    val spec = editor.spec
    val editable = !editor.exporting && !editor.loading
    var page by rememberSaveable { mutableIntStateOf(0) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var playerResult by remember { mutableStateOf<Output?>(null) }
    var playerOwner by remember { mutableStateOf<Uri?>(null) }
    var savedOrientation by remember { mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val player = remember(activity) { ExoPlayer.Builder(activity).build() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); player.release() }
    }
    val previewUri = playerResult?.uri ?: source?.uri
    LaunchedEffect(previewUri) {
        if (playerOwner != previewUri) {
            playerOwner = previewUri
            player.pause()
            if (previewUri == null) player.clearMediaItems()
            else { player.setMediaItem(MediaItem.fromUri(previewUri)); player.prepare() }
        }
    }
    LaunchedEffect(editor.exporting) { if (editor.exporting) player.pause() }
    DisposableEffect(editor.exporting) {
        if (editor.exporting) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    fun openFull(result: Output? = null) {
        savedOrientation = activity.requestedOrientation
        playerResult = result
        fullscreen = true
        if (result == null && source != null) activity.requestedOrientation =
            if (source.width > source.height) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }
    fun closeFull() {
        fullscreen = false
        playerResult = null
        activity.requestedOrientation = savedOrientation
    }
    BackHandler(fullscreen) { closeFull() }
    DisposableEffect(fullscreen) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (fullscreen) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (fullscreen) controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
    fun mark(start: Boolean) {
        if (!editor.mark(player.currentPosition, start)) Toast.makeText(activity,
            choose(en, "A 点必须早于 B 点。", "Point A must be before B."), Toast.LENGTH_SHORT).show()
    }
    fun share(items: List<Output>) {
        if (items.isEmpty()) return
        val action = Intent(if (items.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = items.map { it.mime }.distinct().singleOrNull() ?: "video/*"
            if (items.size == 1) putExtra(Intent.EXTRA_STREAM, items.first().uri)
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(items.map { it.uri }))
            val clip = ClipData.newUri(activity.contentResolver, "ZhenDu", items.first().uri)
            items.drop(1).forEach { clip.addItem(ClipData.Item(it.uri)) }
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(action, choose(en, "分享视频", "Share video")))
    }

    if (fullscreen && previewUri != null) {
        VideoPlayer(player, playerResult?.durationMs ?: source?.duration ?: 0L, spec, playerResult == null && editable,
            true, { closeFull() }, ::mark, Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout))
        return
    }
    if (settings) PreferencesDialog(editor, { settings = false })
    if (editor.completion && editor.outputs.isNotEmpty()) {
        CompletionDialog(editor, editor::dismissCompletion, { openFull(it) }, ::share)
    }

    Scaffold(
        topBar = {
            Surface {
                Row(Modifier.fillMaxWidth().statusBarsPadding().displayCutoutPadding().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("帧渡", "ZhenDu"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    GlyphButton(Glyph.Settings, tr("设置", "Settings")) { settings = true }
                }
            }
        }
    ) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(insets).windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
        ) {
            val wide = maxWidth >= 560.dp && maxWidth > maxHeight
            val pickerRow: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                        Modifier.weight(1f).heightIn(min = 48.dp), enabled = editable) { Text(tr("从相册选", "Gallery")) }
                    OutlinedButton({ files.launch(arrayOf("video/*")) }, Modifier.weight(1f).heightIn(min = 48.dp),
                        enabled = editable) { Text(tr("从文件选", "Files")) }
                }
            }
            if (source == null) {
                Column(Modifier.align(Alignment.TopCenter).widthIn(max = 560.dp).fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    pickerRow()
                    SettingsCard {
                        Text(tr("压缩、截取和分割视频", "Compress, trim and split videos"), style = MaterialTheme.typography.titleLarge)
                        Text(editor.status.ifBlank { choose(en, "选择一个视频开始处理。", "Select a video to begin.") })
                    }
                }
            } else {
                val header: @Composable () -> Unit = {
                    Text(source.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull("${source.width} × ${source.height}", clock(source.duration), source.bytes?.let(::formatBytes))
                        .joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
                val preview: @Composable (Modifier) -> Unit = { modifier ->
                    VideoPlayer(player, source.duration, spec, editable, false, { openFull() }, ::mark, modifier.clip(RoundedCornerShape(14.dp)))
                }
                val tabs: @Composable () -> Unit = {
                    PrimaryTabRow(selectedTabIndex = page) {
                        listOf(tr("压缩", "Compress"), tr("截取", "Trim"), tr("分割", "Split")).forEachIndexed { index, label ->
                            Tab(selected = page == index, onClick = { page = index }, text = { Text(label) })
                        }
                    }
                }
                val controls: @Composable () -> Unit = {
                    when (page) {
                        0 -> CompressionPage(source, editor, editable)
                        1 -> TrimPage(source, spec, editable, player, editor::update, ::mark)
                        2 -> SplitPage(spec, editable, editor::update)
                    }
                    if (editor.outputs.isNotEmpty()) TextButton({ editor.completion = true }) {
                        Text(tr("查看导出结果", "View export results"))
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            pickerRow()
                            header()
                            preview(Modifier.weight(1f).fillMaxWidth())
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            tabs()
                            Column(Modifier.weight(1f).verticalScroll(scroll).padding(vertical = 6.dp)) { controls() }
                            ExportBar(editor, editable)
                        }
                    }
                } else {
                    Column(Modifier.align(Alignment.TopCenter).widthIn(max = 600.dp).fillMaxSize()) {
                        Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            pickerRow()
                            header()
                            preview(Modifier.fillMaxWidth().height(215.dp))
                            tabs()
                            controls()
                        }
                        ExportBar(editor, editable)
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(player: ExoPlayer, duration: Long, spec: ExportSpec, canMark: Boolean,
                        fullscreen: Boolean, toggleFull: () -> Unit, mark: (Boolean) -> Unit, modifier: Modifier) {
    var current by remember(player) { mutableLongStateOf(0L) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var show by remember { mutableStateOf(true) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        while (true) { current = player.currentPosition; playing = player.isPlaying; delay(160) }
    }
    LaunchedEffect(playing, show, dragging) {
        if (show && playing && dragging == null) { delay(4000); show = false }
    }
    val playLabel = if (playing) tr("暂停", "Pause") else tr("播放", "Play")
    val playGlyph = if (playing) Glyph.Pause else Glyph.Play
    val togglePlay = {
        if (player.isPlaying) player.pause()
        else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
    }
    Box(modifier.background(Color.Black)) {
        AndroidView(factory = { PlayerView(it).apply { useController = false } },
            onReset = null, update = { it.player = player },
            onRelease = { it.player = null }, modifier = Modifier.fillMaxSize())
        Box(Modifier.matchParentSize().clickable(
            interactionSource = null, indication = null, onClickLabel = tr("切换播放器控制栏", "Toggle player controls")
        ) { show = !show })
        AnimatedVisibility(visible = show || !playing, modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(130)), exit = fadeOut(tween(170))) {
            Column(Modifier.fillMaxWidth().background(Color(0xC8000000)).padding(horizontal = 6.dp)) {
                if (spec.trim && canMark) Text(
                    "A ${clock(spec.startMs)} · B ${clock(spec.endMs)}",
                    Modifier.padding(start = 10.dp, top = 6.dp), color = Color.White,
                    style = MaterialTheme.typography.bodySmall)
                val total = duration.coerceAtLeast(1)
                Slider(value = dragging ?: (current.coerceIn(0, total) / total.toFloat()),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = {
                        dragging?.let { player.seekTo((it * total).roundToLong()); current = player.currentPosition }
                        dragging = null
                    },
                    modifier = Modifier.fillMaxWidth().height(34.dp))
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .padding(horizontal = if (fullscreen) 54.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (!fullscreen) GlyphButton(playGlyph, playLabel, togglePlay)
                    val time = clock(dragging?.let { (it * total).roundToLong() } ?: current)
                    Text(if (fullscreen) "$time / ${clock(duration)}" else time,
                        Modifier.weight(1f), maxLines = 1, color = Color.White, style = MaterialTheme.typography.bodySmall)
                    if (canMark) {
                        TextButton({ mark(true) }, contentPadding = PaddingValues(horizontal = 5.dp)) { Text(tr("设 A", "Set A")) }
                        TextButton({ mark(false) }, contentPadding = PaddingValues(horizontal = 5.dp)) { Text(tr("设 B", "Set B")) }
                    }
                    if (!fullscreen) GlyphButton(Glyph.Fullscreen, tr("全屏", "Fullscreen"), toggleFull)
                }
            }
        }
        if (fullscreen) {
            Surface(Modifier.align(Alignment.BottomStart).padding(start = 6.dp), shape = CircleShape,
                color = Color(0xB3000000), contentColor = Color.White) {
                GlyphButton(playGlyph, playLabel, togglePlay)
            }
            Surface(Modifier.align(Alignment.BottomEnd).padding(end = 6.dp), shape = CircleShape,
                color = Color(0xB3000000), contentColor = Color.White) {
                GlyphButton(Glyph.ExitFullscreen, tr("退出全屏", "Exit fullscreen"), toggleFull)
            }
        }
    }
}

@Composable
private fun ExportBar(editor: VideoEditor, editable: Boolean) {
    Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(editor.spec.summary(LocalEnglish.current), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            if (editor.status.isNotBlank() && !editor.completion) Text(editor.status,
                style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (editor.exporting) {
                val progress = editor.progress
                if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(editor::cancel, Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = !editor.cancelling) { Text(tr("取消", "Cancel")) }
            } else Button(editor::export, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = editable) {
                Text(tr("导出并保存到相册", "Export to gallery"))
            }
        }
    }
}

@Composable
private fun CompletionDialog(editor: VideoEditor, close: () -> Unit, preview: (Output) -> Unit, share: (List<Output>) -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(tr("导出完成", "Export complete")) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("相册「帧渡」", "Saved to the ZhenDu album") + " · ${formatBytes(editor.outputs.sumOf { it.bytes })}")
                if (editor.warning.isNotBlank()) Text(editor.warning, color = MaterialTheme.colorScheme.error)
                editor.outputs.forEach { output ->
                    HorizontalDivider()
                    Text(output.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${clock(output.durationMs)} · ${formatBytes(output.bytes)}", style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton({ preview(output) }) { Text(tr("预览", "Preview")) }
                        TextButton({ share(listOf(output)) }) { Text(tr("分享", "Share")) }
                    }
                }
            }
        }, confirmButton = { TextButton({ share(editor.outputs) }) {
            Text(if (editor.outputs.size > 1) tr("分享全部", "Share all") else tr("分享", "Share"))
        } }, dismissButton = { TextButton(close) { Text(tr("完成", "Done")) } })
}

fun clock(millis: Long): String {
    val seconds = millis.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%02d:%02d.%d", seconds / 60, seconds % 60, millis.coerceAtLeast(0) / 100 % 10)
}
