package vn.chrelay.dexbpersonal2.core.ipc

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.hardware.input.InputManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.annotation.Keep
import com.flipafk.hub.dex.DexDisplayTuning
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Dịch vụ đặc quyền chạy dưới `UID 2000 (com.android.shell)` của **DexB Personal 2.0**:
 * Sửa triệt để lỗi "chỉ xuất được chế độ phản chiếu" trên Samsung Galaxy Z Flip 5:
 * 1. Chủ động bật tạm cờ hệ thống `enable_freeform_support=1`, `force_desktop_mode_on_external_displays=1`,
 *    `enable_non_resizable_multi_window=1` có nhật ký nguyên tử (`AtomicSessionSetting`) hoàn trả sạch khi thoát.
 * 2. Tự động nhận diện đầu ra HDMI (`EXTERNAL`) và TV không dây (`WIFI`/`OVERLAY`), phát hiện `canHostTasks false`
 *    hoặc lỗi từ chối direct task hosting để chuyển ngay sang Trusted `VirtualDisplay` (`0x20541`).
 * 3. Sau khi dựng `VirtualDisplay (0x20541)`, CHỦ ĐỘNG ép `wm set-display-windowing-mode -d <vdId> 5`
 *    và xác minh/khởi chạy Samsung `SecondaryLauncher` (hoặc `SECONDARY_HOME` thực tế trên ROM) lên `<vdId>` —
 *    khắc phục tình trạng màn hình ảo trống / rơi về phản chiếu trên One UI 6.1, 7, 8 và 9!
 * 4. Cung cấp `getDiagnostics(displayId)` trả về JSON xác minh thật (không bao giờ báo giả trạng thái).
 */
@Keep
class ShellDesktopService @Keep constructor(private val context: Context) : IDesktop.Stub() {

    private val phonePanel = PhonePanelPowerController()
    private val freeformSetting = AtomicSessionSetting(::runShell, "global", "enable_freeform_support")
    private val forceDesktopSetting = AtomicSessionSetting(::runShell, "global", "force_desktop_mode_on_external_displays")
    private val nonResizableSetting = AtomicSessionSetting(::runShell, "global", "enable_non_resizable_multi_window")

    private var virtualDisplay: VirtualDisplay? = null
    private var virtualOutputId: Int = -1
    private var directOutputId: Int = -1
    private var resetDirectOnExit: Boolean = false
    private var inputRouter: DesktopInputRouter? = null
    private var windowOrchestrator: DesktopWindowOrchestrator? = null
    private var softKeyboardPref: Boolean? = null
    private var ownerBinder: IBinder? = null
    private var freeformFlagsActive: Boolean = false
    private var resolvedLauncherCache: String? = null
    private var lastNote: String = ""

    private val ownerDeathRecipient = IBinder.DeathRecipient {
        destroy()
    }

    init {
        runCatching { freeformSetting.recover() }
        runCatching { forceDesktopSetting.recover() }
        runCatching { nonResizableSetting.recover() }
    }

    private fun failMessage(e: Exception): String {
        Log.w(TAG, "Desktop IPC command failed", e)
        lastNote = e.message ?: e.javaClass.simpleName
        return "Lỗi: $lastNote"
    }

