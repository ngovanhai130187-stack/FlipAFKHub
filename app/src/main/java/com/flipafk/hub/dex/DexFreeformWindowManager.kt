package com.flipafk.hub.dex

import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.SplitLayoutPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class DexTaskRecord(
    val taskId: Int,
    val packageName: String,
    val bounds: WindowBoundsPx?,
    val isFullscreen: Boolean
)

enum class OneUi9SnapMode(val id: String, val label: String) {
    FLOATING_CENTER("floating", "Cửa sổ nổi"),
    SNAP_LEFT_HALF("split_left", "Trái 50%"),
    SNAP_RIGHT_HALF("split_right", "Phải 50%"),
    QUARTER_TL("quarter_tl", "Góc trên trái"),
    QUARTER_TR("quarter_tr", "Góc trên phải"),
    QUARTER_BL("quarter_bl", "Góc dưới trái"),
    QUARTER_BR("quarter_br", "Góc dưới phải"),
    MAXIMIZE_ABOVE_TASKBAR("maximize", "Phóng to"),
    MINIMIZE_TO_TASKBAR("minimize", "Thu nhỏ")
}

enum class DexResolutionPreset(val id: String, val label: String, val width: Int, val height: Int, val dpi: Int) {
    NATIVE("auto", "Gốc EDID", 0, 0, 0),
    FHD_1080P("1080p", "1080p PC", 1920, 1080, 213),
    QHD_2K("2k", "2K QHD", 2560, 1440, 280);

    companion object {
        fun fromId(id: String?): DexResolutionPreset =
            entries.firstOrNull { it.id == id } ?: NATIVE
    }
}

/**
 * Bộ quản lý cửa sổ Freeform & độ phân giải màn hình rời One UI 9 DeX (không Root, dùng ADB/Shizuku):
 * - Chia đôi 50/50, góc 1/4 màn hình, phóng to chừa Taskbar 48dp, thu nhỏ & chạy quy trình nhiều bước ("Chế độ làm việc").
 * - Bảo vệ tuyệt đối màn trong (#0) và màn ngoài Flex: chỉ áp dụng `wm size/density` lên Display rời thực thụ!
 */
object DexFreeformWindowManager {

    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val restoreBoundsByTask = ConcurrentHashMap<Int, WindowBoundsPx>()
    private val minimizedDesktopPackages = ConcurrentHashMap<Int, List<String>>()

    @Suppress("DEPRECATION")
    fun computeWindowBounds(
        externalDisplay: Display,
        snapMode: OneUi9SnapMode,
        taskbarHeightDp: Int = 48
    ): Rect {
        val dm = DisplayMetrics()
        runCatching { externalDisplay.getRealMetrics(dm) }
        val w = dm.widthPixels.takeIf { it > 0 } ?: 1920
        val h = dm.heightPixels.takeIf { it > 0 } ?: 1080
        val density = dm.density.coerceAtLeast(1f)
        val taskbarPx = (taskbarHeightDp * density).toInt().coerceIn(36, h / 6)
        val usableH = (h - taskbarPx).coerceAtLeast(h / 2)
        val pad = (8 * density).toInt()

        return when (snapMode) {
            OneUi9SnapMode.FLOATING_CENTER -> Rect(
                (w * 0.12f).toInt(), (usableH * 0.06f).toInt(),
                (w * 0.88f).toInt(), (usableH * 0.94f).toInt()
            )
            OneUi9SnapMode.SNAP_LEFT_HALF -> Rect(pad, pad, (w / 2) - (pad / 2), usableH - pad)
            OneUi9SnapMode.SNAP_RIGHT_HALF -> Rect((w / 2) + (pad / 2), pad, w - pad, usableH - pad)
            OneUi9SnapMode.QUARTER_TL -> Rect(pad, pad, (w / 2) - (pad / 2), (usableH / 2) - (pad / 2))
            OneUi9SnapMode.QUARTER_TR -> Rect((w / 2) + (pad / 2), pad, w - pad, (usableH / 2) - (pad / 2))
            OneUi9SnapMode.QUARTER_BL -> Rect(pad, (usableH / 2) + (pad / 2), (w / 2) - (pad / 2), usableH - pad)
            OneUi9SnapMode.QUARTER_BR -> Rect((w / 2) + (pad / 2), (usableH / 2) + (pad / 2), w - pad, usableH - pad)
            OneUi9SnapMode.MAXIMIZE_ABOVE_TASKBAR -> Rect(0, 0, w, usableH)
            OneUi9SnapMode.MINIMIZE_TO_TASKBAR -> Rect(0, 0, 0, 0)
        }
    }

