package com.flipafk.hub.ui.cover

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.flipafk.hub.cover.CoverCutoutRatioMode
import com.flipafk.hub.cover.CoverTaskGuard
import com.flipafk.hub.cover.SafeRollbackWatchdog
import com.flipafk.hub.data.*
import com.flipafk.hub.quickpanel.OneUi9QuickPanelBus
import com.flipafk.hub.quickpanel.OneUi9QuickPanelSheet
import com.flipafk.hub.quickpanel.PullChannel
import com.flipafk.hub.quickpanel.QuickTileOrderStore
import com.flipafk.hub.quickpanel.TopPullDownGestureController
import com.flipafk.hub.quickpanel.TopPullMode
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.OneUi9DrivingModeScreen
import com.flipafk.hub.ui.TouchpadModeOverlay
import com.flipafk.hub.ui.rememberCloseAllButton
import com.flipafk.hub.ui.ai.LilyAiBoxScreen
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import com.flipafk.hub.ui.pixdesk.LocalPixPalette
import com.flipafk.hub.ui.pixdesk.PixLayout
import com.flipafk.hub.ui.pixdesk.PixdeskBackdrop
import com.flipafk.hub.ui.pixdesk.PixdeskColors
import com.flipafk.hub.ui.pixdesk.PixdeskMaterialTheme
import com.flipafk.hub.ui.pixdesk.PixdeskPermissionWizardDialog
import com.flipafk.hub.ui.pixdesk.PixdeskWirelessAdbDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    onShutdownPixdeskCompletely: (() -> Unit)? = null,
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
    var isCoverManageHiddenMode by remember { mutableStateOf(false) }
    var coverHiddenFilter by remember { mutableStateOf("ALL") }

    val sharedState by CoverSessionStore.state.collectAsState()
    val wirelessAdbState by WirelessAdbEngine.state.collectAsState()
    val mediaSnapshot by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()
    val isNotifListenerConnected by PixdeskNotificationListenerService.isConnected.collectAsState()
    val updateState by PixdeskAutoUpdater.state.collectAsState()
    val innerMirrorSnap by FlipControlAccessibilityService.innerScreenMirrorFlow.collectAsState()
    val rollbackState by SafeRollbackWatchdog.state.collectAsState()
    val quickPanelCfg by QuickTileOrderStore.config.collectAsState()
    val coverHaptic = LocalHapticFeedback.current
    val topPullController = remember {
        TopPullDownGestureController(
            onHapticTick = { coverHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        )
    }

    LaunchedEffect(context) { QuickTileOrderStore.init(context) }
    DisposableEffect(topPullController) {
        OneUi9QuickPanelBus.registerCoverController(topPullController)
        onDispose { OneUi9QuickPanelBus.registerCoverController(null) }
    }

    val featureRequest by FeatureRequests.pending.collectAsState()
    LaunchedEffect(featureRequest) {
        val request = featureRequest?.takeIf { it.onCover } ?: return@LaunchedEffect
        isCoverDrivingModeOpen = request.feature == PixdeskFeature.DRIVING
        isCoverLilyAiOpen = request.feature == PixdeskFeature.LILY
        FeatureRequests.consume(request)
    }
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

    // Khi ngắt kết nối màn hình rời -> tự động đóng lớp Bàn di chuột đen để trả lại giao diện màn ngoài bình thường!
    // (KHÔNG tự động phủ màn đen Touchpad khi người dùng chưa bấm nút xuất DeX / Chuột!)
    LaunchedEffect(displayProfile.hasExternalDexDisplay) {
        if (!displayProfile.hasExternalDexDisplay && isCoverDexTouchpadOpen) {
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

    val alPalette = AppllamaTheme.coverPaletteFor(settings)
    val highContrastSun = settings.coverSunlightHighContrast
    val isDark = alPalette.isDark
    val cardBg = alPalette.lensCard
    val btnBg = alPalette.surfaceRaised
    val textMain = alPalette.labelPrimary
    val textSub = alPalette.labelSecondary

    // Nền gradient sáng dùng chữ đậm màu, còn nền tối hoặc ảnh riêng dùng chữ trắng có bóng
    val labelOnPlainLight = !isDark && settings.customWallpaperUri == null
    val appLabelColor = if (labelOnPlainLight) textMain else Color.White
    val appLabelStyle = if (labelOnPlainLight) {
        TextStyle.Default
    } else {
        TextStyle(shadow = Shadow(color = Color(0xE6000000), offset = Offset(0f, 1.2f), blurRadius = 4f))
    }

    val listBottomPad = if (alPalette.layout == PixLayout.SCENE) 64.dp else 16.dp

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
        allApps = appRepository.loadInstalledApps()
        launch { PixdeskAutoUpdater.checkForUpdates(force = false) }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            quickActions.readStateAsync()
            nowMillis = System.currentTimeMillis()
            while (true) {
                delay(60_000L)
                nowMillis = System.currentTimeMillis()
                quickActions.readStateAsync()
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

    ReportCoverRotation(normalizedRot)

    CompositionLocalProvider(LocalDensity provides scaledDensity, LocalCoverRotation provides normalizedRot) {
        PixdeskMaterialTheme(alPalette) {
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
                        width = 0.75.dp,
                        color = alPalette.hairlineStrong,
                        shape = RoundedCornerShape(18.dp)
                    )
                    .background(alPalette.ink),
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
            Box(
                modifier = rotContentModifier.onSizeChanged { topPullController.updateViewportHeight(it.height) }
            ) {
            if (isCoverDexTouchpadOpen || showCoverTvCastDialog) {
                com.flipafk.hub.ui.pixdesk.DexbOneUiDesktopScreen(
                    isCompactCover = true,
                    coverDisplayId = targetCoverDisplayId,
                    quickActions = quickActions,
                    onBack = {
                        isCoverDexTouchpadOpen = false
                        showCoverTvCastDialog = false
                    }
                )
            } else {
            PixdeskBackdrop(
                preset = settings.wallpaperPreset,
                customWallpaperUri = settings.customWallpaperUri,
                appRepository = appRepository
            ) {
                val sceneDim by animateFloatAsState(
                    targetValue = if (alPalette.layout == PixLayout.SCENE && pagerState.targetPage != 0) 0.96f else 0.45f,
                    animationSpec = tween(200),
                    label = "cover_scene_dim"
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind { if (alPalette.layout == PixLayout.SCENE) drawRect(alPalette.ink, alpha = sceneDim) }
                        .then(if (highContrastSun) Modifier.background(alPalette.ink) else Modifier)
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

                    // 1. THANH TRẠNG THÁI + VÙNG KÉO TỪ CẠNH TRÊN ONE UI 9 (KÉO XUỐNG MỞ BẢNG ĐIỀU KHIỂN DỌC 2 NẤC!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(quickPanelCfg.pullMode, quickPanelCfg.splitRatio, quickPanelCfg.hapticFeedbackEnabled) {
                                var pulledDy = 0f
                                var dragStarted = false
                                detectVerticalDragGestures(
                                    onDragStart = { startOffset ->
                                        pulledDy = 0f
                                        dragStarted = true
                                        val frac = (startOffset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        val ch = when (quickPanelCfg.pullMode) {
                                            TopPullMode.UNIFIED -> PullChannel.UNIFIED
                                            TopPullMode.SPLIT_PULL -> if (frac >= quickPanelCfg.splitRatio) PullChannel.QUICK_PANEL else PullChannel.NOTIFICATIONS
                                        }
                                        topPullController.beginTopPull(ch, 0f)
                                    },
                                    onVerticalDrag = { _, dragAmount ->
                                        if (dragStarted) {
                                            pulledDy = (pulledDy + dragAmount).coerceAtLeast(0f)
                                            topPullController.updatePullOffset(pulledDy, quickPanelCfg.hapticFeedbackEnabled)
                                        }
                                    },
                                    onDragEnd = {
                                        if (dragStarted) {
                                            dragStarted = false
                                            topPullController.settleAfterDrag(pulledDy * 5.2f)
                                        }
                                    },
                                    onDragCancel = {
                                        if (dragStarted) {
                                            dragStarted = false
                                            topPullController.settleAfterDrag(0f)
                                        }
                                    }
                                )
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (alPalette.layout == PixLayout.SCENE) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .pointerInput(settings.doubleTapToSleepEnabled) {
                                        detectTapGestures(onDoubleTap = { triggerDoubleTapSleep() })
                                    }
                                    .padding(top = 6.dp, bottom = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(timeStr, fontSize = 40.sp, lineHeight = 42.sp, fontWeight = FontWeight.Light, color = textMain)
                                Text("$dateStr · ${toggleState.batteryPercent}%", fontSize = 13.sp, color = textSub, maxLines = 1)
                            }
                        } else if (alPalette.layout == PixLayout.LIST) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .pointerInput(settings.doubleTapToSleepEnabled) {
                                        detectTapGestures(onDoubleTap = { triggerDoubleTapSleep() })
                                    }
                                    .padding(start = 10.dp, top = 2.dp)
                            ) {
                                Text(timeStr, fontSize = 26.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium, color = textMain)
                                Text("$dateStr · ${toggleState.batteryPercent}%", fontSize = 12.sp, color = textSub, maxLines = 1)
                            }
                        } else
                        // Góc trên bên trái: Đồng hồ + Chế độ mạng (5G/4G/3G/Wi-Fi/Máy bay) + Pin + Biểu tượng nhỏ các chế độ đang bật!
                        Column(
                            modifier = Modifier
                                .weight(1f)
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
                                Text(timeStr, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                                when {
                                    toggleState.airplaneModeOn -> {
                                        Icon(Icons.Outlined.AirplanemodeActive, null, Modifier.size(12.dp), tint = textSub)
                                    }
                                    toggleState.wifiConnected -> {
                                        Icon(Icons.Outlined.Wifi, null, Modifier.size(12.dp), tint = textSub)
                                    }
                                    toggleState.mobileDataConnected -> {
                                        Text(
                                            text = toggleState.mobileNetworkType.ifBlank { "4G" },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = textSub,
                                            maxLines = 1
                                        )
                                    }
                                }
                                Text(
                                    text = "${if (toggleState.isCharging) "⚡" else ""}${toggleState.batteryPercent}%",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = when {
                                        toggleState.batteryPercent <= 15 -> alPalette.critical
                                        toggleState.isCharging -> alPalette.success
                                        else -> textMain
                                    }
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(dateStr, fontSize = 10.sp, color = textSub, maxLines = 1)
                                if (!toggleState.airplaneModeOn && toggleState.wifiConnected && toggleState.mobileDataConnected) {
                                    Text(
                                        text = toggleState.mobileNetworkType.ifBlank { "4G" },
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = textSub,
                                        maxLines = 1
                                    )
                                }
                                if (toggleState.bluetoothEnabled) {
                                    Icon(Icons.Outlined.Bluetooth, null, Modifier.size(12.dp), tint = textSub)
                                }
                                if (toggleState.locationEnabled) {
                                    Icon(Icons.Outlined.LocationOn, null, Modifier.size(12.dp), tint = textSub)
                                }
                                if (toggleState.hotspotEnabled) {
                                    Icon(Icons.Outlined.WifiTethering, null, Modifier.size(12.dp), tint = textSub)
                                }
                                if (toggleState.flashlightOn) {
                                    Icon(Icons.Outlined.FlashlightOn, null, Modifier.size(12.dp), tint = textSub)
                                }
                                if (toggleState.dndEnabled) {
                                    Icon(Icons.Outlined.DoNotDisturbOn, null, Modifier.size(12.dp), tint = textSub)
                                }
                                if (toggleState.powerSaveEnabled) {
                                    Icon(Icons.Outlined.BatterySaver, null, Modifier.size(12.dp), tint = textSub)
                                }
                                if (toggleState.ringerMode == android.media.AudioManager.RINGER_MODE_VIBRATE) {
                                    Icon(Icons.Outlined.Vibration, null, Modifier.size(12.dp), tint = textSub)
                                } else if (toggleState.ringerMode == android.media.AudioManager.RINGER_MODE_SILENT) {
                                    Icon(Icons.Outlined.VolumeOff, null, Modifier.size(12.dp), tint = textSub)
                                }
                                if (settings.coverAutoRotateEnabled) {
                                    Icon(Icons.Outlined.ScreenRotation, null, Modifier.size(12.dp), tint = textSub)
                                }
                            }
                        }

                        // Bảng nhanh, rồi 3 trang: ứng dụng, đa nhiệm, cài đặt
                        if (alPalette.layout != PixLayout.SCENE) Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (alPalette.layout == PixLayout.LIST) Color.Transparent else cardBg)
                                .padding(horizontal = 3.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            CoverNavBtn(Icons.Outlined.KeyboardArrowDown, "Bảng nhanh", false) {
                                topPullController.openQuick(PullChannel.QUICK_PANEL, expanded = true)
                            }
                            CoverNavBtn(Icons.Outlined.GridView, "Ứng dụng", pagerState.targetPage == 0) {
                                isCoverManageHiddenMode = false
                                smoothGoToCoverPage(0)
                            }
                            CoverNavBtn(Icons.Outlined.ViewCarousel, "Đa nhiệm", pagerState.targetPage == 1) {
                                isCoverManageHiddenMode = false
                                smoothGoToCoverPage(1)
                            }
                            CoverNavBtn(Icons.Outlined.Tune, "Cài đặt", pagerState.targetPage == 2) {
                                isCoverManageHiddenMode = false
                                smoothGoToCoverPage(2)
                            }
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
                                                .background(PixdeskColors.softAccent)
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
                                                        "Đang tải ${(updateState.downloadProgress * 100).toInt()}%"
                                                    updateState.downloadedReadyToInstall ->
                                                        "Đã tải xong, chạm để cài"
                                                    else ->
                                                        "Có bản mới ${topUpd?.tagName?.substringBefore(" ")}, chạm để cài"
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
                                                        val dexb = com.flipafk.hub.dexb.DexbEngineManager.get(context)
                                                        val extId = dexb.uiState.value.selectedDisplayId.takeIf { it > 0 }
                                                            ?: displayProfile.externalDisplayId
                                                        if (dexb.service != null && extId != null && extId > 0) {
                                                            dexb.toggleDesktop(extId) { msg ->
                                                                if (msg.isNotBlank()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                            }
                                                        } else {
                                                            showCoverTvCastDialog = true
                                                        }
                                                    }
                                                    .padding(horizontal = 7.dp, vertical = 2.5.dp)
                                            ) {
                                                Text("Mở DeX", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFF052E16))
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(Color(0xFF2F5368))
                                                    .clickable { showCoverTvCastDialog = true }
                                                    .padding(horizontal = 7.dp, vertical = 2.5.dp)
                                            ) {
                                                Text("DexB", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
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

                                    if (isCoverManageHiddenMode) {
                                        val coverHiddenCount = allApps.count { it.packageName in settings.hiddenPackages }
                                        val coverVisibleCount = allApps.size - coverHiddenCount
                                        val filteredCoverManage = remember(allApps, settings.hiddenPackages, coverHiddenFilter) {
                                            when (coverHiddenFilter) {
                                                "VISIBLE" -> allApps.filter { it.packageName !in settings.hiddenPackages }
                                                "HIDDEN" -> allApps.filter { it.packageName in settings.hiddenPackages }
                                                else -> allApps
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "Tắt/Mở ẩn app · Đã ẩn $coverHiddenCount",
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = textMain,
                                                    maxLines = 1,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    if (coverHiddenCount > 0) {
                                                        Box(
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .background(btnBg)
                                                                .clickable { updateSettings(settings.copy(hiddenPackages = emptySet())) }
                                                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                                        ) {
                                                            Text("Hiện hết", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = alPalette.accent)
                                                        }
                                                    }
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .background(alPalette.accent)
                                                            .clickable { isCoverManageHiddenMode = false }
                                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                                    ) {
                                                        Text("Xong", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = alPalette.accentInk)
                                                    }
                                                }
                                            }

                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp),
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                listOf(
                                                    Triple("ALL", "Tất cả", allApps.size),
                                                    Triple("VISIBLE", "Hiện", coverVisibleCount),
                                                    Triple("HIDDEN", "Đã ẩn", coverHiddenCount)
                                                ).forEach { (id, lbl, cnt) ->
                                                    val sel = coverHiddenFilter == id
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .background(if (sel) alPalette.accent else cardBg)
                                                            .clickable { coverHiddenFilter = id }
                                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                                    ) {
                                                        Text(
                                                            text = "$lbl ($cnt)",
                                                            fontSize = 9.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = if (sel) alPalette.accentInk else textMain
                                                        )
                                                    }
                                                }
                                            }

                                            LazyColumn(
                                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                                contentPadding = PaddingValues(bottom = 16.dp)
                                            ) {
                                                items(filteredCoverManage, key = { "cov_hid_${it.packageName}" }) { app ->
                                                    val isVisible = app.packageName !in settings.hiddenPackages
                                                    val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(14.dp))
                                                            .background(if (isVisible) cardBg else cardBg.copy(alpha = 0.55f))
                                                            .clickable {
                                                                val next = settings.hiddenPackages.toMutableSet()
                                                                if (!next.add(app.packageName)) next.remove(app.packageName)
                                                                updateSettings(settings.copy(hiddenPackages = next))
                                                            }
                                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        cachedImg?.let {
                                                            Image(
                                                                bitmap = it,
                                                                contentDescription = app.label,
                                                                contentScale = ContentScale.Fit,
                                                                alpha = if (isVisible) 1f else 0.45f,
                                                                modifier = Modifier.size(28.dp)
                                                            )
                                                        }
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = app.label,
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = if (isVisible) textMain else textSub,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = if (isVisible) "Đang hiện" else "Đã ẩn",
                                                                fontSize = 9.sp,
                                                                color = if (isVisible) alPalette.accent else textSub
                                                            )
                                                        }
                                                        Switch(
                                                            checked = isVisible,
                                                            onCheckedChange = {
                                                                val next = settings.hiddenPackages.toMutableSet()
                                                                if (!next.add(app.packageName)) next.remove(app.packageName)
                                                                updateSettings(settings.copy(hiddenPackages = next))
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                        val maxColsByWidth = ((maxWidth.value - 2f) / (iconSize.value + 10f)).toInt().coerceIn(3, 5)
                                        val effectiveCols = minOf(coverCols, maxColsByWidth)
                                        val rows = remember(allowedCoverApps, effectiveCols) { allowedCoverApps.chunked(effectiveCols) }
                                        LazyColumn(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            contentPadding = PaddingValues(top = 2.dp, bottom = listBottomPad)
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
                                                                .combinedClickable(
                                                                    onClick = { launchOnFlex(app) },
                                                                    onLongClick = {
                                                                        updateSettings(settings.copy(hiddenPackages = settings.hiddenPackages + app.packageName))
                                                                        Toast.makeText(
                                                                            context,
                                                                            "Đã ẩn '${app.label}' · Vào trang Cài đặt màn ngoài để hiện lại",
                                                                            Toast.LENGTH_SHORT
                                                                        ).show()
                                                                    }
                                                                )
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
                                                                color = appLabelColor,
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis,
                                                                textAlign = TextAlign.Center,
                                                                lineHeight = (labelSp.value + 2f).sp,
                                                                style = appLabelStyle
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
                                                    onClick = {
                                                        CoverSessionStore.closeSession(card.packageName)
                                                        if (card.packageName != "com.flipafk.hub") {
                                                            CoverTaskGuard.closeForegroundAppOnCoverAsync(
                                                                context = context,
                                                                coverDisplayId = targetCoverDisplayId,
                                                                packageNameHint = card.packageName,
                                                                forceStopImmediately = true,
                                                                onDone = { _, msg ->
                                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                                }
                                                            )
                                                        }
                                                    },
                                                    modifier = Modifier.align(Alignment.TopEnd).size(24.dp)
                                                ) {
                                                    Icon(Icons.Outlined.Close, "Đóng", Modifier.size(16.dp), tint = textSub)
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
                                    val closeAll = rememberCloseAllButton(wirelessAdbState.isConnected) {
                                        CoverTaskGuard.closeAllCoverAppsAsync(
                                            context = context,
                                            coverDisplayId = targetCoverDisplayId,
                                            adbConnected = wirelessAdbState.isConnected,
                                            onDone = { msg ->
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(cardBg)
                                            .clickable(onClick = closeAll.onClick)
                                            .padding(horizontal = 20.dp, vertical = 7.dp)
                                    ) {
                                        Text(closeAll.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                                    }
                                }
                            }

                            CoverTab.OVERVIEW -> CoverSettingsPage(
                                settings = settings,
                                palette = alPalette,
                                coverDisplayId = targetCoverDisplayId,
                                hasExternalDisplay = displayProfile.hasExternalDexDisplay,
                                coverServiceActive = sharedState.isCoverServiceActive,
                                accessibilityReady = toggleState.accessibilityReady,
                                isCurrentPage = pagerState.settledPage == page,
                                quickActions = quickActions,
                                appRepository = appRepository,
                                actions = CoverSettingsActions(
                                    update = ::updateSettings,
                                    openInnerScreen = onExpandToInnerScreen,
                                    stayOnCover = {
                                        onKeepOnCoverScreen()
                                        smoothGoToCoverPage(0)
                                    },
                                    openDex = { showCoverTvCastDialog = true },
                                    hideApps = {
                                        isCoverManageHiddenMode = true
                                        smoothGoToCoverPage(0)
                                    },
                                    setCoverService = { on ->
                                        startCoverService(if (on) CoverWorkspaceService.ACTION_START else CoverWorkspaceService.ACTION_STOP)
                                    },
                                    openWirelessAdb = { showCoverWirelessAdbDialog = true },
                                    toggleAccessibility = {
                                        if (toggleState.accessibilityReady && FlipControlAccessibilityService.disableServiceSelf()) {
                                            refreshTogglesAsync()
                                            Toast.makeText(context, "Đã tắt Trợ năng", Toast.LENGTH_SHORT).show()
                                        } else {
                                            quickActions.openAccessibilitySettings()
                                        }
                                    },
                                    rotationRestored = { onCoverRotationChanged(it.coverAutoRotateEnabled, it.coverRotationDegrees) },
                                    shutdown = {
                                        if (onShutdownPixdeskCompletely != null) {
                                            onShutdownPixdeskCompletely()
                                        } else {
                                            PixdeskPowerController.powerOffCompletely(
                                                context = context,
                                                activityToClose = context as? android.app.Activity,
                                                disableAccessibility = true
                                            )
                                        }
                                    }
                                )
                            )
                        }
                    }

                    // Dấu chấm báo vị trí trang nổi siêu mảnh sát mép đáy màn hình (không chiếm chiều cao, để icon tràn sát mép dưới!)
                    if (alPalette.layout == PixLayout.SCENE) Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(0f to alPalette.ink.copy(alpha = 0f), 0.35f to alPalette.ink))
                            .padding(top = 22.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)
                    ) {
                        CoverNavBtn(Icons.Outlined.KeyboardArrowDown, "Bảng nhanh", false) {
                            topPullController.openQuick(PullChannel.QUICK_PANEL, expanded = true)
                        }
                        listOf(
                            Icons.Outlined.GridView to "Ứng dụng",
                            Icons.Outlined.ViewCarousel to "Đa nhiệm",
                            Icons.Outlined.Tune to "Cài đặt"
                        ).forEachIndexed { index, (icon, label) ->
                            CoverNavBtn(icon, label, pagerState.targetPage == index) {
                                isCoverManageHiddenMode = false
                                smoothGoToCoverPage(index)
                            }
                        }
                    } else Row(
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
                                    .background(if (selected) alPalette.accent else textSub.copy(alpha = 0.45f))
                            )
                        }
                    }
                    }
                }

                // BẢNG CÔNG CỤ CHỌN NHANH TRƯỢT DỌC ONE UI 9 LIQUID GLASS (KÉO TỪ CẠNH TRÊN XUỐNG 2 NẤC — V1.1.2!)
                OneUi9QuickPanelSheet(
                    controller = topPullController,
                    displayProfile = displayProfile,
                    targetCoverDisplayId = targetCoverDisplayId,
                    appRepository = appRepository,
                    quickActions = quickActions,
                    onUpdateSettings = { updateSettings(it) },
                    onOpenAlilyAi = { liveVoice ->
                        launchAlilyInLiveVoice = liveVoice
                        isCoverLilyAiOpen = true
                    },
                    onOpenDrivingMode = { isCoverDrivingModeOpen = true },
                    onOpenMusicPlayer = { isCoverMusicPlayerOpen = true },
                    onLaunchDex = {
                        val dexb = com.flipafk.hub.dexb.DexbEngineManager.get(context)
                        val extId = dexb.uiState.value.selectedDisplayId.takeIf { it > 0 }
                            ?: displayProfile.externalDisplayId
                        if (dexb.service != null && extId != null && extId > 0) {
                            dexb.toggleDesktop(extId) { msg ->
                                if (msg.isNotBlank()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            showCoverTvCastDialog = true
                        }
                    },
                    onOpenTvCast = { showCoverTvCastDialog = true },
                    onOpenWirelessAdb = { showCoverWirelessAdbDialog = true },
                    onOpenCoverSettingsTab = { smoothGoToCoverPage(coverTabs.indexOf(CoverTab.OVERVIEW).coerceAtLeast(0)) }
                )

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

            // Giao diện DexB 1.6 toàn màn hình đã thay thế hoàn toàn CoverTvCastDialog & TouchpadModeOverlay ở nhánh trên!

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
private fun CoverNavBtn(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalPixPalette.current ?: AppllamaTheme.White
    val flat = palette.layout == PixLayout.LIST
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .then(if (selected && !flat) Modifier.background(palette.softAccent) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val tint = when {
            selected && !flat -> palette.softAccentInk
            selected -> palette.accent
            flat -> palette.labelTertiary
            else -> palette.labelPrimary
        }
        Icon(icon, label, Modifier.size(20.dp), tint = tint)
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
