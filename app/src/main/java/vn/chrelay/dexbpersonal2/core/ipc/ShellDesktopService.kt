package vn.chrelay.dexbpersonal2.core.ipc

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.hardware.input.InputManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.Surface
import androidx.annotation.Keep
import com.flipafk.hub.data.HotspotTethering
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.dex.DexDisplayTuning
import com.flipafk.hub.dex.DisplayModeSpec
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Dịch vụ chạy dưới UID 2000 (com.android.shell), đưa desktop One UI lên màn rời theo ba đường, lần lượt:
 * 1. Trực tiếp (One UI 8.0 trở về trước): bật "system decorations" cho màn rời để Android tự mở màn hình chính DeX.
 * 2. Màn ảo (One UI 8.5 trở lên chỉ cho màn rời phản chiếu, hoặc khi đường 1 hỏng): tạo màn ảo có system decorations
 *    và vẽ nó lên màn rời.
 * 3. Desktop dự phòng của Pixdesk trên màn ảo khi One UI không chịu mở màn hình chính DeX.
 *
 * Không bao giờ gọi thẳng component SecondaryLauncher: One UI sẽ coi nó là ứng dụng thường, từ chối mở hoặc mất
 * thanh tác vụ. Chỉ báo thành công khi `dumpsys activity` thấy màn hình chính trên đúng màn đó.
 */
@Keep
class ShellDesktopService @Keep constructor(private val context: Context) : IDesktop.Stub() {

    // Phải chạy trước mọi lần gọi dịch vụ hệ thống bên dưới.
    private val runtimeProblem = ShellRuntime.prepare()
    private val phonePanel = PhonePanelPowerController()
    private val log = DesktopSessionLog()

    /** Cài đặt hệ thống đổi tạm trong phiên; giá trị cũ được ghi lại và trả về khi kết thúc. */
    private val sessionSettings = listOf(
        TemporarySetting("global", "enable_freeform_support", "1"),
        TemporarySetting("global", "force_desktop_mode_on_external_displays", "1"),
        TemporarySetting("global", "enable_non_resizable_multi_window", "1"),
        TemporarySetting("global", "taskbar_recent_apps_enabled", "1"),
        TemporarySetting("global", "taskbar_max_recent_count", "8"),
        // Cờ mà launcher của Samsung đọc để hiện hình nền và thanh tác vụ DeX đầy đủ.
        TemporarySetting("system", "dex_on_external_display", "1")
    )
    /** Chỉ dùng cho màn ảo: thanh kéo để đưa app toàn màn hình về lại cửa sổ. */
    private val virtualSettings = listOf(TemporarySetting("global", "multi_window_menu_in_full_screen", "1"))

    /**
     * Màn của Z Flip 5 tự hạ nhịp xuống 24 Hz rồi vọt lên 120 Hz theo thao tác chạm. Màn ảo và màn rời vẽ theo nhịp đó,
     * nên hình DeX lúc nhanh lúc chậm. Trong phiên DeX giữ một nhịp đều, khớp với màn rời.
     */
    private val refreshSettings = listOf(
        TemporarySetting("system", "peak_refresh_rate"),
        TemporarySetting("system", "min_refresh_rate")
    )

    /** TV không dây: vẽ desktop ở 720 dòng để chip vẽ và sóng Wi-Fi nhẹ hơn. */
    @Volatile private var smoothWireless = true

    private inner class TemporarySetting(group: String, private val name: String, private val value: String = "") {
        private val journal = AtomicSessionSetting(::runShell, group, name)

        fun apply(wanted: String = value) {
            runCatching { journal.apply(wanted, skipIfCurrentlySet = false) }
                .onFailure { log.add("Không đặt được $name: ${describe(it)}") }
        }

        fun recover() {
            runCatching { journal.recover() }.onFailure { log.add("Không trả lại được $name: ${describe(it)}") }
        }
    }

    /** Màu và cỡ của con trỏ chuột rời, theo cài đặt có sẵn từ Android 15. */
    private val pointerFill = TemporarySetting("system", "pointer_fill_style")
    private val pointerSize = TemporarySetting("system", "pointer_scale")
    /** One UI giữ màu con trỏ ở đây, dưới dạng số ARGB. */
    private val samsungPointerColor = TemporarySetting("system", "mouse_pointer_color")

    /** Cấp điện thẳng cho máy, ngừng sạc pin; đây là cài đặt mà Game Booster của Samsung dùng. */
    private val directPowerSetting = TemporarySetting("system", "pass_through", "1")
    @Volatile private var directPowerActive = false

    @Volatile private var options = DesktopSessionOptions()

    @Volatile private var virtualDisplay: VirtualDisplay? = null
    private var virtualOutputId: Int = -1
    @Volatile private var directOutputId: Int = -1
    private var layerWindow: SurfaceLayerWindow? = null
    private var virtualSize: Triple<Int, Int, Int>? = null
    private var pixdeskFallback: Boolean = false
    private var watcher: ScheduledExecutorService? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var inputRouter: DesktopInputRouter? = null
    private var windowOrchestrator: DesktopWindowOrchestrator? = null
    private var softKeyboardPref: Boolean? = null
    @Volatile private var ownerBinder: IBinder? = null
    private var freeformFlagsActive: Boolean = false
    private var resolvedLauncherCache: String? = null
    private var lastNote: String = ""

    private val shellContext: Context by lazy { context.createPackageContext("com.android.shell", 0) }
    private val inputInjector: DesktopInputInjector by lazy {
        DesktopInputInjector(shellContext.getSystemService(InputManager::class.java))
    }