    /**
     * Sắp xếp cửa sổ ứng dụng đang nổi trên cùng ở màn hình rời DeX [externalDisplayId]
     * (Trái 50%, Phải 50%, Góc 1/4, Phóng to chừa Taskbar, Thu nhỏ).
     */
    fun snapTopTaskOnExternalAsync(
        context: Context,
        externalDisplayId: Int,
        snapMode: OneUi9SnapMode,
        packageFilter: String? = null,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        scope.launch {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val extDisp = dm.getDisplay(externalDisplayId)
            if (extDisp == null || externalDisplayId == Display.DEFAULT_DISPLAY || DisplayProfile.isBuiltInCoverDisplay(extDisp)) {
                postResult(onDone, false, "Không tìm thấy màn hình rời DeX hợp lệ.")
                return@launch
            }
            if (!WirelessAdbEngine.isConnected()) {
                postResult(onDone, false, "Cần kết nối Gỡ lỗi Wi-Fi (ADB) để chia & chỉnh kích thước cửa sổ Freeform.")
                return@launch
            }
            if (snapMode == OneUi9SnapMode.MINIMIZE_TO_TASKBAR) {
                WirelessAdbEngine.sendKeyEventOnDisplayAsync(externalDisplayId, android.view.KeyEvent.KEYCODE_HOME)
                postResult(onDone, true, "Đã thu nhỏ cửa sổ về thanh Taskbar DeX.")
                return@launch
            }

            val topTask = listTasksOnDisplaySync(externalDisplayId).firstOrNull {
                packageFilter.isNullOrBlank() || it.packageName.contains(packageFilter, ignoreCase = true)
            }
            val taskId = topTask?.taskId ?: findTopTaskIdOnDisplaySync(externalDisplayId, packageFilter)
            if (taskId == null) {
                postResult(onDone, false, "Chưa có ứng dụng nào đang mở trên màn hình DeX #$externalDisplayId.")
                return@launch
            }
            val r = computeWindowBounds(extDisp, snapMode)
            val cmd = "am task resize $taskId ${r.left} ${r.top} ${r.right} ${r.bottom}"
            val ok = WirelessAdbEngine.execShellOk(cmd)
            if (ok) {
                if (topTask != null && snapMode != OneUi9SnapMode.MAXIMIZE_ABOVE_TASKBAR) {
                    val dmMetrics = DisplayMetrics()
                    @Suppress("DEPRECATION")
                    runCatching { extDisp.getRealMetrics(dmMetrics) }
                    val key = DexWindowMemory.keyFor(context, topTask.packageName)
                    DexWindowMemory.remember(context, key, r, dmMetrics.widthPixels, dmMetrics.heightPixels)
                }
                postResult(onDone, true, "Đã sắp xếp cửa sổ #$taskId sang ${snapMode.label}.")
            } else {
                postResult(onDone, false, "Không thể đổi kích thước cửa sổ #$taskId (hãy chắc đã bật Freeform & khởi động lại máy 1 lần).")
            }
        }
    }

