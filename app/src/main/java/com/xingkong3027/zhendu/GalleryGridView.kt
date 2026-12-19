package com.xingkong3027.zhendu

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class GalleryPalette(val placeholder: Int, val foreground: Int, val selected: Int, val selectedInk: Int)

internal object GalleryHandle {
    const val end = 3
    const val width = 24
    const val height = 48
    const val inset = 8
}

internal class GalleryGridView(
    context: Context,
    private val columns: Int,
    private val tilePixels: Int,
    private val thumbnails: GalleryThumbnails,
    private val scope: CoroutineScope
) : RecyclerView(context) {
    private val grid = GridLayoutManager(context, columns)
    private val thumbnailsAdapter = VideoAdapter()
    private var videos: List<GalleryVideo> = emptyList()
    private var selection: Map<String, Int> = emptyMap()
    private var palette = GalleryPalette(Color.DKGRAY, Color.WHITE, Color.WHITE, Color.BLACK)
    private var selectLabel = ""
    private var videoLabel = ""
    private var haptics = false
    private var openVideo: (GalleryVideo) -> Unit = {}
    private var pickVideo: (GalleryVideo, Boolean) -> Unit = { _, _ -> }
    private var prefetch: Job? = null
    private var lastWindow: IntRange = IntRange.EMPTY
    private var direction = 1
    var onPositionChanged: (Int, Int, Boolean) -> Unit = { _, _, _ -> }
    var onScrub: (Float?) -> Unit = {}
    private var activePointer = -1
    private var grabOffset = 0f
    private var scrubFraction = 0f
    private val trackTop get() = dp(GalleryHandle.inset)
    private val thumbHeight get() = dp(GalleryHandle.height)
    private val touchLeft get() = width - dp(GalleryHandle.end) - dp(GalleryHandle.width)
    private val travel get() = (height - 2 * trackTop - thumbHeight).coerceAtLeast(1)
    private var pendingJump = NO_POSITION
    private var lastJumpAt = 0L
    private val applyJump = Runnable {
        val index = pendingJump
        pendingJump = NO_POSITION
        if (index in videos.indices) {
            lastJumpAt = SystemClock.uptimeMillis()
            grid.scrollToPositionWithOffset(index, 0)
        }
    }
    private var scrubbing = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        layoutManager = grid
        setHasFixedSize(true)
        itemAnimator = null
        clipToPadding = true
        // With top padding GridLayoutManager 1.3 can re-anchor to the fully clipped
        // preceding row on every thumbnail relayout. Keep the top inset outside.
        setPadding(dp(8), 0, dp(8), 0)
        addItemDecoration(object : ItemDecoration() {
            override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: State) {
                val column = (view.layoutParams as GridLayoutManager.LayoutParams).spanIndex
                val gap = dp(4)
                outRect.set(column * gap / columns, 0, gap - (column + 1) * gap / columns, gap)
            }
        })
        adapter = thumbnailsAdapter
        addOnScrollListener(object : OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy != 0) direction = if (dy > 0) 1 else -1
                updatePosition()
            }
        })
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // A date jump can replace every visible row at once, including two partial rows.
        val rows = h / (tilePixels + dp(4)) + 2
        recycledViewPool.setMaxRecycledViews(0, columns * rows)
    }

    fun show(
        items: List<GalleryVideo>,
        checked: Map<String, Int>,
        colors: GalleryPalette,
        selectText: String,
        fallbackName: String,
        vibrate: Boolean,
        toggle: (GalleryVideo, Boolean) -> Unit,
        preview: (GalleryVideo) -> Unit
    ) {
        openVideo = preview
        pickVideo = toggle
        haptics = vibrate
        val redraw = palette != colors || selectLabel != selectText || videoLabel != fallbackName
        palette = colors
        selectLabel = selectText
        videoLabel = fallbackName
        if (videos !== items) {
            cancelPrefetch()
            videos = items
            selection = checked
            thumbnailsAdapter.notifyDataSetChanged()
        } else if (selection != checked || redraw) {
            val previous = selection
            selection = checked
            for (index in 0 until childCount) {
                val holder = getChildViewHolder(getChildAt(index)) as TileHolder
                if (redraw) holder.bindVisuals()
                else if (holder.video?.key?.let { previous[it] != checked[it] } == true) holder.bindSelection()
            }
        }
    }

    fun jump(index: Int, offset: Int = 0) {
        if (index !in videos.indices) return
        grid.scrollToPositionWithOffset(index, offset)
    }

    private fun scrubTo(index: Int) {
        if (pendingJump == NO_POSITION) {
            // The thumb and date follow every move. During full-screen jumps sample
            // the latest grid target, leaving time for its covers to actually appear.
            val distance = abs(index - grid.findFirstVisibleItemPosition())
            val wait = if (distance >= childCount) lastJumpAt + 64 - SystemClock.uptimeMillis() else 0L
            if (wait > 0) postOnAnimationDelayed(applyJump, wait) else postOnAnimation(applyJump)
        }
        pendingJump = index
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && videos.size > columns * 3) {
            val current = if (scrubbing) scrubFraction else thumbPosition()
            val top = trackTop + current * travel
            if (event.x >= touchLeft && event.y in top..(top + thumbHeight)) {
                activePointer = event.getPointerId(0)
                grabOffset = event.y - top
                parent?.requestDisallowInterceptTouchEvent(true)
                scrubbing = true
                stopScroll()
                cancelPrefetch()
                lastJumpAt = 0
                scrubFraction = current
                onScrub(current)
                return true
            }
        }
        if (activePointer == -1) return super.dispatchTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val pointer = event.findPointerIndex(activePointer)
                if (pointer >= 0) moveThumb(event.getY(pointer))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) moveThumb(event.y)
                finishScrub()
            }
            MotionEvent.ACTION_POINTER_UP -> if (event.getPointerId(event.actionIndex) == activePointer) finishScrub()
        }
        return true
    }

    private fun moveThumb(y: Float) {
        val fraction = ((y - grabOffset - trackTop) / travel).coerceIn(0f, 1f)
        if (fraction == scrubFraction) return
        scrubFraction = fraction
        onScrub(fraction)
        updateGestureExclusion(fraction)
        scrubTo((fraction * (videos.lastIndex / columns)).roundToInt() * columns)
    }

    private fun finishScrub() {
        activePointer = -1
        removeCallbacks(applyJump)
        applyJump.run()
        parent?.requestDisallowInterceptTouchEvent(false)
        // A scroll request takes effect in layout, after the next animation callback.
        // Until then the old row must not move the handle or its gesture exclusion back.
        if (isLayoutRequested) doOnNextLayout { settleScrub() } else settleScrub()
    }

    private fun settleScrub() {
        if (!scrubbing || activePointer != -1) return
        scrubbing = false
        updatePosition()
        onScrub(null)
    }

    private fun thumbPosition(): Float {
        if (!canScrollVertically(1) && canScrollVertically(-1)) return 1f
        val last = (videos.lastIndex / columns).coerceAtLeast(1)
        return ((grid.findFirstVisibleItemPosition() / columns).toFloat() / last).coerceIn(0f, 1f)
    }

    private fun updateGestureExclusion(fraction: Float) {
        if (Build.VERSION.SDK_INT >= 29) {
            val top = trackTop + (fraction * travel).roundToInt()
            systemGestureExclusionRects = if (videos.size > columns * 3)
                listOf(Rect(touchLeft, top, width, top + thumbHeight)) else emptyList()
        }
    }

    private fun updatePosition() {
        val first = grid.findFirstVisibleItemPosition()
        val last = grid.findLastVisibleItemPosition()
        if (first == NO_POSITION || last == NO_POSITION) return
        val offset = (grid.findViewByPosition(first)?.top ?: paddingTop) - paddingTop
        onPositionChanged(first, offset, !canScrollVertically(1) && canScrollVertically(-1))
        if (!scrubbing) updateGestureExclusion(thumbPosition())
        val window = first..last
        if (scrubbing || window == lastWindow) return
        lastWindow = window
        prefetch?.cancel()
        val nearby = if (direction < 0) first - 1 downTo maxOf(0, first - 2 * columns)
            else last + 1..minOf(videos.lastIndex, last + 2 * columns)
        prefetch = scope.launch {
            delay(65)
            for (index in nearby) thumbnails.load(videos[index], tilePixels, prefetch = true)
        }
    }

    private fun cancelPrefetch() {
        prefetch?.cancel()
        lastWindow = IntRange.EMPTY
    }

    fun release() {
        scrubbing = false
        activePointer = -1
        cancelPrefetch()
        removeCallbacks(applyJump)
        onPositionChanged = { _, _, _ -> }
        onScrub = {}
        adapter = null
    }

    private inner class VideoAdapter : Adapter<TileHolder>() {
        override fun getItemCount() = videos.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = TileHolder(FrameLayout(parent.context))

        override fun onBindViewHolder(holder: TileHolder, position: Int) = holder.bind(videos[position])

        override fun onViewAttachedToWindow(holder: TileHolder) {
            holder.bindSelection()
            holder.load()
        }

        override fun onViewDetachedFromWindow(holder: TileHolder) = holder.stop()

        override fun onViewRecycled(holder: TileHolder) = holder.recycle()
    }

    private inner class TileHolder(private val tile: FrameLayout) : ViewHolder(tile) {
        var video: GalleryVideo? = null
            private set
        private var request: Job? = null
        private val cover = object : ImageView(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val triangle = Path()

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                if (drawable != null) return
                val center = width / 2f
                val middle = height / 2f
                triangle.rewind()
                triangle.moveTo(center - dp(4), middle - dp(7))
                triangle.lineTo(center + dp(8), middle)
                triangle.lineTo(center - dp(4), middle + dp(7))
                triangle.close()
                paint.color = palette.foreground
                canvas.drawPath(triangle, paint)
            }
        }
        private val duration = TextView(context)
        private val durationBackground = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(5).toFloat()
        }
        private var appliedPalette: GalleryPalette? = null
        private var hasCover = false
        private val checkbox = object : CheckBox(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            var number: Int? = null
                set(value) {
                    field = value
                    isChecked = value != null
                    invalidate()
                }

            override fun onDraw(canvas: Canvas) {
                val radius = dp(13).toFloat()
                val center = width / 2f
                val middle = height / 2f
                paint.style = Paint.Style.FILL
                paint.color = if (number == null) (palette.placeholder and 0x00ffffff) or 0xc7000000.toInt() else palette.selected
                canvas.drawCircle(center, middle, radius, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1).toFloat()
                paint.color = if (number == null) palette.foreground else palette.selected
                canvas.drawCircle(center, middle, radius, paint)
                number?.let {
                    paint.style = Paint.Style.FILL
                    paint.color = palette.selectedInk
                    paint.textSize = dp(11).toFloat()
                    paint.textAlign = Paint.Align.CENTER
                    paint.typeface = Typeface.DEFAULT_BOLD
                    canvas.drawText(it.toString(), center, middle - (paint.ascent() + paint.descent()) / 2, paint)
                }
            }
        }

        init {
            tile.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, tilePixels)
            tile.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
                }
            }
            tile.clipToOutline = true
            cover.scaleType = ImageView.ScaleType.CENTER_CROP
            cover.isClickable = true
            cover.isFocusable = true
            cover.setOnClickListener { video?.let(openVideo) }
            tile.addView(cover, FrameLayout.LayoutParams(-1, -1))
            duration.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            duration.textSize = 11f
            duration.includeFontPadding = false
            duration.background = durationBackground
            duration.setPadding(dp(4), dp(1), dp(4), dp(1))
            val durationParams = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.LEFT)
            durationParams.setMargins(dp(4), 0, 0, dp(4))
            tile.addView(duration, durationParams)
            checkbox.buttonDrawable = null
            checkbox.background = null
            checkbox.isFocusable = true
            checkbox.setOnClickListener {
                val entry = video ?: return@setOnClickListener
                if (haptics) Haptics.click(checkbox)
                pickVideo(entry, selection[entry.key] == null)
            }
            tile.addView(checkbox, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.RIGHT))
        }

        fun bind(entry: GalleryVideo) {
            if (video != entry) {
                stop()
                video = entry
                showCover(thumbnails.cached(entry, tilePixels))
            }
            bindVisuals()
        }

        fun bindVisuals() {
            val entry = video ?: return
            val name = entry.name.ifBlank { videoLabel }
            cover.contentDescription = name
            checkbox.contentDescription = "$selectLabel $name"
            duration.text = if (entry.duration > 0) clock(entry.duration) else "—"
            if (appliedPalette != palette) {
                appliedPalette = palette
                cover.setBackgroundColor(palette.placeholder)
                duration.setTextColor(palette.foreground)
                durationBackground.setColor((palette.placeholder and 0x00ffffff) or 0xd9000000.toInt())
            }
            bindSelection()
            if (itemView.isAttachedToWindow) load()
        }

        fun bindSelection() {
            checkbox.number = video?.key?.let(selection::get)
        }

        fun load() {
            val entry = video ?: return
            if (hasCover || request?.isActive == true) return
            request = scope.launch {
                val bitmap = thumbnails.load(entry, tilePixels)
                if (video == entry && bitmap != null) showCover(bitmap)
            }
        }

        private fun showCover(bitmap: android.graphics.Bitmap?) {
            hasCover = bitmap != null
            if (bitmap == null) cover.setImageDrawable(null) else cover.setImageBitmap(bitmap)
        }

        fun stop() {
            request?.cancel()
            request = null
        }

        fun recycle() {
            stop()
            video = null
            showCover(null)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