    private val outputRotation = OutputRotation(::runShell, { displayId ->
        shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId)?.rotation
    })

    /** `true` khi ứng dụng có thể nối lại sau: lúc đó Pixdesk bị đóng chỉ kết thúc phiên DeX, không tắt bộ điều khiển. */
    @Volatile var outlivesOwner: Boolean = false

    private val ownerDeathRecipient = IBinder.DeathRecipient {
        if (outlivesOwner) {
            synchronized(this) { ownerBinder = null }
            endSession()
            exitWhenUninstalled()
        } else {
            destroy()
        }
    }

    /** Không có ứng dụng nào nối lại mà Pixdesk cũng đã bị gỡ khỏi máy thì không còn lý do để chạy. */
    private fun exitWhenUninstalled() {
        commandTimer.schedule({
            if (ownerBinder == null) {
                val installed = runCatching { shellContext.packageManager.getPackageInfo(PIXDESK_PACKAGE, 0) }.isSuccess
                if (installed) exitWhenUninstalled() else destroy()
            }
        }, 30L, TimeUnit.MINUTES)
    }

    init {
        (sessionSettings + virtualSettings + refreshSettings + directPowerSetting + pointerFill + pointerSize + samsungPointerColor).forEach { it.recover() }
    }

    private fun failMessage(e: Exception): String {
        Log.w(TAG, "Desktop IPC command failed", e)
        lastNote = describe(e)
        val place = e.stackTrace.take(6).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        log.add("LỖI: $lastNote [$place]")
        return "Lỗi: $lastNote"
    }

    private fun describe(error: Throwable): String {
        val cause = (error as? java.lang.reflect.InvocationTargetException)?.targetException ?: error
        return "${cause.javaClass.simpleName}: ${cause.message.orEmpty()}"
    }

    @Throws(Exception::class)
    fun runShell(command: Array<String>): String {
        val (exit, output) = execute(command)
        if (exit != 0 || output.contains("Exception") || output.contains("Error:")) {
            throw IllegalStateException(output.ifEmpty { "Lệnh ${command.joinToString(" ")} thất bại (mã $exit)." })
        }
        return output
    }

    /** Đọc hết đầu ra trong lúc chờ: `dumpsys` dài hơn bộ đệm của pipe nên chờ trước rồi mới đọc sẽ treo. */
    private fun execute(command: Array<String>): Pair<Int, String> {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val timeout = commandTimer.schedule({ process.destroyForcibly() }, 12L, TimeUnit.SECONDS)
        try {
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
            val exit = process.waitFor()
            if (timeout.isDone) throw IllegalStateException("Lệnh ${command.joinToString(" ")} phản hồi quá chậm.")
            return exit to output
        } finally {
            timeout.cancel(false)
            process.destroy()
        }
    }

    /** Chạy lệnh chẩn đoán: không ném lỗi và ghi lại kết quả nguyên văn. */
    private fun tryShell(vararg command: String): String {
        val result = runCatching { execute(arrayOf(*command)) }
        val text = result.fold({ it.second }, { describe(it) })
        log.add("$ ${command.joinToString(" ") { it.substringAfterLast("/bin/") }} → ${text.ifBlank { "(xong)" }.take(1_500)}")
        return text
    }

    private fun activityDump(): String =
        runCatching { execute(arrayOf("/system/bin/dumpsys", "activity", "activities")).second }.getOrDefault("")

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
        // Màn do ứng dụng chiếu khác tạo (Chromecast, SmartThings...) không thuộc ba nhóm trên.
        val display = shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId)
        if (display != null && DisplayProfile.physicalType(display) != DisplayProfile.TYPE_INTERNAL) return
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
        sessionSettings.forEach { it.apply() }
        freeformFlagsActive = true
    }

    private fun recoverDesktopFlags() {
        stopDirectPower()
        (sessionSettings + virtualSettings + refreshSettings + pointerFill + pointerSize + samsungPointerColor).forEach { it.recover() }
        freeformFlagsActive = false
    }

    private fun logEnvironment(displayId: Int) {
        log.add("— Mở DeX trên màn #$displayId · ${Build.MODEL} · One UI ${DesktopDumps.oneUiName(oneUiVersion)} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.DISPLAY}")
        runtimeProblem?.let { log.add("Không chuẩn bị được vùng nhớ chung: ${describe(it)}") }
        tryShell("/system/bin/cmd", "display", "get-displays")
        tryShell("/system/bin/cmd", "role", "get-role-holders", "android.app.role.HOME")
    }

    private fun desktopHomeOn(displayId: Int): String? =
        DesktopDumps.homeOnDisplay(activityDump(), displayId)?.takeIf(ShellDesktopProtocol::isDesktopHome)

    /** Chờ One UI tự đặt màn hình chính DeX lên [displayId]; chuỗi rỗng khi hết giờ. */
    private fun awaitDesktopHome(displayId: Int, timeoutMs: Long): String {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        do {
            desktopHomeOn(displayId)?.let { return it }
            SystemClock.sleep(300L)
        } while (SystemClock.elapsedRealtime() < deadline)
        return ""
    }

    /**
     * Xin One UI mở màn hình chính phụ theo đúng cách của Android: chỉ dùng category.
     * Bỏ qua khi máy sẽ hiện hộp chọn ứng dụng, vì hộp chọn không phải desktop.
     */
    private fun requestSecondaryHome(displayId: Int) {
        val resolved = DesktopDumps.resolvedComponent(
            tryShell(
                "/system/bin/cmd", "package", "resolve-activity", "--brief",
                "-a", ACTION_MAIN, "-c", CATEGORY_SECONDARY_HOME
            )
        )
        if (!ShellDesktopProtocol.isDesktopHome(resolved)) {
            log.add("SECONDARY_HOME trỏ tới '$resolved', không phải One UI Home, nên không gọi thủ công.")
            return
        }
        resolvedLauncherCache = resolved
        tryShell(
            "/system/bin/am", "start", "--display", displayId.toString(),
            "-a", ACTION_MAIN, "-c", CATEGORY_SECONDARY_HOME
        )
    }

    /** Chờ màn hình chính DeX tự lên, nếu không thì xin một lần rồi chờ tiếp. */
    private fun bringUpDesktopHome(displayId: Int): String {
        awaitDesktopHome(displayId, 3_000L).takeIf { it.isNotBlank() }?.let { return it }
        requestSecondaryHome(displayId)
        val home = awaitDesktopHome(displayId, 3_500L)
        if (home.isBlank()) {
            log.add("Màn #$displayId chưa có màn hình chính. Các task hiện tại:\n" + DesktopDumps.taskSummary(activityDump()).joinToString("\n"))
        }
        return home
    }

    private fun windowManager(): Any =
        Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!

    private fun setSystemDecors(displayId: Int, show: Boolean): Boolean {
        val service = windowManager()
        val api = Class.forName("android.view.IWindowManager")
        api.getMethod("setShouldShowSystemDecors", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            .invoke(service, displayId, show)
        return api.getMethod("shouldShowSystemDecors", Int::class.javaPrimitiveType).invoke(service, displayId) as Boolean
    }

    /** Màn rời mới cắm có thể từ chối trong vài giây đầu nên thử lại. */
    private fun enableSystemDecors(displayId: Int): Boolean {
        var last = ""
        repeat(8) {
            val attempt = runCatching { setSystemDecors(displayId, true) }
            if (attempt.getOrNull() == true) {
                log.add("Đã bật system decorations cho màn #$displayId.")
                return true
            }
            val error = attempt.exceptionOrNull()
            last = error?.let(::describe) ?: "One UI trả về false"
            if (error is NoSuchMethodException) {
                log.add("Bản One UI này không còn setShouldShowSystemDecors.")
                return false
            }
            SystemClock.sleep(600L)
        }
        log.add("Không bật được system decorations: $last")
        return false
    }

    /** Android 16 chỉ hiện app trên thanh tác vụ khi màn có một desk đang hoạt động. */
    private fun ensureDesk(displayId: Int) {
        val id = displayId.toString()
        fun state() = DesktopDumps.deskState(
            runCatching { execute(arrayOf("/system/bin/wm", "shell", "dump")).second }.getOrDefault(""),
            displayId
        )
        var desk = state()
        if (desk.deskId < 0) {
            tryShell("/system/bin/wm", "shell", "desktopmode", "createDesk", id)
            desk = state()
        }
        if (desk.deskId >= 0 && desk.activeDeskId < 0) {
            tryShell("/system/bin/wm", "shell", "desktopmode", "activateDesk", desk.deskId.toString(), id)
        }
        desk = state()
        log.add("Desk trên màn #$displayId: $desk")
        // Bản One UI mới ghi thông tin này theo cách khác: chép lại vài dòng ngắn để biết đường đọc.
        if (desk.deskId < 0) runCatching { execute(arrayOf("/system/bin/wm", "shell", "dump")).second }.getOrDefault("").lines()
            .filter { "deskId" in it || "Desk #" in it || "activeDesk" in it }.map { it.trim().take(160) }.take(8).takeIf { it.isNotEmpty() }?.let { log.add(it.joinToString("\n")) }
    }

    /** Việc sau khi desktop đã lên. Lỗi ở đây không làm mất desktop nên chỉ ghi nhật ký. */
    private fun onDesktopUp(display: Display) {
        runCatching { attachInputAndWindowHooks(shellContext, display) }
            .onFailure { log.add("Không gắn được chuột/cửa sổ vào desktop: ${describe(it)}") }
        if (!pixdeskFallback && Build.VERSION.SDK_INT >= 36) runCatching { ensureDesk(display.displayId) }
        runCatching {
            holdAwake()
        }.onFailure { log.add("Không giữ được màn hình sáng: ${describe(it)}") }
        applyMousePointer()
        // Samsung có thể lưu màu con trỏ ở tên khác; ghi lại để biết đường chỉnh.
        runCatching { execute(arrayOf("/system/bin/settings", "list", "system")).second }.getOrDefault("").lines()
            .filter { line -> listOf("pointer", "cursor", "mouse").any { it in line.substringBefore('=') } }
            .takeIf { it.isNotEmpty() }?.let { log.add("Cài đặt con trỏ của máy: ${it.joinToString("; ")}") }
        startTicker()
        log.add("Chuột/bàn phím đã chuyển sang desktop: ${inputRouter?.routedDeviceNames().orEmpty()}")
    }

    /** Theo cài đặt điện thoại thì không giữ gì cả: Android tự tắt màn đúng giờ và tự chờ khi ứng dụng đang phát phim. */
    private fun holdAwake() {
        // Đang tắt màn điện thoại thì phải giữ máy thức, nếu không hết giờ sáng màn hình là máy khóa và DeX mất hình.
        if (options.restMinutes < 0 && phoneMonitor == null) return releaseWakeLock()
        if (wakeLock?.isHeld == true) return
        @Suppress("DEPRECATION")
        wakeLock = shellContext.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, WAKE_TAG)
            .apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    private val isAwake: Boolean
        get() = runCatching { shellContext.getSystemService(PowerManager::class.java).isInteractive }.getOrDefault(true)

    @Volatile private var lastRemoteInputMs = 0L
    private var nextRestCheckMs = 0L

    /** Bỏ quên DeX thì cho cả máy ngủ như bình thường; người dùng đánh thức máy thì giữ sáng lại. */
    @Synchronized
    private fun checkRest() {
        if (virtualDisplay == null && directOutputId <= 0) {
            releaseWakeLock()
            return
        }
        if (options.restMinutes < 0 && phoneMonitor == null) {
            releaseWakeLock()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (!isAwake) return
        val limit = SessionRest.limitMs(if (options.restMinutes < 0) FORGOTTEN_MINUTES else options.restMinutes)
        if (limit == null) {
            holdAwake()
            return
        }
        if (wakeLock?.isHeld == true && now < nextRestCheckMs) return
        val dump = runCatching { execute(arrayOf("/system/bin/dumpsys", "power")).second }.getOrDefault("")
        val dumped = SessionRest.idleMs(dump)
        val idle = dumped?.let { if (lastRemoteInputMs > 0) minOf(it, now - lastRemoteInputMs) else it }
        // Hỏi lại đúng lúc có thể hết giờ, không hỏi liên tục cho đỡ tốn pin.
        nextRestCheckMs = now + (limit - (idle ?: 0L)).coerceIn(0L, REST_CHECK_MAX_MS)
        val playing = runCatching { shellContext.getSystemService(android.media.AudioManager::class.java).isMusicActive }.getOrDefault(true)
        if (!SessionRest.shouldRest(idle, limit, playing, SessionRest.screenHeldByApp(dump, WAKE_TAG))) {
            holdAwake()
            return
        }
        // Đã nhả từ lần trước mà chưa ai dùng lại: để máy tự tắt, không giữ sáng thêm lần nữa.
        if (wakeLock?.isHeld != true) return
        nextRestCheckMs = 0L
        log.add("Không dùng DeX ${limit / 1000} giây: cho máy nghỉ. Bấm nút nguồn để dùng tiếp.")
        runCatching { wakeLock?.release() }
        inputInjector.key(Display.DEFAULT_DISPLAY, KeyEvent.KEYCODE_SLEEP)
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.release() }
        wakeLock = null
    }

    private fun releaseInputAndWindowHooks() {
        ticker?.shutdownNow()
        ticker = null
        runCatching { inputRouter?.close() }
        inputRouter = null
        runCatching { windowOrchestrator?.close() }
        windowOrchestrator = null
        taskbarSetting?.recover()
        taskbarSetting = null
        taskbarHidden = false
    }

    @Throws(Exception::class)
    private fun attachInputAndWindowHooks(shellCtx: Context, display: Display) {
        releaseInputAndWindowHooks()
        val orch = DesktopWindowOrchestrator(::runShell, display, { isAwake }, ::isFeedApp, log::add)
        windowOrchestrator = orch
        applyTaskbarHiding(options.autoHideTaskbar, chosenNow = false)
        orch.applyOptions(options.copy(autoHideTaskbar = taskbarHidden))
        runCatching { orch.setSoftKeyboard(softKeyboardPref == true) }
        // Bật trước phần chuột: bản One UI không cho gắn chuột vẫn phải có quản lý cửa sổ.
        orch.start()

        val inputManager = shellCtx.getSystemService(InputManager::class.java)
        val router = DesktopInputRouter(inputManager, display) { hasHwKeyboard ->
            orch.onHardwareKeyboardChanged(hasHwKeyboard)
        }
        inputRouter = router
        router.start()
    }

    /** Ngoài danh sách biết sẵn, ứng dụng tự khai là mạng xã hội hoặc video cũng tính; không đụng ứng dụng hệ thống. */
    private fun isFeedApp(packageName: String): Boolean = feedApps.getOrPut(packageName) {
        AppLook.isFeedApp(packageName) || runCatching {
            val info = shellContext.packageManager.getApplicationInfo(packageName, 0)
            info.flags and ApplicationInfo.FLAG_SYSTEM == 0 &&
                (info.category == ApplicationInfo.CATEGORY_SOCIAL || info.category == ApplicationInfo.CATEGORY_VIDEO)
        }.getOrDefault(false)
    }

    private val feedApps = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun applyMousePointer() {
        val style = CursorStyle.fromId(options.cursorStyle)
        val fill = style.systemFill
        if (oneUiVersion > 0) {
            if (fill == null) samsungPointerColor.recover() else samsungPointerColor.apply(style.fill.toString())
        }
        if (Build.VERSION.SDK_INT < 35) return
        if (fill == null) pointerFill.recover() else pointerFill.apply(fill.toString())
        if (options.cursorScale == 1f) pointerSize.recover() else pointerSize.apply(options.cursorScale.coerceIn(1f, 2.5f).toString())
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
    override fun openDesktop(displayId: Int): String = try {
        requireExternalDisplay(displayId)
        activeSessionReply(displayId) ?: run {
            closeDirect()
            closePresentation(-1)
            logEnvironment(displayId)
            ensureDesktopFlagsApplied()
            when {
                oneUiVersion >= DesktopDumps.ONE_UI_MIRROR_ONLY ->
                    log.add("One UI ${DesktopDumps.oneUiName(oneUiVersion)} chỉ cho màn rời phản chiếu, dùng màn ảo.")
                queryCanHostTasks(displayId) == false ->
                    log.add("Màn #$displayId báo canHostTasks=false, dùng màn ảo.")
                else -> openDirect(displayId)
            }
            if (directOutputId == displayId) activeSessionReply(displayId)!! else openLayered(displayId)
        }
    } catch (e: Exception) {
        abandonSession(displayId, e)
    }

    @Synchronized
    override fun openVirtualDesktop(displayId: Int): String = try {
        requireExternalDisplay(displayId)
        activeSessionReply(displayId) ?: run {
            closeDirect()
            closePresentation(-1)
            logEnvironment(displayId)
            ensureDesktopFlagsApplied()
            openLayered(displayId)
        }
    } catch (e: Exception) {
        abandonSession(displayId, e)
    }

    private fun abandonSession(displayId: Int, error: Exception): String {
        closePresentation(displayId)
        if (virtualDisplay == null && directOutputId <= 0) recoverDesktopFlags()
        return failMessage(error)
    }

    private fun activeSessionReply(displayId: Int): String? {
        val top = windowOrchestrator?.currentTopComponent().orEmpty()
        val vd = virtualDisplay
        return when {
            vd != null && virtualOutputId == displayId -> virtualReply(vd, top)
            directOutputId == displayId -> "${ShellDesktopProtocol.DIRECT_OK_PREFIX}:$displayId:$top"
            else -> null
        }
    }

    private fun virtualReply(vd: VirtualDisplay, top: String): String {
        val prefix = if (pixdeskFallback) ShellDesktopProtocol.FALLBACK_OK_PREFIX else ShellDesktopProtocol.VIRTUAL_OK_PREFIX
        return "$prefix:${vd.display.displayId}:$top"
    }

    private fun physicalSize(displayId: Int): DesktopSize {
        val display = shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId)
            ?: throw IllegalStateException("Màn hình ngoài (#$displayId) đã ngắt.")
        val mode = display.mode
        return DesktopDumps.chosenSize(mode.physicalWidth, mode.physicalHeight, options.aspect, desktopLines(DesktopDumps.DEX_MAX_LINES))
    }

    private fun outputRefreshRate(displayId: Int): Float =
        shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId)?.refreshRate ?: 60f

    private fun desktopLines(automatic: Int): Int = options.lines.takeIf { it > 0 } ?: automatic

    private var raisedOutputId = -1

    /** Đưa màn rời lên tần số cao nhất mà nó khai báo ở đúng độ phân giải đang dùng, rồi kiểm tra xem có đổi thật không. */
    private fun raiseOutputRefresh(displayId: Int) {
        if (!options.highRefresh || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || isWirelessDisplay(displayId)) return
        if (thermalStatus() >= PowerManager.THERMAL_STATUS_MODERATE) {
            log.add("Máy đang nóng nên giữ tần số quét thường.")
            return
        }
        val display = shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return
        fun spec(mode: Display.Mode) = DisplayModeSpec(mode.modeId, mode.physicalWidth, mode.physicalHeight, mode.refreshRate)
        val best = DexDisplayTuning.pickHighRefreshMode(display.supportedModes.map(::spec), spec(display.mode)) ?: return
        val wanted = display.supportedModes.firstOrNull { it.modeId == best.modeId } ?: return
        runCatching {
            Display::class.java.getMethod("setUserPreferredDisplayMode", Display.Mode::class.java).invoke(display, wanted)
        }.onFailure {
            log.add("Không đổi được tần số quét: ${describe(it)}")
            return
        }
        raisedOutputId = displayId
        val deadline = SystemClock.elapsedRealtime() + 1_500L
        while (SystemClock.elapsedRealtime() < deadline && outputRefreshRate(displayId) < best.refreshRate - 1f) SystemClock.sleep(100L)
        log.add("Xin ${best.refreshRate}Hz cho màn rời, đang chạy ${outputRefreshRate(displayId)}Hz.")
    }

    private fun restoreOutputRefresh() {
        val displayId = raisedOutputId
        if (displayId <= 0) return
        raisedOutputId = -1
        runCatching {
            val display = shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return
            Display::class.java.getMethod("clearUserPreferredDisplayMode").invoke(display)
        }.onFailure { log.add("Không trả lại được tần số quét: ${describe(it)}") }
    }

    private fun thermalStatus(): Int = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) shellContext.getSystemService(PowerManager::class.java).currentThermalStatus else 0
    }.getOrDefault(0)

    private var ticker: ScheduledExecutorService? = null
    @Volatile private var coolingDown = false
    private var loggedHeat = 0

    /** Việc định kỳ của phiên: ẩn con trỏ không dùng, giảm nhịp hình khi máy nóng, cấp điện thẳng khi pin đủ. */
    private fun startTicker() {
        ticker?.shutdownNow()
        coolingDown = false
        loggedHeat = 0
        val executor = Executors.newSingleThreadScheduledExecutor()
        ticker = executor
        executor.scheduleWithFixedDelay({
            runCatching {
                synchronized(cursorLock) { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) cursor?.hideWhenIdle() }
            }
        }, 3L, 3L, TimeUnit.SECONDS)
        executor.scheduleWithFixedDelay({
            runCatching { checkPowerAndHeat() }.onFailure { Log.w(TAG, "Session ticker", it) }
        }, 5L, 30L, TimeUnit.SECONDS)
        executor.scheduleWithFixedDelay({
            runCatching { checkRest() }.onFailure { Log.w(TAG, "Rest check", it) }
        }, REST_TICK_S, REST_TICK_S, TimeUnit.SECONDS)
    }

    @Synchronized
    private fun checkPowerAndHeat() {
        val outputId = if (virtualDisplay != null) virtualOutputId else directOutputId
        if (outputId <= 0) return
        val heat = thermalStatus()
        val hot = if (coolingDown) heat >= PowerManager.THERMAL_STATUS_LIGHT else heat >= PowerManager.THERMAL_STATUS_MODERATE
        if (hot != coolingDown) {
            coolingDown = hot
            if (hot) {
                log.add("Máy nóng (mức $heat): giữ nhịp hình không quá 60Hz.")
                refreshSettings.forEach { it.apply("60.0") }
            } else {
                holdSteadyRefresh(outputId)
            }
        }
        if (heat > loggedHeat) {
            // Ghi lại thủ phạm ngay lúc nóng; xem sau thì không còn thấy.
            if (heat >= PowerManager.THERMAL_STATUS_MODERATE) {
                val busy = DesktopDumps.busiest(runCatching { execute(arrayOf("/system/bin/dumpsys", "cpuinfo")).second }.getOrDefault(""))
                log.add("Mức nóng $heat, đang dùng CPU nhiều nhất: ${busy.joinToString().ifEmpty { "không đọc được" }}.")
            }
            loggedHeat = heat
        } else if (heat == PowerManager.THERMAL_STATUS_NONE) {
            loggedHeat = heat
        }
        val threshold = options.directPowerLevel
        val reading = if (threshold > 0) {
            PowerReading.parse(runCatching { execute(arrayOf("/system/bin/dumpsys", "battery")).second }.getOrDefault(""))
        } else {
            null
        }
        val wanted = wantsDirectPower(reading, threshold, directPowerActive)
        if (wanted == directPowerActive) return
        if (wanted) {
            directPowerSetting.apply()
            directPowerActive = true
            log.add("Pin ${reading?.level}%: đã xin cấp điện thẳng, ngừng sạc pin.")
        } else {
            stopDirectPower()
        }
    }

    private fun stopDirectPower() {
        if (directPowerActive) log.add("Đã trả việc sạc pin về bình thường.")
        directPowerActive = false
        directPowerSetting.recover()
    }

    @Synchronized
    override fun setSessionOptions(options: String): String {
        val before = this.options
        val next = DesktopSessionOptions.decode(options)
        this.options = next
        val running = virtualDisplay != null || directOutputId > 0
        var notice = ""
        if (running && before.autoHideTaskbar != next.autoHideTaskbar) {
            applyTaskbarHiding(next.autoHideTaskbar, chosenNow = true)
            if (next.autoHideTaskbar && !taskbarHidden) notice = TASKBAR_NOTICE
        }
        windowOrchestrator?.applyOptions(next.copy(autoHideTaskbar = taskbarHidden))
        if (before.cursorStyle != next.cursorStyle) {
            synchronized(cursorLock) { if (cursor != null) setPointerVisible(true, cursorScale) }
        }
        if (before.restMinutes != next.restMinutes) {
            nextRestCheckMs = 0L
            if (next.restMinutes < 0) releaseWakeLock()
        }
        if (before.keepCoverOn != next.keepCoverOn && phoneMonitor != null) setPhoneScreenOff(true)
        if (next.directPowerLevel == 0 && directPowerActive) stopDirectPower()
        if (!running) return ""
        applyMousePointer()
        if (before.directPowerLevel != next.directPowerLevel && next.directPowerLevel > 0) {
            // Làm ngay thay vì chờ nhịp kiểm tra, để người dùng thấy công tắc có tác dụng.
            runCatching { checkPowerAndHeat() }
            if (!directPowerActive) notice = "Đã bật. Máy sẽ dùng điện thẳng khi đang cắm sạc và pin từ ${next.directPowerLevel}%."
        }
        val refreshNeedsReopen = before.highRefresh != next.highRefresh && applyRefreshChoice(next.highRefresh)
        val needsReopen = before.aspect != next.aspect || before.lines != next.lines || refreshNeedsReopen
        return if (needsReopen) REOPEN_NEEDED else notice
    }

    /** Đổi tần số quét ngay trên phiên đang chạy. Trả về `true` khi màn ảo phải được tạo lại mới theo kịp. */
    private fun applyRefreshChoice(high: Boolean): Boolean {
        val outputId = if (virtualDisplay != null) virtualOutputId else directOutputId
        if (high) raiseOutputRefresh(outputId) else restoreOutputRefresh()
        holdSteadyRefresh(outputId)
        if (virtualDisplay == null) return false
        // Cửa sổ của ứng dụng tự chọn tần số lúc mở; lớp hình thì chỉ màn ảo tạo ở 60 Hz mới không nhanh lên được.
        return layerWindow == null || high && DexDisplayTuning.isHighRefresh(outputRefreshRate(outputId))
    }

    /** One UI có chịu ẩn thanh tác vụ thật không; chưa chắc thì cửa sổ vẫn phải chừa chỗ cho thanh. */
    private var taskbarHidden = false
    private var taskbarSetting: TemporarySetting? = null

    private fun applyTaskbarHiding(wanted: Boolean, chosenNow: Boolean) {
        val keys = listOf("system", "global", "secure").associateWith { group ->
            runCatching { execute(arrayOf("/system/bin/settings", "list", group)).second }.getOrDefault("")
        }
        val native = keys.firstNotNullOfOrNull { (group, list) -> NativeTaskbarHide.find(group, list) }
        val seen = keys.flatMap { (group, list) -> list.lines().filter { "taskbar" in it.substringBefore('=').lowercase() }.map { "$group/$it" } }
        log.add("Tự ẩn thanh tác vụ: ${if (wanted) "bật" else "tắt"}; cài đặt của máy: ${seen.joinToString("; ").ifEmpty { "không có" }}")
        // Lúc mở DeX mà không bật ở Pixdesk thì giữ nguyên lựa chọn của người dùng trong cài đặt máy.
        if (native != null && (wanted || chosenNow)) {
            val setting = taskbarSetting ?: TemporarySetting(native.group, native.name).also { taskbarSetting = it }
            setting.apply(if (wanted) "1" else "0")
        }
        // Từ Android 12 hệ thống không còn nghe policy_control, nên chỉ cài đặt của chính One UI mới ẩn được.
        taskbarHidden = when {
            wanted -> native != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S
            chosenNow -> false
            else -> native?.value == "1"
        }
    }

    override fun inputState(): String = if (inputRouter?.routesMouse() == true) INPUT_ROUTED else ""

    private fun holdSteadyRefresh(outputId: Int) {
        val output = outputRefreshRate(outputId)
        val steady = DexDisplayTuning.steadyRefreshRate(output)
        refreshSettings.forEach { it.apply(steady.toString()) }
        log.add("Màn rời ${output}Hz, giữ nhịp hình ở ${steady}Hz trong phiên DeX.")
    }

    private fun desktopMaxLines(displayId: Int): Int =
        desktopLines(if (smoothWireless && isWirelessDisplay(displayId)) DesktopDumps.SMOOTH_MAX_LINES else DesktopDumps.DEX_MAX_LINES)

    override fun setSmoothWireless(enabled: Boolean) {
        smoothWireless = enabled
    }

    /** Khổ màn ảo theo hướng đang đặt cho màn rời: xoay 90/270 độ thì đổi chiều. */
    private fun virtualDesktopSize(displayId: Int): Pair<Int, Int> {
        val mode = shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId)?.mode
            ?: throw IllegalStateException("Màn hình ngoài (#$displayId) đã ngắt.")
        val sideways = isSideways(displayId)
        val panelWidth = if (sideways) mode.physicalHeight else mode.physicalWidth
        val panelHeight = if (sideways) mode.physicalWidth else mode.physicalHeight
        val logical = OutputLayers.readGeometry(displayId)
        // Không chỉnh được khung của màn rời thì vẽ theo đúng khung đó để ít viền đen nhất.
        val framed = logical != null && !DesktopDumps.sameShape(logical.width, logical.height, panelWidth, panelHeight)
        val width = if (framed) logical!!.width else panelWidth
        val height = if (framed) logical!!.height else panelHeight
        return DesktopDumps.chosenSize(width, height, options.aspect, desktopMaxLines(displayId)).let { it.width to it.height }
    }

    private fun isSideways(displayId: Int): Boolean {
        val rotation = shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId)?.rotation
        return rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
    }

    /** Màn rời đang bị phiên này đổi khung, để trả lại khi đóng. */
    private var resizedOutputId = -1

    /**
     * Khi khung làm việc của màn rời khác tỉ lệ tấm nền (ví dụ 4:3 trên TV 16:9), Android thêm viền đen quanh khung,
     * và desktop 16:9 đặt trong khung đó lại có thêm viền nữa. Hàm này đưa khung về đúng khổ tấm nền.
     */
    private fun ensureOutputFillsPanel(displayId: Int) {
        val display = shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return
        if (DisplayProfile.physicalType(display) != DisplayProfile.TYPE_EXTERNAL) {
            clearStaleFrame(displayId)
            return
        }
        val mode = display.mode
        val sideways = isSideways(displayId)
        val panelWidth = if (sideways) mode.physicalHeight else mode.physicalWidth
        val panelHeight = if (sideways) mode.physicalWidth else mode.physicalHeight
        fun fills(): Boolean {
            val logical = OutputLayers.readGeometry(displayId) ?: return true
            log.add("Màn #$displayId: tấm nền ${panelWidth}x$panelHeight, khung ${logical.width}x${logical.height}.")
            return DesktopDumps.sameShape(logical.width, logical.height, panelWidth, panelHeight)
        }
        if (fills()) return
        val id = displayId.toString()
        tryShell("/system/bin/wm", "size", "reset", "-d", id)
        SystemClock.sleep(400L)
        if (fills()) return
        resizedOutputId = displayId
        tryShell("/system/bin/wm", "size", "${mode.physicalWidth}x${mode.physicalHeight}", "-d", id)
        SystemClock.sleep(400L)
        if (!fills()) log.add("One UI không cho đổi khung của màn #$displayId nên có thể còn viền đen.")
    }

    /**
     * Đổi khung của TV không dây giữa lúc đang chiếu có thể làm luồng hình đứng hẳn, nên không bao giờ đặt khung mới ở đây.
     * Chỉ gỡ khung mà bản V2.10.0 có thể đã để lại cho TV này.
     */
    private fun clearStaleFrame(displayId: Int) {
        val id = displayId.toString()
        OutputLayers.readGeometry(displayId)?.let { log.add("TV không dây #$displayId: khung ${it.width}x${it.height}.") }
        if (tryShell("/system/bin/wm", "size", "-d", id).contains("Override size")) {
            tryShell("/system/bin/wm", "size", "reset", "-d", id)
            SystemClock.sleep(400L)
        }
    }

    private fun restoreOutputFrame() {
        val displayId = resizedOutputId
        if (displayId <= 0) return
        resizedOutputId = -1
        tryShell("/system/bin/wm", "size", "reset", "-d", displayId.toString())
    }

    /** Mật độ tự động cho desktop cao [shortSide] dòng trên màn rời [displayId]. */
    private fun automaticDpi(displayId: Int, shortSide: Int): Int = sharpDpi(
        DesktopDumps.desktopDpi(
            runCatching {
                runShell(arrayOf("/system/bin/settings", "get", "global", "screen_zoom_on_external_desktop_display"))
            }.getOrNull(),
            shortSide,
            wirelessTv = isWirelessDisplay(displayId)
        ) * options.uiScalePercent / 100,
        shortSide
    )

    /** Desktop vẽ nhiều hơn 1080 dòng thì tăng mật độ theo để chữ không bị nhỏ đi. */
    private fun sharpDpi(dpi: Int, shortSide: Int): Int =
        if (shortSide > DesktopDumps.DEX_MAX_LINES) dpi * shortSide / DesktopDumps.DEX_MAX_LINES else dpi

    private fun isWirelessDisplay(displayId: Int): Boolean = runCatching {
        runShell(arrayOf("/system/bin/cmd", "display", "get-displays", "--type", "WIFI", "--ids-only"))
            .split(Regex("\\s+")).contains(displayId.toString())
    }.getOrDefault(false)

    /** Đường 1: biến chính màn rời thành màn desktop. Không thành công thì trả màn rời về như cũ. */
    private fun openDirect(displayId: Int) {
        val id = displayId.toString()
        ensureOutputFillsPanel(displayId)
        raiseOutputRefresh(displayId)
        val size = physicalSize(displayId)
        directDpi = automaticDpi(displayId, minOf(size.width, size.height))
        tryShell("/system/bin/wm", "density", directDpi.toString(), "-d", id)
        val mode = shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId)?.mode
        if (mode != null && (mode.physicalWidth != size.width || mode.physicalHeight != size.height)) tryShell("/system/bin/wm", "size", "${size.width}x${size.height}", "-d", id)
        val home = if (enableSystemDecors(displayId)) {
            tryShell("/system/bin/wm", "set-display-windowing-mode", "-d", id, "0")
            bringUpDesktopHome(displayId)
        } else {
            ""
        }
        if (home.isBlank()) {
            log.add("Không mở được desktop trực tiếp trên màn #$displayId, chuyển sang màn ảo.")
            resetDirectDisplay(displayId)
            return
        }
        directOutputId = displayId
        holdSteadyRefresh(displayId)
        resolvedLauncherCache = home
        val display = shellContext.getSystemService(DisplayManager::class.java).getDisplay(displayId)
            ?: throw IllegalStateException("Màn hình ngoài (#$displayId) đã ngắt.")
        onDesktopUp(display)
        lastNote = "Desktop One UI chạy trực tiếp trên màn #$displayId ($home)."
        log.add(lastNote)
    }

    private var directDpi = 0

    private fun resetDirectDisplay(displayId: Int) {
        restoreOutputRefresh()
        val id = displayId.toString()
        runCatching { setSystemDecors(displayId, false) }
        tryShell("/system/bin/wm", "size", "reset", "-d", id)
        tryShell("/system/bin/wm", "density", "reset", "-d", id)
        tryShell("/system/bin/wm", "set-display-windowing-mode", "-d", id, "0")
    }

    /** Đường 2 với hình do tiến trình này tự vẽ lên màn rời; không tạo được lớp hình thì nhờ cửa sổ của ứng dụng. */
    private fun openLayered(displayId: Int): String {
        ensureOutputFillsPanel(displayId)
        raiseOutputRefresh(displayId)
        val (width, height) = virtualDesktopSize(displayId)
        val layer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { SurfaceLayerWindow(displayId, width, height, outputRefreshRate(displayId)) }
                .onFailure { log.add("Không tạo được lớp hình trên màn #$displayId: ${describe(it)}") }
                .getOrNull()
        } else {
            null
        } ?: return "${ShellDesktopProtocol.PRESENTATION_REQUIRED_PREFIX}:no_layer"
        layerWindow = layer
        return startVirtualDesktop(displayId, layer.surface, width, height, automaticDpi(displayId, minOf(width, height)))
    }

    @Synchronized
    override fun present(outputId: Int, surface: Surface?, width: Int, height: Int, dpi: Int): String = try {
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
            virtualSize = Triple(width, height, dpi)
            virtualReply(existing, windowOrchestrator?.currentTopComponent().orEmpty())
        } else {
            ensureDesktopFlagsApplied()
            startVirtualDesktop(outputId, surface, width, height, dpi)
        }
    } catch (e: Exception) {
        abandonSession(outputId, e)
    } finally {
        runCatching { surface?.release() }
    }

    private fun createVirtualDisplay(
        outputId: Int,
        surface: Surface,
        width: Int,
        height: Int,
        dpi: Int,
        flags: Int
    ): VirtualDisplay {
        val manager = shellContext.getSystemService(DisplayManager::class.java)
        val name = ShellDesktopProtocol.VIRTUAL_DISPLAY_NAME
        val rate = outputRefreshRate(outputId)
        // Màn ảo mặc định chỉ báo 60 Hz: xin đúng tần số của màn rời khi nó chạy nhanh hơn.
        val fast = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && DexDisplayTuning.isHighRefresh(rate)) {
            runCatching {
                manager.createVirtualDisplay(
                    VirtualDisplayConfig.Builder(name, width, height, dpi)
                        .setFlags(flags).setSurface(surface).setRequestedRefreshRate(rate).build()
                )
            }.onFailure { log.add("Không tạo được màn ảo ${rate}Hz: ${describe(it)}") }.getOrNull()
        } else {
            null
        }
        return fast ?: manager.createVirtualDisplay(name, width, height, dpi, surface, flags)
            ?: throw IllegalStateException("One UI không cấp màn ảo.")
    }

    /** Dựng màn ảo, chờ màn hình chính DeX, và chuyển sang desktop của Pixdesk nếu One UI không mở. */
    private fun startVirtualDesktop(outputId: Int, surface: Surface, width: Int, height: Int, dpi: Int): String {
        virtualSettings.forEach { it.apply() }
        holdSteadyRefresh(outputId)
        val vd = ShellDesktopProtocol.VIRTUAL_DISPLAY_FLAG_SETS.firstNotNullOfOrNull { flags ->
            runCatching { createVirtualDisplay(outputId, surface, width, height, dpi, flags) }
                .onSuccess {
                    log.add("Đã tạo màn ảo #${it.display.displayId} ${width}x$height @ ${dpi}dpi, cờ 0x${flags.toString(16)}.")
                }
                .onFailure { log.add("Màn ảo cờ 0x${flags.toString(16)} bị từ chối: ${describe(it)}") }
                .getOrNull()
        } ?: throw IllegalStateException("One UI từ chối tạo màn ảo. Xem nhật ký DeX để biết lý do.")
        virtualDisplay = vd
        virtualOutputId = outputId
        virtualSize = Triple(width, height, dpi)
        var home = bringUpDesktopHome(vd.display.displayId)
        if (home.isBlank()) {
            home = startPixdeskDesktop(vd.display.displayId)
            pixdeskFallback = true
        } else {
            resolvedLauncherCache = home
        }
        onDesktopUp(vd.display)
        startWatcher()
        lastNote = "Desktop ${if (pixdeskFallback) "dự phòng của Pixdesk" else "One UI"} chạy trên màn ảo #${vd.display.displayId} ($home)."
        log.add(lastNote)
        return virtualReply(vd, home)
    }

    /** Đường 3: desktop của chính Pixdesk, vẫn chạy độc lập với điện thoại trên màn ảo. */
    private fun startPixdeskDesktop(displayId: Int): String {
        log.add("One UI không mở màn hình chính DeX, chuyển sang desktop của Pixdesk.")
        launchPixdeskDesktop(displayId)
        repeat(20) {
            if (DesktopDumps.hasActivity(activityDump(), displayId, PIXDESK_PACKAGE)) return PIXDESK_DESKTOP
            SystemClock.sleep(200L)
        }
        throw IllegalStateException("Cả desktop One UI và desktop dự phòng đều không mở được. Hãy gửi nhật ký DeX.")
    }

    private fun launchPixdeskDesktop(displayId: Int) {
        tryShell(
            "/system/bin/am", "start", "--display", displayId.toString(), "--windowingMode", "1", "-n", PIXDESK_DESKTOP
        )
    }

    // Con trỏ có khóa riêng: di chuột không được chờ các lệnh mở/đóng DeX đang giữ khóa của dịch vụ.
    private val cursorLock = Any()
    private var cursor: OutputCursor? = null
    private var cursorScale = 1f

    override fun setPointerVisible(visible: Boolean, scale: Float): String = synchronized(cursorLock) {
        val outputId = if (virtualDisplay != null) virtualOutputId else directOutputId
        releaseCursor()
        cursorScale = scale
        when {
            !visible -> ""
            outputId <= 0 -> "One UI Desktop chưa chạy."
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> "Bản Android này chưa vẽ được con trỏ riêng."
            else -> try {
                cursor = OutputCursor(outputId, scale, CursorStyle.fromId(options.cursorStyle)).also { it.moveTo(0.5f, 0.5f, desktopContentSize()) }
                log.add("Đã hiện con trỏ trên màn #$outputId.")
                ""
            } catch (e: Exception) {
                releaseCursor()
                log.add("Không vẽ được con trỏ: ${describe(e)}")
                describe(e)
            }
        }
    }

    private fun desktopContentSize(): Pair<Int, Int>? = virtualSize?.let { it.first to it.second }

    private fun releaseCursor() = synchronized(cursorLock) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { cursor?.release() }
        cursor = null
    }

    override fun listTasks(): String =
        runCatching { DesktopTask.encode(windowOrchestrator?.appTasks().orEmpty()) }.getOrElse {
            Log.w(TAG, "Cannot list desktop tasks", it)
            ""
        }

    override fun runTaskAction(taskId: Int, action: Int): String = try {
        val wanted = DesktopTaskAction.fromCode(action) ?: throw IllegalArgumentException("Thao tác $action không hỗ trợ.")
        windowOrchestrator?.runTaskAction(taskId, wanted) ?: "One UI Desktop chưa chạy."
    } catch (e: Exception) {
        log.add("Thao tác cửa sổ $action thất bại: ${describe(e)}")
        "Không làm được: ${describe(e)}"
    }

    override fun arrangeWindows(count: Int): String = windowCommand("Chia $count cửa sổ") { it.arrange(count) }

    override fun moveWindow(taskId: Int, left: Int, top: Int, right: Int, bottom: Int): String =
        windowCommand("Dời cửa sổ") { it.move(taskId, PixelBox(left, top, right, bottom)) }

    private fun windowCommand(what: String, command: (DesktopWindowOrchestrator) -> String): String = try {
        windowOrchestrator?.let(command) ?: "One UI Desktop chưa chạy."
    } catch (e: Exception) {
        log.add("$what thất bại: ${describe(e)}")
        "Không làm được: ${describe(e)}"
    }

    private fun isPhoneLocked(): Boolean =
        runCatching { shellContext.getSystemService(KeyguardManager::class.java).isDeviceLocked }.getOrElse {
            Class.forName("android.view.IWindowManager").getMethod("isKeyguardLocked").invoke(windowManager()) as Boolean
        }

    /** Màn ảo luôn mở khóa nên phải gỡ hình khỏi màn rời khi điện thoại khóa. */
    private fun startWatcher() {
        val layer = layerWindow ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        // Không hỏi được máy có khóa hay không thì báo lỗi ngay ở đây để chuyển sang cách mở khác, không để lộ màn hình.
        isPhoneLocked()
        val executor = Executors.newSingleThreadScheduledExecutor()
        watcher = executor
        val outputId = virtualOutputId
        var checkedFrame = OutputLayers.readGeometry(outputId)
        var frameFixesLeft = 3
        executor.scheduleWithFixedDelay({
            runCatching {
                val unlocked = !isPhoneLocked()
                layer.setVisible(unlocked)
                synchronized(cursorLock) { cursor?.setVisible(unlocked) }
                if (!isAwake) return@runCatching
                // Gập, mở hoặc xoay máy có thể làm One UI đổi khung của màn rời giữa phiên.
                val frame = OutputLayers.readGeometry(outputId)
                if (frame != null && frame != checkedFrame && frameFixesLeft > 0) {
                    frameFixesLeft--
                    ensureOutputFillsPanel(outputId)
                    checkedFrame = OutputLayers.readGeometry(outputId)
                }
                layer.refreshPlacement()
            }.onFailure { Log.w(TAG, "Layer watcher", it) }
        }, 0L, 1_000L, TimeUnit.MILLISECONDS)
    }

    private fun closeLayer() {
        releaseCursor()
        watcher?.shutdown()
        runCatching { watcher?.awaitTermination(1L, TimeUnit.SECONDS) }
        watcher = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { layerWindow?.release() }
        layerWindow = null
        restoreOutputRefresh()
        restoreOutputFrame()
    }

    @Synchronized
    override fun closePresentation(outputId: Int) {
        if (virtualDisplay != null && virtualOutputId != outputId && outputId != -1) return
        if (virtualDisplay != null) {
            runCatching { setPhoneScreenOff(false) }
            releaseInputAndWindowHooks()
            releaseWakeLock()
            runCatching { virtualDisplay?.release() }
            log.add("Đã đóng màn ảo.")
        }
        virtualDisplay = null
        virtualOutputId = -1
        virtualSize = null
        pixdeskFallback = false
        closeLayer()
        if (directOutputId <= 0) recoverDesktopFlags()
    }

    private fun closeDirect() {
        val displayId = directOutputId
        if (displayId <= 0) return
        runCatching { setPhoneScreenOff(false) }
        releaseInputAndWindowHooks()
        releaseWakeLock()
        releaseCursor()
        directOutputId = -1
        resetDirectDisplay(displayId)
        log.add("Đã trả màn #$displayId về phản chiếu.")
    }

    @Synchronized
    override fun restoreDisplay(displayId: Int): String = try {
        if (directOutputId == displayId) closeDirect()
        closePresentation(displayId)
        outputRotation.restore()
        lastNote = "Đã trả màn hình #$displayId về mặc định."
        "Đã trả màn hình về mặc định của One UI."
    } catch (e: Exception) {
        failMessage(e)
    }

    @Synchronized
    override fun getSessionLog(): String {
        val header = "Pixdesk · nhật ký DeX\n${Build.MANUFACTURER} ${Build.MODEL} · One UI ${DesktopDumps.oneUiName(oneUiVersion)} " +
            "· Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.DISPLAY}"
        val tasks = DesktopDumps.taskSummary(activityDump()).joinToString("\n")
        return "$header\n\n${log.text().ifBlank { "Chưa mở DeX lần nào từ khi kết nối." }}\n\nTask hiện tại:\n$tasks"
    }

    private val panelLock = Any()
    private val panelPolicy = PhonePanelPolicy()
    @Volatile private var phoneMonitor: PhoneActivityMonitor? = null

    /**
     * Bật chế độ tự tắt màn điện thoại: màn tắt sau vài giây không chạm và sáng lại ngay khi có người chạm, bấm nút
     * nguồn hoặc gập mở máy. Không nghe được nút nguồn thì không tắt, vì khi đó không có cách nào bật lại.
     */
    @Synchronized
    override fun setPhoneScreenOff(off: Boolean): String {
        stopPhoneMonitor()
        val outputId = if (virtualDisplay != null) virtualOutputId else directOutputId
        if (!off || outputId <= 0) return ""
        val nodes = PhoneInputNode.parse(runCatching { execute(arrayOf("/system/bin/getevent", "-pl")).second }.getOrDefault(""))
        val monitor = PhoneActivityMonitor(
            nodes,
            onEvent = { onPhoneActivity(it, outputId) },
            onTick = { onPanelTick(outputId) },
            onLost = ::stopPhoneMonitor
        )
        synchronized(panelLock) {
            panelPolicy.start(SystemClock.elapsedRealtime())
            panelOffCount = 0
            panelFailure = ""
            lockReported = false
            panelReported = false
            panelWatchedAtMs = SystemClock.elapsedRealtime()
            phoneEvents.clear()
        }
        if (!monitor.start()) {
            log.add("Không nghe được nút nguồn nên không tắt màn điện thoại.")
            return "Bản One UI này không cho Pixdesk nghe nút nguồn, nên màn điện thoại được giữ sáng để bạn không bị kẹt."
        }
        phoneMonitor = monitor
        runCatching { holdAwake() }.onFailure { log.add("Không giữ được máy thức khi tắt màn: ${describe(it)}") }
        log.add("Tự tắt màn điện thoại: đang chờ ${PhonePanelPolicy.IDLE_MS / 1000} giây không chạm (${nodes.count { it.touch }} tấm cảm ứng).")
        return ""
    }

    private fun stopPhoneMonitor() {
        phoneMonitor?.stop()
        phoneMonitor = null
        synchronized(panelLock) {
            panelPolicy.start(SystemClock.elapsedRealtime())
            phonePanel.release()
        }
    }

    private fun onPanelTick(outputId: Int) = synchronized(panelLock) {
        // Rút cáp hoặc mất TV mà phiên chưa kịp đóng: trả màn điện thoại lại ngay.
        if (phoneMonitor != null && shellContext.getSystemService(DisplayManager::class.java).getDisplay(outputId) == null) {
            stopPhoneMonitor()
            return
        }
        if (phoneMonitor == null) return
        val now = SystemClock.elapsedRealtime()
        if (panelPolicy.panelOff) {
            checkPanelOff(now)
            return
        }
        if (panelOffCount == 0 && !panelReported && now - panelWatchedAtMs > PANEL_REPORT_MS) {
            panelReported = true
            log.add("Sau ${PANEL_REPORT_MS / 1000} giây màn điện thoại chưa tắt lần nào; điện thoại báo: ${phoneEvents.ifEmpty { "không có thao tác" }}.")
        }
        if (panelPolicy.onTick(now) != PhonePanelPolicy.Action.TURN_OFF) return
        turnPanelOff(outputId)
    }

    private var panelOffCount = 0
    private var panelReported = false
    private var panelWatchedAtMs = 0L
    private var nextPanelCheckMs = 0L
    private var panelChecks = 0
    private var panelOffAtMs = 0L
    private var panelFailure = ""
    private var lockReported = false
    private val phoneEvents = java.util.TreeMap<PhoneActivityMonitor.Kind, Int>()

    /** Lệnh tắt có thể được nhận mà màn vẫn sáng, hoặc hệ thống bật lại giữa chừng: nhìn lại rồi tắt bằng đường khác. */
    private fun checkPanelOff(now: Long) {
        if (now < nextPanelCheckMs) return
        val displays = shellContext.getSystemService(DisplayManager::class.java)
        // Bàn di chuột trên màn ngoài bỏ không một lúc thì cũng tắt cho mát; chạm hoặc bấm nút nguồn là sáng lại.
        if (now - panelOffAtMs > COVER_PAD_IDLE_MS) phonePanel.keepCover = false
        val lit = runCatching { phonePanel.enforce(displays) }.getOrDefault(emptyList())
        panelChecks++
        nextPanelCheckMs = now + if (panelChecks < 3) 1_000L else PANEL_CHECK_MS
        // Chỉ ghi vài lần đầu cho nhật ký khỏi đầy.
        if (panelOffCount > 2 || panelChecks > 2) return
        log.add("Màn điện thoại sau khi tắt: ${phonePanel.describe(displays)}${if (lit.isEmpty()) "" else "; đã tắt thêm bằng cách thứ hai: $lit"}.")
    }

    private fun turnPanelOff(outputId: Int) {
        // Máy đang khóa thì phải để màn sáng cho người dùng mở khóa.
        val locked = runCatching { isPhoneLocked() }.getOrDefault(true)
        if (!locked && lockReported) {
            lockReported = false
            log.add("Điện thoại đã mở khóa, thử tắt màn lại.")
        }
        val failure = if (locked) null else runCatching {
            phonePanel.turnOff(shellContext.getSystemService(DisplayManager::class.java), outputId, options.keepCoverOn)
        }.exceptionOrNull()
        if (locked || failure != null) {
            runCatching { phonePanel.release() }
            panelPolicy.onTurnOffFailed(SystemClock.elapsedRealtime())
            if (failure != null) {
                val reason = describe(failure)
                // Thử lại mỗi vài giây nhưng chỉ ghi khi lý do đổi, để không đẩy các dòng khác ra khỏi nhật ký.
                if (reason != panelFailure) log.add("Không tắt được màn điện thoại: $reason")
                panelFailure = reason
            } else if (!lockReported) {
                lockReported = true
                log.add("Điện thoại đang khóa nên chưa tắt màn.")
            }
            return
        }
        panelFailure = ""
        panelOffAtMs = SystemClock.elapsedRealtime()
        panelOffCount++
        panelChecks = 0
        nextPanelCheckMs = SystemClock.elapsedRealtime() + 700L
    }

    private fun onPhoneActivity(kind: PhoneActivityMonitor.Kind, outputId: Int) {
        val woke = synchronized(panelLock) {
            phoneEvents[kind] = (phoneEvents[kind] ?: 0) + 1
            val turnOn = panelPolicy.onActivity(
                SystemClock.elapsedRealtime(), touch = kind == PhoneActivityMonitor.Kind.TOUCH
            ) == PhonePanelPolicy.Action.TURN_ON
            if (turnOn) phonePanel.release()
            turnOn
        }
        if (kind != PhoneActivityMonitor.Kind.POWER) return
        // Nút nguồn cũng làm cả máy ngủ, kéo theo desktop: đánh thức lại, rồi màn đang sáng thì chuyển sang tắt.
        commandTimer.schedule({
            runCatching { inputInjector.key(Display.DEFAULT_DISPLAY, KeyEvent.KEYCODE_WAKEUP) }
            if (!woke) synchronized(panelLock) { if (phoneMonitor != null && panelPolicy.turnOffNow(SystemClock.elapsedRealtime())) turnPanelOff(outputId) }
        }, POWER_SETTLE_MS, TimeUnit.MILLISECONDS)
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
            vd != null && (displayId <= 0 || virtualOutputId == displayId) ->
                if (pixdeskFallback) ShellDesktopProtocol.KIND_FALLBACK else "VIRTUAL_0x20541"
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
            val size = virtualSize ?: directOutputId.takeIf { it > 0 }?.let { id ->
                runCatching { physicalSize(id).let { Triple(it.width, it.height, directDpi) } }.getOrNull()
            }
            if (size != null) {
                put("desktopWidth", size.first)
                put("desktopHeight", size.second)
                put("desktopDpi", size.third)
                put("outputHz", outputRefreshRate(if (vd != null) virtualOutputId else directOutputId).toDouble())
            }
            put("directPower", directPowerActive)
        }
        return json.toString()
    }

    @Synchronized
    override fun setDisplayScale(displayId: Int, width: Int, height: Int, dpi: Int): String {
        return try {
            val targetId = virtualDisplay?.display?.displayId ?: displayId
            if (targetId <= 0) return "Lỗi: Chưa có màn hình đích."
            val vd = virtualDisplay
            if (vd != null) {
                // Lớp hình có kích thước cố định nên chỉ đổi mật độ; dpi = 0 nghĩa là về mặc định của DeX.
                val (currentWidth, currentHeight, _) = virtualSize ?: return "Lỗi: Màn ảo chưa sẵn sàng."
                val newDpi = if (dpi > 0) {
                    minOf(currentWidth, currentHeight).let { sharpDpi(DesktopDumps.scaledDpi(dpi, it), it) }
                } else {
                    automaticDpi(virtualOutputId, minOf(currentWidth, currentHeight))
                }
                vd.resize(currentWidth, currentHeight, newDpi)
                virtualSize = Triple(currentWidth, currentHeight, newDpi)
                return "Đã áp dụng ${newDpi}dpi cho desktop."
            }
            // Khổ desktop đã chọn lúc mở (tối đa 1080 dòng) nên ở đây chỉ đổi mật độ, để icon không bị nhỏ đi trên màn 4K.
            val size = physicalSize(targetId)
            val shortSide = minOf(size.width, size.height)
            val newDpi = if (dpi > 0) sharpDpi(DesktopDumps.scaledDpi(dpi, shortSide), shortSide) else automaticDpi(targetId, shortSide)
            directDpi = newDpi
            runShell(arrayOf("/system/bin/wm", "density", newDpi.toString(), "-d", targetId.toString()))
            "Đã áp dụng ${newDpi}dpi trên màn hình #$targetId."
        } catch (e: Exception) {
            failMessage(e)
        }
    }

    @Synchronized
    override fun setOutputRotation(displayId: Int, degrees: Int): String = try {
        requireExternalDisplay(displayId)
        outputRotation.apply(displayId, degrees)
        val (width, height) = virtualDesktopSize(displayId)
        val current = virtualSize?.takeIf { layerWindow != null && virtualOutputId == displayId }
        if (current != null && (current.first != width || current.second != height)) {
            "Màn rời đã xoay. $REOPEN_NEEDED"
        } else {
            ""
        }
    } catch (e: Exception) {
        failMessage(e)
    }

    /** Màn hình đang chứa desktop: màn ảo nếu có, nếu không thì màn rời chạy trực tiếp. */
    private fun requireDesktopDisplay(): Display =
        virtualDisplay?.display
            ?: directOutputId.takeIf { it > 0 }?.let {
                shellContext.getSystemService(DisplayManager::class.java).getDisplay(it)
            }
            ?: throw IllegalStateException("One UI Desktop chưa chạy.")

    // Không @Synchronized: thao tác tay không được chờ present()/getDiagnostics() đang giữ khóa.
    private inline fun remoteCommand(block: () -> Boolean): String = try {
        if (block()) "" else "One UI không nhận thao tác điều khiển."
    } catch (e: Exception) {
        Log.w(TAG, "Remote control command failed", e)
        val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
        "Lỗi điều khiển: ${cause.message ?: cause.javaClass.simpleName}"
    }

    override fun sendPointer(kind: Int, xNorm: Float, yNorm: Float, scrollX: Float, scrollY: Float): String =
        remoteCommand {
            lastRemoteInputMs = SystemClock.uptimeMillis()
            val action = RemoteInputKind.fromCode(kind) ?: throw IllegalArgumentException("Thao tác $kind không hỗ trợ.")
            synchronized(cursorLock) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) cursor?.moveTo(xNorm, yNorm, desktopContentSize())
            }
            inputInjector.pointer(requireDesktopDisplay(), action, xNorm, yNorm, scrollX, scrollY)
        }

    override fun sendKey(keyCode: Int): String = remoteCommand {
        val displayId = requireDesktopDisplay().displayId
        if (keyCode == KeyEvent.KEYCODE_HOME) {
            if (pixdeskFallback) {
                launchPixdeskDesktop(displayId)
                true
            } else {
                inputInjector.key(displayId, keyCode)
            }
        } else {
            inputInjector.key(displayId, keyCode)
        }
    }

    private val hotspot: HotspotTethering by lazy {
        HotspotTethering(shellContext, "com.android.shell") { on ->
            runCatching { execute(arrayOf("/system/bin/cmd", "wifi", "set-wifi-enabled", if (on) "enabled" else "disabled")) }
        }
    }

    override fun setHotspot(enabled: Boolean): String = hotspot.set(enabled) ?: HOTSPOT_OK

    override fun exec(command: String): String {
        val process = ProcessBuilder("/system/bin/sh", "-c", command).redirectErrorStream(true).start()
        val timeout = commandTimer.schedule({ process.destroyForcibly() }, 30L, TimeUnit.SECONDS)
        return try {
            process.outputStream.close()
            val buffer = CharArray(EXEC_OUTPUT_LIMIT)
            var length = 0
            process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (length < buffer.size) {
                    val count = reader.read(buffer, length, buffer.size - length)
                    if (count < 0) break
                    length += count
                }
            }
            String(buffer, 0, length).trim()
        } finally {
            timeout.cancel(false)
            process.destroy()
        }
    }

    override fun sendText(text: String): String = remoteCommand {
        inputInjector.text(requireDesktopDisplay().displayId, text)
    }

    /** Lỗi của `am start` rất dài và bằng tiếng Anh: ghi vào nhật ký, chỉ đưa ra lý do người dùng hiểu được. */
    private fun launchShell(command: Array<String>): String = try {
        runShell(command)
    } catch (e: Exception) {
        log.add("Không mở được ứng dụng: ${describe(e)}")
        val closed = virtualDisplay == null && directOutputId <= 0
        throw IllegalStateException(if (closed) "DeX vừa đóng. Hãy mở lại DeX rồi thử lại." else "One UI không mở được ứng dụng này trên DeX.")
    }

    override fun launchApp(component: String, fullscreen: Boolean): String = remoteCommand {
        // Màn lái xe phủ hết desktop nhưng vẫn là cửa sổ, để ứng dụng mở từ đó không đẩy nó đi.
        val fills = options.floatingWindows && component.substringAfter('/') in DesktopWindowOrchestrator.filledScreens
        val wholeScreen = fullscreen && !fills
        if (wholeScreen) windowOrchestrator?.keepFullscreen(component.substringBefore('/'))
        val displayId = requireDesktopDisplay().displayId
        val own = component.substringAfter('/')
        val windows = windowOrchestrator?.takeIf { own in DesktopWindowOrchestrator.pixdeskScreens }
        fun start(windowingMode: String?) = launchShell(
            listOfNotNull(
                "/system/bin/am", "start",
                "--display", displayId.toString(),
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                "-f", "0x10200000",
                windowingMode?.let { "--windowingMode" }, windowingMode,
                "-n", component,
                // Báo cho màn của Pixdesk biết bộ điều khiển đang đặt chỗ cho nó, đừng tự chuyển màn.
                *(if (windows != null) arrayOf("--ez", ShellDesktopProtocol.EXTRA_PLACED_BY_DEX, "true") else emptyArray())
            ).toTypedArray()
        )
        val mode = if (wholeScreen) "1" else "5"
        if (windows == null) {
            start(mode)
            windowOrchestrator?.let { placeApp(it, component.substringBefore('/')) { start(mode) } }
            return@remoteCommand true
        }
        // Hai lần bấm liền nhau mà chạy cùng lúc thì lần sau đóng mất bản lần trước đang đặt dở.
        synchronized(ownScreenLock) { placeOwnScreen(windows, own, mode, ::start) }
        true
    }

    /**
     * Khi gập máy, One UI hay đặt ứng dụng lên màn ngoài dù đã chỉ rõ màn desktop. Có ứng dụng (như Zalo) tự đóng khi bị
     * kéo sang màn khác, hoặc mở màn chính của nó về chỗ cũ: đóng bản trên điện thoại rồi mở mới thẳng trên desktop.
     */
    private fun placeApp(windows: DesktopWindowOrchestrator, name: String, start: () -> String) {
        when (windows.land(name, 2_500L, log::add, wholePackage = true)) {
            Landing.ON_DESKTOP -> return
            Landing.PULLED_IN -> {
                // Màn chào thường mở tiếp màn chính sau một hai giây; theo dõi thêm mà không bắt người dùng chờ.
                Thread({
                    runCatching {
                        SystemClock.sleep(1_500L)
                        windows.land(name, 3_000L, log::add, wholePackage = true)
                    }
                }, "pixdesk-follow-app").apply { isDaemon = true }.start()
                return
            }
            // Chưa thấy cửa sổ nào của ứng dụng: nó mở chậm hoặc mở qua ứng dụng khác, không có gì để sửa.
            Landing.UNSEEN -> return
            Landing.CLOSED, Landing.ELSEWHERE -> Unit
        }
        log.add("$name không ở lại desktop: đóng bản trên điện thoại rồi mở mới.")
        windows.removeElsewhere(name, wholePackage = true)
        start()
        when (windows.land(name, 5_000L, log::add, wholePackage = true)) {
            Landing.CLOSED -> throw IllegalStateException("Ứng dụng tự đóng khi mở trên DeX.")
            Landing.ELSEWHERE -> {
                log.add("Cửa sổ lúc đó: ${windows.recentTasks()}")
                throw IllegalStateException("One UI giữ ứng dụng này trên điện thoại, không cho sang DeX.")
            }
            else -> Unit
        }
    }

    private val ownScreenLock = Any()

    private fun placeOwnScreen(windows: DesktopWindowOrchestrator, own: String, mode: String, start: (String?) -> String) {
        // Mỗi màn này chỉ có một bản. Bản cũ còn trên điện thoại thì One UI kéo nó lên ngay tại đó thay vì mở trên desktop.
        windows.removeElsewhere(own)
        val first = runCatching { start(mode) }
        if (first.isSuccess && windows.awaitOnDesktop(own, 4_000L, log::add)) return
        log.add("$own chưa lên desktop, thử lại: ${first.exceptionOrNull()?.let(::describe) ?: "mở nhầm màn"}")
        log.add("Cửa sổ lúc đó: ${windows.recentTasks()}")
        windows.removeElsewhere(own)
        start(null)
        if (!windows.awaitOnDesktop(own, 4_000L, log::add)) {
            windows.removeElsewhere(own)
            log.add("$own không lên được desktop #${requireDesktopDisplay().displayId}.")
            throw IllegalStateException("One UI không mở được màn này trên DeX. Hãy gửi nhật ký DeX để biết lý do.")
        }
    }

    @Synchronized
    override fun endSession() {
        runCatching { setPhoneScreenOff(false) }
        closeDirect()
        closePresentation(-1)
        // Phiên mở dở rồi hỏng cũng không được để máy thức mãi.
        releaseWakeLock()
        outputRotation.restore()
        recoverDesktopFlags()
    }

    @Synchronized
    override fun destroy() {
        endSession()
        System.exit(0)
    }

    companion object {
        private const val TAG = "Dexb2ShellService"
        /** Binder chỉ chở được dưới 1 MB; các nơi gọi vốn cũng chỉ đọc 32 KB đầu. */
        private const val EXEC_OUTPUT_LIMIT = 32 * 1024
        /** Tắt màn điện thoại mà không ai dùng thiết bị nào lâu chừng này thì vẫn cho máy nghỉ. */
        private const val FORGOTTEN_MINUTES = 30
        private const val PANEL_REPORT_MS = 60_000L
        private const val COVER_PAD_IDLE_MS = 60_000L
        private const val PANEL_CHECK_MS = 5_000L
        private const val POWER_SETTLE_MS = 600L
        private const val REST_TICK_S = 15L
        private const val REST_CHECK_MAX_MS = 60_000L
        private const val WAKE_TAG = "pixdesk:dex"
        const val REOPEN_NEEDED = "Cần mở lại DeX để đổi theo cài đặt mới."
        const val TASKBAR_NOTICE = "Hãy bật mục ẩn thanh tác vụ một lần trong Cài đặt của máy, Thiết bị đã kết nối, Samsung DeX; sau đó công tắc này mới điều khiển được."
        private const val ACTION_MAIN = "android.intent.action.MAIN"
        private const val CATEGORY_SECONDARY_HOME = "android.intent.category.SECONDARY_HOME"
        private const val PIXDESK_PACKAGE = "com.flipafk.hub"
        private const val PIXDESK_DESKTOP = "$PIXDESK_PACKAGE/com.flipafk.hub.dex.DexDesktopActivity"
        private val commandTimer = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "pixdesk-shell-timeout").apply { isDaemon = true }
        }

        /** Phiên bản One UI theo cách ghi của Samsung (8.0 = 80000), 0 nếu không đọc được. */
        private val oneUiVersion: Int by lazy {
            runCatching {
                val value = Class.forName("android.os.SystemProperties")
                    .getMethod("get", String::class.java, String::class.java)
                    .invoke(null, "ro.build.version.oneui", "0") as String
                value.trim().toInt()
            }.getOrDefault(0)
        }
    }
}