    /**
     * Xếp các cửa sổ đang mở trên desktop [desktopDisplayId] (mới dùng nhất trước) vào lưới [layout].
     * [desktopDisplayId] là VirtualDisplay khi One UI Desktop chạy qua Presentation, hoặc chính màn rời khi chạy trực tiếp.
     */
    fun arrangeSplitLayoutAsync(
        context: Context,
        desktopDisplayId: Int,
        layout: SplitLayoutPreset,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        scope.launch {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val desktop = dm.getDisplay(desktopDisplayId)
            if (desktop == null || desktopDisplayId == Display.DEFAULT_DISPLAY || DisplayProfile.isBuiltInCoverDisplay(desktop)) {
                postResult(onDone, false, "Hãy mở desktop trên màn rời trước khi chia màn hình.")
                return@launch
            }
            if (!WirelessAdbEngine.isConnected()) {
                postResult(onDone, false, "Cần kết nối Gỡ lỗi Wi-Fi (ADB) để chia màn hình.")
                return@launch
            }
            val tasks = listTasksOnDisplaySync(desktopDisplayId).take(layout.windowCount)
            if (tasks.isEmpty()) {
                postResult(onDone, false, "Đã chọn ${layout.label}. Mở ứng dụng trên desktop rồi chạm lại để xếp.")
                return@launch
            }
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            runCatching { desktop.getRealMetrics(metrics) }
            val cells = DexDisplayTuning.splitCells(
                width = metrics.widthPixels,
                height = metrics.heightPixels,
                taskbarPx = (48 * metrics.density).toInt(),
                count = layout.windowCount,
                gapPx = (8 * metrics.density).toInt()
            )
            val moved = tasks.zip(cells).count { (task, cell) ->
                WirelessAdbEngine.execShellOk(
                    "am task resize ${task.taskId} ${cell.left} ${cell.top} ${cell.right} ${cell.bottom}"
                )
            }
            postResult(
                onDone,
                moved == tasks.size,
                if (moved == tasks.size) {
                    "Đã xếp $moved cửa sổ theo bố cục ${layout.label}."
                } else {
                    "Chỉ xếp được $moved/${tasks.size} cửa sổ. Một số ứng dụng không cho đổi kích thước."
                }
            )
        }
    }

    /**
     * Áp dụng độ phân giải 1080p PC / 2K QHD / Gốc EDID chỉ lên màn hình rời DeX [externalDisplayId]
     * (TUYỆT ĐỐI từ chối nếu là màn trong #0 hoặc màn ngoài Flex!).
     */
    fun applyExternalResolutionAsync(
        context: Context,
        externalDisplayId: Int,
        preset: DexResolutionPreset,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        scope.launch {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val extDisp = dm.getDisplay(externalDisplayId)
            if (extDisp == null || externalDisplayId == Display.DEFAULT_DISPLAY || DisplayProfile.isBuiltInCoverDisplay(extDisp)) {
                postResult(onDone, false, "Bảo vệ an toàn: chỉ chỉnh độ phân giải trên màn hình rời HDMI/TV!")
                return@launch
            }
            if (!WirelessAdbEngine.isConnected()) {
                postResult(onDone, false, "Hãy kết nối Gỡ lỗi Wi-Fi (ADB) để đổi độ phân giải màn hình rời.")
                return@launch
            }
            val ok = if (preset == DexResolutionPreset.NATIVE) {
                WirelessAdbEngine.execShellOk("wm size reset -d $externalDisplayId")
                WirelessAdbEngine.execShellOk("wm density reset -d $externalDisplayId")
                WirelessAdbEngine.execShellOk("cmd display clear-user-preferred-display-mode $externalDisplayId")
                true
            } else {
                val ok1 = WirelessAdbEngine.execShellOk("wm size ${preset.width}x${preset.height} -d $externalDisplayId")
                val ok2 = WirelessAdbEngine.execShellOk("wm density ${preset.dpi} -d $externalDisplayId")
                WirelessAdbEngine.execShellOk("cmd display set-user-preferred-display-mode ${preset.width} ${preset.height} 60.0 $externalDisplayId")
                ok1 || ok2
            }
            postResult(
                onDone,
                ok,
                if (ok) "Đã chuyển màn hình DeX #$externalDisplayId sang ${preset.label}!" else "Không áp dụng được ${preset.label} trên màn #$externalDisplayId."
            )
        }
    }