    @Throws(Exception::class)
    fun runShell(command: Array<String>): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        try {
            if (!process.waitFor(12L, TimeUnit.SECONDS)) {
                throw IllegalStateException("Lệnh hệ thống phản hồi quá chậm.")
            }
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    sb.append(line).append('\n')
                    line = reader.readLine()
                }
            }
            val output = sb.toString().trim()
            if (process.exitValue() != 0 || output.contains("Exception") || output.contains("Error:")) {
                throw IllegalStateException(output.ifEmpty { "Lệnh hệ thống thất bại (mã ${process.exitValue()})." })
            }
            return output
        } finally {
            process.destroy()
        }
    }

    @Throws(Exception::class)
    private fun requireExternalDisplay(displayId: Int) {
        if (displayId <= 0) {
            throw IllegalStateException("Màn hình ngoài đã ngắt hoặc chưa sẵn sàng.")
        }
        val target = displayId.toString()
        for (type in arrayOf("EXTERNAL", "WIFI", "OVERLAY")) {
            val ids = runCatching {
                runShell(arrayOf("/system/bin/cmd", "display", "get-displays", "--type", type, "--ids-only"))
                    .split(Regex("\\s+"))
            }.getOrDefault(emptyList())
            if (ids.contains(target)) return
        }
        throw IllegalStateException("Màn hình ngoài (#$displayId) không còn tồn tại trong DisplayManager.")
    }

    private fun queryCanHostTasks(displayId: Int): Boolean? {
        val prefix = "Display id $displayId:"
        for (type in arrayOf("EXTERNAL", "WIFI", "OVERLAY")) {
            val dump = runCatching {
                runShell(arrayOf("/system/bin/cmd", "display", "get-displays", "--type", type))
            }.getOrDefault("")
            for (line in dump.split('\n')) {
                if (line.startsWith(prefix)) {
                    return when {
                        line.contains("canHostTasks false") -> false
                        line.contains("canHostTasks true") -> true
                        else -> null
                    }
                }
            }
        }
        return null
    }

    private fun isWirelessOrOverlayDisplay(displayId: Int): Boolean {
        val target = displayId.toString()
        for (type in arrayOf("WIFI", "OVERLAY")) {
            val ids = runCatching {
                runShell(arrayOf("/system/bin/cmd", "display", "get-displays", "--type", type, "--ids-only"))
                    .split(Regex("\\s+"))
            }.getOrDefault(emptyList())
            if (ids.contains(target)) return true
        }
        return false
    }

    @Throws(Exception::class)
    private fun readWindowingMode(displayId: Int): String {
        val out = runShell(arrayOf("/system/bin/wm", "get-display-windowing-mode", "-d", displayId.toString()))
        return when {
            out.contains("mode=freeform") -> "freeform"
            out.contains("mode=fullscreen") -> "fullscreen"
            else -> out.trim()
        }
    }

    @Throws(Exception::class)
    private fun applyWindowingMode(displayId: Int, modeCode: String) {
        runShell(arrayOf("/system/bin/wm", "set-display-windowing-mode", "-d", displayId.toString(), modeCode))
    }

    private fun ensureDesktopFlagsApplied() {
        runCatching { freeformSetting.apply("1", skipIfCurrentlySet = false) }
        runCatching { forceDesktopSetting.apply("1", skipIfCurrentlySet = false) }
        runCatching { nonResizableSetting.apply("1", skipIfCurrentlySet = false) }
        freeformFlagsActive = true
    }

    private fun recoverDesktopFlags() {
        runCatching { freeformSetting.recover() }
        runCatching { forceDesktopSetting.recover() }
        runCatching { nonResizableSetting.recover() }
        freeformFlagsActive = false
    }

    private fun launcherCandidates(): List<String> {
        val out = runCatching {
            runShell(
                arrayOf(
                    "/system/bin/cmd", "package", "query-activities", "--brief",
                    "-a", "android.intent.action.MAIN",
                    "-c", "android.intent.category.SECONDARY_HOME"
                )
            )
        }.getOrNull()
        return ShellDesktopProtocol.desktopLauncherCandidates(out)
    }

    /**
     * Mở launcher desktop của Samsung bằng đúng tên Component.
     * Không bao giờ gọi `am start` chỉ với category `SECONDARY_HOME`: Android sẽ hiện hộp chọn ứng dụng.
     */
    @Throws(Exception::class)
    private fun launchSecondaryHome(displayId: Int): String {
        val errors = ArrayList<String>()
        for (launcher in launcherCandidates()) {
            val attempt = runCatching {
                runShell(
                    arrayOf(
                        "/system/bin/am", "start", "-W",
                        "--display", displayId.toString(),
                        "-a", "android.intent.action.MAIN",
                        "-c", "android.intent.category.SECONDARY_HOME",
                        "-n", launcher
                    )
                )
            }
            if (attempt.getOrNull()?.contains("Status: ok") == true) {
                resolvedLauncherCache = launcher
                return launcher
            }
            errors.add("$launcher: ${(attempt.exceptionOrNull()?.message ?: attempt.getOrNull()).orEmpty().take(160)}")
        }
        throw IllegalStateException("Không mở được desktop One UI (${errors.joinToString("; ")})")
    }

    private fun releaseInputAndWindowHooks() {
        runCatching { inputRouter?.close() }
        inputRouter = null
        runCatching { windowOrchestrator?.close() }
        windowOrchestrator = null
    }

    @Throws(Exception::class)
    private fun attachInputAndWindowHooks(shellCtx: Context, display: Display) {
        releaseInputAndWindowHooks()
        val orch = DesktopWindowOrchestrator(::runShell, display)
        windowOrchestrator = orch
        runCatching { orch.setSoftKeyboard(softKeyboardPref == true) }

        val inputManager = shellCtx.getSystemService(InputManager::class.java)
        val router = DesktopInputRouter(inputManager, display) { hasHwKeyboard ->
            orch.onHardwareKeyboardChanged(hasHwKeyboard)
        }
        inputRouter = router
        router.start()
        orch.start()
    }

    @Synchronized
    override fun attachOwner(owner: IBinder?) {
        if (owner == null || owner === ownerBinder) return
        runCatching {
            owner.linkToDeath(ownerDeathRecipient, 0)
            ownerBinder?.unlinkToDeath(ownerDeathRecipient, 0)
            ownerBinder = owner
        }
    }

    @Synchronized
    override fun mode(displayId: Int): String {
        return try {
            requireExternalDisplay(displayId)
            val vd = virtualDisplay
            if (vd != null && virtualOutputId == displayId && vd.display != null) {
                "freeform"
            } else {
                readWindowingMode(displayId)
            }
        } catch (e: Exception) {
            failMessage(e)
        }
    }

    @Synchronized
    override fun openDesktop(displayId: Int): String {
        var changedMode = false
        return try {
            requireExternalDisplay(displayId)
            val existingVd = virtualDisplay
            if (existingVd != null && virtualOutputId == displayId) {
                val top = windowOrchestrator?.currentTopComponent().orEmpty()
                return "${ShellDesktopProtocol.VIRTUAL_OK_PREFIX}:${existingVd.display.displayId}:$top"
            }
            if (directOutputId == displayId && inputRouter != null) {
                val top = windowOrchestrator?.currentTopComponent().orEmpty()
                return "${ShellDesktopProtocol.DIRECT_OK_PREFIX}:$displayId:$top"
            }

            ensureDesktopFlagsApplied()

            val canHost = queryCanHostTasks(displayId)
            if (canHost == false) {
                lastNote = "Màn hình #$displayId báo canHostTasks=false → chuyển Trusted VirtualDisplay 0x20541."
                return "${ShellDesktopProtocol.PRESENTATION_REQUIRED_PREFIX}:canHostTasks_false"
            }

            val wireless = isWirelessOrOverlayDisplay(displayId)
            try {
                if (readWindowingMode(displayId) != "freeform") {
                    applyWindowingMode(displayId, "5")
                    changedMode = true
                }
                if (readWindowingMode(displayId) != "freeform") {
                    throw IllegalStateException("One UI chưa bật cửa sổ tự do trên màn hình #$displayId.")
                }
                requireExternalDisplay(displayId)
                launchSecondaryHome(displayId)
            } catch (directErr: Exception) {
                if (changedMode) {
                    runCatching { applyWindowingMode(displayId, "0") }
                    changedMode = false
                }
                if (wireless || ShellDesktopProtocol.shouldFallbackToPresentation(directErr.message)) {
                    val reason = directErr.message?.take(120) ?: "direct_unsupported"
                    lastNote = "Chuyển sang Trusted VirtualDisplay 0x20541 ($reason)."
                    Log.i(TAG, "Direct desktop unsupported on $displayId: $reason")
                    return "${ShellDesktopProtocol.PRESENTATION_REQUIRED_PREFIX}:$reason"
                }
                throw directErr
            }

            val shellCtx = context.createPackageContext("com.android.shell", 0)
            val dm = shellCtx.getSystemService(DisplayManager::class.java)
            val display = dm.getDisplay(displayId)
                ?: throw IllegalStateException("Màn hình ngoài (#$displayId) đã ngắt.")
            attachInputAndWindowHooks(shellCtx, display)

            // Xác minh thực tế xem có task Desktop đang hiện trên displayId hay màn hình vẫn đang chỉ phản chiếu!
            val verifiedTop = waitForDesktopHome(4_000L)
            if (verifiedTop.isBlank()) {
                releaseInputAndWindowHooks()
                if (changedMode) {
                    runCatching { applyWindowingMode(displayId, "0") }
                    changedMode = false
                }
                lastNote = "Màn hình #$displayId không hiện task trực tiếp (đang phản chiếu) → tự chuyển Trusted VirtualDisplay 0x20541."
                Log.i(TAG, "Direct desktop produced no visible task on $displayId, falling back to Presentation 0x20541")
                return "${ShellDesktopProtocol.PRESENTATION_REQUIRED_PREFIX}:direct_no_visible_task"
            }

            directOutputId = displayId
            resetDirectOnExit = changedMode
            val top = verifiedTop
            lastNote = "One UI Desktop trực tiếp đang chạy trên #$displayId ($top)."
            "${ShellDesktopProtocol.DIRECT_OK_PREFIX}:$displayId:$top"
        } catch (e: Exception) {
            releaseInputAndWindowHooks()
            if (changedMode) {
                runCatching { applyWindowingMode(displayId, "0") }
            }
            if (virtualDisplay == null && directOutputId <= 0) {
                recoverDesktopFlags()
            }
            failMessage(e)
        }
    }

    /**
     * VirtualDisplay mặc định chỉ báo 60 Hz. Khi màn rời đang chạy cao hơn 60 Hz thì xin đúng tần số đó (Android 14+).
     * Trả về null khi không cần hoặc không được, để dùng cách tạo thường.
     */
    private fun createHighRefreshVirtualDisplay(
        dm: DisplayManager,
        outputId: Int,
        surface: Surface,
        width: Int,
        height: Int,
        dpi: Int
    ): VirtualDisplay? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        val rate = dm.getDisplay(outputId)?.refreshRate ?: return null
        if (!DexDisplayTuning.isHighRefresh(rate)) return null
        return runCatching {
            val config = VirtualDisplayConfig.Builder(ShellDesktopProtocol.VIRTUAL_DISPLAY_NAME, width, height, dpi)
                .setFlags(ShellDesktopProtocol.VIRTUAL_DISPLAY_FLAGS)
                .setSurface(surface)
                .setRequestedRefreshRate(rate)
                .build()
            dm.createVirtualDisplay(config)
        }.onFailure { Log.w(TAG, "High refresh VirtualDisplay unavailable, using default", it) }.getOrNull()
    }

    @Synchronized
    override fun present(outputId: Int, surface: Surface?, width: Int, height: Int, dpi: Int): String {
        return try {
            requireExternalDisplay(outputId)
            if (surface == null || !surface.isValid || width <= 0 || height <= 0 || dpi <= 0) {
                throw IllegalStateException("Surface màn hình ngoài chưa sẵn sàng (${width}x$height @ ${dpi}dpi).")
            }
            val existing = virtualDisplay
            if (existing != null && virtualOutputId != outputId) {
                throw IllegalStateException("Một màn hình khác (#$virtualOutputId) đang dùng phiên Desktop.")
            }
            if (existing != null) {
                existing.resize(width, height, dpi)
                existing.surface = surface
                val top = windowOrchestrator?.currentTopComponent().orEmpty()
                return "${ShellDesktopProtocol.VIRTUAL_OK_PREFIX}:${existing.display.displayId}:$top"
            }

            ensureDesktopFlagsApplied()

            val shellCtx = context.createPackageContext("com.android.shell", 0)
            val dm = shellCtx.getSystemService(DisplayManager::class.java)
            val created = createHighRefreshVirtualDisplay(dm, outputId, surface, width, height, dpi) ?: dm.createVirtualDisplay(
                ShellDesktopProtocol.VIRTUAL_DISPLAY_NAME,
                width,
                height,
                dpi,
                surface,
                ShellDesktopProtocol.VIRTUAL_DISPLAY_FLAGS
            ) ?: throw IllegalStateException("One UI chưa cấp Trusted VirtualDisplay (0x20541).")

            virtualDisplay = created
            virtualOutputId = outputId
            val vd = created.display
            val vdId = vd.displayId

            // BƯỚC SỬA TRIỆT ĐỂ LỖI CHỈ PHẢN CHIẾU / MÀN ẢO TRỐNG TRÊN ONE UI 6.1–9:
            // 1. Ép chế độ cửa sổ tự do (mode 5 = freeform) cho chính VirtualDisplay vừa tạo.
            runCatching {
                if (readWindowingMode(vdId) != "freeform") {
                    applyWindowingMode(vdId, "5")
                }
            }

            // 2. Tạo bộ điều phối & kiểm tra ngay xem One UI có tự dựng SecondaryLauncher nhờ cờ 0x20541 không;
            //    nếu chưa thấy sau 300ms thì chủ động khởi chạy SecondaryLauncher TRƯỚC khi warm-up Overview!
            releaseInputAndWindowHooks()
            val orch = DesktopWindowOrchestrator(::runShell, vd)
            windowOrchestrator = orch
            runCatching { orch.setSoftKeyboard(softKeyboardPref == true) }

            var topComp = waitForDesktopHome(300L)
            if (topComp.isBlank()) {
                launchSecondaryHome(vdId)
                topComp = waitForDesktopHome(6_000L)
            }
            if (topComp.isBlank()) {
                // Màn ảo không có nội dung riêng sẽ phản chiếu điện thoại: báo lỗi thật thay vì báo "DeX đang chạy".
                val seen = orch.visibleComponents().joinToString().ifBlank { "không có cửa sổ nào" }
                throw IllegalStateException("Desktop One UI không hiện trên màn ảo #$vdId (đang thấy: $seen).")
            }

            // 3. Định tuyến chuột/bàn phím rời & khởi động bộ điều phối cửa sổ
            val inputManager = shellCtx.getSystemService(InputManager::class.java)
            val router = DesktopInputRouter(inputManager, vd) { hasHwKeyboard ->
                orch.onHardwareKeyboardChanged(hasHwKeyboard)
            }
            inputRouter = router
            router.start()
            orch.start()

            lastNote = "Trusted VirtualDisplay #$vdId (${width}x$height @ ${dpi}dpi) -> $topComp"
            Log.i(TAG, "Verified virtual desktop #$vdId on output #$outputId ($topComp)")
            "${ShellDesktopProtocol.VIRTUAL_OK_PREFIX}:$vdId:$topComp"
        } catch (e: Exception) {
            closePresentation(outputId)
            failMessage(e)
        } finally {
            runCatching { surface?.release() }
        }
    }

    private fun currentDesktopHome(): String =
        windowOrchestrator?.visibleComponents()?.firstOrNull(ShellDesktopProtocol::isDesktopHome).orEmpty()

    /** Chờ launcher desktop hiện thật trên màn hình; trả về chuỗi rỗng nếu hết giờ. */
    private fun waitForDesktopHome(timeoutMs: Long): String {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val home = currentDesktopHome()
            if (home.isNotBlank()) return home
            runCatching { Thread.sleep(75L) }
        }
        return currentDesktopHome()
    }

    @Synchronized
    override fun closePresentation(outputId: Int) {
        val current = virtualDisplay ?: return
        if (virtualOutputId != outputId && outputId != -1) return
        runCatching { setPhoneScreenOff(false) }
        releaseInputAndWindowHooks()
        runCatching { current.release() }
        virtualDisplay = null
        virtualOutputId = -1
        if (directOutputId <= 0) {
            recoverDesktopFlags()
        }
    }

    @Synchronized
    override fun restoreDisplay(displayId: Int): String {
        return try {
            if (virtualDisplay != null && virtualOutputId == displayId) {
                closePresentation(displayId)
                lastNote = "Đã đóng VirtualDisplay và trả màn hình #$displayId về mặc định."
                return "Đã trả màn hình về mặc định của One UI."
            }
            if (directOutputId == displayId) {
                setPhoneScreenOff(false)
                releaseInputAndWindowHooks()
                directOutputId = -1
                resetDirectOnExit = false
            }
            runCatching { applyWindowingMode(displayId, "0") }
            if (virtualDisplay == null && directOutputId <= 0) {
                recoverDesktopFlags()
            }
            lastNote = "Đã trả màn hình #$displayId về mặc định."
            "Đã trả màn hình về mặc định của One UI."
        } catch (e: Exception) {
            failMessage(e)
        }
    }

    @Synchronized
    override fun setPhoneScreenOff(off: Boolean): String {
        return try {
            val activeOut = if (virtualDisplay != null) virtualOutputId else directOutputId
            if (off && activeOut > 0) {
                val shellCtx = context.createPackageContext("com.android.shell", 0)
                val dm = shellCtx.getSystemService(DisplayManager::class.java)
                phonePanel.turnOff(dm, activeOut)
            } else {
                phonePanel.release()
            }
            ""
        } catch (e: Exception) {
            if (off) runCatching { phonePanel.release() }
            "Không tắt được tấm nền điện thoại trên bản One UI này: ${e.message}"
        }
    }

    @Synchronized
    override fun setSoftKeyboard(enabled: Boolean): String {
        return try {
            windowOrchestrator?.setSoftKeyboard(enabled)
            softKeyboardPref = enabled
            ""
        } catch (e: Exception) {
            failMessage(e)
        }
    }

    @Synchronized
    override fun getDiagnostics(displayId: Int): String {
        val vd = virtualDisplay
        val vdId = vd?.display?.displayId ?: -1
        val targetCheckId = if (vdId > 0 && (displayId <= 0 || displayId == virtualOutputId)) vdId else displayId
        val winMode = if (targetCheckId > 0) {
            runCatching { readWindowingMode(targetCheckId) }.getOrDefault("unknown")
        } else {
            "none"
        }
        val canHost = if (displayId > 0) queryCanHostTasks(displayId) else null
        val sessionKind = when {
            vd != null && (displayId <= 0 || virtualOutputId == displayId) -> "VIRTUAL_0x20541"
            directOutputId > 0 && (displayId <= 0 || directOutputId == displayId) -> "DIRECT_FREEFORM"
            displayId > 0 -> "MIRROR_OR_IDLE"
            else -> "INACTIVE"
        }
        val routed = inputRouter?.routedDeviceNames().orEmpty()
        val topComp = windowOrchestrator?.currentTopComponent().orEmpty()
        val json = JSONObject().apply {
            put("uid", Process.myUid())
            put("pid", Process.myPid())
            put("displayId", displayId)
            put("virtualDisplayId", vdId)
            put("windowingMode", winMode)
            if (canHost != null) put("canHostTasks", canHost) else put("canHostTasks", JSONObject.NULL)
            put("sessionKind", sessionKind)
            put("topComponent", topComp)
            put("routedInputCount", routed.size)
            put("routedInputs", JSONArray(routed))
            put("launcherComponent", resolvedLauncherCache ?: ShellDesktopProtocol.DEFAULT_SECONDARY_LAUNCHER)
            put("freeformFlagsApplied", freeformFlagsActive)
            put("note", lastNote)
        }
        return json.toString()
    }

    @Synchronized
    override fun setDisplayScale(displayId: Int, width: Int, height: Int, dpi: Int): String {
        return try {
            val targetId = virtualDisplay?.display?.displayId ?: displayId
            if (targetId <= 0) return "Lỗi: Chưa có màn hình đích."
            if (width <= 0 || height <= 0 || dpi <= 0) {
                runCatching { runShell(arrayOf("/system/bin/wm", "size", "reset", "-d", targetId.toString())) }
                runCatching { runShell(arrayOf("/system/bin/wm", "density", "reset", "-d", targetId.toString())) }
                return "Đã đặt lại tỉ lệ gốc cho màn hình #$targetId."
            }
            val vd = virtualDisplay
            if (vd != null && vd.display.displayId == targetId) {
                vd.resize(width, height, dpi)
            } else {
                runShell(arrayOf("/system/bin/wm", "size", "${width}x$height", "-d", targetId.toString()))
                runShell(arrayOf("/system/bin/wm", "density", dpi.toString(), "-d", targetId.toString()))
            }
            "Đã áp dụng ${width}×$height @ ${dpi}dpi trên màn hình #$targetId."
        } catch (e: Exception) {
            failMessage(e)
        }
    }

    @Synchronized
    override fun endSession() {
        runCatching { setPhoneScreenOff(false) }
        if (virtualOutputId >= 0) {
            closePresentation(virtualOutputId)
        }
        releaseInputAndWindowHooks()
        if (directOutputId > 0 && resetDirectOnExit) {
            runCatching { applyWindowingMode(directOutputId, "0") }
        }
        directOutputId = -1
        resetDirectOnExit = false
        recoverDesktopFlags()
    }

    @Synchronized
    override fun destroy() {
        endSession()
        System.exit(0)
    }

    companion object {
        private const val TAG = "Dexb2ShellService"
    }
}
