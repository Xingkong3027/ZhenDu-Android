package com.xingkong3027.zhendu

import android.content.ClipData
import android.content.ActivityNotFoundException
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
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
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
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receiveVideos(intent)
        setContent {
            val editor = viewModel<VideoEditor>()
            val language = editor.language
            val system = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language
            val english = language == Language.English || language == Language.Auto && system != "zh"
            CompositionLocalProvider(LocalEnglish provides english, LocalHapticsEnabled provides editor.hapticsEnabled,
                LocalInterfaceMotion provides editor.interfaceMotion) {
                MaterialTheme(colorScheme = colors) { EditorScreen(editor) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveVideos(intent)
    }

    @Suppress("DEPRECATION")
    private fun receiveVideos(intent: Intent) {
        if (intent.type?.startsWith("video/") != true) return
        val uris = buildList {
            when (intent.action) {
                Intent.ACTION_VIEW -> intent.data?.let(::add)
                Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(::add)
                Intent.ACTION_SEND_MULTIPLE -> addAll(intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty())
                else -> return
            }
            intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add) }
        }.filter { it.scheme == "content" }.distinct()
        if (uris.isNotEmpty()) androidx.lifecycle.ViewModelProvider(this)[VideoEditor::class.java].accept(uris)
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun EditorScreen(editor: VideoEditor) {
    val activity = LocalContext.current as ComponentActivity
    val view = LocalView.current
    val en = LocalEnglish.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), editor::accept)
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), editor::accept)
    val openFiles = { files.launch(arrayOf("video/*")) }
    var gallery by rememberSaveable { mutableStateOf(false) }
    var pickerUnavailable by rememberSaveable { mutableStateOf(false) }
    val systemPickerAvailable = { ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(activity) }
    LaunchedEffect(editor.galleryPicker) {
        if (editor.galleryPicker == GalleryPicker.BuiltIn ||
            editor.galleryPicker == GalleryPicker.Auto && !systemPickerAvailable()) {
            delay(350)
            editor.prepareGallery()
        }
    }
    val openSystemPicker = {
        systemPickerAvailable() && try {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
    val openGallery: () -> Unit = {
        when (editor.galleryPicker) {
            GalleryPicker.Auto -> if (!openSystemPicker()) gallery = true
            GalleryPicker.System -> if (!openSystemPicker()) pickerUnavailable = true
            GalleryPicker.BuiltIn -> gallery = true
        }
    }
    val source = editor.source
    val spec = editor.spec
    val editable = !editor.loading && source != null
    var page by rememberSaveable { mutableIntStateOf(0) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var playerResult by remember { mutableStateOf<Output?>(null) }
    var playerOwner by remember { mutableStateOf<Uri?>(null) }
    var savedOrientation by remember { mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    var settingsRevision by rememberSaveable { mutableIntStateOf(0) }
    var taskScreen by rememberSaveable { mutableStateOf(false) }
    var taskTab by rememberSaveable { mutableIntStateOf(0) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var partsId by rememberSaveable { mutableStateOf<String?>(null) }
    val hasRunning = editor.runningJobs.isNotEmpty()
    LaunchedEffect(hasRunning, taskScreen) {
        if (taskScreen && !hasRunning && taskTab == TaskTab.Processing.ordinal && editor.history.isNotEmpty()) {
            taskTab = TaskTab.History.ordinal
        }
    }
    fun openTasks(tab: TaskTab) {
        taskTab = tab.ordinal
        taskScreen = true
    }
    fun backFromTasks() {
        when {
            detailId != null -> detailId = null
            partsId != null -> partsId = null
            else -> taskScreen = false
        }
    }
    fun submit() {
        editor.export()
        openTasks(TaskTab.Processing)
    }
    val scroll = rememberScrollState()
    val player = remember(activity) { ExoPlayer.Builder(activity).build() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); player.release() }
    }
    val previewUri = playerResult?.uri ?: source?.uri
    val showPlayer = !gallery && (fullscreen || !taskScreen && !settings)
    LaunchedEffect(previewUri, showPlayer, gallery) {
        if (playerOwner != previewUri) {
            playerOwner = previewUri
            player.pause()
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
            if (previewUri == null) player.clearMediaItems()
            else {
                player.setMediaItem(MediaItem.fromUri(previewUri))
                if (!gallery) player.prepare()
                if (playerResult != null && showPlayer) player.play()
            }
        }
        if (!showPlayer) player.pause()
        if (gallery) player.stop()
        else if (showPlayer && previewUri != null && player.playbackState == Player.STATE_IDLE && player.playerError == null) {
            player.prepare()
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
    BackHandler(!gallery && (fullscreen || taskScreen || settings)) {
        when {
            fullscreen -> closeFull()
            settings -> settings = false
            else -> backFromTasks()
        }
    }
    DisposableEffect(fullscreen) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (fullscreen) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (fullscreen) controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
    fun mark(start: Boolean) {
        if (!editor.mark(player.currentPosition, start)) {
            if (editor.hapticsEnabled) Haptics.error(view)
            Toast.makeText(activity, choose(en, "A 点必须早于 B 点。", "Point A must be before B."), Toast.LENGTH_SHORT).show()
        }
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

    if (pickerUnavailable) {
        AlertDialog(onDismissRequest = { pickerUnavailable = false },
            title = { Text(tr("系统相册选择器不可用", "System photo picker unavailable")) },
            text = { Text(tr("可从文件选，或使用帧渡内置相册。", "Choose a file or open the in-app gallery.")) },
            confirmButton = { TextButton({ pickerUnavailable = false; openFiles() }) { Text(tr("从文件选", "Choose files")) } },
            dismissButton = { TextButton({ pickerUnavailable = false; gallery = true }) { Text(tr("程序内置", "In-app gallery")) } })
    }
    if (editor.importPromptCount > 0) {
        AlertDialog(
            onDismissRequest = { editor.decideImport(null) },
            title = { Text(tr("再次导入视频", "Import more videos")) },
            text = { Text(tr("列表已有待处理视频。如何导入新选的 ${editor.importPromptCount} 个视频？移除现有只会清理待处理列表。",
                "Videos are already pending. How do you want to import the ${editor.importPromptCount} selected videos? Replacing only clears the pending list.")) },
            confirmButton = { TextButton({ editor.decideImport(ImportAction.Add) }) { Text(tr("添加视频", "Add videos")) } },
            dismissButton = {
                Row {
                    TextButton({ editor.decideImport(null) }) { Text(tr("取消", "Cancel")) }
                    TextButton({ editor.decideImport(ImportAction.Replace) }) { Text(tr("移除现有", "Replace pending")) }
                }
            }
        )
    }
    if (gallery) {
        GalleryScreen(editor, close = { gallery = false }, importFiles = { gallery = false; openFiles() },
            importSystem = if (systemPickerAvailable()) ({
                if (openSystemPicker()) gallery = false else {
                    gallery = false
                    pickerUnavailable = true
                }
            }) else null,
            confirm = { gallery = false; editor.acceptLibrary(it) })
        return
    }
    if (fullscreen && previewUri != null) {
        VideoPlayer(player, playerResult?.durationMs ?: source?.duration ?: 0L, spec, playerResult == null && editable,
            true, { closeFull() }, ::mark, Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout),
            source?.fromLibrary == true && playerResult == null)
        return
    }
    if (taskScreen) {
        TaskScreen(editor, TaskTab.entries[taskTab], { taskTab = it.ordinal },
            editor.jobs.firstOrNull { it.id == detailId }, editor.jobs.firstOrNull { it.id == partsId },
            ::backFromTasks, { editor.select(it); taskScreen = false }, { detailId = it }, { partsId = it },
            { openFull(it) }, ::share, openGallery, openFiles)
        return
    }
    if (settings) {
        PreferencesScreen(editor) { settings = false }
        return
    }
    if (confirmReset) {
        ConfirmListAction(tr("重置处理参数", "Reset processing settings"),
            tr("将全部待处理视频的压缩、截取和分割参数恢复默认。", "Restore default compression, trim, and split settings for all pending videos."),
            tr("重置", "Reset"), { confirmReset = false }) {
            editor.resetDraftSpecs()
            settingsRevision++
            page = 0
            confirmReset = false
        }
    }

    Scaffold(modifier = Modifier.screenEntrance(),
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
                Row(Modifier.fillMaxWidth().statusBarsPadding().displayCutoutPadding().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("帧渡", "ZhenDu"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Row {
                        GlyphButton(Glyph.Reset, tr("重置处理参数", "Reset processing settings"),
                            enabled = editable) { confirmReset = true }
                        GlyphButton(Glyph.Tasks, tr("任务列表", "Tasks")) {
                            openTasks(if (editor.runningJobs.isNotEmpty()) TaskTab.Processing
                                else if (editor.drafts.isNotEmpty()) TaskTab.Pending else TaskTab.History)
                        }
                        GlyphButton(Glyph.Settings, tr("设置", "Settings")) { settings = true }
                    }
                }
            }
        }
    ) { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(insets).windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
        ) {
            val wide = maxWidth >= 560.dp && maxWidth > maxHeight
            val pickerRow: @Composable () -> Unit = {
                if (editor.drafts.size > 1) {
                    var menu by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box {
                            FilledTonalIconButton({ menu = true }, Modifier.semantics {
                                contentDescription = choose(en, "添加视频", "Add videos")
                            }) { ControlIcon(Glyph.Add) }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text(tr("显示完整列表", "Show full list")) },
                                    onClick = { menu = false; openTasks(TaskTab.Pending) })
                                DropdownMenuItem(text = { Text(tr("从相册导入", "Import from gallery")) },
                                    onClick = { menu = false; openGallery() }, enabled = !editor.loading)
                                DropdownMenuItem(text = { Text(tr("从文件导入", "Import from files")) },
                                    onClick = { menu = false; openFiles() }, enabled = !editor.loading)
                            }
                        }
                        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            items(editor.drafts, key = VideoJob::id) { job ->
                                val label: @Composable () -> Unit = {
                                    Text(job.source.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                val width = Modifier.widthIn(max = 152.dp)
                                val padding = PaddingValues(horizontal = 13.dp)
                                if (job.id == editor.activeId) FilledTonalButton({ editor.select(job.id) }, width,
                                    contentPadding = padding, content = { label() })
                                else OutlinedButton({ editor.select(job.id) }, width,
                                    contentPadding = padding, content = { label() })
                            }
                        }
                    }
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(openGallery, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !editor.loading) {
                        Text(tr("从相册选", "Gallery"))
                    }
                    OutlinedButton(openFiles, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !editor.loading) {
                        Text(tr("从文件选", "Files"))
                    }
                }
                if (editor.importMessage.isNotBlank()) Text(editor.importMessage, style = MaterialTheme.typography.bodySmall)
            }
            if (source == null) {
                Column(Modifier.align(Alignment.TopCenter).widthIn(max = 560.dp).fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    pickerRow()
                    SettingsCard {
                        Text(tr("压缩、截取和分割视频", "Compress, trim and split videos"), style = MaterialTheme.typography.titleLarge)
                        Text(tr("选择视频开始处理。", "Select videos to begin."))
                        if (editor.runningJobs.isNotEmpty()) TextButton({ openTasks(TaskTab.Processing) }) {
                            Text(tr("查看正在处理的任务", "View processing tasks"))
                        } else if (editor.history.isNotEmpty()) TextButton({ openTasks(TaskTab.History) }) {
                            Text(tr("查看处理结果", "View results"))
                        }
                    }
                    HomeTip()
                }
            } else {
                val header: @Composable () -> Unit = {
                    Text(source.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull("${source.width} × ${source.height}", clock(source.duration), source.bytes?.let(::formatBytes))
                        .joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
                val preview: @Composable (Modifier) -> Unit = { modifier ->
                    VideoPlayer(player, source.duration, spec, editable, false, { openFull() }, ::mark,
                        modifier.clip(RoundedCornerShape(14.dp)), source.fromLibrary)
                }
                val tabs: @Composable () -> Unit = {
                    PrimaryTabRow(selectedTabIndex = page) {
                        listOf(tr("压缩", "Compress"), tr("截取", "Trim"), tr("分割", "Split")).forEachIndexed { index, label ->
                            Tab(selected = page == index, onClick = { page = index }, text = { Text(label) })
                        }
                    }
                }
                val controls: @Composable () -> Unit = {
                    if (editor.drafts.size > 1) {
                        val section = EditSection.entries[page]
                        val names = listOf(tr("同步压缩参数", "Sync compression"), tr("同步截取参数", "Sync trim"),
                            tr("同步分割参数", "Sync splitting"))
                        OutlinedButton({ editor.sync(section) }, Modifier.fillMaxWidth(),
                            enabled = editable && editor.drafts.any { it.id != editor.activeId && it.selected }) {
                            Text(names[page])
                        }
                    }
                    key(editor.activeId, page, settingsRevision) {
                        Column(Modifier.screenEntrance(page)) {
                            when (page) {
                                0 -> CompressionPage(source, editor, editable)
                                1 -> TrimPage(source, spec, editable, player, editor::update, ::mark)
                                2 -> SplitPage(spec, editable, editor::update)
                            }
                        }
                    }
                }
                if (wide) {
                    Row(Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            preview(Modifier.weight(1f).fillMaxWidth())
                            header()
                        }
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            tabs()
                            Column(Modifier.weight(1f).verticalScroll(scroll).padding(vertical = 6.dp)) { pickerRow(); controls() }
                            ExportBar(editor, editable, ::submit)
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
                        ExportBar(editor, editable, ::submit)
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun VideoPlayer(player: ExoPlayer, duration: Long, spec: ExportSpec, canMark: Boolean,
                         fullscreen: Boolean, toggleFull: (() -> Unit)?, mark: (Boolean) -> Unit, modifier: Modifier,
                         fromLibrary: Boolean = false) {
    var current by remember(player) { mutableLongStateOf(0L) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var show by remember { mutableStateOf(true) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var controlsHeight by remember { mutableIntStateOf(0) }
    var normalSpeed by remember(player) { mutableStateOf<PlaybackParameters?>(null) }
    var tracks by remember(player) { mutableStateOf(player.currentTracks) }
    var failed by remember(player) { mutableStateOf(player.playerError != null) }
    val endBoost = {
        normalSpeed?.let {
            normalSpeed = null
            player.playbackParameters = it
        }
        Unit
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(value: Tracks) { tracks = value }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlayerErrorChanged(error: PlaybackException?) { failed = error != null }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { endBoost() }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) endBoost()
            }
        }
        player.addListener(listener)
        onDispose {
            endBoost()
            player.removeListener(listener)
        }
    }
    val selectableText = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
    val captionsOn = selectableText.any { it.isSelected }
    val toggleCaptions = {
        val parameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, captionsOn)
        if (!captionsOn) {
            selectableText.firstOrNull()?.let { group ->
                val index = (0 until group.length).firstOrNull(group::isTrackSupported)
                if (index != null) parameters.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            }
        }
        player.trackSelectionParameters = parameters.build()
    }
    LaunchedEffect(player) {
        while (true) { current = player.currentPosition; delay(160) }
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
    val currentTogglePlay by rememberUpdatedState(togglePlay)
    val gestureLabel = tr("切换播放器控制栏", "Toggle player controls")
    BoxWithConstraints(modifier.background(Color.Black)) {
        val useFullMarkerLabels = fullscreen || maxWidth >= 360.dp
        val controlsVisible = show || !playing
        AndroidView(factory = { PlayerView(it).apply { useController = false } },
            onReset = null, update = { view ->
                view.player = player
                val subtitleView = view.subtitleView
                val height = (subtitleView?.height ?: 0).takeIf { it > 0 } ?: constraints.maxHeight
                val spacing = if (controlsVisible && height > 0) (controlsHeight.toFloat() / height + 0.055f)
                    .coerceIn(0.08f, 0.65f) else 0.08f
                subtitleView?.setBottomPaddingFraction(spacing)
            },
            onRelease = { it.player = null }, modifier = Modifier.fillMaxSize())
        Box(Modifier.matchParentSize().semantics {
            onClick(gestureLabel) { show = !show; true }
        }.pointerInput(player) {
            detectTapGestures(
                onPress = { try { tryAwaitRelease() } finally { endBoost() } },
                onTap = { show = !show },
                onDoubleTap = { currentTogglePlay(); show = true },
                onLongPress = { point ->
                    val edge = minOf(size.width * 0.22f, 84.dp.toPx())
                    if ((point.x <= edge || point.x >= size.width - edge) &&
                        player.isPlaying && normalSpeed == null) {
                        normalSpeed = player.playbackParameters
                        player.setPlaybackSpeed(2f)
                    }
                }
            )
        })
        if (normalSpeed != null) Surface(Modifier.align(Alignment.TopCenter).padding(12.dp),
            shape = RoundedCornerShape(16.dp), color = Color(0xC8000000), contentColor = Color.White) {
            Text("2×", Modifier.padding(horizontal = 12.dp, vertical = 5.dp))
        }
        if (failed && fromLibrary) Surface(Modifier.align(Alignment.Center).padding(16.dp),
            shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Text(tr("无法预览此视频。请检查相册授权和源文件，或重新选择。",
                "Cannot preview this video. Check gallery access and the source, or select it again."), Modifier.padding(12.dp))
        }
        val motion = LocalInterfaceMotion.current
        AnimatedVisibility(visible = controlsVisible, modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (motion) fadeIn(tween(130)) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(170)) else ExitTransition.None) {
            Column(Modifier.fillMaxWidth().onSizeChanged { controlsHeight = it.height }
                .background(Color(0xC8000000)).padding(horizontal = 6.dp)) {
                if (spec.trim && canMark) Text(
                    "A ${clock(spec.startMs)} · B ${clock(spec.endMs)}",
                    Modifier.padding(start = 10.dp, top = 6.dp), color = Color.White,
                    style = MaterialTheme.typography.bodySmall)
                val total = duration.coerceAtLeast(1)
                val sliderValue = dragging ?: current.coerceIn(0, total) / total.toFloat()
                val sliderInteractions = remember { MutableInteractionSource() }
                val sliderDragged by sliderInteractions.collectIsDraggedAsState()
                val ticks = rememberSliderTicks()
                Slider(value = sliderValue,
                    onValueChange = {
                        ticks?.changed(sliderDragged, sliderValue, it, maxOf(0.05f, 500f / total))
                        dragging = it
                    },
                    onValueChangeFinished = {
                        dragging?.let { player.seekTo((it * total).roundToLong()); current = player.currentPosition }
                        dragging = null
                    },
                    modifier = Modifier.fillMaxWidth().height(34.dp), interactionSource = sliderInteractions)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(playGlyph, playLabel, Color.White, action = togglePlay)
                    val time = clock(dragging?.let { (it * total).roundToLong() } ?: current)
                    Text(if (fullscreen) "$time / ${clock(duration)}" else time,
                        Modifier.weight(1f), maxLines = 1, color = Color.White, style = MaterialTheme.typography.bodySmall)
                    if (canMark) {
                        TextButton({ mark(true) }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                            Text(if (useFullMarkerLabels) tr("设 A", "Set A") else "A")
                        }
                        TextButton({ mark(false) }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                            Text(if (useFullMarkerLabels) tr("设 B", "Set B") else "B")
                        }
                    }
                    if (selectableText.isNotEmpty()) {
                        GlyphButton(if (captionsOn) Glyph.Captions else Glyph.CaptionsOff,
                            if (captionsOn) tr("隐藏字幕", "Hide subtitles") else tr("显示字幕", "Show subtitles"),
                            Color.White, action = toggleCaptions)
                    }
                    if (toggleFull != null) {
                        GlyphButton(if (fullscreen) Glyph.ExitFullscreen else Glyph.Fullscreen,
                            if (fullscreen) tr("退出全屏", "Exit fullscreen") else tr("全屏", "Fullscreen"),
                            Color.White, action = toggleFull)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportBar(editor: VideoEditor, editable: Boolean, submit: () -> Unit) {
    Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(editor.spec.summary(LocalEnglish.current), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            val count = editor.drafts.count { it.selected }
            Button(submit, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = editable && count > 0) {
                Text(if (editor.drafts.size <= 1) tr("导出并保存到相册", "Export to gallery")
                    else tr("导出已选 ($count)", "Export selected ($count)"))
            }
            if (editor.runningJobs.isNotEmpty()) {
                Text(tr("正在处理 ${editor.runningJobs.size} 个视频 · 请保持帧渡在前台并勿锁屏",
                    "Processing ${editor.runningJobs.size} videos · Keep ZhenDu open and the screen on"),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

fun clock(millis: Long): String {
    val elapsed = millis.coerceAtLeast(0)
    val seconds = elapsed / 1000
    val minutes = (seconds / 60 % 60).toString().padStart(2, '0')
    val remainder = (seconds % 60).toString().padStart(2, '0')
    return if (seconds >= 3600) "${seconds / 3600}:$minutes:$remainder"
    else "$minutes:$remainder.${elapsed / 100 % 10}"
}