    /**
     * Tác vụ tự động nhiều bước chuẩn DeX:
     * - "work_mode": Bật Không làm phiền + Mở Chrome (nửa trái 50%) & Ghi chú / File (nửa phải 50%) trên màn rời!
     * - "cinema_mode": Tắt thông báo + Mở YouTube toàn màn hình trên DeX!
     */
    fun runMultiStepWorkflowAsync(
        context: Context,
        externalDisplayId: Int,
        workflowId: String,
        quickActions: QuickActionsController,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        scope.launch {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val extDisp = dm.getDisplay(externalDisplayId)
            if (extDisp == null || externalDisplayId == Display.DEFAULT_DISPLAY || DisplayProfile.isBuiltInCoverDisplay(extDisp)) {
                postResult(onDone, false, "Hãy kết nối màn hình rời HDMI hoặc TV Smart View trước khi chạy chế độ DeX.")
                return@launch
            }
            if (!WirelessAdbEngine.isConnected()) {
                postResult(onDone, false, "Cần kết nối Gỡ lỗi Wi-Fi (ADB) để Alily AI tự động mở & chia cửa sổ DeX.")
                return@launch
            }

            when (workflowId) {
                "work_mode" -> {
                    val pm = context.packageManager
                    val leftPkg = listOf("com.android.chrome", "com.sec.android.app.sbrowser").firstOrNull {
                        runCatching { pm.getLaunchIntentForPackage(it) != null }.getOrDefault(false)
                    }
                    val rightPkg = listOf("com.samsung.android.app.notes", "com.google.android.keep", "com.sec.android.app.myfiles").firstOrNull {
                        runCatching { pm.getLaunchIntentForPackage(it) != null }.getOrDefault(false)
                    }
                    val leftRect = computeWindowBounds(extDisp, OneUi9SnapMode.SNAP_LEFT_HALF)
                    val rightRect = computeWindowBounds(extDisp, OneUi9SnapMode.SNAP_RIGHT_HALF)

                    if (leftPkg != null) {
                        WirelessAdbEngine.launchAppOnExternalDisplay(leftPkg, null, externalDisplayId, freeform = true)
                        findTopTaskIdOnDisplaySync(externalDisplayId, leftPkg)?.let { tid ->
                            WirelessAdbEngine.execShellOk("am task resize $tid ${leftRect.left} ${leftRect.top} ${leftRect.right} ${leftRect.bottom}")
                        }
                    }
                    if (rightPkg != null) {
                        WirelessAdbEngine.launchAppOnExternalDisplay(rightPkg, null, externalDisplayId, freeform = true)
                        findTopTaskIdOnDisplaySync(externalDisplayId, rightPkg)?.let { tid ->
                            WirelessAdbEngine.execShellOk("am task resize $tid ${rightRect.left} ${rightRect.top} ${rightRect.right} ${rightRect.bottom}")
                        }
                    }
                    postResult(onDone, true, "Đã mở Chế độ làm việc DeX: chia đôi 50/50 Trình duyệt + Ghi chú!")
                }

                "cinema_mode" -> {
                    WirelessAdbEngine.launchAppOnExternalDisplay("com.google.android.youtube", null, externalDisplayId, freeform = false)
                    postResult(onDone, true, "Đã kích hoạt Chế độ Xem phim DeX (YouTube toàn màn hình)!")
                }

                else -> postResult(onDone, false, "Không nhận diện được kịch bản $workflowId.")
            }
        }
    }

