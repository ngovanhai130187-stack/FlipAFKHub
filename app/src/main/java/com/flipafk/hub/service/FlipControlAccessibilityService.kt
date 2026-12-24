package com.flipafk.hub.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.flipafk.hub.MainActivity
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.cover.CoverTaskGuard
import com.flipafk.hub.cover.SafeRollbackWatchdog
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.BankingAppCompat
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.CoverTab
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.keyboard.VietnameseTelexEngine
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.dex.DexSystemTaskbar
import com.flipafk.hub.dex.DexTaskbarActions
import com.flipafk.hub.fold.DeviceFoldMode
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.quickpanel.OneUi9QuickPanelBus
import com.flipafk.hub.quickpanel.QuickTileOrderStore
import com.flipafk.hub.quickpanel.TopPullDownOverlayHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

interface DexVirtualKeyboardConsumer {
    fun isAcceptingText(): Boolean
    fun onVirtualTextCommitted(text: String)
    fun onVirtualWordUpdated(previousLen: Int, newWord: String)
    fun onVirtualBackspace()
    fun onVirtualEnter()
}

data class InnerScreenMirrorSnapshot(
    val packageName: String,
    val appLabel: String,
    val summaryText: String,
    val actionButtons: List<String>,
    val updatedAtMs: Long
)

/**
 * Trung tâm Trợ năng Pixdesk v11.0:
 * 1. Bật/tắt Quick Settings One UI TRỰC TIẾP 3 tầng (Collapsed -> Expanded -> Page 2 + ưu tiên click icon trái thay vì mở detail)
 *    TUYỆT ĐỐI KHÔNG nhảy sang trang Cài đặt Android khi người dùng chạm nhanh!
 * 2. Thực thi THẬT khi gập Z Flip 5 qua DisplayManager.DisplayListener + onAccessibilityEvent:
 *    - Tự gắn Thanh mép trái Flex Window + Ngăn kéo App nổi (Cover Overlay Launcher) ngay trên Display #1 khi gập máy
 *    - Tự chuyển ứng dụng mở nhầm ở màn trong lúc gập máy sang Display #1 (khi bật "Tự chuyển ra màn ngoài")
 *    - Tự chuyển màn chủ Samsung Cover sang Pixdesk Cover (khi bật "Thay màn chủ Samsung bằng Pixdesk")
 * 3. Thanh Taskbar Samsung DeX cố định ở cạnh dưới màn hình rời (giữ Taskbar ngay cả khi mở Chrome/YouTube toàn màn!)
 * 4. Con trỏ Chuột DeX căn chuẩn đầu mũi tên tại (0, 0) không lệch pixel!
 */
class FlipControlAccessibilityService : AccessibilityService() {

    private lateinit var defaultWindowManager: WindowManager
    private lateinit var displayManager: DisplayManager
    private lateinit var keyguardManager: KeyguardManager
    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var cachedAppsForOverlay: List<AppItem> = emptyList()
    @Volatile private var cachedSettings: PixdeskSettings = PixdeskSettings()
    @Volatile private var cachedFoldedCoverId: Int? = null
    @Volatile private var lastRedirectedPkg: String? = null
    @Volatile private var lastRedirectMs: Long = 0L
    @Volatile private var lastHomeReplaceMs: Long = 0L
    @Volatile private var wasCoverAwakeFolded: Boolean = false
    @Volatile private var lastFoldAutoLaunchMs: Long = 0L
    @Volatile private var lastQuickTileActionMs: Long = 0L
    @Volatile private var isRunningQuickTile: Boolean = false
    @Volatile private var lastInnerMirrorRefreshMs: Long = 0L
    @Volatile private var activeBankingPackage: String? = null
    @Volatile private var bankingSafeModeEnteredMs: Long = 0L
    @Volatile private var serviceConnectedAtMs: Long = 0L
    private var lastOverlayTopologySig: String = ""
    private val debouncedOverlaySyncRunnable = Runnable { syncAllDisplayOverlays(force = false) }

    // --- Multi-Display System Mouse Cursor Overlay (0,0 tip-aligned, Choreographer VSync 60/120Hz + Continuous System Drag) ---
    private var cursorView: DeXSystemCursorView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var cursorWindowManager: WindowManager? = null
    private var cursorDisplayId: Int = Display.DEFAULT_DISPLAY
    private var cursorScreenW = 1920
    private var cursorScreenH = 1080
    @Volatile private var cursorX = 960f
    @Volatile private var cursorY = 540f
    private var pointerScale = 1.0f
    private var isMouseOverlayVisible = false
    private val cursorUpdateScheduled = AtomicBoolean(false)
    @Volatile private var isSystemDragHolding = false
    private var activeDragStroke: GestureDescription.StrokeDescription? = null
    private var lastDragX = 0f
    private var lastDragY = 0f
    private var lastDragStepMs = 0L

    private val cursorFrameCallback = Choreographer.FrameCallback {
        cursorUpdateScheduled.set(false)
        val view = cursorView ?: return@FrameCallback
        // KHÔNG GỌI wm.updateViewLayout() -> 0ms IPC, vẽ trực tiếp trên GPU 120Hz không độ trễ như chuột PC thật!
        view.setCursorPositionPx(cursorX, cursorY)
        if (isSystemDragHolding) {
            pumpSystemDragStrokeIfDue(finalRelease = false)
        }
    }

    private val cursorScheduleVsyncRunnable = Runnable {
        Choreographer.getInstance().postFrameCallback(cursorFrameCallback)
    }

