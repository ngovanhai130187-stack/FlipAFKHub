package com.flipafk.hub.ui.cover

import android.content.Intent
import android.os.Build
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.flipafk.hub.data.*
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskUiStyle
import com.flipafk.hub.model.PixdeskWallpaperPreset
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.TouchpadModeOverlay
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import com.flipafk.hub.ui.pixdesk.PixdeskBackdrop
import com.flipafk.hub.ui.pixdesk.PixdeskColors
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
    onAppLaunched: () -> Unit = {},
    onCloseCoverMode: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // Đồng bộ cài đặt thời gian thực xuyên suốt Màn trong ↔ Màn ngoài (nạp đồng bộ ngay khung hình đầu chống nháy)!
    remember(appRepository) { appRepository.loadPixdeskSettings() }
    val settings by AppRepository.settingsFlow.collectAsState()
    val toggleState by QuickActionsController.stateFlow.collectAsState()
    val isFloatingKbOn by FlipControlAccessibilityService.floatingKeyboardActiveFlow.collectAsState()
    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var isCoverDexTouchpadOpen by remember { mutableStateOf(false) }

    val sharedState by CoverSessionStore.state.collectAsState()
    val mediaSnapshot by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()
    val updateState by PixdeskAutoUpdater.state.collectAsState()

    // Tự động chuyển màn ngoài sang Bàn di chuột S24 Ultra sau 5 giây CHỈ KHI đang kết nối màn rời/TV DeX!
    LaunchedEffect(displayProfile.hasExternalDexDisplay, settings.turnOffPhoneScreenOnDex, settings.coverAsTouchpadOnDex) {
        if (displayProfile.hasExternalDexDisplay && settings.turnOffPhoneScreenOnDex && settings.coverAsTouchpadOnDex) {
            if (!isCoverDexTouchpadOpen) {
                delay(5000L)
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
    val isDark = if (isAppllama) alPalette.isDark else settings.wallpaperPreset.isDark
    val cardBg = if (isAppllama) alPalette.lensCard.copy(alpha = 0.92f) else PixdeskColors.cardSurface(isDark)
    val btnBg = if (isAppllama) alPalette.surfaceRaised else PixdeskColors.softButtonSurface(isDark)
    val textMain = if (isAppllama) alPalette.labelPrimary else PixdeskColors.primaryText(isDark)
    val textSub = if (isAppllama) alPalette.labelSecondary else PixdeskColors.secondaryText(isDark)

    fun refreshTogglesAsync() {
        quickActions.refreshNowAsync()
    }

    fun updateSettings(next: PixdeskSettings) {
        appRepository.savePixdeskSettings(next)
        FlipControlAccessibilityService.syncCoverConfig()
        onCoverRotationChanged(next.coverAutoRotateEnabled, next.coverRotationDegrees)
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
                delay(15_000L)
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
    val coverExtraBottomPad = when (settings.coverLayoutMode) {
        "safe_4_3" -> 42.dp
        "natural" -> 12.dp
        else -> 4.dp
    }
    val coverExtraHorizPad = when (settings.coverLayoutMode) {
        "safe_4_3" -> 10.dp
        "natural" -> 4.dp
        else -> 0.dp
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
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isDark) Color(0xFF141414) else Color(0xFFF5F5F5)),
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
                    pointerScale = settings.pointerSize.scale,
                    initialSensitivity = settings.touchSensitivity,
                    onSensitivityChanged = { updateSettings(settings.copy(touchSensitivity = it)) },
                    onOpenPermissionWizard = { quickActions.openAccessibilitySettings() },
                    onCursorMove = { x, y -> CoverWorkspaceService.activeDexPresentation?.updateCursorPosition(x, y) },
                    onCursorClick = { CoverWorkspaceService.activeDexPresentation?.dispatchLeftClick() == true },
                    onCursorDoubleClick = { CoverWorkspaceService.activeDexPresentation?.dispatchDoubleClick() == true },
                    onCursorRightClick = { CoverWorkspaceService.activeDexPresentation?.dispatchRightClickContextMenu() == true },
                    onCursorScroll = { dx, dy -> CoverWorkspaceService.activeDexPresentation?.dispatchScroll(dx, dy) == true },
                    onCursorDragHold = { active -> CoverWorkspaceService.activeDexPresentation?.setDragHold(active) == true },
                    onShowDesktopDex = {
                        CoverWorkspaceService.activeDexPresentation?.showDesktopFromTouchpad()
                        onLaunchExternalDex()
                    },
                    onToggleDexStartMenu = { CoverWorkspaceService.activeDexPresentation?.toggleStartMenuFromTouchpad() },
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
                        .then(if (normalizedRot == 0) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier.padding(6.dp))
                        .padding(start = coverExtraHorizPad, end = coverExtraHorizPad, bottom = coverExtraBottomPad)
                ) {
                    // 1. THANH TRẠNG THÁI + NÚT CHUYỂN MÀN TRONG RÕ RÀNG + 4 TAB ĐIỀU HƯỚNG (NHẤP 2 LẦN VÀO GIỜ ĐỂ TẮT MÀN!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(cardBg)
                                .pointerInput(settings.doubleTapToSleepEnabled) {
                                    detectTapGestures(onDoubleTap = { triggerDoubleTapSleep() })
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(timeStr, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = textMain)
                                Text(dateStr, fontSize = 8.5.sp, color = textSub, maxLines = 1)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${toggleState.batteryPercent}%",
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (toggleState.batteryPercent <= 15) Color(0xFFDC2626) else textMain
                                )
                                Text("${toggleState.batteryTempC.toInt()}°C", fontSize = 8.5.sp, color = textSub)
                            }
                        }

                        // Nút chuyển thẳng từ Màn ngoài -> Màn trong cố định rõ ràng ở mọi trang!
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(PixdeskColors.ActiveGlowBrush)
                                .clickable { onExpandToInnerScreen() }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Outlined.OpenInFull, null, Modifier.size(13.dp), tint = Color(0xFF111827))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Màn trong",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF111827),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // 4 nút tab gọn khớp 100% với HorizontalPager vuốt ngang
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(cardBg)
                                .padding(horizontal = 3.dp, vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            CoverNavBtn(Icons.Outlined.GridView, pagerState.targetPage == 0, isDark) { smoothGoToCoverPage(0) }
                            CoverNavBtn(Icons.Outlined.Tune, pagerState.targetPage == 1, isDark) { smoothGoToCoverPage(1) }
                            CoverNavBtn(Icons.Outlined.ViewCarousel, pagerState.targetPage == 2, isDark) { smoothGoToCoverPage(2) }
                            CoverNavBtn(Icons.Outlined.Home, pagerState.targetPage == 3, isDark) { smoothGoToCoverPage(3) }
                        }
                    }

                    // 2. NỘI DUNG 4 TRANG VUỐT LƯỚT NGANG MƯỢT MÀ 120HZ (beyondViewportPageCount = 0 giảm tải CPU/nhiệt!)
                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 0,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) { page ->
                        when (coverTabs[page]) {
                            // TRANG 0 (MẶC ĐỊNH KHI BẬT MÀN NGOÀI): LƯỚI ỨNG DỤNG ICON TRONG SUỐT + TÙY CHỈNH SIZE!
                            CoverTab.APPS -> {
                                val filtered = remember(allowedCoverApps, searchQuery) {
                                    if (searchQuery.isBlank()) allowedCoverApps
                                    else allowedCoverApps.filter { it.label.contains(searchQuery, ignoreCase = true) }
                                }
                                val iconSize = (42f * (settings.iconScalePercent / 100f)).coerceIn(22f, 70f).dp
                                val coverCols = settings.coverGridColumns.coerceIn(3, 5)
                                val labelShadow = if (isDark) Shadow(Color(0xD8000000), Offset(0f, 1.5f), 4f) else Shadow(Color(0x99FFFFFF), Offset(0f, 1f), 3f)

                                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(34.dp)
                                                .clip(RoundedCornerShape(17.dp))
                                                .background(cardBg)
                                                .padding(horizontal = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Outlined.Search, null, Modifier.size(14.dp), tint = textSub)
                                            Spacer(Modifier.width(5.dp))
                                            Box(modifier = Modifier.weight(1f)) {
                                                if (searchQuery.isEmpty()) Text("Tìm ${filtered.size} app...", fontSize = 10.5.sp, color = textSub)
                                                BasicTextField(
                                                    value = searchQuery,
                                                    onValueChange = { searchQuery = it },
                                                    singleLine = true,
                                                    textStyle = TextStyle(color = textMain, fontSize = 11.sp),
                                                    cursorBrush = SolidColor(textMain),
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                            if (searchQuery.isNotEmpty()) {
                                                IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(20.dp)) {
                                                    Icon(Icons.Outlined.Close, null, Modifier.size(13.dp), tint = textSub)
                                                }
                                            }
                                        }

                                        // Nút tăng/giảm size icon trong suốt & đổi số cột trực tiếp ngay tại màn hình ứng dụng!
                                        Row(
                                            modifier = Modifier
                                                .height(34.dp)
                                                .clip(RoundedCornerShape(17.dp))
                                                .background(cardBg)
                                                .padding(horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            MiniStepCircle("−", btnBg, textMain) {
                                                val nextIcon = (settings.iconScalePercent - 10).coerceIn(50, 160)
                                                updateSettings(settings.copy(iconScalePercent = nextIcon))
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(btnBg)
                                                    .clickable {
                                                        val nextCols = if (coverCols >= 5) 3 else coverCols + 1
                                                        updateSettings(settings.copy(coverGridColumns = nextCols))
                                                    }
                                                    .padding(horizontal = 5.dp, vertical = 3.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text("${coverCols}c", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = textMain)
                                            }
                                            MiniStepCircle("+", btnBg, textMain) {
                                                val nextIcon = (settings.iconScalePercent + 10).coerceIn(50, 160)
                                                updateSettings(settings.copy(iconScalePercent = nextIcon))
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(6.dp))

                                    val rows = remember(filtered, coverCols) { filtered.chunked(coverCols) }
                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        contentPadding = PaddingValues(bottom = 14.dp)
                                    ) {
                                        items(rows.size, key = { "covrow_${coverCols}_$it" }) { idx ->
                                            val rowApps = rows[idx]
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                rowApps.forEach { app ->
                                                    val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                                    Column(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .clip(RoundedCornerShape(15.dp))
                                                            .background(Color.Transparent)
                                                            .clickable { launchOnFlex(app) }
                                                            .padding(vertical = 4.dp, horizontal = 2.dp),
                                                        horizontalAlignment = Alignment.CenterHorizontally
                                                    ) {
                                                        cachedImg?.let {
                                                            Image(
                                                                bitmap = it,
                                                                contentDescription = app.label,
                                                                modifier = Modifier.size(iconSize)
                                                            )
                                                        }
                                                        Spacer(Modifier.height(3.dp))
                                                        Text(
                                                            text = app.label,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = textMain,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            textAlign = TextAlign.Center,
                                                            style = TextStyle(shadow = labelShadow)
                                                        )
                                                    }
                                                }
                                                repeat(coverCols - rowApps.size) { Spacer(Modifier.weight(1f)) }
                                            }
                                        }
                                    }
                                }
                            }

                            // TRANG 1: BẢNG ĐIỀU KHIỂN NHANH (BẬT/TẮT TRỰC TIẾP + TỰ XOAY CHỦ ĐỘNG 4 CHIỀU + CHỈNH CỠ APP)
                            CoverTab.CONTROLS -> {
                                val activeCoverDispId = displayProfile.coverDisplayId ?: if (displayProfile.isCompactCover) displayProfile.displayId else null
                                val quickTiles = listOf(
                                    CoverQuickTile(
                                        Icons.Outlined.Wifi, "Wi-Fi", toggleState.wifiConnected,
                                        { quickActions.toggleWifiDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openWifiDetail() }
                                    ),
                                    CoverQuickTile(
                                        Icons.Outlined.Bluetooth, "Bluetooth", toggleState.bluetoothEnabled,
                                        { quickActions.toggleBluetoothDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openBluetoothDetail() }
                                    ),
                                    CoverQuickTile(
                                        Icons.Outlined.SwapVert, "Dữ liệu", toggleState.mobileDataConnected,
                                        { quickActions.toggleMobileDataDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openMobileDataDetail() }
                                    ),
                                    CoverQuickTile(
                                        Icons.Outlined.WifiTethering, "Điểm phát", toggleState.hotspotEnabled,
                                        { quickActions.toggleHotspotDirect(onRefreshed = ::refreshTogglesAsync) },
                                        { quickActions.openHotspotDetail() }
                                    ),
                                    CoverQuickTile(
                                        if (toggleState.flashlightOn) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
                                        "Đèn pin", toggleState.flashlightOn, { quickActions.toggleFlashlight(); refreshTogglesAsync() }
                                    ),
                                    // BẬT/TẮT TỰ XOAY CHỦ ĐỘNG: không cần chọn góc độ, bật lên xoay máy hướng nào màn tự xoay hướng đó!
                                    CoverQuickTile(
                                        if (settings.coverAutoRotateEnabled) Icons.Outlined.ScreenRotation else Icons.Outlined.ScreenLockRotation,
                                        if (settings.coverAutoRotateEnabled) "Tự xoay: BẬT" else "Tự xoay: TẮT",
                                        settings.coverAutoRotateEnabled,
                                        {
                                            val nextAuto = !settings.coverAutoRotateEnabled
                                            updateSettings(settings.copy(coverAutoRotateEnabled = nextAuto, coverRotationDegrees = 0))
                                            quickActions.setAutoRotateDirect(nextAuto)
                                            refreshTogglesAsync()
                                            Toast.makeText(
                                                context,
                                                if (nextAuto) "Đã BẬT tự xoay — xoay hướng nào màn hình chủ động xoay theo" else "Đã TẮT tự xoay màn hình",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    ),
                                    CoverQuickTile(
                                        Icons.Outlined.DoNotDisturbOn, "K.làm phiền", toggleState.dndEnabled,
                                        { quickActions.toggleDnd(); refreshTogglesAsync() },
                                        { quickActions.openDndPolicySettings() }
                                    ),
                                    CoverQuickTile(
                                        Icons.Outlined.PowerSettingsNew, "Tắt màn", false,
                                        { triggerDoubleTapSleep() }
                                    )
                                )

                                LazyColumn(
                                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(bottom = 14.dp)
                                ) {
                                    // Thẻ Media thu gọn
                                    item(key = "cover_media") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(22.dp))
                                                .background(cardBg)
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(mediaSnapshot.title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(mediaSnapshot.outputLabel, fontSize = 9.sp, color = textSub)
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                IconButton(onClick = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }, modifier = Modifier.size(30.dp)) {
                                                    Icon(Icons.Outlined.SkipPrevious, null, Modifier.size(18.dp), tint = textMain)
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .size(36.dp)
                                                        .clip(CircleShape)
                                                        .background(PixdeskColors.ActiveGlowBrush)
                                                        .clickable { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(if (mediaSnapshot.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, null, Modifier.size(20.dp), tint = Color(0xFF111827))
                                                }
                                                IconButton(onClick = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_NEXT) }, modifier = Modifier.size(30.dp)) {
                                                    Icon(Icons.Outlined.SkipNext, null, Modifier.size(18.dp), tint = textMain)
                                                }
                                            }
                                        }
                                    }

                                    // Lưới 8 phím nhanh 4 cột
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
                                                            Text(t.label, fontSize = 9.sp, color = textMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Thanh thay đổi giao diện màn ngoài + kích cỡ bàn phím + tác vụ + độ nhạy chạm (hoạt động TỨC THÌ!)
                                    item(key = "cover_quick_tune") {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(22.dp))
                                                .background(cardBg)
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            // 1. Thanh kéo Thay đổi kích thước App & Giao diện màn ngoài (65% - 125%)
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Cỡ app & màn ngoài: ${settings.coverUiScalePercent}%", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    MiniStepCircle("−", btnBg, textMain) {
                                                        val v = (settings.coverUiScalePercent - 5).coerceIn(65, 125)
                                                        updateSettings(settings.copy(coverUiScalePercent = v))
                                                        activeCoverDispId?.let { cId ->
                                                            WirelessAdbEngine.applyDisplayDensityAsync(cId, (306 * v / 100))
                                                        }
                                                    }
                                                    MiniStepCircle("+", btnBg, textMain) {
                                                        val v = (settings.coverUiScalePercent + 5).coerceIn(65, 125)
                                                        updateSettings(settings.copy(coverUiScalePercent = v))
                                                        activeCoverDispId?.let { cId ->
                                                            WirelessAdbEngine.applyDisplayDensityAsync(cId, (306 * v / 100))
                                                        }
                                                    }
                                                    CoverPillBtn("Gốc", false, btnBg, textMain) {
                                                        updateSettings(settings.copy(coverUiScalePercent = 85, iconScalePercent = 100, coverGridColumns = 4))
                                                        activeCoverDispId?.let { cId -> WirelessAdbEngine.applyDisplayDensityAsync(cId, null) }
                                                    }
                                                }
                                            }
                                            Slider(
                                                value = settings.coverUiScalePercent.toFloat(),
                                                onValueChange = {
                                                    val v = it.toInt().coerceIn(65, 125)
                                                    updateSettings(settings.copy(coverUiScalePercent = v))
                                                },
                                                onValueChangeFinished = {
                                                    activeCoverDispId?.let { cId ->
                                                        WirelessAdbEngine.applyDisplayDensityAsync(cId, (306 * settings.coverUiScalePercent / 100))
                                                    }
                                                },
                                                valueRange = 65f..125f,
                                                modifier = Modifier.fillMaxWidth().height(24.dp)
                                            )

                                            // 1.5. Cỡ biểu tượng trong suốt (50% - 160%) + Số cột lưới app (3 / 4 / 5 cột)
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Cỡ icon trong suốt: ${settings.iconScalePercent}%", fontSize = 11.sp, color = textMain)
                                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    listOf(3, 4, 5).forEach { cols ->
                                                        CoverPillBtn("${cols} cột", settings.coverGridColumns == cols, btnBg, textMain) {
                                                            updateSettings(settings.copy(coverGridColumns = cols))
                                                        }
                                                    }
                                                }
                                            }
                                            Slider(
                                                value = settings.iconScalePercent.toFloat(),
                                                onValueChange = {
                                                    updateSettings(settings.copy(iconScalePercent = it.toInt().coerceIn(50, 160)))
                                                },
                                                valueRange = 50f..160f,
                                                modifier = Modifier.fillMaxWidth().height(24.dp)
                                            )

                                            // 2. Chọn Khung hình & Style giao diện màn ngoài (Tràn Flex / Tránh Camera / Chuẩn One UI / Đổi Style)
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                CoverPillBtn("Tràn Flex", settings.coverLayoutMode == "fit_full", btnBg, textMain, Modifier.weight(1f)) {
                                                    updateSettings(settings.copy(coverLayoutMode = "fit_full"))
                                                }
                                                CoverPillBtn("Tránh Cam", settings.coverLayoutMode == "safe_4_3", btnBg, textMain, Modifier.weight(1f)) {
                                                    updateSettings(settings.copy(coverLayoutMode = "safe_4_3"))
                                                }
                                                CoverPillBtn("Đổi Style", false, btnBg, textMain, Modifier.weight(1f)) {
                                                    val nextStyle = settings.uiStyle.next()
                                                    val nextWp = when (nextStyle) {
                                                        PixdeskUiStyle.APPLLAMA_DARK -> PixdeskWallpaperPreset.S24_ULTRA_TITANIUM
                                                        PixdeskUiStyle.APPLLAMA_LIGHT -> PixdeskWallpaperPreset.APPLLAMA_LIGHT
                                                        PixdeskUiStyle.PASTEL_CLASSIC -> PixdeskWallpaperPreset.PASTEL_SKY_CREAM
                                                    }
                                                    updateSettings(settings.copy(uiStyle = nextStyle, wallpaperPreset = nextWp, customWallpaperUri = null))
                                                }
                                            }

                                            // 3. Thanh kéo Tăng/Giảm Kích cỡ bàn phím (20% - 55%) + chuyển ngôn ngữ EN/VI Telex + nút Mở Bàn phím ⌨
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Bàn phím: ${settings.keyboardHeightPercent}%", fontSize = 11.sp, color = textMain)
                                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    CoverPillBtn(
                                                        if (settings.keyboardVietnameseTelex) "VI Telex" else "EN",
                                                        settings.keyboardVietnameseTelex,
                                                        btnBg,
                                                        textMain
                                                    ) {
                                                        updateSettings(settings.copy(keyboardVietnameseTelex = !settings.keyboardVietnameseTelex))
                                                    }
                                                    CoverPillBtn("Phím ⌨", isFloatingKbOn, btnBg, textMain) {
                                                        if (!FlipControlAccessibilityService.toggleFloatingKeyboard(targetCoverDisplayId)) {
                                                            Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để dùng Bàn phím ảo EN/VI Telex", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                }
                                            }
                                            Slider(
                                                value = settings.keyboardHeightPercent.toFloat(),
                                                onValueChange = {
                                                    updateSettings(settings.copy(keyboardHeightPercent = it.toInt().coerceIn(20, 55)))
                                                },
                                                valueRange = 20f..55f,
                                                modifier = Modifier.fillMaxWidth().height(24.dp)
                                            )

                                            // 4. Thanh kéo Kích cỡ tác vụ & Thanh điều hướng (70% - 140%) + nút bật Thanh điều hướng
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Cỡ tác vụ & điều hướng: ${settings.taskScalePercent}%", fontSize = 11.sp, color = textMain)
                                                CoverPillBtn(if (settings.virtualNavBarEnabled) "Đ.hướng: BẬT" else "Đ.hướng: TẮT", settings.virtualNavBarEnabled, btnBg, textMain) {
                                                    updateSettings(settings.copy(virtualNavBarEnabled = !settings.virtualNavBarEnabled))
                                                }
                                            }
                                            Slider(
                                                value = settings.taskScalePercent.toFloat(),
                                                onValueChange = {
                                                    updateSettings(settings.copy(taskScalePercent = it.toInt().coerceIn(70, 140)))
                                                },
                                                valueRange = 70f..140f,
                                                modifier = Modifier.fillMaxWidth().height(24.dp)
                                            )

                                            // 5. Thanh kéo Độ nhạy chạm / Chuột (0.6x - 3.0x)
                                            Text("Độ nhạy chạm / chuột: ${"%.2f".format(settings.touchSensitivity)}x", fontSize = 11.sp, color = textMain)
                                            Slider(
                                                value = settings.touchSensitivity,
                                                onValueChange = {
                                                    updateSettings(settings.copy(touchSensitivity = it.coerceIn(0.6f, 3.0f)))
                                                },
                                                valueRange = 0.6f..3.0f,
                                                modifier = Modifier.fillMaxWidth().height(24.dp)
                                            )

                                            // 6. Thanh chỉnh Độ sáng & Âm lượng Media
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Outlined.Brightness6, null, Modifier.size(16.dp), tint = textMain)
                                                Slider(
                                                    value = toggleState.systemBrightnessFraction,
                                                    onValueChange = { quickActions.setSystemBrightnessFraction(it) },
                                                    valueRange = 0.02f..1f,
                                                    modifier = Modifier.weight(1f).height(24.dp).padding(horizontal = 6.dp)
                                                )
                                                Text("${(toggleState.systemBrightnessFraction * 100).toInt()}%", fontSize = 10.sp, color = textSub)
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Outlined.VolumeUp, null, Modifier.size(16.dp), tint = textMain)
                                                Slider(
                                                    value = toggleState.mediaVolumeFraction,
                                                    onValueChange = { quickActions.setMediaVolumeFraction(it) },
                                                    modifier = Modifier.weight(1f).height(24.dp).padding(horizontal = 6.dp)
                                                )
                                                Text("${(toggleState.mediaVolumeFraction * 100).toInt()}%", fontSize = 10.sp, color = textSub)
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
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(Color(0xFF111827))
                                                    .clickable {
                                                        scope.launch {
                                                            PixdeskAutoUpdater.downloadAndInstallUpdate(
                                                                context = context,
                                                                info = upd,
                                                                targetDisplayId = targetCoverDisplayId
                                                            )
                                                        }
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                                            ) {
                                                Text("Tải & Cài đặt ngay trên màn ngoài", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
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
                                        CoverSwitchLine("Thay mặc định Good Lock", settings.replaceSamsungCoverHome, textMain) {
                                            updateSettings(settings.copy(replaceSamsungCoverHome = it))
                                        }
                                        CoverSwitchLine("Tự xoay chủ động theo hướng máy", settings.coverAutoRotateEnabled, textMain) {
                                            updateSettings(settings.copy(coverAutoRotateEnabled = it, coverRotationDegrees = 0))
                                            quickActions.setAutoRotateDirect(it)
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
                                                false, btnBg, textMain, Modifier.weight(1f)
                                            ) { onLaunchExternalDex() }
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
                                            CoverPillBtn("Trợ năng", false, btnBg, textMain, Modifier.weight(1f)) {
                                                quickActions.openAccessibilitySettings()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Dấu chấm báo vị trí trang vuốt ngang siêu gọn ở mép dưới
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        repeat(coverTabs.size) { idx ->
                            val selected = pagerState.currentPage == idx
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 3.dp)
                                    .width(if (selected) 16.dp else 5.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) Color(0xFF3B82F6) else textSub.copy(alpha = 0.35f))
                            )
                        }
                    }
                }
            }
            }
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
        modifier = Modifier.size(26.dp).clip(CircleShape).background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = fg)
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