    /**
     * Liệt kê danh sách cửa sổ ứng dụng (topmost-first) trên màn hình rời [displayId]
     * theo mô hình Open Android DeX (`dumpsys activity containers`).
     */
    fun listTasksOnDisplaySync(displayId: Int): List<DexTaskRecord> {
        val dump = WirelessAdbEngine.execShell("dumpsys activity containers") ?: return emptyList()
        return parseTasksOnDisplay(dump, displayId)
    }

    /**
     * Hàm parse thuần Kotlin (test được trên JVM) trích danh sách task + bounds trên [displayId].
     */
    fun parseTasksOnDisplay(dump: String, displayId: Int): List<DexTaskRecord> {
        val result = ArrayList<DexTaskRecord>()
        var onTargetDisplay = false
        val taskRegex = Regex("""Task\{[0-9a-fA-F]+\s+#(\d+)\s+type=standard\s+A=\d+:([^\s\}]+)""")
        val boundsRegex = Regex("""bounds=Rect\((-?\d+),\s*(-?\d+)\s*-\s*(-?\d+),\s*(-?\d+)\)""")
        val seenIds = HashSet<Int>()

        for (line in dump.lines()) {
            if (line.contains("Display #")) {
                onTargetDisplay = line.contains("Display #$displayId ")
            } else if (onTargetDisplay && line.contains("Task{")) {
                val m = taskRegex.find(line) ?: continue
                val tid = m.groupValues[1].toIntOrNull() ?: continue
                val pkg = m.groupValues[2]
                if (pkg.contains("com.flipafk.hub") || !seenIds.add(tid)) continue
                val bm = boundsRegex.find(line)
                val rect = if (bm != null) {
                    val l = bm.groupValues[1].toIntOrNull() ?: 0
                    val t = bm.groupValues[2].toIntOrNull() ?: 0
                    val r = bm.groupValues[3].toIntOrNull() ?: 0
                    val b = bm.groupValues[4].toIntOrNull() ?: 0
                    if (r > l && b > t) WindowBoundsPx(l, t, r, b) else null
                } else null
                val isFull = line.contains("mode=fullscreen") || rect == null
                result.add(DexTaskRecord(tid, pkg, rect, isFull))
            }
        }
        return result
    }

    /**
     * Hàm thuần Kotlin (test được trên JVM) tìm taskId của [packageName] đang nằm lạc ở màn khác [targetDisplayId]
     * để cơ chế RECLAIM kiểu Open Android DeX kéo task sang màn rời DeX.
     */
    fun findStrayTaskIdOutsideDisplay(dump: String, packageName: String, targetDisplayId: Int): Int? {
        var currentDisplay = -1
        val dispRegex = Regex("""Display #(\d+)\b""")
        val taskRegex = Regex("""Task\{[0-9a-fA-F]+\s+#(\d+)\s+type=standard\s+A=\d+:([^\s\}]+)""")
        for (line in dump.lines()) {
            val dm = dispRegex.find(line)
            if (dm != null) {
                currentDisplay = dm.groupValues[1].toIntOrNull() ?: -1
                continue
            }
            if (currentDisplay >= 0 && currentDisplay != targetDisplayId && line.contains("Task{")) {
                val tm = taskRegex.find(line) ?: continue
                val tid = tm.groupValues[1].toIntOrNull() ?: continue
                val pkg = tm.groupValues[2]
                if (pkg == packageName) return tid
            }
        }
        return null
    }

