package com.flipafk.hub.dexb

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.input.InputManager
import android.os.IBinder
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.annotation.Keep
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Dịch vụ cốt lõi chạy dưới đặc quyền `UID 2000 (com.android.shell)` (qua Local Wireless ADB `app_process`
 * hoặc Shizuku UserService) để khởi chạy **Samsung One UI Desktop thật 100%** (`SecondaryLauncher`):
 * - Chế độ trực tiếp: bật `wm set-display-windowing-mode -d <id> 5` (freeform) + mở `SecondaryLauncher`.
 * - Chế độ `PRESENTATION_REQUIRED` (Z Flip 5 HDMI/Smart View báo `canHostTasks false`): tạo Trusted `VirtualDisplay`
 *   với bộ cờ `0x20541` (132417 = PUBLIC | SUPPORTS_TOUCH | DESTROY_CONTENT_ON_REMOVAL | TRUSTED | SHOULD_SHOW_SYSTEM_DECORATIONS)
 *   dựng lên `SurfaceView` của `DexbHdmiPresentation`, để One UI tự mở Desktop chính chủ + mọi app CH Play thật 100%!
 */
@Keep
class DexbDesktopService @Keep constructor(private val context: Context) : IDexbDesktop.Stub() {

    private val phoneScreen = DexbPhoneScreen()
    private var desktop: VirtualDisplay? = null
    private var outputId: Int = -1
    private var directOutput: Int = -1
    private var resetDirect: Boolean = false
    private var inputs: DexbDesktopInputs? = null
    private var windows: DexbDesktopWindows? = null
    private var softKeyboard: Boolean? = null
    private var owner: IBinder? = null

    private val ownerDeath = IBinder.DeathRecipient {
        destroy()
    }

    private fun failed(e: Exception): String {
        Log.w(TAG, "Desktop command", e)
        return "Lỗi: ${e.message}"
    }

    @Throws(Exception::class)
    private fun requireExternal(displayId: Int) {
        if (displayId <= 0) {
            throw IllegalStateException("Màn hình ngoài đã ngắt hoặc chưa sẵn sàng.")
        }
        val target = displayId.toString()
        for (type in arrayOf("EXTERNAL", "WIFI", "OVERLAY")) {
            val out = run(arrayOf("/system/bin/cmd", "display", "get-displays", "--type", type, "--ids-only"))
            val ids = out.split(Regex("\\s+"))
            if (ids.contains(target)) {
                return
            }
        }
        throw IllegalStateException("Màn hình ngoài đã ngắt hoặc chưa sẵn sàng.")
    }

    @Throws(Exception::class)
    private fun getMode(displayId: Int): String {
        val out = run(arrayOf("/system/bin/wm", "get-display-windowing-mode", "-d", displayId.toString()))
        if (out.contains("mode=freeform ")) return "freeform"
        if (out.contains("mode=fullscreen ")) return "fullscreen"
        throw IllegalStateException("Chế độ cửa sổ chưa được hỗ trợ: $out")
    }

    @Throws(Exception::class)
    private fun setMode(displayId: Int, mode: String) {
        requireExternal(displayId)
        run(arrayOf("/system/bin/wm", "set-display-windowing-mode", "-d", displayId.toString(), mode))
    }

    @Throws(Exception::class)
    private fun launchHome(displayId: Int) {
        val out = run(
            arrayOf(
                "/system/bin/am", "start", "-W",
                "--display", displayId.toString(),
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.SECONDARY_HOME",
                "-n", LAUNCHER
            )
        )
        if (!out.contains("Status: ok")) {
            throw IllegalStateException(out)
        }
    }

    private fun releaseInputs() {
        inputs?.close()
        inputs = null
        windows?.close()
        windows = null
    }

    @Throws(Exception::class)
    private fun routeInputs(shellCtx: Context, display: Display) {
        inputs?.close()
        windows?.close()

        val winMgr = DexbDesktopWindows(this, display)
        windows = winMgr
        winMgr.keyboard(softKeyboard == true)

        val inputManager = shellCtx.getSystemService(InputManager::class.java)
        val inputRouter = DexbDesktopInputs(inputManager, display) { hasHwKeyboard ->
            winMgr.hardwareKeyboard(hasHwKeyboard)
        }
        inputs = inputRouter
        inputRouter.start()
        winMgr.start()
    }