    private fun scheduleCursorVsyncUpdate() {
        if (cursorUpdateScheduled.compareAndSet(false, true)) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Choreographer.getInstance().postFrameCallback(cursorFrameCallback)
            } else {
                mainHandler.post(cursorScheduleVsyncRunnable)
            }
        }
    }

    // --- One UI 9 Top-Edge Pull-Down Overlay Host (V1.1.2 — thay thế thanh vuốt ngang mép trái!) ---
    private var topPullDownHost: TopPullDownOverlayHost? = null
    private var edgePillView: View? = null
    private var edgePillWm: WindowManager? = null
    private var edgePillDisplayId: Int = Display.DEFAULT_DISPLAY
    private var coverDrawerView: View? = null
    private var coverDrawerWm: WindowManager? = null
    private var virtualNavBarView: View? = null
    private var virtualNavBarWm: WindowManager? = null
    private var virtualNavBarParams: WindowManager.LayoutParams? = null
    private var virtualNavBarDensity: Float = 1f
    private var virtualNavBarDragHandle: TextView? = null
    private val virtualNavBarButtons = mutableListOf<Pair<TextView, Float>>()
    private var virtualNavBarDisplayId: Int = Display.DEFAULT_DISPLAY
    private var virtualNavBarAppliedScale: Int = -1
    private var virtualNavBarMinSafeY: Int = 0
    private var virtualNavBarSavedY: Int = -1
    private var virtualNavBarSavedX: Int = 0
    private val pendingHideNavBarRunnable = Runnable { hideVirtualNavBarSync() }
    private val debouncedConfigSyncRunnable = Runnable { syncAllDisplayOverlays(force = true) }

    // --- Resizable Floating EN/VI Telex Virtual Keyboard Overlay (Flex & One UI 9 DeX!) ---
    private var floatingKeyboardView: View? = null
    private var floatingKeyboardWm: WindowManager? = null
    private var floatingKeyboardParams: WindowManager.LayoutParams? = null
    private var floatingKeyboardDisplayId: Int = Display.DEFAULT_DISPLAY
    private var floatingKeyboardTargetInputDisplayId: Int = Display.DEFAULT_DISPLAY
    private var floatingKeyboardAppliedPct: Int = -1
    private var floatingKeyboardScreenH: Int = 748
    private var floatingKeyboardDensity: Float = 1f
    private var floatingKeyboardIsWideDex: Boolean = false
    private val floatingKeyboardKeyViews = mutableListOf<Pair<TextView, Boolean>>()
    private var floatingKeyboardShiftState: Int = 0 // 0=off, 1=shift, 2=caps
    private var floatingKeyboardLastShiftMs: Long = 0L
    private var floatingKeyboardSymbolMode: Boolean = false
    private var floatingKeyboardViTelex: Boolean = true
    private var floatingKeyboardComposingWord: String = ""
    private var floatingKeyboardInjectedLen: Int = 0
    private var floatingKeyboardPreviewView: TextView? = null
    private var screenWakeReceiverRegistered: Boolean = false

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT) {
                DeviceFoldStateMachine.evaluateNow("screen_wake_$action")
                val defDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
                if (defDisp != null && defDisp.state == Display.STATE_ON &&
                    DeviceFoldStateMachine.state.value.mode != DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK
                ) {
                    // Màn hình trong vừa sáng/mở khóa -> gỡ sạch 100% lớp phủ ngay tức thì!
                    restoreInnerScreenImmediately()
                    return
                }
                mainHandler.postDelayed({
                    handleCoverScreenWakeOrUnlock(fromUnlock = action == Intent.ACTION_USER_PRESENT)
                }, 140L)
            }
        }
    }

    @Volatile private var quickTileAllowRetap: Boolean = true
    private var dexSystemTaskbar: DexSystemTaskbar? = null

    // --- Persistent Samsung DeX Taskbar Overlay on External Display (CHỈ hiện khi App full-screen che DexPcPresentation!) ---
    private var dexTaskbarView: View? = null
    private var dexTaskbarWm: WindowManager? = null
    private var dexTaskbarDisplayId: Int = Display.DEFAULT_DISPLAY
    private var dexTaskbarAppliedScale: Int = -1
    private var dexTaskbarClockView: TextView? = null
    private val dexTaskbarClockRunnable = object : Runnable {
        override fun run() {
            dexTaskbarClockView?.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            if (dexTaskbarView != null) {
                mainHandler.postDelayed(this, 30_000L)
            }
        }
    }

    // --- Inner Screen Touch Blocker Overlay ---
    private var innerLockView: View? = null
    private var innerLockOwnedByDeadMode: Boolean = false

    // --- Full Cover OS Emergency Hardware Volume Keys (V1.1.3: thêm giữ Vol- >= 800ms giải cứu treo ANR!) ---
    private var lastVolDownTapMs: Long = 0L
    private var volDownTapCount: Int = 0
    private var volDownDownAtMs: Long = 0L
    private var volDownLongFired: Boolean = false
    private val volDownLongRunnable = Runnable {
        if (volDownDownAtMs > 0L && !volDownLongFired) {
            volDownLongFired = true
            emergencyResetCoverDisplayAndHome()
        }
    }
    private var lastVolUpTapMs: Long = 0L
    private var volUpTapCount: Int = 0
    private var volUpDownAtMs: Long = 0L
    private var volUpLongFired: Boolean = false
    private val volUpLongRunnable = Runnable {
        if (volUpDownAtMs > 0L && !volUpLongFired) {
            volUpLongFired = true
            triggerEmergencyAlilyVoiceFromHardwareKey()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            DeviceFoldStateMachine.evaluateNow("a11y_added_$displayId")
            scheduleOverlaySync(force = true)
        }
        override fun onDisplayRemoved(displayId: Int) {
            DeviceFoldStateMachine.evaluateNow("a11y_removed_$displayId")
            scheduleOverlaySync(force = true)
        }
        override fun onDisplayChanged(displayId: Int) {
            if (isMouseOverlayVisible && displayId == cursorDisplayId) {
                refreshCursorDisplayMetrics(cursorDisplayId)
            }
            // KHÔNG BAO GIỜ trì hoãn 260ms khi màn hình trong (Display #0) vừa bật sáng (mở gập máy)!
            val defDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val innerNowOn = defDisp != null && defDisp.state == Display.STATE_ON
            if (displayId == Display.DEFAULT_DISPLAY && innerNowOn) {
                DeviceFoldStateMachine.evaluateNow("a11y_inner_awake")
                if (DeviceFoldStateMachine.state.value.mode == DeviceFoldMode.UNFOLDED_NORMAL) {
                    restoreInnerScreenImmediately()
                }
                syncAllDisplayOverlays(force = true)
                return
            }
            scheduleOverlaySync(force = false)
        }
    }

    private val restoreInnerCallback: () -> Unit = { restoreInnerScreenImmediately() }

    /**
     * KHÔI PHỤC 100% MÀN HÌNH TRONG NGAY TỨC THÌ (< 50ms) KHI MỞ GẬP Z FLIP 5:
     * - Gỡ sạch toàn bộ lớp phủ (innerLockView, TopPullDown, Drawer, Bàn phím phủ màn ngoài, Con trỏ màn trong)
     * - Trả quyền chạm, tiêu điểm và phím cứng về trạng thái bình thường của hệ thống!
     */
    private fun restoreInnerScreenImmediately() {
        if (DeviceFoldStateMachine.state.value.mode == DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK) return
        val action = Runnable {
            mainHandler.removeCallbacks(debouncedOverlaySyncRunnable)
            mainHandler.removeCallbacks(debouncedConfigSyncRunnable)
            mainHandler.removeCallbacks(pendingHideNavBarRunnable)
            mainHandler.removeCallbacks(volDownLongRunnable)
            mainHandler.removeCallbacks(volUpLongRunnable)
            volDownDownAtMs = 0L
            volUpDownAtMs = 0L
            cachedFoldedCoverId = null
            wasCoverAwakeFolded = false

            // 1. Gỡ sạch 100% lớp khóa cảm ứng màn trong (nếu có!)
            innerLockOwnedByDeadMode = false
            innerLockView?.let { runCatching { defaultWindowManager.removeViewImmediate(it) } }
            innerLockView = null
            val curSettings = AppRepository.settingsFlow.value
            if (curSettings.innerTouchLocked) {
                appRepository.savePixdeskSettings(curSettings.copy(innerTouchLocked = false))
                cachedSettings = AppRepository.settingsFlow.value
            }

            // 2. Gỡ sạch ĐỒNG BỘ 100% vùng kéo cạnh trên, bảng kéo xuống & ngăn kéo màn ngoài
            OneUi9QuickPanelBus.collapseActiveCoverPanel()
            topPullDownHost?.detachNowSync()
            edgePillView?.let { v -> runCatching { edgePillWm?.removeViewImmediate(v) } }
            edgePillView = null
            edgePillWm = null
            _flexEdgePillActiveFlow.value = false
            hideCoverDrawerSync()

            // 3. Gỡ sạch thanh điều hướng ảo, bàn phím phủ, con trỏ & taskbar nếu có trên màn trong (#0)
            //    để màn hình trong + thanh tác vụ One UI hoạt động bình thường 100% khi mở gập!
            if (virtualNavBarView != null) {
                hideVirtualNavBarSync()
            }
            if (floatingKeyboardView != null) {
                hideFloatingKeyboardSync()
            }
            if (isMouseOverlayVisible && cursorDisplayId == Display.DEFAULT_DISPLAY) {
                hideMouseCursorSync()
            }
            if (dexTaskbarView != null && dexTaskbarDisplayId == Display.DEFAULT_DISPLAY) {
                hideDexTaskbarSync()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.postAtFrontOfQueue(action)
        }
    }

    private fun scheduleOverlaySync(force: Boolean) {
        mainHandler.removeCallbacks(debouncedOverlaySyncRunnable)
        if (force) {
            syncAllDisplayOverlays(force = true)
        } else {
            // Bỏ qua bão sự kiện LTPO 24Hz↔120Hz của Z Flip 5 -> giảm mạnh CPU, chống giật lag & nóng máy!
            mainHandler.postDelayed(debouncedOverlaySyncRunnable, 260L)
        }
    }

    private fun tryAutoClickPlayStoreInstallButton() {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val targetNode = findPlayStoreInstallNode(root) ?: return
        val clicked = runCatching {
            var cur: AccessibilityNodeInfo? = targetNode
            var ok = false
            var depth = 0
            while (cur != null && depth < 5) {
                if (cur.isClickable && cur.isEnabled) {
                    ok = cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (ok) break
                }
                cur = cur.parent
                depth++
            }
            ok
        }.getOrDefault(false)
        if (clicked) {
            com.flipafk.hub.dex.DexPlayStoreManager.markAutoClickFired()
        }
    }

    private fun findPlayStoreInstallNode(node: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (node == null || depth > 14) return null
        val txt = node.text?.toString()
        val desc = node.contentDescription?.toString()
        if (node.isEnabled && (
                com.flipafk.hub.dex.DexPlayStoreManager.isOfficialPlayStoreInstallButtonLabel(txt) ||
                    com.flipafk.hub.dex.DexPlayStoreManager.isOfficialPlayStoreInstallButtonLabel(desc)
                )
        ) {
            return node
        }
        val count = node.childCount
        for (i in 0 until count) {
            val hit = findPlayStoreInstallNode(node.getChild(i), depth + 1)
            if (hit != null) return hit
        }
        return null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        defaultWindowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        appRepository = AppRepository(applicationContext)
        cachedSettings = appRepository.loadPixdeskSettings()
        quickActions = QuickActionsController(applicationContext)
        QuickTileOrderStore.init(applicationContext)
        DeviceFoldStateMachine.start(applicationContext)
        DeviceFoldStateMachine.registerRestoreInnerCallback(restoreInnerCallback)
        topPullDownHost = TopPullDownOverlayHost(
            hostContext = this,
            appRepository = appRepository,
            quickActions = quickActions,
            onRequestCoverHome = { cId -> launchCoverWorkspaceOnDisplay(cId, resetToDefault = true) },
            onRequestAlilyVoice = { cId ->
                CoverSessionStore.triggerEmergencyAlilyVoice()
                launchCoverWorkspaceOnDisplay(cId, resetToDefault = false)
            },
            onRequestDexLaunch = {
                val showIntent = Intent(this, CoverWorkspaceService::class.java)
                    .setAction(CoverWorkspaceService.ACTION_SHOW_DEX_PRESENTATION)
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(showIntent)
                    else startService(showIntent)
                }
            }
        )
        refreshCursorDisplayMetrics(Display.DEFAULT_DISPLAY)
        serviceConnectedAtMs = System.currentTimeMillis()
        instanceRef = WeakReference(this)
        AccessibilityGuardManager.onServiceConnectedClearSuspend(applicationContext)

        displayManager.registerDisplayListener(displayListener, mainHandler)
        if (!screenWakeReceiverRegistered) {
            val wakeFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(screenWakeReceiver, wakeFilter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    registerReceiver(screenWakeReceiver, wakeFilter)
                }
                screenWakeReceiverRegistered = true
            }
        }
        preloadAppsAsync()
        syncAllDisplayOverlays(force = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkgEarly = event.packageName?.toString().orEmpty()
        // Trợ lý tự động bấm "Cài đặt" trên CH Play (CHỈ chạy trong 60s khi người dùng vừa chọn tải app từ Kho CH Play DeX -> 0% tốn tài nguyên lúc bình thường!)
        if (pkgEarly == com.flipafk.hub.dex.DexPlayStoreManager.PLAY_STORE_PACKAGE &&
            com.flipafk.hub.dex.DexPlayStoreManager.hasActiveAutoClickWindow()
        ) {
            tryAutoClickPlayStoreInstallButton()
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        // Siêu nhẹ 0.001ms: nếu máy đang MỞ GẬP BÌNH THƯỜNG (UNFOLDED_NORMAL) -> TUYỆT ĐỐI không can thiệp màn hình trong!
        val foldMode = DeviceFoldStateMachine.state.value.mode
        if (foldMode == DeviceFoldMode.UNFOLDED_NORMAL || foldMode == DeviceFoldMode.DEX_EXTERNAL_ACTIVE) return
        val settings = cachedSettings
        if (!settings.pixdeskEnabled) return
        val coverId = cachedFoldedCoverId ?: if (foldMode == DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK && settings.deadInnerScreenLockEnabled) {
            findAnyBuiltInCoverDisplayId()
        } else {
            null
        } ?: return

        val now = System.currentTimeMillis()
        // Nếu đang thao tác bật/tắt Quick Tile hoặc màn hình đang khóa PIN -> TUYỆT ĐỐI không tranh giành cửa sổ!
        if (isRunningQuickTile || (now - lastQuickTileActionMs < 2600L)) return
        if (keyguardManager.isKeyguardLocked) return

        val pkg = event.packageName?.toString().orEmpty()
        val clsName = event.className?.toString().orEmpty()
        // Tự ẩn ngay bảng Quick Panel khi có cuộc gọi đến toàn màn hình -> không bao giờ che nút Nghe / Từ chối!
        if (pkg.contains("incallui", ignoreCase = true) ||
            pkg.contains("telecom", ignoreCase = true) ||
            clsName.contains("InCall", ignoreCase = true)
        ) {
            topPullDownHost?.collapseAll()
            return
        }
        val eventDisplayId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { event.source?.window?.displayId }.getOrNull()
        } else {
            null
        }

        // CHẾ ĐỘ BẢO VỆ TRỢ NĂNG TỰ ĐỘNG (V1.0.8):
        // - Khi phát hiện bất kỳ ứng dụng Ngân hàng / Ví điện tử / VNeID / Game Anti-Cheat ->
        //   Nếu mở nhầm ở màn trong khi đang gập máy thì chuyển ra màn ngoài TRƯỚC, sau đó ẩn lớp phủ & tạm ẩn sạch Trợ năng (tự bật lại khi thoát)!
        if (settings.bankingSafeModeEnabled && AccessibilityGuardManager.shouldProtectPackage(this, pkg)) {
            if (eventDisplayId == Display.DEFAULT_DISPLAY && settings.autoMoveToCoverEnabled &&
                (pkg != lastRedirectedPkg || (now - lastRedirectMs) > 3500L)
            ) {
                lastRedirectedPkg = pkg
                lastRedirectMs = now
                mainHandler.post {
                    CoverAppLauncher.launchAppDetailed(
                        context = this,
                        packageName = pkg,
                        targetDisplayId = coverId,
                        placement = DexWindowPlacement.FULLSCREEN
                    )
                }
            }
            enterBankingSafeModeInternal(pkg)
            if (AccessibilityGuardManager.canAutoToggleAccessibility(this)) {
                AccessibilityGuardManager.suspendImmediatelyForDetectedBlock(this, pkg)
            }
            return
        }

        // Tự động phát hiện BẤT KỲ app người dùng nào (tuyệt đối bỏ qua Cài đặt / hệ thống và 6 giây đầu sau khi vừa bật Trợ năng!)
        // đang bật thông báo chặn đòi tắt Trợ năng -> tự học gói app đó & tạm ẩn Trợ năng an toàn!
        if (settings.bankingSafeModeEnabled &&
            (now - serviceConnectedAtMs) > 6_000L &&
            pkg.isNotBlank() &&
            pkg != packageName &&
            !isSystemUiOrLauncher(pkg) &&
            !BankingAppCompat.isSystemOrSettingsPackage(pkg)
        ) {
            val eventTextJoined = event.text?.joinToString(" ").orEmpty()
            if (BankingAppCompat.looksLikeAccessibilityBlockWarning(eventTextJoined)) {
                AccessibilityGuardManager.suspendImmediatelyForDetectedBlock(this, pkg)
                return
            }
        }

        if (activeBankingPackage != null) {
            val isNeutralSystemPkg = pkg.isBlank() ||
                pkg == "com.android.systemui" ||
                pkg == "com.samsung.android.biometrics.app.setting" ||
                pkg == "com.android.packageinstaller" ||
                pkg == "com.google.android.permissioncontroller" ||
                pkg == "com.samsung.android.honeyboard" ||
                pkg == "com.google.android.inputmethod.latin"
            if (!isNeutralSystemPkg && (pkg == packageName || (now - bankingSafeModeEnteredMs) > 1200L)) {
                exitBankingSafeModeInternal()
            } else {
                return
            }
        }

        if (pkg == packageName) {
            // CHỐNG CHUYỂN CẢNH LẮC LƯ V1.2.2: chỉ đánh dấu Pixdesk đang ở tiền cảnh nếu không đang trong cửa sổ mở app!
            val msSinceJustLaunched = now - CoverSessionStore.state.value.lastCoverUserAppLaunchMs
            if (msSinceJustLaunched > 5_500L) {
                CoverSessionStore.markPixdeskCoverActive()
            }
            return
        }

        // Nếu đang mở Quick Panel / Bảng âm lượng / Thông báo trên màn ngoài thì giữ nguyên, không đè Pixdesk lên!
        if (isTransientSystemOverlay(pkg, clsName)) return

        // Nếu sự kiện đến từ một ứng dụng người dùng thực đang chạy trên màn ngoài -> đánh dấu đang dùng app, TUYỆT ĐỐI không cướp lại về Pixdesk!
        if (pkg.isNotBlank() && !isSystemUiOrLauncher(pkg) && (eventDisplayId == null || eventDisplayId == coverId)) {
            CoverSessionStore.markCoverUserAppActive(pkg)
        }

        // 1. THAY THẾ HOÀN TOÀN MÀN HÌNH MẶC ĐỊNH GOOD LOCK / SAMSUNG COVER HOME (KHÔNG NHẢY QUA NHẢY LẠI / KHÔNG LẮC LƯ!):
        // - Bỏ qua sự kiện đến từ màn trong (Display 0)
        // - Bỏ qua trong 6.5 giây ngay sau khi người dùng vừa bấm mở một ứng dụng trên màn ngoài
        // - Chờ 280ms xác minh lại topPackage trên màn ngoài để KHÔNG BAO GIỜ chặn khung hình chuyển cảnh khi đang mở app!
        val eventIsFromInnerDisplay = eventDisplayId == Display.DEFAULT_DISPLAY
        val activeCoverPkg = if (pkg.isNotBlank() && !eventIsFromInnerDisplay) pkg else detectTopPackageOnDisplay(coverId)
        if (activeCoverPkg == packageName) return
        val msSinceAppLaunch = now - CoverSessionStore.state.value.lastCoverUserAppLaunchMs
        if (!eventIsFromInnerDisplay &&
            msSinceAppLaunch > 6_500L &&
            settings.replaceSamsungCoverHome &&
            isSamsungOrGoodLockCoverHome(activeCoverPkg, clsName)
        ) {
            if (now - lastHomeReplaceMs > 1_100L) {
                lastHomeReplaceMs = now
                mainHandler.postDelayed({
                    val stillMsSinceLaunch = System.currentTimeMillis() - CoverSessionStore.state.value.lastCoverUserAppLaunchMs
                    if (!isRunningQuickTile && !keyguardManager.isKeyguardLocked && stillMsSinceLaunch > 6_500L) {
                        val topNow = detectTopPackageOnDisplay(coverId)
                        // CHỈ thay thế nếu topNow thực sự là màn hình chủ Samsung / Good Lock (không phải app người dùng đang mở!)
                        if (topNow.isNotBlank() && topNow != packageName && isSamsungOrGoodLockCoverHome(topNow, clsName)) {
                            launchCoverWorkspaceOnDisplay(coverId, resetToDefault = false)
                        }
                    }
                }, 280L)
            }
            return
        }

        // 2. BẮT & PHÁ CHẶN "MỞ ĐIỆN THOẠI ĐỂ TIẾP TỤC" + ĐỒNG BỘ MÀN TRONG ẢO KHI ĐANG GẬP MÁY!
        val eventTextJoinedForUnfold = event.text?.joinToString(" ").orEmpty().lowercase()
        val looksLikeUnfoldPrompt = eventTextJoinedForUnfold.contains("mở điện thoại") ||
            eventTextJoinedForUnfold.contains("mở máy để tiếp tục") ||
            eventTextJoinedForUnfold.contains("open phone to continue") ||
            eventTextJoinedForUnfold.contains("unfold your phone") ||
            eventTextJoinedForUnfold.contains("unfold phone")
        if (looksLikeUnfoldPrompt && !eventIsFromInnerDisplay) {
            val pendingPkg = CoverSessionStore.state.value.lastCoverUserAppPkg
            if (!pendingPkg.isNullOrBlank() && pendingPkg != packageName && (now - lastRedirectMs) > 2500L) {
                lastRedirectedPkg = pendingPkg
                lastRedirectMs = now
                mainHandler.post {
                    CoverAppLauncher.launchAppDetailed(
                        context = this,
                        packageName = pendingPkg,
                        targetDisplayId = coverId,
                        placement = DexWindowPlacement.FULLSCREEN
                    )
                }
            }
        }

        // Tự chuyển app/hộp thoại mở vào màn trong lúc gập máy ra màn ngoài Flex Window & cập nhật ảnh chụp Màn trong ảo (có chống treo ANR)!
        if (eventDisplayId == Display.DEFAULT_DISPLAY) {
            if (now - lastInnerMirrorRefreshMs > 900L) {
                lastInnerMirrorRefreshMs = now
                serviceScope.launch { refreshInnerScreenMirrorSnapshot() }
            }
        }
        // Không tự mở đè lại app nếu vừa bấm khởi chạy trong 2.5s gần đây -> chống hiệu ứng mở app nhảy 2 lần / giật lắc!
        if (pkg.isNotBlank() && msSinceAppLaunch > 2_500L && (settings.autoMoveToCoverEnabled || settings.deadInnerScreenLockEnabled) && !isSystemUiOrLauncher(pkg)) {
            val allowedOnCover = settings.coverAllowedPackages.isEmpty() || pkg in settings.coverAllowedPackages
            if (allowedOnCover && eventDisplayId == Display.DEFAULT_DISPLAY) {
                if (!CoverTaskGuard.shouldDebounceEvent("redirect:$coverId:$pkg", 300L) &&
                    (pkg != lastRedirectedPkg || (now - lastRedirectMs) > 4500L)
                ) {
                    lastRedirectedPkg = pkg
                    lastRedirectMs = now
                    mainHandler.post {
                        CoverAppLauncher.launchAppDetailed(
                            context = this,
                            packageName = pkg,
                            targetDisplayId = coverId,
                            placement = DexWindowPlacement.FULLSCREEN
                        )
                    }
                }
            }
        }
    }

    private fun refreshInnerScreenMirrorSnapshot() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val wins = windowsOnAllDisplays.get(Display.DEFAULT_DISPLAY)
            if (wins.isNullOrEmpty()) {
                _innerScreenMirrorFlow.value = null
                return
            }
            val topWin = wins.firstOrNull { w ->
                val p = w.root?.packageName?.toString().orEmpty()
                p.isNotBlank() && p != packageName && !isSystemUiOrLauncher(p)
            } ?: wins.firstOrNull { w ->
                val p = w.root?.packageName?.toString().orEmpty()
                p.isNotBlank() && p != packageName && (p.contains("permission") || p.contains("installer") || p.contains("biometrics") || p.contains("settings"))
            }
            val rootNode = topWin?.root
            if (rootNode == null) {
                _innerScreenMirrorFlow.value = null
                return
            }
            val innerPkg = rootNode.packageName?.toString().orEmpty()
            val label = runCatching {
                val ai = packageManager.getApplicationInfo(innerPkg, 0)
                packageManager.getApplicationLabel(ai).toString()
            }.getOrDefault(innerPkg.substringAfterLast('.'))

            val texts = LinkedHashSet<String>()
            val buttons = LinkedHashSet<String>()
            fun walk(node: android.view.accessibility.AccessibilityNodeInfo?, depth: Int) {
                if (node == null || depth > 8 || (texts.size >= 4 && buttons.size >= 6)) return
                val t = node.text?.toString()?.trim().orEmpty()
                val cd = node.contentDescription?.toString()?.trim().orEmpty()
                val caption = t.ifBlank { cd }
                if (caption.isNotBlank() && caption.length <= 48) {
                    if (node.isClickable && caption.length <= 24) {
                        buttons.add(caption)
                    } else if (texts.size < 4) {
                        texts.add(caption)
                    }
                }
                for (i in 0 until node.childCount) {
                    walk(node.getChild(i), depth + 1)
                }
            }
            walk(rootNode, 0)
            _innerScreenMirrorFlow.value = InnerScreenMirrorSnapshot(
                packageName = innerPkg,
                appLabel = label,
                summaryText = texts.take(2).joinToString(" · "),
                actionButtons = buttons.take(5),
                updatedAtMs = System.currentTimeMillis()
            )
        }
    }

    private fun clickInnerDisplayButtonInternal(buttonLabel: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || buttonLabel.isBlank()) return false
        return runCatching {
            val wins = windowsOnAllDisplays.get(Display.DEFAULT_DISPLAY) ?: return false
            for (w in wins) {
                val root = w.root ?: continue
                val matches = root.findAccessibilityNodeInfosByText(buttonLabel)
                for (m in matches) {
                    var target: android.view.accessibility.AccessibilityNodeInfo? = m
                    var hops = 0
                    while (target != null && !target.isClickable && hops < 4) {
                        target = target.parent
                        hops++
                    }
                    if (target != null && target.isClickable) {
                        val ok = target.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                        if (ok) {
                            mainHandler.postDelayed({ refreshInnerScreenMirrorSnapshot() }, 350L)
                            return true
                        }
                    }
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun detectTopPackageOnDisplay(displayId: Int): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val wins = windowsOnAllDisplays.get(displayId) ?: return ""
                val top = wins.firstOrNull { w ->
                    w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                        w.root?.packageName != null
                } ?: wins.firstOrNull { it.root?.packageName != null }
                return top?.root?.packageName?.toString().orEmpty()
            }
        }
        return ""
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return super.onKeyEvent(null)
        val settings = cachedSettings
        if (!settings.pixdeskEnabled || !settings.emergencyHardwareKeysEnabled) {
            return super.onKeyEvent(event)
        }
        if (keyguardManager.isKeyguardLocked) {
            return super.onKeyEvent(event)
        }
        // Khi mở gập màn trong bình thường -> TUYỆT ĐỐI trả nguyên sự kiện phím âm lượng về hệ thống Android!
        val foldMode = DeviceFoldStateMachine.state.value.mode
        if (foldMode == DeviceFoldMode.UNFOLDED_NORMAL || foldMode == DeviceFoldMode.DEX_EXTERNAL_ACTIVE) {
            return super.onKeyEvent(event)
        }
        val coverActiveOrDeadLock = cachedFoldedCoverId != null ||
            (foldMode == DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK && settings.deadInnerScreenLockEnabled)
        if (!coverActiveOrDeadLock) {
            return super.onKeyEvent(event)
        }

        val now = System.currentTimeMillis()
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    volDownDownAtMs = now
                    volDownLongFired = false
                    mainHandler.removeCallbacks(volDownLongRunnable)
                    mainHandler.postDelayed(volDownLongRunnable, 800L)

                    if (now - lastVolDownTapMs < 420L) {
                        volDownTapCount += 1
                    } else {
                        volDownTapCount = 1
                    }
                    lastVolDownTapMs = now
                    if (volDownTapCount >= 2) {
                        volDownTapCount = 0
                        mainHandler.removeCallbacks(volDownLongRunnable)
                        volDownDownAtMs = 0L
                        bringCoverHomeEmergency()
                        return true
                    }
                } else if (event.action == KeyEvent.ACTION_UP) {
                    mainHandler.removeCallbacks(volDownLongRunnable)
                    val firedLong = volDownLongFired
                    volDownDownAtMs = 0L
                    volDownLongFired = false
                    if (firedLong) return true
                }
            }
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    volUpDownAtMs = now
                    volUpLongFired = false
                    mainHandler.removeCallbacks(volUpLongRunnable)
                    mainHandler.postDelayed(volUpLongRunnable, 750L)

                    if (now - lastVolUpTapMs < 420L) {
                        volUpTapCount += 1
                    } else {
                        volUpTapCount = 1
                    }
                    lastVolUpTapMs = now
                    if (volUpTapCount >= 3) {
                        volUpTapCount = 0
                        mainHandler.removeCallbacks(volUpLongRunnable)
                        volUpDownAtMs = 0L
                        emergencyResetCoverDisplayAndHome()
                        return true
                    }
                } else if (event.action == KeyEvent.ACTION_UP) {
                    mainHandler.removeCallbacks(volUpLongRunnable)
                    val firedLong = volUpLongFired
                    volUpDownAtMs = 0L
                    volUpLongFired = false
                    if (firedLong) return true
                }
            }
        }
        return super.onKeyEvent(event)
    }

    private fun findAnyBuiltInCoverDisplayId(): Int? {
        return findActiveCoverDisplay()?.displayId
            ?: displayManager.displays.firstOrNull { DisplayProfile.isBuiltInCoverDisplay(it) }?.displayId
    }

    private fun bringCoverHomeEmergency() {
        val coverId = findAnyBuiltInCoverDisplayId() ?: Display.DEFAULT_DISPLAY
        mainHandler.post {
            launchCoverWorkspaceOnDisplay(coverId, resetToDefault = true)
        }
    }

    private fun triggerEmergencyAlilyVoiceFromHardwareKey() {
        val coverId = findAnyBuiltInCoverDisplayId()
        mainHandler.post {
            CoverSessionStore.triggerEmergencyAlilyVoice()
            if (coverId != null) {
                launchCoverWorkspaceOnDisplay(coverId, resetToDefault = false)
            }
            Toast.makeText(this, "✦ Alily AI Live Voice đã sẵn sàng!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun emergencyResetCoverDisplayAndHome() {
        CoverTaskGuard.emergencyUnfreezeCoverAsync(
            context = this,
            onBeforeHome = {
                topPullDownHost?.collapseAll()
                hideCoverDrawerSync()
                hideVirtualNavBarSync()
                hideFloatingKeyboardSync()
            },
            onDone = { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        )
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        DeviceFoldStateMachine.unregisterRestoreInnerCallback(restoreInnerCallback)
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        if (screenWakeReceiverRegistered) {
            runCatching { unregisterReceiver(screenWakeReceiver) }
            screenWakeReceiverRegistered = false
        }
        hideMouseCursorSync()
        hideCoverDrawerSync()
        hideFlexEdgePillSync()
        hideVirtualNavBarSync()
        hideFloatingKeyboardSync()
        hideDexTaskbarSync()
        hideInnerTouchLockInternal()
        serviceScope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        instanceRef?.clear()
        instanceRef = null
        super.onDestroy()
    }

    private fun preloadAppsAsync() {
        serviceScope.launch {
            cachedAppsForOverlay = runCatching { appRepository.loadInstalledApps() }.getOrDefault(emptyList())
            mainHandler.post {
                if (dexTaskbarView != null) {
                    findActiveExternalDexDisplay()?.let { ext ->
                        if (!CoverWorkspaceService.isDexPresentationShowing) {
                            showDexTaskbarSync(ext, cachedSettings.taskScalePercent)
                        }
                    }
                }
            }
        }
    }

    private fun isTransientSystemOverlay(pkg: String, className: String): Boolean {
        if (pkg != "com.android.systemui") return false
        val lower = className.lowercase()
        return lower.contains("quick") ||
            lower.contains("panel") ||
            lower.contains("qs") ||
            lower.contains("volume") ||
            lower.contains("bouncer") ||
            lower.contains("keyguard") ||
            lower.contains("lock") ||
            lower.contains("notif") ||
            lower.contains("dialog") ||
            lower.contains("toast") ||
            lower.contains("status") ||
            lower.contains("media") ||
            lower.contains("power") ||
            lower.contains("screenshot")
    }

    private fun isSamsungOrGoodLockCoverHome(pkg: String, className: String): Boolean {
        val lower = className.lowercase()
        // Không cướp màn hình Đa nhiệm / Trình chọn ứng dụng / Chia đôi màn hình!
        if (lower.contains("recents") ||
            lower.contains("overview") ||
            lower.contains("quickstep") ||
            lower.contains("chooser") ||
            lower.contains("resolver") ||
            lower.contains("taskswitcher") ||
            lower.contains("split")
        ) {
            return false
        }
        if (pkg == "com.samsung.android.multistar" ||
            pkg == "com.samsung.android.goodlock" ||
            pkg == "com.sec.android.app.launcher" ||
            pkg == "com.samsung.android.app.sublauncher"
        ) {
            return true
        }
        if (pkg == "com.android.systemui" && !isTransientSystemOverlay(pkg, className)) {
            if (lower.contains("coverhome") || lower.contains("subhome") || lower.contains("launcherwidget") || lower.contains("subscreenhome")) {
                return true
            }
        }
        return false
    }

    private fun isSystemUiOrLauncher(pkg: String): Boolean {
        return BankingAppCompat.isSystemOrSettingsPackage(pkg) ||
            pkg == "com.android.systemui" ||
            pkg == "com.sec.android.app.launcher" ||
            pkg == "com.samsung.android.app.sublauncher" ||
            pkg == "com.samsung.android.multistar" ||
            pkg == "com.samsung.android.goodlock" ||
            pkg == "com.samsung.android.honeyboard" ||
            pkg == "com.google.android.inputmethod.latin"
    }

    private fun findActiveCoverDisplay(): Display? {
        // BẮT BUỘC kiểm tra Display.STATE_ON (KHÔNG nhận nhầm Always-On Display STATE_DOZE là đang mở màn ngoài!)
        return displayManager.displays.firstOrNull { disp ->
            disp.state == Display.STATE_ON && DisplayProfile.isBuiltInCoverDisplay(disp)
        }
    }

    private fun findActiveExternalDexDisplay(): Display? {
        val presentationIds = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON }
            .map { it.displayId }
            .toSet()

        return displayManager.displays.firstOrNull { disp ->
            DisplayProfile.isRealExternalDisplay(disp, presentationIds)
        }
    }

    /**
     * Tự động đồng bộ toàn diện khi gập/mở Z Flip 5 hoặc cắm/rút màn rời HDMI/TV:
     * - Khi vừa GẬP MÁY và màn ngoài Flex Window sáng lên (Display #1 = STATE_ON, Display #0 != STATE_ON):
     *   TỰ ĐỘNG mở thẳng CoverActivity lên màn hình ngoài Flex; nếu One UI khoá chưa cho Activity chạy thì tự mở Ngăn kéo & Quick Panel nổi!
     * - Gắn Thanh mép trái Flex & Thanh điều hướng ảo đúng lên Display #1
     * - Gắn Thanh Taskbar DeX cố định trên màn rời CHỈ KHI DexPcPresentation đang ẩn (tránh đè 2 Taskbar!)
     */
    private fun syncAllDisplayOverlays(force: Boolean = false) {
        mainHandler.post {
            val settings = AppRepository.settingsFlow.value
            cachedSettings = settings

            val qpCfg = QuickTileOrderStore.config.value
            val topologySig = displayManager.displays.joinToString("|") { "${it.displayId}:${it.state}" } +
                "#${settings.pixdeskEnabled}:${settings.advancedCoverLauncher}:${settings.virtualNavBarEnabled}:${settings.virtualNavBarCoverOnly}:${settings.taskScalePercent}:${settings.keyboardHeightPercent}:${settings.keyboardVietnameseTelex}:${settings.iconScalePercent}:${settings.deadInnerScreenLockEnabled}:${settings.emergencyHardwareKeysEnabled}:${qpCfg.pullEnabled}:${qpCfg.pullMode.id}:${qpCfg.triggerHeightDp}:${qpCfg.triggerSpanMode.id}:${qpCfg.prioritizeAppPanel}:${qpCfg.showFallbackMiniDot}:${CoverWorkspaceService.isDexPresentationShowing}"
            if (!force && topologySig == lastOverlayTopologySig) return@post
            lastOverlayTopologySig = topologySig

            val activeCover = findActiveCoverDisplay()
            val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val innerDisplayAwake = defaultDisp != null && defaultDisp.state == Display.STATE_ON
            val foldMode = DeviceFoldStateMachine.state.value.mode
            val isNowCoverAwakeFolded = !innerDisplayAwake &&
                foldMode != DeviceFoldMode.UNFOLDED_NORMAL &&
                activeCover != null
            cachedFoldedCoverId = if (isNowCoverAwakeFolded) activeCover?.displayId else null

            // ƯU TIÊN CAO NHẤT: Nếu màn hình trong đang mở sáng (mở gập) -> gỡ sạch 100% lớp phủ màn trong ngay lập tức!
            if (innerDisplayAwake && foldMode != DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK) {
                restoreInnerScreenImmediately()
            }

            // Nếu đang trong Chế độ An toàn Ngân hàng -> giữ toàn bộ lớp phủ Pixdesk ẩn sạch để app ngân hàng nhận chạm 100%!
            if (activeBankingPackage != null && settings.bankingSafeModeEnabled) {
                hideCoverDrawerSync()
                hideFlexEdgePillSync()
                hideVirtualNavBarSync()
                hideFloatingKeyboardSync()
                return@post
            }

            // 1. Đồng bộ vùng kéo từ cạnh trên xuống One UI 9 (thay thế thanh vuốt ngang mép trái cũ!)
            if (settings.pixdeskEnabled && settings.advancedCoverLauncher && isNowCoverAwakeFolded) {
                showFlexEdgePillSync(activeCover)
            } else {
                hideCoverDrawerSync()
                hideFlexEdgePillSync()
            }

            // 1.5. Đồng bộ Thanh điều hướng ảo CHỈ cho màn hình ngoài Flex Window (TUYỆT ĐỐI không đè lên thanh tác vụ màn trong!):
            val navTargetDisplay: Display? = when {
                !settings.pixdeskEnabled || !settings.virtualNavBarEnabled -> null
                isNowCoverAwakeFolded -> activeCover
                else -> null
            }
            if (navTargetDisplay != null) {
                mainHandler.removeCallbacks(pendingHideNavBarRunnable)
                if (virtualNavBarView != null && virtualNavBarDisplayId == navTargetDisplay.displayId) {
                    if (virtualNavBarAppliedScale != settings.taskScalePercent) {
                        updateVirtualNavBarScaleInPlace(settings.taskScalePercent)
                    }
                } else {
                    showVirtualNavBarSync(navTargetDisplay, settings.taskScalePercent)
                }
            } else {
                mainHandler.removeCallbacks(pendingHideNavBarRunnable)
                if (!settings.pixdeskEnabled || !settings.virtualNavBarEnabled) {
                    hideVirtualNavBarSync()
                } else if (virtualNavBarView != null) {
                    mainHandler.postDelayed(pendingHideNavBarRunnable, 380L)
                }
            }

            // 1.6. Cập nhật trực tiếp kích cỡ (TẠI CHỖ không chớp nháy!) & ngôn ngữ EN/VI Telex của Bàn phím ảo nếu đang mở!
            if (floatingKeyboardView != null) {
                if (floatingKeyboardViTelex != settings.keyboardVietnameseTelex) {
                    floatingKeyboardViTelex = settings.keyboardVietnameseTelex
                    val targetDisp = displayManager.getDisplay(floatingKeyboardDisplayId) ?: defaultDisp
                    if (targetDisp != null) {
                        showFloatingKeyboardSync(targetDisp, settings.keyboardHeightPercent)
                    }
                } else if (floatingKeyboardAppliedPct != settings.keyboardHeightPercent) {
                    updateFloatingKeyboardSizeInPlace(settings.keyboardHeightPercent)
                }
            }

            // 1.7. Chế độ Khóa màn trong hỏng (CHỈ bật khi trạng thái là INNER_BROKEN_MANUAL_LOCK đã xác nhận 2 bước!):
            if (settings.pixdeskEnabled && foldMode == DeviceFoldMode.INNER_BROKEN_MANUAL_LOCK && settings.deadInnerScreenLockEnabled) {
                if (innerLockView == null) {
                    innerLockOwnedByDeadMode = true
                    showInnerTouchLockInternal {
                        innerLockOwnedByDeadMode = false
                        DeviceFoldStateMachine.setManualInnerBrokenLock(false)
                        val cur = AppRepository.settingsFlow.value
                        if (cur.deadInnerScreenLockEnabled) {
                            appRepository.savePixdeskSettings(cur.copy(deadInnerScreenLockEnabled = false))
                            cachedSettings = AppRepository.settingsFlow.value
                        }
                    }
                }
            } else if (innerLockOwnedByDeadMode || (foldMode == DeviceFoldMode.UNFOLDED_NORMAL && innerLockView != null)) {
                innerLockOwnedByDeadMode = false
                hideInnerTouchLockInternal()
            }

            // 2. TỰ ĐỘNG CHUYỂN VỀ GIAO DIỆN MẶC ĐỊNH CỦA PIXDESK KHI CHUYỂN / BẬT MÀN HÌNH NGOÀI Z FLIP 5!
            if (settings.pixdeskEnabled && isNowCoverAwakeFolded && !wasCoverAwakeFolded) {
                handleCoverScreenWakeOrUnlock(fromUnlock = false)
            } else if (!isNowCoverAwakeFolded && wasCoverAwakeFolded) {
                hideCoverDrawerSync()
            }
            wasCoverAwakeFolded = isNowCoverAwakeFolded

            // 3. Đồng bộ Thanh Taskbar One UI 9 Samsung DeX cố định CHỈ KHI có màn rời HDMI/TV VÀ DexPcPresentation đang ẩn
            val activeExt = findActiveExternalDexDisplay()
            if (settings.pixdeskEnabled && activeExt != null && !CoverWorkspaceService.isDexPresentationShowing &&
                !CoverWorkspaceService.isSystemTaskbarActive && !CoverWorkspaceService.isMirrorModeActive
            ) {
                if (dexTaskbarView == null ||
                    dexTaskbarDisplayId != activeExt.displayId ||
                    dexTaskbarAppliedScale != settings.taskScalePercent
                ) {
                    showDexTaskbarSync(activeExt, settings.taskScalePercent)
                }
            } else {
                hideDexTaskbarSync()
            }
        }
    }

    /**
     * Khi chuyển sang màn hình ngoài hoặc khi bật / mở khoá màn hình ngoài Flex Window:
     * LUÔN tự chuyển ngay về giao diện mặc định của ứng dụng Pixdesk (CoverActivity -> Tab Ứng dụng mặc định)!
     */
    private fun handleCoverScreenWakeOrUnlock(fromUnlock: Boolean) {
        val settings = AppRepository.settingsFlow.value
        cachedSettings = settings
        if (!settings.pixdeskEnabled) return
        if (!settings.replaceSamsungCoverHome && !settings.autoMoveToCoverEnabled) return
        if (isRunningQuickTile) return

        val activeCover = findActiveCoverDisplay() ?: return
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val isFolded = defaultDisp == null || defaultDisp.state != Display.STATE_ON
        if (!isFolded) return

        val now = System.currentTimeMillis()
        // ƯU TIÊN TUYỆT ĐỐI CHO APP ĐANG CHẠY TRÊN MÀN HÌNH NGOÀI (CHỐNG NHẢY QUA NHẢY LẠI VỀ PIXDESK!):
        val coverState = CoverSessionStore.state.value
        if (now - coverState.lastCoverUserAppLaunchMs < 20_000L) return

        val cooldown = if (fromUnlock) 850L else 1400L
        if (now - lastFoldAutoLaunchMs < cooldown) return
        lastFoldAutoLaunchMs = now

        val coverId = activeCover.displayId
        cachedFoldedCoverId = coverId

        mainHandler.postDelayed({
            val stillCover = findActiveCoverDisplay()
            if (stillCover != null && stillCover.displayId == coverId && !isRunningQuickTile && !keyguardManager.isKeyguardLocked) {
                val topBefore = detectTopPackageOnDisplay(coverId)
                // Nếu đã là Pixdesk hoặc đang chạy ứng dụng người dùng thực -> GIỮ NGUYÊN, KHÔNG nhảy cảnh!
                if (topBefore == packageName) return@postDelayed
                if (topBefore.isNotBlank() && !isSystemUiOrLauncher(topBefore) && topBefore != "com.samsung.android.app.aodservice") {
                    CoverSessionStore.markCoverUserAppActive(topBefore)
                    return@postDelayed
                }
                // Nếu API không đọc được topBefore nhưng người dùng vừa dùng app khác chưa bấm Home -> không cướp app!
                if (topBefore.isBlank() &&
                    !coverState.lastCoverUserAppPkg.isNullOrBlank() &&
                    (System.currentTimeMillis() - coverState.lastCoverUserAppSeenMs) < 180_000L
                ) {
                    return@postDelayed
                }
                // Màn ngoài đang ở giao diện mặc định Samsung / Good Lock -> thay thế gọn 1 nhịp (KHÔNG gọi đôi native + ADB!)
                CoverSessionStore.selectTab(CoverTab.APPS)
                launchCoverWorkspaceOnDisplay(coverId, resetToDefault = true)
            }
        }, if (fromUnlock) 120L else 180L)
    }

    private fun getActiveInteractiveDisplayId(): Int {
        val cover = findActiveCoverDisplay()
        val def = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        return if (cover != null && (def == null || def.state != Display.STATE_ON)) {
            cover.displayId
        } else {
            Display.DEFAULT_DISPLAY
        }
    }

    @Suppress("DEPRECATION")
    private fun refreshCursorDisplayMetrics(targetDisplayId: Int) {
        val disp = displayManager.getDisplay(targetDisplayId) ?: defaultWindowManager.defaultDisplay
        val dm = DisplayMetrics()
        runCatching { disp.getRealMetrics(dm) }
        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            cursorScreenW = dm.widthPixels
            cursorScreenH = dm.heightPixels
        }
    }

    // =========================================================================
    // 1. BẬT / TẮT QUICK SETTINGS ONE UI 6/7/8/9 ĐA MÀN HÌNH (v16.0 — BẮT ĐÚNG BLUETOOTH & ĐIỂM TRUY CẬP CÁ NHÂN!)
    //    - Chuẩn hoá xuống dòng (\n) & bỏ dấu tiếng Việt -> tìm chuẩn "Điểm truy\ncập di động", "Bluetooth"
    //    - Hỗ trợ CẢ bung dọc One UI 7/8/9 (swipe down + ACTION_SCROLL_FORWARD) LẪN lật trang ngang One UI 6.1
    //    - Chỉ bấm đúng icon vòng tròn bên trái / trên của ô tách đôi -> KHÔNG mở nhầm bảng chi tiết
    //    - KHÔNG BAO GIỜ bấm nhầm công tắc của ô khác (xác minh bằng stateChangedVerifier + chỉ bấm Switch trong detail đúng tên!)
    // =========================================================================

    private fun normalizeTileText(raw: CharSequence?): String {
        if (raw.isNullOrBlank()) return ""
        val collapsed = raw.toString().replace(Regex("\\s+"), " ").trim().lowercase(Locale.ROOT)
        val nfd = Normalizer.normalize(collapsed, Normalizer.Form.NFD)
        return nfd.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
    }

    private fun toggleOneUiQuickTileInternal(
        keywords: List<String>,
        friendlyName: String,
        stateChangedVerifier: (() -> Boolean)?,
        allowRetap: Boolean,
        onFinished: (Boolean) -> Unit
    ) {
        quickTileAllowRetap = allowRetap
        mainHandler.post {
            if (isRunningQuickTile) {
                onFinished(false)
                return@post
            }
            isRunningQuickTile = true
            lastQuickTileActionMs = System.currentTimeMillis()
            val activeDisplayId = getActiveInteractiveDisplayId()
            val isOnFlexCover = activeDisplayId != Display.DEFAULT_DISPLAY
            val normalizedKeys = keywords.map { normalizeTileText(it) }.filter { it.isNotBlank() }.distinct()

            fun complete(success: Boolean) {
                lastQuickTileActionMs = System.currentTimeMillis()
                isRunningQuickTile = false
                onFinished(success)
            }

            // Mở Quick Panel: gọi GLOBAL_ACTION_QUICK_SETTINGS; chờ chuẩn 350ms để animation One UI 7/8/9 hiện đầy đủ các ô!
            val openedGlobal = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            if (isOnFlexCover && !openedGlobal) {
                swipeFromTopToOpenQuickPanel(activeDisplayId)
            }

            val initialWaitMs = if (isOnFlexCover) 320L else 360L
            mainHandler.postDelayed({
                if (isOnFlexCover && !hasQuickPanelWindowOnDisplay(activeDisplayId)) {
                    swipeFromTopToOpenQuickPanel(activeDisplayId)
                    mainHandler.postDelayed({
                        runQuickTileSearchPipeline(
                            normalizedKeys = normalizedKeys,
                            activeDisplayId = activeDisplayId,
                            isOnFlexCover = true,
                            stateChangedVerifier = stateChangedVerifier,
                            onDone = ::complete
                        )
                    }, 300L)
                } else {
                    runQuickTileSearchPipeline(
                        normalizedKeys = normalizedKeys,
                        activeDisplayId = activeDisplayId,
                        isOnFlexCover = isOnFlexCover,
                        stateChangedVerifier = stateChangedVerifier,
                        onDone = ::complete
                    )
                }
            }, initialWaitMs)
        }
    }

    private fun runQuickTileSearchPipeline(
        normalizedKeys: List<String>,
        activeDisplayId: Int,
        isOnFlexCover: Boolean,
        stateChangedVerifier: (() -> Boolean)?,
        onDone: (Boolean) -> Unit
    ) {
        val hit1 = findAndClickQuickTile(normalizedKeys, activeDisplayId)
        if (hit1 != null) {
            finishQuickTileToggle(hit1, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
            return
        }

        if (isOnFlexCover) {
            swipeQuickPanelNextPage(activeDisplayId)
            mainHandler.postDelayed({
                val hit2 = findAndClickQuickTile(normalizedKeys, activeDisplayId)
                if (hit2 != null) {
                    finishQuickTileToggle(hit2, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                } else {
                    swipeQuickPanelNextPage(activeDisplayId)
                    mainHandler.postDelayed({
                        val hit3 = findAndClickQuickTile(normalizedKeys, activeDisplayId)
                        if (hit3 != null) {
                            finishQuickTileToggle(hit3, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                        } else {
                            collapseQuickPanel(activeDisplayId)
                            onDone(false)
                        }
                    }, 230L)
                }
            }, 230L)
            return
        }

        expandOneUiQuickTilesVertically(activeDisplayId)
        mainHandler.postDelayed({
            val hitExpanded = findAndClickQuickTile(normalizedKeys, activeDisplayId)
            if (hitExpanded != null) {
                finishQuickTileToggle(hitExpanded, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                return@postDelayed
            }

            swipeQuickPanelNextPage(activeDisplayId)
            mainHandler.postDelayed({
                val hitPage2 = findAndClickQuickTile(normalizedKeys, activeDisplayId)
                if (hitPage2 != null) {
                    finishQuickTileToggle(hitPage2, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                    return@postDelayed
                }

                swipeQuickPanelNextPage(activeDisplayId)
                mainHandler.postDelayed({
                    val hitPage3 = findAndClickQuickTile(normalizedKeys, activeDisplayId)
                    if (hitPage3 != null) {
                        finishQuickTileToggle(hitPage3, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                    } else {
                        scrollQuickPanelContainerDown(activeDisplayId)
                        mainHandler.postDelayed({
                            val hitScrolled = findAndClickQuickTile(normalizedKeys, activeDisplayId)
                            if (hitScrolled != null) {
                                finishQuickTileToggle(hitScrolled, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                            } else {
                                collapseQuickPanel(activeDisplayId)
                                onDone(false)
                            }
                        }, 220L)
                    }
                }, 230L)
            }, 230L)
        }, 260L)
    }

    private data class ClickedTileInfo(
        val tileDisplayId: Int,
        val tileBounds: Rect
    )

    private fun finishQuickTileToggle(
        clicked: ClickedTileInfo,
        normalizedKeys: List<String>,
        activeDisplayId: Int,
        stateChangedVerifier: (() -> Boolean)?,
        onDone: (Boolean) -> Unit
    ) {
        // Nhịp 1 (260ms): nếu phần cứng đã đổi trạng thái ngay -> đóng bảng lập tức;
        // nếu Samsung hiện hộp thoại xác nhận ("Tắt Wi-Fi để bật Điểm truy cập di động?") hoặc Detail Panel -> xử lý ngay!
        mainHandler.postDelayed({
            if (stateChangedVerifier?.invoke() == true) {
                collapseQuickPanel(activeDisplayId)
                onDone(true)
                return@postDelayed
            }

            val handledDialog = clickRealAlertConfirmIfVisible(activeDisplayId)
            if (handledDialog) {
                mainHandler.postDelayed({
                    collapseQuickPanel(activeDisplayId)
                    onDone(true)
                }, 420L)
                return@postDelayed
            }

            val handledDetail = clickDetailHeaderSwitchIfMatching(normalizedKeys, activeDisplayId)
            if (handledDetail) {
                mainHandler.postDelayed({
                    clickRealAlertConfirmIfVisible(activeDisplayId)
                    mainHandler.postDelayed({
                        collapseQuickPanel(activeDisplayId)
                        onDone(true)
                    }, 320L)
                }, 260L)
                return@postDelayed
            }

            // Nhịp 2 (thêm 420ms -> tổng 680ms): Bluetooth & Điểm truy cập di động cần ~500–900ms để chip kích hoạt!
            // KHÔNG vội bấm lần 2 ở 200ms kẻo tự bật rồi tự tắt ngược lại!
            mainHandler.postDelayed({
                if (stateChangedVerifier?.invoke() == true) {
                    collapseQuickPanel(activeDisplayId)
                    onDone(true)
                    return@postDelayed
                }
                if (clickRealAlertConfirmIfVisible(activeDisplayId) ||
                    clickDetailHeaderSwitchIfMatching(normalizedKeys, activeDisplayId)
                ) {
                    mainHandler.postDelayed({
                        collapseQuickPanel(activeDisplayId)
                        onDone(true)
                    }, 360L)
                    return@postDelayed
                }
                // Chỉ chạm toạ độ icon trái 1 lần duy nhất nếu sau 680ms phần cứng vẫn hoàn toàn chưa đổi trạng thái
                // (TẮT với Bluetooth / Vị trí: chạm lần 2 khi trạng thái đang chuyển sẽ làm Bluetooth tự bật lại!)
                if (quickTileAllowRetap && stateChangedVerifier != null && !stateChangedVerifier.invoke() && !clicked.tileBounds.isEmpty) {
                    tapTileIconCoordinate(clicked.tileBounds, clicked.tileDisplayId)
                    mainHandler.postDelayed({
                        clickRealAlertConfirmIfVisible(activeDisplayId)
                        clickDetailHeaderSwitchIfMatching(normalizedKeys, activeDisplayId)
                        mainHandler.postDelayed({
                            collapseQuickPanel(activeDisplayId)
                            onDone(stateChangedVerifier.invoke())
                        }, 380L)
                    }, 340L)
                    return@postDelayed
                }
                collapseQuickPanel(activeDisplayId)
                onDone(true)
            }, 420L)
        }, 260L)
    }

    private fun hasQuickPanelWindowOnDisplay(displayId: Int): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return runCatching {
                val wins = windowsOnAllDisplays.get(displayId) ?: return@runCatching false
                wins.any { w ->
                    val root = w.root
                    root?.packageName?.toString() == "com.android.systemui" &&
                        hasAnyQuickTileChild(root, 0)
                }
            }.getOrDefault(false)
        }
        return false
    }

    private fun hasAnyQuickTileChild(node: AccessibilityNodeInfo?, depth: Int): Boolean {
        if (node == null || depth > 7) return false
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val desc = normalizeTileText(node.contentDescription)
        if (id.contains("qs_tile") || id.contains("tile_view") || id.contains("quick_settings") ||
            desc.contains("wi-fi") || desc.contains("wifi") || desc.contains("bluetooth")
        ) {
            return true
        }
        for (i in 0 until node.childCount) {
            if (hasAnyQuickTileChild(node.getChild(i), depth + 1)) return true
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun getDisplayDims(displayId: Int): Pair<Float, Float> {
        val disp = displayManager.getDisplay(displayId) ?: defaultWindowManager.defaultDisplay
        val dm = DisplayMetrics()
        runCatching { disp.getRealMetrics(dm) }
        val w = (dm.widthPixels.takeIf { it > 0 } ?: 720).toFloat()
        val h = (dm.heightPixels.takeIf { it > 0 } ?: 748).toFloat()
        return w to h
    }

    private fun dispatchSwipeOnDisplay(displayId: Int, x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 190L): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setDisplayId(displayId)
        }
        builder.addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
        return runCatching { dispatchGesture(builder.build(), null, null) }.getOrDefault(false)
    }

    private fun dispatchTapOnDisplay(displayId: Int, x: Float, y: Float, durationMs: Long = 55L): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setDisplayId(displayId)
        }
        builder.addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
        return runCatching { dispatchGesture(builder.build(), null, null) }.getOrDefault(false)
    }

    private fun swipeFromTopToOpenQuickPanel(displayId: Int) {
        val (w, h) = getDisplayDims(displayId)
        // Bắt đầu ở y = 28px (tránh vùng cong/tai thỏ mép trên 0..16px của Flex Window)
        dispatchSwipeOnDisplay(displayId, w * 0.5f, 28f, w * 0.5f, h * 0.78f, 220L)
    }

    private fun expandOneUiQuickTilesVertically(displayId: Int) {
        val (w, h) = getDisplayDims(displayId)
        // Hỗ trợ cả One UI 6.1 (kéo mở rộng từ vùng trên) và One UI 7/8/9 (kéo bung thẻ Quick Tiles giữa màn)
        dispatchSwipeOnDisplay(displayId, w * 0.5f, h * 0.34f, w * 0.5f, h * 0.84f, 230L)
    }

    private fun scrollQuickPanelContainerDown(displayId: Int) {
        val roots = collectSystemUiRoots(displayId)
        var scrolled = false
        for ((_, root) in roots) {
            if (tryScrollNodeForward(root, 0)) {
                scrolled = true
                break
            }
        }
        if (!scrolled) {
            val (w, h) = getDisplayDims(displayId)
            dispatchSwipeOnDisplay(displayId, w * 0.5f, h * 0.75f, w * 0.5f, h * 0.25f, 220L)
        }
    }

    private fun tryScrollNodeForward(node: AccessibilityNodeInfo?, depth: Int): Boolean {
        if (node == null || depth > 8) return false
        if (node.isScrollable && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
            return true
        }
        for (i in 0 until node.childCount) {
            if (tryScrollNodeForward(node.getChild(i), depth + 1)) return true
        }
        return false
    }

    private fun swipeQuickPanelNextPage(displayId: Int) {
        val (w, h) = getDisplayDims(displayId)
        dispatchSwipeOnDisplay(displayId, w * 0.86f, h * 0.48f, w * 0.14f, h * 0.48f, 200L)
    }

    /**
     * CHỈ bấm nút xác nhận trong AlertDialog thực sự của hệ thống (VD: "Tắt Wi-Fi để bật Điểm truy cập di động? -> Bật / OK").
     * Tuyệt đối KHÔNG chạm vào các ô Quick Tile thông thường!
     */
    private fun clickRealAlertConfirmIfVisible(preferredDisplayId: Int): Boolean {
        val roots = collectSystemUiRoots(preferredDisplayId)
        for ((_, root) in roots) {
            if (!looksLikeAlertDialog(root, 0)) continue
            val confirmBtn = findConfirmButtonInDialog(root)
            if (confirmBtn != null && confirmBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        }
        return false
    }

    private fun looksLikeAlertDialog(node: AccessibilityNodeInfo?, depth: Int): Boolean {
        if (node == null || depth > 6) return false
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val cls = node.className?.toString()?.lowercase().orEmpty()
        if (id.contains("alerttitle") || id.contains("buttonpanel") || id.contains("button1") ||
            id.contains("parentpanel") || cls.contains("alertdialog")
        ) {
            return true
        }
        for (i in 0 until node.childCount) {
            if (looksLikeAlertDialog(node.getChild(i), depth + 1)) return true
        }
        return false
    }

    private fun findConfirmButtonInDialog(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        val cls = node.className?.toString().orEmpty()
        val txt = normalizeTileText(node.text)
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        if ((cls.contains("Button", true) || id.contains("button1")) && node.isClickable) {
            if (txt in setOf("tat", "bat", "turn off", "turn on", "ok", "dong y", "cho phep", "tiep tuc", "continue")) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findConfirmButtonInDialog(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    /**
     * CHỈ bấm Switch nếu bảng chi tiết phụ (Detail Panel) của ĐÚNG mục đang bật/tắt (Bluetooth / Điểm truy cập) thực sự đã mở!
     * Xác minh bằng tiêu đề khớp keyword + có nút "Xong"/"Done"/"Chi tiết"/"Details" trong cùng cửa sổ -> loại bỏ 100% lỗi bấm nhầm Wi-Fi!
     */
    private fun clickDetailHeaderSwitchIfMatching(normalizedKeys: List<String>, preferredDisplayId: Int): Boolean {
        val roots = collectSystemUiRoots(preferredDisplayId)
        for ((dispId, root) in roots) {
            val (_, screenH) = getDisplayDims(dispId)
            val hasDetailButtons = hasDetailFooterAction(root, 0)
            val hasMatchingHeader = hasHeaderMatchingKeywords(root, normalizedKeys, screenH * 0.42f, 0)
            if (!hasDetailButtons || !hasMatchingHeader) continue

            val detailSwitch = findDetailHeaderSwitch(root, screenH * 0.42f, 0)
            if (detailSwitch != null && detailSwitch.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        }
        return false
    }

    private fun hasDetailFooterAction(node: AccessibilityNodeInfo?, depth: Int): Boolean {
        if (node == null || depth > 8) return false
        val txt = normalizeTileText(node.text)
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        if (id.contains("detail_btn") || id.contains("done_button") || id.contains("detail_settings") ||
            txt in setOf("xong", "done", "chi tiet", "details", "cai dat", "settings")
        ) {
            return true
        }
        for (i in 0 until node.childCount) {
            if (hasDetailFooterAction(node.getChild(i), depth + 1)) return true
        }
        return false
    }

    private fun hasHeaderMatchingKeywords(
        node: AccessibilityNodeInfo?,
        normalizedKeys: List<String>,
        maxTopPx: Float,
        depth: Int
    ): Boolean {
        if (node == null || depth > 8) return false
        val txt = normalizeTileText(node.text)
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        if (txt.isNotEmpty() && normalizedKeys.any { txt.contains(it) }) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (id.contains("title") || id.contains("header") || (!r.isEmpty && r.top <= maxTopPx)) {
                return true
            }
        }
        for (i in 0 until node.childCount) {
            if (hasHeaderMatchingKeywords(node.getChild(i), normalizedKeys, maxTopPx, depth + 1)) return true
        }
        return false
    }

    private fun findDetailHeaderSwitch(node: AccessibilityNodeInfo?, maxTopPx: Float, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 8) return null
        val cls = node.className?.toString().orEmpty()
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val isSwitchWidget = (cls.contains("Switch", true) || id.contains("detail_switch") || id.contains("toggle_switch") || id.contains("title_switch"))
        if (isSwitchWidget && node.isClickable) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.isEmpty || r.top <= maxTopPx) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findDetailHeaderSwitch(node.getChild(i), maxTopPx, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun collapseQuickPanel(activeDisplayId: Int) {
        // Đóng sạch bảng Quick Panel One UI và đưa Pixdesk trở lại mặt trước -> KHÔNG BAO GIỜ bị kẹt ở bảng mặc định!
        if (activeDisplayId != Display.DEFAULT_DISPLAY) {
            val (w, h) = getDisplayDims(activeDisplayId)
            dispatchSwipeOnDisplay(activeDisplayId, w * 0.5f, h * 0.90f, w * 0.5f, h * 0.10f, 150L)
            mainHandler.postDelayed({
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                }
                if (detectTopPackageOnDisplay(activeDisplayId) != packageName) {
                    launchCoverWorkspaceOnDisplay(activeDisplayId)
                }
            }, 180L)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        } else {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
        mainHandler.postDelayed({
            // Nếu bảng chi tiết phụ Bluetooth / Hotspot vẫn còn mở (có nút Xong/Chi tiết) -> nhấn Back để đóng gọn
            val detailStillOpen = collectSystemUiRoots(activeDisplayId).any { (_, root) ->
                hasDetailFooterAction(root, 0)
            }
            if (detailStillOpen) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                mainHandler.postDelayed({
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                    }
                }, 150L)
            }
        }, 200L)
    }

    /**
     * Thu thập TẤT CẢ cửa sổ thuộc com.android.systemui trên mọi màn hình (ưu tiên preferredDisplayId trước!).
     */
    private fun collectSystemUiRoots(preferredDisplayId: Int): List<Pair<Int, AccessibilityNodeInfo>> {
        val preferred = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
        val others = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val allMap = windowsOnAllDisplays
                allMap.get(preferredDisplayId)?.forEach { win ->
                    val r = win.root ?: return@forEach
                    if (r.packageName?.toString() == "com.android.systemui") {
                        preferred.add(preferredDisplayId to r)
                    }
                }
                for (i in 0 until allMap.size()) {
                    val dId = allMap.keyAt(i)
                    if (dId == preferredDisplayId) continue
                    allMap.valueAt(i)?.forEach { win ->
                        val r = win.root ?: return@forEach
                        if (r.packageName?.toString() == "com.android.systemui") {
                            others.add(dId to r)
                        }
                    }
                }
            }
        } else {
            runCatching {
                windows?.forEach { win ->
                    val r = win.root ?: return@forEach
                    if (r.packageName?.toString() == "com.android.systemui") {
                        preferred.add(preferredDisplayId to r)
                    }
                }
            }
        }
        rootInActiveWindow?.let { r ->
            if (r.packageName?.toString() == "com.android.systemui" && preferred.none { it.second == r } && others.none { it.second == r }) {
                preferred.add(preferredDisplayId to r)
            }
        }
        return preferred + others
    }

    private fun findAndClickQuickTile(normalizedKeys: List<String>, preferredDisplayId: Int): ClickedTileInfo? {
        val roots = collectSystemUiRoots(preferredDisplayId)
        for ((dispId, root) in roots) {
            val matched = findBestMatchingTileNode(root, normalizedKeys, 0) ?: continue
            val tileRoot = climbToSingleTileRoot(matched, dispId)
            val bounds = Rect().apply { tileRoot.getBoundsInScreen(this) }
            if (clickExactTileToggle(tileRoot, matched, dispId)) {
                return ClickedTileInfo(dispId, bounds)
            }
        }
        return null
    }

    private fun findBestMatchingTileNode(
        node: AccessibilityNodeInfo?,
        normalizedKeys: List<String>,
        depth: Int
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 14) return null

        val normDesc = normalizeTileText(node.contentDescription)
        val normText = normalizeTileText(node.text)
        val viewId = node.viewIdResourceName?.lowercase().orEmpty()

        // Bỏ qua thanh trạng thái nhỏ xíu ở đỉnh màn hình (status bar icons không phải Quick Tile!)
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val isTinyStatusIcon = !rect.isEmpty && rect.height() < 36 && rect.top < 110

        val matches = !isTinyStatusIcon && normalizedKeys.any { kw ->
            val compactKw = kw.replace(" ", "")
            normDesc.contains(kw) ||
                normText == kw ||
                normText.startsWith(kw) ||
                normText.contains(kw) ||
                (compactKw.length >= 4 && viewId.contains(compactKw))
        }

        if (matches) {
            val isExplicitToggle = node.isClickable && (
                viewId.contains("tile_icon") ||
                    viewId.contains("icon_container") ||
                    viewId.contains("icon_frame") ||
                    viewId.contains("toggle") ||
                    node.isCheckable
                )
            if (isExplicitToggle) return node
        }

        for (i in 0 until node.childCount) {
            val found = findBestMatchingTileNode(node.getChild(i), normalizedKeys, depth + 1)
            if (found != null) return found
        }

        return if (matches) node else null
    }

    /**
     * Leo ngược tối đa 3 bậc để lấy đúng khung gốc của 1 Ô Quick Tile (chứa cả Icon bật/tắt lẫn Chữ nhãn),
     * đảm bảo KHÔNG leo nhầm lên khung Grid / RecyclerView chứa nhiều ô khác!
     */
    private fun climbToSingleTileRoot(matched: AccessibilityNodeInfo, displayId: Int): AccessibilityNodeInfo {
        val (screenW, screenH) = getDisplayDims(displayId)
        var best = matched
        var cur: AccessibilityNodeInfo? = matched.parent
        var steps = 0
        while (cur != null && steps < 3) {
            val cls = cur.className?.toString()?.lowercase().orEmpty()
            val id = cur.viewIdResourceName?.lowercase().orEmpty()
            if (cls.contains("recyclerview") || cls.contains("viewpager") || cls.contains("grid") || cls.contains("scrollview")) {
                break
            }
            val r = Rect()
            cur.getBoundsInScreen(r)
            val fitsSingleTile = !r.isEmpty && r.width() <= screenW * 0.65f && r.height() <= screenH * 0.26f
            if (!fitsSingleTile) break
            best = cur
            if (id.contains("qs_tile") || id.contains("tile_view") || id.contains("tile_container") || id.contains("sec_qs")) {
                break
            }
            cur = cur.parent
            steps++
        }
        return best
    }

    /**
     * Bấm CHÍNH XÁC phần nút bật/tắt (Icon tròn) của ô Quick Tile trên One UI 6/7/8/9 — TUYỆT ĐỐI KHÔNG bấm vào chữ nhãn mở Detail!
     */
    private fun clickExactTileToggle(
        tileRoot: AccessibilityNodeInfo,
        matched: AccessibilityNodeInfo,
        targetDisplayId: Int
    ): Boolean {
        val clickableChildren = mutableListOf<AccessibilityNodeInfo>()
        collectClickableNodes(tileRoot, clickableChildren, 0)

        // Ưu tiên 1: Nút con có viewId đích danh là icon / toggle (KHÔNG chứa label / text / detail / arrow)
        val explicitIconNode = clickableChildren.firstOrNull { n ->
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            (id.contains("icon") || id.contains("toggle") || id.contains("switch") || id.contains("button_left")) &&
                !id.contains("label") && !id.contains("text") && !id.contains("detail") && !id.contains("arrow")
        }
        if (explicitIconNode != null && explicitIconNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }

        val rootBounds = Rect().apply { tileRoot.getBoundsInScreen(this) }

        // Ưu tiên 2: Nếu ô tách làm 2+ nút con clickable (mẫu chuẩn Wi-Fi / Bluetooth / Hotspot trên Samsung One UI!)
        // -> Ô nằm ngang (pill): bấm nút con BÊN TRÁI NHẤT (vòng tròn icon)
        // -> Ô dọc (icon trên, chữ dưới): bấm nút con PHÍA TRÊN NHẤT (vòng tròn icon)
        val innerClickables = clickableChildren.filter { it != tileRoot }
        if (innerClickables.size >= 2) {
            val chosen = if (rootBounds.width() > rootBounds.height() * 1.3f) {
                innerClickables.minByOrNull { n -> Rect().also { n.getBoundsInScreen(it) }.left }
            } else {
                innerClickables.minByOrNull { n -> Rect().also { n.getBoundsInScreen(it) }.top }
            }
            if (chosen != null && chosen.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        }

        // Ưu tiên 3: Nút con có isCheckable == true (Switch / QSTileView)
        val checkableNode = clickableChildren.firstOrNull { n ->
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            n.isCheckable && !id.contains("label") && !id.contains("detail")
        }
        if (checkableNode != null && checkableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }

        // Ưu tiên 4: Nếu ô dạng thanh ngang rộng (pill Wi-Fi / Bluetooth One UI 6/7/8/9) -> chạm đúng tâm vòng tròn BÊN TRÁI!
        if (!rootBounds.isEmpty && rootBounds.width() > rootBounds.height() * 1.42f) {
            if (tapTileIconCoordinate(rootBounds, targetDisplayId)) return true
        }

        // Ưu tiên 5: Bấm ACTION_CLICK trực tiếp lên tileRoot hoặc tổ tiên clickable gần nhất
        if (tileRoot.isClickable && tileRoot.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        var cur: AccessibilityNodeInfo? = matched
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
            depth++
        }

        // Ưu tiên cuối: chạm toạ độ icon của ô
        if (!rootBounds.isEmpty) {
            return tapTileIconCoordinate(rootBounds, targetDisplayId)
        }
        return false
    }

    private fun tapTileIconCoordinate(bounds: Rect, targetDisplayId: Int): Boolean {
        val (tapX, tapY) = when {
            bounds.width() > bounds.height() * 1.4f ->
                (bounds.left + bounds.height() * 0.48f) to bounds.exactCenterY()
            bounds.height() > bounds.width() * 1.15f ->
                bounds.exactCenterX() to (bounds.top + bounds.width() * 0.42f)
            else ->
                bounds.exactCenterX() to bounds.exactCenterY()
        }
        return dispatchTapOnDisplay(targetDisplayId, tapX, tapY, 55L)
    }

    private fun collectClickableNodes(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (node == null || depth > 6) return
        if (node.isClickable) out.add(node)
        for (i in 0 until node.childCount) {
            collectClickableNodes(node.getChild(i), out, depth + 1)
        }
    }

    // =========================================================================
    // 2. KHOÁ CẢM ỨNG MÀN TRONG
    // =========================================================================

    private fun showInnerTouchLockInternal(onUnlockedByUser: () -> Unit) {
        mainHandler.post {
            if (innerLockView != null) return@post
            val settings = AppRepository.settingsFlow.value
            val foldMode = DeviceFoldStateMachine.state.value.mode
            // An toàn tuyệt đối: nếu đang mở gập bình thường và người dùng không chủ động bật khoá -> không gắn overlay!
            if (foldMode == DeviceFoldMode.UNFOLDED_NORMAL && !settings.deadInnerScreenLockEnabled && !settings.innerTouchLocked) {
                return@post
            }
            val container = FrameLayout(this).apply {
                setBackgroundColor(Color.parseColor("#E6000000"))
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(40, 32, 40, 32)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FF111827"))
                    cornerRadius = 40f
                    setStroke(2, Color.parseColor("#334155"))
                }
            }
            val hint = TextView(this).apply {
                text = "Đang khoá cảm ứng màn hình trong"
                textSize = 14f
                setTextColor(Color.parseColor("#E2E8F0"))
                gravity = Gravity.CENTER
            }
            val unlockBtn = TextView(this).apply {
                text = "MỞ KHÓA MÀN TRONG NGAY"
                textSize = 13.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(42, 22, 42, 22)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FFEF4444"))
                    cornerRadius = 32f
                }
                setOnClickListener {
                    DeviceFoldStateMachine.setManualInnerBrokenLock(false)
                    hideInnerTouchLockInternal()
                    onUnlockedByUser()
                }
            }
            box.addView(hint)
            box.addView(
                unlockBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 24 }
            )
            container.addView(
                box,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
            container.setOnTouchListener { _, _ -> true }
            box.setOnLongClickListener {
                DeviceFoldStateMachine.setManualInnerBrokenLock(false)
                hideInnerTouchLockInternal()
                onUnlockedByUser()
                true
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )

            runCatching {
                defaultWindowManager.addView(container, params)
                innerLockView = container
            }
        }
    }

    private fun hideInnerTouchLockInternal() {
        mainHandler.postAtFrontOfQueue {
            innerLockView?.let { runCatching { defaultWindowManager.removeViewImmediate(it) } }
            innerLockView = null
        }
    }

    private fun enterBankingSafeModeInternal(pkg: String) {
        activeBankingPackage = pkg
        bankingSafeModeEnteredMs = System.currentTimeMillis()
        _bankingSafeModeActiveFlow.value = true
        CoverWorkspaceService.setCoverNavGuardPausedForBanking(true)
        // Thu gọn tối thiểu cờ AccessibilityServiceInfo (không giữ FLAG_REPORT_VIEW_IDS / FLAG_RETRIEVE_INTERACTIVE_WINDOWS)
        // để giảm tối đa khả năng bị app Ngân hàng / Game đánh dấu cảnh báo!
        runCatching {
            val curInfo = serviceInfo
            if (curInfo != null) {
                curInfo.flags = AccessibilityServiceInfo.DEFAULT
                curInfo.notificationTimeout = 1000L
                serviceInfo = curInfo
            }
        }
        val stripAction = Runnable {
            mainHandler.removeCallbacks(pendingHideNavBarRunnable)
            hideVirtualNavBarSync()
            hideFlexEdgePillSync()
            hideCoverDrawerSync()
            hideFloatingKeyboardSync()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stripAction.run()
        } else {
            mainHandler.postAtFrontOfQueue(stripAction)
        }
    }

    private fun exitBankingSafeModeInternal() {
        if (activeBankingPackage == null) return
        activeBankingPackage = null
        _bankingSafeModeActiveFlow.value = false
        CoverWorkspaceService.setCoverNavGuardPausedForBanking(false)
        // Khôi phục lại đầy đủ cờ AccessibilityServiceInfo khi thoát app nhạy cảm
        runCatching {
            val curInfo = serviceInfo
            if (curInfo != null) {
                curInfo.flags = AccessibilityServiceInfo.DEFAULT or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
                curInfo.notificationTimeout = 200L
                serviceInfo = curInfo
            }
        }
        syncAllDisplayOverlays(force = true)
    }

    // =========================================================================
    // 3. CON TRỎ CHUỘT DeX ĐA MÀN HÌNH (CHOREOGRAPHER VSYNC 60/120HZ + DRAG & DROP CHUẨN PC!)
    // =========================================================================

    private fun showMouseCursorInternal(scale: Float, targetDisplayId: Int) {
        mainHandler.post {
            if (isMouseOverlayVisible && cursorDisplayId != targetDisplayId) {
                hideMouseCursorSync()
            }

            pointerScale = scale
            cursorDisplayId = targetDisplayId
            refreshCursorDisplayMetrics(targetDisplayId)

            if (isMouseOverlayVisible && cursorView != null) {
                cursorView?.updateScale(scale)
                return@post
            }

            val targetDisplay = displayManager.getDisplay(targetDisplayId)
            val presentationIds = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .map { it.displayId }
                .toSet()
            // CHUẨN SAMSUNG S24 ULTRA DeX: CHỈ vẽ con trỏ chuột lên MÀN HÌNH RỜI THỰC, tuyệt đối KHÔNG vẽ lên màn hình điện thoại / Flex Window!
            if (targetDisplay == null || !DisplayProfile.isRealExternalDisplay(targetDisplay, presentationIds)) {
                hideMouseCursorSync()
                return@post
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) {
                hideMouseCursorSync()
                return@post
            }
            val dispCtx = createDisplayContext(targetDisplay)
            val targetCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }.getOrNull() ?: return@post
            } else dispCtx
            val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

            cursorX = cursorScreenW * 0.5f
            cursorY = cursorScreenH * 0.5f

            val view = DeXSystemCursorView(targetCtx).apply {
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                updateScale(scale)
                setCursorPositionPx(cursorX, cursorY)
            }
            // Lớp phủ toàn màn hình trong suốt không nhận chạm gắn CHẶT trên màn rời (0% rò sang Display #0!)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
                windowAnimations = 0
            }

            runCatching {
                targetWm.addView(view, params)
                cursorView = view
                cursorParams = params
                cursorWindowManager = targetWm
                isMouseOverlayVisible = true
            }
        }
    }

    private fun hideMouseCursorSync() {
        if (isSystemDragHolding) {
            setSystemDragHoldInternal(false)
        }
        mainHandler.removeCallbacks(cursorScheduleVsyncRunnable)
        runCatching { Choreographer.getInstance().removeFrameCallback(cursorFrameCallback) }
        cursorUpdateScheduled.set(false)
        val v = cursorView
        val wm = cursorWindowManager ?: defaultWindowManager
        if (v != null) runCatching { wm.removeView(v) }
        cursorView = null
        cursorParams = null
        cursorWindowManager = null
        isMouseOverlayVisible = false
    }

    private fun hideMouseCursorInternal() {
        mainHandler.post { hideMouseCursorSync() }
    }

    private fun moveCursorByInternal(dx: Float, dy: Float): Pair<Float, Float> {
        val maxX = (cursorScreenW - 1).coerceAtLeast(1).toFloat()
        val maxY = (cursorScreenH - 1).coerceAtLeast(1).toFloat()
        cursorX = (cursorX + dx).coerceIn(0f, maxX)
        cursorY = (cursorY + dy).coerceIn(0f, maxY)
        scheduleCursorVsyncUpdate()
        return (cursorX / maxX) to (cursorY / maxY)
    }

    private fun setCursorNormalizedInternal(xNorm: Float, yNorm: Float): Pair<Float, Float> {
        val nx = xNorm.coerceIn(0f, 1f)
        val ny = yNorm.coerceIn(0f, 1f)
        val maxX = (cursorScreenW - 1).coerceAtLeast(1).toFloat()
        val maxY = (cursorScreenH - 1).coerceAtLeast(1).toFloat()
        cursorX = (nx * maxX).coerceIn(0f, maxX)
        cursorY = (ny * maxY).coerceIn(0f, maxY)
        scheduleCursorVsyncUpdate()
        return nx to ny
    }

    private fun recenterCursorInternal(): Pair<Float, Float> {
        refreshCursorDisplayMetrics(cursorDisplayId)
        cursorX = cursorScreenW * 0.5f
        cursorY = cursorScreenH * 0.5f
        scheduleCursorVsyncUpdate()
        return 0.5f to 0.5f
    }

    private fun buildGestureForCursorDisplay(stroke: GestureDescription.StrokeDescription): GestureDescription {
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setDisplayId(cursorDisplayId)
        }
        builder.addStroke(stroke)
        return builder.build()
    }

    private fun setSystemDragHoldInternal(active: Boolean) {
        mainHandler.post {
            if (active) {
                if (isSystemDragHolding) return@post
                isSystemDragHolding = true
                lastDragX = cursorX
                lastDragY = cursorY
                lastDragStepMs = System.currentTimeMillis()
                cursorView?.setDragging(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val path = Path().apply { moveTo(lastDragX, lastDragY) }
                    val stroke = GestureDescription.StrokeDescription(path, 0L, 44L, true)
                    activeDragStroke = stroke
                    runCatching { dispatchGesture(buildGestureForCursorDisplay(stroke), null, null) }
                }
            } else {
                if (!isSystemDragHolding) return@post
                isSystemDragHolding = false
                cursorView?.setDragging(false)
                pumpSystemDragStrokeIfDue(finalRelease = true)
                activeDragStroke = null
            }
        }
    }

    private fun pumpSystemDragStrokeIfDue(finalRelease: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val prevStroke = activeDragStroke ?: return
        val now = System.currentTimeMillis()
        if (!finalRelease && (now - lastDragStepMs) < 44L) return
        val nx = cursorX.coerceIn(0f, (cursorScreenW - 4).toFloat())
        val ny = cursorY.coerceIn(0f, (cursorScreenH - 4).toFloat())
        val path = Path().apply {
            moveTo(lastDragX, lastDragY)
            lineTo(nx, ny)
        }
        val duration = if (finalRelease) 26L else 44L
        val nextStroke = runCatching {
            prevStroke.continueStroke(path, 0L, duration, !finalRelease)
        }.getOrNull() ?: return
        lastDragX = nx
        lastDragY = ny
        lastDragStepMs = now
        activeDragStroke = if (finalRelease) null else nextStroke
        runCatching { dispatchGesture(buildGestureForCursorDisplay(nextStroke), null, null) }
    }

    private fun dispatchTapAtCursorInternal(durationMs: Long = 40L) {
        val x = cursorX
        val y = cursorY
        mainHandler.post { cursorView?.triggerClickPulse() }

        // Trên màn hình rời HDMI/TV (displayId != 0), One UI thường nuốt dispatchGesture() mà vẫn trả true!
        // Ưu tiên bắn chạm trực tiếp bằng ADB `input -d <displayId> tap/swipe` khi ADB đang kết nối -> ăn 100% trên mọi app bên thứ 3!
        if (cursorDisplayId != Display.DEFAULT_DISPLAY && WirelessAdbEngine.isConnected()) {
            if (durationMs >= 300L) {
                WirelessAdbEngine.dispatchSwipeOnDisplayAsync(cursorDisplayId, x, y, x, y, durationMs)
            } else {
                WirelessAdbEngine.dispatchTapOnDisplayAsync(cursorDisplayId, x, y)
            }
            return
        }

        val path = Path().apply { moveTo(x, y) }
        val gesture = buildGestureForCursorDisplay(GestureDescription.StrokeDescription(path, 0L, durationMs))
        val dispatched = runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
        if (!dispatched && WirelessAdbEngine.isConnected()) {
            WirelessAdbEngine.dispatchTapOnDisplayAsync(cursorDisplayId, x, y)
        }
    }

    private fun dispatchDoubleClickAtCursorInternal() {
        dispatchTapAtCursorInternal(34L)
        mainHandler.postDelayed({ dispatchTapAtCursorInternal(34L) }, 85L)
    }

    private fun dispatchScrollAtCursorInternal(deltaX: Float, deltaY: Float) {
        val startX = cursorX.coerceIn(40f, (cursorScreenW - 40).coerceAtLeast(80).toFloat())
        val startY = cursorY.coerceIn(80f, (cursorScreenH - 80).coerceAtLeast(160).toFloat())
        val endX = (startX + deltaX).coerceIn(20f, (cursorScreenW - 20).coerceAtLeast(40).toFloat())
        val endY = (startY + deltaY).coerceIn(40f, (cursorScreenH - 40).coerceAtLeast(80).toFloat())

        if (cursorDisplayId != Display.DEFAULT_DISPLAY && WirelessAdbEngine.isConnected()) {
            WirelessAdbEngine.dispatchSwipeOnDisplayAsync(cursorDisplayId, startX, startY, endX, endY, 110L)
            return
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = buildGestureForCursorDisplay(GestureDescription.StrokeDescription(path, 0L, 95L))
        val dispatched = runCatching { dispatchGesture(gesture, null, null) }.getOrDefault(false)
        if (!dispatched && WirelessAdbEngine.isConnected()) {
            WirelessAdbEngine.dispatchSwipeOnDisplayAsync(cursorDisplayId, startX, startY, endX, endY, 100L)
        }
    }

    // =========================================================================
    // 4. VÙNG KÉO CẠNH TRÊN XUỐNG ONE UI 9 (V1.1.2 — THAY THẾ THANH VUỐT NGANG MÉP TRÁI!)
    // =========================================================================

    private fun showFlexEdgePillSync(explicitCover: Display? = findActiveCoverDisplay()) {
        // TUYỆT ĐỐI không gắn thanh kéo màn ngoài khi màn hình trong đang mở gập!
        val defDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        if (defDisp != null && defDisp.state == Display.STATE_ON) {
            hideFlexEdgePillSync()
            return
        }
        val targetCover = explicitCover ?: findActiveCoverDisplay() ?: return
        val host = topPullDownHost ?: return
        host.attach(targetCover)
        edgePillDisplayId = targetCover.displayId
        _flexEdgePillActiveFlow.value = QuickTileOrderStore.config.value.pullEnabled
    }

    private fun hideFlexEdgePillSync() {
        topPullDownHost?.detachNowSync()
        val v = edgePillView
        val wm = edgePillWm
        if (v != null && wm != null) runCatching { wm.removeViewImmediate(v) }
        edgePillView = null
        edgePillWm = null
        _flexEdgePillActiveFlow.value = false
    }

    /**
     * Ngăn kéo App nổi chạy TRỰC TIẾP trên Flex Window (Display #1):
     * CHỈ mở khi đang gập máy, tuyệt đối không gắn lên màn hình trong!
     */
    private fun toggleFloatingCoverDrawer(coverDisp: Display?) {
        if (coverDrawerView != null) {
            hideCoverDrawerSync()
            return
        }
        val defDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        if (defDisp != null && defDisp.state == Display.STATE_ON) return
        val activeCover = coverDisp ?: findActiveCoverDisplay() ?: return
        val targetDisplayId = activeCover.displayId
        val dispCtx = createDisplayContext(activeCover)
        val targetCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Settings.canDrawOverlays(this)) {
            runCatching { dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }.getOrDefault(dispCtx)
        } else dispCtx
        val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        serviceScope.launch {
            val allApps = if (cachedAppsForOverlay.isNotEmpty()) cachedAppsForOverlay else appRepository.loadInstalledApps()
            cachedAppsForOverlay = allApps
            val settings = cachedSettings
            val allowedApps = allApps.filter { app ->
                app.packageName !in settings.hiddenPackages &&
                    (settings.coverAllowedPackages.isEmpty() || app.packageName in settings.coverAllowedPackages)
            }

            withContext(Dispatchers.Main) {
                showCoverDrawerUi(targetCtx, targetWm, targetDisplayId, allowedApps)
            }
        }
    }

    private fun showCoverDrawerUi(
        targetCtx: Context,
        targetWm: WindowManager,
        targetDisplayId: Int,
        apps: List<AppItem>
    ) {
        // SỬA TRIỆT ĐỂ RACE CONDITION: Gỡ view cũ đồng bộ ngay lập tức trước khi addView mới!
        hideCoverDrawerSync()

        val root = FrameLayout(targetCtx).apply {
            setBackgroundColor(Color.parseColor("#B00F172A"))
            setOnClickListener { hideCoverDrawerSync() }
        }

        val card = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6111622"))
                cornerRadius = 44f
                setStroke(2, Color.parseColor("#33FFFFFF"))
            }
            setOnClickListener { /* Nuốt click bên trong thẻ */ }
        }

        val header = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(targetCtx).apply {
            text = "Pixdesk Màn Ngoài (${apps.size})"
            textSize = 14f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val openInnerBtn = TextView(targetCtx).apply {
            text = "Màn trong"
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(16, 8, 16, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2563EB"))
                cornerRadius = 24f
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 8 }
            setOnClickListener {
                hideCoverDrawerSync()
                val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
                val innerAwake = defaultDisp != null && defaultDisp.state == Display.STATE_ON
                val launchDispId = if (innerAwake) Display.DEFAULT_DISPLAY else targetDisplayId
                val innerIntent = Intent(this@FlipControlAccessibilityService, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(MainActivity.EXTRA_FORCE_INNER, true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val opts = ActivityOptions.makeBasic().apply { launchDisplayId = launchDispId }
                    runCatching { startActivity(innerIntent, opts.toBundle()) }
                } else {
                    runCatching { startActivity(innerIntent) }
                }
            }
        }
        val openHubBtn = TextView(targetCtx).apply {
            text = "Mở Hub"
            textSize = 11f
            setTextColor(Color.parseColor("#111827"))
            setPadding(20, 8, 20, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FFC72C"))
                cornerRadius = 24f
            }
            setOnClickListener {
                hideCoverDrawerSync()
                launchCoverWorkspaceOnDisplay(targetDisplayId)
            }
        }
        val closeBtn = TextView(targetCtx).apply {
            text = "  ✕"
            textSize = 16f
            setTextColor(Color.parseColor("#64748B"))
            setOnClickListener { hideCoverDrawerSync() }
        }
        header.addView(title)
        header.addView(openInnerBtn)
        header.addView(openHubBtn)
        header.addView(closeBtn)
        card.addView(header)

        val quickBar = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 10 }
        }
        fun coverQuickChip(label: String, onTap: () -> Unit): TextView = TextView(targetCtx).apply {
            text = label
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0F172A"))
            setPadding(6, 8, 6, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6ECF4"))
                cornerRadius = 20f
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(4, 0, 4, 0)
            }
            setOnClickListener {
                hideCoverDrawerSync()
                onTap()
            }
        }
        quickBar.addView(coverQuickChip("Wi-Fi") { quickActions.toggleWifiDirect(onRefreshed = {}) })
        quickBar.addView(coverQuickChip("BT") { quickActions.toggleBluetoothDirect(onRefreshed = {}) })
        quickBar.addView(coverQuickChip("Phát 4G") { quickActions.toggleHotspotDirect(onRefreshed = {}) })
        quickBar.addView(coverQuickChip("Đèn pin") { quickActions.toggleFlashlight() })
        card.addView(quickBar)

        val scroll = ScrollView(targetCtx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            ).apply { topMargin = 14 }
        }
        val gridContainer = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val latestSettings = AppRepository.settingsFlow.value
        val drawerDensity = targetCtx.resources.displayMetrics.density.coerceAtLeast(1f)
        val iconPx = (44f * (latestSettings.iconScalePercent / 100f) * drawerDensity).toInt().coerceIn((24 * drawerDensity).toInt(), (82 * drawerDensity).toInt())
        val availPx = (targetCtx.resources.displayMetrics.widthPixels.takeIf { it > 0 } ?: 720) - 96
        val maxColsByIcon = (availPx / (iconPx + (18 * drawerDensity).toInt()).coerceAtLeast(1)).coerceIn(2, 5)
        val coverCols = minOf(latestSettings.coverGridColumns.coerceIn(3, 5), maxColsByIcon)

        apps.chunked(coverCols).forEach { rowApps ->
            val row = LinearLayout(targetCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
            }
            rowApps.forEach { app ->
                val cell = LinearLayout(targetCtx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setBackgroundColor(Color.TRANSPARENT)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setPadding(4, 6, 4, 6)
                    setOnClickListener {
                        hideCoverDrawerSync()
                        val res = CoverAppLauncher.launchAppDetailed(
                            context = this@FlipControlAccessibilityService,
                            packageName = app.packageName,
                            targetDisplayId = targetDisplayId,
                            placement = DexWindowPlacement.FULLSCREEN,
                            activityName = app.activityName
                        )
                        if (!res.launched) {
                            Toast.makeText(this@FlipControlAccessibilityService, res.message ?: "Không mở được ${app.label}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                val iconView = ImageView(targetCtx).apply {
                    app.iconBitmap?.let { setImageBitmap(it) }
                    setBackgroundColor(Color.TRANSPARENT)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
                }
                val nameView = TextView(targetCtx).apply {
                    text = app.label
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
                    setPadding((6 * drawerDensity).toInt(), (2 * drawerDensity).toInt(), (6 * drawerDensity).toInt(), (2 * drawerDensity).toInt())
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#C2090E1A"))
                        cornerRadius = 8f * drawerDensity
                        setStroke(1, Color.parseColor("#33FFFFFF"))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = 5 }
                }
                cell.addView(iconView)
                cell.addView(nameView)
                row.addView(cell)
            }
            repeat(coverCols - rowApps.size) {
                row.addView(View(targetCtx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }
            gridContainer.addView(row)
        }

        scroll.addView(gridContainer)
        card.addView(scroll)

        root.addView(
            card,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply { setMargins(22, 22, 22, 34) }
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) return
        val defDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        if (defDisp != null && defDisp.state == Display.STATE_ON) return

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )

        runCatching {
            targetWm.addView(root, params)
            coverDrawerView = root
            coverDrawerWm = targetWm
        }
    }

    private fun hideCoverDrawerSync() {
        val v = coverDrawerView
        val wm = coverDrawerWm
        if (v != null && wm != null) runCatching { wm.removeViewImmediate(v) }
        coverDrawerView = null
        coverDrawerWm = null
    }

    private fun launchCoverWorkspaceOnDisplay(displayId: Int, resetToDefault: Boolean = true) {
        if (resetToDefault) {
            CoverSessionStore.selectTab(CoverTab.APPS)
        }
        CoverSessionStore.markPixdeskCoverActive()
        val targetCls = if (displayId != Display.DEFAULT_DISPLAY) CoverActivity::class.java else MainActivity::class.java
        val intent = Intent(this, targetCls).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
            if (displayId != Display.DEFAULT_DISPLAY && resetToDefault) {
                putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && displayId != Display.DEFAULT_DISPLAY) {
            val opts = ActivityOptions.makeCustomAnimation(this, 0, 0).apply {
                launchDisplayId = displayId
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    runCatching {
                        setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                    }
                }
            }
            if (runCatching { startActivity(intent, opts.toBundle()); true }.getOrDefault(false)) return
            // Chỉ dự phòng ADB nếu startActivity native bị One UI chặn (không gọi đôi gây chớp!)
            if (WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.launchCoverActivityOnDisplayAsync(displayId)
                return
            }
        }
        runCatching { startActivity(intent) }
    }

    /**
     * Tính đúng chiều cao thanh điều hướng mặc định của hệ thống ở cạnh đáy màn hình
     * để Thanh điều hướng ảo & Bàn phím nổi LUÔN nổi phía trên, TUYỆT ĐỐI KHÔNG nằm đè lên thanh điều hướng mặc định!
     */
    private fun getSystemNavBarBottomInsetPx(targetDisp: Display, targetCtx: Context): Int {
        val density = targetCtx.resources.displayMetrics.density.coerceAtLeast(1f)
        if (targetDisp.displayId != Display.DEFAULT_DISPLAY) {
            return (8 * density).toInt()
        }
        val wm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fromInsets = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                wm.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars()).bottom
            }.getOrDefault(0)
        } else 0
        val fromRes = runCatching {
            val resId = targetCtx.resources.getIdentifier("navigation_bar_height", "dimen", "android")
            if (resId > 0) targetCtx.resources.getDimensionPixelSize(resId) else 0
        }.getOrDefault(0)
        return maxOf(fromInsets, fromRes, (52 * density).toInt())
    }

    // =========================================================================
    // 4.5. THANH ĐIỀU HƯỚNG ẢO 0% CHỚP NHÁY (<  ○  ▢  ⌨) — LUÔN NỔI PHÍA TRÊN THANH ĐIỀU HƯỚNG MẶC ĐỊNH!
    // =========================================================================

    @Suppress("DEPRECATION")
    private fun showVirtualNavBarSync(targetDisp: Display, taskScalePct: Int) {
        hideVirtualNavBarSync()
        // TUYỆT ĐỐI KHÔNG gắn thanh điều hướng ảo đè lên màn hình trong (Display #0)!
        if (targetDisp.displayId == Display.DEFAULT_DISPLAY) return
        val defDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        if (defDisp != null && defDisp.state == Display.STATE_ON) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) return

        val dispCtx = createDisplayContext(targetDisp)
        val targetCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }.getOrNull() ?: return
        } else dispCtx
        val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val density = targetCtx.resources.displayMetrics.density.coerceAtLeast(1f)
        val dm = DisplayMetrics().also { runCatching { targetDisp.getRealMetrics(it) } }
        val screenH = dm.heightPixels.takeIf { it > 0 } ?: 1200
        val screenW = dm.widthPixels.takeIf { it > 0 } ?: 720
        val scale = (taskScalePct / 100f).coerceIn(0.70f, 1.40f)
        fun sdp(v: Int): Int = (v * density * scale).toInt().coerceAtLeast(1)

        val isCoverNavTarget = targetDisp.displayId != Display.DEFAULT_DISPLAY
        val sysNavInset = getSystemNavBarBottomInsetPx(targetDisp, targetCtx)
        val minSafeY = if (targetDisp.displayId == Display.DEFAULT_DISPLAY) {
            sysNavInset + (14 * density).toInt()
        } else {
            (6 * density).toInt()
        }
        val maxSafeY = (screenH * 0.72f).toInt().coerceAtLeast(minSafeY + (120 * density).toInt())
        virtualNavBarMinSafeY = minSafeY

        val bar = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(if (isCoverNavTarget) sdp(6) else sdp(12), if (isCoverNavTarget) sdp(3) else sdp(5), if (isCoverNavTarget) sdp(6) else sdp(12), if (isCoverNavTarget) sdp(3) else sdp(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB101520"))
                cornerRadius = sdp(22).toFloat()
                setStroke(sdp(1), Color.parseColor("#4DFFFFFF"))
            }
        }

        // Trên Màn hình ngoài: neo siêu gọn ở góc trái dưới cạnh camera bằng TYPE_APPLICATION_OVERLAY gắn chặt Display #1!
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = if (isCoverNavTarget) (Gravity.BOTTOM or Gravity.START) else (Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            x = if (isCoverNavTarget) (8 * density).toInt() else virtualNavBarSavedX.coerceIn(-(screenW / 3), screenW / 3)
            y = if (isCoverNavTarget) (6 * density).toInt() else if (virtualNavBarSavedY >= minSafeY) virtualNavBarSavedY.coerceIn(minSafeY, maxSafeY) else minSafeY
            windowAnimations = 0
        }

        virtualNavBarButtons.clear()
        fun navPillBtn(label: String, textSp: Float = 15f, action: () -> Unit): TextView = TextView(targetCtx).apply {
            text = label
            textSize = textSp * scale
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(sdp(14), sdp(5), sdp(14), sdp(5))
            setOnClickListener { action() }
        }.also { virtualNavBarButtons.add(it to textSp) }

        // Tay nắm kéo di chuyển mượt cả lên/xuống lẫn trái/phải (luôn giữ trên thanh điều hướng mặc định!)
        val dragHandle = TextView(targetCtx).apply {
            text = "⋮⋮"
            textSize = 11f * scale
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(sdp(6), sdp(4), sdp(8), sdp(4))
            var startX = 0f
            var startY = 0f
            var initX = 0
            var initY = 0
            setOnTouchListener { _, ev ->
                val curParams = virtualNavBarParams ?: params
                val curWm = virtualNavBarWm ?: targetWm
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = ev.rawX
                        startY = ev.rawY
                        initX = curParams.x
                        initY = curParams.y
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (ev.rawX - startX).toInt()
                        val dy = (startY - ev.rawY).toInt()
                        curParams.x = (initX + dx).coerceIn(-(screenW / 3), screenW / 3)
                        curParams.y = (initY + dy).coerceIn(virtualNavBarMinSafeY, maxSafeY)
                        virtualNavBarSavedX = curParams.x
                        virtualNavBarSavedY = curParams.y
                        runCatching { curWm.updateViewLayout(bar, curParams) }
                        true
                    }
                    else -> false
                }
            }
        }

        bar.addView(dragHandle)
        bar.addView(navPillBtn("◁") { performGlobalAction(GLOBAL_ACTION_BACK) })
        bar.addView(navPillBtn("○") { performHome() })
        bar.addView(navPillBtn("▢") { performGlobalAction(GLOBAL_ACTION_RECENTS) })
        bar.addView(navPillBtn("⌨", 13f) { toggleFloatingKeyboardInternal(targetDisp.displayId) })

        runCatching {
            targetWm.addView(bar, params)
            virtualNavBarView = bar
            virtualNavBarWm = targetWm
            virtualNavBarParams = params
            virtualNavBarDensity = density
            virtualNavBarDragHandle = dragHandle
            virtualNavBarDisplayId = targetDisp.displayId
            virtualNavBarAppliedScale = taskScalePct
            _virtualNavBarActiveFlow.value = true
        }
        // TUYỆT ĐỐI KHÔNG fallback sang defaultWindowManager (Display #0) -> bảo vệ 100% cảm ứng & thanh tác vụ màn hình trong!
    }

    private fun updateVirtualNavBarScaleInPlace(taskScalePct: Int) {
        val bar = virtualNavBarView as? LinearLayout ?: return
        val wm = virtualNavBarWm ?: return
        val params = virtualNavBarParams ?: return
        val density = virtualNavBarDensity.coerceAtLeast(1f)
        val scale = (taskScalePct / 100f).coerceIn(0.70f, 1.40f)
        fun sdp(v: Int): Int = (v * density * scale).toInt().coerceAtLeast(1)

        bar.setPadding(sdp(12), sdp(5), sdp(12), sdp(5))
        (bar.background as? GradientDrawable)?.apply {
            cornerRadius = sdp(26).toFloat()
            setStroke(sdp(1), Color.parseColor("#40FFFFFF"))
        }
        virtualNavBarDragHandle?.apply {
            textSize = 11f * scale
            setPadding(sdp(6), sdp(4), sdp(8), sdp(4))
        }
        virtualNavBarButtons.forEach { (btn, baseSp) ->
            btn.textSize = baseSp * scale
            btn.setPadding(sdp(14), sdp(5), sdp(14), sdp(5))
        }
        virtualNavBarAppliedScale = taskScalePct
        runCatching { wm.updateViewLayout(bar, params) }
    }

    private fun hideVirtualNavBarSync() {
        mainHandler.removeCallbacks(pendingHideNavBarRunnable)
        val v = virtualNavBarView
        val wm = virtualNavBarWm
        if (v != null && wm != null) runCatching { wm.removeViewImmediate(v) }
        virtualNavBarView = null
        virtualNavBarWm = null
        virtualNavBarParams = null
        virtualNavBarDragHandle = null
        virtualNavBarButtons.clear()
        virtualNavBarAppliedScale = -1
        _virtualNavBarActiveFlow.value = false
    }

    // =========================================================================
    // 4.6. BÀN PHÍM ẢO ONE UI 9 (TIẾNG ANH ↔ TIẾNG VIỆT TELEX) — CẬP NHẬT SIZE TẠI CHỖ 18%–62% + KÉO MẤP MỘT CHẠM!
    // =========================================================================

    private fun computeFloatingKeyboardHeightPx(screenH: Int, density: Float, pct: Int, isWideDex: Boolean): Int {
        val clamped = pct.coerceIn(18, 62)
        val minPx = (screenH * 0.18f).toInt().coerceAtLeast((108 * density).toInt())
        val maxPx = (screenH * (if (isWideDex) 0.56f else 0.64f)).toInt().coerceAtLeast(minPx + 48)
        return (screenH * (clamped / 100f)).toInt().coerceIn(minPx, maxPx)
    }

    private fun computeFloatingKeyboardFontSp(pct: Int): Float =
        (10.5f + (pct.coerceIn(18, 62) - 18) * 0.18f).coerceIn(10.5f, 18.5f)

    private fun updateFloatingKeyboardSizeInPlace(heightPercent: Int) {
        val root = floatingKeyboardView ?: return
        val wm = floatingKeyboardWm ?: return
        val params = floatingKeyboardParams ?: return
        val clamped = heightPercent.coerceIn(18, 62)
        val newHeightPx = computeFloatingKeyboardHeightPx(
            floatingKeyboardScreenH,
            floatingKeyboardDensity,
            clamped,
            floatingKeyboardIsWideDex
        )
        val keySp = computeFloatingKeyboardFontSp(clamped)
        params.height = newHeightPx
        floatingKeyboardAppliedPct = clamped
        floatingKeyboardKeyViews.forEach { (tv, isSpecial) ->
            tv.textSize = if (isSpecial) (keySp - 2f).coerceAtLeast(9.5f) else keySp
        }
        updateFloatingKbPreviewUi()
        runCatching { wm.updateViewLayout(root, params) }
    }

    private fun toggleFloatingKeyboardInternal(explicitDisplayId: Int? = null) {
        mainHandler.post {
            if (floatingKeyboardView != null) {
                hideFloatingKeyboardSync()
                return@post
            }
            val latestSettings = appRepository.loadPixdeskSettings()
            cachedSettings = latestSettings
            val activeExt = findActiveExternalDexDisplay()
            val dispId = explicitDisplayId ?: activeExt?.displayId ?: getActiveInteractiveDisplayId()
            val disp = displayManager.getDisplay(dispId)
                ?: displayManager.getDisplay(Display.DEFAULT_DISPLAY)
                ?: return@post
            floatingKeyboardViTelex = latestSettings.keyboardVietnameseTelex
            floatingKeyboardTargetInputDisplayId = disp.displayId
            floatingKeyboardComposingWord = ""
            floatingKeyboardInjectedLen = 0
            showFloatingKeyboardSync(disp, latestSettings.keyboardHeightPercent)
        }
    }

    @Suppress("DEPRECATION")
    private fun showFloatingKeyboardSync(targetDisp: Display, heightPercent: Int) {
        hideFloatingKeyboardSync(resetComposing = false)
        val isSecondary = targetDisp.displayId != Display.DEFAULT_DISPLAY
        if (isSecondary && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) return
        val targetCtx = if (isSecondary) {
            val dispCtx = createDisplayContext(targetDisp)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) }.getOrNull() ?: return
            } else dispCtx
        } else {
            this
        }
        val kbWindowType = if (isSecondary) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }
        val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        runCatching { targetDisp.getRealMetrics(dm) }
        val screenH = dm.heightPixels.takeIf { it > 0 } ?: 748
        val screenW = dm.widthPixels.takeIf { it > 0 } ?: 720
        val density = targetCtx.resources.displayMetrics.density.coerceAtLeast(1f)
        val clampedPct = heightPercent.coerceIn(18, 62)
        val isWideDex = maxOf(screenW, screenH) >= 1200 && targetDisp.displayId != Display.DEFAULT_DISPLAY
        val kbHeightPx = computeFloatingKeyboardHeightPx(screenH, density, clampedPct, isWideDex)
        val keyFontSp = computeFloatingKeyboardFontSp(clampedPct)

        floatingKeyboardScreenH = screenH
        floatingKeyboardDensity = density
        floatingKeyboardIsWideDex = isWideDex
        floatingKeyboardKeyViews.clear()

        val root = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((8 * density).toInt(), (5 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5111623"))
                cornerRadii = floatArrayOf(24f * density, 24f * density, 24f * density, 24f * density, 0f, 0f, 0f, 0f)
                setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.parseColor("#42FFFFFF"))
            }
        }

        // Thanh kéo ở đỉnh bàn phím: kéo lên/xuống bằng ngón tay để phóng to / thu nhỏ bàn phím trực tiếp!
        val dragResizeStrip = FrameLayout(targetCtx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (14 * density).toInt()
            )
            val pill = View(targetCtx).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#64748B"))
                    cornerRadius = 4f * density
                }
                layoutParams = FrameLayout.LayoutParams((42 * density).toInt(), (4 * density).toInt(), Gravity.CENTER)
            }
            addView(pill)
            var dragStartY = 0f
            var startPct = clampedPct
            setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartY = ev.rawY
                        startPct = floatingKeyboardAppliedPct.coerceIn(18, 62)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaPct = (((dragStartY - ev.rawY) / screenH.toFloat()) * 100f).toInt()
                        val nextPct = (startPct + deltaPct).coerceIn(18, 62)
                        if (nextPct != floatingKeyboardAppliedPct) {
                            updateFloatingKeyboardSizeInPlace(nextPct)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val finalPct = floatingKeyboardAppliedPct.coerceIn(18, 62)
                        val latest = AppRepository.settingsFlow.value.copy(keyboardHeightPercent = finalPct)
                        cachedSettings = latest
                        appRepository.savePixdeskSettings(latest)
                        true
                    }
                    else -> false
                }
            }
        }
        root.addView(dragResizeStrip)

        // Thanh đầu bàn phím: Xem trước từ đang gõ Telex + Chuyển VI (Telex) ↔ EN + Đổi màn DeX/Máy + Cỡ −/+ + Đóng
        val header = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * density).toInt(), 0, (4 * density).toInt(), (4 * density).toInt())
        }
        val previewTv = TextView(targetCtx).apply {
            text = formatFloatingKbPreviewText(clampedPct)
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(if (floatingKeyboardComposingWord.isNotEmpty()) Color.parseColor("#93C5FD") else Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { commitFloatingComposingBuffer(appendSpace = false) }
        }
        floatingKeyboardPreviewView = previewTv

        fun headerChip(label: String, bgHex: String = "#1F2937", textHex: String = "#FFFFFF", onClick: () -> Unit): TextView = TextView(targetCtx).apply {
            text = label
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(textHex))
            setPadding((9 * density).toInt(), (3.5f * density).toInt(), (9 * density).toInt(), (3.5f * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 14f * density
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (5 * density).toInt() }
            setOnClickListener { onClick() }
        }

        header.addView(previewTv)

        // Nút chuyển ngôn ngữ VI (Telex) ↔ EN ngay trên thanh đầu bàn phím!
        header.addView(
            headerChip(
                label = if (floatingKeyboardViTelex) "VI · Telex" else "EN",
                bgHex = if (floatingKeyboardViTelex) "#2563EB" else "#334155"
            ) {
                toggleFloatingKeyboardLanguage(targetDisp, floatingKeyboardAppliedPct.coerceIn(18, 62))
            }
        )

        // Nếu đang cắm màn rời DeX -> cho phép bật/chuyển nhanh vị trí bàn phím ảo giữa DeX và Điện thoại!
        val activeExt = findActiveExternalDexDisplay()
        if (activeExt != null) {
            val onDexNow = targetDisp.displayId == activeExt.displayId
            header.addView(
                headerChip(
                    label = if (onDexNow) "DeX" else "Máy",
                    bgHex = "#1E3A5F",
                    textHex = "#93C5FD"
                ) {
                    val nextDisp = if (onDexNow) {
                        val defDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
                        if (defDisp != null && defDisp.state == Display.STATE_ON) {
                            defDisp
                        } else {
                            findActiveCoverDisplay() ?: targetDisp
                        }
                    } else {
                        activeExt
                    }
                    floatingKeyboardTargetInputDisplayId = activeExt.displayId
                    showFloatingKeyboardSync(nextDisp, floatingKeyboardAppliedPct.coerceIn(18, 62))
                }
            )
        }

        header.addView(headerChip("−") {
            val nextPct = (floatingKeyboardAppliedPct.coerceIn(18, 62) - 4).coerceIn(18, 62)
            val next = AppRepository.settingsFlow.value.copy(keyboardHeightPercent = nextPct)
            cachedSettings = next
            appRepository.savePixdeskSettings(next)
            updateFloatingKeyboardSizeInPlace(nextPct)
        })
        header.addView(headerChip("+") {
            val nextPct = (floatingKeyboardAppliedPct.coerceIn(18, 62) + 4).coerceIn(18, 62)
            val next = AppRepository.settingsFlow.value.copy(keyboardHeightPercent = nextPct)
            cachedSettings = next
            appRepository.savePixdeskSettings(next)
            updateFloatingKeyboardSizeInPlace(nextPct)
        })
        header.addView(headerChip("✕", "#7F1D1D") { hideFloatingKeyboardSync() })
        root.addView(header)

        val rows: List<List<String>> = if (floatingKeyboardSymbolMode) {
            listOf(
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
                listOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "/"),
                listOf("*", "\"", "'", ":", ";", "!", "?", "%", "⌫"),
                listOf("ABC", "LANG", ",", "SPACE", ".", "↵")
            )
        } else {
            listOf(
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
                listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
                listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
                listOf("SHIFT", "z", "x", "c", "v", "b", "n", "m", "⌫"),
                listOf("?123", "LANG", ",", "SPACE", ".", "↵")
            )
        }

        rows.forEachIndexed { rowIdx, keys ->
            val rowLayout = LinearLayout(targetCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                ).apply { topMargin = (3 * density).toInt() }
            }
            keys.forEach { key ->
                val weight = when (key) {
                    "SPACE" -> 3.8f
                    "SHIFT", "⌫", "↵", "?123", "ABC", "LANG" -> 1.45f
                    else -> 1f
                }
                val isSpecial = key in setOf("SPACE", "LANG", "?123", "ABC")
                val displayLabel = when (key) {
                    "SPACE" -> if (floatingKeyboardViTelex) "Tiếng Việt (Telex)" else "English"
                    "LANG" -> if (floatingKeyboardViTelex) "🌐 VI" else "🌐 EN"
                    "SHIFT" -> if (floatingKeyboardShiftState == 2) "⇪" else "⇧"
                    else -> if (!floatingKeyboardSymbolMode && floatingKeyboardShiftState > 0 && key.length == 1 && key[0].isLetter()) {
                        key.uppercase()
                    } else key
                }
                val btn = TextView(targetCtx).apply {
                    text = displayLabel
                    textSize = if (isSpecial) (keyFontSp - 2f).coerceAtLeast(9.5f) else keyFontSp
                    if (key == "LANG" || key == "↵") setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        val bg = when {
                            key == "↵" -> "#2563EB"
                            key == "LANG" && floatingKeyboardViTelex -> "#1D4ED8"
                            key == "SHIFT" && floatingKeyboardShiftState > 0 -> "#3B82F6"
                            key in setOf("SHIFT", "⌫", "?123", "ABC", "LANG", ",", ".") -> "#252D3F"
                            else -> "#1B2333"
                        }
                        setColor(Color.parseColor(bg))
                        cornerRadius = 8f * density
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        weight
                    ).apply { setMargins((2 * density).toInt(), 0, (2 * density).toInt(), 0) }
                    setOnClickListener { handleFloatingKeyboardKeyTap(key, targetDisp, floatingKeyboardAppliedPct.coerceIn(18, 62)) }
                }
                floatingKeyboardKeyViews.add(btn to isSpecial)
                rowLayout.addView(btn)
            }
            if (!floatingKeyboardSymbolMode && rowIdx == 2) {
                rowLayout.setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            }
            root.addView(rowLayout)
        }

        val kbWidthPx = if (isWideDex) (screenW * 0.68f).toInt().coerceIn((540 * density).toInt(), screenW) else WindowManager.LayoutParams.MATCH_PARENT
        val bottomOffset = if (isWideDex) {
            (52 * density).toInt()
        } else if (targetDisp.displayId == Display.DEFAULT_DISPLAY) {
            getSystemNavBarBottomInsetPx(targetDisp, targetCtx)
        } else {
            0
        }
        val params = WindowManager.LayoutParams(
            kbWidthPx,
            kbHeightPx,
            kbWindowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = bottomOffset
            windowAnimations = 0
        }

        runCatching {
            targetWm.addView(root, params)
            floatingKeyboardView = root
            floatingKeyboardWm = targetWm
            floatingKeyboardParams = params
            floatingKeyboardDisplayId = targetDisp.displayId
            floatingKeyboardAppliedPct = clampedPct
            _floatingKeyboardActiveFlow.value = true
        }
    }

    private fun toggleFloatingKeyboardLanguage(targetDisp: Display, clampedPct: Int) {
        commitFloatingComposingBuffer(appendSpace = false)
        floatingKeyboardViTelex = !floatingKeyboardViTelex
        val next = cachedSettings.copy(keyboardVietnameseTelex = floatingKeyboardViTelex)
        cachedSettings = next
        appRepository.savePixdeskSettings(next)
        showFloatingKeyboardSync(targetDisp, clampedPct)
    }

    private fun formatFloatingKbPreviewText(pct: Int): String {
        return if (floatingKeyboardComposingWord.isNotEmpty()) {
            "Đang gõ: $floatingKeyboardComposingWord  (chạm gửi)"
        } else {
            val lang = if (floatingKeyboardViTelex) "Tiếng Việt Telex" else "English"
            val dispTag = if (floatingKeyboardTargetInputDisplayId != Display.DEFAULT_DISPLAY) "DeX" else "Máy"
            "$lang · $dispTag · $pct%"
        }
    }

    private fun updateFloatingKbPreviewUi() {
        floatingKeyboardPreviewView?.apply {
            text = formatFloatingKbPreviewText(floatingKeyboardAppliedPct.coerceIn(18, 62))
            setTextColor(if (floatingKeyboardComposingWord.isNotEmpty()) Color.parseColor("#93C5FD") else Color.parseColor("#CBD5E1"))
        }
    }

    private fun handleFloatingKeyboardKeyTap(key: String, targetDisp: Display, clampedPct: Int) {
        when (key) {
            "SHIFT" -> {
                val now = System.currentTimeMillis()
                floatingKeyboardShiftState = when {
                    floatingKeyboardShiftState == 1 && now - floatingKeyboardLastShiftMs < 350L -> 2
                    floatingKeyboardShiftState > 0 -> 0
                    else -> 1
                }
                floatingKeyboardLastShiftMs = now
                showFloatingKeyboardSync(targetDisp, clampedPct)
            }
            "?123", "ABC" -> {
                commitFloatingComposingBuffer(appendSpace = false)
                floatingKeyboardSymbolMode = !floatingKeyboardSymbolMode
                showFloatingKeyboardSync(targetDisp, clampedPct)
            }
            "LANG" -> toggleFloatingKeyboardLanguage(targetDisp, clampedPct)
            "⌫" -> handleFloatingKeyboardBackspace()
            "↵" -> {
                commitFloatingComposingBuffer(appendSpace = false)
                injectKeyboardEnter()
            }
            "SPACE" -> {
                if (floatingKeyboardComposingWord.isNotEmpty()) {
                    commitFloatingComposingBuffer(appendSpace = true)
                } else {
                    injectRawTextDirect(" ")
                }
            }
            else -> {
                val outCh = if (!floatingKeyboardSymbolMode && floatingKeyboardShiftState > 0 && key.length == 1 && key[0].isLetter()) {
                    key[0].uppercaseChar()
                } else key[0]

                if (floatingKeyboardViTelex && outCh.isLetter()) {
                    val prevWord = floatingKeyboardComposingWord
                    val newWord = VietnameseTelexEngine.processChar(prevWord, outCh, vietnameseTelex = true)
                    floatingKeyboardComposingWord = newWord
                    applyFloatingComposingWordUpdate(prevWord.length, newWord)
                } else {
                    if (floatingKeyboardComposingWord.isNotEmpty()) {
                        commitFloatingComposingBuffer(appendSpace = false)
                    }
                    injectRawTextDirect(outCh.toString())
                }

                if (floatingKeyboardShiftState == 1) {
                    floatingKeyboardShiftState = 0
                    showFloatingKeyboardSync(targetDisp, clampedPct)
                } else {
                    updateFloatingKbPreviewUi()
                }
            }
        }
    }

    private fun applyFloatingComposingWordUpdate(prevWordLen: Int, newWord: String) {
        // Tầng 1: Ô tìm kiếm Finder / Ngăn kéo trực tiếp của One UI 9 DeX (0ms, 100% tiếng Việt có dấu!)
        val dexConsumer = dexDirectTextConsumerRef?.get()
        if (dexConsumer != null && dexConsumer.isAcceptingText()) {
            dexConsumer.onVirtualWordUpdated(floatingKeyboardInjectedLen, newWord)
            floatingKeyboardInjectedLen = newWord.length
            updateFloatingKbPreviewUi()
            return
        }

        // Tầng 2: Ô nhập liệu Android chuẩn trên đúng màn hình mục tiêu (DeX / Cover / Máy)
        val focused = findFocusedEditableOnDisplay(floatingKeyboardTargetInputDisplayId)
        if (focused != null && replaceActiveWordInNode(focused, floatingKeyboardInjectedLen, newWord)) {
            floatingKeyboardInjectedLen = newWord.length
            updateFloatingKbPreviewUi()
            return
        }

        // Tầng 3: App WebView / Chrome / Game không hỗ trợ ACTION_SET_TEXT -> giữ buffer hiển thị live trên thanh preview,
        // sẽ tự dán Unicode chuẩn 100% khi bấm Dấu cách / Enter / chạm thanh preview!
        floatingKeyboardInjectedLen = 0
        updateFloatingKbPreviewUi()
    }

    private fun commitFloatingComposingBuffer(appendSpace: Boolean) {
        val word = floatingKeyboardComposingWord
        val alreadyInjected = floatingKeyboardInjectedLen
        floatingKeyboardComposingWord = ""
        floatingKeyboardInjectedLen = 0
        updateFloatingKbPreviewUi()

        if (word.isEmpty()) {
            if (appendSpace) injectRawTextDirect(" ")
            return
        }

        // Nếu từ đã được bơm live qua Tầng 1 hoặc Tầng 2 rồi thì chỉ cần thêm dấu cách (nếu có)
        if (alreadyInjected == word.length) {
            if (appendSpace) injectRawTextDirect(" ")
            return
        }

        // Nếu Tầng 3 (WebView / Chrome trên DeX): bơm cả từ tiếng Việt có dấu qua Clipboard + PASTE!
        val toCommit = if (appendSpace) "$word " else word
        injectUnicodeViaClipboardPaste(toCommit)
    }

    private fun handleFloatingKeyboardBackspace() {
        if (floatingKeyboardComposingWord.isNotEmpty()) {
            val prevLen = floatingKeyboardComposingWord.length
            val nextWord = floatingKeyboardComposingWord.dropLast(1)
            floatingKeyboardComposingWord = nextWord
            if (floatingKeyboardInjectedLen > 0) {
                val dexConsumer = dexDirectTextConsumerRef?.get()
                if (dexConsumer != null && dexConsumer.isAcceptingText()) {
                    dexConsumer.onVirtualWordUpdated(floatingKeyboardInjectedLen, nextWord)
                    floatingKeyboardInjectedLen = nextWord.length
                } else {
                    val focused = findFocusedEditableOnDisplay(floatingKeyboardTargetInputDisplayId)
                    if (focused != null && replaceActiveWordInNode(focused, floatingKeyboardInjectedLen, nextWord)) {
                        floatingKeyboardInjectedLen = nextWord.length
                    } else {
                        floatingKeyboardInjectedLen = 0
                    }
                }
            }
            if (prevLen > 0) {
                updateFloatingKbPreviewUi()
                return
            }
        }
        injectKeyboardBackspace()
    }

    private fun hideFloatingKeyboardSync(resetComposing: Boolean = true) {
        if (resetComposing) {
            floatingKeyboardComposingWord = ""
            floatingKeyboardInjectedLen = 0
        }
        floatingKeyboardPreviewView = null
        floatingKeyboardParams = null
        floatingKeyboardKeyViews.clear()
        val v = floatingKeyboardView
        val wm = floatingKeyboardWm
        if (v != null && wm != null) runCatching { wm.removeViewImmediate(v) }
        floatingKeyboardView = null
        floatingKeyboardWm = null
        floatingKeyboardAppliedPct = -1
        _floatingKeyboardActiveFlow.value = false
    }

    private fun findFocusedEditableOnDisplay(preferredDisplayId: Int): AccessibilityNodeInfo? {
        // Ưu tiên tìm ô đang focus trên đúng màn hình mục tiêu (DeX / Cover / Máy) trước!
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val wins = windowsOnAllDisplays.get(preferredDisplayId)
                wins?.forEach { win ->
                    val found = win.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    if (found != null && found.isEditable) return found
                }
            }
        }
        val direct = runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (direct != null && direct.isEditable) return direct
        return null
    }

    private fun getEditableCurrentTextSafe(node: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) return ""
        return node.text?.toString().orEmpty()
    }

    private fun replaceActiveWordInNode(node: AccessibilityNodeInfo, replaceLen: Int, replacement: String): Boolean {
        val cur = getEditableCurrentTextSafe(node)
        val selEnd = node.textSelectionEnd.takeIf { it in 0..cur.length } ?: cur.length
        val selStart = node.textSelectionStart.takeIf { it in 0..selEnd } ?: selEnd
        val cutStart = (selStart - replaceLen).coerceAtLeast(0)
        val updated = cur.substring(0, cutStart) + replacement + cur.substring(selEnd)
        val newCursor = (cutStart + replacement.length).coerceIn(0, updated.length)

        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)) return false
        val selArgs = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, newCursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, newCursor)
        }
        runCatching { node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs) }
        return true
    }

    private fun injectRawTextDirect(textToInsert: String) {
        val dexConsumer = dexDirectTextConsumerRef?.get()
        if (dexConsumer != null && dexConsumer.isAcceptingText()) {
            dexConsumer.onVirtualTextCommitted(textToInsert)
            return
        }
        val focused = findFocusedEditableOnDisplay(floatingKeyboardTargetInputDisplayId)
        if (focused != null && replaceActiveWordInNode(focused, 0, textToInsert)) {
            return
        }
        val isPureAscii = textToInsert.all { it.code in 32..126 }
        if (isPureAscii && WirelessAdbEngine.isConnected()) {
            WirelessAdbEngine.sendAsciiTextOnDisplayAsync(floatingKeyboardTargetInputDisplayId, textToInsert)
            return
        }
        injectUnicodeViaClipboardPaste(textToInsert)
    }

    private fun injectUnicodeViaClipboardPaste(textToPaste: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        runCatching {
            cm?.setPrimaryClip(ClipData.newPlainText("pixdesk_kb", textToPaste))
        }
        val focused = findFocusedEditableOnDisplay(floatingKeyboardTargetInputDisplayId)
            ?: runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focused != null && focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            return
        }
        if (WirelessAdbEngine.isConnected()) {
            // KEYCODE_PASTE = 279 (dán thẳng chuỗi tiếng Việt Unicode lên đúng màn DeX / Máy!)
            WirelessAdbEngine.sendKeyEventOnDisplayAsync(floatingKeyboardTargetInputDisplayId, KeyEvent.KEYCODE_PASTE)
        }
    }

    private fun injectKeyboardBackspace() {
        val dexConsumer = dexDirectTextConsumerRef?.get()
        if (dexConsumer != null && dexConsumer.isAcceptingText()) {
            dexConsumer.onVirtualBackspace()
            return
        }
        val focused = findFocusedEditableOnDisplay(floatingKeyboardTargetInputDisplayId)
        if (focused != null) {
            val cur = getEditableCurrentTextSafe(focused)
            if (cur.isNotEmpty() && replaceActiveWordInNode(focused, 1, "")) return
        }
        if (WirelessAdbEngine.isConnected()) {
            WirelessAdbEngine.sendKeyEventOnDisplayAsync(floatingKeyboardTargetInputDisplayId, KeyEvent.KEYCODE_DEL)
        }
    }

    private fun injectKeyboardEnter() {
        val dexConsumer = dexDirectTextConsumerRef?.get()
        if (dexConsumer != null && dexConsumer.isAcceptingText()) {
            dexConsumer.onVirtualEnter()
            return
        }
        val focused = findFocusedEditableOnDisplay(floatingKeyboardTargetInputDisplayId)
        if (focused != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                return
            }
        }
        if (WirelessAdbEngine.isConnected()) {
            WirelessAdbEngine.sendKeyEventOnDisplayAsync(floatingKeyboardTargetInputDisplayId, KeyEvent.KEYCODE_ENTER)
        }
    }

    // =========================================================================
    // 5. THANH TASKBAR ONE UI 9 SAMSUNG DeX CỐ ĐỊNH Ở ĐÁY MÀN HÌNH RỜI (HDMI / TV)
    //    Điều hướng & mở ứng dụng ĐỘC LẬP 100% trên màn hình rời, icon trong suốt!
    // =========================================================================

    private fun showDexTaskbarSync(extDisplay: Display, taskScalePct: Int) {
        hideDexTaskbarSync()
        // CoverWorkspaceService đang quản lý thanh tác vụ (hoặc đang phản chiếu lên TV) -> không vẽ trùng thanh thứ 2
        if (CoverWorkspaceService.isSystemTaskbarActive || CoverWorkspaceService.isMirrorModeActive) return

        fun showDexHome(after: ((com.flipafk.hub.dex.DexDesktopHost) -> Unit)? = null) {
            if (android.provider.Settings.canDrawOverlays(this)) {
                val showIntent = Intent(this, CoverWorkspaceService::class.java).setAction(CoverWorkspaceService.ACTION_SHOW_DEX_PRESENTATION)
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(showIntent) else startService(showIntent)
                }
                if (after != null) {
                    mainHandler.postDelayed({ CoverWorkspaceService.activeDexPresentation?.let(after) }, 320L)
                }
            } else {
                CoverAppLauncher.launchDexDesktopOnDisplay(this, extDisplay.displayId, allowFallbackToCurrent = false)
            }
        }

        // Gắn chặt Taskbar DeX lên màn hình rời bằng TYPE_APPLICATION_OVERLAY (không bao giờ rò sang Display #0!)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(this)) return
        val taskbar = DexSystemTaskbar(
            hostContext = this,
            display = extDisplay,
            windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            appRepository = appRepository,
            taskScalePercent = taskScalePct,
            actions = DexTaskbarActions(
                onHome = { showDexHome() },
                onSearch = { showDexHome { it.toggleSearchFromTouchpad() } },
                onAppsDrawer = { showDexHome { it.toggleStartMenuFromTouchpad() } },
                onBack = { performBack(extDisplay.displayId) },
                onRecents = { performRecents(extDisplay.displayId) },
                onLaunchApp = { app ->
                    val placement = if (cachedSettings.floatingWindowsEnabled) DexWindowPlacement.FLOATING else DexWindowPlacement.FULLSCREEN
                    CoverAppLauncher.launchAppIndependentOnDex(
                        context = this@FlipControlAccessibilityService,
                        packageName = app.packageName,
                        externalDisplayId = extDisplay.displayId,
                        placement = placement,
                        activityName = app.activityName
                    ) { res ->
                        if (res.launched && res.landedOnTargetDisplay && !res.mirroredOnExternal) {
                            CoverSessionStore.recordSession(
                                WindowSessionCard(app.packageName, app.label, "Độc lập trên DeX")
                            )
                            CoverWorkspaceService.notifyDexAppLaunchedById(extDisplay.displayId, false)
                            dexSystemTaskbar?.refresh()
                        } else {
                            // Không mở lên điện thoại — mở trực tiếp trong Cửa sổ PC trên giao diện Samsung DeX TV!
                            showDexHome { it.launchAppFromRemote(app) }
                        }
                    }
                },
                onQuickPanel = { showDexHome { it.toggleQuickPanelFromTouchpad() } },
                onNotifications = { showDexHome { it.toggleNotificationsFromTouchpad() } },
                onScreenshot = { performTakeScreenshot() },
                onKeyboard = { toggleFloatingKeyboardInternal(extDisplay.displayId) },
                onAlilyAi = { showDexHome { it.openAlilyAiFromRemote() } }
            )
        )
        if (taskbar.show()) {
            dexSystemTaskbar = taskbar
            dexTaskbarView = taskbar.rootView
            dexTaskbarWm = null
            dexTaskbarDisplayId = extDisplay.displayId
            dexTaskbarAppliedScale = taskScalePct
        }
    }

    private fun hideDexTaskbarSync() {
        mainHandler.removeCallbacks(dexTaskbarClockRunnable)
        dexTaskbarClockView = null
        dexSystemTaskbar?.dismiss()
        dexSystemTaskbar = null
        val v = dexTaskbarView
        val wm = dexTaskbarWm
        if (v != null && wm != null) runCatching { wm.removeViewImmediate(v) }
        dexTaskbarView = null
        dexTaskbarWm = null
        dexTaskbarAppliedScale = -1
    }

    companion object {
        private var instanceRef: WeakReference<FlipControlAccessibilityService>? = null
        private var dexDirectTextConsumerRef: WeakReference<DexVirtualKeyboardConsumer>? = null

        private val _floatingKeyboardActiveFlow = MutableStateFlow(false)
        val floatingKeyboardActiveFlow: StateFlow<Boolean> = _floatingKeyboardActiveFlow.asStateFlow()

        private val _virtualNavBarActiveFlow = MutableStateFlow(false)
        val virtualNavBarActiveFlow: StateFlow<Boolean> = _virtualNavBarActiveFlow.asStateFlow()

        private val _flexEdgePillActiveFlow = MutableStateFlow(false)
        val flexEdgePillActiveFlow: StateFlow<Boolean> = _flexEdgePillActiveFlow.asStateFlow()

        private val _bankingSafeModeActiveFlow = MutableStateFlow(false)
        val bankingSafeModeActiveFlow: StateFlow<Boolean> = _bankingSafeModeActiveFlow.asStateFlow()

        private val _innerScreenMirrorFlow = MutableStateFlow<InnerScreenMirrorSnapshot?>(null)
        val innerScreenMirrorFlow: StateFlow<InnerScreenMirrorSnapshot?> = _innerScreenMirrorFlow.asStateFlow()

        fun refreshInnerScreenSnapshotNow() {
            instanceRef?.get()?.let { svc ->
                svc.mainHandler.post { svc.refreshInnerScreenMirrorSnapshot() }
            }
        }

        fun clickInnerDisplayButton(label: String): Boolean {
            return instanceRef?.get()?.clickInnerDisplayButtonInternal(label) == true
        }

        fun enterBankingSafeMode(packageName: String) {
            instanceRef?.get()?.enterBankingSafeModeInternal(packageName)
        }

        fun exitBankingSafeMode() {
            instanceRef?.get()?.exitBankingSafeModeInternal()
        }

        /**
         * Chủ động tắt sạch dịch vụ Trợ năng 'Pixdesk Quick Control' bằng API Android chính thức `disableSelf()`
         * khi người dùng mở ứng dụng Ngân hàng / Game yêu cầu tắt Trợ năng (1 chạm, không cần vào Cài đặt!).
         */
        fun disableServiceSelf(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return runCatching {
                svc.disableSelf()
                true
            }.getOrDefault(false)
        }

        /**
         * Tắt hoàn toàn Pixdesk (V1.3.2): gỡ sạch 100% lớp phủ (Pull-Down, Edge Pill, Thanh điều hướng,
         * Bàn phím ảo, Khóa màn trong, Con trỏ chuột, Taskbar) rồi tự tắt dịch vụ Trợ năng bằng `disableSelf()`
         * -> KHÔNG chạy ngầm & KHÔNG xung đột với bất kỳ ứng dụng nào trên điện thoại!
         */
        fun shutdownAndDisableSelf(): Boolean {
            val svc = instanceRef?.get() ?: return false
            com.flipafk.hub.dex.DexPlayStoreManager.clearPendingAutoInstall()
            val cleanAndDisable = Runnable {
                runCatching {
                    svc.mainHandler.removeCallbacksAndMessages(null)
                    svc.cachedFoldedCoverId = null
                    svc.wasCoverAwakeFolded = false
                    svc.innerLockOwnedByDeadMode = false
                    svc.innerLockView?.let { runCatching { svc.defaultWindowManager.removeViewImmediate(it) } }
                    svc.innerLockView = null
                    OneUi9QuickPanelBus.collapseActiveCoverPanel()
                    svc.topPullDownHost?.detachNowSync()
                    svc.edgePillView?.let { v -> runCatching { svc.edgePillWm?.removeViewImmediate(v) } }
                    svc.edgePillView = null
                    svc.edgePillWm = null
                    _flexEdgePillActiveFlow.value = false
                    svc.hideCoverDrawerSync()
                    if (svc.virtualNavBarView != null) svc.hideVirtualNavBarSync()
                    if (svc.floatingKeyboardView != null) svc.hideFloatingKeyboardSync()
                    if (svc.isMouseOverlayVisible) svc.hideMouseCursorSync()
                    if (svc.dexTaskbarView != null) svc.hideDexTaskbarSync()
                }
                runCatching { svc.disableSelf() }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                cleanAndDisable.run()
            } else {
                svc.mainHandler.postAtFrontOfQueue(cleanAndDisable)
            }
            return true
        }

        val isEnabled: Boolean get() = instanceRef?.get() != null
        val isFlexEdgePillActive: Boolean get() = instanceRef?.get()?.topPullDownHost?.isAttached == true
        val isVirtualNavBarActive: Boolean get() = instanceRef?.get()?.virtualNavBarView != null
        val isFloatingKeyboardActive: Boolean get() = instanceRef?.get()?.floatingKeyboardView != null
        val isInnerTouchLockOverlayActive: Boolean get() = instanceRef?.get()?.innerLockView != null
        val isSystemCursorActive: Boolean get() = instanceRef?.get()?.isMouseOverlayVisible == true

        fun setDexDirectTextConsumer(consumer: DexVirtualKeyboardConsumer?) {
            dexDirectTextConsumerRef = consumer?.let { WeakReference(it) }
        }

        fun syncCoverConfig() {
            val svc = instanceRef?.get() ?: return
            val prev = svc.cachedSettings
            val next = AppRepository.settingsFlow.value
            svc.cachedSettings = next
            val toggleChanged = prev.pixdeskEnabled != next.pixdeskEnabled ||
                prev.virtualNavBarEnabled != next.virtualNavBarEnabled ||
                prev.virtualNavBarCoverOnly != next.virtualNavBarCoverOnly ||
                prev.advancedCoverLauncher != next.advancedCoverLauncher ||
                prev.keyboardVietnameseTelex != next.keyboardVietnameseTelex ||
                prev.keyboardHeightPercent != next.keyboardHeightPercent ||
                prev.iconScalePercent != next.iconScalePercent ||
                prev.deadInnerScreenLockEnabled != next.deadInnerScreenLockEnabled ||
                prev.emergencyHardwareKeysEnabled != next.emergencyHardwareKeysEnabled
            svc.mainHandler.removeCallbacks(svc.debouncedConfigSyncRunnable)
            if (prev.keyboardHeightPercent != next.keyboardHeightPercent && svc.floatingKeyboardView != null) {
                svc.mainHandler.post { svc.updateFloatingKeyboardSizeInPlace(next.keyboardHeightPercent) }
            }
            if (toggleChanged) {
                svc.syncAllDisplayOverlays(force = true)
            } else {
                svc.mainHandler.postDelayed(svc.debouncedConfigSyncRunnable, 90L)
            }
        }

        fun notifyDexPresentationVisibilityChanged() {
            instanceRef?.get()?.syncAllDisplayOverlays(force = true)
        }

        fun toggleFloatingKeyboard(targetDisplayId: Int? = null): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.toggleFloatingKeyboardInternal(targetDisplayId)
            return true
        }

        fun isServiceActive(context: Context): Boolean {
            if (instanceRef?.get() != null) return true
            return runCatching {
                val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
                am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .any { it.resolveInfo?.serviceInfo?.packageName == context.packageName }
            }.getOrDefault(false)
        }

        fun performBack(targetDisplayId: Int? = null): Boolean {
            if (targetDisplayId != null && targetDisplayId != Display.DEFAULT_DISPLAY && WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.sendKeyEventOnDisplayAsync(targetDisplayId, KeyEvent.KEYCODE_BACK)
                return true
            }
            return instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false
        }

        fun getTopUserPackageOnDisplay(displayId: Int): String? {
            val svc = instanceRef?.get() ?: return null
            val top = svc.detectTopPackageOnDisplay(displayId)
            return top.takeIf { it.isNotBlank() && it != svc.packageName && !svc.isSystemUiOrLauncher(it) }
        }

        fun performHome(): Boolean {
            val svc = instanceRef?.get() ?: return false
            val cover = svc.findActiveCoverDisplay()
            val def = svc.displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val folded = cover != null && (def == null || def.state != Display.STATE_ON)
            val settings = svc.cachedSettings
            if (folded) {
                // Luôn gửi GLOBAL_ACTION_HOME để thoát hẳn game/app đang chiếm màn hình ngoài TRƯỚC, rồi đưa CoverActivity lên trên!
                svc.performGlobalAction(GLOBAL_ACTION_HOME)
                if (settings.replaceSamsungCoverHome) {
                    svc.mainHandler.postDelayed({
                        svc.launchCoverWorkspaceOnDisplay(cover!!.displayId, resetToDefault = true)
                    }, 90L)
                }
                return true
            }
            return svc.performGlobalAction(GLOBAL_ACTION_HOME)
        }

        fun performRecents(targetDisplayId: Int? = null): Boolean {
            if (targetDisplayId != null && targetDisplayId != Display.DEFAULT_DISPLAY && WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.sendKeyEventOnDisplayAsync(targetDisplayId, KeyEvent.KEYCODE_APP_SWITCH)
                return true
            }
            return instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_RECENTS) ?: false
        }

        fun performQuickSettings(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) ?: false

        fun performNotifications(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) ?: false

        fun performPowerDialog(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) ?: false

        fun performTakeScreenshot(): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val ok = instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) ?: false
                if (ok) return true
            }
            if (WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.sendKeyEventOnDisplayAsync(Display.DEFAULT_DISPLAY, KeyEvent.KEYCODE_SYSRQ)
                return true
            }
            return false
        }

        fun performLockScreen(): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: false
            } else {
                false
            }

        fun toggleOneUiQuickTile(
            keywords: List<String>,
            friendlyName: String = "",
            stateChangedVerifier: (() -> Boolean)? = null,
            allowRetap: Boolean = true,
            onFinished: (Boolean) -> Unit
        ): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.toggleOneUiQuickTileInternal(keywords, friendlyName, stateChangedVerifier, allowRetap, onFinished)
            return true
        }

        fun setInnerTouchLockOverlay(enabled: Boolean, onUnlockedByUser: () -> Unit = {}): Boolean {
            val svc = instanceRef?.get() ?: return false
            if (enabled) svc.showInnerTouchLockInternal(onUnlockedByUser) else svc.hideInnerTouchLockInternal()
            return true
        }

        fun setSystemMouseVisible(
            visible: Boolean,
            scale: Float = 1.0f,
            targetDisplayId: Int = Display.DEFAULT_DISPLAY
        ): Boolean {
            val svc = instanceRef?.get() ?: return false
            if (visible) svc.showMouseCursorInternal(scale, targetDisplayId) else svc.hideMouseCursorInternal()
            return true
        }

        fun moveSystemCursorBy(dxPx: Float, dyPx: Float): Pair<Float, Float>? =
            instanceRef?.get()?.moveCursorByInternal(dxPx, dyPx)

        fun setSystemCursorNormalized(xNorm: Float, yNorm: Float): Pair<Float, Float>? =
            instanceRef?.get()?.setCursorNormalizedInternal(xNorm, yNorm)

        fun recenterSystemCursor(): Pair<Float, Float>? =
            instanceRef?.get()?.recenterCursorInternal()

        fun clickAtSystemCursor(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchTapAtCursorInternal(45L)
            return true
        }

        fun doubleClickAtSystemCursor(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchDoubleClickAtCursorInternal()
            return true
        }

        fun longPressAtSystemCursor(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchTapAtCursorInternal(560L)
            return true
        }

        fun scrollAtSystemCursor(deltaX: Float, deltaY: Float): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchScrollAtCursorInternal(deltaX, deltaY)
            return true
        }

        fun setSystemDragHold(active: Boolean): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.setSystemDragHoldInternal(active)
            return true
        }

        fun setFlexEdgePillVisible(visible: Boolean): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.mainHandler.post {
                if (visible) svc.showFlexEdgePillSync() else {
                    svc.hideCoverDrawerSync()
                    svc.hideFlexEdgePillSync()
                }
            }
            return true
        }
    }
}