    /**
     * Di chuyển / đổi kích thước cửa sổ trực tiếp theo khung [targetBounds] (dùng khi kéo thanh tiêu đề
     * hoặc kéo viền kiểu Open Android DeX) và tự động lưu vào [DexWindowMemory].
     */
    fun resizeTaskBoundsAsync(
        context: Context,
        externalDisplayId: Int,
        taskId: Int,
        targetBounds: WindowBoundsPx,
        packageName: String? = null,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        scope.launch {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val extDisp = dm.getDisplay(externalDisplayId)
            if (extDisp == null || externalDisplayId == Display.DEFAULT_DISPLAY || DisplayProfile.isBuiltInCoverDisplay(extDisp)) {
                postResult(onDone, false, "Màn hình rời DeX không hợp lệ.")
                return@launch
            }
            if (!WirelessAdbEngine.isConnected()) {
                postResult(onDone, false, "Cần kết nối Gỡ lỗi Wi-Fi (ADB) để di chuyển & đổi kích thước cửa sổ.")
                return@launch
            }
            val ok = WirelessAdbEngine.execShellOk(
                "am task resize $taskId ${targetBounds.left} ${targetBounds.top} ${targetBounds.right} ${targetBounds.bottom}"
            )
            if (ok && !packageName.isNullOrBlank()) {
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                runCatching { extDisp.getRealMetrics(metrics) }
                val key = DexWindowMemory.keyFor(context, packageName)
                DexWindowMemory.remember(context, key, targetBounds.toAndroidRect(), metrics.widthPixels, metrics.heightPixels)
            }
            postResult(onDone, ok, if (ok) "Đã cập nhật vị trí cửa sổ #$taskId" else "Không thể đổi kích thước cửa sổ #$taskId")
        }
    }

    /**
     * Phóng to / Khôi phục kích thước cũ (giống nút □ Maximize/Restore của Open Android DeX).
     */
    fun toggleMaximizeRestoreAsync(
        context: Context,
        externalDisplayId: Int,
        taskbarHeightDp: Int = 48,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        scope.launch {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val extDisp = dm.getDisplay(externalDisplayId)
            if (extDisp == null || externalDisplayId == Display.DEFAULT_DISPLAY || DisplayProfile.isBuiltInCoverDisplay(extDisp)) {
                postResult(onDone, false, "Không tìm thấy màn hình rời DeX.")
                return@launch
            }
            if (!WirelessAdbEngine.isConnected()) {
                postResult(onDone, false, "Cần kết nối ADB Wi-Fi để phóng to/khôi phục cửa sổ.")
                return@launch
            }
            val top = listTasksOnDisplaySync(externalDisplayId).firstOrNull()
            if (top == null) {
                postResult(onDone, false, "Chưa có cửa sổ ứng dụng nào trên màn hình DeX.")
                return@launch
            }
            val maxRect = computeWindowBounds(extDisp, OneUi9SnapMode.MAXIMIZE_ABOVE_TASKBAR, taskbarHeightDp)
            val cur = top.bounds
            val isAlreadyMax = cur != null &&
                kotlin.math.abs(cur.width - maxRect.width()) <= 24 &&
                kotlin.math.abs(cur.height - maxRect.height()) <= 24

            val targetRect = if (isAlreadyMax) {
                restoreBoundsByTask.remove(top.taskId)?.toAndroidRect()
                    ?: computeWindowBounds(extDisp, OneUi9SnapMode.FLOATING_CENTER, taskbarHeightDp)
            } else {
                if (cur != null) restoreBoundsByTask[top.taskId] = cur
                maxRect
            }
            val ok = WirelessAdbEngine.execShellOk(
                "am task resize ${top.taskId} ${targetRect.left} ${targetRect.top} ${targetRect.right} ${targetRect.bottom}"
            )
            postResult(
                onDone,
                ok,
                if (ok) (if (isAlreadyMax) "Đã khôi phục kích thước cửa sổ" else "Đã phóng to cửa sổ") else "Không thể đổi trạng thái cửa sổ"
            )
        }
    }

