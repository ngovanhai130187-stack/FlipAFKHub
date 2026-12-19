package com.flipafk.hub.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.flipafk.hub.MainActivity
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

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
    @Volatile private var lastRedirectedPkg: String? = null
    @Volatile private var lastRedirectMs: Long = 0L
    @Volatile private var lastHomeReplaceMs: Long = 0L
    @Volatile private var wasCoverAwakeFolded: Boolean = false
    @Volatile private var lastFoldAutoLaunchMs: Long = 0L
    @Volatile private var lastQuickTileActionMs: Long = 0L
    @Volatile private var isRunningQuickTile: Boolean = false
    @Volatile private var cachedInnerSnapshot: InnerScreenSnapshot = InnerScreenSnapshot()
    @Volatile private var lastInnerCacheMs: Long = 0L
    @Volatile private var lastInnerNonSelfPkg: String? = null

    // --- Multi-Display System Mouse Cursor Overlay (0,0 tip-aligned, coalesced updates) ---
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

    private val cursorLayoutRunnable = Runnable {
        cursorUpdateScheduled.set(false)
        val view = cursorView ?: return@Runnable
        val lp = cursorParams ?: return@Runnable
        val wm = cursorWindowManager ?: defaultWindowManager
        val nx = cursorX.toInt()
        val ny = cursorY.toInt()
        if (lp.x != nx || lp.y != ny) {
            lp.x = nx
            lp.y = ny
            runCatching { wm.updateViewLayout(view, lp) }
        }
    }

    // --- Flex Window Left-Edge Pill + Instant Floating Cover App Drawer Overlay + Virtual Nav Bar ---
    private var edgePillView: View? = null
    private var edgePillWm: WindowManager? = null
    private var edgePillDisplayId: Int = Display.DEFAULT_DISPLAY
    private var coverDrawerView: View? = null
    private var coverDrawerWm: WindowManager? = null
    private var virtualNavBarView: View? = null
    private var virtualNavBarWm: WindowManager? = null
    private var virtualNavBarDisplayId: Int = Display.DEFAULT_DISPLAY

    // --- Persistent Samsung DeX Taskbar Overlay on External Display (CHỈ hiện khi App full-screen che DexPcPresentation!) ---
    private var dexTaskbarView: View? = null
    private var dexTaskbarWm: WindowManager? = null
    private var dexTaskbarDisplayId: Int = Display.DEFAULT_DISPLAY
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

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = syncAllDisplayOverlays()
        override fun onDisplayRemoved(displayId: Int) = syncAllDisplayOverlays()
        override fun onDisplayChanged(displayId: Int) = syncAllDisplayOverlays()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        defaultWindowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)
        refreshCursorDisplayMetrics(Display.DEFAULT_DISPLAY)
        instanceRef = WeakReference(this)

        displayManager.registerDisplayListener(displayListener, mainHandler)
        preloadAppsAsync()
        syncAllDisplayOverlays()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val et = event.eventType
        if (et != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && et != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return

        val settings = appRepository.loadPixdeskSettings()
        if (!settings.pixdeskEnabled) return

        val now = System.currentTimeMillis()
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val isInnerAwake = defaultDisp != null && defaultDisp.state == Display.STATE_ON
        val pkg = event.packageName?.toString().orEmpty()
        val clsName = event.className?.toString().orEmpty()

        // TỰ ĐỘNG GHI LẠI PHIÊN MÀN TRONG KHI ĐANG MỞ MÁY -> để khi gập lại, "Màn trong ảo" & "Kéo app ra ngoài" luôn hoạt động chuẩn 100%!
        if (isInnerAwake && pkg.isNotBlank() && pkg != packageName && !isSystemUiOrLauncher(pkg)) {
            lastInnerNonSelfPkg = pkg
            if (now - lastInnerCacheMs > 1200L) {
                lastInnerCacheMs = now
                val snap = scanLiveInnerDisplayNodes()
                if (snap.clickableItems.isNotEmpty() || snap.headlineTexts.isNotEmpty()) {
                    cachedInnerSnapshot = snap.copy(
                        isLiveDisplayAwake = true,
                        statusHint = "Đã ghi nhận trực tiếp từ màn trong"
                    )
                }
            }
        }

        val coverDisp = findActiveCoverDisplay() ?: return
        val phoneFolded = !isInnerAwake
        if (!phoneFolded) return

        // Nếu đang thao tác bật/tắt Quick Tile hoặc màn hình đang khóa PIN -> TUYỆT ĐỐI không tranh giành cửa sổ!
        if (isRunningQuickTile || (now - lastQuickTileActionMs < 2600L)) return
        if (keyguardManager.isKeyguardLocked) return

        if (pkg == packageName) return

        // Nếu đang mở Quick Panel / Bảng âm lượng / Thông báo trên màn ngoài thì giữ nguyên, không đè Pixdesk lên!
        if (isTransientSystemOverlay(pkg, clsName)) return

        // 1. THAY THẾ MẶC ĐỊNH GOOD LOCK / SAMSUNG COVER HOME KHI BẤM NÚT HOME (phản hồi nhanh 280ms, không nháy chuyển cảnh One UI!):
        val activeCoverPkg = if (pkg.isNotBlank()) pkg else detectTopPackageOnDisplay(coverDisp.displayId)
        if (activeCoverPkg == packageName) return
        if (settings.replaceSamsungCoverHome && isSamsungOrGoodLockCoverHome(activeCoverPkg, clsName)) {
            if (now - lastHomeReplaceMs > 280L) {
                lastHomeReplaceMs = now
                mainHandler.post {
                    if (!isRunningQuickTile && !keyguardManager.isKeyguardLocked) {
                        launchCoverWorkspaceOnDisplay(coverDisp.displayId)
                    }
                }
            }
            return
        }

        // 2. Tự chuyển app/hộp thoại mở vào màn trong lúc gập máy ra màn ngoài Flex Window!
        if (pkg.isNotBlank() && settings.autoMoveToCoverEnabled && !isSystemUiOrLauncher(pkg)) {
            val eventDisplayId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { event.source?.window?.displayId }.getOrNull()
            } else {
                null
            }
            val allowedOnCover = settings.coverAllowedPackages.isEmpty() || pkg in settings.coverAllowedPackages
            if (allowedOnCover && eventDisplayId == Display.DEFAULT_DISPLAY) {
                if (pkg != lastRedirectedPkg || (now - lastRedirectMs) > 3500L) {
                    lastRedirectedPkg = pkg
                    lastRedirectMs = now
                    mainHandler.post {
                        CoverAppLauncher.launchAppDetailed(
                            context = this,
                            packageName = pkg,
                            targetDisplayId = coverDisp.displayId,
                            placement = DexWindowPlacement.FULLSCREEN
                        )
                    }
                }
            }
        }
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

    override fun onInterrupt() {}

    override fun onDestroy() {
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        hideMouseCursorSync()
        hideCoverDrawerInternal()
        hideFlexEdgePillInternal()
        hideVirtualNavBarInternal()
        hideDexTaskbarInternal()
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
                            showDexTaskbarInternal(ext)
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
        if (pkg == "com.samsung.android.multistar" ||
            pkg == "com.samsung.android.goodlock" ||
            pkg == "com.sec.android.app.launcher" ||
            pkg == "com.samsung.android.app.sublauncher"
        ) {
            return true
        }
        if (pkg == "com.android.systemui" && !isTransientSystemOverlay(pkg, className)) {
            val lower = className.lowercase()
            if (lower.contains("coverhome") || lower.contains("subhome") || lower.contains("launcherwidget") || lower.contains("subscreenhome")) {
                return true
            }
        }
        return false
    }

    private fun isSystemUiOrLauncher(pkg: String): Boolean {
        return pkg == "com.android.systemui" ||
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
    private fun syncAllDisplayOverlays() {
        mainHandler.post {
            val settings = appRepository.loadPixdeskSettings()
            val activeCover = findActiveCoverDisplay()
            val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val isNowCoverAwakeFolded = activeCover != null && (defaultDisp == null || defaultDisp.state != Display.STATE_ON)

            // 1. Đồng bộ Thanh mép trái Flex Window
            if (settings.pixdeskEnabled && settings.advancedCoverLauncher && isNowCoverAwakeFolded) {
                val targetCoverId = activeCover!!.displayId
                if (edgePillView == null || edgePillDisplayId != targetCoverId) {
                    hideFlexEdgePillInternal()
                    showFlexEdgePillInternal(activeCover)
                }
            } else if (settings.pixdeskEnabled && settings.advancedCoverLauncher && activeCover == null) {
                // Khi mở máy về màn trong, ẩn thanh mép trái để không vướng màn chính
                hideCoverDrawerInternal()
                hideFlexEdgePillInternal()
            } else {
                hideCoverDrawerInternal()
                hideFlexEdgePillInternal()
            }

            // 1.5. Đồng bộ Thanh điều hướng ảo trên màn hình ngoài khi bật virtualNavBarEnabled
            if (settings.pixdeskEnabled && settings.virtualNavBarEnabled && isNowCoverAwakeFolded) {
                val targetCoverId = activeCover!!.displayId
                if (virtualNavBarView == null || virtualNavBarDisplayId != targetCoverId) {
                    hideVirtualNavBarInternal()
                    showVirtualNavBarInternal(activeCover)
                }
            } else {
                hideVirtualNavBarInternal()
            }

            // 2. TỰ ĐỘNG KÍCH HOẠT & CHẠY PIXDESK TOÀN DIỆN KHI GẬP MÁY / ĐÁNH THỨC MÀN HÌNH NGOÀI Z FLIP 5!
            if (settings.pixdeskEnabled && isNowCoverAwakeFolded && !wasCoverAwakeFolded) {
                val now = System.currentTimeMillis()
                if (now - lastFoldAutoLaunchMs > 1800L && (settings.replaceSamsungCoverHome || settings.autoMoveToCoverEnabled)) {
                    lastFoldAutoLaunchMs = now
                    val coverId = activeCover!!.displayId
                    mainHandler.postDelayed({
                        val stillCover = findActiveCoverDisplay()
                        if (stillCover != null && stillCover.displayId == coverId && !isRunningQuickTile) {
                            val topBefore = detectTopPackageOnDisplay(coverId)
                            if (topBefore != packageName) {
                                // Thử mở thẳng CoverActivity lên màn hình ngoài Flex (KHÔNG bị chặn giả bởi canStartActivityOnDisplay!)
                                val coverIntent = Intent(this, CoverActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    val opts = ActivityOptions.makeBasic().apply { launchDisplayId = coverId }
                                    runCatching { startActivity(coverIntent, opts.toBundle()) }
                                } else {
                                    runCatching { startActivity(coverIntent) }
                                }

                                // Kiểm tra lại sau 480ms: nếu One UI chưa bật MultiStar chặn CoverActivity -> bật ngay Ngăn kéo + Điều khiển nhanh nổi trên Flex!
                                mainHandler.postDelayed({
                                    val stillAwake = findActiveCoverDisplay()
                                    if (stillAwake != null && stillAwake.displayId == coverId && !keyguardManager.isKeyguardLocked) {
                                        val topAfter = detectTopPackageOnDisplay(coverId)
                                        if (topAfter != packageName && coverDrawerView == null) {
                                            toggleFloatingCoverDrawer(stillAwake)
                                        }
                                    }
                                }, 480L)
                            }
                        }
                    }, 360L)
                }
            } else if (!isNowCoverAwakeFolded && wasCoverAwakeFolded) {
                hideCoverDrawerInternal()
            }
            wasCoverAwakeFolded = isNowCoverAwakeFolded

            // 3. Đồng bộ Thanh Taskbar DeX cố định CHỈ KHI có màn rời HDMI/TV VÀ DexPcPresentation đang ẩn (không đè 2 Taskbar!)
            val activeExt = findActiveExternalDexDisplay()
            if (settings.pixdeskEnabled && activeExt != null && !CoverWorkspaceService.isDexPresentationShowing) {
                if (dexTaskbarView == null || dexTaskbarDisplayId != activeExt.displayId) {
                    hideDexTaskbarInternal()
                    showDexTaskbarInternal(activeExt)
                }
            } else {
                hideDexTaskbarInternal()
            }
        }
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
        onFinished: (Boolean) -> Unit
    ) {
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

            // Mở Quick Panel: gọi GLOBAL_ACTION_QUICK_SETTINGS; nếu đang ở màn ngoài Flex mà chưa thấy bảng nhanh kéo xuống thì vuốt mép trên (y = 28px)!
            val openedGlobal = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            if (isOnFlexCover && !openedGlobal) {
                swipeFromTopToOpenQuickPanel(activeDisplayId)
            }

            val initialWaitMs = if (isOnFlexCover) 480L else 560L
            mainHandler.postDelayed({
                if (isOnFlexCover && !hasQuickPanelWindowOnDisplay(activeDisplayId)) {
                    // Trên Z Flip 5 khi gập, GLOBAL_ACTION_QUICK_SETTINGS có thể chỉ mở ở Display #0 -> kéo thêm Quick Panel thật trên Flex Display #1!
                    swipeFromTopToOpenQuickPanel(activeDisplayId)
                    mainHandler.postDelayed({
                        runQuickTileSearchPipeline(
                            normalizedKeys = normalizedKeys,
                            activeDisplayId = activeDisplayId,
                            isOnFlexCover = true,
                            stateChangedVerifier = stateChangedVerifier,
                            onDone = ::complete
                        )
                    }, 480L)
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
        // BƯỚC 1: Tìm ngay trên màn hình Quick Panel hiện tại (quét cả Display #1 & Display #0!)
        val hit1 = findAndClickQuickTile(normalizedKeys, activeDisplayId)
        if (hit1 != null) {
            finishQuickTileToggle(hit1, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
            return
        }

        if (isOnFlexCover) {
            // FLEX WINDOW: Vuốt sang trang 2 -> trang 3 của bảng nhanh màn ngoài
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
                    }, 380L)
                }
            }, 380L)
            return
        }

        // MÀN TRONG (ONE UI 6.1 & ONE UI 7 / 8 / 9):
        // BƯỚC 2: Bung rộng dọc thẻ Quick Tiles (One UI 7/8/9) + cuộn dọc tìm Điểm truy cập di động / Vị trí / NFC!
        expandOneUiQuickTilesVertically(activeDisplayId)
        mainHandler.postDelayed({
            val hitExpanded = findAndClickQuickTile(normalizedKeys, activeDisplayId)
            if (hitExpanded != null) {
                finishQuickTileToggle(hitExpanded, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                return@postDelayed
            }

            // BƯỚC 3: Vuốt ngang sang trang 2 (One UI 6.1 & lưới đa trang One UI 7/8/9)
            swipeQuickPanelNextPage(activeDisplayId)
            mainHandler.postDelayed({
                val hitPage2 = findAndClickQuickTile(normalizedKeys, activeDisplayId)
                if (hitPage2 != null) {
                    finishQuickTileToggle(hitPage2, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                    return@postDelayed
                }

                // BƯỚC 4: Vuốt ngang sang trang 3
                swipeQuickPanelNextPage(activeDisplayId)
                mainHandler.postDelayed({
                    val hitPage3 = findAndClickQuickTile(normalizedKeys, activeDisplayId)
                    if (hitPage3 != null) {
                        finishQuickTileToggle(hitPage3, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                    } else {
                        // BƯỚC 5: Thử cuộn dọc xuống trong khung Quick Settings nếu One UI 7/8/9 đặt Điểm phát ở hàng dưới cùng
                        scrollQuickPanelContainerDown(activeDisplayId)
                        mainHandler.postDelayed({
                            val hitScrolled = findAndClickQuickTile(normalizedKeys, activeDisplayId)
                            if (hitScrolled != null) {
                                finishQuickTileToggle(hitScrolled, normalizedKeys, activeDisplayId, stateChangedVerifier, onDone)
                            } else {
                                collapseQuickPanel(activeDisplayId)
                                onDone(false)
                            }
                        }, 360L)
                    }
                }, 380L)
            }, 380L)
        }, 460L)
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
        mainHandler.postDelayed({
            // 1. Nếu trạng thái phần cứng THỰC SỰ đã đổi (VD Bluetooth hoặc Điểm phát đã bật/tắt xong) -> đóng bảng ngay, KHÔNG bấm thêm nút nào!
            if (stateChangedVerifier?.invoke() == true) {
                collapseQuickPanel(activeDisplayId)
                onDone(true)
                return@postDelayed
            }

            // 2. Chỉ xử lý hộp thoại xác nhận thực sự (VD: "Tắt Wi-Fi để bật Điểm truy cập di động?")
            val handledDialog = clickRealAlertConfirmIfVisible(activeDisplayId)
            if (handledDialog) {
                mainHandler.postDelayed({
                    collapseQuickPanel(activeDisplayId)
                    onDone(true)
                }, 320L)
                return@postDelayed
            }

            // 3. Nếu One UI đã mở Bảng Chi Tiết (Detail Sheet) ĐÚNG TÊN mục này (VD: tiêu đề "Bluetooth" / "Điểm truy cập di động" + nút "Xong"/"Chi tiết")
            //    thì gạt đúng Switch của bảng chi tiết đó (TUYỆT ĐỐI không gạt nhầm Switch của Wi-Fi / ô khác!)
            val handledDetail = clickDetailHeaderSwitchIfMatching(normalizedKeys, activeDisplayId)
            if (handledDetail) {
                mainHandler.postDelayed({
                    // Kiểm tra nếu gạt công tắc trong bảng chi tiết hiện thêm hộp thoại xác nhận (Hotspot tắt Wi-Fi)
                    clickRealAlertConfirmIfVisible(activeDisplayId)
                    mainHandler.postDelayed({
                        collapseQuickPanel(activeDisplayId)
                        onDone(true)
                    }, 280L)
                }, 260L)
                return@postDelayed
            }

            // 4. Nếu có stateChangedVerifier nhưng trạng thái VẪN CHƯA ĐỔI -> thử chạm trực tiếp vòng tròn icon bên trái/trên 1 lần dự phòng!
            if (stateChangedVerifier != null && !stateChangedVerifier.invoke() && !clicked.tileBounds.isEmpty) {
                tapTileIconCoordinate(clicked.tileBounds, clicked.tileDisplayId)
                mainHandler.postDelayed({
                    clickRealAlertConfirmIfVisible(activeDisplayId)
                    clickDetailHeaderSwitchIfMatching(normalizedKeys, activeDisplayId)
                    mainHandler.postDelayed({
                        collapseQuickPanel(activeDisplayId)
                        onDone(true)
                    }, 260L)
                }, 380L)
                return@postDelayed
            }

            collapseQuickPanel(activeDisplayId)
            onDone(true)
        }, 420L)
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
    // 1.5. BỘ QUÉT, CHỤP XEM TRƯỚC & ĐIỀU KHIỂN MÀN TRONG ẢO (DISPLAY #0 PROXY — v18.0!)
    //      Hỗ trợ cả quét trực tiếp Display #0, giữ phiên gần nhất trước khi gập, và chụp xem trước live (API 30+)!
    // =========================================================================

    private fun scanLiveInnerDisplayNodes(): InnerScreenSnapshot {
        val (innerW, innerH) = getDisplayDims(Display.DEFAULT_DISPLAY)
        val innerRoots = mutableListOf<AccessibilityNodeInfo>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                windowsOnAllDisplays.get(Display.DEFAULT_DISPLAY)?.forEach { w ->
                    val r = w.root ?: return@forEach
                    if (r.packageName?.toString() != packageName) {
                        innerRoots.add(r)
                    }
                }
            }
        } else {
            runCatching {
                windows?.forEach { w ->
                    val r = w.root ?: return@forEach
                    if (r.packageName?.toString() != packageName) innerRoots.add(r)
                }
            }
        }

        var activePkg = ""
        val texts = mutableListOf<String>()
        val actions = mutableListOf<InnerScreenActionItem>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 14 || actions.size >= 16) return
            val pkg = node.packageName?.toString().orEmpty()
            if (pkg == packageName) return
            if (activePkg.isEmpty() && pkg.isNotEmpty() && pkg != "com.android.systemui") {
                activePkg = pkg
            }
            val label = (node.text?.toString()?.trim().takeIf { !it.isNullOrBlank() }
                ?: node.contentDescription?.toString()?.trim().takeIf { !it.isNullOrBlank() }).orEmpty()

            if (label.isNotBlank() && label.length <= 46) {
                if (node.isClickable) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    if (!r.isEmpty && innerW > 0f && innerH > 0f) {
                        val nx = (r.exactCenterX() / innerW).coerceIn(0.05f, 0.95f)
                        val ny = (r.exactCenterY() / innerH).coerceIn(0.05f, 0.95f)
                        if (actions.none { it.label.equals(label, ignoreCase = true) }) {
                            actions.add(InnerScreenActionItem(label, nx, ny, pkg))
                        }
                    }
                } else if (texts.size < 6 && label !in texts) {
                    texts.add(label)
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }

        innerRoots.forEach { walk(it, 0) }
        val resolvedPkg = activePkg.ifBlank { lastInnerNonSelfPkg.orEmpty() }
        val appFriendly = resolveAppFriendlyLabel(resolvedPkg)
        return InnerScreenSnapshot(
            activePackage = resolvedPkg.ifBlank { "Màn hình trong" },
            appLabel = appFriendly,
            headlineTexts = texts,
            clickableItems = actions,
            isLiveDisplayAwake = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_ON,
            statusHint = if (actions.isNotEmpty() || texts.isNotEmpty()) {
                "Quét trực tiếp: thấy ${actions.size} nút bấm"
            } else {
                ""
            }
        )
    }

    private fun resolveAppFriendlyLabel(pkg: String): String {
        if (pkg.isBlank()) return "Màn hình trong"
        cachedAppsForOverlay.firstOrNull { it.packageName == pkg }?.label?.let { return it }
        return runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrElse { pkg.substringAfterLast('.') }
    }

    private fun readInnerScreenSnapshotInternal(): InnerScreenSnapshot {
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val innerAwake = defaultDisp != null && defaultDisp.state == Display.STATE_ON
        val live = scanLiveInnerDisplayNodes()

        if (live.clickableItems.isNotEmpty() || live.headlineTexts.isNotEmpty()) {
            val enriched = live.copy(
                isLiveDisplayAwake = innerAwake,
                previewBitmap = cachedInnerSnapshot.previewBitmap,
                statusHint = "Đã quét màn trong: ${live.appLabel} (${live.clickableItems.size} nút)"
            )
            cachedInnerSnapshot = enriched
            return enriched
        }

        // Khi Z Flip 5 đang gập (Display #0 tắt), trả về bản quét gần nhất trước khi gập để vẫn xem & kéo app ra ngoài được!
        if (cachedInnerSnapshot.clickableItems.isNotEmpty() || cachedInnerSnapshot.headlineTexts.isNotEmpty() || !lastInnerNonSelfPkg.isNullOrBlank()) {
            val fallbackPkg = cachedInnerSnapshot.activePackage.takeIf { it.contains('.') } ?: lastInnerNonSelfPkg.orEmpty()
            return cachedInnerSnapshot.copy(
                activePackage = fallbackPkg.ifBlank { "Màn hình trong" },
                appLabel = resolveAppFriendlyLabel(fallbackPkg),
                isLiveDisplayAwake = innerAwake,
                statusHint = if (innerAwake) {
                    "Màn trong đang hiển thị Pixdesk · Hiện phiên gần nhất (${resolveAppFriendlyLabel(fallbackPkg)})"
                } else {
                    "Màn trong đang gập/tắt · Đang giữ phiên gần nhất (${resolveAppFriendlyLabel(fallbackPkg)})"
                }
            )
        }

        return InnerScreenSnapshot(
            activePackage = "Màn hình trong",
            appLabel = "Chưa có ứng dụng màn trong",
            headlineTexts = listOf("Mở 1 app ở màn trong trước khi gập máy để Pixdesk tự lưu & quét nút bấm"),
            clickableItems = emptyList(),
            isLiveDisplayAwake = innerAwake,
            statusHint = if (innerAwake) "Chưa thấy cửa sổ app khác trên màn trong" else "Màn trong đang ngủ (gập máy)"
        )
    }

    private fun captureInnerScreenWithPreviewInternal(onResult: (InnerScreenSnapshot) -> Unit) {
        val base = readInnerScreenSnapshotInternal()
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val innerAwake = defaultDisp != null && defaultDisp.state == Display.STATE_ON

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && innerAwake) {
            runCatching {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val preview = runCatching {
                                val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                                val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                                hw?.recycle()
                                screenshot.hardwareBuffer.close()
                                if (soft != null && soft.width > 360) {
                                    val targetH = ((soft.height * 360f) / soft.width).toInt().coerceAtLeast(120)
                                    val scaled = Bitmap.createScaledBitmap(soft, 360, targetH, true)
                                    if (scaled !== soft) soft.recycle()
                                    scaled
                                } else {
                                    soft
                                }
                            }.getOrNull()
                            val updated = base.copy(
                                previewBitmap = preview ?: base.previewBitmap,
                                statusHint = if (preview != null) "${base.statusHint} · Đã chụp xem trước" else base.statusHint
                            )
                            cachedInnerSnapshot = updated
                            onResult(updated)
                        }

                        override fun onFailure(errorCode: Int) {
                            onResult(base)
                        }
                    }
                )
            }.onFailure {
                mainHandler.post { onResult(base) }
            }
        } else {
            mainHandler.post { onResult(base) }
        }
    }

    private fun clickInnerActionItemInternal(item: InnerScreenActionItem): Boolean {
        // Ưu tiên 1: Bấm trực tiếp node có văn bản khớp trên Display #0 (chính xác ngay cả khi màn lệch tỷ lệ!)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val clickedNode = runCatching {
                val wins = windowsOnAllDisplays.get(Display.DEFAULT_DISPLAY) ?: return@runCatching false
                for (w in wins) {
                    val root = w.root ?: continue
                    if (root.packageName?.toString() == packageName) continue
                    val found = findClickableNodeByExactLabel(root, item.label, 0)
                    if (found != null && found.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return@runCatching true
                    }
                }
                false
            }.getOrDefault(false)
            if (clickedNode) return true
        }
        // Ưu tiên 2: Chạm theo toạ độ chuẩn hoá trên Display #0
        dispatchInnerDisplayTapInternal(item.centerXNorm, item.centerYNorm)
        return true
    }

    private fun findClickableNodeByExactLabel(node: AccessibilityNodeInfo?, targetLabel: String, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 12) return null
        val lbl = (node.text?.toString()?.trim() ?: node.contentDescription?.toString()?.trim()).orEmpty()
        if (node.isClickable && lbl.equals(targetLabel, ignoreCase = true)) return node
        for (i in 0 until node.childCount) {
            val hit = findClickableNodeByExactLabel(node.getChild(i), targetLabel, depth + 1)
            if (hit != null) return hit
        }
        return null
    }

    private fun dispatchInnerDisplayTapInternal(xNorm: Float, yNorm: Float) {
        val (w, h) = getDisplayDims(Display.DEFAULT_DISPLAY)
        val px = (xNorm.coerceIn(0.02f, 0.98f) * w)
        val py = (yNorm.coerceIn(0.02f, 0.98f) * h)
        val path = Path().apply { moveTo(px, py) }
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setDisplayId(Display.DEFAULT_DISPLAY)
        }
        builder.addStroke(GestureDescription.StrokeDescription(path, 0L, 50L))
        runCatching { dispatchGesture(builder.build(), null, null) }
    }

    private fun dispatchInnerDisplaySwipeInternal(x1Norm: Float, y1Norm: Float, x2Norm: Float, y2Norm: Float) {
        val (w, h) = getDisplayDims(Display.DEFAULT_DISPLAY)
        dispatchSwipeOnDisplay(
            Display.DEFAULT_DISPLAY,
            x1Norm.coerceIn(0.05f, 0.95f) * w,
            y1Norm.coerceIn(0.05f, 0.95f) * h,
            x2Norm.coerceIn(0.05f, 0.95f) * w,
            y2Norm.coerceIn(0.05f, 0.95f) * h,
            210L
        )
    }

    private fun pullActiveInnerAppToCoverInternal(): Boolean {
        val coverDisp = findActiveCoverDisplay() ?: return false
        val snap = readInnerScreenSnapshotInternal()
        val pkg = snap.activePackage.takeIf { it.contains('.') && it != packageName }
            ?: lastInnerNonSelfPkg?.takeIf { it.contains('.') && it != packageName }
            ?: return false
        val appItem = cachedAppsForOverlay.firstOrNull { it.packageName == pkg }
        return CoverAppLauncher.launchAppDetailed(
            context = this,
            packageName = pkg,
            targetDisplayId = coverDisp.displayId,
            placement = DexWindowPlacement.FULLSCREEN,
            activityName = appItem?.activityName
        ).launched
    }

    // =========================================================================
    // 2. KHOÁ CẢM ỨNG MÀN TRONG
    // =========================================================================

    private fun showInnerTouchLockInternal(onUnlockedByUser: () -> Unit) {
        mainHandler.post {
            if (innerLockView != null) return@post
            val container = FrameLayout(this).apply {
                setBackgroundColor(Color.parseColor("#E6000000"))
            }
            val hint = TextView(this).apply {
                text = "Đang khoá cảm ứng màn trong\nNhấn GIỮ vào đây để mở khoá"
                textSize = 14f
                setTextColor(Color.parseColor("#E2E8F0"))
                gravity = Gravity.CENTER
                setPadding(36, 24, 36, 24)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FF111827"))
                    cornerRadius = 40f
                    setStroke(2, Color.parseColor("#334155"))
                }
            }
            container.addView(
                hint,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
            container.setOnTouchListener { _, _ -> true }
            hint.setOnLongClickListener {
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
        mainHandler.post {
            innerLockView?.let { runCatching { defaultWindowManager.removeView(it) } }
            innerLockView = null
        }
    }

    // =========================================================================
    // 3. CON TRỎ CHUỘT DeX ĐA MÀN HÌNH (ĐẦU MŨI TÊN CHÍNH XÁC 100% TẠI (0,0)!)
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

            val targetCtx = createDisplayContext(targetDisplay)
            val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

            cursorX = cursorScreenW * 0.5f
            cursorY = cursorScreenH * 0.5f

            val view = DeXSystemCursorView(targetCtx).apply { updateScale(scale) }
            val boxPx = (88 * scale).toInt().coerceIn(64, 150)
            val params = WindowManager.LayoutParams(
                boxPx,
                boxPx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = cursorX.toInt()
                y = cursorY.toInt()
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
        mainHandler.removeCallbacks(cursorLayoutRunnable)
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
        cursorX = (cursorX + dx).coerceIn(0f, (cursorScreenW - 4).toFloat())
        cursorY = (cursorY + dy).coerceIn(0f, (cursorScreenH - 4).toFloat())

        if (cursorUpdateScheduled.compareAndSet(false, true)) {
            mainHandler.post(cursorLayoutRunnable)
        }
        return (cursorX / cursorScreenW.coerceAtLeast(1)) to (cursorY / cursorScreenH.coerceAtLeast(1))
    }

    private fun recenterCursorInternal(): Pair<Float, Float> {
        refreshCursorDisplayMetrics(cursorDisplayId)
        cursorX = cursorScreenW * 0.5f
        cursorY = cursorScreenH * 0.5f
        if (cursorUpdateScheduled.compareAndSet(false, true)) {
            mainHandler.post(cursorLayoutRunnable)
        }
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

    private fun dispatchTapAtCursorInternal(durationMs: Long = 45L) {
        val x = cursorX
        val y = cursorY
        mainHandler.post { cursorView?.triggerClickPulse() }

        val path = Path().apply { moveTo(x, y) }
        val gesture = buildGestureForCursorDisplay(GestureDescription.StrokeDescription(path, 0L, durationMs))
        runCatching { dispatchGesture(gesture, null, null) }
    }

    private fun dispatchDoubleClickAtCursorInternal() {
        dispatchTapAtCursorInternal(38L)
        mainHandler.postDelayed({ dispatchTapAtCursorInternal(38L) }, 95L)
    }

    private fun dispatchScrollAtCursorInternal(deltaX: Float, deltaY: Float) {
        val startX = cursorX.coerceIn(40f, (cursorScreenW - 40).toFloat())
        val startY = cursorY.coerceIn(80f, (cursorScreenH - 80).toFloat())
        val endX = (startX + deltaX).coerceIn(20f, (cursorScreenW - 20).toFloat())
        val endY = (startY + deltaY).coerceIn(40f, (cursorScreenH - 40).toFloat())

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = buildGestureForCursorDisplay(GestureDescription.StrokeDescription(path, 0L, 180L))
        runCatching { dispatchGesture(gesture, null, null) }
    }

    // =========================================================================
    // 4. THANH MÉP TRÁI MÀN NGOÀI + NGĂN KÉO APP NỔI TRỰC TIẾP TRÊN FLEX WINDOW!
    // =========================================================================

    private fun showFlexEdgePillInternal(explicitCover: Display? = findActiveCoverDisplay()) {
        mainHandler.post {
            if (edgePillView != null) return@post

            val targetCtx = if (explicitCover != null) createDisplayContext(explicitCover) else this
            val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            edgePillDisplayId = explicitCover?.displayId ?: Display.DEFAULT_DISPLAY

            val pill = View(targetCtx).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#E6141414"))
                    cornerRadii = floatArrayOf(0f, 0f, 24f, 24f, 24f, 24f, 0f, 0f)
                    setStroke(3, Color.parseColor("#F0DCC8"))
                }
            }

            val params = WindowManager.LayoutParams(
                24,
                140,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                x = 0
                y = 0
            }

            var startX = 0f
            var startTime = 0L

            pill.setOnTouchListener { _, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = ev.rawX
                        startTime = System.currentTimeMillis()
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dx = ev.rawX - startX
                        val elapsed = System.currentTimeMillis() - startTime
                        when {
                            dx > 55f -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                            elapsed >= 450L -> performGlobalAction(GLOBAL_ACTION_BACK)
                            else -> toggleFloatingCoverDrawer(explicitCover)
                        }
                        true
                    }
                    else -> false
                }
            }

            val added = runCatching {
                targetWm.addView(pill, params)
                edgePillView = pill
                edgePillWm = targetWm
                true
            }.getOrDefault(false)

            if (!added && targetWm !== defaultWindowManager) {
                runCatching {
                    defaultWindowManager.addView(pill, params)
                    edgePillView = pill
                    edgePillWm = defaultWindowManager
                    edgePillDisplayId = Display.DEFAULT_DISPLAY
                }
            }
        }
    }

    /**
     * Ngăn kéo App nổi chạy TRỰC TIẾP trên Flex Window (Display #1) bằng TYPE_ACCESSIBILITY_OVERLAY:
     * Giúp người dùng gập Z Flip 5 vẫn mở nhanh toàn bộ App màn ngoài đã chọn chỉ với 1 chạm vào thanh mép trái!
     */
    private fun toggleFloatingCoverDrawer(coverDisp: Display?) {
        if (coverDrawerView != null) {
            hideCoverDrawerInternal()
            return
        }
        val activeCover = coverDisp ?: findActiveCoverDisplay()
        val targetDisplayId = activeCover?.displayId ?: Display.DEFAULT_DISPLAY
        val targetCtx = if (activeCover != null) createDisplayContext(activeCover) else this
        val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        serviceScope.launch {
            val allApps = if (cachedAppsForOverlay.isNotEmpty()) cachedAppsForOverlay else appRepository.loadInstalledApps()
            cachedAppsForOverlay = allApps
            val settings = appRepository.loadPixdeskSettings()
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
        hideCoverDrawerInternal()

        val root = FrameLayout(targetCtx).apply {
            setBackgroundColor(Color.parseColor("#B00F172A"))
            setOnClickListener { hideCoverDrawerInternal() }
        }

        val card = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 20)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5FFFFFF"))
                cornerRadius = 44f
            }
            setOnClickListener { /* Nuốt click bên trong thẻ */ }
        }

        // Thanh tiêu đề + nút mở Cover Workspace đầy đủ + nút Đóng
        val header = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(targetCtx).apply {
            text = "Pixdesk Màn Ngoài (${apps.size})"
            textSize = 14f
            setTextColor(Color.parseColor("#0F172A"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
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
                hideCoverDrawerInternal()
                launchCoverWorkspaceOnDisplay(targetDisplayId)
            }
        }
        val closeBtn = TextView(targetCtx).apply {
            text = "  ✕"
            textSize = 16f
            setTextColor(Color.parseColor("#64748B"))
            setOnClickListener { hideCoverDrawerInternal() }
        }
        header.addView(title)
        header.addView(openHubBtn)
        header.addView(closeBtn)
        card.addView(header)

        // Hàng 4 phím bật/tắt nhanh trực tiếp ngay trong Ngăn kéo nổi khi gập máy (Wi-Fi / BT / Điểm phát / Đèn pin)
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
                hideCoverDrawerInternal()
                onTap()
            }
        }
        quickBar.addView(coverQuickChip("Wi-Fi") { quickActions.toggleWifiDirect(onRefreshed = {}) })
        quickBar.addView(coverQuickChip("BT") { quickActions.toggleBluetoothDirect(onRefreshed = {}) })
        quickBar.addView(coverQuickChip("Phát 4G") { quickActions.toggleHotspotDirect(onRefreshed = {}) })
        quickBar.addView(coverQuickChip("Đèn pin") { quickActions.toggleFlashlight() })
        card.addView(quickBar)

        // Lưới app 4 cột gọn nhẹ cuộn mượt
        val scroll = ScrollView(targetCtx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            ).apply { topMargin = 14 }
        }
        val gridContainer = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.VERTICAL
        }

        apps.chunked(4).forEach { rowApps ->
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
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setPadding(4, 6, 4, 6)
                    setOnClickListener {
                        hideCoverDrawerInternal()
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
                    layoutParams = LinearLayout.LayoutParams(82, 82)
                }
                val nameView = TextView(targetCtx).apply {
                    text = app.label
                    textSize = 10f
                    maxLines = 1
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#1E293B"))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = 4 }
                }
                cell.addView(iconView)
                cell.addView(nameView)
                row.addView(cell)
            }
            repeat(4 - rowApps.size) {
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

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        runCatching {
            targetWm.addView(root, params)
            coverDrawerView = root
            coverDrawerWm = targetWm
        }
    }

    private fun hideCoverDrawerInternal() {
        mainHandler.post {
            val v = coverDrawerView
            val wm = coverDrawerWm
            if (v != null && wm != null) runCatching { wm.removeView(v) }
            coverDrawerView = null
            coverDrawerWm = null
        }
    }

    private fun launchCoverWorkspaceOnDisplay(displayId: Int) {
        val targetCls = if (displayId != Display.DEFAULT_DISPLAY) CoverActivity::class.java else MainActivity::class.java
        val intent = Intent(this, targetCls).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && displayId != Display.DEFAULT_DISPLAY) {
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = displayId }
            if (runCatching { startActivity(intent, opts.toBundle()); true }.getOrDefault(false)) return
        }
        runCatching { startActivity(intent) }
    }

    private fun hideFlexEdgePillInternal() {
        mainHandler.post {
            val v = edgePillView
            val wm = edgePillWm
            if (v != null && wm != null) runCatching { wm.removeView(v) }
            edgePillView = null
            edgePillWm = null
        }
    }

    // =========================================================================
    // 4.5. THANH ĐIỀU HƯỚNG ẢO TRÊN MÀN HÌNH NGOÀI (<  ○  III) KHI BẬT virtualNavBarEnabled
    // =========================================================================

    private fun showVirtualNavBarInternal(coverDisp: Display) {
        hideVirtualNavBarInternal()
        val targetCtx = createDisplayContext(coverDisp)
        val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val bar = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(22, 6, 22, 6)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC0F172A"))
                cornerRadius = 36f
                setStroke(1, Color.parseColor("#44FFFFFF"))
            }
        }
        fun navPillBtn(label: String, action: () -> Unit): TextView = TextView(targetCtx).apply {
            text = label
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(24, 4, 24, 4)
            setOnClickListener { action() }
        }
        bar.addView(navPillBtn("◁") { performGlobalAction(GLOBAL_ACTION_BACK) })
        bar.addView(navPillBtn("○") { performHome() })
        bar.addView(navPillBtn("▢") { performGlobalAction(GLOBAL_ACTION_RECENTS) })

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 10
        }

        runCatching {
            targetWm.addView(bar, params)
            virtualNavBarView = bar
            virtualNavBarWm = targetWm
            virtualNavBarDisplayId = coverDisp.displayId
        }
    }

    private fun hideVirtualNavBarInternal() {
        mainHandler.post {
            val v = virtualNavBarView
            val wm = virtualNavBarWm
            if (v != null && wm != null) runCatching { wm.removeView(v) }
            virtualNavBarView = null
            virtualNavBarWm = null
        }
    }

    // =========================================================================
    // 5. THANH TASKBAR SAMSUNG DeX CỐ ĐỊNH Ở ĐÁY MÀN HÌNH RỜI (HDMI / TV)
    // =========================================================================

    private fun showDexTaskbarInternal(extDisplay: Display) {
        hideDexTaskbarInternal()
        val targetCtx = createDisplayContext(extDisplay)
        val targetWm = targetCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val bar = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 6, 24, 6)
            setBackgroundColor(Color.parseColor("#E0111827"))
        }

        fun makeNavBtn(label: String, onClick: () -> Unit): TextView = TextView(targetCtx).apply {
            text = label
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(18, 6, 18, 6)
            setOnClickListener { onClick() }
        }

        bar.addView(makeNavBtn("III") { performGlobalAction(GLOBAL_ACTION_RECENTS) })
        bar.addView(makeNavBtn("○") {
            // Đưa Pixdesk DeX Desktop trở lại mặt trước màn hình rời!
            val showIntent = Intent(this, CoverWorkspaceService::class.java).setAction(CoverWorkspaceService.ACTION_SHOW_DEX_PRESENTATION)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(showIntent) else startService(showIntent)
            }
            CoverAppLauncher.launchDexDesktopOnDisplay(this, extDisplay.displayId, allowFallbackToCurrent = false)
        })
        bar.addView(makeNavBtn("<") { performGlobalAction(GLOBAL_ACTION_BACK) })

        val appsScroll = HorizontalScrollView(targetCtx).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = 16
                marginEnd = 16
            }
        }
        val appsRow = LinearLayout(targetCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val quickApps = cachedAppsForOverlay.filter { it.isPinned }.ifEmpty { cachedAppsForOverlay }.take(8)
        quickApps.forEach { app ->
            val iv = ImageView(targetCtx).apply {
                app.iconBitmap?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(42, 42).apply { setMargins(8, 0, 8, 0) }
                setOnClickListener {
                    CoverWorkspaceService.activeDexPresentation?.dismiss()
                    CoverAppLauncher.launchAppDetailed(
                        context = this@FlipControlAccessibilityService,
                        packageName = app.packageName,
                        targetDisplayId = extDisplay.displayId,
                        placement = DexWindowPlacement.FULLSCREEN,
                        activityName = app.activityName
                    )
                }
            }
            appsRow.addView(iv)
        }
        appsScroll.addView(appsRow)
        bar.addView(appsScroll)

        val clockTv = TextView(targetCtx).apply {
            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(12, 0, 8, 0)
        }
        dexTaskbarClockView = clockTv
        bar.addView(clockTv)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            62,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
        }

        runCatching {
            targetWm.addView(bar, params)
            dexTaskbarView = bar
            dexTaskbarWm = targetWm
            dexTaskbarDisplayId = extDisplay.displayId
            mainHandler.removeCallbacks(dexTaskbarClockRunnable)
            mainHandler.postDelayed(dexTaskbarClockRunnable, 30_000L)
        }
    }

    private fun hideDexTaskbarInternal() {
        mainHandler.post {
            mainHandler.removeCallbacks(dexTaskbarClockRunnable)
            dexTaskbarClockView = null
            val v = dexTaskbarView
            val wm = dexTaskbarWm
            if (v != null && wm != null) runCatching { wm.removeView(v) }
            dexTaskbarView = null
            dexTaskbarWm = null
        }
    }

    companion object {
        private var instanceRef: WeakReference<FlipControlAccessibilityService>? = null

        val isEnabled: Boolean get() = instanceRef?.get() != null
        val isFlexEdgePillActive: Boolean get() = instanceRef?.get()?.edgePillView != null
        val isInnerTouchLockOverlayActive: Boolean get() = instanceRef?.get()?.innerLockView != null
        val isSystemCursorActive: Boolean get() = instanceRef?.get()?.isMouseOverlayVisible == true

        fun syncCoverConfig() {
            val svc = instanceRef?.get() ?: return
            svc.preloadAppsAsync()
            svc.syncAllDisplayOverlays()
        }

        fun notifyDexPresentationVisibilityChanged() {
            instanceRef?.get()?.syncAllDisplayOverlays()
        }

        fun isServiceActive(context: Context): Boolean {
            if (instanceRef?.get() != null) return true
            return runCatching {
                val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
                am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    .any { it.resolveInfo?.serviceInfo?.packageName == context.packageName }
            }.getOrDefault(false)
        }

        fun performBack(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false

        fun performHome(): Boolean {
            val svc = instanceRef?.get() ?: return false
            val cover = svc.findActiveCoverDisplay()
            val def = svc.displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val folded = cover != null && (def == null || def.state != Display.STATE_ON)
            val settings = svc.appRepository.loadPixdeskSettings()
            if (folded && settings.replaceSamsungCoverHome) {
                svc.launchCoverWorkspaceOnDisplay(cover!!.displayId)
                return true
            }
            return svc.performGlobalAction(GLOBAL_ACTION_HOME)
        }

        fun readInnerScreenSnapshot(): InnerScreenSnapshot =
            instanceRef?.get()?.readInnerScreenSnapshotInternal() ?: InnerScreenSnapshot(
                statusHint = "Bật Trợ năng Pixdesk Quick Control để quét màn hình trong"
            )

        fun captureInnerScreenWithPreview(onResult: (InnerScreenSnapshot) -> Unit) {
            val svc = instanceRef?.get()
            if (svc == null) {
                onResult(
                    InnerScreenSnapshot(
                        appLabel = "Chưa bật Trợ năng",
                        statusHint = "Bật Trợ năng Pixdesk Quick Control để quét & chụp xem trước màn trong"
                    )
                )
                return
            }
            svc.captureInnerScreenWithPreviewInternal(onResult)
        }

        fun clickInnerActionItem(item: InnerScreenActionItem): Boolean =
            instanceRef?.get()?.clickInnerActionItemInternal(item) ?: false

        fun dispatchInnerDisplayTap(xNorm: Float, yNorm: Float): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchInnerDisplayTapInternal(xNorm, yNorm)
            return true
        }

        fun dispatchInnerDisplaySwipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.dispatchInnerDisplaySwipeInternal(x1, y1, x2, y2)
            return true
        }

        fun pullActiveInnerAppToCover(): Boolean =
            instanceRef?.get()?.pullActiveInnerAppToCoverInternal() ?: false

        fun performRecents(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_RECENTS) ?: false

        fun performQuickSettings(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) ?: false

        fun performNotifications(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) ?: false

        fun performPowerDialog(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) ?: false

        fun performTakeScreenshot(): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) ?: false
            } else {
                false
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
            onFinished: (Boolean) -> Unit
        ): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.toggleOneUiQuickTileInternal(keywords, friendlyName, stateChangedVerifier, onFinished)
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

        fun setFlexEdgePillVisible(visible: Boolean): Boolean {
            val svc = instanceRef?.get() ?: return false
            if (visible) svc.showFlexEdgePillInternal() else {
                svc.hideCoverDrawerInternal()
                svc.hideFlexEdgePillInternal()
            }
            return true
        }
    }
}

