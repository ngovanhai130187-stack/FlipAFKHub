package com.flipafk.hub.ui.cover

import android.content.Intent
import android.os.Build
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.flipafk.hub.R
import com.flipafk.hub.data.*
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.pixdesk.PixdeskBackdrop
import com.flipafk.hub.ui.pixdesk.PixdeskColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
 * Giao diện Cover Workspace chuyên biệt cho màn hình ngoài Flex Window (720x748) của Galaxy Z Flip 5:
 * - Tự co giãn gọn gàng, tránh cụm camera góc dưới phải và không cắt chữ
 * - Giữ trọn phong cách Pastel Sáng + bo góc lớn tiếng Việt chuẩn Pixdesk
 * - Đồng bộ trạng thái tức thì với màn trong thông qua CoverSessionStore
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverWorkspaceScreen(
    displayProfile: DisplayProfile,
    runningViaPresentation: Boolean,
    appRepository: AppRepository,
    quickActions: QuickActionsController,
    onExpandToInnerScreen: () -> Unit,
    onKeepOnCoverScreen: () -> Unit,
    onLaunchExternalDex: () -> Unit,
    onCloseCoverMode: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var settings by remember { mutableStateOf(appRepository.loadPixdeskSettings()) }
    var allApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var toggleState by remember { mutableStateOf(quickActions.readState()) }
    var searchQuery by remember { mutableStateOf("") }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val sharedState by CoverSessionStore.state.collectAsState()
    val mediaSnapshot by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()

    val isDark = settings.wallpaperPreset.isDark
    val cardBg = PixdeskColors.cardSurface(isDark)
    val btnBg = PixdeskColors.softButtonSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)

    fun refreshTogglesAsync() {
        scope.launch { toggleState = quickActions.readStateAsync() }
    }

    fun updateSettings(next: com.flipafk.hub.model.PixdeskSettings) {
        settings = next
        appRepository.savePixdeskSettings(next)
    }

    LaunchedEffect(Unit) {
        allApps = appRepository.loadInstalledApps()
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

    // Luôn ưu tiên đúng màn hình đang sáng hiện tại (Flex Window khi gập máy), KHÔNG BAO GIỜ ép đẩy vào màn đang TẮT!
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
                    locationLabel = if (res.effectiveDisplayId == displayProfile.coverDisplayId || displayProfile.isCompactCover) "Ở màn ngoài Flex" else "Ở màn trong"
                )
            )
        } else {
            val err = res.message ?: "One UI chặn mở trực tiếp '${app.label}' lên màn ngoài. Hãy thêm app này vào Good Lock → MultiStar → Launcher Widget."
            CoverSessionStore.setSystemBlockMessage(err)
            Toast.makeText(context, err, Toast.LENGTH_LONG).show()
        }
    }

    fun startCoverService(action: String) {
        val intent = Intent(context, CoverWorkspaceService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(context, intent)
        } else {
            context.startService(intent)
        }
    }

    // Tự co giãn mật độ hiển thị theo Cỡ giao diện
    val baseDensity = LocalDensity.current
    val scaledDensity = remember(baseDensity, settings.uiScalePercent) {
        val factor = (settings.uiScalePercent / 100f).coerceIn(0.70f, 1.15f)
        Density(density = baseDensity.density * factor, fontScale = baseDensity.fontScale)
    }

    val timeStr = remember(nowMillis) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis)) }
    val dateStr = remember(nowMillis) { formatCoverViDate(nowMillis) }

    CompositionLocalProvider(LocalDensity provides scaledDensity) {
        PixdeskBackdrop(
            preset = settings.wallpaperPreset,
            customWallpaperUri = settings.customWallpaperUri,
            appRepository = appRepository
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    // Chừa khoảng an toàn nhỏ ở đáy tránh cụm camera góc phải dưới của Z Flip 5 Flex Window
                    .padding(bottom = if (displayProfile.isCompactCover) 8.dp else 4.dp)
            ) {
                // 1. THANH TRẠNG THÁI & ĐIỀU HƯỚNG NHANH CHO MÀN HÌNH NGOÀI
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Khối trái: Giờ, Ngày, Pin & Nhãn Màn ngoài
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(cardBg)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(timeStr, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = textMain)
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
                            Text(
                                text = when {
                                    runningViaPresentation -> "Cover Pres"
                                    displayProfile.isCompactCover -> "Flex ✅"
                                    else -> "Màn chính"
                                },
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF059669)
                            )
                        }
                    }

                    // Khối phải: 4 nút chuyển tab gọn cho màn 3.4"
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(22.dp))
                            .background(cardBg)
                            .padding(horizontal = 5.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        CoverNavBtn(Icons.Outlined.Home, sharedState.activeCoverTab == CoverTab.OVERVIEW, isDark) {
                            CoverSessionStore.selectTab(CoverTab.OVERVIEW)
                        }
                        CoverNavBtn(Icons.Outlined.Tune, sharedState.activeCoverTab == CoverTab.CONTROLS, isDark) {
                            CoverSessionStore.selectTab(CoverTab.CONTROLS)
                        }
                        CoverNavBtn(Icons.Outlined.ViewCarousel, sharedState.activeCoverTab == CoverTab.SESSIONS, isDark) {
                            CoverSessionStore.selectTab(CoverTab.SESSIONS)
                        }
                        CoverNavBtn(Icons.Outlined.GridView, sharedState.activeCoverTab == CoverTab.APPS, isDark) {
                            CoverSessionStore.selectTab(CoverTab.APPS)
                        }
                    }
                }

                // 2. NỘI DUNG 4 TAB COVER WORKSPACE (CHUYỂN CẢNH MƯỢT 170ms)
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AnimatedContent(
                        targetState = sharedState.activeCoverTab,
                        transitionSpec = {
                            val forward = targetState.ordinal >= initialState.ordinal
                            val enter = slideInHorizontally(tween(170, easing = FastOutSlowInEasing)) { if (forward) it / 6 else -it / 6 } + fadeIn(tween(160))
                            val exit = slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { if (forward) -it / 7 else it / 7 } + fadeOut(tween(120))
                            enter togetherWith exit
                        },
                        label = "cover_workspace_tabs"
                    ) { tab ->
                        when (tab) {
                            // TAB 1: TỔNG QUAN, CHẨN ĐOÁN Z FLIP 5 & CHUYỂN ĐỔI MÀN HÌNH
                            CoverTab.OVERVIEW -> LazyColumn(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 14.dp)
                            ) {
                                // Thông báo nếu hệ thống One UI chặn mở trực tiếp lên màn ngoài
                                sharedState.lastSystemBlockMessage?.let { warn ->
                                    item(key = "warn_msg") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(Color(0xFFFEF3C7))
                                                .padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Outlined.Info, null, tint = Color(0xFFB45309), modifier = Modifier.size(18.dp))
                                            Text(warn, fontSize = 10.sp, color = Color(0xFF78350F), lineHeight = 14.sp, modifier = Modifier.weight(1f))
                                        }
                                    }
                                }

                                // Khối Chẩn đoán màn hình & Trạng thái thực tế Z Flip 5
                                item(key = "diag_card") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(24.dp))
                                            .background(cardBg)
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Image(
                                                painter = painterResource(id = R.drawable.app_avatar),
                                                contentDescription = "Pixdesk Cover",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.size(34.dp).clip(CircleShape)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("Pixdesk Cover Workspace", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = textMain)
                                                Text(
                                                    text = "Display #${displayProfile.displayId} • ${displayProfile.widthDp}×${displayProfile.heightDp}dp",
                                                    fontSize = 10.sp,
                                                    color = textSub
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(if (sharedState.isCoverServiceActive) PixdeskColors.ActiveGlowBrush else PixdeskColors.ToggleOnAmber.let { androidx.compose.ui.graphics.Brush.linearGradient(listOf(it, it)) })
                                                    .clickable {
                                                        if (sharedState.isCoverServiceActive) {
                                                            startCoverService(CoverWorkspaceService.ACTION_STOP)
                                                        } else {
                                                            startCoverService(CoverWorkspaceService.ACTION_START)
                                                        }
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                            ) {
                                                Text(
                                                    text = if (sharedState.isCoverServiceActive) "Đang giữ phiên" else "Giữ phiên nền",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF111827)
                                                )
                                            }
                                        }

                                        DiagLine("Màn hiện tại", if (displayProfile.isCompactCover || runningViaPresentation) "Màn hình ngoài Flex ✅" else "Màn hình trong (Chính)", textMain, textSub)
                                        DiagLine(
                                            "Phát hiện màn phụ",
                                            when {
                                                displayProfile.hasCoverDisplay && displayProfile.isCoverDisplayActive -> "Màn ngoài #${displayProfile.coverDisplayId} (Đang sáng ✅)"
                                                displayProfile.hasCoverDisplay -> "Màn ngoài #${displayProfile.coverDisplayId} (Đang tắt — hãy gập máy)"
                                                else -> "Chưa phát hiện (hãy gập máy)"
                                            },
                                            textMain, textSub
                                        )
                                        DiagLine("Màn rời DeX", if (displayProfile.hasExternalDexDisplay) "${displayProfile.externalDisplayName} ✅" else "Chưa cắm HDMI / TV", textMain, textSub)
                                        DiagLine("Quyền Overlay / Trợ năng", "${if (toggleState.canDrawOverlays) "Overlay ✅" else "Chưa Overlay"} • ${if (toggleState.accessibilityReady) "Trợ năng ✅" else "Chưa Trợ năng"}", textMain, textSub)

                                        // Nút chuyển linh hoạt giữa Màn ngoài ↔ Màn trong ↔ DeX
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            CoverPillBtn(
                                                label = "Chạy màn ngoài",
                                                highlight = true,
                                                btnBg = btnBg,
                                                textMain = textMain,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                onKeepOnCoverScreen()
                                                startCoverService(CoverWorkspaceService.ACTION_LAUNCH_COVER_ACTIVITY)
                                            }
                                            CoverPillBtn(
                                                label = "Mở màn trong",
                                                highlight = false,
                                                btnBg = btnBg,
                                                textMain = textMain,
                                                modifier = Modifier.weight(1f)
                                            ) { onExpandToInnerScreen() }
                                        }

                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            CoverPillBtn(
                                                label = "Cover Presentation",
                                                highlight = false,
                                                btnBg = btnBg,
                                                textMain = textMain,
                                                modifier = Modifier.weight(1f)
                                            ) { startCoverService(CoverWorkspaceService.ACTION_SHOW_PRESENTATION) }
                                            CoverPillBtn(
                                                label = if (displayProfile.hasExternalDexDisplay) "Mở DeX rời ✅" else "Mở DeX / TV",
                                                highlight = false,
                                                btnBg = btnBg,
                                                textMain = textMain,
                                                modifier = Modifier.weight(1f)
                                            ) { onLaunchExternalDex() }
                                        }
                                    }
                                }

                                // Khối Tách bạch: Phần tự chạy trong APK vs Phần cấu hình Z Flip 5
                                item(key = "zflip_guide_card") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(cardBg)
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text("Kích hoạt toàn diện trên Galaxy Z Flip 5", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = textMain)
                                        Text(
                                            "• Tự chạy trong APK: Cover Workspace, Cover Presentation, Service giữ phiên, Đèn pin, Tự xoay, DND, Media, Quản lý phiên.\n• Cấu hình 1 lần trên Z Flip 5: Bật Pixdesk & các app bạn muốn trong Good Lock → MultiStar → I ♡ Galaxy Foldable → Launcher Widget để mở thẳng từ Flex Window.",
                                            fontSize = 10.sp,
                                            color = textSub,
                                            lineHeight = 14.sp
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            CoverPillBtn("Mở MultiStar", true, btnBg, textMain, Modifier.weight(1f)) {
                                                quickActions.openGoodLockOrLabs()
                                            }
                                            CoverPillBtn("Quyền Overlay", false, btnBg, textMain, Modifier.weight(1f)) {
                                                quickActions.openOverlayPermissionSettings()
                                            }
                                            CoverPillBtn("Trợ năng", false, btnBg, textMain, Modifier.weight(1f)) {
                                                quickActions.openAccessibilitySettings()
                                            }
                                        }
                                    }
                                }
                            }

                            // TAB 2: BẢNG ĐIỀU KHIỂN NHANH & TUỲ CHỈNH TRÊN MÀN NGOÀI
                            CoverTab.CONTROLS -> {
                                val quickTiles = listOf(
                                    CoverQuickTile(
                                        Icons.Outlined.Wifi,
                                        "Wi-Fi",
                                        toggleState.wifiConnected,
                                        { quickActions.toggleWifiDirect(onRefreshed = ::refreshTogglesAsync, onNeedUnlockWizard = { quickActions.openWifiDetail() }) },
                                        { quickActions.openWifiDetail() }
                                    ),
                                    CoverQuickTile(
                                        Icons.Outlined.Bluetooth,
                                        "Bluetooth",
                                        toggleState.bluetoothEnabled,
                                        { quickActions.toggleBluetoothDirect(onRefreshed = ::refreshTogglesAsync, onNeedUnlockWizard = { quickActions.openBluetoothDetail() }) },
                                        { quickActions.openBluetoothDetail() }
                                    ),
                                    CoverQuickTile(
                                        if (toggleState.flashlightOn) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
                                        "Đèn pin", toggleState.flashlightOn, { quickActions.toggleFlashlight(); refreshTogglesAsync() }
                                    ),
                                    CoverQuickTile(Icons.Outlined.ScreenRotation, "Tự xoay", toggleState.autoRotateEnabled, { quickActions.toggleAutoRotate(); refreshTogglesAsync() }),
                                    CoverQuickTile(Icons.Outlined.DoNotDisturbOn, "K.làm phiền", toggleState.dndEnabled, { quickActions.toggleDnd(); refreshTogglesAsync() }, { quickActions.openDndPolicySettings() }),
                                    CoverQuickTile(
                                        Icons.Outlined.SwapVert,
                                        "Dữ liệu",
                                        toggleState.mobileDataConnected,
                                        { quickActions.toggleMobileDataDirect(onRefreshed = ::refreshTogglesAsync, onNeedUnlockWizard = { quickActions.openMobileDataDetail() }) },
                                        { quickActions.openMobileDataDetail() }
                                    ),
                                    CoverQuickTile(Icons.Outlined.DoNotTouch, "Khoá trong", settings.innerTouchLocked, {
                                        val next = !settings.innerTouchLocked
                                        updateSettings(settings.copy(innerTouchLocked = next))
                                        if (FlipControlAccessibilityService.isEnabled) {
                                            FlipControlAccessibilityService.setInnerTouchLockOverlay(next) {
                                                updateSettings(settings.copy(innerTouchLocked = false))
                                            }
                                        } else if (next) {
                                            Toast.makeText(context, "Bật Trợ năng Pixdesk Quick Control để khoá cảm ứng toàn màn trong", Toast.LENGTH_SHORT).show()
                                        }
                                    }),
                                    CoverQuickTile(Icons.Outlined.OpenInFull, "Màn trong", false, onExpandToInnerScreen)
                                )

                                LazyColumn(
                                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(bottom = 14.dp)
                                ) {
                                    // Thẻ Media thu gọn cho màn 3.4"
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

                                    // Lưới 8 tác vụ nhanh 4 cột
                                    item(key = "cover_tiles_grid") {
                                        val rows = quickTiles.chunked(4)
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            rows.forEach { rowTiles ->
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

                                    // Thanh chỉnh Cỡ giao diện & Âm lượng nhanh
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
                                                        updateSettings(settings.copy(uiScalePercent = (settings.uiScalePercent - 5).coerceIn(70, 115)))
                                                    }
                                                    MiniStepCircle("+", btnBg, textMain) {
                                                        updateSettings(settings.copy(uiScalePercent = (settings.uiScalePercent + 5).coerceIn(70, 115)))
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

                            // TAB 3: CỬA SỔ / TÁC VỤ ĐANG CHẠY (NÚT X TỪNG PHIÊN + ĐÓNG TẤT CẢ)
                            CoverTab.SESSIONS -> Column(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (sharedState.sessions.isEmpty()) {
                                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                        Text("Chưa có phiên tác vụ nào đang mở", fontSize = 12.sp, color = textSub)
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
                                                    .height(144.dp)
                                                    .clip(RoundedCornerShape(24.dp))
                                                    .background(cardBg)
                                                    .clickable {
                                                        if (card.packageName == "com.flipafk.hub") {
                                                            CoverSessionStore.selectTab(CoverTab.OVERVIEW)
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

                                    Spacer(Modifier.height(12.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(cardBg)
                                            .clickable { CoverSessionStore.closeAllSessions() }
                                            .padding(horizontal = 20.dp, vertical = 8.dp)
                                    ) {
                                        Text("Đóng tất cả", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                                    }
                                }
                            }

                            // TAB 4: DANH SÁCH APP CHO PHÉP CHẠY TRÊN MÀN HÌNH NGOÀI
                            CoverTab.APPS -> {
                                val filtered = remember(allowedCoverApps, searchQuery) {
                                    if (searchQuery.isBlank()) allowedCoverApps
                                    else allowedCoverApps.filter { it.label.contains(searchQuery, ignoreCase = true) }
                                }
                                val iconSize = (40f * (settings.iconScalePercent / 100f)).dp

                                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(36.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(cardBg)
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Outlined.Search, null, Modifier.size(16.dp), tint = textSub)
                                        Spacer(Modifier.width(6.dp))
                                        Box(modifier = Modifier.weight(1f)) {
                                            if (searchQuery.isEmpty()) Text("Tìm app mở màn ngoài (${filtered.size})", fontSize = 12.sp, color = textSub)
                                            BasicTextField(
                                                value = searchQuery,
                                                onValueChange = { searchQuery = it },
                                                singleLine = true,
                                                textStyle = TextStyle(color = textMain, fontSize = 12.sp),
                                                cursorBrush = SolidColor(textMain),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(22.dp)) {
                                                Icon(Icons.Outlined.Close, null, Modifier.size(14.dp), tint = textSub)
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(6.dp))

                                    val rows = filtered.chunked(4)
                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        contentPadding = PaddingValues(bottom = 12.dp)
                                    ) {
                                        items(rows.size, key = { "covrow_$it" }) { idx ->
                                            val rowApps = rows[idx]
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                rowApps.forEach { app ->
                                                    Column(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .clip(RoundedCornerShape(14.dp))
                                                            .clickable { launchOnFlex(app) }
                                                            .padding(vertical = 4.dp, horizontal = 2.dp),
                                                        horizontalAlignment = Alignment.CenterHorizontally
                                                    ) {
                                                        app.iconBitmap?.let {
                                                            Image(bitmap = it.asImageBitmap(), contentDescription = app.label, modifier = Modifier.size(iconSize).clip(RoundedCornerShape(12.dp)))
                                                        }
                                                        Spacer(Modifier.height(3.dp))
                                                        Text(app.label, fontSize = 10.sp, color = textMain, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                                                    }
                                                }
                                                repeat(4 - rowApps.size) { Spacer(Modifier.weight(1f)) }
                                            }
                                        }
                                    }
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
            .size(30.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(PixdeskColors.ActiveGlowBrush) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, Modifier.size(17.dp), tint = if (selected) Color(0xFF111827) else PixdeskColors.primaryText(isDark))
    }
}

@Composable
private fun DiagLine(label: String, value: String, textMain: Color, textSub: Color) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 10.sp, color = textSub)
        Text(value, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = textMain, maxLines = 1)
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
            .clip(RoundedCornerShape(16.dp))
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
        modifier = Modifier.size(28.dp).clip(CircleShape).background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = fg)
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
