package com.flipafk.hub.dex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test kiểm chứng toàn bộ động cơ Open Android DeX tích hợp vào Pixdesk V1.2.0:
 * - [DexWindowMemory]: quy đổi tỉ lệ cửa sổ giữa 1080p <-> 4K, kẹp trên Taskbar, xếp tầng Cascade.
 * - [DexCaptionMath]: chuyển đổi cỡ Điện thoại (412×915 dp) / Máy tính bảng (1280×800 dp), vị trí menu, ẩn nút co giãn.
 * - [DexResizeGeometry]: vùng kéo 8dp ngoài / 3dp trong / 22dp góc, hình dạng con trỏ, trừ che khuất, kẹp kéo.
 * - [DexFreeformWindowManager.parseTasksOnDisplay]: trích xuất danh sách task & bounds chuẩn trên đúng Display ID.
 */
class OpenAndroidDexEngineTest {

    @Test
    fun windowMemory_scalesAcrossMonitorsAndClampsAboveTaskbar() {
        val savedOn1080p = WindowBoundsPx(100, 60, 1060, 900)
        val scaledTo4k = DexWindowMemory.fitBoundsToDisplay(
            stored = savedOn1080p,
            storedDisplayW = 1920,
            storedDisplayH = 1080,
            targetDisplayW = 3840,
            targetDisplayH = 2160,
            bottomInsetPx = 96
        )
        assertNotNull(scaledTo4k)
        assertEquals(WindowBoundsPx(200, 120, 2120, 1800), scaledTo4k)

        // Kẹp không tràn xuống thanh Taskbar
        val tall = WindowBoundsPx(0, 0, 1920, 1080)
        val clamped = DexWindowMemory.fitBoundsToDisplay(tall, 1920, 1080, 1920, 1080, bottomInsetPx = 48)
        assertNotNull(clamped)
        assertTrue(clamped!!.bottom <= 1080 - 48)
        assertTrue(clamped.width <= 1920 - 4)

        // Xếp tầng Cascade không chồng khít nhau
        val c0 = DexWindowMemory.computeCascadeBounds(1920, 1080, 48, 1f, 0)
        val c1 = DexWindowMemory.computeCascadeBounds(1920, 1080, 48, 1f, 1)
        assertTrue(c1.left > c0.left && c1.top > c0.top)
    }

    @Test
    fun captionMath_phoneAndTabletPresets() {
        val maxArea = WindowBoundsPx(0, 0, 1920, 1032)
        val cur = WindowBoundsPx(200, 100, 1100, 800)

        val phoneRes = DexCaptionMath.sizeFor(
            tablet = false,
            window = cur,
            maxArea = maxArea,
            barHeightPx = 36,
            density = 1f,
            maximised = false
        )
        assertTrue(phoneRes is DexCaptionMath.FormFactorResult.Bounds)
        val phoneRect = (phoneRes as DexCaptionMath.FormFactorResult.Bounds).rect
        assertEquals(402, phoneRect.width)
        assertTrue(phoneRect.bottom <= 1032)
        assertFalse(DexCaptionMath.isTabletSized(phoneRect, 36, 1f))

        val tabletRes = DexCaptionMath.sizeFor(
            tablet = true,
            window = cur,
            maxArea = maxArea,
            barHeightPx = 36,
            density = 1f,
            maximised = true
        )
        assertTrue(tabletRes is DexCaptionMath.FormFactorResult.Bounds)
        val tabletRect = (tabletRes as DexCaptionMath.FormFactorResult.Bounds).rect
        assertTrue(DexCaptionMath.isTabletSized(tabletRect, 36, 1f))
        // Khi đang maximise chuyển về tablet thì căn giữa màn hình
        assertEquals((1920 - tabletRect.width) / 2, tabletRect.left)

        // Nút co giãn khi cửa sổ hẹp (fixedPx gồm tổng chiều rộng mọi nút = 220, titleRoom = 80 -> cần 300)
        val shownNarrow = DexCaptionMath.shownButtons(220, intArrayOf(40, 40, 40), 80, 220)
        assertFalse(shownNarrow[0])
        assertFalse(shownNarrow[1])
        assertTrue(shownNarrow[2])
    }