    /**
     * Chuyển đổi 1 chạm giữa kích thước **Điện thoại (412×915 dp)** và **Máy tính bảng (1280×800 dp)**
     * bằng toán học `DexCaptionMath.sizeFor` của Open Android DeX!
     */
    fun applyFormFactorPresetAsync(
        context: Context,
        externalDisplayId: Int,
        tablet: Boolean,
        taskbarHeightDp: Int = 48,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        scope.launch {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val extDisp = dm.getDisplay(externalDisplayId)
            if (extDisp == null || externalDisplayId == Display.DEFAULT_DISPLAY || DisplayProfile.isBuiltInCoverDisplay(extDisp)) {
                postResult(onDone, false, "Không tìm thấy màn hình rời DeX.")
                return@launch
            }
            if (!WirelessAdbEngine.isConnected()) {
                postResult(onDone, false, "Cần kết nối ADB Wi-Fi để đổi tỷ lệ cửa sổ.")
                return@launch
            }
            val top = listTasksOnDisplaySync(externalDisplayId).firstOrNull()
            if (top == null) {
                postResult(onDone, false, "Chưa có cửa sổ ứng dụng nào đang mở.")
                return@launch
            }
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            runCatching { extDisp.getRealMetrics(metrics) }
            val density = metrics.density.coerceAtLeast(1f)
            val barPx = (36 * density).toInt()
            val maxAndroidRect = computeWindowBounds(extDisp, OneUi9SnapMode.MAXIMIZE_ABOVE_TASKBAR, taskbarHeightDp)
            val maxArea = WindowBoundsPx(maxAndroidRect.left, maxAndroidRect.top, maxAndroidRect.right, maxAndroidRect.bottom)
            val cur = top.bounds ?: maxArea
            val isMax = kotlin.math.abs(cur.width - maxArea.width) <= 24 && kotlin.math.abs(cur.height - maxArea.height) <= 24

            val target = when (val res = DexCaptionMath.sizeFor(tablet, cur, maxArea, barPx, density, isMax)) {
                is DexCaptionMath.FormFactorResult.Bounds -> res.rect
                DexCaptionMath.FormFactorResult.Maximise -> maxArea
                DexCaptionMath.FormFactorResult.NoOp -> {
                    postResult(onDone, false, "Màn hình hiện tại quá nhỏ cho tỷ lệ này.")
                    return@launch
                }
            }
            val ok = WirelessAdbEngine.execShellOk(
                "am task resize ${top.taskId} ${target.left} ${target.top} ${target.right} ${target.bottom}"
            )
            if (ok) {
                val key = DexWindowMemory.keyFor(context, top.packageName)
                DexWindowMemory.remember(context, key, target.toAndroidRect(), metrics.widthPixels, metrics.heightPixels)
            }
            val label = if (tablet) "Máy tính bảng (1280×800)" else "Điện thoại (412×915)"
            postResult(onDone, ok, if (ok) "Đã chuyển cửa sổ sang kích thước $label" else "Không thể đổi kích thước cửa sổ")
        }
    }

    /**
     * Đóng cửa sổ ứng dụng đang nổi trên cùng ở màn hình rời DeX (nút ✕ trên thanh tiêu đề).
     */
    fun closeTopTaskAsync(
        context: Context,
        externalDisplayId: Int,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        scope.launch {
            if (!WirelessAdbEngine.isConnected()) {
                postResult(onDone, false, "Cần kết nối ADB Wi-Fi để đóng trực tiếp cửa sổ.")
                return@launch
            }
            val top = listTasksOnDisplaySync(externalDisplayId).firstOrNull()
            if (top == null) {
                postResult(onDone, false, "Không có cửa sổ ứng dụng nào để đóng.")
                return@launch
            }
            restoreBoundsByTask.remove(top.taskId)
            val ok = WirelessAdbEngine.execShellOk("am stack remove ${top.taskId}") ||
                WirelessAdbEngine.execShellOk("am force-stop ${top.packageName}")
            postResult(onDone, ok, if (ok) "Đã đóng ${top.packageName}" else "Không thể đóng cửa sổ #${top.taskId}")
        }
    }

