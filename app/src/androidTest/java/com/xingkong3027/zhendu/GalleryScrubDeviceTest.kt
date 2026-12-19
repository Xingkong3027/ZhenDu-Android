package com.xingkong3027.zhendu

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryScrubDeviceTest {
    @Test fun successiveDragsFollowFingerAndReachBothEnds() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val sample = runBlocking { queryGallery(context.contentResolver).videos.take(1) }
        assertEquals(1, sample.size)
        val videos = List(90 * 3) { sample.single() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            instrument.runOnMainSync {
                val grid = GalleryGridView(context, 3, 180, GalleryThumbnails(context, scope), scope)
                var thumb: Float? = null
                grid.onScrub = { thumb = it }
                grid.show(videos, emptyMap(), GalleryPalette(0, -1, -1, 0), "Select", "Video", false, { _, _ -> }, {})
                val width = 1000
                val height = 1200
                fun layout() {
                    grid.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    grid.layout(0, 0, width, height)
                }
                layout()
                val density = context.resources.displayMetrics.density
                val top = (8 * density).toInt()
                val thumbHalf = (24 * density).toInt()
                val travel = height - 2 * top - 2 * thumbHalf
                val x = width - 6 * density
                fun drag(from: Float, to: Float): Int {
                    val started = SystemClock.uptimeMillis()
                    fun send(action: Int, fraction: Float) {
                        val y = top + thumbHalf + fraction * travel
                        val event = MotionEvent.obtain(started, SystemClock.uptimeMillis(), action, x, y, 0)
                        try { assertTrue(grid.dispatchTouchEvent(event)) } finally { event.recycle() }
                    }
                    send(MotionEvent.ACTION_DOWN, from)
                    send(MotionEvent.ACTION_MOVE, (from + to) / 2)
                    send(MotionEvent.ACTION_MOVE, to)
                    send(MotionEvent.ACTION_UP, to)
                    assertEquals(to, checkNotNull(thumb), .025f)
                    layout()
                    assertTrue("Handle must settle with the grid", thumb == null)
                    return (grid.layoutManager as GridLayoutManager).findFirstVisibleItemPosition()
                }
                val first = drag(0f, .25f)
                repeat(12) {
                    grid.requestLayout()
                    layout()
                    val manager = grid.layoutManager as GridLayoutManager
                    assertEquals("Relayout #$it moved a stationary grid", first, manager.findFirstVisibleItemPosition())
                }
                val second = drag(.25f, .6f)
                val third = drag(.6f, 1f)
                assertTrue(first > 0 && first < second && second < third)
                assertTrue(!grid.canScrollVertically(1))
                assertEquals(0, drag(1f, 0f))
                grid.release()
            }
        } finally {
            scope.cancel()
        }
    }
}
