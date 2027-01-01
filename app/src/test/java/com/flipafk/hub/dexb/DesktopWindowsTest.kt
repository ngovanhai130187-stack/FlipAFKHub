package com.flipafk.hub.dexb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTask
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTiling
import vn.chrelay.dexbpersonal2.core.ipc.PixelBox

class DesktopWindowsTest {

    private fun task(id: Int, box: PixelBox, fullscreen: Boolean = false) = DesktopTask(id, "app.$id", true, id == 1, fullscreen, box)

    @Test
    fun cellsNeverOverlapAndLeaveRoomForTaskbar() {
        for ((w, h) in listOf(1920 to 1080, 1080 to 1920, 2560 to 1080)) for (count in 1..4) {
            val cells = DesktopTiling.cells(w, h, count, taskbar = 80, gap = 8)
            assertEquals(count, cells.size)
            cells.forEachIndexed { i, cell ->
                assertFalse(cell.isEmpty)
                assertTrue(cell.left >= 0 && cell.top >= 0 && cell.right <= w && cell.bottom <= h - 80)
                cells.drop(i + 1).forEach { other ->
                    assertFalse(cell.overlaps(other))
                }
            }
        }
    }

    @Test
    fun windowsKeepTheirPlace() {
        assertEquals(listOf(1, 2), DesktopTiling.assign(listOf(1, 2), listOf(2, 1), 2))
        assertEquals(listOf(1, 3), DesktopTiling.assign(listOf(1, 2), listOf(3, 1), 2))
        // Hết ô: cửa sổ mới thay cửa sổ nằm dưới cùng.
        assertEquals(listOf(3, 2), DesktopTiling.assign(listOf(1, 2), listOf(3, 2, 1), 2))
        assertEquals(listOf(5), DesktopTiling.assign(emptyList(), listOf(5), 4))
    }

    @Test
    fun taskListKeepsBoundsAndReadsOldForm() {
        val tasks = listOf(task(7, PixelBox(0, 50, 960, 1000)), task(8, PixelBox(0, 0, 0, 0), fullscreen = true))
        assertEquals(tasks, DesktopTask.decode(DesktopTask.encode(tasks)))
        assertEquals(listOf(DesktopTask(9, "a.b", true, false, true)), DesktopTask.decode("9 a.b 1 0 1"))
    }

    @Test
    fun dragBarRunsAlongTheWholeTopEdge() {
        val bars = DexWindowBarLayout.place(listOf(task(1, PixelBox(960, 100, 1900, 1000))), 1920, 1080, 200, 40, 80)
        assertEquals(PixelBox(960, 100, 1900, 140), bars.single().box)
        assertFalse(bars.single().compact)
    }

    @Test
    fun coveredWindowsHaveNoBar() {
        val top = task(1, PixelBox(0, 40, 1000, 900))
        val hidden = task(2, PixelBox(100, 200, 900, 800))
        val beside = task(3, PixelBox(1100, 40, 1900, 900))
        assertEquals(listOf(1, 3), DexWindowBarLayout.place(listOf(top, hidden, beside), 1920, 1080, 200, 40, 80).map { it.task.taskId })
        val full = task(4, PixelBox(0, 0, 1920, 1080), fullscreen = true)
        val bars = DexWindowBarLayout.place(listOf(full, top), 1920, 1080, 200, 40, 80)
        assertEquals(4, bars.single().task.taskId)
        assertTrue(bars.single().compact)
    }

    @Test
    fun partlyCoveredWindowKeepsBarOnTheVisiblePart() {
        val front = task(1, PixelBox(600, 50, 1100, 900))
        val back = task(2, PixelBox(0, 60, 1920, 1000))
        val bars = DexWindowBarLayout.place(listOf(front, back), 1920, 1080, 200, 40, 80)
        assertEquals(PixelBox(1100, 60, 1920, 100), bars.last().box)
        // Chỉ còn một mẩu hẹp hơn ba nút thì thôi.
        val sliver = task(3, PixelBox(500, 60, 1100, 900))
        assertEquals(1, DexWindowBarLayout.place(listOf(front, sliver), 1920, 1080, 200, 40, 80).size)
    }

    @Test
    fun draggedWindowStaysUnderThePointerAndOnScreen() {
        val window = PixelBox(100, 100, 700, 900)
        assertEquals(PixelBox(150, 130, 750, 930), DexWindowBarLayout.dragged(window, false, 300, 50, 30, 1920, 1080, 80))
        val whole = PixelBox(0, 0, 1920, 1080)
        for (grab in listOf(50, 960, 1850)) {
            val box = DexWindowBarLayout.dragged(whole, true, grab, 0, 40, 1920, 1080, 80)
            assertTrue(grab in box.left..box.right)
            assertEquals(1190, box.width)
        }
        val gone = DexWindowBarLayout.dragged(window, false, 300, 9000, 9000, 1920, 1080, 80)
        assertEquals(1840, gone.left)
        assertEquals(1000, gone.top)
    }

