package com.flipafk.hub.ui.cover

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.flipafk.hub.R
import com.flipafk.hub.cover.AppDisplayProfileStore
import com.flipafk.hub.cover.CoverCutoutRatioMode
import com.flipafk.hub.cover.InnerScreenRescueBridge
import com.flipafk.hub.cover.SafeRollbackWatchdog
import com.flipafk.hub.data.*
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.CoverAspectPreset
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskUiStyle
import com.flipafk.hub.model.PixdeskWallpaperPreset
import com.flipafk.hub.model.QuickToolId
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.OneUi9DrivingModeScreen
import com.flipafk.hub.ui.TouchpadModeOverlay
import com.flipafk.hub.ui.ai.LilyAiBoxScreen
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import com.flipafk.hub.ui.pixdesk.HighContrastIconLabel
import com.flipafk.hub.ui.pixdesk.PixdeskBackdrop
import com.flipafk.hub.ui.pixdesk.PixdeskColors
import com.flipafk.hub.ui.pixdesk.PixdeskPermissionWizardDialog
import com.flipafk.hub.ui.pixdesk.PixdeskWirelessAdbDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class CoverQuickTile(
    val icon: ImageVector,
    val label: String,
    val active: Boolean,
    val onClick: () -> Unit,
    val onLongClick: () -> Unit = onClick
)