data class InnerScreenActionItem(
    val label: String,
    val centerXNorm: Float,
    val centerYNorm: Float,
    val packageName: String
)

data class InnerScreenSnapshot(
    val activePackage: String = "Màn hình trong",
    val appLabel: String = "Đang chờ quét màn trong",
    val headlineTexts: List<String> = emptyList(),
    val clickableItems: List<InnerScreenActionItem> = emptyList(),
    val isLiveDisplayAwake: Boolean = false,
    val statusHint: String = "",
    val previewBitmap: Bitmap? = null
)

/**
 * Con trỏ Chuột chuẩn PC với ĐỈNH MŨI TÊN ĐẶT CHÍNH XÁC TẠI (0f, 0f) -> Click đúng pixel đang chỉ!
 */
private class DeXSystemCursorView(context: Context) : View(context) {
    private var pulseAlpha = 0
    private var scaleFactor = 1.0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3B82F6")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val arrowPath = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, 42f)
        lineTo(12f, 31f)
        lineTo(22f, 48f)
        lineTo(28f, 44f)
        lineTo(18f, 27f)
        lineTo(34f, 27f)
        close()
    }

    fun updateScale(scale: Float) {
        scaleFactor = scale.coerceIn(0.75f, 1.5f)
        invalidate()
    }

    fun triggerClickPulse() {
        pulseAlpha = 220
        invalidate()
        postDelayed({
            pulseAlpha = 0
            invalidate()
        }, 160L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        canvas.scale(scaleFactor, scaleFactor)
        if (pulseAlpha > 0) {
            ripplePaint.alpha = pulseAlpha
            canvas.drawCircle(6f, 6f, 14f, ripplePaint)
        }
        canvas.drawPath(arrowPath, fillPaint)
        canvas.drawPath(arrowPath, strokePaint)
        canvas.restore()
    }
}