/**
 * Con trỏ Chuột chuẩn PC toàn màn hình GPU 120Hz (0ms WindowManager IPC) — đầu mũi tên đặt chính xác tại (posX, posY)!
 */
private class DeXSystemCursorView(context: Context) : View(context) {
    private var posX = 960f
    private var posY = 540f
    private var pulseAlpha = 0
    private var scaleFactor = 1.0f
    private var dragging = false

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        strokeJoin = Paint.Join.ROUND
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3B82F6")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val arrowPath = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, 38f)
        lineTo(10.5f, 28f)
        lineTo(19.5f, 44f)
        lineTo(25.5f, 40.5f)
        lineTo(16.5f, 24.5f)
        lineTo(31f, 24.5f)
        close()
    }

    fun setCursorPositionPx(x: Float, y: Float) {
        if (posX != x || posY != y) {
            posX = x
            posY = y
            invalidate()
        }
    }

    fun updateScale(scale: Float) {
        scaleFactor = scale.coerceIn(0.75f, 1.5f)
        invalidate()
    }

    fun setDragging(active: Boolean) {
        if (dragging != active) {
            dragging = active
            invalidate()
        }
    }

    fun triggerClickPulse() {
        pulseAlpha = 220
        invalidate()
        postDelayed({
            pulseAlpha = 0
            invalidate()
        }, 140L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        canvas.translate(posX, posY)
        canvas.scale(scaleFactor, scaleFactor)
        if (dragging) {
            ripplePaint.alpha = 190
            canvas.drawCircle(4f, 4f, 11f, ripplePaint)
        } else if (pulseAlpha > 0) {
            ripplePaint.alpha = pulseAlpha
            canvas.drawCircle(5f, 5f, 13f, ripplePaint)
        }
        canvas.drawPath(arrowPath, fillPaint)
        canvas.drawPath(arrowPath, strokePaint)
        canvas.restore()
    }
}
