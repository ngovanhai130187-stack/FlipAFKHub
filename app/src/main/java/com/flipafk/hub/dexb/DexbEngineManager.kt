package com.flipafk.hub.dexb

import android.app.Activity
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.widget.Toast
import com.flipafk.hub.log.AppJournal
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import com.flipafk.hub.MainActivity
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.widget.PixdeskWidgets
import com.flipafk.hub.dex.DexFreeformWindowManager
import com.flipafk.hub.model.SplitLayoutPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.chrelay.dexbpersonal2.core.ipc.DesktopTiling
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopService
import vn.chrelay.dexbpersonal2.Dexb2Container
import vn.chrelay.dexbpersonal2.core.model.AdbConnectionState
import vn.chrelay.dexbpersonal2.core.model.DisplayConnectionType
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

data class DexbScreenSummary(
    val displayId: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val refreshHz: Int,
    val isWireless: Boolean = false
) {
    val resolutionLabel: String
        get() = String.format(Locale.getDefault(), "%d × %d  ·  %d Hz", width, height, refreshHz)

    val connectionTypeLabel: String
        get() = if (isWireless) "Phản chiếu TV không dây" else "Màn hình cáp ngoài"
}

data class DexbUiState(
    val isConnected: Boolean = false,
    val isBinding: Boolean = false,
    val isBusy: Boolean = false,
    val useWirelessAdb: Boolean = true,
    val isWirelessPaired: Boolean = false,
    val isShizukuRunning: Boolean = false,
    val isShizukuGranted: Boolean = false,
    val savedConnectionPort: Int = 0,
    val sessionOutputId: Int = -1,
    /** Màn thật sự chứa desktop: màn ảo nếu có, nếu không là màn rời; -1 khi DeX chưa chạy. */
    val desktopDisplayId: Int = -1,
    val selectedDisplayId: Int = -1,
    val screens: List<DexbScreenSummary> = emptyList(),
    val softKeyboardEnabled: Boolean = false,
    val autoOpenDexEnabled: Boolean = false,
    val phoneScreenOffEnabled: Boolean = false,
    val statusMessage: String = ""
) {
    val isRunningOnSelected: Boolean
        get() = selectedDisplayId > 0 && sessionOutputId == selectedDisplayId

    val selectedScreen: DexbScreenSummary?
        get() = screens.firstOrNull { it.displayId == selectedDisplayId } ?: screens.firstOrNull()

    val stateLabel: String
        get() = when {
            isBusy -> "Đang xử lý…"
            isRunningOnSelected -> "Đang chạy"
            isConnected && screens.isNotEmpty() -> "Chỉ đang phản chiếu"
            isConnected -> "Sẵn sàng"
            else -> "Chờ thiết lập"
        }

    val setupLabel: String
        get() = when {
            isConnected -> "Sẵn sàng"
            isBinding -> "Đang kết nối"
            else -> "Chưa xong"
        }

    val backendLabel: String
        get() = if (useWirelessAdb) "ADB không dây" else "Shizuku"
}

/** Chọn màn của điện thoại để hiện phần điều khiển. */
internal object ControlScreenPolicy {
    /** Id màn cần dùng, hoặc `null` khi cả hai màn đang tắt. */
    fun pick(innerOn: Boolean, coverId: Int?): Int? = if (innerOn) Display.DEFAULT_DISPLAY else coverId
}

/**
 * Facade tương thích ngược mỏng ủy quyền 100% về **DexB Personal 2.0** (`Dexb2Container`),
 * loại bỏ hoàn toàn ngăn xếp ADB trùng lặp & đảm bảo mọi điểm gọi từ Home / Cover / Quick Tile / Accessibility
 * đều dùng chung duy nhất 1 phiên UID 2000 đã xác minh!
 */
