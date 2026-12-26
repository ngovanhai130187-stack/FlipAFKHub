package com.flipafk.hub

import android.Manifest
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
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
import android.view.Surface
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets as ComposeWindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.flipafk.hub.cover.AppDisplayProfileStore
import com.flipafk.hub.cover.CoverActivity
import com.flipafk.hub.cover.CoverComposePresentation
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.FeatureRequests
import com.flipafk.hub.data.PixdeskFeature
import com.flipafk.hub.data.CoverTab
import com.flipafk.hub.data.PixdeskAutoUpdater
import com.flipafk.hub.data.PixdeskPowerController
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemAutoRotate
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.dex.DexPcPresentation
import com.flipafk.hub.dex.DexPeripheralManager
import com.flipafk.hub.dex.ExternalDisplayManager
import com.flipafk.hub.fold.DeviceFoldMode
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.quickpanel.QuickTileOrderStore
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.ui.cover.CoverWorkspaceScreen
import com.flipafk.hub.ui.cover.LocalCoverRotation
import com.flipafk.hub.ui.cover.ReportCoverRotation
import com.flipafk.hub.ui.cover.useRotationAwareFling
import com.flipafk.hub.ui.pixdesk.PixdeskApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private lateinit var displayManager: DisplayManager
    private val displayProfileState = mutableStateOf<DisplayProfile?>(null)
    private val forceInnerUiState = mutableStateOf(false)
    private val openDexbPanelNonce = mutableIntStateOf(0)
    private val coverFallbackRotation = mutableIntStateOf(0)
    private var coverAutoRotateOn = true
    private var coverManualRotDeg = 0
    private var lastCoverSensorDeg = 0
    private var lastCoverRotateAtMs = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private var orientationListener: OrientationEventListener? = null

    private var dexPresentation: DexPcPresentation? = null
    private var coverPresentation: CoverComposePresentation? = null
    private var launchedDexDisplayId: Int? = null
    private var coverServiceStartedOnce = false
    private var repairedCoverGeometryOnce = false
    private var lastDisplayTopologySig: String = ""
    private var lastExternalMouseX: Float = Float.NaN
    private var lastExternalMouseY: Float = Float.NaN
    private var externalMousePrimaryDown: Boolean = false
    private var foldingFeatureJob: kotlinx.coroutines.Job? = null
    private val debouncedRefreshRunnable = Runnable { refreshDisplayAndRouting(force = false) }

    private val runtimePermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = scheduleDisplayRefresh(force = true)
        override fun onDisplayRemoved(displayId: Int) = scheduleDisplayRefresh(force = true)
        override fun onDisplayChanged(displayId: Int) = scheduleDisplayRefresh(force = false)
    }

    private fun scheduleDisplayRefresh(force: Boolean) {
        mainHandler.removeCallbacks(debouncedRefreshRunnable)
        if (force) {
            refreshDisplayAndRouting(force = true)
        } else {
            // Chặn bão sự kiện onDisplayChanged khi màn hình LTPO Z Flip 5 đổi tần số quét 24Hz↔120Hz (chống giật lag & nóng máy!)
            mainHandler.postDelayed(debouncedRefreshRunnable, 260L)
        }
    }

    private fun syncOrientationSensorState() {
        val shouldListen = coverAutoRotateOn && (displayProfileState.value?.isCompactCover == true)
        if (shouldListen) {
            runCatching { orientationListener?.enable() }
        } else {
            runCatching { orientationListener?.disable() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { enableEdgeToEdge() }

        forceInnerUiState.value = intent?.getBooleanExtra(EXTRA_FORCE_INNER, false) == true
        if (savedInstanceState == null) {
            handleLaunchAction(intent)
        }

        appRepository = AppRepository(applicationContext)
        val initSettings = runCatching { appRepository.loadPixdeskSettings() }.getOrDefault(com.flipafk.hub.model.PixdeskSettings())
        quickActions = QuickActionsController(applicationContext)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

        // Tính DisplayProfile ban đầu nhẹ tức thì để vẽ khung hình Compose đầu tiên 0ms (chống màn trắng/đen!)
        val initialProfile = runCatching { DisplayProfile.from(this, resources.configuration) }.getOrNull()
        if (initialProfile != null) {
            displayProfileState.value = initialProfile
        }
        configureCoverWindowEdgeToEdge(initialProfile?.isCompactCover == true)

        runCatching { SystemAutoRotate.start(applicationContext) }
        SystemAutoRotate.policyOf(AppRepository.settingsFlow.value).let {
            coverAutoRotateOn = it.autoSensor
            coverManualRotDeg = it.manualDegrees
        }
        lifecycleScope.launch {
            SystemAutoRotate.coverPolicyFlow.collect { applyMainCoverOrientation(it.autoSensor, it.manualDegrees) }
        }
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (!coverAutoRotateOn || orientation == ORIENTATION_UNKNOWN) return
                val profile = displayProfileState.value ?: return
                if (!profile.isCompactCover) return
                val now = System.currentTimeMillis()
                // Chống rung xoay bất chợt khi đang cầm điện thoại mở ứng dụng
                if (now - lastCoverRotateAtMs < 680L) return
                val snapped = when {
                    orientation >= 340 || orientation <= 20 -> 0
                    orientation in 70..110 -> 270
                    orientation in 160..200 -> 180
                    orientation in 250..290 -> 90
                    else -> lastCoverSensorDeg
                }
                if (snapped != lastCoverSensorDeg) {
                    lastCoverSensorDeg = snapped
                    lastCoverRotateAtMs = now
                    mainHandler.post { updateMainCoverRotation(snapped) }
                }
            }
        }

        // Khởi tạo các dịch vụ/cảm biến/mạng sau khung hình đầu tiên CHỈ KHI Pixdesk đang BẬT -> khi người dùng tắt app sẽ 0% chạy ngầm!
        mainHandler.post {
            if (isFinishing || isDestroyed) return@post
            runCatching { AccessibilityGuardManager.init(applicationContext) }
            runCatching { AppDisplayProfileStore.init(applicationContext) }
            runCatching { QuickTileOrderStore.init(applicationContext) }
            runCatching { WirelessAdbEngine.init(applicationContext) }
            if (initSettings.pixdeskEnabled) {
                runCatching { SnapdragonThermalRamGovernor.start(applicationContext) }
                runCatching { DeviceFoldStateMachine.start(applicationContext) }
                runCatching { foldingFeatureJob = DeviceFoldStateMachine.observeActivityFoldingFeature(this) }
                runCatching { DexPeripheralManager.start(applicationContext) }
                runCatching { ExternalDisplayManager.start(applicationContext) }
                // DexB Personal 2.0: dùng duy nhất 1 ngăn xếp Wireless ADB thống nhất (không cho WirelessAdbEngine tranh chấp 127.0.0.1!)
                runCatching {
                    val dexb2 = vn.chrelay.dexbpersonal2.Dexb2Container.get(applicationContext)
                    dexb2.registerForegroundActivity(this)
                    dexb2.tryAutoConnectPreferredBackend()
                }
            }
            runCatching { refreshDisplayAndRouting(force = true) }
            runCatching { applyMainCoverOrientation(coverAutoRotateOn, coverManualRotDeg) }
            runCatching { requestNotificationPermissionIfNeeded() }
        }

        useRotationAwareFling()
        setContent {
            val profile = displayProfileState.value ?: DisplayProfile.from(this, resources.configuration)
            val forceInner = forceInnerUiState.value

            MaterialTheme(colorScheme = lightColorScheme()) {
                if (profile.isCompactCover && !forceInner) {
                    CoverWorkspaceScreen(
                        displayProfile = profile,
                        runningViaPresentation = false,
                        appRepository = appRepository,
                        quickActions = quickActions,
                        fallbackRotationDegrees = coverFallbackRotation.intValue,
                        onCoverRotationChanged = { autoSensor, deg ->
                            applyMainCoverOrientation(autoSensor, deg)
                        },
                        onExpandToInnerScreen = {
                            forceInnerUiState.value = true
                            coverFallbackRotation.intValue = 0
                            routeToInnerDisplayIfNeeded(profile)
                        },
                        onKeepOnCoverScreen = { launchCoverWorkspacePreferred(profile) },
                        onLaunchExternalDex = {
                            launchDexUnified(profile.externalDisplayId ?: profile.displayId)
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
                            PixdeskPowerController.powerOffCompletely(
                                context = this@MainActivity,
                                activityToClose = this@MainActivity,
                                disableAccessibility = true
                            )
                        },
                        onCloseCoverMode = { forceInnerUiState.value = true }
                    )
                } else {
                    // Xoay 4 chiều bằng GPU Compose thuần (đường ngắn nhất 90° không xoay ngược 270°!)
                    val deg = if (profile.isCompactCover) ((coverFallbackRotation.intValue % 360) + 360) % 360 else 0
                    var continuousRot by remember { mutableFloatStateOf(deg.toFloat()) }
                    LaunchedEffect(deg) {
                        val curMod = (((continuousRot % 360f) + 360f) % 360f)
                        var delta = deg - curMod
                        if (delta > 180f) delta -= 360f
                        if (delta < -180f) delta += 360f
                        continuousRot += delta
                    }
                    val smoothRot by animateFloatAsState(
                        targetValue = continuousRot,
                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                        label = "main_cover_gpu_rot"
                    )
                    val isQuarterTurn = deg == 90 || deg == 270
                    ReportCoverRotation(deg)
                    val isEmulatingInnerOnCover = profile.isCompactCover && forceInner

                    val outerFrameModifier = if (isEmulatingInnerOnCover) {
                        Modifier.fillMaxSize().background(Color.Black)
                    } else {
                        Modifier.fillMaxSize().clipToBounds()
                    }
                    val navBottomPad = if (isEmulatingInnerOnCover) {
                        ComposeWindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    } else 0.dp
                    val cutoutBottomPad = if (isEmulatingInnerOnCover) {
                        ComposeWindowInsets.displayCutout.asPaddingValues().calculateBottomPadding()
                    } else 0.dp

                    BoxWithConstraints(
                        modifier = outerFrameModifier,
                        contentAlignment = if (isEmulatingInnerOnCover) Alignment.TopCenter else Alignment.Center
                    ) {
                        val coverBottomGuard = if (isEmulatingInnerOnCover) maxOf(navBottomPad, cutoutBottomPad) else 0.dp

                        BoxWithConstraints(
                            modifier = if (isEmulatingInnerOnCover) {
                                Modifier
                                    .fillMaxSize()
                                    .padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = coverBottomGuard + 2.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .border(0.75.dp, Color(0x30FFFFFF), RoundedCornerShape(18.dp))
                            } else {
                                Modifier.fillMaxSize()
                            },
                            contentAlignment = Alignment.Center
                        ) {
                        Box(
                            modifier = if (isQuarterTurn) {
                                Modifier
                                    .requiredSize(width = maxHeight, height = maxWidth)
                                    .graphicsLayer { rotationZ = smoothRot }
                            } else {
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { rotationZ = smoothRot }
                            }
                        ) {
                            CompositionLocalProvider(LocalCoverRotation provides deg) {
                            PixdeskApp(
                            displayProfile = profile,
                            appRepository = appRepository,
                            quickActions = quickActions,
                            isEmulatingInnerOnCover = isEmulatingInnerOnCover,
                            openDexbPanelNonce = openDexbPanelNonce.intValue,
                            onSetWindowBrightness = { frac -> setWindowBrightness(frac) },
                            onLaunchDexDesktop = { targetId -> launchDexUnified(targetId) },
                            onOpenCoverWorkspace = {
                                if (isEmulatingInnerOnCover) {
                                    forceInnerUiState.value = false
                                } else {
                                    launchCoverWorkspacePreferred(profile)
                                }
                            },
                            onShowCoverPresentation = { showCoverPresentationFromActivity(profile) },
                            onCoverRotationChanged = { autoSensor, rDeg -> applyMainCoverOrientation(autoSensor, rDeg) },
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
                            onToggleCoverService = { enable ->
                                if (enable) {
                                    PixdeskPowerController.powerOn(this@MainActivity)
                                } else {
                                    PixdeskPowerController.powerOffCompletely(
                                        context = this@MainActivity,
                                        activityToClose = null,
                                        disableAccessibility = true
                                    )
                                }
                            },
                            onShutdownPixdeskCompletely = {
                                PixdeskPowerController.powerOffCompletely(
                                    context = this@MainActivity,
                                    activityToClose = this@MainActivity,
                                    disableAccessibility = true
                                )
                            },
                            onRefreshDisplayProfile = {
                                mainHandler.postDelayed({ refreshDisplayAndRouting(force = true) }, 350L)
                            }
                        )
                            }
                        }
                        }
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val activeDex = dexPresentation ?: CoverWorkspaceService.activeDexPresentation
        if (activeDex != null && activeDex.isHostShowing) {
            if (activeDex.dispatchPhysicalKeyEvent(event)) return true
        } else if (event.action == KeyEvent.ACTION_DOWN &&
            displayProfileState.value?.hasExternalDexDisplay == true &&
            (event.keyCode == KeyEvent.KEYCODE_META_LEFT || event.keyCode == KeyEvent.KEYCODE_META_RIGHT)
        ) {
            displayProfileState.value?.externalDisplayId?.let { launchDexUnified(it) }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun syncPhoneMouseCursorSuppression() {
        // V1.5.0: DexbDesktopInputs tự động định tuyến chuột/bàn phím USB & Bluetooth vào màn hình One UI Desktop
        // ở tầng hệ thống (InputManager.addUniqueIdAssociationByDescriptor) — không ẩn/chặn con trỏ thủ công!
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        return super.dispatchGenericMotionEvent(ev)
    }

    /** Lệnh đến từ ô Cài đặt nhanh, thông báo hoặc widget. */
    private fun handleLaunchAction(intent: Intent?) {
        when (intent?.action) {
            ACTION_DEXB_TILE -> {
                openDexbPanelNonce.intValue++
                runCatching { com.flipafk.hub.dexb.DexbEngineManager.get(applicationContext).requestTileToggleWhenReady() }
            }
            ACTION_OPEN_DEXB_PANEL -> openDexbPanelNonce.intValue++
            ACTION_OPEN_COVER -> window.decorView.post { displayProfileState.value?.let(::launchCoverWorkspacePreferred) }
            ACTION_OPEN_DRIVING -> FeatureRequests.open(PixdeskFeature.DRIVING, onCover = false)
            ACTION_OPEN_LILY -> FeatureRequests.open(PixdeskFeature.LILY, onCover = false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(EXTRA_FORCE_INNER)) {
            forceInnerUiState.value = intent.getBooleanExtra(EXTRA_FORCE_INNER, false)
        }
        handleLaunchAction(intent)
        refreshDisplayAndRouting()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Bấm Home là muốn thoát bàn điều khiển: lần mở sau về trang chính, không kẹt lại ở đó.
        com.flipafk.hub.dexb.DexbEngineManager.get(applicationContext).dismissControl()
    }

    override fun onResume() {
        super.onResume()
        // Không gọi lại configureCoverWindowEdgeToEdge trên mỗi onResume -> loại bỏ hoàn toàn hiện tượng giật/chớp khung khi mở & thoát app!
        CoverAppLauncher.registerForegroundActivity(this)
        runCatching { vn.chrelay.dexbpersonal2.Dexb2Container.get(applicationContext).registerForegroundActivity(this) }
        runCatching { DeviceFoldStateMachine.evaluateNow("main_resume") }
        if (displayProfileState.value?.isCompactCover != true &&
            DeviceFoldStateMachine.state.value.mode == DeviceFoldMode.UNFOLDED_NORMAL
        ) {
            runCatching { DeviceFoldStateMachine.dispatchRestoreInnerImmediately("main_resume_unfolded") }
        }
        runCatching { PixdeskAutoUpdater.resumePendingInstallIfPermitted(this) }
        runCatching { PixdeskAutoUpdater.checkForUpdatesAsync(force = false) }
        runCatching { AccessibilityGuardManager.restoreIfSuspended(this) }
        if (!repairedCoverGeometryOnce) {
            val coverId = displayProfileState.value?.coverDisplayId
            if (coverId != null && coverId != Display.DEFAULT_DISPLAY) {
                repairedCoverGeometryOnce = true
                runCatching { WirelessAdbEngine.resetCoverDisplayGeometrySafeAsync(coverId) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        runCatching { displayManager.registerDisplayListener(displayListener, mainHandler) }
        val isEnabled = AppRepository.settingsFlow.value.pixdeskEnabled
        if (isEnabled) {
            runCatching {
                val dexb2 = vn.chrelay.dexbpersonal2.Dexb2Container.get(applicationContext)
                dexb2.registerForegroundActivity(this)
                dexb2.tryAutoConnectPreferredBackend()
            }
        }
        runCatching { refreshDisplayAndRouting(force = true) }
        runCatching { SystemAutoRotate.start(applicationContext) }
        runCatching { syncOrientationSensorState() }
        if (isEnabled) {
            runCatching { ensureCoverKeepAliveServiceIfEnabled() }
        }
    }

    override fun onStop() {
        mainHandler.removeCallbacks(debouncedRefreshRunnable)
        runCatching { orientationListener?.disable() }
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        dismissExternalPresentation()
        dismissCoverPresentation()
        super.onStop()
    }

    override fun onDestroy() {
        foldingFeatureJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        dismissExternalPresentation()
        dismissCoverPresentation()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val wasCompact = displayProfileState.value?.isCompactCover == true
        val updated = DisplayProfile.from(this, newConfig)
        displayProfileState.value = updated
        configureCoverWindowEdgeToEdge(updated.isCompactCover)
        if (updated.isCompactCover) {
            // Chỉ đặt lại về màn ngoài khi vừa GẬP từ màn trong -> màn ngoài (không làm thoát chế độ Giả lập Màn trong đang mở!)
            if (!wasCompact) {
                forceInnerUiState.value = false
            }
            applyMainCoverOrientation(coverAutoRotateOn, coverManualRotDeg)
        } else {
            coverFallbackRotation.intValue = 0
            DeviceFoldStateMachine.evaluateNow("main_config_unfolded")
            if (DeviceFoldStateMachine.state.value.mode == DeviceFoldMode.UNFOLDED_NORMAL) {
                DeviceFoldStateMachine.dispatchRestoreInnerImmediately("main_config_unfolded")
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        syncPhoneMouseCursorSuppression()
        if (hasFocus && displayProfileState.value?.isCompactCover != true) {
            DeviceFoldStateMachine.evaluateNow("main_focus")
            if (DeviceFoldStateMachine.state.value.mode == DeviceFoldMode.UNFOLDED_NORMAL) {
                DeviceFoldStateMachine.dispatchRestoreInnerImmediately("main_focus_unfolded")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun configureCoverWindowEdgeToEdge(isCompactCover: Boolean) {
        runCatching {
            if (isCompactCover) {
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
                window.statusBarColor = android.graphics.Color.BLACK
                window.navigationBarColor = android.graphics.Color.BLACK
            } else {
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.parseColor("#E8F2FF")))
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
                window.isStatusBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = if (isCompactCover) {
                        // Khối vuông vức trên Màn hình ngoài -> KHÔNG tràn vào thanh điều hướng & cụm camera góc trái!
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(isCompactCover)
                window.insetsController?.let { controller ->
                    if (isCompactCover) {
                        controller.hide(WindowInsets.Type.statusBars())
                        controller.show(WindowInsets.Type.navigationBars())
                        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                        controller.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_DEFAULT
                    }
                }
            }
        }
    }

    private fun applyMainCoverOrientation(autoSensor: Boolean, manualDeg: Int) {
        coverAutoRotateOn = autoSensor
        coverManualRotDeg = if (autoSensor) 0 else ((manualDeg % 360) + 360) % 360
        syncOrientationSensorState()
        val isCover = displayProfileState.value?.isCompactCover == true
        if (!isCover) {
            coverFallbackRotation.intValue = 0
            // Màn trong: để hệ thống tự quyết theo nút Tự xoay / khóa xoay của máy, app không ép hướng nào.
            if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                runCatching { requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            }
            return
        }
        // KHÔNG gọi requestedOrientation động trên Z Flip 5 Flex Window để tránh crash/đóng băng One UI SubScreenWindow!
        updateMainCoverRotation(if (autoSensor) lastCoverSensorDeg else coverManualRotDeg)
    }

    @Suppress("DEPRECATION")
    private fun updateMainCoverRotation(desiredDeg: Int) {
        val sysRot = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.rotation else windowManager.defaultDisplay?.rotation
        }.getOrNull() ?: Surface.ROTATION_0
        val sysDeg = when (sysRot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        coverFallbackRotation.intValue = SystemAutoRotate.remainingRotation(desiredDeg, sysDeg)
    }

    /**
     * V1.5.0: Xuất Samsung One UI Desktop (HDMI / USB-C / Phản chiếu TV Smart View) 100% chuẩn DexB 1.6!
     * - Nếu bộ điều khiển DexB đã sẵn sàng và có màn ngoài -> bật/tắt Samsung One UI Desktop ngay lập tức.
     * - Nếu chưa ghép đôi ADB không dây/Shizuku hoặc chưa kết nối màn ngoài -> mở thẳng giao diện DexB để ghép đôi / chiếu TV!
     */
    private fun launchDexUnified(requestedTargetId: Int) {
        dismissExternalPresentation()
        val dexb = com.flipafk.hub.dexb.DexbEngineManager.get(applicationContext)
        val extId = requestedTargetId.takeIf { it > 0 && it != Display.DEFAULT_DISPLAY }
            ?: dexb.uiState.value.selectedDisplayId.takeIf { it > 0 }
            ?: dexb.screens().firstOrNull()?.displayId

        if (dexb.service != null && extId != null && extId > 0) {
            dexb.toggleDesktop(extId) { msg ->
                if (msg.isNotBlank()) {
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
            launchedDexDisplayId = extId
            return
        }

        // Chưa kết nối DexB hoặc chưa có màn hình ngoài -> mở ngay giao diện DexB 1.6 để thiết lập hoặc chiếu TV!
        openDexbPanelNonce.intValue++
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
            Toast.makeText(this, "Không thể xuất DeX lên màn ngoài: ${ex.javaClass.simpleName}", Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun refreshDisplayAndRouting(force: Boolean = false) {
        // Hệ thống có thể xoay 180° mà không báo đổi cấu hình -> luôn tính lại phần app cần tự xoay.
        if (displayProfileState.value?.isCompactCover == true) {
            updateMainCoverRotation(if (coverAutoRotateOn) lastCoverSensorDeg else coverManualRotDeg)
        }
        val topologySig = displayManager.displays.joinToString("|") { "${it.displayId}:${it.state}" }
        if (!force && topologySig == lastDisplayTopologySig && displayProfileState.value != null) {
            return
        }
        lastDisplayTopologySig = topologySig

        val profile = DisplayProfile.from(this, resources.configuration)
        val wasCompactCover = displayProfileState.value?.isCompactCover == true
        if (displayProfileState.value != profile) {
            displayProfileState.value = profile
        }
        // Khi chuyển sang màn hình ngoài Flex Window -> tự chuyển ngay về giao diện mặc định của app!
        if (profile.isCompactCover && !wasCompactCover) {
            forceInnerUiState.value = false
            CoverSessionStore.selectTab(CoverTab.APPS)
        }
        syncOrientationSensorState()

        // V1.5.0: Không tự mở DeX Overlay cũ khi cắm màn hình — DexbMonitorService tự mở Samsung One UI Desktop chuẩn DexB khi bật 'Tự mở DeX'!
        dismissExternalPresentation()
        runCatching { com.flipafk.hub.dexb.DexbEngineManager.get(applicationContext).changed() }
    }

    private fun ensureCoverKeepAliveServiceIfEnabled() {
        val settings = appRepository.loadPixdeskSettings()
        val profile = displayProfileState.value ?: DisplayProfile.from(this, resources.configuration)
        if (!coverServiceStartedOnce && settings.pixdeskEnabled && (profile.isCompactCover || profile.hasCoverDisplay || profile.hasExternalDexDisplay)) {
            coverServiceStartedOnce = true
            sendCoverServiceAction(CoverWorkspaceService.ACTION_START)
        }
    }

    private fun launchCoverWorkspacePreferred(profile: DisplayProfile) {
        sendCoverServiceAction(CoverWorkspaceService.ACTION_START)
        CoverSessionStore.selectTab(CoverTab.APPS)
        val coverId = profile.coverDisplayId

        if (coverId != null && coverId != Display.DEFAULT_DISPLAY && profile.isCoverDisplayActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(this, CoverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
            }
            if (CoverAppLauncher.canStartActivityOnDisplay(this, coverId, intent)) {
                val opts = ActivityOptions.makeBasic().apply { launchDisplayId = coverId }
                val launched = runCatching {
                    startActivity(intent, opts.toBundle())
                    true
                }.getOrDefault(false)
                if (launched) {
                    CoverSessionStore.setSystemBlockMessage(null)
                    Toast.makeText(this, "Đã mở Pixdesk trên màn ngoài (#$coverId)", Toast.LENGTH_SHORT).show()
                    return
                }
            }
            if (WirelessAdbEngine.isConnected()) {
                WirelessAdbEngine.launchCoverActivityOnDisplayAsync(coverId)
                return
            }
            CoverSessionStore.setSystemBlockMessage(
                "One UI giới hạn đẩy trực tiếp Activity sang màn ngoài #$coverId. Hãy gập máy rồi chạm widget Pixdesk màn ngoài hoặc mở Pixdesk từ Good Lock → MultiStar."
            )
        } else if (!profile.isCompactCover) {
            CoverSessionStore.setSystemBlockMessage(
                "Màn ngoài Flex Window đang tắt vì máy đang mở màn trong. Đang mở giao diện Cover Workspace mặc định của Pixdesk."
            )
        }

        runCatching {
            startActivity(Intent(this, CoverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(CoverActivity.EXTRA_RESET_DEFAULT, true)
            })
        }
    }

    private fun showCoverPresentationFromActivity(profile: DisplayProfile) {
        val coverId = profile.coverDisplayId
        val coverDisplay = coverId?.let { displayManager.getDisplay(it) }
        if (coverDisplay == null || coverDisplay.state == Display.STATE_OFF) {
            CoverSessionStore.setSystemBlockMessage(
                "Màn hình ngoài Flex Window đang tắt (Z Flip 5 chỉ bật màn ngoài khi gập máy). Hãy cấp quyền Overlay + bật 'Giữ phiên nền', rồi gập máy để Pixdesk tự hiện hoặc mở bằng Widget màn ngoài."
            )
            Toast.makeText(this, "Màn ngoài đang tắt — gập máy hoặc mở bằng Widget/MultiStar", Toast.LENGTH_LONG).show()
            return
        }

        dismissCoverPresentation()
        val shown = runCatching {
            val pres = CoverComposePresentation(
                hostContext = this,
                coverDisplay = coverDisplay,
                appRepository = appRepository,
                quickActions = quickActions,
                useOverlayWindowType = false,
                onExpandToInnerScreen = {
                    dismissCoverPresentation()
                    forceInnerUiState.value = true
                },
                onClosePresentation = { dismissCoverPresentation() }
            )
            pres.show()
            coverPresentation = pres
            CoverSessionStore.setSystemBlockMessage(null)
            CoverSessionStore.setServiceStatus(
                running = CoverSessionStore.state.value.isCoverServiceActive,
                coverDisplayId = coverDisplay.displayId,
                presentationShowing = true
            )
            true
        }.getOrElse { ex ->
            CoverSessionStore.setSystemBlockMessage(
                "One UI chặn Presentation trực tiếp trên màn ngoài (${ex.javaClass.simpleName}). Cấp quyền Overlay hoặc mở Pixdesk từ Widget / Good Lock MultiStar."
            )
            false
        }

        if (shown) {
            Toast.makeText(this, "Đã hiển thị Cover Presentation trên màn ngoài Flex!", Toast.LENGTH_SHORT).show()
        } else {
            sendCoverServiceAction(CoverWorkspaceService.ACTION_SHOW_PRESENTATION)
        }
    }

    private fun routeToInnerDisplayIfNeeded(profile: DisplayProfile) {
        val defaultDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val innerScreenAwake = defaultDisp != null && defaultDisp.state == Display.STATE_ON
        // CHỈ đẩy sang Display.DEFAULT_DISPLAY khi máy ĐANG MỞ màn hình trong; khi gập máy thì giữ nguyên giả lập Màn trong ngay trên màn ngoài!
        if (innerScreenAwake && profile.displayId != Display.DEFAULT_DISPLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_FORCE_INNER, true)
            }
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = Display.DEFAULT_DISPLAY }
            runCatching { startActivity(intent, opts.toBundle()) }
        }
    }

    private fun dismissExternalPresentation() {
        val local = dexPresentation
        if (local != null) {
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
    }

    private fun dismissCoverPresentation() {
        runCatching { coverPresentation?.dismiss() }
        coverPresentation = null
        CoverSessionStore.setServiceStatus(
            running = CoverSessionStore.state.value.isCoverServiceActive,
            coverDisplayId = displayProfileState.value?.coverDisplayId,
            presentationShowing = false
        )
    }

    private fun setWindowBrightness(fraction: Float) {
        val lp = window.attributes
        lp.screenBrightness = fraction.coerceIn(0.02f, 1.0f)
        window.attributes = lp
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

    private fun requestNotificationPermissionIfNeeded() {
        val toRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                toRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                toRequest.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (toRequest.isNotEmpty()) {
            runtimePermissionsLauncher.launch(toRequest.toTypedArray())
        }
    }

    companion object {
        const val EXTRA_FORCE_INNER = "extra_force_inner"
        const val ACTION_DEXB_TILE = "com.flipafk.hub.action.DEXB_TILE"
        const val ACTION_OPEN_DEXB_PANEL = "com.flipafk.hub.action.OPEN_DEXB_PANEL"
        const val ACTION_OPEN_COVER = "com.flipafk.hub.action.OPEN_COVER"
        const val ACTION_OPEN_DRIVING = "com.flipafk.hub.action.OPEN_DRIVING"
        const val ACTION_OPEN_LILY = "com.flipafk.hub.action.OPEN_LILY"
    }
}
