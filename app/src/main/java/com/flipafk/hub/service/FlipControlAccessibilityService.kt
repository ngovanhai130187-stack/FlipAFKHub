package com.flipafk.hub.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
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
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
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
    private lateinit var appRepository: AppRepository
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var cachedAppsForOverlay: List<AppItem> = emptyList()
    @Volatile private var lastRedirectedPkg: String? = null
    @Volatile private var lastRedirectMs: Long = 0L
    @Volatile private var lastHomeReplaceMs: Long = 0L
    @Volatile private var wasPhoneFolded: Boolean = false
    @Volatile private var lastFoldAutoLaunchMs: Long = 0L
    @Volatile private var lastQuickTileActionMs: Long = 0L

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

    // --- Flex Window Left-Edge Pill + Instant Floating Cover App Drawer Overlay ---
    private var edgePillView: View? = null
    private var edgePillWm: WindowManager? = null
    private var edgePillDisplayId: Int = Display.DEFAULT_DISPLAY
    private var coverDrawerView: View? = null
    private var coverDrawerWm: WindowManager? = null

    // --- Persistent Samsung DeX Taskbar Overlay on External Display ---
    private var dexTaskbarView: View? = null
    private var dexTaskbarWm: WindowManager? = null
    private var dexTaskbarDisplayId: Int = Display.DEFAULT_DISPLAY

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
        appRepository = AppRepository(applicationContext)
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

        val coverDisp = findActiveCoverDisplay() ?: return
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val phoneFolded = defaultDisp == null || defaultDisp.state == Display.STATE_OFF
        if (!phoneFolded) return

        val now = System.currentTimeMillis()

        // Nếu đang thao tác bấm Quick Tile thì tạm bỏ qua 2 giây để không tranh giành cửa sổ với Quick Panel!
        if (now - lastQuickTileActionMs < 2200L) return

        val pkg = event.packageName?.toString().orEmpty()
        val clsName = event.className?.toString().orEmpty()
        if (pkg == packageName) return

        // 1. THAY THẾ MẶC ĐỊNH GOOD LOCK / SAMSUNG COVER WIDGET KHI BẤM NÚT HOME (video 01:46 & 02:21):
        // Kiểm tra cả event package lẫn cửa sổ đang hoạt động trên Display #1 qua windowsOnAllDisplays!
        val activeCoverPkg = if (pkg.isNotBlank()) pkg else detectTopPackageOnDisplay(coverDisp.displayId)
        if (settings.replaceSamsungCoverHome && isSamsungOrGoodLockCoverHome(activeCoverPkg, clsName)) {
            if (now - lastHomeReplaceMs > 700L) {
                lastHomeReplaceMs = now
                mainHandler.post {
                    launchCoverWorkspaceOnDisplay(coverDisp.displayId)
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
        }
    }

    private fun isSamsungOrGoodLockCoverHome(pkg: String, className: String): Boolean {
        if (pkg == "com.samsung.android.multistar" ||
            pkg == "com.samsung.android.goodlock" ||
            pkg == "com.sec.android.app.launcher" ||
            pkg == "com.samsung.android.app.sublauncher"
        ) {
            return true
        }
        if (pkg == "com.android.systemui") {
            val lower = className.lowercase()
            if (lower.contains("subscreen") || lower.contains("coverhome") || lower.contains("subhome") || lower.contains("launcherwidget")) {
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
        return displayManager.displays.firstOrNull { disp ->
            disp.state != Display.STATE_OFF && DisplayProfile.isBuiltInCoverDisplay(disp)
        }
    }

    private fun findActiveExternalDexDisplay(): Display? {
        val presentationIds = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
            .map { it.displayId }
            .toSet()

        return displayManager.displays.firstOrNull { disp ->
            DisplayProfile.isRealExternalDisplay(disp, presentationIds)
        }
    }

    /**
     * Tự động đồng bộ khi gập/mở Z Flip 5 hoặc cắm/rút màn rời HDMI/TV:
     * - Khi vừa GẬP MÁY (Display #0 tắt -> Display #1 sáng): TỰ ĐỘNG khởi chạy Pixdesk trên màn ngoài Flex Window!
     * - Gắn Thanh mép trái Flex & Ngăn kéo App nổi đúng Display #1
     * - Gắn Thanh Taskbar DeX cố định CHỈ KHI có màn hình rời HDMI/TV thực sự đang kết nối!
     */
    private fun syncAllDisplayOverlays() {
        mainHandler.post {
            val settings = appRepository.loadPixdeskSettings()
            val activeCover = findActiveCoverDisplay()
            val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val isNowFolded = activeCover != null && (defaultDisp == null || defaultDisp.state == Display.STATE_OFF)

            // 1. Đồng bộ Thanh mép trái Flex Window đúng lên màn hình ngoài đang sáng
            if (settings.pixdeskEnabled && settings.advancedCoverLauncher) {
                val targetCoverId = activeCover?.displayId ?: Display.DEFAULT_DISPLAY
                if (edgePillView == null || edgePillDisplayId != targetCoverId) {
                    hideFlexEdgePillInternal()
                    showFlexEdgePillInternal(activeCover)
                }
            } else {
                hideCoverDrawerInternal()
                hideFlexEdgePillInternal()
            }

            // 2. TỰ ĐỘNG KÍCH HOẠT & CHẠY PIXDESK KHI VỪA GẬP MÁY Z FLIP 5!
            if (settings.pixdeskEnabled && isNowFolded && !wasPhoneFolded) {
                val now = System.currentTimeMillis()
                if (now - lastFoldAutoLaunchMs > 2000L && (settings.replaceSamsungCoverHome || settings.autoMoveToCoverEnabled)) {
                    lastFoldAutoLaunchMs = now
                    val coverId = activeCover!!.displayId
                    mainHandler.postDelayed({
                        val stillCover = findActiveCoverDisplay()
                        if (stillCover != null && stillCover.displayId == coverId) {
                            val coverIntent = Intent(this, CoverActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                            val launchedActivity = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                                CoverAppLauncher.canStartActivityOnDisplay(this, coverId, coverIntent)
                            ) {
                                val opts = ActivityOptions.makeBasic().apply { launchDisplayId = coverId }
                                runCatching { startActivity(coverIntent, opts.toBundle()); true }.getOrDefault(false)
                            } else {
                                false
                            }
                            // Nếu One UI khóa màn ngoài chưa mở được Activity trực tiếp -> tự bật ngay Ngăn kéo Pixdesk trên Flex!
                            if (!launchedActivity && coverDrawerView == null) {
                                toggleFloatingCoverDrawer(stillCover)
                            }
                        }
                    }, 480L)
                }
            } else if (!isNowFolded && wasPhoneFolded) {
                hideCoverDrawerInternal()
            }
            wasPhoneFolded = isNowFolded

            // 3. Đồng bộ Thanh Taskbar DeX cố định CHỈ KHI có màn hình rời HDMI / TV
            val activeExt = findActiveExternalDexDisplay()
            if (settings.pixdeskEnabled && activeExt != null) {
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
        return if (cover != null && (def == null || def.state == Display.STATE_OFF)) {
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
    // 1. BẬT / TẮT QUICK SETTINGS ONE UI ĐA MÀN HÌNH (HỖ TRỢ CẢ FLEX WINDOW #1 & MÀN TRONG #0!)
    //    Dùng windowsOnAllDisplays (API 30+) + setDisplayId(activeDisplayId) -> TÌM CHÍNH XÁC NÚT & TỰ ĐÓNG VỀ PIXDESK!
    // =========================================================================

    private fun toggleOneUiQuickTileInternal(
        keywords: List<String>,
        onFinished: (Boolean) -> Unit
    ) {
        mainHandler.post {
            lastQuickTileActionMs = System.currentTimeMillis()
            val activeDisplayId = getActiveInteractiveDisplayId()
            val isOnFlexCover = activeDisplayId != Display.DEFAULT_DISPLAY

            // SỬA LỖI VIDEO 00:16–00:24: LUÔN gọi GLOBAL_ACTION_QUICK_SETTINGS trước vì nó mở được Quick Panel thật trên cả Flex Window lẫn màn trong!
            val opened = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            if (!opened) {
                if (isOnFlexCover) {
                    swipeFromTopToOpenQuickPanel(activeDisplayId)
                } else {
                    onFinished(false)
                    return@post
                }
            }

            // Bước 1: Quét Quick Panel trên TẤT CẢ màn hình (windowsOnAllDisplays, ưu tiên activeDisplayId)
            mainHandler.postDelayed({
                if (findAndClickQuickTile(keywords, activeDisplayId)) {
                    finishQuickTileToggle(activeDisplayId, onFinished)
                } else if (isOnFlexCover) {
                    // Trên Flex Window: thử vuốt sang trang 2 của bảng nhanh màn ngoài
                    swipeQuickPanelNextPage(activeDisplayId)
                    mainHandler.postDelayed({
                        val flexPage2 = findAndClickQuickTile(keywords, activeDisplayId)
                        if (flexPage2) {
                            finishQuickTileToggle(activeDisplayId, onFinished)
                        } else {
                            collapseQuickPanel(activeDisplayId)
                            onFinished(false)
                        }
                    }, 340L)
                } else {
                    // Trên Màn trong: bung rộng toàn bộ Quick Panel One UI 6/7/8/9
                    expandQuickSettingsShadeSwipe(activeDisplayId)
                    mainHandler.postDelayed({
                        if (findAndClickQuickTile(keywords, activeDisplayId)) {
                            finishQuickTileToggle(activeDisplayId, onFinished)
                        } else {
                            // Bước 3: Vuốt sang trang 2 (và trang 3 nếu cần cho Điểm truy cập / Vị trí)
                            swipeQuickPanelNextPage(activeDisplayId)
                            mainHandler.postDelayed({
                                if (findAndClickQuickTile(keywords, activeDisplayId)) {
                                    finishQuickTileToggle(activeDisplayId, onFinished)
                                } else {
                                    swipeQuickPanelNextPage(activeDisplayId)
                                    mainHandler.postDelayed({
                                        val page3Ok = findAndClickQuickTile(keywords, activeDisplayId)
                                        if (page3Ok) {
                                            finishQuickTileToggle(activeDisplayId, onFinished)
                                        } else {
                                            collapseQuickPanel(activeDisplayId)
                                            onFinished(false)
                                        }
                                    }, 340L)
                                }
                            }, 350L)
                        }
                    }, 380L)
                }
            }, 400L)
        }
    }

    private fun finishQuickTileToggle(activeDisplayId: Int, onFinished: (Boolean) -> Unit) {
        mainHandler.postDelayed({
            clickSystemUiConfirmOrSwitchIfVisible(activeDisplayId)
            mainHandler.postDelayed({
                collapseQuickPanel(activeDisplayId)
                onFinished(true)
            }, 160L)
        }, 220L)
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

    private fun dispatchSwipeOnDisplay(displayId: Int, x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 170L) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setDisplayId(displayId)
        }
        builder.addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
        runCatching { dispatchGesture(builder.build(), null, null) }
    }

    private fun swipeFromTopToOpenQuickPanel(displayId: Int) {
        val (w, h) = getDisplayDims(displayId)
        dispatchSwipeOnDisplay(displayId, w * 0.5f, 8f, w * 0.5f, h * 0.72f, 190L)
    }

    private fun expandQuickSettingsShadeSwipe(displayId: Int) {
        val (w, h) = getDisplayDims(displayId)
        dispatchSwipeOnDisplay(displayId, w * 0.5f, h * 0.22f, w * 0.5f, h * 0.75f, 180L)
    }

    private fun swipeQuickPanelNextPage(displayId: Int) {
        val (w, h) = getDisplayDims(displayId)
        dispatchSwipeOnDisplay(displayId, w * 0.85f, h * 0.42f, w * 0.15f, h * 0.42f, 180L)
    }

    private fun clickSystemUiConfirmOrSwitchIfVisible(preferredDisplayId: Int) {
        val roots = collectActiveRoots(preferredDisplayId)
        for (root in roots) {
            if (root.packageName?.toString() != "com.android.systemui") continue
            val confirmBtn = findConfirmButtonInDialog(root)
            if (confirmBtn != null) {
                confirmBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
            val switchNode = findFirstClickableSwitch(root)
            if (switchNode != null) {
                switchNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
        }
    }

    private fun findConfirmButtonInDialog(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        val cls = node.className?.toString().orEmpty()
        val txt = node.text?.toString()?.trim()?.lowercase().orEmpty()
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        if ((cls.contains("Button", true) || id.contains("button1")) && node.isClickable) {
            if (txt in setOf("tắt", "bật", "turn off", "turn on", "ok", "đồng ý", "cho phép")) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findConfirmButtonInDialog(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun findFirstClickableSwitch(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        val cls = node.className?.toString().orEmpty()
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        if ((cls.contains("Switch", true) || id.contains("switch") || id.contains("detail_switch")) && node.isClickable) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findFirstClickableSwitch(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun collapseQuickPanel(activeDisplayId: Int) {
        // Đóng ngay bảng Quick Panel One UI và đưa Pixdesk trở lại mặt trước -> KHÔNG BAO GIỜ kẹt trong bảng mặc định One UI!
        if (activeDisplayId != Display.DEFAULT_DISPLAY) {
            val (w, h) = getDisplayDims(activeDisplayId)
            dispatchSwipeOnDisplay(activeDisplayId, w * 0.5f, h * 0.90f, w * 0.5f, h * 0.10f, 140L)
            mainHandler.postDelayed({
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                }
                launchCoverWorkspaceOnDisplay(activeDisplayId)
            }, 150L)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        } else {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
        mainHandler.postDelayed({
            // Nếu hộp thoại phụ Bluetooth / Điểm truy cập của One UI vẫn mở -> đóng bằng Back rồi quay lại Pixdesk
            val stillSysUi = collectActiveRoots(activeDisplayId).any {
                it.packageName?.toString() == "com.android.systemui" && findFirstClickableSwitch(it) != null
            }
            if (stillSysUi) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
        }, 160L)
    }

    /**
     * Đọc cửa sổ trên TẤT CẢ MÀN HÌNH (windowsOnAllDisplays API 30+) — khắc phục triệt để lỗi
     * không tìm thấy nút Wi-Fi / Bluetooth / Dữ liệu khi chạy trên Flex Window (Display #1)!
     */
    private fun collectActiveRoots(preferredDisplayId: Int): List<AccessibilityNodeInfo> {
        val preferredRoots = mutableListOf<AccessibilityNodeInfo>()
        val otherRoots = mutableListOf<AccessibilityNodeInfo>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val allMap = windowsOnAllDisplays
                val prefWins = allMap.get(preferredDisplayId)
                prefWins?.forEach { win -> win.root?.let { preferredRoots.add(it) } }
                for (i in 0 until allMap.size()) {
                    val dId = allMap.keyAt(i)
                    if (dId == preferredDisplayId) continue
                    allMap.valueAt(i)?.forEach { win -> win.root?.let { otherRoots.add(it) } }
                }
            }
        } else {
            runCatching { windows?.forEach { win -> win.root?.let { preferredRoots.add(it) } } }
        }
        rootInActiveWindow?.let { r ->
            if (r !in preferredRoots && r !in otherRoots) preferredRoots.add(r)
        }
        return preferredRoots + otherRoots
    }

    private fun findAndClickQuickTile(keywords: List<String>, preferredDisplayId: Int): Boolean {
        val roots = collectActiveRoots(preferredDisplayId)
        val loweredKeys = keywords.map { it.lowercase() }

        val orderedRoots = roots.sortedByDescending { it.packageName?.toString() == "com.android.systemui" }
        for (root in orderedRoots) {
            if (root.packageName?.toString() == packageName) continue
            val target = findMatchingTileNode(root, loweredKeys) ?: continue
            if (clickIconOrToggleNode(target, preferredDisplayId)) return true
        }
        return false
    }

    private fun findMatchingTileNode(
        node: AccessibilityNodeInfo?,
        keywords: List<String>
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        val text = node.text?.toString()?.lowercase().orEmpty()
        val stateDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.stateDescription?.toString()?.lowercase().orEmpty()
        } else {
            ""
        }
        val viewId = node.viewIdResourceName?.lowercase().orEmpty()

        val matches = keywords.any { kw ->
            desc.contains(kw) || text == kw || text.startsWith(kw) || viewId.contains(kw.replace(" ", "_").replace("-", ""))
        }

        if (matches) {
            val isDirectToggle = node.isClickable && (
                node.isCheckable ||
                    stateDesc.isNotEmpty() ||
                    viewId.contains("tile_icon") ||
                    viewId.contains("icon") ||
                    viewId.contains("tile") ||
                    viewId.contains("button") ||
                    desc.contains("bật") || desc.contains("tắt") ||
                    desc.contains("on") || desc.contains("off")
                )
            if (isDirectToggle) return node
        }

        for (i in 0 until node.childCount) {
            val found = findMatchingTileNode(node.getChild(i), keywords)
            if (found != null) return found
        }
        return if (matches) node else null
    }

    private fun clickIconOrToggleNode(node: AccessibilityNodeInfo, targetDisplayId: Int): Boolean {
        // SỬA TRIỆT ĐỂ LỖI BLUETOOTH & WI-FI MỞ BẢNG CHI TIẾT TRÊN ONE UI 6/7/8/9:
        // Ô Wi-Fi & Bluetooth trên One UI là nút tách đôi (pill nằm ngang): bên TRÁI là vòng tròn icon bật/tắt tức thì,
        // bên PHẢI là chữ mở danh sách thiết bị! Chạm chính xác vào tâm vòng tròn bên trái để bật/tắt ngay lập tức!
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (!bounds.isEmpty && bounds.width() > bounds.height() * 1.45f) {
            val iconCenterX = bounds.left + (bounds.height() * 0.52f)
            val iconCenterY = bounds.exactCenterY()
            val path = Path().apply { moveTo(iconCenterX, iconCenterY) }
            val builder = GestureDescription.Builder()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setDisplayId(targetDisplayId)
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
            if (runCatching { dispatchGesture(builder.build(), null, null); true }.getOrDefault(false)) {
                return true
            }
        }

        val parent = node.parent
        if (parent != null && !node.isCheckable) {
            for (i in 0 until parent.childCount) {
                val sib = parent.getChild(i) ?: continue
                val id = sib.viewIdResourceName?.lowercase().orEmpty()
                if (sib.isClickable && (id.contains("icon") || sib.isCheckable)) {
                    if (sib.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                }
            }
        }
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
            depth++
        }
        if (!bounds.isEmpty) {
            val path = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
            val builder = GestureDescription.Builder()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setDisplayId(targetDisplayId)
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0L, 45L))
            return runCatching { dispatchGesture(builder.build(), null, null); true }.getOrDefault(false)
        }
        return false
    }

    // =========================================================================
    // 1.5. BỘ ĐỌC & ĐIỀU KHIỂN MÀN TRONG ẢO (DISPLAY #0 PROXY CHO FLEX WINDOW!)
    // =========================================================================

    private fun readInnerScreenSnapshotInternal(): InnerScreenSnapshot {
        val (innerW, innerH) = getDisplayDims(Display.DEFAULT_DISPLAY)
        val innerRoots = mutableListOf<AccessibilityNodeInfo>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                windowsOnAllDisplays.get(Display.DEFAULT_DISPLAY)?.forEach { w ->
                    w.root?.let { innerRoots.add(it) }
                }
            }
        } else {
            runCatching { windows?.forEach { w -> w.root?.let { innerRoots.add(it) } } }
        }

        var activePkg = ""
        val texts = mutableListOf<String>()
        val actions = mutableListOf<InnerScreenActionItem>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 12 || actions.size >= 16) return
            val pkg = node.packageName?.toString().orEmpty()
            if (activePkg.isEmpty() && pkg.isNotEmpty() && pkg != packageName && pkg != "com.android.systemui") {
                activePkg = pkg
            }
            val label = (node.text?.toString()?.trim().takeIf { !it.isNullOrBlank() }
                ?: node.contentDescription?.toString()?.trim().takeIf { !it.isNullOrBlank() }).orEmpty()

            if (label.isNotBlank() && label.length <= 42) {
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
        return InnerScreenSnapshot(
            activePackage = activePkg.ifBlank { "Màn hình trong (Đang chờ)" },
            headlineTexts = texts,
            clickableItems = actions
        )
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
        val pkg = snap.activePackage
        if (pkg.isBlank() || pkg.startsWith("Màn hình") || pkg == packageName) return false
        return CoverAppLauncher.launchAppDetailed(
            context = this,
            packageName = pkg,
            targetDisplayId = coverDisp.displayId,
            placement = DexWindowPlacement.FULLSCREEN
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
                    setColor(Color.parseColor("#E6FFC72C"))
                    cornerRadii = floatArrayOf(0f, 0f, 24f, 24f, 24f, 24f, 0f, 0f)
                    setStroke(2, Color.parseColor("#FFFFFF"))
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
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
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
        }
    }

    private fun hideDexTaskbarInternal() {
        mainHandler.post {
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
            val folded = cover != null && (def == null || def.state == Display.STATE_OFF)
            val settings = svc.appRepository.loadPixdeskSettings()
            if (folded && settings.replaceSamsungCoverHome) {
                svc.launchCoverWorkspaceOnDisplay(cover!!.displayId)
                return true
            }
            return svc.performGlobalAction(GLOBAL_ACTION_HOME)
        }

        fun readInnerScreenSnapshot(): InnerScreenSnapshot =
            instanceRef?.get()?.readInnerScreenSnapshotInternal() ?: InnerScreenSnapshot()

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

        fun toggleOneUiQuickTile(keywords: List<String>, onFinished: (Boolean) -> Unit): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.toggleOneUiQuickTileInternal(keywords, onFinished)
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
    val activePackage: String = "Màn hình trong (Đang chờ)",
    val headlineTexts: List<String> = emptyList(),
    val clickableItems: List<InnerScreenActionItem> = emptyList()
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