class DexbEngineManager private constructor(val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val container: Dexb2Container = Dexb2Container.get(appContext)

    val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var exiting: Boolean = false

    @Volatile private var tileTogglePending: Boolean = false

    private val _uiState = MutableStateFlow(DexbUiState())
    val uiState: StateFlow<DexbUiState> = _uiState.asStateFlow()

    /** Bộ điều khiển UID 2000 đã kết nối và mở được DeX. */
    val isReady: Boolean get() = _uiState.value.isConnected

    private val _controlCountdown = MutableStateFlow<Int?>(null)
    /** Số giây còn lại trước khi điện thoại chuyển sang phần điều khiển; null khi không đếm. */
    val controlCountdown: StateFlow<Int?> = _controlCountdown.asStateFlow()

    private val _controlRequested = MutableStateFlow(false)
    /** `true` khi đã tới lúc mở phần điều khiển mà chưa giao diện nào nhận. */
    val controlRequested: StateFlow<Boolean> = _controlRequested.asStateFlow()

    private var countdownJob: Job? = null
    /** Các giao diện Pixdesk đang hiện: màn trong và màn ngoài có thể đổi chỗ cho nhau khi gập máy. */
    private val visibleHosts = ConcurrentHashMap.newKeySet<Any>()

    init {
        scope.launch {
            combine(
                container.dexControllerRepository.state,
                container.wirelessAdbRepository.state,
                container.shizukuRepository.state,
                container.displayRepository.state,
                container.preferencesDataStore.preferencesFlow
            ) { dex, adb, shi, disp, prefs ->
                val summaries = disp.connectedDisplays.map { info ->
                    DexbScreenSummary(
                        displayId = info.displayId,
                        name = info.name,
                        width = info.width,
                        height = info.height,
                        refreshHz = info.refreshHz,
                        isWireless = info.connectionType == DisplayConnectionType.WIRELESS_SMART_VIEW
                    )
                }
                val isReady = dex.isControllerReady
                val binding = adb.connectionState == AdbConnectionState.CONNECTING ||
                    adb.connectionState == AdbConnectionState.DISCOVERING_PORT
                val sessionOutput = if (dex.verifiedMode.isDesktopActive) dex.activeOutputDisplayId else -1
                val status = dex.statusMessage.ifBlank { adb.lastStatusMessage }

                DexbUiState(
                    isConnected = isReady,
                    isBinding = binding,
                    isBusy = dex.isBusy,
                    useWirelessAdb = prefs.preferredBackend == PrivilegeBackend.WIRELESS_ADB,
                    isWirelessPaired = adb.isPaired,
                    isShizukuRunning = shi.isBinderAlive,
                    isShizukuGranted = shi.isPermissionGranted,
                    savedConnectionPort = adb.savedManualPort,
                    sessionOutputId = sessionOutput,
                    desktopDisplayId = dex.activeVirtualDisplayId.takeIf { it > 0 && dex.isDesktopRunning } ?: sessionOutput,
                    selectedDisplayId = disp.selectedDisplayId,
                    screens = summaries,
                    softKeyboardEnabled = dex.softKeyboardEnabled,
                    autoOpenDexEnabled = prefs.autoOpenDexEnabled,
                    phoneScreenOffEnabled = dex.phoneScreenOffEnabled,
                    statusMessage = status
                )
            }.collect { next ->
                _uiState.value = next
                DexbQuickTileService.refresh(appContext)
                if (tileTogglePending && next.isConnected && next.selectedDisplayId > 0 && !next.isBusy) {
                    tileTogglePending = false
                    toggleDesktop(next.selectedDisplayId) { msg ->
                        if (msg.isNotBlank()) {
                            mainHandler.post { Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show() }
                        }
                    }
                }
            }
        }
    }

    init {
        mainHandler.post { DexDesktopControls(appContext, this).start() }
        scope.launch {
            uiState.map { it.desktopDisplayId > 0 }.distinctUntilChanged().collect { running ->
                cancelControlCountdown()
                _controlRequested.value = false
                if (!running) _needsReopen.value = false
                PixdeskWidgets.onDexRunningChanged(appContext, running)
                // Chỉ tự chiếm màn điện thoại khi người dùng đã chọn dùng nó làm bàn điều khiển.
                val settings = AppRepository(appContext).loadPixdeskSettings()
                when {
                    !running -> dismissControl()
                    settings.dexOnlyMode || settings.coverAsTouchpadOnDex -> startControlCountdown()
                }
            }
        }
    }

    private fun startControlCountdown() {
        countdownJob = scope.launch {
            try {
                for (second in CONTROL_DELAY_SECONDS downTo 1) {
                    _controlCountdown.value = second
                    delay(1_000L)
                }
                _controlRequested.value = true
                if (visibleHosts.isEmpty()) bringPixdeskToFront()
            } finally {
                _controlCountdown.value = null
            }
        }
    }

    /** Người dùng muốn ở lại màn hình hiện tại. */
    fun cancelControlCountdown() {
        countdownJob?.cancel()
        countdownJob = null
    }

    /** `true` từ lúc phần điều khiển mở tới khi người dùng đóng nó hoặc DeX dừng. */
    @Volatile var controlOpen = false
        private set

    fun onControlOpened() {
        cancelControlCountdown()
        _controlRequested.value = false
        controlOpen = true
    }

    fun onControlClosed() {
        controlOpen = false
    }

    private val _controlDismissals = MutableStateFlow(0)
    /** Tăng mỗi khi mọi giao diện phải rời phần điều khiển: bấm Home hoặc DeX đã dừng. */
    val controlDismissals: StateFlow<Int> = _controlDismissals.asStateFlow()

    fun dismissControl() {
        cancelControlCountdown()
        controlOpen = false
        _controlRequested.value = false
        _controlDismissals.update { it + 1 }
    }

    /** Có giao diện Pixdesk nào đang hiện trên điện thoại hay không. */
    val isPixdeskVisible: Boolean get() = visibleHosts.isNotEmpty()

    /** TV không hiện desktop: mở lại DeX bằng cách đưa hình còn lại. */
    fun switchOutputRoute(onDone: (String) -> Unit) {
        scope.launch {
            val message = container.dexControllerRepository.switchOutputRoute()
                .getOrElse { it.message ?: "Không mở lại được DeX." }
            mainHandler.post { onDone(message) }
        }
    }

    /** Mở phần điều khiển ngay, không chờ đếm ngược. */
    fun requestControl() {
        cancelControlCountdown()
        _controlRequested.value = true
    }

    /** Giao diện Pixdesk [host] báo đang hiện trước mặt người dùng hay không. */
    fun setControlHostVisible(host: Any, visible: Boolean) {
        if (visible) visibleHosts.add(host) else visibleHosts.remove(host)
    }

    /**
     * Đưa Pixdesk lên đúng màn người dùng đang nhìn: màn trong khi mở máy, màn ngoài khi gập.
     * Máy đang khóa hoặc tắt cả hai màn thì chờ: phần điều khiển sẽ mở lúc người dùng quay lại Pixdesk.
     */
    private suspend fun bringPixdeskToFront() {
        if (appContext.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        val displays = appContext.getSystemService(DisplayManager::class.java).displays
        val target = ControlScreenPolicy.pick(
            innerOn = displays.any { it.displayId == Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON },
            coverId = displays.firstOrNull { it.state == Display.STATE_ON && DisplayProfile.isBuiltInCoverDisplay(it) }?.displayId
        ) ?: return
        val activity = if (target == Display.DEFAULT_DISPLAY) MainActivity::class.java else CoverActivity::class.java
        val intent = Intent(appContext, activity)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(CoverActivity.EXTRA_RESET_DEFAULT, false)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(target)
        runCatching { appContext.startActivity(intent, options.toBundle()) }
        // Android có thể lặng lẽ chặn ứng dụng nền mở màn hình; bộ điều khiển thì không bị chặn.
        delay(1_200L)
        if (visibleHosts.isEmpty() && _controlRequested.value) {
            WirelessAdbEngine.execShell(
                "am start --user 0 --display $target -f 0x30000000 -n ${appContext.packageName}/${activity.name} " +
                    "--ez ${CoverActivity.EXTRA_RESET_DEFAULT} false"
            )
        }
    }

    fun screens(): Array<Display> {
        container.displayRepository.refreshDisplays()
        val dm = appContext.getSystemService(DisplayManager::class.java)
        return container.displayRepository.state.value.connectedDisplays
            .mapNotNull { dm.getDisplay(it.displayId) }
            .toTypedArray()
    }

    fun selectDisplay(displayId: Int) = container.displayRepository.selectDisplay(displayId)

    fun connect() {
        if (exiting) return
        container.tryAutoConnectPreferredBackend()
    }

    fun toggleDesktop(targetDisplayId: Int? = null, onResult: ((String) -> Unit)? = null) {
        exiting = false
        scope.launch {
            val res = container.dexControllerRepository.toggleDesktop(targetDisplayId)
            val msg = res.getOrElse { it.message ?: "Không thể bật/tắt One UI Desktop." }
            mainHandler.post { onResult?.invoke(msg) }
        }
    }

    /** Mở DeX nếu chưa chạy; khác [toggleDesktop], không bao giờ tắt phiên đang có. */
    fun ensureDesktop(displayId: Int) {
        val snap = container.dexControllerRepository.state.value
        if (snap.isBusy || (snap.isDesktopRunning && snap.activeOutputDisplayId == displayId)) return
        execute(displayId, open = true) { }
    }

    /** Mở DeX trên màn rời đang nối; [onDone] nhận kết quả hoặc lý do lỗi để hiện cho người dùng. */
    fun openDesktop(onDone: (String) -> Unit) {
        exiting = false
        scope.launch {
            val result = container.dexControllerRepository.startDesktop()
            val message = result.getOrElse { it.message ?: "Không mở được DeX." }
            mainHandler.post { onDone(message) }
        }
    }

    /**
     * Mở [component] trên desktop, tự mở DeX trước nếu chưa chạy.
     * Trả về `false` khi chưa có bộ điều khiển, để nơi gọi dùng cách mở app thông thường.
     */
    fun launchOnDesktop(displayId: Int, component: String, fullscreen: Boolean, onResult: (Result<Unit>) -> Unit): Boolean {
        val controller = container.dexControllerRepository
        if (!controller.state.value.isControllerReady) return false
        scope.launch {
            val ready = if (DexbRemote.owns(displayId)) Result.success("") else controller.startDesktop(displayId)
            val result = ready.fold(
                { controller.remoteControl { it.launchApp(component, fullscreen) } },
                { Result.failure(it) }
            )
            val name = AppJournal.screenName(component).takeIf { component.startsWith("${appContext.packageName}/") } ?: component.substringBefore('/')
            result.fold(
                { AppJournal.add(appContext, "DeX", DiagnosticSeverity.INFO, "Đã mở trên DeX", name) },
                { AppJournal.add(appContext, "DeX", DiagnosticSeverity.ERROR, "Không mở được trên DeX", "$name: ${it.message}") }
            )
            mainHandler.post { onResult(result) }
        }
        return true
    }

    fun execute(displayId: Int, open: Boolean, callback: (String) -> Unit) {
        exiting = false
        scope.launch {
            val res = if (open) {
                container.dexControllerRepository.startDesktop(displayId)
            } else {
                container.dexControllerRepository.stopDesktop(displayId)
            }
            val msg = res.getOrElse { it.message ?: "Thao tác One UI Desktop thất bại." }
            mainHandler.post { callback(msg) }
        }
    }

    fun setSoftKeyboard(enabled: Boolean, onDone: ((String) -> Unit)? = null) {
        scope.launch {
            val res = container.dexControllerRepository.setSoftKeyboard(enabled)
            mainHandler.post { onDone?.invoke(res.exceptionOrNull()?.message.orEmpty()) }
        }
    }

    fun setAutoOpenDex(enabled: Boolean) {
        scope.launch { container.preferencesDataStore.setAutoOpenDexEnabled(enabled) }
    }

    fun setPhoneScreenOff(off: Boolean, onDone: ((String) -> Unit)? = null) {
        scope.launch {
            val error = container.dexControllerRepository.setPhoneScreenOff(off).exceptionOrNull()?.message.orEmpty()
            mainHandler.post { onDone?.invoke(error) }
        }
    }

    /** Gọi sau khi đổi "DPI màn rời" hoặc "Tự động vừa màn hình" để desktop đang chạy cập nhật ngay. */
    fun reapplyDesktopScale(onDone: (String) -> Unit = {}) {
        scope.launch {
            noticeFor(container.dexControllerRepository.applySessionOptions().getOrDefault(""))
            val message = container.dexControllerRepository.reapplyDesktopScale()
            mainHandler.post { onDone(message) }
        }
    }

    private val _needsReopen = MutableStateFlow(false)
    /** Có cài đặt vừa đổi chỉ áp dụng được khi mở lại DeX. */
    val needsReopen: StateFlow<Boolean> = _needsReopen.asStateFlow()

    /** Lời nhắc của bộ điều khiển: việc phải mở lại DeX thì hiện thành nút, còn lại trả về cho nơi gọi. */
    private fun noticeFor(text: String): String {
        if (ShellDesktopService.REOPEN_NEEDED !in text) return text
        _needsReopen.value = true
        return ""
    }

    /** Đóng rồi mở lại desktop trên đúng màn đang dùng để áp dụng cài đặt mới. */
    fun reopenDesktop(onDone: (String) -> Unit) {
        scope.launch {
            val message = container.dexControllerRepository.reopenDesktop().getOrElse { it.message ?: "Không mở lại được DeX." }
            _needsReopen.value = false
            mainHandler.post { onDone(message) }
        }
    }

    /** Gọi sau khi đổi một mục trong cài đặt DeX; [onNotice] nhận lời nhắc khi phải mở lại DeX. */
    fun applySessionOptions(onNotice: (String) -> Unit = {}) {
        scope.launch {
            val notice = noticeFor(
                container.dexControllerRepository.applySessionOptions().getOrElse { "Chưa gửi được cài đặt tới DeX: ${it.message}" }
            )
            if (notice.isNotBlank()) mainHandler.post { onNotice(notice) }
        }
    }

    /** Khổ, mật độ và nhịp đang chạy thật trên desktop; chuỗi rỗng khi DeX chưa chạy. */
    val appliedSummary: Flow<String> = container.dexControllerRepository.state.map { snap ->
        val d = snap.diagnostics
        if (!snap.isDesktopRunning || d.desktopWidth <= 0) "" else
            "${d.desktopWidth}×${d.desktopHeight} · ${d.desktopDpi} dpi · ${d.outputHz.roundToInt()} Hz" +
                if (d.directPowerActive) " · đang cấp điện thẳng" else ""
    }.distinctUntilChanged()

    fun refreshApplied() {
        scope.launch { if (uiState.value.desktopDisplayId > 0) container.dexControllerRepository.refreshVerifiedState() }
    }

    /** Gọi sau khi đổi "Hướng màn rời". Nếu chưa mở desktop thì lần mở sau sẽ dùng hướng mới. */
    fun reapplyOutputRotation(onDone: (String) -> Unit) {
        scope.launch {
            val error = noticeFor(container.dexControllerRepository.reapplyOutputRotation().exceptionOrNull()?.message.orEmpty())
            mainHandler.post { onDone(error) }
        }
    }

    /** Chia các cửa sổ đang mở trên desktop theo bố cục đã chọn. */
    fun arrangeSplitLayout(layout: SplitLayoutPreset, onDone: (String) -> Unit) {
        val snap = container.dexControllerRepository.state.value
        val desktopId = if (snap.activeVirtualDisplayId > 0) snap.activeVirtualDisplayId else snap.activeOutputDisplayId
        if (!snap.isDesktopRunning || desktopId <= 0) {
            onDone("Đã chọn ${layout.label}. Mở desktop trên màn rời rồi chạm lại để xếp cửa sổ.")
            return
        }
        if (layout.windowCount > DesktopTiling.MAX_WINDOWS) {
            DexFreeformWindowManager.arrangeSplitLayoutAsync(appContext, desktopId, layout) { _, msg -> onDone(msg) }
            return
        }
        splitDesktop(layout.windowCount, onDone)
    }

    /** Chia desktop thành [count] ô (0 là thôi chia); [onDone] nhận lời nhắc, rỗng khi không có gì cần nói. */
    fun splitDesktop(count: Int, onDone: (String) -> Unit) {
        scope.launch {
            val message = withContext(Dispatchers.IO) { DexbRemote.arrange(count) }
            mainHandler.post { onDone(message) }
        }
    }

    fun requestAddQuickTile(activity: Activity) {
        container.settingsRepository.requestAddQuickSettingsTile { msg ->
            mainHandler.post { Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show() }
        }
    }

    fun endSession(exiting: Boolean) {
        if (exiting) this.exiting = true
        scope.launch {
            container.dexControllerRepository.endSession(exiting = exiting)
            if (exiting) {
                container.wirelessAdbRepository.disconnect()
            }
        }
    }

    fun requestTileToggleWhenReady() {
        exiting = false
        tileTogglePending = true
        connect()
    }

    fun changed() {
        container.displayRepository.refreshDisplays()
    }

    companion object {
        private const val CONTROL_DELAY_SECONDS = 5

        @Volatile
        private var instance: DexbEngineManager? = null

        fun get(context: Context): DexbEngineManager {
            return instance ?: synchronized(this) {
                instance ?: DexbEngineManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
