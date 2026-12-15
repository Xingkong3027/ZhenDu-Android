package com.xingkong3027.zhendu

import android.database.ContentObserver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun GalleryScreen(close: () -> Unit, importFiles: () -> Unit, importSystem: (() -> Unit)?,
                           confirm: (List<Uri>) -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val thumbnails = remember(resolver) { GalleryThumbnails(resolver) }
    val gridPositions = rememberSaveableStateHolder()
    var access by remember { mutableStateOf(galleryAccess(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    var library by remember { mutableStateOf<GalleryLibrary?>(null) }
    var queryFailed by remember { mutableStateOf(false) }
    var albumKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showAlbums by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var previewUri by rememberSaveable { mutableStateOf<String?>(null) }
    var previewingSelected by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val current = galleryAccess(context)
        if (current != access || current == GalleryAccess.Selected) library = null
        access = current
        refresh++
    }
    val requestAccess = { permission.launch(galleryPermissions()) }
    DisposableEffect(lifecycle, resolver) {
        var lastAccess = galleryAccess(context)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val current = galleryAccess(context)
                if (current != lastAccess || current == GalleryAccess.Selected) {
                    library = null
                    refresh++
                }
                lastAccess = current
                access = current
            }
        }
        val media = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { refresh++ }
        }
        resolver.registerContentObserver(galleryCollection, true, media)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            resolver.unregisterContentObserver(media)
        }
    }
    LaunchedEffect(access, refresh) {
        queryFailed = false
        if (access == GalleryAccess.None) {
            library = null
            return@LaunchedEffect
        }
        if (refresh != 0) delay(140)
        try {
            val snapshot = queryGallery(resolver)
            library = snapshot
            if (albumKey != null && snapshot.albums.none { it.key == albumKey }) albumKey = null
            selected = ArrayList(selected.filter(snapshot.byUri::containsKey))
            if (previewUri !in snapshot.byUri) previewUri = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            library = null
            queryFailed = true
        }
    }
    val selectionOrder = remember(selected) { selected.withIndex().associate { (index, uri) -> uri to index + 1 } }
    val all = library
    val album = all?.albums?.firstOrNull { it.key == albumKey }
    val videos = album?.videos ?: all?.videos.orEmpty()
    val preview = if (access == GalleryAccess.None) null else all?.byUri?.get(previewUri)
    val toggle: (GalleryVideo, Boolean) -> Unit = { video, checked ->
        val uri = video.uri.toString()
        selected = ArrayList(if (checked) selected + uri else selected - uri)
    }
    BackHandler {
        when {
            previewUri != null -> previewUri = null
            showAlbums -> showAlbums = false
            else -> close()
        }
    }

    Surface(Modifier.fillMaxSize().screenEntrance(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            if (preview != null) {
                val available = if (previewingSelected) selected.mapNotNull { all?.byUri?.get(it) } else emptyList()
                val index = available.indexOf(preview)
                GalleryPreview(preview, preview.uri.toString() in selectionOrder, { toggle(preview, it) },
                    { previewUri = null }, available.getOrNull(index - 1)?.takeIf { index >= 0 }?.let { previous ->
                        { previewUri = previous.uri.toString() }
                    }, available.getOrNull(index + 1)?.takeIf { index >= 0 }?.let { next ->
                        { previewUri = next.uri.toString() }
                    }, Modifier.weight(1f))
                return@Column
            }

            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphButton(Glyph.Back, tr("返回", "Back"), action = close)
                if (all != null && access != GalleryAccess.None) {
                    TextButton({ showAlbums = !showAlbums }, Modifier.weight(1f)) {
                        Text((album?.name?.ifBlank { null } ?: tr("全部视频", "All videos")) + if (showAlbums) " ▴" else " ▾",
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.width(48.dp))
                } else Text(tr("本机视频", "Local videos"), style = MaterialTheme.typography.titleLarge)
            }
            if (access == GalleryAccess.Selected) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("仅显示已授权视频", "Showing allowed videos"), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(requestAccess) { Text(tr("管理可访问视频", "Manage access")) }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    access == GalleryAccess.None || queryFailed -> Column(
                        Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(if (queryFailed) tr("暂时无法读取本机视频。", "Could not read local videos.")
                        else tr("允许帧渡读取设备上的视频，即可按相册浏览和多选。", "Allow video access to browse albums and select videos."))
                        Button({ if (queryFailed) refresh++ else requestAccess() }) {
                            Text(if (queryFailed) tr("重试", "Retry") else tr("允许访问视频", "Allow video access"))
                        }
                        OutlinedButton(importFiles) { Text(tr("从文件选", "Choose files")) }
                        if (importSystem != null) TextButton(importSystem) { Text(tr("使用系统内置", "Use system picker")) }
                    }
                    all == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    showAlbums -> GalleryAlbums(all, albumKey, thumbnails) { picked ->
                        albumKey = picked
                        showAlbums = false
                    }
                    videos.isEmpty() -> Text(tr("没有可选择的视频", "No videos available"), Modifier.align(Alignment.Center))
                    else -> gridPositions.SaveableStateProvider(albumKey ?: "all") {
                        GalleryGrid(videos, selectionOrder, thumbnails, toggle) {
                            previewingSelected = false
                            previewUri = it.uri.toString()
                        }
                    }
                }
            }
            if (all != null && access != GalleryAccess.None) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton({
                        previewingSelected = true
                        previewUri = selected.firstOrNull()
                    }, enabled = selected.isNotEmpty()) { Text(tr("预览已选", "Preview selected")) }
                    Button({ confirm(selected.mapNotNull { all.byUri[it]?.uri }) }, enabled = selected.isNotEmpty()) {
                        Text(tr("导入（${selected.size}）", "Import (${selected.size})"))
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryAlbums(library: GalleryLibrary, current: String?, thumbnails: GalleryThumbnails,
                          choose: (String?) -> Unit) {
    val names = remember(library) { library.albums.groupingBy { it.name }.eachCount() }
    LazyColumn(Modifier.fillMaxSize().screenEntrance().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            GalleryAlbumRow(tr("全部视频", "All videos"), "", library.videos, current == null, thumbnails) { choose(null) }
        }
        items(library.albums, key = GalleryAlbum::key) { album ->
            val detail = if ((names[album.name] ?: 0) > 1) album.cover.path.ifBlank { album.key.substringBefore(':') } else ""
            GalleryAlbumRow(album.name.ifBlank { tr("其他", "Other") }, detail, album.videos,
                current == album.key, thumbnails) { choose(album.key) }
        }
    }
}