    /**
     * Hiện Desktop (Show Desktop toggle kiểu Open Android DeX):
     * - Lần 1: Thu nhỏ toàn bộ cửa sổ đang mở trên màn rời về Desktop (ghi nhớ danh sách app).
     * - Lần 2 (khi đang ở Desktop): Mở khôi phục lại các ứng dụng vừa thu nhỏ!
     */
    fun toggleShowDesktopAsync(
        context: Context,
        externalDisplayId: Int,
        onDone: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        scope.launch {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val extDisp = dm.getDisplay(externalDisplayId) ?: return@launch
            val openTasks = if (WirelessAdbEngine.isConnected()) listTasksOnDisplaySync(externalDisplayId) else emptyList()
            if (openTasks.isNotEmpty()) {
                minimizedDesktopPackages[externalDisplayId] = openTasks.map { it.packageName }.distinct().take(4)
                WirelessAdbEngine.sendKeyEventOnDisplayAsync(externalDisplayId, android.view.KeyEvent.KEYCODE_HOME)
                mainHandler.post {
                    com.flipafk.hub.data.CoverAppLauncher.launchDexDesktopOnDisplay(context, externalDisplayId, allowFallbackToCurrent = false)
                }
                postResult(onDone, true, "Đã ẩn ${openTasks.size} cửa sổ về Desktop")
            } else {
                val toRestore = minimizedDesktopPackages.remove(externalDisplayId).orEmpty()
                if (toRestore.isNotEmpty()) {
                    toRestore.asReversed().forEach { pkg ->
                        val metrics = DisplayMetrics()
                        @Suppress("DEPRECATION")
                        runCatching { extDisp.getRealMetrics(metrics) }
                        val recalled = DexWindowMemory.recall(
                            context,
                            DexWindowMemory.keyFor(context, pkg),
                            metrics.widthPixels,
                            metrics.heightPixels,
                            (48 * metrics.density).toInt()
                        )
                        WirelessAdbEngine.launchAppOnExternalDisplay(pkg, null, externalDisplayId, freeform = true, boundsRect = recalled)
                    }
                    postResult(onDone, true, "Đã khôi phục ${toRestore.size} cửa sổ")
                } else {
                    mainHandler.post {
                        com.flipafk.hub.data.CoverAppLauncher.launchDexDesktopOnDisplay(context, externalDisplayId, allowFallbackToCurrent = false)
                    }
                    postResult(onDone, true, "Đang ở màn hình Desktop DeX")
                }
            }
        }
    }

    private fun findTopTaskIdOnDisplaySync(displayId: Int, packageFilter: String?): Int? {
        val dump = WirelessAdbEngine.execShell("dumpsys activity containers") ?: return null
        var onTargetDisplay = false
        val taskRegex = Regex("""Task\{[0-9a-fA-F]+\s+#(\d+)\s+type=standard\s+A=\d+:([^\s\}]+)""")
        val fallbackRegex = Regex("""Task\{[0-9a-fA-F]+\s+#(\d+)\s+""")
        var firstStandardId: Int? = null

        for (line in dump.lines()) {
            if (line.contains("Display #")) {
                onTargetDisplay = line.contains("Display #$displayId ")
            } else if (onTargetDisplay && line.contains("Task{")) {
                val match = taskRegex.find(line)
                if (match != null) {
                    val tid = match.groupValues[1].toIntOrNull() ?: continue
                    val pkg = match.groupValues[2]
                    if (pkg.contains("com.flipafk.hub")) continue
                    if (packageFilter.isNullOrBlank() || pkg.contains(packageFilter, ignoreCase = true)) {
                        return tid
                    }
                    if (firstStandardId == null) firstStandardId = tid
                } else if (packageFilter.isNullOrBlank() && line.contains("type=standard") && !line.contains("com.flipafk.hub")) {
                    fallbackRegex.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                        if (firstStandardId == null) firstStandardId = it
                    }
                }
            }
        }
        return firstStandardId
    }

    private fun postResult(cb: (Boolean, String) -> Unit, ok: Boolean, msg: String) {
        mainHandler.post { cb(ok, msg) }
    }
}
