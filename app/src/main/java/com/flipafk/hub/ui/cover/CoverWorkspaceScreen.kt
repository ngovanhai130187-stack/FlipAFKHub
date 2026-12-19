package com.flipafk.hub.ui.cover

import android.content.Intent
import android.os.Build
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.flipafk.hub.R
import com.flipafk.hub.data.*
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.InnerScreenSnapshot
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
    val scope = rememberCoroutineScope()

    // Đồng bộ cài đặt thời gian thực xuyên suốt Màn trong ↔ Màn ngoài (nạp đồng bộ ngay khung hình đầu chống nháy)!
    remember(appRepository) { appRepository.loadPixdeskSettings() }
    val settings by AppRepository.settingsFlow.collectAsState()
    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var toggleState by remember { mutableStateOf(QuickActionsController.lastKnownState) }
    var searchQuery by remember { mutableStateOf("") }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var innerSnapshot by remember { mutableStateOf(InnerScreenSnapshot()) }
    var isScanningInner by remember { mutableStateOf(false) }
    var virtualTouchMarker by remember { mutableStateOf<Offset?>(null) }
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

    fun scanInnerScreenNow(showToast: Boolean) {
        if (!FlipControlAccessibilityService.isEnabled) {
            if (showToast) {
                Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để quét màn hình trong", Toast.LENGTH_LONG).show()
            }
            innerSnapshot = FlipControlAccessibilityService.readInnerScreenSnapshot()
            return
        }
        isScanningInner = true
        FlipControlAccessibilityService.captureInnerScreenWithPreview { snap ->
            innerSnapshot = snap
            isScanningInner = false
            if (showToast && snap.statusHint.isNotBlank()) {
                Toast.makeText(context, snap.statusHint, Toast.LENGTH_SHORT).show()
            }
        }
    }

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
        if (tab == CoverTab.VIRTUAL_INNER) {
            scanInnerScreenNow(showToast = false)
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
        scope.launch {
            toggleState = quickActions.readStateAsync()
            delay(900L)
            toggleState = quickActions.readStateAsync()
        }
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

    LaunchedEffect(Unit) {
        onCoverRotationChanged(settings.coverAutoRotateEnabled, settings.coverRotationDegrees)
        allApps = appRepository.loadInstalledApps()
        launch { PixdeskAutoUpdater.checkForUpdates(force = false) }
        while (true) {
            toggleState = quickActions.readStateAsync()
            nowMillis = System.currentTimeMillis()
            delay(12_000L)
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
    val scaledDensity = remember(baseDensity, settings.uiScalePercent) {
        val factor = (settings.uiScalePercent / 100f).coerceIn(0.72f, 1.15f)
        Density(density = baseDensity.density * factor, fontScale = baseDensity.fontScale)
    }

    val timeStr = remember(nowMillis) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis)) }
    val dateStr = remember(nowMillis) { formatCoverViDate(nowMillis) }

    // Lớp xoay dự phòng chuẩn xác 0° / 90° / 180° / 270° khi One UI khóa hướng Flex Window!
    val normalizedRot = ((fallbackRotationDegrees % 360) + 360) % 360
    val rotationModifier = if (normalizedRot == 0) {
        Modifier.fillMaxSize()
    } else if (normalizedRot == 180) {
        Modifier.fillMaxSize().graphicsLayer { rotationZ = 180f }
    } else {
        Modifier
            .fillMaxSize()
            .layout { measurable, constraints ->
                val swapped = Constraints(
                    minWidth = constraints.minHeight,
                    maxWidth = constraints.maxHeight,
                    minHeight = constraints.minWidth,
                    maxHeight = constraints.maxWidth
                )
                val placeable = measurable.measure(swapped)
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val xOff = (constraints.maxWidth - placeable.width) / 2
                    val yOff = (constraints.maxHeight - placeable.height) / 2
                    placeable.place(xOff, yOff)
                }
            }
            .graphicsLayer { rotationZ = normalizedRot.toFloat() }
    }

    CompositionLocalProvider(LocalDensity provides scaledDensity) {
        Box(modifier = rotationModifier) {
            if (isCoverDexTouchpadOpen && displayProfile.hasExternalDexDisplay) {
                TouchpadModeOverlay(
                    connectedTargetName = displayProfile.externalDisplayName ?: "Màn hình rời DeX",
                    targetMouseDisplayId = displayProfile.externalDisplayId ?: android.view.Display.DEFAULT_DISPLAY,
                    pointerScale = settings.pointerSize.scale,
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
                        .padding(bottom = if (displayProfile.isCompactCover) 6.dp else 4.dp)
                ) {
                    // 1. THANH TRẠNG THÁI & ĐIỀU HƯỚNG GỌN ĐẸP (NHẤP 2 LẦN VÀO GIỜ ĐỂ TẮT MÀN HÌNH!)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardBg)
                                .pointerInput(settings.doubleTapToSleepEnabled) {
                                    detectTapGestures(onDoubleTap = { triggerDoubleTapSleep() })
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(timeStr, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = textMain)
                                Text(dateStr, fontSize = 9.sp, color = textSub, maxLines = 1)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    text = "${toggleState.batteryPercent}%",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (toggleState.batteryPercent <= 15) Color(0xFFDC2626) else textMain
                                )
                                Text("${toggleState.batteryTempC.toInt()}°C", fontSize = 9.sp, color = textSub)
                                if (settings.doubleTapToSleepEnabled) {
                                    Text("2× tắt", fontSize = 8.sp, color = Color(0xFF059669))
                                }
                            }
                        }

                        // 5 nút tab gọn khớp 100% với HorizontalPager vuốt ngang (dùng targetPage phản hồi tức thì 120Hz!)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(22.dp))
                                .background(cardBg)
                                .padding(horizontal = 4.dp, vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            CoverNavBtn(Icons.Outlined.GridView, pagerState.targetPage == 0, isDark) { smoothGoToCoverPage(0) }
                            CoverNavBtn(Icons.Outlined.Tune, pagerState.targetPage == 1, isDark) { smoothGoToCoverPage(1) }
                            CoverNavBtn(Icons.Outlined.PhoneAndroid, pagerState.targetPage == 2, isDark) { smoothGoToCoverPage(2) }
                            CoverNavBtn(Icons.Outlined.ViewCarousel, pagerState.targetPage == 3, isDark) { smoothGoToCoverPage(3) }
                            CoverNavBtn(Icons.Outlined.Home, pagerState.targetPage == 4, isDark) { smoothGoToCoverPage(4) }
                        }
                    }

                    // 2. NỘI DUNG 5 TRANG VUỐT LƯỚT NGANG MƯỢT MÀ 120HZ (HorizontalPager)
                    // (Không gắn double-tap toàn trang để tránh chạm nhanh vào nút bị tắt màn hình nhầm!)
                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = 2,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) { page ->
                        when (coverTabs[page]) {
                            // TRANG 0 (MẶC ĐỊNH KHI GẬP MÁY): LƯỚI ỨNG DỤNG MÀN NGOÀI SIÊU GỌN ĐẸP!
                            CoverTab.APPS -> {
                                val filtered = remember(allowedCoverApps, searchQuery) {
                                    if (searchQuery.isBlank()) allowedCoverApps
                                    else allowedCoverApps.filter { it.label.contains(searchQuery, ignoreCase = true) }
                                }
                                val iconSize = (42f * (settings.iconScalePercent / 100f)).dp

                                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(17.dp))
                                            .background(cardBg)
                                            .padding(horizontal = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Outlined.Search, null, Modifier.size(15.dp), tint = textSub)
                                        Spacer(Modifier.width(6.dp))
                                        Box(modifier = Modifier.weight(1f)) {
                                            if (searchQuery.isEmpty()) Text("Tìm nhanh trong ${filtered.size} ứng dụng...", fontSize = 11.sp, color = textSub)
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
                                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(22.dp)) {
                                                Icon(Icons.Outlined.Close, null, Modifier.size(13.dp), tint = textSub)
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(6.dp))

                                    val rows = remember(filtered) { filtered.chunked(4) }
                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        contentPadding = PaddingValues(bottom = 14.dp)
                                    ) {
                                        items(rows.size, key = { "covrow_$it" }) { idx ->
                                            val rowApps = rows[idx]
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                rowApps.forEach { app ->
                                                    val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                                                    Column(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .clip(RoundedCornerShape(15.dp))
                                                            .background(cardBg.copy(alpha = 0.72f))
                                                            .clickable { launchOnFlex(app) }
                                                            .padding(vertical = 5.dp, horizontal = 3.dp),
                                                        horizontalAlignment = Alignment.CenterHorizontally
                                                    ) {
                                                        cachedImg?.let {
                                                            Image(
                                                                bitmap = it,
                                                                contentDescription = app.label,
                                                                modifier = Modifier.size(iconSize).clip(RoundedCornerShape(13.dp))
                                                            )
                                                        }
                                                        Spacer(Modifier.height(3.dp))
                                                        Text(
                                                            text = app.label,
                                                            fontSize = 10.sp,
                                                            color = textMain,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            textAlign = TextAlign.Center
                                                        )
                                                    }
                                                }
                                                repeat(4 - rowApps.size) { Spacer(Modifier.weight(1f)) }
                                            }
                                        }
                                    }
                                }
                            }

                            // TRANG 1: BẢNG ĐIỀU KHIỂN NHANH (BẬT/TẮT TRỰC TIẾP + XOAY MÀN NGOÀI + TẮT MÀN)
                            CoverTab.CONTROLS -> {
                                val nextManualDeg = (settings.coverRotationDegrees + 90) % 360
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
                                    // SỬA XOAY MÀN NGOÀI: Chạm xoay thủ công 0°/90°/180°/270°, nhấn giữ bật/tắt xoay cảm biến!
                                    CoverQuickTile(
                                        Icons.Outlined.ScreenRotation,
                                        if (settings.coverRotationDegrees == 0) (if (settings.coverAutoRotateEnabled) "Xoay tự động" else "Xoay 0°") else "Xoay ${settings.coverRotationDegrees}°",
                                        settings.coverAutoRotateEnabled || settings.coverRotationDegrees != 0,
                                        {
                                            updateSettings(settings.copy(coverAutoRotateEnabled = false, coverRotationDegrees = nextManualDeg))
                                            Toast.makeText(context, "Xoay màn ngoài: ${nextManualDeg}°", Toast.LENGTH_SHORT).show()
                                        },
                                        {
                                            val auto = !settings.coverAutoRotateEnabled
                                            updateSettings(settings.copy(coverAutoRotateEnabled = auto, coverRotationDegrees = 0))
                                            Toast.makeText(context, if (auto) "Bật tự xoay màn ngoài theo cảm biến" else "Tắt tự xoay cảm biến", Toast.LENGTH_SHORT).show()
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

                                    // Thanh chỉnh Cỡ giao diện & Âm lượng
                                    item(key = "cover_quick_tune") {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(22.dp))
                                                .background(cardBg)
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Cỡ giao diện: ${settings.uiScalePercent}%", fontSize = 11.sp, color = textMain)
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    MiniStepCircle("−", btnBg, textMain) {
                                                        updateSettings(settings.copy(uiScalePercent = (settings.uiScalePercent - 5).coerceIn(72, 115)))
                                                    }
                                                    MiniStepCircle("+", btnBg, textMain) {
                                                        updateSettings(settings.copy(uiScalePercent = (settings.uiScalePercent + 5).coerceIn(72, 115)))
                                                    }
                                                }
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Outlined.VolumeUp, null, Modifier.size(16.dp), tint = textMain)
                                                Slider(
                                                    value = toggleState.mediaVolumeFraction,
                                                    onValueChange = {
                                                        quickActions.setMediaVolumeFraction(it)
                                                        toggleState = toggleState.copy(mediaVolumeFraction = it)
                                                    },
                                                    modifier = Modifier.weight(1f).height(24.dp).padding(horizontal = 6.dp)
                                                )
                                                Text("${(toggleState.mediaVolumeFraction * 100).toInt()}%", fontSize = 10.sp, color = textSub)
                                            }
                                        }
                                    }
                                }
                            }

                            // TRANG 2: GIẢ LẬP MÀN TRONG ẢO KHỚP TỶ LỆ MÀN NGOÀI 720×748!
                            CoverTab.VIRTUAL_INNER -> {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Khung giả lập màn hình trong (có ảnh chụp xem trước live + quét nút bấm thực & giữ phiên gần nhất khi gập!)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .weight(1.15f)
                                            .clip(RoundedCornerShape(24.dp))
                                            .background(Color(0xF0141414))
                                            .border(1.2.dp, Color(0x66F0DCC8), RoundedCornerShape(24.dp))
                                            .pointerInput(Unit) {
                                                detectTapGestures { pos ->
                                                    val nx = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0.03f, 0.97f)
                                                    val ny = (pos.y / size.height.coerceAtLeast(1)).coerceIn(0.03f, 0.97f)
                                                    virtualTouchMarker = pos
                                                    FlipControlAccessibilityService.dispatchInnerDisplayTap(nx, ny)
                                                    scope.launch {
                                                        delay(380L)
                                                        virtualTouchMarker = null
                                                        scanInnerScreenNow(showToast = false)
                                                    }
                                                }
                                            }
                                    ) {
                                        innerSnapshot.previewBitmap?.let { bmp ->
                                            Image(
                                                bitmap = remember(bmp) { bmp.asImageBitmap() },
                                                contentDescription = "Xem trước màn trong",
                                                contentScale = ContentScale.Crop,
                                                alpha = 0.28f,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }

                                        Column(
                                            modifier = Modifier.fillMaxSize().padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.CenterHorizontally)
                                                    .width(32.dp)
                                                    .height(4.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF475569))
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(if (innerSnapshot.isLiveDisplayAwake) Color(0xFF4AB384) else Color(0xFFE1A656))
                                                )
                                                Text(
                                                    text = innerSnapshot.appLabel,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFFF0DCC8),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            if (innerSnapshot.statusHint.isNotBlank()) {
                                                Text(
                                                    text = innerSnapshot.statusHint,
                                                    fontSize = 8.sp,
                                                    color = Color(0xFF94A3B8),
                                                    maxLines = 2,
                                                    lineHeight = 10.sp
                                                )
                                            }

                                            if (innerSnapshot.headlineTexts.isNotEmpty()) {
                                                innerSnapshot.headlineTexts.take(2).forEach { line ->
                                                    Text(line, fontSize = 9.sp, color = Color(0xFFE2E8F0), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }

                                            // Danh sách nút/hộp thoại quét được từ màn trong -> bấm trực tiếp node hoặc chạm toạ độ!
                                            if (innerSnapshot.clickableItems.isNotEmpty()) {
                                                LazyColumn(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    items(innerSnapshot.clickableItems.take(8), key = { "${it.label}_${it.centerXNorm}_${it.centerYNorm}" }) { act ->
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .background(Color(0xCC262626))
                                                                .border(0.8.dp, Color(0x33F0DCC8), RoundedCornerShape(10.dp))
                                                                .clickable {
                                                                    FlipControlAccessibilityService.clickInnerActionItem(act)
                                                                    Toast.makeText(context, "Đã bấm '${act.label}' ở màn trong", Toast.LENGTH_SHORT).show()
                                                                    scope.launch {
                                                                        delay(450L)
                                                                        scanInnerScreenNow(showToast = false)
                                                                    }
                                                                }
                                                                .padding(horizontal = 8.dp, vertical = 5.dp)
                                                        ) {
                                                            Text(act.label, fontSize = 10.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        }
                                                    }
                                                }
                                            } else {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }

                                        virtualTouchMarker?.let { pt ->
                                            Box(
                                                modifier = Modifier
                                                    .offset(x = (pt.x / scaledDensity.density - 10f).dp, y = (pt.y / scaledDensity.density - 10f).dp)
                                                    .size(20.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0x88F0DCC8))
                                            )
                                        }
                                    }

                                    // Thanh công cụ bên phải khớp gọn chiều cao Flex Window
                                    Column(
                                        modifier = Modifier
                                            .weight(0.85f)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(cardBg)
                                            .padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text("Điều khiển", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textMain)

                                        CoverPillBtn(
                                            if (isScanningInner) "Đang quét..." else "Quét màn trong",
                                            true, btnBg, textMain, Modifier.fillMaxWidth()
                                        ) {
                                            scanInnerScreenNow(showToast = true)
                                        }
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            CoverPillBtn("Cuộn ↑", false, btnBg, textMain, Modifier.weight(1f)) {
                                                FlipControlAccessibilityService.dispatchInnerDisplaySwipe(0.5f, 0.3f, 0.5f, 0.78f)
                                            }
                                            CoverPillBtn("Cuộn ↓", false, btnBg, textMain, Modifier.weight(1f)) {
                                                FlipControlAccessibilityService.dispatchInnerDisplaySwipe(0.5f, 0.78f, 0.5f, 0.3f)
                                            }
                                        }
                                        CoverPillBtn("Kéo app ra ngoài", false, btnBg, textMain, Modifier.fillMaxWidth()) {
                                            val pulled = FlipControlAccessibilityService.pullActiveInnerAppToCover()
                                            if (!pulled) Toast.makeText(context, "Chưa thấy app khả dụng ở màn trong", Toast.LENGTH_SHORT).show()
                                        }
                                        CoverPillBtn(
                                            if (settings.innerTouchLocked) "Mở khoá trong" else "Khoá màn trong",
                                            settings.innerTouchLocked, btnBg, textMain, Modifier.fillMaxWidth()
                                        ) {
                                            val next = !settings.innerTouchLocked
                                            updateSettings(settings.copy(innerTouchLocked = next))
                                            FlipControlAccessibilityService.setInnerTouchLockOverlay(next) {
                                                updateSettings(settings.copy(innerTouchLocked = false))
                                            }
                                        }

                                        Spacer(Modifier.weight(1f))

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly
                                        ) {
                                            MiniNavCircle(Icons.AutoMirrored.Outlined.ArrowBack, btnBg, textMain) {
                                                FlipControlAccessibilityService.performBack()
                                            }
                                            MiniNavCircle(Icons.Outlined.Home, btnBg, textMain) {
                                                FlipControlAccessibilityService.performHome()
                                            }
                                            MiniNavCircle(Icons.Outlined.ViewCarousel, btnBg, textMain) {
                                                FlipControlAccessibilityService.performRecents()
                                            }
                                        }
                                    }
                                }
                            }

                            // TRANG 3: ĐA NHIỆM / CỬA SỔ ĐANG MỞ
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
                                            Box(
                                                modifier = Modifier
                                                    .width(102.dp)
                                                    .height(142.dp)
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
                                                        Image(painter = painterResource(id = R.drawable.app_avatar), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp).clip(CircleShape))
                                                    } else if (app?.iconBitmap != null) {
                                                        Image(bitmap = app.iconBitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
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

                            // TRANG 4: TRẠNG THÁI, THAY GOOD LOCK, XOAY, NHẤP 2 LẦN & CẬP NHẬT TỰ ĐỘNG
                            CoverTab.OVERVIEW -> LazyColumn(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 14.dp)
                            ) {
                                // Thẻ Tự cập nhật khi có phiên bản mới trên GitHub Releases
                                updateState.availableUpdate?.let { upd ->
                                    item(key = "cover_auto_update") {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(20.dp))
                                                .background(PixdeskColors.ActiveGlowBrush)
                                                .padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text("Có bản cập nhật ${upd.tagName}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111827))
                                            if (updateState.downloading) {
                                                LinearProgressIndicator(progress = { updateState.downloadProgress }, modifier = Modifier.fillMaxWidth())
                                                Text("Đang tải ${(updateState.downloadProgress * 100).toInt()}%...", fontSize = 10.sp, color = Color(0xFF1E293B))
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(Color(0xFF111827))
                                                        .clickable { scope.launch { PixdeskAutoUpdater.downloadAndInstallUpdate(context, upd) } }
                                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                                ) {
                                                    Text("Cập nhật tự động ngay", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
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
                                        CoverSwitchLine("Tự xoay màn hình ngoài", settings.coverAutoRotateEnabled, textMain) {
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
