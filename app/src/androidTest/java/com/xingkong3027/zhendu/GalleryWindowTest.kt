package com.xingkong3027.zhendu

import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.ImageView
import androidx.core.view.children
import androidx.recyclerview.widget.GridLayoutManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.FutureTask
import kotlin.math.abs

class GalleryWindowTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private fun <T> main(block: () -> T): T = FutureTask(block).also(instrument::runOnMainSync).get()

    private fun findGrid(view: View): GalleryGridView? {
        if (view is GalleryGridView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            findGrid(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun report(msg: String) = instrument.sendStatus(2, Bundle().apply { putString("trace", msg) })

    private fun findNode(vararg labels: String): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.contentDescription?.toString() in labels || node.text?.toString() in labels) return node
            if (node.className == "android.widget.ImageView" || node.className == "android.widget.CheckBox") return null
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let { child -> visit(child)?.let { return it } }
            return null
        }
        val root = instrument.uiAutomation.rootInActiveWindow ?: return null
        if (root.packageName != instrument.targetContext.packageName) return null
        return visit(root)
    }

    private fun node(vararg labels: String) = checkNotNull((1..30).firstNotNullOfOrNull {
        findNode(*labels) ?: run { SystemClock.sleep(50); null }
    }) { "Missing ${labels.first()}" }

    private fun click(item: AccessibilityNodeInfo) {
        var button = item
        while (!button.isClickable) button = checkNotNull(button.parent)
        check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        SystemClock.sleep(250)
    }

    private fun handle() = Rect().also(node("按日期快速滚动", "Scroll quickly by date")::getBoundsInScreen)

    @Test fun dragVisibleHandle() {
        assumeTrue(EditorSettings(instrument.targetContext).galleryPicker == GalleryPicker.BuiltIn)
        assumeTrue(galleryAccess(instrument.targetContext) != GalleryAccess.None)
        val monitor = instrument.addMonitor(MainActivity::class.java.name, null, false)
        val pkg = instrument.targetContext.packageName
        val launched = instrument.uiAutomation.executeShellCommand("am start -W -n $pkg/.MainActivity")
        ParcelFileDescriptor.AutoCloseInputStream(launched).use { it.readBytes() }
        val activity = instrument.waitForMonitorWithTimeout(monitor, 5000) as MainActivity
        try {
            val open = node("从相册选", "Gallery", "添加视频", "Add videos")
            val menu = open.contentDescription != null
            click(open)
            if (menu) click(node("从相册导入", "Import from gallery"))
            val grid = checkNotNull((1..100).firstNotNullOfOrNull {
                SystemClock.sleep(50)
                main { findGrid(activity.window.decorView)?.takeIf { it.childCount > 0 && it.hasWindowFocus() } }
            })
            val density = grid.resources.displayMetrics.density
            val manager = grid.layoutManager as GridLayoutManager
            val rect = main { Rect().also { grid.getGlobalVisibleRect(it) } }
            val lastRow = main { (manager.itemCount - 1) / manager.spanCount }
            val visibleRows = main { grid.childCount / manager.spanCount }
            assumeTrue(lastRow * .03f > visibleRows)
            val travel = rect.height() - 64 * density
            fun row() = main { manager.findFirstVisibleItemPosition() / manager.spanCount }
            fun covers() = main {
                grid.children.count { tile -> ((tile as ViewGroup).getChildAt(0) as ImageView).drawable != null }
            }
            SystemClock.sleep(350)
            val failures = mutableListOf<String>()
            var expected = 0f
            val screen = checkNotNull(instrument.uiAutomation.takeScreenshot())
            val background = screen.getPixel(rect.left + (3 * density).toInt(), rect.centerY())
            screen.recycle()
            report("grid=$rect density=$density lastRow=$lastRow bg=${Integer.toHexString(background)}")
            check(Color.luminance(background) < 0.1f)
            val targets = listOf(.23f, .59f, .82f, .97f, 1f, .36f, 0f, .5f, .67f, 1f, 0f)
            for ((index, target) in targets.withIndex()) {
                val thumb = handle()
                check(abs(rect.right - thumb.right - 3 * density) < 2) { "Handle inset: $thumb in $rect" }
                val x = if (index % 2 == 0) thumb.right - 3 * density else thumb.exactCenterX()
                val startY = thumb.exactCenterY()
                val endY = rect.top + 32 * density + target * travel
                val initial = row()
                check(main { grid.hasWindowFocus() })
                val start = SystemClock.uptimeMillis()
                fun send(action: Int, y: Float) {
                    val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    // Some devices route the outermost strip through a system gesture window.
                    try { check(instrument.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, startY)
                val steps = listOf(16, 5, 24)[index % 3]
                repeat(steps) {
                    SystemClock.sleep(14)
                    send(MotionEvent.ACTION_MOVE, startY + (endY - startY) * (it + 1) / steps)
                    if (index == 0 && it == 7) {
                        SystemClock.sleep(420)
                        check(row() in 1 until (target * lastRow).toInt())
                        val loaded = covers()
                        report("paused mid-drag covers=$loaded/${main { grid.childCount }}")
                        check(loaded > 0)
                    }
                }
                send(MotionEvent.ACTION_UP, endY)
                SystemClock.sleep(120)
                val settled = row()
                SystemClock.sleep(if (target == .5f) 1800 else 320)
                val actual = row()
                val info = "from=$expected row=$initial to=$target settled=$settled end=$actual " +
                    "covers=${covers()}/${main { grid.childCount }}"
                report(info)
                val onTarget = when (target) {
                    0f -> main { !grid.canScrollVertically(-1) }
                    1f -> main { !grid.canScrollVertically(1) }
                    else -> abs(actual - target * lastRow) <= 1 + lastRow / travel
                }
                if (!onTarget || settled != actual) failures.add(info)
                if (target == .5f) {
                    val checkBox = main {
                        val tile = manager.findViewByPosition(actual * manager.spanCount) as ViewGroup
                        tile.children.filterIsInstance<CheckBox>().first().also { it.performClick() }
                    }
                    SystemClock.sleep(150)
                    check(main { checkBox.isChecked } && row() == actual)
                    main { checkBox.performClick() }
                    SystemClock.sleep(150)
                    check(main { !checkBox.isChecked } && row() == actual)
                }
                expected = target
            }
            check(failures.isEmpty()) { failures.joinToString("\n") }
            click(node("返回", "Back"))
            node("从相册选", "Gallery", "添加视频", "Add videos")
        } finally { main { activity.finish() } }
    }
}