    @Test
    fun resizeGeometry_hitZonesShapesAndOcclusion() {
        val s = DexResizeGeometry.sizes(1f)
        val win = WindowBoundsPx(200, 100, 1000, 700)

        // Cạnh trái & góc trên trái
        val leftEdge = DexResizeGeometry.edgesAt(win, s, 196, 400)
        assertEquals(DexResizeGeometry.LEFT, leftEdge)
        assertEquals(DexResizeGeometry.CursorShape.EW_RESIZE, DexResizeGeometry.shapeFor(leftEdge))

        val topLeftCorner = DexResizeGeometry.edgesAt(win, s, 196, 102)
        assertEquals(DexResizeGeometry.LEFT or DexResizeGeometry.TOP, topLeftCorner)
        assertEquals(DexResizeGeometry.CursorShape.NWSE_RESIZE, DexResizeGeometry.shapeFor(topLeftCorner))

        // Bên trong cửa sổ -> không kích hoạt resize
        assertEquals(0, DexResizeGeometry.edgesAt(win, s, 500, 400))

        // Kéo cạnh phải không vượt quá giới hạn & giữ minWidth
        val limits = WindowBoundsPx(0, 0, 1920, 1032)
        val shrunk = DexResizeGeometry.resized(win, DexResizeGeometry.RIGHT, -900, 0, 220, 220, limits)
        assertEquals(220, shrunk.width)

        // Trừ vùng che khuất của cửa sổ phía trên
        val front = WindowBoundsPx(150, 80, 600, 750)
        val reach = DexResizeGeometry.reachable(
            windowsTopFirst = listOf(front, win),
            resizable = booleanArrayOf(true, true),
            display = limits,
            covers = emptyList(),
            s = s
        )
        // Dải trái của `win` nằm hoàn toàn trong `front` -> phải bị cắt sạch
        assertTrue(reach[1][2].isEmpty())
    }

    @Test
    fun parseTasksOnDisplay_extractsTargetDisplayTasksOnly() {
        val sampleDump = """
            Display #0 (activities from top to bottom):
              Task{abc123 #10 type=standard A=10100:com.android.settings bounds=Rect(0, 0 - 1080, 2640) mode=fullscreen}
            Display #2 (activities from top to bottom):
              Task{def456 #42 type=standard A=10200:com.android.chrome bounds=Rect(120, 40 - 1120, 920) mode=freeform}
              Task{789abc #41 type=standard A=10201:com.flipafk.hub bounds=Rect(0, 0 - 1920, 1080) mode=fullscreen}
              Task{012fed #40 type=standard A=10202:com.google.android.youtube bounds=Rect(960, 0 - 1920, 1032) mode=freeform}
        """.trimIndent()

        val tasks = DexFreeformWindowManager.parseTasksOnDisplay(sampleDump, displayId = 2)
        assertEquals(2, tasks.size)
        assertEquals(42, tasks[0].taskId)
        assertEquals("com.android.chrome", tasks[0].packageName)
        assertEquals(WindowBoundsPx(120, 40, 1120, 920), tasks[0].bounds)
        assertEquals(40, tasks[1].taskId)
        assertEquals("com.google.android.youtube", tasks[1].packageName)

        // Cơ chế RECLAIM chuẩn Open Android DeX: phát hiện app nằm lạc ở Display #0 thay vì Display #2
        assertEquals(10, DexFreeformWindowManager.findStrayTaskIdOutsideDisplay(sampleDump, "com.android.settings", targetDisplayId = 2))
        assertEquals(null, DexFreeformWindowManager.findStrayTaskIdOutsideDisplay(sampleDump, "com.android.chrome", targetDisplayId = 2))
    }
}