@Composable
private fun GalleryAlbumRow(name: String, path: String, videos: List<GalleryVideo>, active: Boolean,
                            thumbnails: GalleryThumbnails, open: () -> Unit) {
    val state = if (active) tr("当前相册", "Current album") else ""
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
        .semantics { if (state.isNotEmpty()) stateDescription = state }
        .clickable(role = Role.Button, onClick = open).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GalleryImage(videos.firstOrNull(), thumbnails, false, Modifier.size(54.dp).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (path.isNotBlank()) Text(path, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(tr("${videos.size} 个", "${videos.size} videos"), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun GalleryGrid(videos: List<GalleryVideo>, selection: Map<String, Int>, thumbnails: GalleryThumbnails,
                        toggle: (GalleryVideo, Boolean) -> Unit, preview: (GalleryVideo) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().screenEntrance()) {
        val columns = (maxWidth.value / 106).toInt().coerceIn(3, 8)
        val grid = rememberLazyGridState()
        var dragging by remember { mutableStateOf(false) }
        val canScrub = videos.size > columns * 3
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(), state = grid,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(videos, key = { _, video -> video.uri.toString() }) { _, video ->
                Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp))) {
                    val name = video.name.ifBlank { tr("视频", "Video") }
                    GalleryImage(video, thumbnails, dragging, Modifier.fillMaxSize()
                        .semantics { contentDescription = name }
                        .clickable(role = Role.Button) { preview(video) })
                    val order = selection[video.uri.toString()]
                    val select = withFeedback { checked -> toggle(video, checked) }
                    val selectLabel = tr("选择 $name", "Select $name")
                    Box(Modifier.align(Alignment.TopEnd).size(48.dp).clip(CircleShape)
                        .semantics { contentDescription = selectLabel; if (order != null) stateDescription = order.toString() }
                        .toggleable(value = order != null, role = Role.Checkbox, onValueChange = select),
                        contentAlignment = Alignment.Center) {
                        Surface(Modifier.size(26.dp), shape = CircleShape, border = androidx.compose.foundation.BorderStroke(
                            1.dp, if (order == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary),
                            color = if (order == null) MaterialTheme.colorScheme.surface.copy(alpha = .78f)
                            else MaterialTheme.colorScheme.primary) {
                            Box(contentAlignment = Alignment.Center) {
                                if (order != null) Text(order.toString(), color = MaterialTheme.colorScheme.onPrimary,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Text(if (video.duration > 0) clock(video.duration) else "—",
                        Modifier.align(Alignment.BottomStart).padding(4.dp).clip(RoundedCornerShape(5.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = .85f)).padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (canScrub) GalleryScrubber(videos, grid, columns, dragging, { dragging = it },
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 3.dp, top = 8.dp, bottom = 8.dp))
    }
}

@Composable
private fun GalleryScrubber(videos: List<GalleryVideo>, grid: LazyGridState, columns: Int, dragging: Boolean,
                            setDragging: (Boolean) -> Unit, modifier: Modifier) {
    val english = LocalEnglish.current
    val format = remember(english) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(if (english) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE) }
    val label = tr("按日期快速滚动", "Scroll quickly by date")
    val lastRow = videos.lastIndex / columns
    var fraction by remember { mutableFloatStateOf(0f) }
    val currentFraction by remember(grid, columns, lastRow) {
        derivedStateOf {
            when {
                !grid.canScrollForward && grid.canScrollBackward -> 1f
                else -> (grid.firstVisibleItemIndex / columns).toFloat() / lastRow
            }
        }
    }
    val position = if (dragging) fraction else currentFraction
    BoxWithConstraints(modifier) {
        val travel = (maxHeight - 48.dp).coerceAtLeast(1.dp)
        val density = LocalDensity.current
        Row(Modifier.align(Alignment.TopEnd).offset(y = travel * position),
            verticalAlignment = Alignment.CenterVertically) {
            if (dragging) {
                val index = if (fraction >= 1f) videos.lastIndex else (fraction * lastRow).roundToInt() * columns
                val date = videos[index].time.takeIf { it > 0 }?.let {
                    format.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
                } ?: tr("日期未知", "Unknown date")
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(date, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), maxLines = 1)
                }
            }
            Box(Modifier.width(24.dp).height(48.dp), contentAlignment = Alignment.CenterEnd) {
                Box(Modifier.width(if (dragging) 12.dp else 6.dp).height(38.dp).clip(CircleShape)
                    .background(if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline))
            }
        }
        Box(Modifier.align(Alignment.TopEnd).offset(y = travel * position).size(width = 24.dp, height = 48.dp).systemGestureExclusion()
            .semantics { contentDescription = label }.pointerInput(videos, columns, travel, density) {
            detectVerticalDragGestures(
                onDragStart = {
                    fraction = currentFraction
                    setDragging(true)
                },
                onDragEnd = { setDragging(false) },
                onDragCancel = { setDragging(false) }
            ) { change, amount ->
                change.consume()
                fraction = (fraction + amount / travel.toPx()).coerceIn(0f, 1f)
                grid.requestScrollToItem((fraction * lastRow).roundToInt() * columns)
            }
        })
    }
}

private class GalleryThumbnails(private val resolver: android.content.ContentResolver) {
    private val cache = object : LruCache<GalleryVideo, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: GalleryVideo, value: Bitmap) = value.allocationByteCount
    }
    private val requests = Semaphore(3)

    fun cached(video: GalleryVideo) = cache.get(video)

    suspend fun load(video: GalleryVideo): Bitmap? = requests.withPermit {
        cache.get(video) ?: try {
            loadGalleryThumbnail(resolver, video.uri, 256).also { cache.put(video, it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { null }
    }
}

@Composable
private fun GalleryImage(video: GalleryVideo?, thumbnails: GalleryThumbnails, defer: Boolean, modifier: Modifier) {
    var bitmap by remember(video, thumbnails) { mutableStateOf(video?.let(thumbnails::cached)) }
    LaunchedEffect(video, defer) {
        if (video != null && !defer && bitmap == null) bitmap = thumbnails.load(video)
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) Image(image.asImageBitmap(), contentDescription = null,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else ControlIcon(Glyph.Play, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun GalleryPreview(video: GalleryVideo, selected: Boolean, toggle: (Boolean) -> Unit, close: () -> Unit,
                           previous: (() -> Unit)?, next: (() -> Unit)?, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(context) { ExoPlayer.Builder(context).build() }
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); player.release() }
    }
    LaunchedEffect(video.uri) {
        player.pause()
        player.setMediaItem(MediaItem.fromUri(video.uri))
        player.prepare()
    }
    Column(modifier.fillMaxWidth().screenEntrance(video.uri)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphButton(Glyph.Back, tr("返回", "Back"), action = close)
            Text(video.name.ifBlank { tr("视频预览", "Video preview") }, Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        VideoPlayer(player, video.duration, ExportSpec(), false, true, null, {}, Modifier.weight(1f).fillMaxWidth(), true)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton({ previous?.invoke() }, enabled = previous != null) { Text(tr("上一条", "Previous")) }
            val change = withFeedback(toggle)
            FilledTonalButton({ change(!selected) }) { Text(if (selected) tr("取消选择", "Deselect") else tr("选择", "Select")) }
            TextButton({ next?.invoke() }, enabled = next != null) { Text(tr("下一条", "Next")) }
        }
    }
}