/**
 * Giao diện Màn hình ngoài Flex Window Pixdesk v14.0 (Galaxy Z Flip 5 — 720×748):
 * - Gập máy là mở thẳng trang Ứng dụng (lưới icon gọn đẹp, chạm mở ngay)
 * - Vuốt lướt ngang 120Hz (HorizontalPager) giữa 5 trang: Ứng dụng ↔ Điều khiển ↔ Màn trong ảo ↔ Đa nhiệm ↔ Trạng thái
 * - Giả lập Màn trong ảo khớp đúng tỷ lệ khung hình ngoài, đọc trực tiếp nút/hộp thoại ở màn trong để bấm không cần mở máy
 * - Hỗ trợ Xoay màn hình ngoài (cả cảm biến lẫn xoay thủ công 0°/90°/180°/270° đảm bảo xoay được 100%)
 * - Nhấp 2 lần vào thanh trên hoặc vùng trống để Tắt/Khoá màn hình tức thì!
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverWorkspaceScreen(
    displayProfile: DisplayProfile,
    runningViaPresentation: Boolean,
    appRepository: AppRepository,
    quickActions: QuickActionsController,
    fallbackRotationDegrees: Int = 0,
    onCoverRotationChanged: (autoSensor: Boolean, degrees: Int) -> Unit = { _, _ -> },
    onExpandToInnerScreen: () -> Unit,
    onKeepOnCoverScreen: () -> Unit,
    onLaunchExternalDex: () -> Unit,
    onExternalCursorMove: (Float, Float) -> Unit = { x, y ->
        CoverWorkspaceService.activeDexPresentation?.updateCursorPosition(x, y)
    },
    onExternalCursorClick: () -> Boolean = {
        CoverWorkspaceService.activeDexPresentation?.dispatchLeftClick() == true
    },
    onExternalCursorDoubleClick: () -> Boolean = {
        CoverWorkspaceService.activeDexPresentation?.dispatchDoubleClick() == true
    },
    onExternalCursorRightClick: () -> Boolean = {
        CoverWorkspaceService.activeDexPresentation?.dispatchRightClickContextMenu() == true
    },
    onExternalCursorScroll: (Float, Float) -> Boolean = { dx, dy ->
        CoverWorkspaceService.activeDexPresentation?.dispatchScroll(dx, dy) == true
    },
    onExternalCursorDragHold: (Boolean) -> Boolean = { active ->
        CoverWorkspaceService.activeDexPresentation?.setDragHold(active) == true
    },
    onToggleDexStartMenu: () -> Unit = {
        CoverWorkspaceService.activeDexPresentation?.toggleStartMenuFromTouchpad()
    },
    onShowDexDesktopClean: () -> Unit = {
        CoverWorkspaceService.activeDexPresentation?.showDesktopFromTouchpad()
    },
    onAppLaunched: () -> Unit = {},
    onCloseCoverMode: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // Đồng bộ cài đặt thời gian thực xuyên suốt Màn trong ↔ Màn ngoài (nạp trong LaunchedEffect tránh mutate StateFlow giữa lúc vẽ UI gây crash!)
    LaunchedEffect(appRepository) {
        withContext(Dispatchers.IO) { runCatching { appRepository.loadPixdeskSettings() } }
    }
    val settings by AppRepository.settingsFlow.collectAsState()
    val toggleState by QuickActionsController.stateFlow.collectAsState()
    val isFloatingKbOn by FlipControlAccessibilityService.floatingKeyboardActiveFlow.collectAsState()
    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var isCoverDexTouchpadOpen by remember { mutableStateOf(false) }
    var isCoverMusicPlayerOpen by remember { mutableStateOf(false) }
    var isCoverDrivingModeOpen by remember { mutableStateOf(false) }
    var isCoverLilyAiOpen by remember { mutableStateOf(false) }
    var launchAlilyInLiveVoice by remember { mutableStateOf(false) }
    var showCoverTvCastDialog by remember { mutableStateOf(false) }
    var showCoverWirelessAdbDialog by remember { mutableStateOf(false) }
    var showCoverPermissionWizard by remember { mutableStateOf(false) }
    var editingCoverTools by remember { mutableStateOf(false) }

    val sharedState by CoverSessionStore.state.collectAsState()
    val mediaSnapshot by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()
    val isNotifListenerConnected by PixdeskNotificationListenerService.isConnected.collectAsState()
    val updateState by PixdeskAutoUpdater.state.collectAsState()
    val innerMirrorSnap by FlipControlAccessibilityService.innerScreenMirrorFlow.collectAsState()
    val rollbackState by SafeRollbackWatchdog.state.collectAsState()
    val rescueState by InnerScreenRescueBridge.state.collectAsState()
    val thermalSnap by SnapdragonThermalRamGovernor.state.collectAsState()

    // Phím cứng Vol+ giữ lâu -> bật thẳng Alily AI Live Voice rảnh tay trên Màn hình ngoài!
    LaunchedEffect(sharedState.emergencyAlilyVoiceNonce) {
        if (sharedState.emergencyAlilyVoiceNonce > 0L) {
            isCoverDrivingModeOpen = false
            isCoverMusicPlayerOpen = false
            launchAlilyInLiveVoice = true
            isCoverLilyAiOpen = true
        }
    }

    // Nếu ứng dụng vừa mở qua chế độ phản chiếu Smart View -> đóng ngay màn đen Touchpad để TV hiện ứng dụng tức thì!
    LaunchedEffect(sharedState.mirrorLaunchNonce) {
        if (sharedState.mirrorLaunchNonce > 0L && isCoverDexTouchpadOpen) {
            isCoverDexTouchpadOpen = false
        }
    }

    // Tự động biến màn ngoài điện thoại thành Remote & Bàn di chuột ngay khi xuất Samsung DeX lên TV/Màn rời!
    LaunchedEffect(displayProfile.hasExternalDexDisplay, settings.turnOffPhoneScreenOnDex, settings.coverAsTouchpadOnDex) {
        if (displayProfile.hasExternalDexDisplay && (settings.coverAsTouchpadOnDex || settings.turnOffPhoneScreenOnDex)) {
            if (!isCoverDexTouchpadOpen) {
                delay(900L)
                isCoverDexTouchpadOpen = true
            }
        } else if (!displayProfile.hasExternalDexDisplay && isCoverDexTouchpadOpen) {
            isCoverDexTouchpadOpen = false
        }
    }

    val coverTabs = CoverTab.entries
    val pagerState = rememberPagerState(
        initialPage = coverTabs.indexOf(sharedState.activeCoverTab).coerceAtLeast(0),
        pageCount = { coverTabs.size }
    )

    fun smoothGoToCoverPage(idx: Int) {
        if (pagerState.targetPage != idx) {
            scope.launch {
                pagerState.animateScrollToPage(
                    page = idx,
                    animationSpec = tween(durationMillis = 210, easing = FastOutSlowInEasing)
                )
            }
        }
    }

    // Chỉ đồng bộ khi trang đã dừng hẳn (settledPage) -> chặn 100% tình trạng giật/huỷ giữa chừng khi chuyển tab!
    LaunchedEffect(pagerState.settledPage) {
        val tab = coverTabs[pagerState.settledPage]
        if (sharedState.activeCoverTab != tab) {
            CoverSessionStore.selectTab(tab)
        }
    }
    LaunchedEffect(sharedState.activeCoverTab) {
        val targetIdx = coverTabs.indexOf(sharedState.activeCoverTab).coerceAtLeast(0)
        if (pagerState.settledPage != targetIdx && !pagerState.isScrollInProgress) {
            pagerState.animateScrollToPage(
                page = targetIdx,
                animationSpec = tween(durationMillis = 210, easing = FastOutSlowInEasing)
            )
        }
    }

    val isAppllama = settings.uiStyle.isAppllama
    val alPalette = AppllamaTheme.paletteFor(settings)
    val highContrastSun = settings.coverSunlightHighContrast
    val isDark = if (highContrastSun) true else if (isAppllama) alPalette.isDark else settings.wallpaperPreset.isDark
    val cardBg = if (highContrastSun) Color(0xF5070B14) else if (isAppllama) alPalette.lensCard.copy(alpha = 0.92f) else PixdeskColors.cardSurface(isDark)
    val btnBg = if (highContrastSun) Color(0xFF1E293B) else if (isAppllama) alPalette.surfaceRaised else PixdeskColors.softButtonSurface(isDark)
    val textMain = if (highContrastSun) Color.White else if (isAppllama) alPalette.labelPrimary else PixdeskColors.primaryText(isDark)
    val textSub = if (highContrastSun) Color(0xFFE2E8F0) else if (isAppllama) alPalette.labelSecondary else PixdeskColors.secondaryText(isDark)

    fun refreshTogglesAsync() {
        quickActions.refreshNowAsync()
    }

    fun updateSettings(next: PixdeskSettings) {
        val rotChanged = next.coverAutoRotateEnabled != settings.coverAutoRotateEnabled ||
            next.coverRotationDegrees != settings.coverRotationDegrees
        appRepository.savePixdeskSettings(next)
        FlipControlAccessibilityService.syncCoverConfig()
        if (rotChanged) {
            onCoverRotationChanged(next.coverAutoRotateEnabled, next.coverRotationDegrees)
        }
    }

    fun triggerDoubleTapSleep() {
        if (!settings.doubleTapToSleepEnabled) return
        val locked = FlipControlAccessibilityService.performLockScreen()
        if (!locked) {
            Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để nhấp 2 lần tắt màn hình", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(lifecycleOwner) {
        onCoverRotationChanged(settings.coverAutoRotateEnabled, settings.coverRotationDegrees)
        allApps = appRepository.loadInstalledApps()
        launch { PixdeskAutoUpdater.checkForUpdates(force = false) }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                quickActions.readStateAsync()
                nowMillis = System.currentTimeMillis()
                delay(30_000L)
            }
        }
    }

    val appsByPkg = remember(allApps) { allApps.associateBy { it.packageName } }
    val allowedCoverApps = remember(allApps, settings.hiddenPackages, settings.coverAllowedPackages) {
        allApps.filter { app ->
            app.packageName !in settings.hiddenPackages &&
                (settings.coverAllowedPackages.isEmpty() || app.packageName in settings.coverAllowedPackages)
        }
    }

    val targetCoverDisplayId = when {
        displayProfile.isCompactCover -> displayProfile.displayId
        displayProfile.isCoverDisplayActive && displayProfile.coverDisplayId != null -> displayProfile.coverDisplayId
        else -> displayProfile.displayId
    }

    fun launchOnFlex(app: AppItem) {
        val res = CoverAppLauncher.launchAppDetailed(
            context = context,
            packageName = app.packageName,
            targetDisplayId = targetCoverDisplayId,
            placement = DexWindowPlacement.FULLSCREEN,
            activityName = app.activityName
        )
        if (res.launched) {
            if (!res.landedOnTargetDisplay && !res.message.isNullOrBlank()) {
                CoverSessionStore.setSystemBlockMessage(res.message)
            } else {
                CoverSessionStore.setSystemBlockMessage(null)
            }
            CoverSessionStore.recordSession(
                WindowSessionCard(
                    packageName = app.packageName,
                    label = app.label,
                    locationLabel = if (res.effectiveDisplayId == displayProfile.coverDisplayId || displayProfile.isCompactCover) "Màn ngoài Flex" else "Màn trong"
                )
            )
            onAppLaunched()
        } else {
            val err = res.message ?: "Không thể mở '${app.label}' lúc này."
            CoverSessionStore.setSystemBlockMessage(err)
            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
        }
    }

    fun startCoverService(action: String) {
        val intent = Intent(context, CoverWorkspaceService::class.java).setAction(action)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && action != CoverWorkspaceService.ACTION_STOP) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }
    }

    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, settings.coverUiScalePercent) {
        val factor = (settings.coverUiScalePercent / 100f).coerceIn(0.65f, 1.25f)
        Density(density = baseDensity.density * factor, fontScale = baseDensity.fontScale)
    }
    val coverExtraHorizPad = when (settings.coverLayoutMode) {
        "safe_4_3" -> 4.dp
        else -> 2.dp
    }

    val timeStr = remember(nowMillis) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis)) }
    val dateStr = remember(nowMillis) { formatCoverViDate(nowMillis) }

    // Bộ xoay GPU đường ngắn nhất an toàn 100% trên Galaxy Z Flip 5 Flex Window (0°↔270° xoay 90° không xoay ngược 270°!)
    val normalizedRot = ((fallbackRotationDegrees % 360) + 360) % 360
    var continuousRot by remember { mutableFloatStateOf(normalizedRot.toFloat()) }
    LaunchedEffect(normalizedRot) {
        val curMod = (((continuousRot % 360f) + 360f) % 360f)
        var delta = normalizedRot - curMod
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        continuousRot += delta
    }
    val animatedRot by animateFloatAsState(
        targetValue = continuousRot,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "cover_gpu_rot"
    )
    val isQuarterTurn = normalizedRot == 90 || normalizedRot == 270

    CompositionLocalProvider(LocalDensity provides scaledDensity) {
        val navBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val cutoutBottomInset = WindowInsets.displayCutout.asPaddingValues().calculateBottomPadding()
        val systemBottomInset = maxOf(navBottomInset, cutoutBottomInset)

        // Khung nền AMOLED gọn đẹp: chỉ chừa đúng thanh điều hướng / cụm camera thật của hệ thống (KHÔNG cắt mất hàng app cuối!)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.TopCenter
        ) {
            val safeBottomPad = if (settings.coverCutoutMode == CoverCutoutRatioMode.FULL_FLEX.id) 0.dp else systemBottomInset

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = 2.dp,
                        end = 2.dp,
                        top = 2.dp,
                        bottom = safeBottomPad + 2.dp
                    )
                    .clip(RoundedCornerShape(18.dp))
                    .border(
                        width = if (highContrastSun) 1.5.dp else 0.75.dp,
                        color = if (highContrastSun) Color.White else if (isDark) Color(0x30FFFFFF) else Color(0x28000000),
                        shape = RoundedCornerShape(18.dp)
                    )
                    .background(if (highContrastSun) Color.Black else if (isDark) Color(0xFF141414) else Color(0xFFF5F5F5)),
                contentAlignment = Alignment.Center
            ) {
            val containerW = maxWidth
            val containerH = maxHeight
            val rotContentModifier = if (isQuarterTurn) {
                Modifier
                    .requiredSize(width = containerH, height = containerW)
                    .graphicsLayer { rotationZ = animatedRot }
            } else {
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { rotationZ = animatedRot }
            }
            Box(modifier = rotContentModifier) {
            if (isCoverDexTouchpadOpen && displayProfile.hasExternalDexDisplay) {
                TouchpadModeOverlay(
                    connectedTargetName = displayProfile.externalDisplayName ?: "Màn hình rời DeX",
                    targetMouseDisplayId = displayProfile.externalDisplayId ?: android.view.Display.DEFAULT_DISPLAY,
                    pinnedApps = (allowedCoverApps.filter { it.isPinned } + allowedCoverApps).distinctBy { it.packageName }.take(16),
                    pointerScale = settings.pointerSize.scale,
                    initialSensitivity = settings.touchSensitivity,
                    onSensitivityChanged = { updateSettings(settings.copy(touchSensitivity = it)) },
                    isWirelessAdbConnected = toggleState.wirelessAdbConnected,
                    onOpenWirelessAdb = { showCoverWirelessAdbDialog = true },
                    onOpenPermissionWizard = { showCoverPermissionWizard = true },
                    onCursorMove = onExternalCursorMove,
                    onCursorClick = onExternalCursorClick,
                    onCursorDoubleClick = onExternalCursorDoubleClick,
                    onCursorRightClick = onExternalCursorRightClick,
                    onCursorScroll = onExternalCursorScroll,
                    onCursorDragHold = onExternalCursorDragHold,
                    onShowDesktopDex = {
                        onShowDexDesktopClean()
                        onLaunchExternalDex()
                    },
                    onToggleDexStartMenu = onToggleDexStartMenu,
                    onToggleDexSearch = { CoverWorkspaceService.activeDexPresentation?.toggleSearchFromTouchpad() },
                    onToggleDexQuickPanel = { CoverWorkspaceService.activeDexPresentation?.toggleQuickPanelFromTouchpad() },
                    onToggleDexNotifications = { CoverWorkspaceService.activeDexPresentation?.toggleNotificationsFromTouchpad() },
                    onSendBackDex = {
                        val handled = CoverWorkspaceService.activeDexPresentation?.handleBackFromRemote() == true
                        if (!handled) {
                            val extId = displayProfile.externalDisplayId
                            if (extId != null) FlipControlAccessibilityService.performBack(extId)
                        }
                    },
                    onSendRecentsDex = {
                        val extId = displayProfile.externalDisplayId
                        if (extId != null) FlipControlAccessibilityService.performRecents(extId)
                    },
                    onLaunchAppExternal = { app ->
                        val extId = displayProfile.externalDisplayId
                        if (extId == null) {
                            Toast.makeText(context, "Chưa phát hiện TV / Màn hình rời DeX.", Toast.LENGTH_SHORT).show()
                        } else {
                            val activeHost = CoverWorkspaceService.activeDexPresentation
                            if (activeHost != null && activeHost.isHostShowing) {
                                activeHost.launchAppFromRemote(app)
                            } else {
                                val placement = if (settings.floatingWindowsEnabled) DexWindowPlacement.FLOATING else DexWindowPlacement.FULLSCREEN
                                CoverAppLauncher.launchAppIndependentOnDex(
                                    context = context,
                                    packageName = app.packageName,
                                    externalDisplayId = extId,
                                    placement = placement,
                                    activityName = app.activityName
                                ) { res ->
                                    if (res.launched && res.landedOnTargetDisplay) {
                                        CoverWorkspaceService.notifyDexAppLaunchedById(extId, false)
                                        CoverSessionStore.recordSession(WindowSessionCard(app.packageName, app.label, "Độc lập trên DeX"))
                                    } else {
                                        onLaunchExternalDex()
                                        scope.launch {
                                            delay(350L)
                                            CoverWorkspaceService.activeDexPresentation?.launchAppFromRemote(app)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    onOpenDexSettings = { showCoverTvCastDialog = true },
                    onOpenBluetoothSettings = { quickActions.openBluetoothDetail() },
                    onExitMouseMode = { isCoverDexTouchpadOpen = false }
                )
            } else {
            PixdeskBackdrop(
                preset = settings.wallpaperPreset,
                customWallpaperUri = settings.customWallpaperUri,
                appRepository = appRepository,
                uiStyle = settings.uiStyle
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = coverExtraHorizPad,
                            end = coverExtraHorizPad,
                            top = if (normalizedRot == 0) 2.dp else 4.dp,
                            bottom = 2.dp
                        )
                ) {
                    // 0. SAFE ROLLBACK WATCHDOG 15 GIÂY (BẢO VỆ CHỐNG KẸT DPI MÀN NGOÀI)
                    if (rollbackState.isAwaitingConfirm) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 3.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF7C2D12))
                                .border(1.dp, Color(0xFFF97316), RoundedCornerShape(14.dp))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "⏳ Hoàn tác ${rollbackState.secondsRemaining}s · ${rollbackState.description}",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFFFEDD5),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0x33FFFFFF))
                                    .clickable {
                                        SafeRollbackWatchdog.rollbackNow()
                                        updateSettings(settings.copy(coverCutoutMode = CoverCutoutRatioMode.SAFE_AREA.id))
                                    }
                                    .padding(horizontal = 7.dp, vertical = 4.dp)
                            ) {
                                Text("Hoàn tác", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF22C55E))
                                    .clickable { SafeRollbackWatchdog.confirmKeepChanges() }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text("Giữ ✓", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF052E16))
                            }
                        }
                    }

                    // 1. THANH TRẠNG THÁI GỌN ĐẸP + NÚT GIẢ LẬP MÀN TRONG + 4 TAB ĐIỀU HƯỚNG (NHẤP 2 LẦN VÀO GIỜ ĐỂ TẮT MÀN!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Góc trên bên trái: Đồng hồ + Chế độ mạng (5G/4G/3G/Wi-Fi/Máy bay) + Pin + Biểu tượng nhỏ các chế độ đang bật!
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(cardBg)
                                .border(
                                    width = 0.7.dp,
                                    color = if (isDark) Color(0x2AFFFFFF) else Color(0x1E000000),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .pointerInput(settings.doubleTapToSleepEnabled) {
                                    detectTapGestures(onDoubleTap = { triggerDoubleTapSleep() })
                                }
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalArrangement = Arrangement.spacedBy(1.5.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(timeStr, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = textMain)
                                when {
                                    toggleState.airplaneModeOn -> {
                                        Icon(Icons.Outlined.AirplanemodeActive, null, Modifier.size(11.dp), tint = Color(0xFFFF9F0A))
                                    }
                                    toggleState.wifiConnected -> {
                                        Icon(Icons.Outlined.Wifi, null, Modifier.size(11.dp), tint = Color(0xFF0A84FF))
                                    }
                                    toggleState.mobileDataConnected -> {
                                        Text(
                                            text = toggleState.mobileNetworkType.ifBlank { "4G" },
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color(0xFF30D158),
                                            maxLines = 1
                                        )
                                    }
                                }
                                Text(
                                    text = "${if (toggleState.isCharging) "⚡" else ""}${toggleState.batteryPercent}%",
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        toggleState.batteryPercent <= 15 -> Color(0xFFFF453A)
                                        toggleState.isCharging -> Color(0xFF30D158)
                                        else -> textMain
                                    }
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(dateStr, fontSize = 8.sp, color = textSub, maxLines = 1)
                                if (!toggleState.airplaneModeOn && toggleState.wifiConnected && toggleState.mobileDataConnected) {
                                    Text(
                                        text = toggleState.mobileNetworkType.ifBlank { "4G" },
                                        fontSize = 7.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF30D158),
                                        maxLines = 1
                                    )
                                }
                                if (toggleState.bluetoothEnabled) {
                                    Icon(Icons.Outlined.Bluetooth, null, Modifier.size(9.5.dp), tint = Color(0xFF0A84FF))
                                }
                                if (toggleState.locationEnabled) {
                                    Icon(Icons.Outlined.LocationOn, null, Modifier.size(9.5.dp), tint = Color(0xFF30D158))
                                }
                                if (toggleState.hotspotEnabled) {
                                    Icon(Icons.Outlined.WifiTethering, null, Modifier.size(9.5.dp), tint = Color(0xFFFF9F0A))
                                }
                                if (toggleState.flashlightOn) {
                                    Icon(Icons.Outlined.FlashlightOn, null, Modifier.size(9.5.dp), tint = Color(0xFFFFD60A))
                                }
                                if (toggleState.dndEnabled) {
                                    Icon(Icons.Outlined.DoNotDisturbOn, null, Modifier.size(9.5.dp), tint = Color(0xFFBF5AF2))
                                }
                                if (toggleState.powerSaveEnabled) {
                                    Icon(Icons.Outlined.BatterySaver, null, Modifier.size(9.5.dp), tint = Color(0xFF30D158))
                                }
                                if (toggleState.ringerMode == android.media.AudioManager.RINGER_MODE_VIBRATE) {
                                    Icon(Icons.Outlined.Vibration, null, Modifier.size(9.5.dp), tint = Color(0xFFFF9F0A))
                                } else if (toggleState.ringerMode == android.media.AudioManager.RINGER_MODE_SILENT) {
                                    Icon(Icons.Outlined.VolumeOff, null, Modifier.size(9.5.dp), tint = Color(0xFFFF453A))
                                }
                                if (settings.coverAutoRotateEnabled) {
                                    Icon(Icons.Outlined.ScreenRotation, null, Modifier.size(9.5.dp), tint = Color(0xFF64D2FF))
                                }
                            }
                        }

                        // Nút Giả lập / Chuyển thẳng sang Màn trong siêu gọn rõ ràng!
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(28.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(PixdeskColors.ActiveGlowBrush)
                                .clickable { onExpandToInnerScreen() }
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Outlined.OpenInFull, null, Modifier.size(11.dp), tint = Color(0xFF111827))
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "Màn trong",
                                fontSize = 9.2.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF111827),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // 4 nút tab siêu gọn khớp 100% với HorizontalPager vuốt ngang
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardBg)
                                .padding(horizontal = 3.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            CoverNavBtn(Icons.Outlined.GridView, pagerState.targetPage == 0, isDark) { smoothGoToCoverPage(0) }
                            CoverNavBtn(Icons.Outlined.Tune, pagerState.targetPage == 1, isDark) { smoothGoToCoverPage(1) }
                            CoverNavBtn(Icons.Outlined.ViewCarousel, pagerState.targetPage == 2, isDark) { smoothGoToCoverPage(2) }
                            CoverNavBtn(Icons.Outlined.Home, pagerState.targetPage == 3, isDark) { smoothGoToCoverPage(3) }
                        }
                    }

                    // 2. NỘI DUNG 4 TRANG VUỐT LƯỚT NGANG TRÀN VIỀN SÁT MÉP DƯỚI MÀN HÌNH NGOÀI (120HZ)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize()
                    ) { page ->
                        when (coverTabs[page]) {
                            // TRANG 0 (MẶC ĐỊNH KHI BẬT MÀN NGOÀI): KHÔNG HIỆN THANH TÌM KIẾM — HIỂN THỊ CHI TIẾT TOÀN BỘ ỨNG DỤNG GỌN ĐẸP!
                            CoverTab.APPS -> {
                                val iconSize = (42f * (settings.iconScalePercent / 100f)).coerceIn(28f, 64f).dp
                                val labelSp = (9.5f + (settings.iconScalePercent - 50) * 0.022f).coerceIn(9.2f, 11.8f).sp
                                val coverCols = settings.coverGridColumns.coerceIn(3, 5)

                                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 5.dp)) {
                                    // Thanh thông báo cập nhật 1 chạm ngay trên Màn ngoài (chỉ hiện khi có bản mới!)
                                    val topUpd = updateState.availableUpdate
                                    if (topUpd != null || updateState.downloading) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 5.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(PixdeskColors.ActiveGlowBrush)
                                                .clickable(enabled = !updateState.downloading && topUpd != null) {
                                                    if (topUpd != null) {
                                                        PixdeskAutoUpdater.startDownloadAndInstall(
                                                            context = context,
                                                            info = topUpd,
                                                            targetDisplayId = targetCoverDisplayId
                                                        )
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = when {
                                                    updateState.downloading ->
                                                        "Đang tải cập nhật ${(updateState.downloadProgress * 100).toInt()}%..."
                                                    updateState.downloadedReadyToInstall ->
                                                        "Đã tải xong ${topUpd?.tagName} — Bấm cài đặt ngay!"
                                                    else ->
                                                        "Có bản mới ${topUpd?.tagName} — Bấm cài ngay"
                                                },
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF111827),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(Icons.Outlined.SystemUpdate, null, Modifier.size(14.dp), tint = Color(0xFF111827))
                                        }
                                    }

                                    // Thanh Samsung DeX TV 1 chạm ngay trên trang Ứng dụng khi đang kết nối TV / HDMI lúc gập máy!
                                    if (displayProfile.hasExternalDexDisplay) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 4.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0xE60B2B22))
                                                .border(0.8.dp, Color(0xFF10B981), RoundedCornerShape(12.dp))
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(Icons.Outlined.DesktopWindows, null, Modifier.size(13.dp), tint = Color(0xFF34D399))
                                            Text(
                                                text = displayProfile.externalDisplayName ?: "TV DeX",
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFD1FAE5),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(Color(0xFF10B981))
                                                    .clickable {
                                                        onLaunchExternalDex()
                                                        isCoverDexTouchpadOpen = true
                                                    }
                                                    .padding(horizontal = 7.dp, vertical = 2.5.dp)
                                            ) {
                                                Text("Mở DeX", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFF052E16))
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(Color(0xFF2563EB))
                                                    .clickable { isCoverDexTouchpadOpen = true }
                                                    .padding(horizontal = 7.dp, vertical = 2.5.dp)
                                            ) {
                                                Text("Remote", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                            }
                                        }
                                    }

                                    // Cầu nối Màn trong ảo gọn đẹp (hiện khi có app/hộp thoại đang chờ ở màn trong -> kéo ra đây hoặc bấm thẳng không cần mở máy!)
                                    innerMirrorSnap?.let { snap ->
                                        if (snap.packageName.isNotBlank()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(bottom = 4.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(if (isDark) Color(0xCC1E293B) else Color(0xE6EFF6FF))
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "Màn trong: ${snap.appLabel}",
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(9.dp))
                                                        .background(Color(0xFF059669))
                                                        .clickable {
                                                            CoverAppLauncher.launchAppDetailed(
                                                                context = context,
                                                                packageName = snap.packageName,
                                                                targetDisplayId = targetCoverDisplayId,
                                                                placement = DexWindowPlacement.FULLSCREEN
                                                            )
                                                        }
                                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                                ) {
                                                    Text("Mở ở đây", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                }
                                            }
                                        }
                                    }

                                    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        val maxColsByWidth = ((maxWidth.value - 2f) / (iconSize.value + 10f)).toInt().coerceIn(3, 5)
                                        val effectiveCols = minOf(coverCols, maxColsByWidth)
                                        val rows = remember(allowedCoverApps, effectiveCols) { allowedCoverApps.chunked(effectiveCols) }
                                        LazyColumn(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp)
                                        ) {
                                            items(rows.size, key = { "covrow_${effectiveCols}_$it" }) { idx ->
                                                val rowApps = rows[idx]
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    rowApps.forEach { app ->
                                                        val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                                        Column(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .clip(RoundedCornerShape(14.dp))
                                                                .background(Color.Transparent)
                                                                .clickable { launchOnFlex(app) }
                                                                .padding(vertical = 3.dp, horizontal = 2.dp),
                                                            horizontalAlignment = Alignment.CenterHorizontally
                                                        ) {
                                                            cachedImg?.let {
                                                                Image(
                                                                    bitmap = it,
                                                                    contentDescription = app.label,
                                                                    contentScale = ContentScale.Fit,
                                                                    modifier = Modifier.size(iconSize)
                                                                )
                                                            }
                                                            Spacer(Modifier.height(3.dp))
                                                            Text(
                                                                text = app.label,
                                                                fontSize = labelSp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = Color.White,
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis,
                                                                textAlign = TextAlign.Center,
                                                                lineHeight = (labelSp.value + 2f).sp,
                                                                style = TextStyle(
                                                                    shadow = Shadow(
                                                                        color = Color(0xE6000000),
                                                                        offset = Offset(0f, 1.2f),
                                                                        blurRadius = 4f
                                                                    )
                                                                )
                                                            )
                                                        }
                                                    }
                                                    repeat(effectiveCols - rowApps.size) { Spacer(Modifier.weight(1f)) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // TRANG 1: BẢNG ĐIỀU KHIỂN NHANH (THÊM/BỚT CÔNG CỤ NGẦM KHÔNG CHUYỂN CÀI ĐẶT + THẺ PHÁT NHẠC CAO CẤP!)
                            CoverTab.CONTROLS -> {
                                val activeCoverDispId = displayProfile.coverDisplayId ?: if (displayProfile.isCompactCover) displayProfile.displayId else null
                                val allCoverTilesById: Map<String, CoverQuickTile> = mapOf(
                                    QuickToolId.WIFI.id to CoverQuickTile(
                                        Icons.Outlined.Wifi, "Wi-Fi", toggleState.wifiConnected,
                                        { quickActions.toggleWifiDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openWifiDetail() }
                                    ),
                                    QuickToolId.BLUETOOTH.id to CoverQuickTile(
                                        Icons.Outlined.Bluetooth, "Bluetooth", toggleState.bluetoothEnabled,
                                        { quickActions.toggleBluetoothDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openBluetoothDetail() }
                                    ),
                                    QuickToolId.MOBILE_DATA.id to CoverQuickTile(
                                        Icons.Outlined.SwapVert, "Dữ liệu", toggleState.mobileDataConnected,
                                        { quickActions.toggleMobileDataDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openMobileDataDetail() }
                                    ),
                                    QuickToolId.HOTSPOT.id to CoverQuickTile(
                                        Icons.Outlined.WifiTethering, "Điểm phát", toggleState.hotspotEnabled,
                                        { quickActions.toggleHotspotDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openHotspotDetail() }
                                    ),
                                    QuickToolId.FLASHLIGHT.id to CoverQuickTile(
                                        if (toggleState.flashlightOn) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
                                        "Đèn pin", toggleState.flashlightOn, { quickActions.toggleFlashlight(); refreshTogglesAsync() }
                                    ),
                                    QuickToolId.AUTO_ROTATE.id to CoverQuickTile(
                                        if (settings.coverAutoRotateEnabled) Icons.Outlined.ScreenRotation else Icons.Outlined.ScreenLockRotation,
                                        if (settings.coverAutoRotateEnabled) "Tự xoay" else "Khoá xoay",
                                        settings.coverAutoRotateEnabled,
                                        {
                                            val nextAuto = !settings.coverAutoRotateEnabled
                                            updateSettings(settings.copy(coverAutoRotateEnabled = nextAuto, coverRotationDegrees = 0))
                                            quickActions.setAutoRotateDirect(nextAuto)
                                            refreshTogglesAsync()
                                            Toast.makeText(
                                                context,
                                                if (nextAuto) "Đã BẬT tự xoay màn ngoài" else "Đã TẮT tự xoay màn ngoài",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    ),
                                    QuickToolId.SOUND.id to CoverQuickTile(
                                        when (toggleState.ringerMode) {
                                            android.media.AudioManager.RINGER_MODE_SILENT -> Icons.Outlined.VolumeOff
                                            android.media.AudioManager.RINGER_MODE_VIBRATE -> Icons.Outlined.Vibration
                                            else -> Icons.Outlined.VolumeUp
                                        },
                                        when (toggleState.ringerMode) {
                                            android.media.AudioManager.RINGER_MODE_SILENT -> "Im lặng"
                                            android.media.AudioManager.RINGER_MODE_VIBRATE -> "Rung"
                                            else -> "Âm thanh"
                                        },
                                        toggleState.ringerMode != android.media.AudioManager.RINGER_MODE_SILENT,
                                        { quickActions.cycleSoundMode(); refreshTogglesAsync() },
                                        { quickActions.openSoundOutputSettings() }
                                    ),
                                    QuickToolId.DND.id to CoverQuickTile(
                                        Icons.Outlined.DoNotDisturbOn, "K.làm phiền", toggleState.dndEnabled,
                                        { quickActions.toggleDnd(); refreshTogglesAsync() },
                                        { quickActions.openDndPolicySettings() }
                                    ),
                                    QuickToolId.DRIVING_MODE.id to CoverQuickTile(
                                        Icons.Outlined.DirectionsCar, "Lái xe", isCoverDrivingModeOpen,
                                        { isCoverDrivingModeOpen = true }
                                    ),
                                    QuickToolId.LILY_AI.id to CoverQuickTile(
                                        Icons.Outlined.AutoAwesome, "Lily AI", isCoverLilyAiOpen,
                                        { isCoverLilyAiOpen = true }
                                    ),
                                    QuickToolId.DEX_TV_CAST.id to CoverQuickTile(
                                        Icons.Outlined.CastConnected,
                                        if (displayProfile.hasExternalDexDisplay) "DeX TV ✓" else "DeX TV",
                                        displayProfile.hasExternalDexDisplay,
                                        onClick = {
                                            if (displayProfile.hasExternalDexDisplay) {
                                                onLaunchExternalDex()
                                                isCoverDexTouchpadOpen = true
                                            } else {
                                                showCoverTvCastDialog = true
                                            }
                                        },
                                        onLongClick = { showCoverTvCastDialog = true }
                                    ),
                                    QuickToolId.COVER_ASPECT.id to CoverQuickTile(
                                        Icons.Outlined.AspectRatio, "Khung Auto",
                                        true,
                                        {
                                            updateSettings(settings.copy(coverAspectPreset = CoverAspectPreset.NATIVE))
                                            WirelessAdbEngine.forceResetCoverDisplayToFactoryAsync(activeCoverDispId) { _, msg ->
                                                Toast.makeText(context, "Khung hình tự động Auto: $msg", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    ),
                                    QuickToolId.LOCATION.id to CoverQuickTile(
                                        Icons.Outlined.LocationOn, "Vị trí", toggleState.locationEnabled,
                                        { quickActions.toggleLocationDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openLocationDetail() }
                                    ),
                                    QuickToolId.AIRPLANE.id to CoverQuickTile(
                                        Icons.Outlined.AirplanemodeActive, "Máy bay", toggleState.airplaneModeOn,
                                        { quickActions.toggleAirplaneDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openAirplaneDetail() }
                                    ),
                                    QuickToolId.POWER_SAVE.id to CoverQuickTile(
                                        Icons.Outlined.BatterySaver, "T.kiệm pin", toggleState.powerSaveEnabled,
                                        { quickActions.togglePowerSavingDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openBatterySaverDetail() }
                                    ),
                                    QuickToolId.NFC.id to CoverQuickTile(
                                        Icons.Outlined.Nfc, "NFC", toggleState.nfcEnabled,
                                        { quickActions.toggleNfcDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openNfcDetail() }
                                    ),
                                    QuickToolId.DARK_MODE.id to CoverQuickTile(
                                        Icons.Outlined.DarkMode, "Chế độ tối", toggleState.darkModeEnabled,
                                        { quickActions.toggleDarkModeDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openDisplaySettings() }
                                    ),
                                    QuickToolId.SCREENSHOT.id to CoverQuickTile(
                                        Icons.Outlined.Screenshot, "Chụp màn", false,
                                        {
                                            if (!FlipControlAccessibilityService.performTakeScreenshot()) {
                                                Toast.makeText(context, "Bật Trợ năng 'Pixdesk Quick Control' để chụp màn hình 1 chạm", Toast.LENGTH_SHORT).show()
                                                quickActions.openAccessibilitySettings()
                                            }
                                        }
                                    ),
                                    QuickToolId.LOCK_SCREEN.id to CoverQuickTile(
                                        Icons.Outlined.PowerSettingsNew, "Tắt màn", false,
                                        {
                                            if (!FlipControlAccessibilityService.performLockScreen()) {
                                                Toast.makeText(context, "Bật Trợ năng 'Pixdesk Quick Control' để tắt/khoá màn hình", Toast.LENGTH_SHORT).show()
                                                quickActions.openAccessibilitySettings()
                                            }
                                        }
                                    ),
                                    QuickToolId.INNER_LOCK.id to CoverQuickTile(
                                        Icons.Outlined.DoNotTouch, "Khoá trong", settings.innerTouchLocked,
                                        {
                                            val next = !settings.innerTouchLocked
                                            updateSettings(settings.copy(innerTouchLocked = next))
                                            if (FlipControlAccessibilityService.isEnabled) {
                                                FlipControlAccessibilityService.setInnerTouchLockOverlay(next) {
                                                    updateSettings(settings.copy(innerTouchLocked = false))
                                                }
                                            } else if (next) {
                                                Toast.makeText(context, "Bật Trợ năng để khoá cảm ứng màn trong", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    ),
                                    QuickToolId.VIRTUAL_NAV.id to CoverQuickTile(
                                        Icons.Outlined.Home, "Đ.hướng", settings.virtualNavBarEnabled,
                                        {
                                            val next = !settings.virtualNavBarEnabled
                                            updateSettings(settings.copy(virtualNavBarEnabled = next))
                                            if (next && !FlipControlAccessibilityService.isEnabled) {
                                                Toast.makeText(context, "Bật Trợ năng để hiện Thanh điều hướng ảo", Toast.LENGTH_SHORT).show()
                                                quickActions.openAccessibilitySettings()
                                            }
                                        }
                                    ),
                                    QuickToolId.FLOATING_KB.id to CoverQuickTile(
                                        Icons.Outlined.Keyboard, "Phím ảo", isFloatingKbOn,
                                        {
                                            if (!FlipControlAccessibilityService.toggleFloatingKeyboard(targetCoverDisplayId)) {
                                                Toast.makeText(context, "Bật Trợ năng để hiện Bàn phím ảo nổi", Toast.LENGTH_SHORT).show()
                                                quickActions.openAccessibilitySettings()
                                            }
                                        }
                                    ),
                                    QuickToolId.KB_LANG.id to CoverQuickTile(
                                        Icons.Outlined.Translate, if (settings.keyboardVietnameseTelex) "VI Telex" else "EN",
                                        settings.keyboardVietnameseTelex,
                                        { updateSettings(settings.copy(keyboardVietnameseTelex = !settings.keyboardVietnameseTelex)) }
                                    ),
                                    QuickToolId.WIRELESS_ADB.id to CoverQuickTile(
                                        Icons.Outlined.WifiLock, "ADB Wi-Fi", toggleState.wirelessAdbConnected,
                                        { showCoverWirelessAdbDialog = true },
                                        { quickActions.openWirelessDebuggingSettings() }
                                    )
                                )
                                val quickTiles = settings.coverPanelToolIds.mapNotNull { allCoverTilesById[it] }
                                    .ifEmpty { QuickToolId.defaultCoverIds.mapNotNull { allCoverTilesById[it] } }

                                LazyColumn(
                                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(bottom = 14.dp)
                                ) {
                                    // Thẻ Phát nhạc nền cao cấp (ảnh bìa + tiến trình live + chạm mở Trình phát toàn màn hình ngoài!)
                                    item(key = "cover_media") {
                                        CoverUpgradedMediaCard(
                                            media = mediaSnapshot,
                                            onExpand = {
                                                PixdeskNotificationListenerService.refreshNow()
                                                isCoverMusicPlayerOpen = true
                                            },
                                            onPrev = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                                            onPlayPause = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                                            onNext = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_NEXT) }
                                        )
                                    }

                                    // Thanh tuỳ chỉnh thêm / bớt công cụ ngay trên Màn ngoài
                                    item(key = "cover_tools_header") {
                                        Column(modifier = Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text("Công cụ nhanh (${quickTiles.size})", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = textSub)
                                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    if (editingCoverTools) {
                                                        CoverPillBtn("Mặc định", false, btnBg, textMain) {
                                                            updateSettings(settings.copy(coverPanelToolIds = QuickToolId.defaultCoverIds))
                                                        }
                                                    }
                                                    CoverPillBtn(if (editingCoverTools) "Xong ✓" else "+ / − Công cụ", editingCoverTools, btnBg, textMain) {
                                                        editingCoverTools = !editingCoverTools
                                                    }
                                                }
                                            }
                                            if (editingCoverTools) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(18.dp))
                                                        .background(cardBg)
                                                        .padding(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    QuickToolId.entries.filter { it != QuickToolId.COVER_ASPECT }.chunked(3).forEach { r ->
                                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                            r.forEach { t ->
                                                                val en = t.id in settings.coverPanelToolIds
                                                                CoverPillBtn(
                                                                    label = "${if (en) "✓ " else "+ "}${t.shortLabel}",
                                                                    highlight = en,
                                                                    btnBg = btnBg,
                                                                    textMain = textMain,
                                                                    modifier = Modifier.weight(1f)
                                                                ) {
                                                                    val cur = settings.coverPanelToolIds.toMutableList()
                                                                    if (en) {
                                                                        if (cur.size > 2) cur.remove(t.id)
                                                                    } else cur.add(t.id)
                                                                    updateSettings(settings.copy(coverPanelToolIds = cur))
                                                                }
                                                            }
                                                            repeat(3 - r.size) { Spacer(Modifier.weight(1f)) }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Lưới phím nhanh tuỳ chỉnh 4 cột
                                    item(key = "cover_tiles_grid") {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            quickTiles.chunked(4).forEach { rowTiles ->
                                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    rowTiles.forEach { t ->
                                                        Column(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .clip(RoundedCornerShape(20.dp))
                                                                .background(cardBg)
                                                                .combinedClickable(onClick = t.onClick, onLongClick = t.onLongClick)
                                                                .padding(vertical = 8.dp, horizontal = 2.dp),
                                                            horizontalAlignment = Alignment.CenterHorizontally
                                                        ) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(36.dp)
                                                                    .clip(CircleShape)
                                                                    .then(if (t.active) Modifier.background(PixdeskColors.ActiveGlowBrush) else Modifier.background(btnBg)),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                Icon(t.icon, null, Modifier.size(18.dp), tint = if (t.active) Color(0xFF111827) else textMain)
                                                            }
                                                            Spacer(Modifier.height(4.dp))
                                                            Text(t.label, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        }
                                                    }
                                                    repeat(4 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                                                }
                                            }
                                        }
                                    }

                                    // Bộ chỉnh Màn ngoài, Tỉ lệ App/Game, Bàn phím, Tác vụ, Chuột, Độ sáng & Âm lượng toàn bộ bằng nút (− / +) siêu gọn!
                                    item(key = "cover_quick_tune") {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(22.dp))
                                                .background(cardBg)
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            // 0. Khôi phục chuẩn mặc định gốc Good Lock & Màn ngoài + Đổi hình nền nhanh!
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text("Good Lock & Màn ngoài: Chuẩn gốc", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF30D158))
                                                CoverPillBtn("Khôi phục gốc", false, btnBg, textMain) {
                                                    updateSettings(settings.copy(coverUiScalePercent = 88, iconScalePercent = 100, coverGridColumns = 4, coverAspectPreset = CoverAspectPreset.NATIVE))
                                                    WirelessAdbEngine.forceResetCoverDisplayToFactoryAsync(activeCoverDispId) { _, msg ->
                                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            }

                                            // Gom gọn Đổi hình nền + Phong cách giao diện vào 1 hàng siêu gọn!
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text("Nền", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = textSub)
                                                LazyRow(
                                                    modifier = Modifier.weight(1f),
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    items(PixdeskWallpaperPreset.entries, key = { "cov_wp_${it.name}" }) { wp ->
                                                        val sel = settings.customWallpaperUri == null && settings.wallpaperPreset == wp
                                                        Box(
                                                            modifier = Modifier
                                                                .size(22.dp)
                                                                .clip(CircleShape)
                                                                .background(
                                                                    Brush.linearGradient(
                                                                        listOf(Color(wp.topLeftHex), Color(wp.bottomRightHex))
                                                                    )
                                                                )
                                                                .border(
                                                                    width = if (sel) 2.dp else 0.8.dp,
                                                                    color = if (sel) Color(0xFF0A84FF) else Color(0x55FFFFFF),
                                                                    shape = CircleShape
                                                                )
                                                                .clickable {
                                                                    val syncedStyle = when {
                                                                        settings.uiStyle == PixdeskUiStyle.PASTEL_CLASSIC -> PixdeskUiStyle.PASTEL_CLASSIC
                                                                        wp.isDark -> PixdeskUiStyle.APPLLAMA_DARK
                                                                        else -> PixdeskUiStyle.APPLLAMA_LIGHT
                                                                    }
                                                                    updateSettings(settings.copy(uiStyle = syncedStyle, wallpaperPreset = wp, customWallpaperUri = null))
                                                                }
                                                        )
                                                    }
                                                }
                                                CoverPillBtn("Style", false, btnBg, textMain) {
                                                    val nextStyle = settings.uiStyle.next()
                                                    val nextWp = when (nextStyle) {
                                                        PixdeskUiStyle.APPLLAMA_DARK -> PixdeskWallpaperPreset.S24_ULTRA_TITANIUM
                                                        PixdeskUiStyle.APPLLAMA_LIGHT -> PixdeskWallpaperPreset.APPLLAMA_LIGHT
                                                        PixdeskUiStyle.PASTEL_CLASSIC -> PixdeskWallpaperPreset.PASTEL_SKY_CREAM
                                                    }
                                                    updateSettings(settings.copy(uiStyle = nextStyle, wallpaperPreset = nextWp, customWallpaperUri = null))
                                                }
                                            }

                                            // 1. Cỡ giao diện nội bộ Pixdesk màn ngoài (KHÔNG ghi đè wm density làm lỗi Good Lock!)
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Cỡ giao diện", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    MiniStepCircle("−", btnBg, textMain) {
                                                        val v = (settings.coverUiScalePercent - 5).coerceIn(75, 125)
                                                        updateSettings(settings.copy(coverUiScalePercent = v))
                                                    }
                                                    Text("${settings.coverUiScalePercent}%", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = textMain, modifier = Modifier.widthIn(min = 34.dp), textAlign = TextAlign.Center)
                                                    MiniStepCircle("+", btnBg, textMain) {
                                                        val v = (settings.coverUiScalePercent + 5).coerceIn(75, 125)
                                                        updateSettings(settings.copy(coverUiScalePercent = v))
                                                    }
                                                    CoverPillBtn("Gốc", false, btnBg, textMain) {
                                                        updateSettings(settings.copy(coverUiScalePercent = 88, iconScalePercent = 100, coverGridColumns = 4, coverAspectPreset = CoverAspectPreset.NATIVE))
                                                        WirelessAdbEngine.forceResetCoverDisplayToFactoryAsync(activeCoverDispId) { _, msg ->
                                                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                                        }
                                                    }
                                                }
                                            }

                                            // 2. Cỡ icon trong suốt (− / giá trị / + cách rộng) + hàng chọn số cột
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Cỡ Icon", fontSize = 11.sp, color = textMain)
                                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    MiniStepCircle("−", btnBg, textMain) {
                                                        updateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent - 10).coerceIn(50, 160)))
                                                    }
                                                    Text("${settings.iconScalePercent}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain, modifier = Modifier.widthIn(min = 38.dp), textAlign = TextAlign.Center)
                                                    MiniStepCircle("+", btnBg, textMain) {
                                                        updateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent + 10).coerceIn(50, 160)))
                                                    }
                                                    CoverPillBtn("${settings.coverGridColumns} cột", false, btnBg, textMain) {
                                                        val nextCols = if (settings.coverGridColumns >= 5) 3 else settings.coverGridColumns + 1
                                                        updateSettings(settings.copy(coverGridColumns = nextCols))
                                                    }
                                                }
                                            }

                                            // 3. Cỡ bàn phím (− / giá trị / + cách rộng) + VI Telex/EN + Phím ảo
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Bàn phím", fontSize = 11.sp, color = textMain)
                                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    MiniStepCircle("−", btnBg, textMain) {
                                                        updateSettings(settings.copy(keyboardHeightPercent = (settings.keyboardHeightPercent - 4).coerceIn(18, 62)))
                                                    }
                                                    Text("${settings.keyboardHeightPercent}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain, modifier = Modifier.widthIn(min = 34.dp), textAlign = TextAlign.Center)
                                                    MiniStepCircle("+", btnBg, textMain) {
                                                        updateSettings(settings.copy(keyboardHeightPercent = (settings.keyboardHeightPercent + 4).coerceIn(18, 62)))
                                                    }
                                                    CoverPillBtn(
                                                        if (settings.keyboardVietnameseTelex) "VI" else "EN",
                                                        settings.keyboardVietnameseTelex,
                                                        btnBg,
                                                        textMain
                                                    ) {
                                                        updateSettings(settings.copy(keyboardVietnameseTelex = !settings.keyboardVietnameseTelex))
                                                    }
                                                    CoverPillBtn("⌨", isFloatingKbOn, btnBg, textMain) {
                                                        if (!FlipControlAccessibilityService.toggleFloatingKeyboard(targetCoverDisplayId)) {
                                                            Toast.makeText(context, "Cần bật Trợ năng nếu muốn dùng bàn phím nổi", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                }
                                            }

                                            // 4. Cỡ tác vụ & điều hướng (− / giá trị / + cách rộng)
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Tác vụ", fontSize = 11.sp, color = textMain)
                                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    MiniStepCircle("−", btnBg, textMain) {
                                                        updateSettings(settings.copy(taskScalePercent = (settings.taskScalePercent - 5).coerceIn(70, 140)))
                                                    }
                                                    Text("${settings.taskScalePercent}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain, modifier = Modifier.widthIn(min = 38.dp), textAlign = TextAlign.Center)
                                                    MiniStepCircle("+", btnBg, textMain) {
                                                        updateSettings(settings.copy(taskScalePercent = (settings.taskScalePercent + 5).coerceIn(70, 140)))
                                                    }
                                                    CoverPillBtn(if (settings.virtualNavBarEnabled) "Đ.hướng" else "Đ.hướng", settings.virtualNavBarEnabled, btnBg, textMain) {
                                                        updateSettings(settings.copy(virtualNavBarEnabled = !settings.virtualNavBarEnabled))
                                                    }
                                                }
                                            }

                                            // 5. Độ nhạy chuột (− / giá trị / + cách rộng)
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Chuột", fontSize = 11.sp, color = textMain)
                                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    MiniStepCircle("−", btnBg, textMain) {
                                                        updateSettings(settings.copy(touchSensitivity = (settings.touchSensitivity - 0.15f).coerceIn(0.6f, 3.0f)))
                                                    }
                                                    Text("${"%.2f".format(settings.touchSensitivity)}x", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = textMain, modifier = Modifier.widthIn(min = 38.dp), textAlign = TextAlign.Center)
                                                    MiniStepCircle("+", btnBg, textMain) {
                                                        updateSettings(settings.copy(touchSensitivity = (settings.touchSensitivity + 0.15f).coerceIn(0.6f, 3.0f)))
                                                    }
                                                }
                                            }

                                            // 6. Độ sáng & Âm lượng tách thành 2 hàng rộng thoáng (không ghép 2 cụm sát nhau!)
                                            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(btnBg.copy(alpha = 0.55f))
                                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        Icon(Icons.Outlined.Brightness6, null, Modifier.size(16.dp), tint = textMain)
                                                        Text("Độ sáng", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                                                    }
                                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                                        MiniStepCircle("−", btnBg, textMain) {
                                                            quickActions.stepSystemBrightness(-0.12f)
                                                        }
                                                        Text("${(toggleState.systemBrightnessFraction * 100).toInt()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain, modifier = Modifier.widthIn(min = 38.dp), textAlign = TextAlign.Center)
                                                        MiniStepCircle("+", btnBg, textMain) {
                                                            quickActions.stepSystemBrightness(+0.12f)
                                                        }
                                                    }
                                                }
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(btnBg.copy(alpha = 0.55f))
                                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(
                                                        modifier = Modifier.clickable { quickActions.openVolumePanel() },
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Icon(Icons.Outlined.VolumeUp, null, Modifier.size(16.dp), tint = textMain)
                                                        Text("Âm lượng", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                                                    }
                                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                                        MiniStepCircle("−", btnBg, textMain) {
                                                            quickActions.stepMediaVolume(-1)
                                                        }
                                                        Text("${(toggleState.mediaVolumeFraction * 100).toInt()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain, modifier = Modifier.widthIn(min = 38.dp), textAlign = TextAlign.Center)
                                                        MiniStepCircle("+", btnBg, textMain) {
                                                            quickActions.stepMediaVolume(+1)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // TRANG 2: ĐA NHIỆM / CỬA SỔ ĐANG MỞ
                            CoverTab.SESSIONS -> Column(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (sharedState.sessions.isEmpty()) {
                                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                        Text("Chưa có phiên ứng dụng nào", fontSize = 12.sp, color = textSub)
                                    }
                                } else {
                                    LazyRow(
                                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(sharedState.sessions, key = { it.packageName }) { card ->
                                            val app = appsByPkg[card.packageName]
                                            val cachedImg = app?.iconImageBitmap ?: app?.iconBitmap?.asImageBitmap()
                                            val taskScale = (settings.taskScalePercent / 100f).coerceIn(0.75f, 1.35f)
                                            Box(
                                                modifier = Modifier
                                                    .width((102f * taskScale).dp)
                                                    .height((142f * taskScale).dp)
                                                    .clip(RoundedCornerShape(24.dp))
                                                    .background(cardBg)
                                                    .clickable {
                                                        if (card.packageName == "com.flipafk.hub") {
                                                            scope.launch { pagerState.animateScrollToPage(0) }
                                                        } else {
                                                            app?.let(::launchOnFlex)
                                                        }
                                                    }
                                                    .padding(8.dp)
                                            ) {
                                                IconButton(
                                                    onClick = { CoverSessionStore.closeSession(card.packageName) },
                                                    modifier = Modifier.align(Alignment.TopEnd).size(22.dp)
                                                ) {
                                                    Icon(Icons.Outlined.Close, "Đóng", Modifier.size(14.dp), tint = textSub)
                                                }
                                                Column(
                                                    modifier = Modifier.align(Alignment.Center).padding(top = 8.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally
                                                ) {
                                                    if (card.packageName == "com.flipafk.hub") {
                                                        Image(painter = painterResource(id = R.drawable.app_avatar), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size((44f * taskScale).dp).clip(CircleShape))
                                                    } else if (cachedImg != null) {
                                                        Image(bitmap = cachedImg, contentDescription = null, modifier = Modifier.size((44f * taskScale).dp).clip(RoundedCornerShape(12.dp)))
                                                    }
                                                    Spacer(Modifier.height(8.dp))
                                                    Text(card.label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(card.locationLabel, fontSize = 9.sp, color = textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(10.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(cardBg)
                                            .clickable { CoverSessionStore.closeAllSessions() }
                                            .padding(horizontal = 20.dp, vertical = 7.dp)
                                    ) {
                                        Text("Đóng tất cả", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                                    }
                                }
                            }

                            // TRANG 3: CHUYỂN MÀN NGOÀI ↔ MÀN TRONG, CÀI ĐẶT NHANH & CẬP NHẬT TỰ ĐỘNG
                            CoverTab.OVERVIEW -> LazyColumn(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 14.dp)
                            ) {
                                // Thẻ Chuyển đổi Màn ngoài ↔ Màn trong nổi bật ở ngay trên cùng
                                item(key = "cover_screen_switcher_card") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(cardBg)
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                        Text(
                                            text = "Chuyển đổi Màn ngoài ↔ Màn trong",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = textMain
                                        )
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            CoverPillBtn("↗ Chuyển sang Màn trong", true, btnBg, textMain, Modifier.weight(1.3f)) {
                                                onExpandToInnerScreen()
                                            }
                                            CoverPillBtn("⊞ Ở lại Màn ngoài", false, btnBg, textMain, Modifier.weight(1f)) {
                                                onKeepOnCoverScreen()
                                                smoothGoToCoverPage(0)
                                            }
                                        }
                                    }
                                }

                                // THẺ FULL COVER OS MODE (V1.1.1 — CHẠY ĐỘC LẬP MÀN NGOÀI, CỨU HỘ MÀN TRONG, PHÍM CỨNG & JSON BACKUP)
                                item(key = "full_cover_os_v111_card") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(cardBg)
                                            .border(
                                                width = 0.8.dp,
                                                color = if (highContrastSun) Color(0x88FFFFFF) else Color(0x2838BDF8),
                                                shape = RoundedCornerShape(22.dp)
                                            )
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Full Cover OS · V1.1.1",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = textMain
                                            )
                                            Text(
                                                text = thermalSnap.shortBadgeVi,
                                                fontSize = 8.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFF38BDF8),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        // 3 chế độ tỷ lệ né cụm camera (An toàn / Toàn Flex / Mini DPI + Watchdog 15s)
                                        Text("Tỷ lệ màn hình phụ (Né cụm camera)", fontSize = 9.5.sp, color = textSub)
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            CoverCutoutRatioMode.entries.forEach { mode ->
                                                val sel = settings.coverCutoutMode == mode.id
                                                CoverPillBtn(
                                                    label = mode.label,
                                                    highlight = sel,
                                                    btnBg = btnBg,
                                                    textMain = textMain,
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    if (mode == CoverCutoutRatioMode.MINI_DESKTOP) {
                                                        val applied = SafeRollbackWatchdog.applyCoverDpiWithWatchdog(
                                                            context = context,
                                                            coverDisplayId = targetCoverDisplayId,
                                                            targetDpi = 240
                                                        )
                                                        if (applied) {
                                                            updateSettings(settings.copy(coverCutoutMode = mode.id))
                                                        } else {
                                                            Toast.makeText(
                                                                context,
                                                                "Bật ADB Wi-Fi để áp Mini DPI 240 kèm bảo vệ tự hoàn tác 15s!",
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                            showCoverWirelessAdbDialog = true
                                                        }
                                                    } else {
                                                        SafeRollbackWatchdog.rollbackNow()
                                                        updateSettings(settings.copy(coverCutoutMode = mode.id))
                                                    }
                                                }
                                            }
                                        }

                                        // Xoay thủ công 4 hướng (0° / 90° / 180° / 270°) né cụm camera & bàn phím
                                        Text("Xoay thủ công 4 hướng (Né camera)", fontSize = 9.5.sp, color = textSub)
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            listOf(0, 90, 180, 270).forEach { deg ->
                                                val activeDeg = !settings.coverAutoRotateEnabled && settings.coverRotationDegrees == deg
                                                CoverPillBtn(
                                                    label = "${deg}°",
                                                    highlight = activeDeg,
                                                    btnBg = btnBg,
                                                    textMain = textMain,
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    updateSettings(
                                                        settings.copy(
                                                            coverAutoRotateEnabled = false,
                                                            coverRotationDegrees = deg
                                                        )
                                                    )
                                                }
                                            }
                                        }

                                        // Các công tắc cốt lõi Full Cover OS
                                        CoverSwitchLine("Khóa màn trong hỏng (Dead Inner Lock)", settings.deadInnerScreenLockEnabled, textMain) {
                                            updateSettings(settings.copy(deadInnerScreenLockEnabled = it))
                                        }
                                        CoverSwitchLine("Phím âm lượng khẩn cấp (Vol−/Vol+)", settings.emergencyHardwareKeysEnabled, textMain) {
                                            updateSettings(settings.copy(emergencyHardwareKeysEnabled = it))
                                        }
                                        if (settings.emergencyHardwareKeysEnabled) {
                                            Text(
                                                text = "2× Vol−: Về Cover Home · Giữ Vol+: Alily Voice · 3× Vol+: Reset DPI",
                                                fontSize = 8.5.sp,
                                                color = textSub
                                            )
                                        }
                                        CoverSwitchLine("Tự bật Cover OS sau khi khởi động lại", settings.bootAutoStartCoverOs, textMain) {
                                            updateSettings(settings.copy(bootAutoStartCoverOs = it))
                                        }
                                        CoverSwitchLine("Tương phản cao ngoài trời nắng", settings.coverSunlightHighContrast, textMain) {
                                            updateSettings(settings.copy(coverSunlightHighContrast = it))
                                        }

                                        // Cầu nối cứu hộ Màn hình trong bị hỏng (Display #0 capture + FLAG_SECURE + Tap forwarding)
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            CoverPillBtn(
                                                label = "Cứu hộ Màn trong (#0)",
                                                highlight = rescueState.isActive,
                                                btnBg = btnBg,
                                                textMain = textMain,
                                                modifier = Modifier.weight(1.4f)
                                            ) {
                                                FlipControlAccessibilityService.refreshInnerScreenSnapshotNow()
                                                InnerScreenRescueBridge.captureInnerDisplayFrameAsync(
                                                    packageName = innerMirrorSnap?.packageName ?: "",
                                                    appLabel = innerMirrorSnap?.appLabel ?: "Màn hình trong"
                                                )
                                            }
                                            if (rescueState.isActive) {
                                                CoverPillBtn("Ẩn", false, btnBg, textMain, Modifier.weight(0.6f)) {
                                                    InnerScreenRescueBridge.dismiss()
                                                }
                                            }
                                        }
                                        if (rescueState.isActive) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(Color(0xFF090E1A))
                                                    .border(1.dp, Color(0x4438BDF8), RoundedCornerShape(14.dp))
                                                    .padding(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = rescueState.statusHint,
                                                    fontSize = 9.sp,
                                                    color = if (rescueState.isFlagSecureDetected) Color(0xFFFDE68A) else Color(0xFFBAE6FD)
                                                )
                                                val bmp = rescueState.previewBitmap
                                                if (bmp != null) {
                                                    Image(
                                                        bitmap = bmp.asImageBitmap(),
                                                        contentDescription = "Cửa sổ cứu hộ màn hình trong",
                                                        contentScale = ContentScale.FillBounds,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(148.dp)
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .pointerInput(bmp) {
                                                                detectTapGestures { offset ->
                                                                    val nx = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                                                    val ny = (offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                                                    InnerScreenRescueBridge.forwardTapNormalized(nx, ny)
                                                                    scope.launch {
                                                                        delay(550L)
                                                                        InnerScreenRescueBridge.captureInnerDisplayFrameAsync(
                                                                            rescueState.stuckPackageName,
                                                                            rescueState.stuckLabel
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                    )
                                                } else if (rescueState.isFlagSecureDetected) {
                                                    CoverPillBtn(
                                                        label = "Xuất HDMI / TV DeX thay thế ›",
                                                        highlight = true,
                                                        btnBg = btnBg,
                                                        textMain = textMain,
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        showCoverTvCastDialog = true
                                                    }
                                                }
                                            }
                                        }

                                        // Sao lưu & Khôi phục cấu hình JSON 1 chạm
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            CoverPillBtn("Sao lưu JSON", false, btnBg, textMain, Modifier.weight(1f)) {
                                                val json = AppDisplayProfileStore.exportFullCoverOsBackupJson(context)
                                                runCatching {
                                                    File(context.filesDir, "pixdesk_cover_os_backup.json").writeText(json)
                                                }
                                                runCatching {
                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                    cm?.setPrimaryClip(ClipData.newPlainText("PixdeskCoverOS", json))
                                                }
                                                Toast.makeText(
                                                    context,
                                                    "Đã sao lưu cấu hình Cover OS vào Clipboard & bộ nhớ máy!",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                            CoverPillBtn("Khôi phục JSON", false, btnBg, textMain, Modifier.weight(1f)) {
                                                val clipText = runCatching {
                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                    cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                                }.getOrNull()
                                                val raw = when {
                                                    !clipText.isNullOrBlank() && clipText.startsWith("{") -> clipText
                                                    else -> runCatching {
                                                        val f = File(context.filesDir, "pixdesk_cover_os_backup.json")
                                                        if (f.exists()) f.readText() else null
                                                    }.getOrNull()
                                                }
                                                val ok = !raw.isNullOrBlank() &&
                                                    AppDisplayProfileStore.importFullCoverOsBackupJson(context, appRepository, raw)
                                                if (ok) {
                                                    FlipControlAccessibilityService.syncCoverConfig()
                                                    val restored = AppRepository.settingsFlow.value
                                                    onCoverRotationChanged(restored.coverAutoRotateEnabled, restored.coverRotationDegrees)
                                                    Toast.makeText(context, "Đã khôi phục cấu hình Cover OS thành công!", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(context, "Chưa có bản sao lưu JSON hợp lệ trong Clipboard hoặc máy!", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    }
                                }

                                // Thẻ Tự cập nhật & kiểm tra bản mới ngay trên màn hình ngoài (cài trực tiếp trên Display hiện tại!)
                                item(key = "cover_auto_update") {
                                    val upd = updateState.availableUpdate
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(20.dp))
                                            .then(
                                                if (upd != null) Modifier.background(PixdeskColors.ActiveGlowBrush)
                                                else Modifier.background(cardBg)
                                            )
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (upd != null) "Có bản mới ${upd.tagName}" else "Cập nhật Pixdesk",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (upd != null) Color(0xFF111827) else textMain
                                            )
                                            Text(
                                                text = "Màn #$targetCoverDisplayId",
                                                fontSize = 9.sp,
                                                color = if (upd != null) Color(0xFF334155) else textSub
                                            )
                                        }
                                        if (updateState.downloading) {
                                            LinearProgressIndicator(progress = { updateState.downloadProgress }, modifier = Modifier.fillMaxWidth())
                                            Text(
                                                "Đang tải ${(updateState.downloadProgress * 100).toInt()}%...",
                                                fontSize = 10.sp,
                                                color = if (upd != null) Color(0xFF1E293B) else textSub
                                            )
                                        } else if (upd != null) {
                                            updateState.statusMessage?.let { msg ->
                                                Text(
                                                    text = msg,
                                                    fontSize = 9.5.sp,
                                                    color = Color(0xFF1E293B),
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(Color(0xFF111827))
                                                    .clickable {
                                                        PixdeskAutoUpdater.startDownloadAndInstall(
                                                            context = context,
                                                            info = upd,
                                                            targetDisplayId = targetCoverDisplayId
                                                        )
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                                            ) {
                                                Text(
                                                    text = if (updateState.downloadedReadyToInstall) {
                                                        "Cài đặt ngay (đã tải xong)"
                                                    } else {
                                                        "Tải & Cài đặt ngay trên màn ngoài"
                                                    },
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White
                                                )
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = updateState.statusMessage ?: "Kiểm tra bản APK mới trực tiếp trên màn ngoài",
                                                    fontSize = 10.sp,
                                                    color = textSub,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                )
                                                CoverPillBtn(
                                                    label = if (updateState.checking) "Đang tìm..." else "Kiểm tra",
                                                    highlight = false,
                                                    btnBg = btnBg,
                                                    textMain = textMain
                                                ) {
                                                    if (!updateState.checking) {
                                                        scope.launch { PixdeskAutoUpdater.checkForUpdates(force = true) }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Thẻ Cài đặt nhanh màn ngoài (Thay Good Lock, Xoay cảm biến, Nhấp 2 lần tắt màn)
                                item(key = "cover_pro_toggles") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(cardBg)
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        CoverSwitchLine("An toàn app Ngân hàng màn ngoài", settings.bankingSafeModeEnabled, textMain) {
                                            updateSettings(settings.copy(bankingSafeModeEnabled = it))
                                        }
                                        CoverSwitchLine("Thay mặc định Good Lock", settings.replaceSamsungCoverHome, textMain) {
                                            updateSettings(settings.copy(replaceSamsungCoverHome = it))
                                        }
                                        CoverSwitchLine("Tự xoay chủ động theo hướng máy", settings.coverAutoRotateEnabled, textMain) {
                                            updateSettings(settings.copy(coverAutoRotateEnabled = it, coverRotationDegrees = 0))
                                        }
                                        CoverSwitchLine("Nhấp 2 lần tắt màn hình", settings.doubleTapToSleepEnabled, textMain) {
                                            updateSettings(settings.copy(doubleTapToSleepEnabled = it))
                                        }
                                    }
                                }

                                // Thẻ Chuyển nhanh & Quyền gọn
                                item(key = "cover_actions_card") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(cardBg)
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            CoverPillBtn("Mở màn trong", true, btnBg, textMain, Modifier.weight(1f)) { onExpandToInnerScreen() }
                                            if (displayProfile.hasExternalDexDisplay) {
                                                CoverPillBtn("Chuột DeX", true, btnBg, textMain, Modifier.weight(1f)) {
                                                    isCoverDexTouchpadOpen = true
                                                }
                                            }
                                            CoverPillBtn(
                                                if (displayProfile.hasExternalDexDisplay) "Mở DeX ✅" else "Chiếu TV DeX",
                                                displayProfile.hasExternalDexDisplay, btnBg, textMain, Modifier.weight(1f)
                                            ) {
                                                if (displayProfile.hasExternalDexDisplay) {
                                                    onLaunchExternalDex()
                                                    isCoverDexTouchpadOpen = true
                                                } else {
                                                    showCoverTvCastDialog = true
                                                }
                                            }
                                        }
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            CoverPillBtn("Chạm 2 lần bật", false, btnBg, textMain, Modifier.weight(1f)) {
                                                quickActions.openDoubleTapWakeSettings()
                                            }
                                            CoverPillBtn(
                                                if (sharedState.isCoverServiceActive) "Nền: BẬT" else "Giữ nền",
                                                false, btnBg, textMain, Modifier.weight(1f)
                                            ) {
                                                startCoverService(if (sharedState.isCoverServiceActive) CoverWorkspaceService.ACTION_STOP else CoverWorkspaceService.ACTION_START)
                                            }
                                            CoverPillBtn(
                                                if (toggleState.accessibilityReady) "Tắt Trợ năng" else "Trợ năng",
                                                toggleState.accessibilityReady, btnBg, textMain, Modifier.weight(1f)
                                            ) {
                                                if (toggleState.accessibilityReady && FlipControlAccessibilityService.disableServiceSelf()) {
                                                    refreshTogglesAsync()
                                                    Toast.makeText(context, "Đã tắt nhanh Trợ năng cho App Ngân hàng / Game!", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    quickActions.openAccessibilitySettings()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Dấu chấm báo vị trí trang nổi siêu mảnh sát mép đáy màn hình (không chiếm chiều cao, để icon tràn sát mép dưới!)
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 3.dp)
                            .clip(CircleShape)
                            .background(if (isDark) Color(0x66000000) else Color(0x55FFFFFF))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        repeat(coverTabs.size) { idx ->
                            val selected = pagerState.currentPage == idx
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 2.5.dp)
                                    .width(if (selected) 15.dp else 5.dp)
                                    .height(3.5.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) Color(0xFF3B82F6) else textSub.copy(alpha = 0.45f))
                            )
                        }
                    }
                    }
                }

                // CHẾ ĐỘ HỖ TRỢ LÁI XE PRO (GOOGLE MAPS 3D · 46 BIỂN BÁO VN · CẢNH BÁO 30m) TRÊN MÀN HÌNH NGOÀI FLEX WINDOW
                AnimatedVisibility(
                    visible = isCoverDrivingModeOpen,
                    enter = slideInVertically(tween(200), initialOffsetY = { it / 2 }) + fadeIn(tween(180)),
                    exit = slideOutVertically(tween(170), targetOffsetY = { it / 2 }) + fadeOut(tween(150))
                ) {
                    OneUi9DrivingModeScreen(
                        settings = settings,
                        quickActions = quickActions,
                        targetDisplayId = targetCoverDisplayId,
                        isCompactCover = true,
                        onUpdateSettings = { updateSettings(it) },
                        onOpenLilyAi = {
                            isCoverDrivingModeOpen = false
                            isCoverLilyAiOpen = true
                        },
                        onClose = { isCoverDrivingModeOpen = false }
                    )
                }

                // CHATBOT & GỌI THOẠI LILY AI BOX TRÊN MÀN HÌNH NGOÀI FLEX WINDOW!
                AnimatedVisibility(
                    visible = isCoverLilyAiOpen,
                    enter = slideInVertically(tween(200), initialOffsetY = { it / 2 }) + fadeIn(tween(180)),
                    exit = slideOutVertically(tween(170), targetOffsetY = { it / 2 }) + fadeOut(tween(150))
                ) {
                    LilyAiBoxScreen(
                        quickActions = quickActions,
                        isCompactCover = true,
                        startInLiveVoice = launchAlilyInLiveVoice,
                        onClose = {
                            isCoverLilyAiOpen = false
                            launchAlilyInLiveVoice = false
                        }
                    )
                }

                // TRÌNH PHÁT NHẠC NỀN TOÀN MÀN HÌNH NGOÀI ONE UI 9 (CHỈ MỞ TỪ BẢNG ĐIỀU KHIỂN, KHÔNG ĐÈ LÊN ỨNG DỤNG!)
                AnimatedVisibility(
                    visible = isCoverMusicPlayerOpen,
                    enter = slideInVertically(tween(200), initialOffsetY = { it / 2 }) + fadeIn(tween(180)),
                    exit = slideOutVertically(tween(170), targetOffsetY = { it / 2 }) + fadeOut(tween(150))
                ) {
                    CoverFullScreenMusicPlayer(
                        media = mediaSnapshot,
                        volumeFraction = toggleState.mediaVolumeFraction,
                        isNotifListenerConnected = isNotifListenerConnected,
                        onClose = { isCoverMusicPlayerOpen = false },
                        onPrev = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                        onPlayPause = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                        onNext = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_NEXT) },
                        onSeekTo = { posMs -> PixdeskNotificationListenerService.seekMediaTo(posMs) },
                        onVolumeChange = { frac -> quickActions.setMediaVolumeFraction(frac) },
                        onOpenOutput = { quickActions.openSoundOutputSettings() },
                        onGrantNotifAccess = { quickActions.openNotificationListenerSettings() },
                        onOpenSourceApp = {
                            val pkg = mediaSnapshot.packageName
                            val matchedApp = appsByPkg[pkg]
                            if (matchedApp != null) {
                                isCoverMusicPlayerOpen = false
                                launchOnFlex(matchedApp)
                            } else if (pkg.isNotBlank()) {
                                isCoverMusicPlayerOpen = false
                                CoverAppLauncher.launchAppDetailed(context, pkg, targetCoverDisplayId)
                            }
                        }
                    )
                }
            }
            }

            // HỘP THOẠI CHIẾU TV & SAMSUNG DeX TRỰC TIẾP TRÊN MÀN HÌNH NGOÀI (HIỆN ĐƯỢC CẢ TRONG TOUCHPAD LẪN TRANG CHÍNH!)
            if (showCoverTvCastDialog) {
                CoverTvCastDialog(
                    displayProfile = displayProfile,
                    quickActions = quickActions,
                    onLaunchDexOnExternal = { _ ->
                        onLaunchExternalDex()
                    },
                    onOpenRemoteTouchpad = {
                        if (displayProfile.hasExternalDexDisplay) {
                            isCoverDexTouchpadOpen = true
                        }
                    },
                    onOpenWirelessAdb = { showCoverWirelessAdbDialog = true },
                    onDismiss = { showCoverTvCastDialog = false }
                )
            }

            // HỘP THOẠI GỠ LỖI WI-FI (ADB) NGAY TRÊN MÀN HÌNH NGOÀI (KHÔNG ĐẨY SANG MÀN TRONG!)
            if (showCoverWirelessAdbDialog) {
                PixdeskWirelessAdbDialog(
                    quickActions = quickActions,
                    onConnected = {
                        refreshTogglesAsync()
                        Toast.makeText(
                            context,
                            "Đã bật ADB Wi-Fi — Chiếu TV Smart View & Samsung DeX chạy 100% trên màn ngoài!",
                            Toast.LENGTH_LONG
                        ).show()
                    },
                    onDismiss = { showCoverWirelessAdbDialog = false }
                )
            }

            // HỘP THOẠI HƯỚNG DẪN CẤP QUYỀN NGAY TRÊN MÀN HÌNH NGOÀI
            if (showCoverPermissionWizard) {
                PixdeskPermissionWizardDialog(
                    toggleState = toggleState,
                    isNotifConnected = isNotifListenerConnected,
                    quickActions = quickActions,
                    onOpenWirelessAdb = { showCoverWirelessAdbDialog = true },
                    onDismiss = { showCoverPermissionWizard = false }
                )
            }
        }
        }
        }
    }
}

@Composable
private fun rememberLiveMediaPositionMs(media: MediaPlaybackSnapshot): Long {
    var livePos by remember(media.positionMs, media.lastStateUpdateElapsedMs, media.isPlaying, media.durationMs) {
        mutableLongStateOf(computeCurrentMediaPos(media))
    }
    LaunchedEffect(media.positionMs, media.lastStateUpdateElapsedMs, media.isPlaying, media.durationMs) {
        livePos = computeCurrentMediaPos(media)
        while (media.isPlaying) {
            delay(1000L)
            livePos = computeCurrentMediaPos(media)
        }
    }
    return livePos
}

private fun computeCurrentMediaPos(media: MediaPlaybackSnapshot): Long {
    if (!media.isPlaying || media.lastStateUpdateElapsedMs <= 0L) {
        return media.positionMs.coerceAtLeast(0L)
    }
    val delta = (SystemClock.elapsedRealtime() - media.lastStateUpdateElapsedMs).coerceAtLeast(0L)
    val est = media.positionMs + (delta * media.playbackSpeed).toLong()
    return if (media.durationMs > 0L) est.coerceIn(0L, media.durationMs) else est.coerceAtLeast(0L)
}

private fun formatCoverMediaTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val m = totalSec / 60
    val s = totalSec % 60
    return "%02d:%02d".format(m, s)
}

@Composable
private fun CoverUpgradedMediaCard(
    media: MediaPlaybackSnapshot,
    onExpand: () -> Unit,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val accent = Color(media.accentColorHex)
    val livePos = rememberLiveMediaPositionMs(media)
    val progress = if (media.durationMs > 0L) (livePos.toFloat() / media.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val artBitmap = remember(media.artwork) { media.artwork?.asImageBitmap() }

    // Thẻ Phát nhạc nền SIÊU GỌN ĐẸP 1 hàng duy nhất trong tab Điều khiển (không đè lên giao diện app!)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        accent.copy(alpha = 0.42f),
                        Color(0xEB0F172A)
                    )
                )
            )
            .border(1.dp, Color(0x36FFFFFF), RoundedCornerShape(18.dp))
            .clickable(onClick = onExpand)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x33FFFFFF)),
                contentAlignment = Alignment.Center
            ) {
                if (artBitmap != null) {
                    Image(bitmap = artBitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Outlined.MusicNote, null, Modifier.size(18.dp), tint = Color.White)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(media.title.ifBlank { "Nhạc nền" }, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = media.artist.ifBlank { media.outputLabel },
                    fontSize = 9.sp,
                    color = Color(0xFFCBD5E1),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onPrev, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Outlined.SkipPrevious, "Trước", Modifier.size(18.dp), tint = Color.White)
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(onClick = onPlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, null, Modifier.size(18.dp), tint = Color(0xFF0F172A))
            }
            IconButton(onClick = onNext, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Outlined.SkipNext, "Tiếp", Modifier.size(18.dp), tint = Color.White)
            }
        }

        if (media.durationMs > 0L) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(Color(0x33FFFFFF))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
        }
    }
}

@Composable
private fun CoverFullScreenMusicPlayer(
    media: MediaPlaybackSnapshot,
    volumeFraction: Float,
    isNotifListenerConnected: Boolean,
    onClose: () -> Unit,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onOpenOutput: () -> Unit,
    onGrantNotifAccess: () -> Unit,
    onOpenSourceApp: () -> Unit
) {
    val accent = Color(media.accentColorHex)
    val artBitmap = remember(media.artwork) { media.artwork?.asImageBitmap() }
    val livePos = rememberLiveMediaPositionMs(media)

    val pulseTransition = rememberInfiniteTransition(label = "cover_music_pulse")
    val artPulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (media.isPlaying) 1.035f else 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "art_pulse"
    )

    val displayPosMs = livePos
    val progressVal = if (media.durationMs > 0L) (livePos.toFloat() / media.durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = 0.58f),
                        Color(0xF80B1120),
                        Color(0xFF050811)
                    )
                )
            )
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Thanh trên: Đóng + Nguồn nhạc + Đầu ra âm thanh
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.KeyboardArrowDown, "Thu gọn", Modifier.size(20.dp), tint = Color.White)
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0x30FFFFFF))
                        .clickable(onClick = onOpenOutput)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(Icons.Outlined.Headphones, null, Modifier.size(13.dp), tint = Color.White)
                    Text(
                        text = media.outputLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (media.packageName.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0x33FFFFFF))
                            .clickable(onClick = onOpenSourceApp)
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = media.appName.ifBlank { "Mở app" },
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                } else {
                    Spacer(Modifier.size(30.dp))
                }
            }

            // Trung tâm: Ảnh bìa Album + Tên bài hát & Ca sĩ
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .graphicsLayer {
                            scaleX = artPulseScale
                            scaleY = artPulseScale
                        }
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0x33FFFFFF))
                        .border(2.dp, accent.copy(alpha = 0.85f), RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (artBitmap != null) {
                        Image(bitmap = artBitmap, contentDescription = media.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Icon(Icons.Outlined.Album, null, Modifier.size(44.dp), tint = Color.White)
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (media.isPlaying) "● ĐANG PHÁT NỀN" else "TẠM DỪNG",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (media.isPlaying) Color(0xFF4ADE80) else Color(0xFF94A3B8)
                    )
                    Text(
                        text = media.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 18.sp
                    )
                    Text(
                        text = media.artist,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFE2E8F0),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (media.album.isNotBlank()) {
                        Text(
                            text = media.album,
                            fontSize = 9.5.sp,
                            color = Color(0xFF94A3B8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!isNotifListenerConnected) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x40F59E0B))
                        .clickable(onClick = onGrantNotifAccess)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Bật quyền Thông báo để hiện bìa Album, tên bài & tua nhạc ›",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFDE68A),
                        textAlign = TextAlign.Center
                    )
                }
            }

            // Thanh tiến trình & nút tua nhanh -10s / +10s (thay thanh kéo bằng nút bấm chính xác!)
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x28FFFFFF))
                            .clickable(enabled = media.durationMs > 0L) {
                                onSeekTo((displayPosMs - 10_000L).coerceAtLeast(0L))
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("-10s", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    LinearProgressIndicator(
                        progress = { progressVal },
                        modifier = Modifier.weight(1f).height(5.dp).clip(CircleShape),
                        color = accent,
                        trackColor = Color(0x33FFFFFF)
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x28FFFFFF))
                            .clickable(enabled = media.durationMs > 0L) {
                                onSeekTo((displayPosMs + 10_000L).coerceAtMost(media.durationMs))
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+10s", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatCoverMediaTime(displayPosMs), fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE2E8F0))
                    Text(
                        if (media.durationMs > 0L) formatCoverMediaTime(media.durationMs) else "--:--",
                        fontSize = 9.5.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
            }

            // Nút điều khiển phát nhạc lớn chuẩn One UI 9
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0x28FFFFFF))
                        .clickable(onClick = onPrev),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.SkipPrevious, "Bài trước", Modifier.size(26.dp), tint = Color.White)
                }

                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable(onClick = onPlayPause),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        "Phát / Tạm dừng",
                        Modifier.size(32.dp),
                        tint = Color(0xFF0A0F1A)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0x28FFFFFF))
                        .clickable(onClick = onNext),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.SkipNext, "Bài tiếp", Modifier.size(26.dp), tint = Color.White)
                }
            }

            // Điều chỉnh âm lượng bằng nút tăng giảm (− / +) ngay trong trình phát nhạc
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x24FFFFFF))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Outlined.VolumeDown, null, Modifier.size(16.dp), tint = Color(0xFFE2E8F0))
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF))
                        .clickable { onVolumeChange((volumeFraction - 0.10f).coerceIn(0f, 1f)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("−", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                LinearProgressIndicator(
                    progress = { volumeFraction.coerceIn(0f, 1f) },
                    modifier = Modifier.weight(1f).height(5.dp).clip(CircleShape),
                    color = Color.White,
                    trackColor = Color(0x33FFFFFF)
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(0x33FFFFFF))
                        .clickable { onVolumeChange((volumeFraction + 0.10f).coerceIn(0f, 1f)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("+", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Text("${(volumeFraction * 100).toInt()}%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

@Composable
private fun CoverNavBtn(
    icon: ImageVector,
    selected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(PixdeskColors.ActiveGlowBrush) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = if (selected) Color(0xFF111827) else PixdeskColors.primaryText(isDark))
    }
}

@Composable
private fun CoverSwitchLine(title: String, checked: Boolean, textMain: Color, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = textMain)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CoverPillBtn(
    label: String,
    highlight: Boolean,
    btnBg: Color,
    textMain: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .then(if (highlight) Modifier.background(PixdeskColors.ActiveGlowBrush) else Modifier.background(btnBg))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = if (highlight) Color(0xFF111827) else textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MiniStepCircle(text: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.14f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = fg)
    }
}

@Composable
private fun MiniNavCircle(icon: ImageVector, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(30.dp).clip(CircleShape).background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, Modifier.size(15.dp), tint = fg)
    }
}

private fun formatCoverViDate(millis: Long): String {
    val cal = Calendar.getInstance().apply { timeInMillis = millis }
    val dow = when (cal.get(Calendar.DAY_OF_WEEK)) {
        Calendar.SUNDAY -> "CN"
        Calendar.MONDAY -> "T2"
        Calendar.TUESDAY -> "T3"
        Calendar.WEDNESDAY -> "T4"
        Calendar.THURSDAY -> "T5"
        Calendar.FRIDAY -> "T6"
        Calendar.SATURDAY -> "T7"
        else -> ""
    }
    return "$dow, ${cal.get(Calendar.DAY_OF_MONTH)}/${cal.get(Calendar.MONTH) + 1}"
}
