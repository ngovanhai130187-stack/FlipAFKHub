package com.flipafk.hub.cover

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.PointerIcon
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.flipafk.hub.MainActivity
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.CoverTab
import com.flipafk.hub.data.PixdeskAutoUpdater
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dex.DexPcPresentation
import com.flipafk.hub.dex.DexPeripheralManager
import com.flipafk.hub.fold.DeviceFoldMode
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.quickpanel.QuickTileOrderStore
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.ui.cover.CoverWorkspaceScreen

/**
 * Activity chuyên biệt chạy mặc định thay thế Good Lock trên Màn hình ngoài Flex Window (720×748):
 * - KHÔNG BAO GIỜ gọi requestedOrientation động trên màn hình ngoài (tránh crash/đóng băng One UI SubScreenWindow!).
 * - Mọi góc xoay 0° / 90° / 180° / 270° (thủ công hoặc cảm biến 4 chiều) được xử lý 100% mượt bằng GPU Compose!
 */
class CoverActivity : ComponentActivity() {

    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private lateinit var displayManager: DisplayManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayProfileState = mutableStateOf<DisplayProfile?>(null)
    private val fallbackRotationState = mutableIntStateOf(0)

    private var autoRotateSensorEnabled = true
    private var manualRotationDeg = 0
    private var lastSensorDeg = 0
    private var lastSensorUpdateMs = 0L
    private var orientationListener: OrientationEventListener? = null
    private var lastDisplayTopologySig: String = ""
    private var repairedCoverGeometryOnce = false
    private var coverServiceStartedOnce = false
    private var dexPresentation: DexPcPresentation? = null
    private var launchedDexDisplayId: Int? = null
    private var lastExternalMouseX: Float = Float.NaN
    private var lastExternalMouseY: Float = Float.NaN
    private var externalMousePrimaryDown: Boolean = false
    private var foldingFeatureJob: kotlinx.coroutines.Job? = null
    private val unfoldRestoreCallback: () -> Unit = {
        val prof = displayProfileState.value
        val onInnerDisplay = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            runCatching { display?.displayId == Display.DEFAULT_DISPLAY }.getOrDefault(false)
        if (DeviceFoldStateMachine.state.value.mode == DeviceFoldMode.UNFOLDED_NORMAL &&
            (onInnerDisplay || (prof != null && !prof.isCompactCover)) && !isFinishing
        ) {
            finish()
        }
    }
    private val debouncedProfileRunnable = Runnable { refreshProfile(force = false) }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = scheduleProfileRefresh(force = true)
        override fun onDisplayRemoved(displayId: Int) = scheduleProfileRefresh(force = true)
        override fun onDisplayChanged(displayId: Int) = scheduleProfileRefresh(force = false)
    }

    private fun scheduleProfileRefresh(force: Boolean) {
        mainHandler.removeCallbacks(debouncedProfileRunnable)
        if (force) {
            refreshProfile(force = true)
        } else {
            mainHandler.postDelayed(debouncedProfileRunnable, 260L)
        }
    }

    private fun syncCoverSensorState() {
        if (autoRotateSensorEnabled) {
            runCatching { orientationListener?.enable() }
        } else {
            runCatching { orientationListener?.disable() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { applySmoothFadeTransition(open = true) }
        runCatching { enableEdgeToEdge() }
        configureFullFrameSquareCoverWindow()

        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        // Khi bật màn hình ngoài -> luôn chuyển thẳng về giao diện mặc định (tab Ứng dụng) của Pixdesk!
        CoverSessionStore.selectTab(CoverTab.APPS)
        CoverSessionStore.markPixdeskCoverActive()
        runCatching { displayProfileState.value = DisplayProfile.from(this, resources.configuration) }

        // CHỈ giữ Back ở Màn hình ngoài khi máy thực sự đang gập! Nếu đã mở màn trong -> thoát gọn để trả 100% quyền cho màn trong!
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (displayProfileState.value?.isCompactCover != true ||
                    DeviceFoldStateMachine.state.value.mode == DeviceFoldMode.UNFOLDED_NORMAL
                ) {
                    finish()
                    return
                }
                if (CoverSessionStore.state.value.activeCoverTab != CoverTab.APPS) {
                    CoverSessionStore.selectTab(CoverTab.APPS)
                }
            }
        })

        val initialSettings = runCatching { appRepository.loadPixdeskSettings() }.getOrDefault(com.flipafk.hub.model.PixdeskSettings())
        setupSensorRotationListener()

        // Trì hoãn khởi tạo các manager nền sau khung hình đầu tiên để màn hình ngoài lên giao diện tức thì (chống màn đen!)
        mainHandler.post {
            if (isFinishing || isDestroyed) return@post
            runCatching { AccessibilityGuardManager.init(applicationContext) }
            runCatching { SnapdragonThermalRamGovernor.start(applicationContext) }
            runCatching { AppDisplayProfileStore.init(applicationContext) }
            runCatching { QuickTileOrderStore.init(applicationContext) }
            runCatching { DeviceFoldStateMachine.start(applicationContext) }
            runCatching { DeviceFoldStateMachine.registerRestoreInnerCallback(unfoldRestoreCallback) }
            runCatching { foldingFeatureJob = DeviceFoldStateMachine.observeActivityFoldingFeature(this) }
            runCatching { DexPeripheralManager.start(applicationContext) }
            runCatching { WirelessAdbEngine.init(applicationContext) }
            runCatching { WirelessAdbEngine.tryAutoReconnectAsync(applicationContext) }
            runCatching {
                val dexb = com.flipafk.hub.dexb.DexbEngineManager.get(applicationContext)
                dexb.exiting = false
                dexb.connect()
            }
            runCatching { refreshProfile(force = true) }
            runCatching { applyCoverOrientationPolicy(initialSettings.coverAutoRotateEnabled, initialSettings.coverRotationDegrees) }
        }

        setContent {
            val profile = displayProfileState.value ?: DisplayProfile.from(this, resources.configuration)
            val fallbackDeg = fallbackRotationState.intValue

            MaterialTheme(colorScheme = lightColorScheme()) {
                CoverWorkspaceScreen(
                    displayProfile = profile,
                    runningViaPresentation = false,
                    appRepository = appRepository,
                    quickActions = quickActions,
                    fallbackRotationDegrees = fallbackDeg,
                    onCoverRotationChanged = { autoSensor, deg ->
                        applyCoverOrientationPolicy(autoSensor, deg)
                    },
                    onExpandToInnerScreen = { expandToInnerScreen() },
                    onKeepOnCoverScreen = { routeToCoverIfAvailable(profile) },
                    onLaunchExternalDex = {
                        launchDexUnifiedFromCover(profile.externalDisplayId)
                    },
                    onExternalCursorMove = { x, y ->
                        dexPresentation?.updateCursorPosition(x, y)
                        CoverWorkspaceService.activeDexPresentation?.updateCursorPosition(x, y)
                    },
                    onExternalCursorClick = {
                        (dexPresentation?.dispatchLeftClick() == true) ||
                            (CoverWorkspaceService.activeDexPresentation?.dispatchLeftClick() == true)
                    },
                    onExternalCursorDoubleClick = {
                        (dexPresentation?.dispatchDoubleClick() == true) ||
                            (CoverWorkspaceService.activeDexPresentation?.dispatchDoubleClick() == true)
                    },
                    onExternalCursorRightClick = {
                        (dexPresentation?.dispatchRightClickContextMenu() == true) ||
                            (CoverWorkspaceService.activeDexPresentation?.dispatchRightClickContextMenu() == true)
                    },
                    onExternalCursorScroll = { dx, dy ->
                        (dexPresentation?.dispatchScroll(dx, dy) == true) ||
                            (CoverWorkspaceService.activeDexPresentation?.dispatchScroll(dx, dy) == true)
                    },
                    onExternalCursorDragHold = { active ->
                        (dexPresentation?.setDragHold(active) == true) ||
                            (CoverWorkspaceService.activeDexPresentation?.setDragHold(active) == true)
                    },
                    onToggleDexStartMenu = {
                        dexPresentation?.toggleStartMenuFromTouchpad()
                        CoverWorkspaceService.activeDexPresentation?.toggleStartMenuFromTouchpad()
                    },
                    onShowDexDesktopClean = {
                        dexPresentation?.showDesktopFromTouchpad()
                        CoverWorkspaceService.activeDexPresentation?.showDesktopFromTouchpad()
                    },
                    onShutdownPixdeskCompletely = {
                        com.flipafk.hub.data.PixdeskPowerController.powerOffCompletely(
                            context = this@CoverActivity,
                            activityToClose = this@CoverActivity,
                            disableAccessibility = true
                        )
                    },
                    onCloseCoverMode = { finish() }
                )
            }
        }
    }

    private fun setupSensorRotationListener() {
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (!autoRotateSensorEnabled || orientation == ORIENTATION_UNKNOWN) return
                val now = System.currentTimeMillis()
                // Tăng ngưỡng ổn định lên 680ms chống rung lắc/nhảy xoay liên tục khi cầm máy nghiêng!
                if (now - lastSensorUpdateMs < 680L) return
                val snapped = when {
                    orientation >= 340 || orientation <= 20 -> 0
                    orientation in 70..110 -> 270
                    orientation in 160..200 -> 180
                    orientation in 250..290 -> 90
                    else -> lastSensorDeg
                }
                if (snapped != lastSensorDeg) {
                    lastSensorDeg = snapped
                    lastSensorUpdateMs = now
                    mainHandler.post {
                        if (autoRotateSensorEnabled) {
                            fallbackRotationState.intValue = snapped
                        }
                    }
                }
            }
        }
    }

    private fun applyCoverOrientationPolicy(autoSensor: Boolean, manualDeg: Int) {
        autoRotateSensorEnabled = autoSensor
        manualRotationDeg = if (autoSensor) 0 else ((manualDeg % 360) + 360) % 360
        syncCoverSensorState()
        val desired = if (autoSensor) lastSensorDeg else manualRotationDeg
        mainHandler.post {
            fallbackRotationState.intValue = desired
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_RESET_DEFAULT, true)) {
            CoverSessionStore.selectTab(CoverTab.APPS)
        }
        refreshProfile(force = true)
    }

    override fun onRestart() {
        super.onRestart()
        // Giữ nguyên tab đang dùng khi quay lại từ ứng dụng -> không giựt nhảy tab!
    }

    override fun onResume() {
        super.onResume()
        // KHÔNG gọi lại configureFullFrameSquareCoverWindow() trong onResume -> chống giựt khung SurfaceFlinger khi mở/đóng app!
        CoverAppLauncher.registerForegroundActivity(this)
        PixdeskAutoUpdater.resumePendingInstallIfPermitted(this)
        PixdeskAutoUpdater.checkForUpdatesAsync(force = false)
        CoverSessionStore.markPixdeskCoverActive()
        AccessibilityGuardManager.restoreIfSuspended(this)
        val activeCoverId = displayProfileState.value?.coverDisplayId
            ?: runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.displayId else null }.getOrNull()
        if (activeCoverId != null && activeCoverId != Display.DEFAULT_DISPLAY) {
            if (!repairedCoverGeometryOnce) {
                repairedCoverGeometryOnce = true
                WirelessAdbEngine.resetCoverDisplayGeometrySafeAsync(activeCoverId)
            } else if (appRepository.loadPixdeskSettings().coverCutoutMode != CoverCutoutRatioMode.MINI_DESKTOP.id) {
                // Idempotent: chỉ reset wm size/density khi trước đó có override (không làm nháy màn!)
                CoverTaskGuard.resetCoverGeometryCleanAsync(applicationContext, activeCoverId, force = false)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        runCatching { displayManager.registerDisplayListener(displayListener, mainHandler) }
        runCatching { WirelessAdbEngine.tryAutoReconnectAsync(applicationContext) }
        runCatching { refreshProfile(force = true) }
        val latest = runCatching { appRepository.loadPixdeskSettings() }.getOrDefault(com.flipafk.hub.model.PixdeskSettings())
        runCatching { applyCoverOrientationPolicy(latest.coverAutoRotateEnabled, latest.coverRotationDegrees) }
        if (!coverServiceStartedOnce && latest.pixdeskEnabled) {
            coverServiceStartedOnce = true
            sendCoverServiceAction(CoverWorkspaceService.ACTION_START)
        }
    }

    override fun onStop() {
        mainHandler.removeCallbacks(debouncedProfileRunnable)
        runCatching { orientationListener?.disable() }
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        val activeExtId = displayProfileState.value?.externalDisplayId
        if (dexPresentation?.isShowing == true && activeExtId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(this)) {
            dismissExternalPresentation()
            CoverWorkspaceService.startShowDexPresentation(this)
        } else {
            dismissExternalPresentation()
        }
        super.onStop()
    }

    override fun onDestroy() {
        DeviceFoldStateMachine.unregisterRestoreInnerCallback(unfoldRestoreCallback)
        foldingFeatureJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        dismissExternalPresentation()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val activeDex = dexPresentation ?: CoverWorkspaceService.activeDexPresentation
        if (activeDex != null && activeDex.isHostShowing) {
            if (activeDex.dispatchPhysicalKeyEvent(event)) return true
        } else if (event.action == KeyEvent.ACTION_DOWN &&
            displayProfileState.value?.hasExternalDexDisplay == true &&
            (event.keyCode == KeyEvent.KEYCODE_META_LEFT || event.keyCode == KeyEvent.KEYCODE_META_RIGHT)
        ) {
            launchDexUnifiedFromCover(displayProfileState.value?.externalDisplayId)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun syncCoverMouseCursorSuppression() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val hideCursor = displayProfileState.value?.hasExternalDexDisplay == true || DexPeripheralManager.state.value.hasMouse
        runCatching {
            window?.decorView?.pointerIcon = PointerIcon.getSystemIcon(
                this,
                if (hideCursor) PointerIcon.TYPE_NULL else PointerIcon.TYPE_ARROW
            )
        }
    }

    private fun isExternalMouseEvent(ev: MotionEvent): Boolean {
        return (ev.source and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE ||
            (ev.source and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE
    }

    private fun routeExternalMouseEventToDex(ev: MotionEvent): Boolean {
        val extId = displayProfileState.value?.externalDisplayId ?: return false
        if (extId == Display.DEFAULT_DISPLAY) return false
        syncCoverMouseCursorSuppression()

        val activeDex = CoverWorkspaceService.activeDexPresentation ?: dexPresentation
        if (activeDex == null) {
            CoverWorkspaceService.ensureDexOverlaysActive(this, extId)
        }
        val ptrScale = AppRepository.settingsFlow.value.pointerSize.scale
        if (!CoverWorkspaceService.isOverlayCursorActive) {
            CoverWorkspaceService.setOverlayMouseVisible(true, ptrScale, extId)
        }

        val sensitivity = AppRepository.settingsFlow.value.touchSensitivity.coerceIn(0.6f, 3.0f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER -> {
                lastExternalMouseX = ev.x
                lastExternalMouseY = ev.y
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                lastExternalMouseX = Float.NaN
                lastExternalMouseY = Float.NaN
                return true
            }
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> {
                val dx = if (!lastExternalMouseX.isNaN()) (ev.x - lastExternalMouseX) * sensitivity * 1.45f else 0f
                val dy = if (!lastExternalMouseY.isNaN()) (ev.y - lastExternalMouseY) * sensitivity * 1.45f else 0f
                lastExternalMouseX = ev.x
                lastExternalMouseY = ev.y
                if (dx != 0f || dy != 0f) {
                    val norm = CoverWorkspaceService.moveOverlayCursorBy(dx, dy)
                        ?: FlipControlAccessibilityService.moveSystemCursorBy(dx, dy)
                    if (norm != null) activeDex?.updateCursorPosition(norm.first, norm.second)
                }
                return true
            }
            MotionEvent.ACTION_SCROLL -> {
                val vs = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val hs = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
                if (vs != 0f || hs != 0f) {
                    val handled = activeDex?.dispatchScroll(hs * 130f, vs * 150f) == true
                    if (!handled) FlipControlAccessibilityService.scrollAtSystemCursor(hs * 130f, vs * 150f)
                }
                return true
            }
            MotionEvent.ACTION_BUTTON_PRESS -> {
                when (ev.actionButton) {
                    MotionEvent.BUTTON_PRIMARY -> {
                        externalMousePrimaryDown = true
                        if (activeDex?.dispatchLeftClick() != true) FlipControlAccessibilityService.clickAtSystemCursor()
                    }
                    MotionEvent.BUTTON_SECONDARY -> {
                        if (activeDex?.dispatchRightClickContextMenu() != true) FlipControlAccessibilityService.longPressAtSystemCursor()
                    }
                    MotionEvent.BUTTON_TERTIARY, MotionEvent.BUTTON_BACK -> {
                        if (activeDex?.handleBackFromRemote() != true) FlipControlAccessibilityService.performBack(extId)
                    }
                }
                return true
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                if (ev.actionButton == MotionEvent.BUTTON_PRIMARY) externalMousePrimaryDown = false
                return true
            }
            MotionEvent.ACTION_DOWN -> {
                lastExternalMouseX = ev.x
                lastExternalMouseY = ev.y
                if ((ev.buttonState and MotionEvent.BUTTON_SECONDARY) != 0) {
                    if (activeDex?.dispatchRightClickContextMenu() != true) FlipControlAccessibilityService.longPressAtSystemCursor()
                } else if (!externalMousePrimaryDown) {
                    externalMousePrimaryDown = true
                    if (activeDex?.dispatchLeftClick() != true) FlipControlAccessibilityService.clickAtSystemCursor()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                externalMousePrimaryDown = false
                return true
            }
        }
        return true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        syncCoverMouseCursorSuppression()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (displayProfileState.value?.hasExternalDexDisplay == true && isExternalMouseEvent(ev)) {
            return routeExternalMouseEventToDex(ev)
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (displayProfileState.value?.hasExternalDexDisplay == true && isExternalMouseEvent(ev)) {
            return routeExternalMouseEventToDex(ev)
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        displayProfileState.value = DisplayProfile.from(this, newConfig)
    }

    @Suppress("DEPRECATION")
    private fun configureFullFrameSquareCoverWindow() {
        // Đóng khung khối hình vuông vức trên Màn hình ngoài Flex Window:
        // TUYỆT ĐỐI KHÔNG tràn xuống vùng cắt camera & thanh điều hướng ở góc trái đáy!
        runCatching {
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
            window.statusBarColor = android.graphics.Color.BLACK
            window.navigationBarColor = android.graphics.Color.BLACK
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
                window.isStatusBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(true)
                window.insetsController?.let { controller ->
                    controller.hide(WindowInsets.Type.statusBars())
                    controller.show(WindowInsets.Type.navigationBars())
                    controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        applySmoothFadeTransition(open = false)
    }

    @Suppress("DEPRECATION")
    private fun applySmoothFadeTransition(open: Boolean) {
        // Dùng hiệu ứng chuyển cảnh 0ms trên màn ngoài để thay thế hoàn toàn màn mặc định không nháy chớp!
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                if (open) OVERRIDE_TRANSITION_OPEN else OVERRIDE_TRANSITION_CLOSE,
                0,
                0
            )
        } else {
            overridePendingTransition(0, 0)
        }
    }

    private fun refreshProfile(force: Boolean = false) {
        val sig = displayManager.displays.joinToString("|") { "${it.displayId}:${it.state}" }
        if (!force && sig == lastDisplayTopologySig && displayProfileState.value != null) return
        lastDisplayTopologySig = sig
        val next = DisplayProfile.from(this, resources.configuration)
        if (displayProfileState.value != next) {
            displayProfileState.value = next
        }
        val settings = AppRepository.settingsFlow.value
        val extId = next.externalDisplayId
        if (next.hasExternalDexDisplay && extId != null && extId != Display.DEFAULT_DISPLAY && extId != next.displayId) {
            if (settings.autoStartDesktopOnPlug && launchedDexDisplayId != extId) {
                launchDexUnifiedFromCover(extId)
            }
        } else {
            launchedDexDisplayId = null
            dismissExternalPresentation()
        }
        syncCoverMouseCursorSuppression()
    }

    /**
     * Xuất Samsung DeX lên TV / Màn hình rời HOÀN TOÀN TỪ MÀN HÌNH NGOÀI (KHÔNG mở màn hình trong!):
     * - Nếu có quyền Overlay -> chạy bền vững qua CoverWorkspaceService (không tắt khi chuyển app trên màn ngoài!).
     * - Nếu chưa có quyền Overlay -> chạy ngay bằng DexPcPresentation gắn token của CoverActivity (0 cần mở màn trong!).
     */
    private fun launchDexUnifiedFromCover(requestedTargetId: Int? = null) {
        val profile = displayProfileState.value ?: DisplayProfile.from(this, resources.configuration)
        val extId = requestedTargetId ?: profile.externalDisplayId
        if (extId == null || extId == Display.DEFAULT_DISPLAY) {
            Toast.makeText(
                this,
                "Chưa kết nối TV / Màn rời — hãy chọn TV trong bảng Chiếu TV DeX ngay trên màn ngoài.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val extDisplay = displayManager.getDisplay(extId)
        if (extDisplay == null || extDisplay.state != Display.STATE_ON) {
            Toast.makeText(this, "TV / Màn hình rời #$extId chưa sẵn sàng.", Toast.LENGTH_SHORT).show()
            return
        }

        // Ưu tiên mở Samsung One UI Desktop THẬT 100% qua DexB Engine ngay cả khi đang gập màn hình ngoài!
        val dexb = com.flipafk.hub.dexb.DexbEngineManager.get(applicationContext)
        if (dexb.service != null) {
            dismissExternalPresentation()
            dexb.toggleDesktop(extId) { msg ->
                if (msg.isNotBlank()) {
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
            launchedDexDisplayId = extId
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(this)) {
            dismissExternalPresentation()
            CoverWorkspaceService.startShowDexPresentation(this)
            launchedDexDisplayId = extId
            Toast.makeText(this, "Đã xuất Samsung DeX lên ${profile.externalDisplayName ?: "TV"}!", Toast.LENGTH_SHORT).show()
            return
        }

        if (CoverAppLauncher.launchDexDesktopOnDisplay(this, extId, allowFallbackToCurrent = false)) {
            launchedDexDisplayId = extId
            syncCoverMouseCursorSuppression()
            Toast.makeText(this, "Đã xuất Samsung DeX lên ${profile.externalDisplayName ?: "TV"}!", Toast.LENGTH_SHORT).show()
            return
        }

        Toast.makeText(this, "Hãy cấp quyền Overlay để xuất Samsung DeX độc lập.", Toast.LENGTH_LONG).show()
    }

    private fun showDexPcPresentationLocal(extDisplay: Display): Boolean {
        if (dexPresentation?.isShowing == true && dexPresentation?.display?.displayId == extDisplay.displayId) {
            return true
        }
        dismissExternalPresentation()
        return runCatching {
            val pres = DexPcPresentation(
                hostContext = this,
                externalDisplay = extDisplay,
                appRepository = appRepository,
                quickActions = quickActions,
                useOverlayWindowType = false,
                onAppLaunchedHidePresentation = { dismissExternalPresentation() },
                onExitDesktop = { dismissExternalPresentation() }
            )
            pres.show()
            dexPresentation = pres
            CoverWorkspaceService.activeDexPresentation = pres
            CoverWorkspaceService.isDexPresentationShowing = true
            FlipControlAccessibilityService.notifyDexPresentationVisibilityChanged()
            true
        }.getOrElse { ex ->
            Toast.makeText(this, "Không thể xuất DeX lên TV: ${ex.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun dismissExternalPresentation() {
        val local = dexPresentation ?: return
        runCatching { local.dismiss() }
        dexPresentation = null
        if (CoverWorkspaceService.activeDexPresentation === local) {
            CoverWorkspaceService.activeDexPresentation = null
        }
        if (CoverWorkspaceService.activeDexPresentation == null) {
            CoverWorkspaceService.isDexPresentationShowing = false
            FlipControlAccessibilityService.notifyDexPresentationVisibilityChanged()
        }
    }

    private fun sendCoverServiceAction(action: String) {
        val intent = Intent(this, CoverWorkspaceService::class.java).setAction(action)
        runCatching {
            if (action != CoverWorkspaceService.ACTION_STOP && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
        }
    }

    private fun expandToInnerScreen() {
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val innerScreenAwake = defaultDisp != null && defaultDisp.state == Display.STATE_ON
        val currentDispId = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.displayId else null
        }.getOrNull() ?: Display.DEFAULT_DISPLAY

        // Khi máy đang GẬP (màn trong tắt) -> mở GIẢ LẬP MÀN HÌNH TRONG ngay trên màn ngoài (KHÔNG ném sang Display 0 đang tắt gây hỏi mở máy!)
        val targetDisplayId = if (innerScreenAwake) Display.DEFAULT_DISPLAY else currentDispId
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_FORCE_INNER, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
            val ok = runCatching { startActivity(intent, opts.toBundle()); true }.getOrDefault(false)
            if (!ok) {
                runCatching { startActivity(intent) }
            }
        } else {
            runCatching { startActivity(intent) }
        }
    }

    private fun routeToCoverIfAvailable(profile: DisplayProfile) {
        val coverId = profile.coverDisplayId ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && coverId != profile.displayId) {
            val intent = Intent(this, CoverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_RESET_DEFAULT, true)
            }
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = coverId }
            runCatching { startActivity(intent, opts.toBundle()) }
        }
    }

    companion object {
        const val EXTRA_RESET_DEFAULT = "extra_reset_default"
    }
}