    @Test
    fun maximizedWindowFillsWorkAreaAndCanBeRestored() {
        val work = DesktopTiling.work(1920, 1080, taskbar = 87)
        assertTrue(DesktopTiling.isMaximized(work, 1920, 1080, 87))
        val bar = DexWindowBarLayout.place(listOf(task(1, work)), 1920, 1080, 310, 50, 87).single()
        assertTrue(bar.maximized)
        assertFalse(bar.compact)
        assertEquals(0, bar.box.top)
        val normal = DexWindowBarLayout.place(listOf(task(1, DesktopTiling.initial(work, 0))), 1920, 1080, 310, 50, 87).single()
        assertFalse(normal.maximized)
        // Thanh tác vụ tự ẩn: cửa sổ phóng to phủ cả màn nhưng vẫn là cửa sổ.
        val whole = DexWindowBarLayout.place(listOf(task(1, PixelBox(0, 0, 1920, 1080))), 1920, 1080, 310, 50, 0).single()
        assertTrue(whole.maximized)
        assertFalse(whole.compact)
    }

    @Test
    fun newWindowsStayInsideWorkArea() {
        val work = DesktopTiling.work(1920, 1080, taskbar = 87)
        assertEquals(PixelBox(0, 0, 900, 800), DesktopTiling.fit(PixelBox(-200, 0, 700, 800), work))
        assertEquals(work, DesktopTiling.fit(PixelBox(-50, -50, 3000, 3000), work))
        val boxes = (0..3).map { DesktopTiling.initial(work, it) } + DesktopTiling.side(work, 680)
        boxes.forEach { assertEquals(it, DesktopTiling.fit(it, work)) }
        assertEquals(4, boxes.take(4).toSet().size)
    }

    @Test
    fun windowButtonsStayLeftOfTheCornerButtons() {
        val corner = PixelBox(1876, 0, 1920, 44)
        val maximized = task(1, PixelBox(0, 0, 1920, 1000))
        assertEquals(PixelBox(0, 0, 1876, 40), DexWindowBarLayout.place(listOf(maximized), 1920, 1080, 200, 40, 80, corner).single().box)
        // Cửa sổ nằm thấp hơn nút thì thanh vẫn dài hết mép trên; ứng dụng phủ kín thì nút góc đã ẩn.
        val low = task(2, PixelBox(1000, 56, 1920, 900))
        assertEquals(1920, DexWindowBarLayout.place(listOf(low), 1920, 1080, 200, 40, 80, corner).single().box.right)
        val full = task(3, PixelBox(0, 0, 1920, 1080), fullscreen = true)
        assertEquals(1920, DexWindowBarLayout.place(listOf(full), 1920, 1080, 200, 40, 80, corner).single().box.right)
    }

    @Test
    fun taskListCarriesActivity() {
        val tasks = listOf(task(7, PixelBox(0, 50, 960, 1000)).copy(activity = "com.a.Main"))
        assertEquals(tasks, DesktopTask.decode(DesktopTask.encode(tasks)))
    }

    @Test
    fun navButtonsAreRecognisedOnlyAsOneGroup() {
        assertEquals(NavButton.HOME, NavButton.of("com.sec.android.app.launcher:id/home", null))
        assertEquals(NavButton.BACK, NavButton.of(null, "Quay lại"))
        assertEquals(NavButton.RECENTS, NavButton.of("x:id/recent_apps", "Ứng dụng gần đây"))
        assertEquals(null, NavButton.of("com.sec.android.app.launcher:id/icon", "YouTube"))
        val back = PixelBox(120, 1000, 170, 1070)
        val home = PixelBox(60, 1000, 110, 1070)
        assertTrue(NavButton.isGroup(listOf(back, home), 1920))
        assertFalse(NavButton.isGroup(listOf(home), 1920))
        assertFalse(NavButton.isGroup(listOf(home, PixelBox(1800, 1000, 1850, 1070)), 1920))
    }

    @Test
    fun phoneOnlyStepsAsideWhileDesktopRuns() {
        assertTrue(DexOnly.applies(enabled = true, desktopDisplayId = 5, hostDisplayId = 0))
        assertTrue(DexOnly.applies(enabled = true, desktopDisplayId = 5, hostDisplayId = 1))
        assertFalse(DexOnly.applies(enabled = true, desktopDisplayId = 0, hostDisplayId = 0))
        assertFalse(DexOnly.applies(enabled = true, desktopDisplayId = 5, hostDisplayId = 5))
        assertFalse(DexOnly.applies(enabled = false, desktopDisplayId = 5, hostDisplayId = 0))
    }

    /** Thanh tác vụ tự ẩn thì nút của Pixdesk vẫn ở đáy, nên cửa sổ mới và các ô chia màn phải nằm trên dải đó. */
    @Test
    fun newWindowsNeverCoverTheCornerButtonsOrTaskbar() {
        val strip = DesktopTiling.TASKBAR_DP
        val work = DesktopTiling.work(1280, 720, strip).copy(top = DesktopTiling.DOCK_DP)
        val boxes = (0..3).map { DesktopTiling.initial(work, it) } + DesktopTiling.side(work, 440)
        boxes.forEach { assertTrue("$it", it.top >= DesktopTiling.DOCK_DP) }
        boxes.forEach { assertTrue("$it", it.bottom <= 720 - strip) }
    }
}