    @Throws(Exception::class)
    fun run(command: Array<String>): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        try {
            if (!process.waitFor(12L, TimeUnit.SECONDS)) {
                throw IllegalStateException("Hệ thống phản hồi quá chậm.")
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
                throw IllegalStateException(output.ifEmpty { "Lệnh hệ thống thất bại." })
            }
            return output
        } finally {
            process.destroy()
        }
    }

    @Synchronized
    override fun attachOwner(owner: IBinder?) {
        if (owner == null || owner == this.owner) return
        try {
            owner.linkToDeath(ownerDeath, 0)
            this.owner?.unlinkToDeath(ownerDeath, 0)
            this.owner = owner
        } catch (_: Exception) {
        }
    }

    @Synchronized
    override fun mode(displayId: Int): String {
        return try {
            requireExternal(displayId)
            if (desktop != null && outputId == displayId) {
                "freeform"
            } else {
                getMode(displayId)
            }
        } catch (e: Exception) {
            failed(e)
        }
    }

    @Throws(Exception::class)
    private fun requiresPresentationDisplay(displayId: Int): Boolean {
        val prefix = "Display id $displayId:"
        for (type in arrayOf("EXTERNAL", "WIFI", "OVERLAY")) {
            val info = try {
                run(arrayOf("/system/bin/cmd", "display", "get-displays", "--type", type))
            } catch (_: Exception) {
                ""
            }
            for (line in info.split('\n')) {
                if (line.startsWith(prefix) && line.contains("canHostTasks false")) {
                    return true
                }
            }
        }
        return false
    }

    @Throws(Exception::class)
    private fun isWifiOrOverlayDisplay(displayId: Int): Boolean {
        val target = displayId.toString()
        for (type in arrayOf("WIFI", "OVERLAY")) {
            val ids = try {
                run(arrayOf("/system/bin/cmd", "display", "get-displays", "--type", type, "--ids-only"))
                    .split(Regex("\\s+"))
            } catch (_: Exception) {
                emptyList()
            }
            if (ids.contains(target)) return true
        }
        return false
    }

    @Synchronized
    override fun openDesktop(displayId: Int): String {
        var changedMode = false
        return try {
            requireExternal(displayId)
            if (desktop != null && outputId == displayId) {
                return "Đã mở desktop One UI."
            }
            if (directOutput == displayId && inputs != null) {
                return "Đã mở desktop One UI."
            }

            // Kiểm tra canHostTasks false trên TẤT CẢ các loại đầu ra: HDMI/USB-C (EXTERNAL), TV Smart View/Miracast (WIFI) & OVERLAY
            if (requiresPresentationDisplay(displayId)) {
                return PRESENTATION_REQUIRED
            }

            val wirelessDisplay = isWifiOrOverlayDisplay(displayId)
            try {
                if (getMode(displayId) != "freeform") {
                    setMode(displayId, "5")
                    changedMode = true
                }
                if (getMode(displayId) != "freeform") {
                    throw IllegalStateException("One UI chưa bật cửa sổ tự do.")
                }

                requireExternal(displayId)
                launchHome(displayId)
            } catch (directErr: Exception) {
                // Nếu màn hình không dây (Smart View / Miracast TV) hoặc HDMI mirror-only từ chối mở trực tiếp
                // -> hoàn trả mode gốc và tự chuyển sang Presentation Trusted VirtualDisplay (0x20541) chuẩn DexB!
                if (changedMode) {
                    try {
                        setMode(displayId, "0")
                    } catch (_: Exception) {
                    }
                    changedMode = false
                }
                if (wirelessDisplay || shouldFallbackToPresentation(directErr.message)) {
                    Log.i(TAG, "Direct desktop unsupported on display $displayId (${directErr.message}), using Presentation")
                    return PRESENTATION_REQUIRED
                }
                throw directErr
            }

            val shellCtx = context.createPackageContext("com.android.shell", 0)
            val dm = shellCtx.getSystemService(DisplayManager::class.java)
            val display = dm.getDisplay(displayId)
                ?: throw IllegalStateException("Màn hình ngoài đã ngắt.")

            routeInputs(shellCtx, display)
            directOutput = displayId
            resetDirect = changedMode
            Log.i(TAG, "One UI opened on display $displayId")
            "Đã mở desktop One UI."
        } catch (e: Exception) {
            releaseInputs()
            if (changedMode) {
                try {
                    setMode(displayId, "0")
                } catch (revertEx: Exception) {
                    return failed(IllegalStateException("${e.message} • ${revertEx.message}"))
                }
            }
            failed(e)
        }
    }

    @Synchronized
    override fun present(outputId: Int, surface: Surface?, width: Int, height: Int, dpi: Int): String {
        return try {
            requireExternal(outputId)
            if (surface == null || !surface.isValid || width <= 0 || height <= 0 || dpi <= 0) {
                throw IllegalStateException("Màn hình ngoài chưa có vùng hiển thị.")
            }
            val existing = desktop
            if (existing != null && this.outputId != outputId) {
                throw IllegalStateException("Một màn hình khác đang dùng desktop.")
            }
            if (existing != null) {
                existing.resize(width, height, dpi)
                existing.surface = surface
                return "Đã mở desktop One UI."
            }

            val shellCtx = context.createPackageContext("com.android.shell", 0)
            val dm = shellCtx.getSystemService(DisplayManager::class.java)
            val created = dm.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                width,
                height,
                dpi,
                surface,
                VIRTUAL_DISPLAY_FLAGS
            ) ?: throw IllegalStateException("One UI chưa cấp màn hình desktop.")

            desktop = created
            this.outputId = outputId
            val virtualDisp = created.display
            routeInputs(shellCtx, virtualDisp)
            Log.i(TAG, "Desktop display ${virtualDisp.displayId} presented on output $outputId")
            "Đã mở desktop One UI."
        } catch (e: Exception) {
            closePresentation(outputId)
            failed(e)
        } finally {
            try {
                surface?.release()
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    override fun closePresentation(outputId: Int) {
        val current = desktop ?: return
        if (this.outputId != outputId) return
        setPhoneScreenOff(false)
        releaseInputs()
        try {
            current.release()
        } catch (_: Exception) {
        }
        desktop = null
        this.outputId = -1
    }

    @Synchronized
    override fun restoreDisplay(displayId: Int): String {
        return try {
            if (desktop != null && outputId == displayId) {
                closePresentation(displayId)
                return "Đã trả màn hình về mặc định của One UI."
            }
            if (directOutput == displayId) {
                setPhoneScreenOff(false)
                releaseInputs()
                directOutput = -1
                resetDirect = false
            }
            setMode(displayId, "0")
            val modeNow = getMode(displayId)
            Log.i(TAG, "Default restored on display $displayId: $modeNow")
            "Đã trả màn hình về mặc định của One UI."
        } catch (e: Exception) {
            failed(e)
        }
    }

    @Synchronized
    override fun setPhoneScreenOff(off: Boolean): String {
        return try {
            val activeOut = if (desktop != null) outputId else directOutput
            if (off && activeOut >= 0) {
                val shellCtx = context.createPackageContext("com.android.shell", 0)
                val dm = shellCtx.getSystemService(DisplayManager::class.java)
                phoneScreen.turnOff(dm, activeOut)
            } else {
                phoneScreen.release()
            }
            ""
        } catch (e: Exception) {
            Log.w(TAG, "Phone panel power", e)
            if (off) {
                try {
                    phoneScreen.release()
                } catch (_: Exception) {
                }
            }
            "Không điều khiển được màn hình điện thoại trên phiên bản One UI này."
        }
    }

    @Synchronized
    override fun setSoftKeyboard(enabled: Boolean): String {
        return try {
            windows?.keyboard(enabled)
            softKeyboard = enabled
            ""
        } catch (e: Exception) {
            failed(e)
        }
    }

    @Synchronized
    override fun endSession() {
        setPhoneScreenOff(false)
        if (outputId >= 0) {
            closePresentation(outputId)
        }
        releaseInputs()
        if (directOutput > 0 && resetDirect) {
            try {
                setMode(directOutput, "0")
            } catch (e: Exception) {
                Log.i(TAG, "Output no longer available for reset", e)
            }
        }
        directOutput = -1
        resetDirect = false
    }

    @Synchronized
    override fun destroy() {
        endSession()
        System.exit(0)
    }

    companion object {
        private const val TAG = "PixdeskDexb"
        const val LAUNCHER = "com.sec.android.app.launcher/com.honeyspace.dexservice.SecondaryLauncher"
        const val PRESENTATION_REQUIRED = "PRESENTATION_REQUIRED"
        const val VIRTUAL_DISPLAY_NAME = "Pixdesk One UI"

        /**
         * Bộ cờ tạo Trusted VirtualDisplay của DexB Cá Nhân 1.6 (`0x20541` = 132417):
         * - 0x00001: VIRTUAL_DISPLAY_FLAG_PUBLIC
         * - 0x00040: VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH
         * - 0x00100: VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL
         * - 0x00400: VIRTUAL_DISPLAY_FLAG_TRUSTED
         * - 0x20000: VIRTUAL_DISPLAY_FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS (bit 17 -> kích hoạt Samsung One UI Desktop!)
         */
        const val VIRTUAL_DISPLAY_FLAGS = 0x20541

        /** Phát hiện lỗi từ chối direct task hosting trên HDMI/TV mirror-only để tự động chuyển sang Trusted VirtualDisplay 0x20541. */
        fun shouldFallbackToPresentation(errorMessage: String?): Boolean {
            if (errorMessage.isNullOrBlank()) return false
            val lower = errorMessage.lowercase()
            return lower.contains("canhosttasks") ||
                lower.contains("chưa bật cửa sổ tự do") ||
                lower.contains("chế độ cửa sổ chưa được hỗ trợ") ||
                lower.contains("securityexception") ||
                lower.contains("not allowed") ||
                lower.contains("mirror") ||
                lower.contains("secondary_home") ||
                lower.contains("unable to resolve") ||
                lower.contains("does not support")
        }
    }
}
