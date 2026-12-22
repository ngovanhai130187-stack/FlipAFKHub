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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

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

            val taskId = findTopTaskIdOnDisplaySync(externalDisplayId, packageFilter)
            if (taskId == null) {
                postResult(onDone, false, "Chưa có ứng dụng nào đang mở trên màn hình DeX #$externalDisplayId.")
                return@launch
            }
            val r = computeWindowBounds(extDisp, snapMode)
            val cmd = "am task resize $taskId ${r.left} ${r.top} ${r.right} ${r.bottom}"
            val ok = WirelessAdbEngine.execShellOk(cmd)
            if (ok) {
                postResult(onDone, true, "Đã sắp xếp cửa sổ #$taskId sang ${snapMode.label}.")
            } else {
                postResult(onDone, false, "Không thể đổi kích thước cửa sổ #$taskId (hãy chắc đã bật Freeform & khởi động lại máy 1 lần).")
            }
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
                    quickActions.setDndEnabled(true)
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
                    postResult(onDone, true, "Đã mở Chế độ làm việc DeX: chia đôi 50/50 Trình duyệt + Ghi chú & bật Không làm phiền!")
                }

                "cinema_mode" -> {
                    quickActions.setDndEnabled(true)
                    WirelessAdbEngine.launchAppOnExternalDisplay("com.google.android.youtube", null, externalDisplayId, freeform = false)
                    postResult(onDone, true, "Đã kích hoạt Chế độ Xem phim DeX (YouTube toàn màn hình + Không làm phiền)!")
                }

                else -> postResult(onDone, false, "Không nhận diện được kịch bản $workflowId.")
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
