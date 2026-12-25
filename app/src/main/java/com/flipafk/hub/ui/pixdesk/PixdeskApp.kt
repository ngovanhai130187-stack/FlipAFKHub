package com.flipafk.hub.ui.pixdesk

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.SettingsRemote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.dexb.DexbRemote
import com.flipafk.hub.R
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.CoverTab
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.PixdeskAutoUpdater
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SessionCloser
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.fold.DeviceFoldMode
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.*
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.OneUi9DrivingModeScreen
import com.flipafk.hub.ui.TouchpadModeOverlay
import com.flipafk.hub.ui.ai.LilyAiBoxScreen
import com.flipafk.hub.ui.cover.CoverTvCastDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Root Pixdesk v21 (One UI 9 DeX độc lập & Flex Window):
 * - Đồng bộ tức thì 0ms qua QuickActionsController.stateFlow
 * - Đã bỏ chế độ Lối tắt & Treo máy AFK
 * - App mở trên màn rời DeX chạy độc lập 100% (không mở ngược lên điện thoại kết nối)
 */
@Composable
fun PixdeskApp(
    displayProfile: DisplayProfile,
    appRepository: AppRepository,
    quickActions: QuickActionsController,
    isEmulatingInnerOnCover: Boolean = false,
    openDexbPanelNonce: Int = 0,
    onSetWindowBrightness: (Float) -> Unit,
    onLaunchDexDesktop: (Int) -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onShowCoverPresentation: () -> Unit,
    onCoverRotationChanged: (Boolean, Int) -> Unit = { _, _ -> },
    onSyncExternalDex: (DexCustomization, Int, Float, List<AppItem>) -> Unit,
    onExternalCursorMove: (Float, Float) -> Unit,
    onExternalCursorClick: () -> Boolean,
    onExternalCursorDoubleClick: () -> Boolean = { false },
    onExternalCursorRightClick: () -> Boolean = { false },
    onExternalCursorScroll: (Float, Float) -> Boolean = { _, _ -> false },
    onExternalCursorDragHold: (Boolean) -> Boolean = { false },
    onToggleDexStartMenu: () -> Unit = {},
    onShowDexDesktopClean: () -> Unit = {},
    onToggleCoverService: (Boolean) -> Unit = {},
    onShutdownPixdeskCompletely: () -> Unit = {},
    onRefreshDisplayProfile: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // Đồng bộ cài đặt an toàn trong LaunchedEffect (tránh mutate StateFlow trong lúc compose gây treo/crash!)
    LaunchedEffect(appRepository) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { appRepository.loadPixdeskSettings() }
        }
    }
    val settings by AppRepository.settingsFlow.collectAsState()
    var flexScaleMode by remember { mutableStateOf(appRepository.loadFlexScaleMode()) }

    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    // Đồng bộ tức thì 0ms qua StateFlow chung của QuickActionsController (phản hồi ngay khi bấm trên Điện thoại / Cover / DeX!)
    val toggleState by QuickActionsController.stateFlow.collectAsState()
    val coverSharedState by CoverSessionStore.state.collectAsState()
    val sessions = coverSharedState.sessions

    var localInnerLockOverlayVisible by remember { mutableStateOf(false) }
    var showConfirmInnerLockDialog by remember { mutableStateOf(false) }
    val foldSnap by DeviceFoldStateMachine.state.collectAsState()
    var isMouseModeActive by remember { mutableStateOf(false) }

    // Bắt buộc tự gỡ màn khóa cảm ứng nếu máy chuyển sang UNFOLDED_NORMAL
    LaunchedEffect(foldSnap.mode, foldSnap.unfoldRestoreNonce) {
        if (foldSnap.mode == DeviceFoldMode.UNFOLDED_NORMAL && localInnerLockOverlayVisible) {
            localInnerLockOverlayVisible = false
            showConfirmInnerLockDialog = false
        }
    }
    val dexbEngine = remember(context) { DexbEngineManager.get(context) }
    val controlCountdown by dexbEngine.controlCountdown.collectAsState()
    val mouseCountdownSeconds = controlCountdown.takeIf { !isMouseModeActive }
    LaunchedEffect(isMouseModeActive) {
        if (isMouseModeActive) dexbEngine.onControlOpened()
    }
    // DeX vừa chạy được 5 giây thì chuyển sang phần điều khiển, kể cả khi người dùng vừa quay lại từ ứng dụng khác.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            dexbEngine.setControlHostVisible(true)
            try {
                dexbEngine.controlRequested.collect { requested ->
                    if (requested) {
                        isMouseModeActive = true
                        dexbEngine.onControlOpened()
                    }
                }
            } finally {
                dexbEngine.setControlHostVisible(false)
            }
        }
    }

    var showFullControlScreen by remember { mutableStateOf(false) }
    var showDrivingMode by remember { mutableStateOf(false) }
    var showLilyAiBox by remember { mutableStateOf(false) }
    var showDexbOneUiScreen by remember { mutableStateOf(openDexbPanelNonce > 0) }
    LaunchedEffect(openDexbPanelNonce) {
        if (openDexbPanelNonce > 0) {
            showDexbOneUiScreen = true
        }
    }
    var showWallpaperDialog by remember { mutableStateOf(false) }
    var showHiddenAppsDialog by remember { mutableStateOf(false) }
    var showCoverAppsDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showPermissionWizard by remember { mutableStateOf(false) }
    var showWirelessAdbDialog by remember { mutableStateOf(false) }
    var showConnectDexDialog by remember { mutableStateOf(false) }
    var openFolder by remember { mutableStateOf<AppFolder?>(null) }
    val wirelessAdbState by WirelessAdbEngine.state.collectAsState()

    val realNotifications by PixdeskNotificationListenerService.notifications.collectAsState()
    val isNotifListenerConnected by PixdeskNotificationListenerService.isConnected.collectAsState()
    val mediaSnapshot by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()
    val updateState by PixdeskAutoUpdater.state.collectAsState()
    val innerMirrorSnap by FlipControlAccessibilityService.innerScreenMirrorFlow.collectAsState()

    LaunchedEffect(isEmulatingInnerOnCover) {
        if (isEmulatingInnerOnCover) {
            FlipControlAccessibilityService.refreshInnerScreenSnapshotNow()
        }
    }

    // Nguồn chân lý duy nhất cho HorizontalPager -> loại bỏ 100% xung đột nhảy ngược / khựng khi bấm chuyển tab từng bước!
    val mainTabs = PixdeskTab.entries
    val mainPagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { mainTabs.size }
    )
    val activeTab = mainTabs[mainPagerState.targetPage.coerceIn(0, mainTabs.lastIndex)]
    fun navigateToTab(tab: PixdeskTab) {
        val idx = mainTabs.indexOf(tab).coerceAtLeast(0)
        if (mainPagerState.targetPage != idx) {
            scope.launch {
                mainPagerState.animateScrollToPage(
                    page = idx,
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                )
            }
        }
    }

    // Mặc định LUÔN chọn màn hình ĐANG BẬT thực tế (ưu tiên màn rời DeX nếu đang cắm, KHÔNG BAO GIỜ chọn nhầm màn ngoài đang tắt!)
    var selectedTargetDisplayId by remember(displayProfile.externalDisplayId, displayProfile.displayId) {
        mutableIntStateOf(displayProfile.externalDisplayId ?: displayProfile.displayId)
    }

    val isRealDexConnected = displayProfile.hasExternalDexDisplay
    val connectedTargetName = displayProfile.externalDisplayName ?: "Màn hình rời DeX"
    val appsByPackage = remember(allApps) { allApps.associateBy { it.packageName } }
    val pinnedApps = remember(allApps) { allApps.filter { it.isPinned } }

    // V1.2.1: DeX chạy độc lập 100% — điện thoại LUÔN giữ Chế độ Điều khiển DeX, không chuyển ngược về chế độ phản chiếu!

    fun updateSettings(next: PixdeskSettings) {
        val rotChanged = next.coverAutoRotateEnabled != settings.coverAutoRotateEnabled ||
            next.coverRotationDegrees != settings.coverRotationDegrees
        appRepository.savePixdeskSettings(next)
        // Đồng bộ TỨC THÌ xuống Trợ năng & bộ xoay màn hình ngoài!
        FlipControlAccessibilityService.syncCoverConfig()
        if (rotChanged) {
            onCoverRotationChanged(next.coverAutoRotateEnabled, next.coverRotationDegrees)
        }
    }

    fun refreshTogglesAsync() {
        quickActions.refreshNowAsync()
    }

    fun applyInnerTouchLockedConfirmed(enable: Boolean) {
        if (!enable) {
            DeviceFoldStateMachine.setManualInnerBrokenLock(false)
            updateSettings(settings.copy(innerTouchLocked = false, deadInnerScreenLockEnabled = false))
            localInnerLockOverlayVisible = false
            FlipControlAccessibilityService.setInnerTouchLockOverlay(false)
            DeviceFoldStateMachine.dispatchRestoreInnerImmediately("pixdesk_unlock")
            return
        }
        updateSettings(settings.copy(innerTouchLocked = true))
        if (FlipControlAccessibilityService.isEnabled) {
            localInnerLockOverlayVisible = false
            FlipControlAccessibilityService.setInnerTouchLockOverlay(true) {
                DeviceFoldStateMachine.setManualInnerBrokenLock(false)
                updateSettings(settings.copy(innerTouchLocked = false, deadInnerScreenLockEnabled = false))
            }
        } else {
            localInnerLockOverlayVisible = true
        }
    }

    fun setInnerTouchLocked(enable: Boolean) {
        if (!enable) {
            showConfirmInnerLockDialog = false
            applyInnerTouchLockedConfirmed(false)
        } else {
            // Bắt buộc xác nhận 2 bước tránh bấm nhầm làm khóa/đơ màn hình trong!
            showConfirmInnerLockDialog = true
        }
    }

    fun setAdvancedCoverBar(enable: Boolean) {
        updateSettings(settings.copy(advancedCoverLauncher = enable))
        if (FlipControlAccessibilityService.isEnabled) {
            FlipControlAccessibilityService.setFlexEdgePillVisible(enable)
        } else if (enable) {
            showPermissionWizard = true
        }
        refreshTogglesAsync()
    }

    fun setVirtualNavBarEnabled(enable: Boolean) {
        updateSettings(settings.copy(virtualNavBarEnabled = enable))
        if (enable && !FlipControlAccessibilityService.isEnabled) {
            Toast.makeText(context, "Hãy bật Trợ năng 'Pixdesk Quick Control' để hiển thị Thanh điều hướng ảo!", Toast.LENGTH_LONG).show()
            showPermissionWizard = true
        } else {
            Toast.makeText(
                context,
                if (enable) "Đã bật Thanh điều hướng ảo (◁ ○ ▢ ⌨)" else "Đã tắt Thanh điều hướng ảo",
                Toast.LENGTH_SHORT
            ).show()
        }
        refreshTogglesAsync()
    }

    // Quét app & đọc trạng thái CHỈ KHI giao diện thực sự đang hiển thị (RESUMED) -> giảm mạnh hoạt động nền & nhiệt độ!
    LaunchedEffect(lifecycleOwner) {
        allApps = appRepository.loadInstalledApps()
        launch { PixdeskAutoUpdater.checkForUpdates(force = false) }
        if (displayProfile.isCompactCover && settings.advancedCoverLauncher && FlipControlAccessibilityService.isEnabled) {
            FlipControlAccessibilityService.setFlexEdgePillVisible(true)
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            quickActions.readStateAsync()
            while (true) {
                delay(120_000L)
                quickActions.readStateAsync()
            }
        }
    }

    // V1.3.0: Chỉ đóng bảng Điều khiển khi người dùng CHỦ ĐỘNG bấm nút "▶ Chiếu App lên TV" trên thẻ cửa sổ game/APK gốc!
    LaunchedEffect(coverSharedState.mirrorLaunchNonce) {
        if (coverSharedState.mirrorLaunchNonce > 0L && isMouseModeActive) {
            isMouseModeActive = false
        }
    }

    // Khi rút cáp / ngắt TV -> lập tức thoát chế độ Bàn di chuột để màn hình trong hoạt động hoàn toàn bình thường!
    // (V1.1.5: Không tự động phủ màn hình đen Touchpad lên màn hình trong khi người dùng chưa bấm nút xuất DeX / Chuột!)
    LaunchedEffect(isRealDexConnected) {
        if (!isRealDexConnected && isMouseModeActive) {
            isMouseModeActive = false
        }
    }

    val dexbUi by dexbEngine.uiState.collectAsState()
    val launchTargetApp: (AppItem) -> Unit = remember(
        selectedTargetDisplayId,
        displayProfile.externalDisplayId,
        displayProfile.coverDisplayId,
        flexScaleMode,
        settings.floatingWindowsEnabled
    ) {
        { item ->
            val extId = displayProfile.externalDisplayId
            val targetingExternalDex = extId != null && selectedTargetDisplayId == extId
            val placement = if (settings.floatingWindowsEnabled && targetingExternalDex) {
                DexWindowPlacement.FLOATING
            } else {
                DexWindowPlacement.FULLSCREEN
            }

            if (targetingExternalDex && extId != null) {
                // V1.3.0: Luôn định tuyến qua DeX Engine (mở APK độc lập trên HDMI hoặc Cửa sổ S24 Ultra ngay trên Smart View TV!)
                val activeHost = CoverWorkspaceService.activeDexPresentation
                if (activeHost != null && activeHost.isHostShowing) {
                    activeHost.launchAppFromRemote(item)
                    isMouseModeActive = true
                } else {
                    CoverWorkspaceService.ensureDexOverlaysActive(context, extId)
                    isMouseModeActive = true
                    scope.launch {
                        delay(260L)
                        val readyHost = CoverWorkspaceService.activeDexPresentation
                        if (readyHost != null) {
                            readyHost.launchAppFromRemote(item)
                        } else {
                            CoverAppLauncher.launchAppIndependentOnDex(
                                context = context,
                                packageName = item.packageName,
                                externalDisplayId = extId,
                                placement = placement,
                                activityName = item.activityName
                            ) { res ->
                                if (res.launched && res.landedOnTargetDisplay) {
                                    CoverSessionStore.recordSession(
                                        WindowSessionCard(item.packageName, item.label, "Độc lập trên DeX")
                                    )
                                    CoverWorkspaceService.notifyDexAppLaunchedById(extId, false)
                                } else if (!res.message.isNullOrBlank()) {
                                    Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
            } else {
                val res = CoverAppLauncher.launchAppDetailed(
                    context = context,
                    packageName = item.packageName,
                    targetDisplayId = selectedTargetDisplayId,
                    placement = placement,
                    activityName = item.activityName,
                    allowFallbackToPhone = true
                )
                if (res.launched && res.landedOnTargetDisplay) {
                    val locLabel = when {
                        displayProfile.coverDisplayId != null && res.effectiveDisplayId == displayProfile.coverDisplayId -> "Ở màn ngoài Flex"
                        else -> "Ở màn trong"
                    }
                    CoverSessionStore.recordSession(WindowSessionCard(item.packageName, item.label, locLabel))
                } else if (!res.message.isNullOrBlank()) {
                    CoverSessionStore.setSystemBlockMessage(res.message)
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, settings.uiScalePercent, isEmulatingInnerOnCover) {
        val rawFactor = (settings.uiScalePercent / 100f).coerceIn(0.70f, 1.20f)
        val factor = if (isEmulatingInnerOnCover) (rawFactor * 0.84f).coerceIn(0.66f, 0.98f) else rawFactor
        Density(density = baseDensity.density * factor, fontScale = baseDensity.fontScale)
    }

    val badgeCount = if (realNotifications.isNotEmpty()) realNotifications.size else if (!isNotifListenerConnected) 1 else 0
    val isAppllama = settings.uiStyle.isAppllama
    val appllamaPalette = AppllamaTheme.paletteFor(settings)
    val effectiveIsDark = if (isAppllama) appllamaPalette.isDark else settings.wallpaperPreset.isDark

    fun cycleUiStyleQuick() {
        val nextStyle = settings.uiStyle.next()
        val nextWp = when (nextStyle) {
            PixdeskUiStyle.APPLLAMA_LIGHT -> PixdeskWallpaperPreset.S24_AURORA_SKY
            PixdeskUiStyle.APPLLAMA_DARK -> PixdeskWallpaperPreset.S24_OCEAN_GLASS
            PixdeskUiStyle.PASTEL_CLASSIC -> PixdeskWallpaperPreset.PASTEL_SKY_CREAM
        }
        updateSettings(settings.copy(uiStyle = nextStyle, wallpaperPreset = nextWp, customWallpaperUri = null))
        Toast.makeText(context, "Giao diện: ${nextStyle.label}", Toast.LENGTH_SHORT).show()
    }

    CompositionLocalProvider(LocalDensity provides scaledDensity) {
        PixdeskBackdrop(
            preset = settings.wallpaperPreset,
            customWallpaperUri = settings.customWallpaperUri,
            appRepository = appRepository,
            uiStyle = settings.uiStyle
        ) {
            Box(
                modifier = if (isEmulatingInnerOnCover) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                }
            ) {
                // Chuyển cảnh mượt 120Hz (slide + fade đồng bộ GPU giữa Trang chính / Lily AI Box / Lái xe / Cài đặt đầy đủ / Chuột DeX!)
                AnimatedContent(
                    targetState = when {
                        isMouseModeActive -> "MOUSE"
                        showDexbOneUiScreen -> "DEXB_ONEUI"
                        showLilyAiBox -> "LILY_AI"
                        showDrivingMode -> "DRIVING"
                        showFullControlScreen -> "FULL_SETTINGS"
                        else -> "MAIN_TABS"
                    },
                    transitionSpec = {
                        if (targetState == "FULL_SETTINGS" || targetState == "MOUSE" || targetState == "DRIVING" || targetState == "LILY_AI" || targetState == "DEXB_ONEUI") {
                            (slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 5 } +
                                fadeIn(tween(200, easing = FastOutSlowInEasing))) togetherWith
                                (fadeOut(tween(150, easing = FastOutSlowInEasing)))
                        } else {
                            (fadeIn(tween(200, easing = FastOutSlowInEasing))) togetherWith
                                (slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { it / 5 } +
                                    fadeOut(tween(150, easing = FastOutSlowInEasing)))
                        }
                    },
                    label = "pixdesk_root_mode"
                ) { screenMode ->
                    when (screenMode) {
                        "DEXB_ONEUI" -> DexbOneUiDesktopScreen(
                            isCompactCover = displayProfile.isCompactCover,
                            coverDisplayId = displayProfile.coverDisplayId,
                            quickActions = quickActions,
                            onBack = { showDexbOneUiScreen = false }
                        )

                        "LILY_AI" -> LilyAiBoxScreen(
                            quickActions = quickActions,
                            isCompactCover = displayProfile.isCompactCover,
                            onClose = { showLilyAiBox = false }
                        )

                        "DRIVING" -> OneUi9DrivingModeScreen(
                            settings = settings,
                            quickActions = quickActions,
                            targetDisplayId = displayProfile.displayId,
                            isCompactCover = displayProfile.isCompactCover,
                            onUpdateSettings = ::updateSettings,
                            onOpenLilyAi = {
                                showDrivingMode = false
                                showLilyAiBox = true
                            },
                            onClose = { showDrivingMode = false }
                        )

                        "MOUSE" -> TouchpadModeOverlay(
                            connectedTargetName = connectedTargetName,
                            targetMouseDisplayId = dexbUi.desktopDisplayId.takeIf { it > 0 }
                                ?: displayProfile.externalDisplayId ?: android.view.Display.DEFAULT_DISPLAY,
                            pinnedApps = (pinnedApps + allApps).distinctBy { it.packageName }.take(16),
                            pointerScale = settings.pointerSize.scale,
                            initialSensitivity = settings.touchSensitivity,
                            onSensitivityChanged = { updateSettings(settings.copy(touchSensitivity = it)) },
                            isWirelessAdbConnected = wirelessAdbState.isConnected,
                            onOpenWirelessAdb = { showWirelessAdbDialog = true },
                            onOpenPermissionWizard = { showPermissionWizard = true },
                            onCursorMove = onExternalCursorMove,
                            onCursorClick = onExternalCursorClick,
                            onCursorDoubleClick = onExternalCursorDoubleClick,
                            onCursorRightClick = onExternalCursorRightClick,
                            onCursorScroll = onExternalCursorScroll,
                            onCursorDragHold = onExternalCursorDragHold,
                            onShowDesktopDex = {
                                val host = CoverWorkspaceService.activeDexPresentation
                                if (DexbRemote.key(android.view.KeyEvent.KEYCODE_HOME)) {
                                    // Desktop đang chạy tự xử lý phím.
                                } else if (host != null) {
                                    host.showDesktopFromTouchpad()
                                } else {
                                    onShowDexDesktopClean()
                                    displayProfile.externalDisplayId?.let(onLaunchDexDesktop)
                                }
                            },
                            onToggleDexStartMenu = {
                                val host = CoverWorkspaceService.activeDexPresentation
                                if (DexbRemote.key(android.view.KeyEvent.KEYCODE_ALL_APPS)) {
                                    // Desktop đang chạy tự xử lý phím.
                                } else if (host != null) {
                                    host.toggleStartMenuFromTouchpad()
                                } else {
                                    val extId = displayProfile.externalDisplayId
                                    if (extId != null) {
                                        CoverWorkspaceService.ensureDexOverlaysActive(context, extId)
                                        scope.launch {
                                            delay(260L)
                                            CoverWorkspaceService.activeDexPresentation?.toggleStartMenuFromTouchpad()
                                        }
                                    } else {
                                        onToggleDexStartMenu()
                                    }
                                }
                            },
                            onToggleDexSearch = {
                                val host = CoverWorkspaceService.activeDexPresentation
                                if (DexbRemote.key(android.view.KeyEvent.KEYCODE_SEARCH)) {
                                    // Desktop đang chạy tự xử lý phím.
                                } else if (host != null) {
                                    host.toggleSearchFromTouchpad()
                                } else {
                                    val extId = displayProfile.externalDisplayId
                                    if (extId != null) {
                                        CoverWorkspaceService.ensureDexOverlaysActive(context, extId)
                                        scope.launch {
                                            delay(260L)
                                            CoverWorkspaceService.activeDexPresentation?.toggleSearchFromTouchpad()
                                        }
                                    }
                                }
                            },
                            onToggleDexQuickPanel = {
                                val host = CoverWorkspaceService.activeDexPresentation
                                if (DexbRemote.key(android.view.KeyEvent.KEYCODE_NOTIFICATION)) {
                                    // Desktop đang chạy tự xử lý phím.
                                } else if (host != null) {
                                    host.toggleQuickPanelFromTouchpad()
                                } else {
                                    val extId = displayProfile.externalDisplayId
                                    if (extId != null) {
                                        CoverWorkspaceService.ensureDexOverlaysActive(context, extId)
                                        scope.launch {
                                            delay(260L)
                                            CoverWorkspaceService.activeDexPresentation?.toggleQuickPanelFromTouchpad()
                                        }
                                    }
                                }
                            },
                            onToggleDexNotifications = {
                                val host = CoverWorkspaceService.activeDexPresentation
                                if (DexbRemote.key(android.view.KeyEvent.KEYCODE_NOTIFICATION)) {
                                    // Desktop đang chạy tự xử lý phím.
                                } else if (host != null) {
                                    host.toggleNotificationsFromTouchpad()
                                } else {
                                    val extId = displayProfile.externalDisplayId
                                    if (extId != null) {
                                        CoverWorkspaceService.ensureDexOverlaysActive(context, extId)
                                        scope.launch {
                                            delay(260L)
                                            CoverWorkspaceService.activeDexPresentation?.toggleNotificationsFromTouchpad()
                                        }
                                    }
                                }
                            },
                            onSendBackDex = {
                                val handled = CoverWorkspaceService.activeDexPresentation?.handleBackFromRemote() == true
                                if (!handled) {
                                    val extId = displayProfile.externalDisplayId
                                    if (extId != null) {
                                        if (WirelessAdbEngine.isConnected()) {
                                            WirelessAdbEngine.sendKeyEventOnDisplayAsync(extId, android.view.KeyEvent.KEYCODE_BACK)
                                        } else {
                                            FlipControlAccessibilityService.performBack(extId)
                                        }
                                    }
                                }
                            },
                            onSendRecentsDex = {
                                val extId = displayProfile.externalDisplayId
                                if (extId != null) {
                                    if (WirelessAdbEngine.isConnected()) {
                                        WirelessAdbEngine.sendKeyEventOnDisplayAsync(extId, android.view.KeyEvent.KEYCODE_APP_SWITCH)
                                    } else {
                                        FlipControlAccessibilityService.performRecents(extId)
                                    }
                                }
                            },
                            onLaunchAppExternal = { app ->
                                val extId = displayProfile.externalDisplayId
                                if (extId == null) {
                                    Toast.makeText(context, "Chưa phát hiện màn hình rời Samsung DeX.", Toast.LENGTH_SHORT).show()
                                } else {
                                    // Giữ nguyên điện thoại làm Bàn di chuột Samsung DeX — mở app 100% độc lập trên màn rời/TV!
                                    val activeHost = CoverWorkspaceService.activeDexPresentation
                                    if (activeHost != null && activeHost.isHostShowing) {
                                        activeHost.launchAppFromRemote(app)
                                    } else {
                                        CoverWorkspaceService.ensureDexOverlaysActive(context, extId)
                                        scope.launch {
                                            delay(220L)
                                            val readyHost = CoverWorkspaceService.activeDexPresentation
                                            if (readyHost != null) {
                                                readyHost.launchAppFromRemote(app)
                                            } else {
                                                CoverAppLauncher.launchAppOnExternalDisplay(
                                                    context = context,
                                                    packageName = app.packageName,
                                                    externalDisplayId = extId,
                                                    placement = CoverWorkspaceService.activeDexPlacement,
                                                    activityName = app.activityName
                                                ) { res ->
                                                    if (res.launched && res.landedOnTargetDisplay) {
                                                        CoverSessionStore.recordSession(WindowSessionCard(app.packageName, app.label, "Độc lập trên DeX"))
                                                        CoverWorkspaceService.refreshDexTaskbar()
                                                    } else if (!res.message.isNullOrBlank()) {
                                                        Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            onOpenDexSettings = { showWallpaperDialog = true },
                            onOpenBluetoothSettings = { quickActions.openBluetoothDetail() },
                            onExitMouseMode = { isMouseModeActive = false }
                        )

                        "FULL_SETTINGS" -> PixdeskFullControlScreen(
                            settings = settings,
                            displayProfile = displayProfile,
                            toggleState = toggleState,
                            totalInstalledApps = allApps.size,
                            quickActions = quickActions,
                            onUpdateSettings = ::updateSettings,
                            onToggleInnerLock = ::setInnerTouchLocked,
                            onToggleAdvancedCoverBar = ::setAdvancedCoverBar,
                            onOpenAirMouse = {
                                if (isRealDexConnected) isMouseModeActive = true else showConnectDexDialog = true
                            },
                            onLaunchDexNow = {
                                val extId = displayProfile.externalDisplayId
                                if (extId != null) {
                                    onLaunchDexDesktop(extId)
                                    showFullControlScreen = false
                                    isMouseModeActive = true
                                } else {
                                    showConnectDexDialog = true
                                }
                            },
                            onOpenTvCast = { showConnectDexDialog = true },
                            onOpenWallpaper = { showWallpaperDialog = true },
                            onOpenCoverAppsPicker = { showCoverAppsDialog = true },
                            onOpenPermissionWizard = { showPermissionWizard = true },
                            onBack = { showFullControlScreen = false }
                        )

                        else -> Column(
                            modifier = Modifier.fillMaxSize()
                        ) {
                            // Thanh Giả lập Màn hình trong gọn đẹp khi mở Màn trong lúc gập máy + cầu nối bấm thẳng hộp thoại màn trong!
                            if (isEmulatingInnerOnCover) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (effectiveIsDark) Color(0xCC111827) else Color(0xE6FFFFFF))
                                        .border(0.7.dp, if (effectiveIsDark) Color(0x3360A5FA) else Color(0x332563EB), RoundedCornerShape(14.dp))
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF22C55E))
                                        )
                                        Text(
                                            text = "Giả lập Màn trong · Mở 100% app",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (effectiveIsDark) Color(0xFFE2E8F0) else Color(0xFF0F172A),
                                            maxLines = 1
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFF2563EB))
                                            .clickable {
                                                CoverSessionStore.selectTab(CoverTab.APPS)
                                                onOpenCoverWorkspace()
                                            }
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text("Về Màn ngoài", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                                    }
                                }
                                innerMirrorSnap?.let { snap ->
                                    if (snap.packageName.isNotBlank()) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (effectiveIsDark) Color(0xD91E293B) else Color(0xF0EFF6FF))
                                                .padding(horizontal = 9.dp, vertical = 5.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "Đang chờ ở màn trong: ${snap.appLabel}",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (effectiveIsDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8),
                                                    maxLines = 1,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(Color(0xFF059669))
                                                        .clickable {
                                                            CoverAppLauncher.launchAppDetailed(
                                                                context = context,
                                                                packageName = snap.packageName,
                                                                targetDisplayId = displayProfile.displayId,
                                                                placement = DexWindowPlacement.FULLSCREEN
                                                            )
                                                        }
                                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                                ) {
                                                    Text("Kéo ra đây", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                }
                                            }
                                            if (snap.actionButtons.isNotEmpty()) {
                                                LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    items(snap.actionButtons, key = { "inner_btn_$it" }) { btnLabel ->
                                                        Box(
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .background(if (effectiveIsDark) Color(0xFF334155) else Color.White)
                                                                .clickable {
                                                                    val clicked = FlipControlAccessibilityService.clickInnerDisplayButton(btnLabel)
                                                                    if (clicked) {
                                                                        Toast.makeText(context, "Đã bấm '$btnLabel' trên màn trong!", Toast.LENGTH_SHORT).show()
                                                                    }
                                                                }
                                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                                        ) {
                                                            Text(
                                                                text = btnLabel,
                                                                fontSize = 9.5.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = if (effectiveIsDark) Color.White else Color(0xFF0F172A),
                                                                maxLines = 1
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (isAppllama) {
                                AppllamaMobileTopBar(
                                    activeTab = activeTab,
                                    toggleState = toggleState,
                                    notificationCount = badgeCount,
                                    settings = settings,
                                    palette = appllamaPalette,
                                    onSelectTab = ::navigateToTab,
                                    onSearchBarClick = { navigateToTab(PixdeskTab.SETTINGS) },
                                    onQuickStyleCycle = ::cycleUiStyleQuick,
                                    onOpenWallpaper = { showWallpaperDialog = true },
                                    onOpenCoverWorkspace = {
                                        CoverSessionStore.selectTab(CoverTab.APPS)
                                        onOpenCoverWorkspace()
                                    },
                                    onDoubleTapAvatar = {
                                        if (settings.doubleTapToSleepEnabled) {
                                            FlipControlAccessibilityService.performLockScreen()
                                        }
                                    }
                                )
                            } else {
                                PixdeskTopBar(
                                    activeTab = activeTab,
                                    toggleState = toggleState,
                                    notificationCount = badgeCount,
                                    settings = settings,
                                    onSelectTab = ::navigateToTab,
                                    onOpenCoverWorkspace = {
                                        CoverSessionStore.selectTab(CoverTab.APPS)
                                        onOpenCoverWorkspace()
                                    },
                                    onDoubleTapClock = {
                                        if (settings.doubleTapToSleepEnabled) {
                                            FlipControlAccessibilityService.performLockScreen()
                                        }
                                    }
                                )
                            }

                            // Chuyển cảnh vuốt lướt ngang mượt 120Hz (giữ sẵn 1 trang liền kề để vuốt không bị giật/khựng!)
                            HorizontalPager(
                                state = mainPagerState,
                                beyondViewportPageCount = 1,
                                modifier = Modifier.weight(1f).fillMaxWidth()
                            ) { pageIndex ->
                                when (mainTabs[pageIndex]) {
                                    PixdeskTab.HOME -> {
                                        PixdeskHomeWorkspaceScreen(
                                            displayProfile = displayProfile,
                                            toggleState = toggleState,
                                            settings = settings,
                                            updateState = updateState,
                                            totalInstalledApps = allApps.size,
                                            mouseCountdownSeconds = mouseCountdownSeconds,
                                            connectedTargetName = connectedTargetName,
                                            isCoverServiceActive = coverSharedState.isCoverServiceActive,
                                            onToggleMasterEnabled = { enabled ->
                                                onToggleCoverService(enabled)
                                                refreshTogglesAsync()
                                            },
                                            onShutdownPixdeskCompletely = onShutdownPixdeskCompletely,
                                            onUpdateSettings = ::updateSettings,
                                            onSetAutoRotate = { quickActions.setAutoRotateDirect(it) },
                                            onToggleAdvancedCoverBar = ::setAdvancedCoverBar,
                                            onOpenCoverWorkspace = {
                                                CoverSessionStore.selectTab(CoverTab.APPS)
                                                onOpenCoverWorkspace()
                                            },
                                            onOpenCoverAppsPicker = { showCoverAppsDialog = true },
                                            onOpenHiddenApps = { showHiddenAppsDialog = true },
                                            onOpenWallpaper = { showWallpaperDialog = true },
                                            onOpenPermissionWizard = { showPermissionWizard = true },
                                            onCycleUiStyle = ::cycleUiStyleQuick,
                                            onCheckAutoUpdate = { scope.launch { PixdeskAutoUpdater.checkForUpdates(force = true) } },
                                            onInstallAutoUpdate = { upd ->
                                                PixdeskAutoUpdater.startDownloadAndInstall(
                                                    context = context,
                                                    info = upd,
                                                    targetDisplayId = displayProfile.displayId
                                                )
                                            },
                                            onToggleInnerLock = ::setInnerTouchLocked,
                                            onLaunchDexDesktop = {
                                                val dexb = com.flipafk.hub.dexb.DexbEngineManager.get(context)
                                                val extId = dexb.uiState.value.selectedDisplayId.takeIf { it > 0 }
                                                    ?: displayProfile.externalDisplayId
                                                if (dexb.service != null && extId != null && extId > 0) {
                                                    dexb.toggleDesktop(extId) { msg ->
                                                        if (msg.isNotBlank()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    }
                                                } else {
                                                    showDexbOneUiScreen = true
                                                }
                                            },
                                            onOpenDexbOneUi = { showDexbOneUiScreen = true },
                                            onConnectTvMirror = { showDexbOneUiScreen = true },
                                            onOpenAirMouse = { showDexbOneUiScreen = true },
                                            onOpenDrivingMode = { showDrivingMode = true },
                                            onOpenLilyAi = { showLilyAiBox = true },
                                            onDisableAccessibilityCompat = {
                                                if (FlipControlAccessibilityService.disableServiceSelf()) {
                                                    refreshTogglesAsync()
                                                    Toast.makeText(context, "Đã tắt Pixdesk Quick Control — mở mọi App Ngân hàng & Game mượt!", Toast.LENGTH_LONG).show()
                                                } else {
                                                    quickActions.openAccessibilitySettings()
                                                }
                                            },
                                            onRepairCoverGeometry = {
                                                updateSettings(
                                                    settings.copy(
                                                        coverUiScalePercent = 88,
                                                        coverLayoutMode = "fit_full",
                                                        iconScalePercent = 100,
                                                        coverGridColumns = 4,
                                                        coverAspectPreset = com.flipafk.hub.model.CoverAspectPreset.NATIVE
                                                    )
                                                )
                                                WirelessAdbEngine.forceResetCoverDisplayToFactoryAsync(displayProfile.coverDisplayId) { ok, msg ->
                                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                                    onRefreshDisplayProfile()
                                                    if (!ok) {
                                                        showWirelessAdbDialog = true
                                                    }
                                                }
                                            },
                                            onCancelCountdown = dexbEngine::cancelControlCountdown
                                        )
                                    }

                                    PixdeskTab.APPS -> PixdeskAppDrawerScreen(
                                        allApps = allApps,
                                        settings = settings,
                                        widthDp = displayProfile.widthDp,
                                        onLaunchApp = launchTargetApp,
                                        onTogglePin = { pkg ->
                                            appRepository.togglePinned(pkg)
                                            allApps = allApps.map { if (it.packageName == pkg) it.copy(isPinned = !it.isPinned) else it }
                                        },
                                        onHideApp = { pkg ->
                                            updateSettings(settings.copy(hiddenPackages = settings.hiddenPackages + pkg))
                                        },
                                        onToggleHiddenApp = { pkg ->
                                            val next = settings.hiddenPackages.toMutableSet()
                                            if (!next.add(pkg)) next.remove(pkg)
                                            updateSettings(settings.copy(hiddenPackages = next))
                                        },
                                        onUnhideAllApps = {
                                            updateSettings(settings.copy(hiddenPackages = emptySet()))
                                        },
                                        onChangeIconScale = { nextScale ->
                                            updateSettings(settings.copy(iconScalePercent = nextScale.coerceIn(50, 160)))
                                        },
                                        onOpenFolder = { openFolder = it },
                                        onCreateFolderClick = { showCreateFolderDialog = true }
                                    )

                                    PixdeskTab.WINDOWS -> PixdeskWindowsScreen(
                                        sessions = sessions,
                                        appsByPackage = appsByPackage,
                                        isDark = effectiveIsDark,
                                        taskScalePercent = settings.taskScalePercent,
                                        adbConnected = wirelessAdbState.isConnected,
                                        onResumeSession = { card ->
                                            if (card.packageName == "com.flipafk.hub") {
                                                navigateToTab(PixdeskTab.HOME)
                                            } else {
                                                appsByPackage[card.packageName]?.let(launchTargetApp)
                                            }
                                        },
                                        onCloseSession = { pkg -> SessionCloser.closeOne(context, pkg, wirelessAdbState.isConnected) },
                                        onCloseAll = { SessionCloser.closeAll(context, wirelessAdbState.isConnected) }
                                    )

                                    PixdeskTab.SETTINGS -> {
                                        PixdeskQuickSettingsScreen(
                                            settings = settings,
                                            displayProfile = displayProfile,
                                            toggleState = toggleState,
                                            mediaSnapshot = mediaSnapshot,
                                            quickActions = quickActions,
                                            widthDp = displayProfile.widthDp,
                                            onUpdateSettings = ::updateSettings,
                                            onRefreshToggles = ::refreshTogglesAsync,
                                            onSetWindowBrightness = onSetWindowBrightness,
                                            onToggleInnerLock = ::setInnerTouchLocked,
                                            onToggleNavBarOverlay = { setVirtualNavBarEnabled(!settings.virtualNavBarEnabled) },
                                            onOpenWallpaperDialog = { showWallpaperDialog = true },
                                            onOpenHiddenAppsDialog = { showHiddenAppsDialog = true },
                                            onOpenFullPixdeskSettings = { showFullControlScreen = true },
                                            onOpenPermissionWizard = { showPermissionWizard = true },
                                            onOpenWirelessAdbDialog = { showWirelessAdbDialog = true },
                                            onOpenDrivingMode = { showDrivingMode = true },
                                            onOpenLilyAi = { showLilyAiBox = true },
                                            onOpenTvCast = { showDexbOneUiScreen = true }
                                        )
                                    }

                                    PixdeskTab.NOTIFICATIONS -> {
                                        PixdeskNotificationsScreen(
                                            notifications = realNotifications,
                                            isListenerConnected = isNotifListenerConnected,
                                            toggleState = toggleState,
                                            appsByPackage = appsByPackage,
                                            isDark = effectiveIsDark,
                                            onDismissOne = { key -> PixdeskNotificationListenerService.dismissNotification(key) },
                                            onDismissAll = { PixdeskNotificationListenerService.dismissAllNotifications() },
                                            onOpenNotificationAccess = { quickActions.openNotificationListenerSettings() },
                                            onOpenBatterySaver = {
                                                quickActions.togglePowerSavingDirect(
                                                    onRefreshed = ::refreshTogglesAsync,
                                                    onNeedUnlockWizard = { showPermissionWizard = true }
                                                )
                                            },
                                            onLaunchPackage = { pkg -> appsByPackage[pkg]?.let(launchTargetApp) }
                                        )
                                    }
                                }
                            }

                            val showDock = when (settings.dockPinMode) {
                                DockPinMode.ALWAYS -> true
                                DockPinMode.HIDDEN -> false
                                DockPinMode.AUTO -> activeTab == PixdeskTab.HOME || !displayProfile.isCompactCover
                            }
                            AnimatedVisibility(
                                visible = showDock,
                                enter = slideInVertically(tween(170), initialOffsetY = { it }) + fadeIn(tween(150)),
                                exit = slideOutVertically(tween(140), targetOffsetY = { it }) + fadeOut(tween(120))
                            ) {
                                PixdeskFloatingDock(
                                    isDark = settings.wallpaperPreset.isDark,
                                    uiStyle = settings.uiStyle,
                                    palette = appllamaPalette,
                                    pinnedApps = pinnedApps,
                                    taskScalePercent = settings.taskScalePercent,
                                    iconScalePercent = settings.iconScalePercent,
                                    onHomeClick = { navigateToTab(PixdeskTab.HOME) },
                                    onDrawerClick = { navigateToTab(PixdeskTab.APPS) },
                                    onAirMouseClick = { showDexbOneUiScreen = true },
                                    onLaunchApp = launchTargetApp
                                )
                            }
                        }
                    }
                }

                if (showWallpaperDialog) {
                    PixdeskWallpaperDialog(settings, appRepository, ::updateSettings) { showWallpaperDialog = false }
                }

                if (showHiddenAppsDialog) {
                    PixdeskHiddenAppsDialog(
                        allApps = allApps,
                        hiddenPackages = settings.hiddenPackages,
                        onToggleHidden = { pkg ->
                            val next = settings.hiddenPackages.toMutableSet()
                            if (!next.add(pkg)) next.remove(pkg)
                            updateSettings(settings.copy(hiddenPackages = next))
                        },
                        onUnhideAll = {
                            updateSettings(settings.copy(hiddenPackages = emptySet()))
                        },
                        onDismiss = { showHiddenAppsDialog = false }
                    )
                }

                if (showCoverAppsDialog) {
                    PixdeskCoverAppsDialog(
                        allApps = allApps,
                        coverAllowedPackages = settings.coverAllowedPackages,
                        onToggleCoverApp = { pkg ->
                            val base = if (settings.coverAllowedPackages.isEmpty()) {
                                allApps.map { it.packageName }.toMutableSet()
                            } else {
                                settings.coverAllowedPackages.toMutableSet()
                            }
                            if (!base.add(pkg)) base.remove(pkg)
                            updateSettings(settings.copy(coverAllowedPackages = base))
                        },
                        onEnableAll = { updateSettings(settings.copy(coverAllowedPackages = emptySet())) },
                        onOpenMultiStar = { quickActions.openGoodLockOrLabs() },
                        onDismiss = { showCoverAppsDialog = false }
                    )
                }

                if (showCreateFolderDialog) {
                    PixdeskCreateFolderDialog(
                        visibleApps = allApps.filterNot { it.packageName in settings.hiddenPackages },
                        onCreate = { name, pkgs ->
                            val created = AppFolder(UUID.randomUUID().toString(), name, pkgs)
                            updateSettings(settings.copy(folders = settings.folders + created))
                            showCreateFolderDialog = false
                        },
                        onDismiss = { showCreateFolderDialog = false }
                    )
                }

                openFolder?.let { folder ->
                    PixdeskFolderViewerDialog(
                        folder = folder,
                        appsByPackage = appsByPackage,
                        onLaunchApp = launchTargetApp,
                        onDeleteFolder = { id ->
                            updateSettings(settings.copy(folders = settings.folders.filterNot { it.id == id }))
                        },
                        onDismiss = { openFolder = null }
                    )
                }

                if (showConnectDexDialog) {
                    LaunchedEffect(Unit) {
                        showConnectDexDialog = false
                        showDexbOneUiScreen = true
                    }
                }

                if (showPermissionWizard) {
                    PixdeskPermissionWizardDialog(
                        toggleState = toggleState,
                        isNotifConnected = isNotifListenerConnected,
                        quickActions = quickActions,
                        onOpenWirelessAdb = { showWirelessAdbDialog = true },
                        onDismiss = { showPermissionWizard = false }
                    )
                }

                if (showWirelessAdbDialog) {
                    PixdeskWirelessAdbDialog(
                        quickActions = quickActions,
                        onConnected = {
                            refreshTogglesAsync()
                            Toast.makeText(
                                context,
                                "Đã bật Gỡ lỗi Wi-Fi trực tiếp — bật/tắt hệ thống & xuất DeX thực thụ sẵn sàng!",
                                Toast.LENGTH_LONG
                            ).show()
                        },
                        onDismiss = { showWirelessAdbDialog = false }
                    )
                }

                if (showConfirmInnerLockDialog) {
                    AlertDialog(
                        onDismissRequest = { showConfirmInnerLockDialog = false },
                        title = { Text("Xác nhận khóa cảm ứng màn hình trong (2/2)") },
                        text = {
                            Text(
                                "Chế độ này sẽ phủ màn hình đen chặn cảm ứng trên màn hình trong (hữu ích khi bỏ túi hoặc khi màn trong bị loạn cảm ứng).\n\n" +
                                    "Bạn luôn có thể mở khóa ngay bằng nút đỏ trên màn hình, hoặc mở lại nắp máy / nhấn giữ nút Giảm âm lượng."
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showConfirmInnerLockDialog = false
                                    applyInnerTouchLockedConfirmed(true)
                                }
                            ) {
                                Text("Xác nhận khóa", color = Color(0xFFEF4444), fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showConfirmInnerLockDialog = false }) {
                                Text("Hủy")
                            }
                        }
                    )
                }

                if (mouseCountdownSeconds != null && (showDexbOneUiScreen || showFullControlScreen || showDrivingMode || showLilyAiBox)) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(12.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFF142D57))
                            .padding(start = 16.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Mở phần điều khiển DeX sau $mouseCountdownSeconds giây",
                            modifier = Modifier.weight(1f),
                            fontSize = 13.sp,
                            color = Color.White
                        )
                        TextButton(onClick = dexbEngine::cancelControlCountdown) {
                            Text("Ở lại đây", color = Color(0xFF93C5FD))
                        }
                    }
                }

                AnimatedVisibility(
                    visible = localInnerLockOverlayVisible,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(150))
                ) {
                    InnerTouchLockOverlay(
                        onUnlock = {
                            applyInnerTouchLockedConfirmed(false)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun InnerTouchLockOverlay(
    onUnlock: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onUnlock() })
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.LockOpen,
                contentDescription = "Mở khoá màn trong",
                tint = Color(0xFF94A3B8),
                modifier = Modifier.size(34.dp)
            )
            Text(
                text = "Đang khoá cảm ứng màn hình trong",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFE2E8F0),
                textAlign = TextAlign.Center
            )
            Text(
                text = "Chạm đúp vào màn hình hoặc bấm nút bên dưới để mở khoá",
                fontSize = 12.sp,
                color = Color(0xFF64748B),
                textAlign = TextAlign.Center
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF1E293B))
                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(22.dp))
                    .clickable(onClick = onUnlock)
                    .padding(horizontal = 22.dp, vertical = 10.dp)
            ) {
                Text("Mở khoá ngay", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

@Composable
private fun PixdeskFloatingDock(
    isDark: Boolean,
    uiStyle: PixdeskUiStyle,
    palette: AppllamaPalette,
    pinnedApps: List<AppItem>,
    taskScalePercent: Int = 100,
    iconScalePercent: Int = 100,
    onHomeClick: () -> Unit,
    onDrawerClick: () -> Unit,
    onAirMouseClick: () -> Unit,
    onLaunchApp: (AppItem) -> Unit
) {
    val useAppllama = uiStyle.isAppllama
    val cardBg = if (useAppllama) palette.lensCard.copy(alpha = 0.96f) else PixdeskColors.cardSurface(isDark)
    val textMain = if (useAppllama) palette.labelPrimary else PixdeskColors.primaryText(isDark)
    val scale = (taskScalePercent / 100f).coerceIn(0.75f, 1.35f)
    val iconScale = (iconScalePercent / 100f).coerceIn(0.65f, 1.35f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(cardBg)
            .then(
                if (useAppllama) Modifier.border(1.dp, palette.hairlineStrong, RoundedCornerShape(24.dp))
                else Modifier
            )
            .padding(horizontal = 8.dp, vertical = (5f * scale).dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Image(
            painter = painterResource(id = R.drawable.app_avatar),
            contentDescription = "Pixdesk Home",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size((34f * scale).dp)
                .clip(if (useAppllama) RoundedCornerShape(10.dp) else CircleShape)
                .clickable(onClick = onHomeClick)
        )

        IconButton(onClick = onDrawerClick, modifier = Modifier.size((34f * scale).dp)) {
            Icon(Icons.Outlined.GridView, "Ngăn kéo ứng dụng", tint = textMain, modifier = Modifier.size((20f * scale).dp))
        }

        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(pinnedApps.take(6), key = { "pdock_${it.packageName}" }) { app ->
                val bmp = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                bmp?.let {
                    Image(
                        bitmap = it,
                        contentDescription = app.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size((32f * scale * iconScale).coerceIn(22f, 44f).dp)
                            .clickable { onLaunchApp(app) }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .size((34f * scale).dp)
                .clip(CircleShape)
                .then(
                    if (useAppllama) Modifier.background(palette.accent)
                    else Modifier.background(PixdeskColors.ActiveGlowBrush)
                )
                .clickable(onClick = onAirMouseClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.SettingsRemote,
                "Điều khiển DeX",
                tint = if (useAppllama) palette.accentInk else Color(0xFF111827),
                modifier = Modifier.size((18f * scale).dp)
            )
        }
    }
}
