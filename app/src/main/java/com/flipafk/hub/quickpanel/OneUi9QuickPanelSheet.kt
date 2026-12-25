package com.flipafk.hub.quickpanel

import android.graphics.RenderEffect as PlatformRenderEffect
import android.graphics.Shader
import android.media.AudioManager
import android.os.Build
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.cover.CoverCutoutRatioMode
import com.flipafk.hub.cover.CoverTaskGuard
import com.flipafk.hub.cover.InnerScreenRescueBridge
import com.flipafk.hub.cover.SafeRollbackWatchdog
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.ui.rememberCloseAllButton
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.QuickToolId
import com.flipafk.hub.perf.SnapdragonThermalRamGovernor
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private data class VerticalQuickTileSpec(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val active: Boolean,
    val activeTint: Color = Color(0xFF38BDF8),
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null
)

/**
 * Bảng Công cụ Chọn Nhanh & Điều khiển trượt dọc chuẩn One UI 9 Liquid Glass (V1.1.2):
 * - Thay thế hoàn toàn kiểu vuốt ngang cũ bằng thao tác kéo dọc từ cạnh trên 2 nấc (PEEK -> EXPANDED).
 * - Trượt 1:1 theo tay bằng graphicsLayer { translationY } + spring vật lý (không recompose cây UI khi kéo).
 * - Tự động hạ cấp hiệu ứng RenderEffect blur sang kính mờ tĩnh khi Snapdragon 8 Gen 2 nóng hoặc Tiết kiệm pin.
 * - Cuộn dọc toàn bộ 5 nhóm: Kết nối/Hệ thống -> Thanh trượt -> Full Cover OS -> Đa phương tiện -> Điều hướng/DeX/Alily AI.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OneUi9QuickPanelSheet(
    controller: TopPullDownGestureController,
    displayProfile: DisplayProfile,
    targetCoverDisplayId: Int,
    appRepository: AppRepository,
    quickActions: QuickActionsController,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onOpenAlilyAi: (liveVoice: Boolean) -> Unit,
    onOpenDrivingMode: () -> Unit,
    onOpenMusicPlayer: () -> Unit,
    onLaunchDex: () -> Unit,
    onOpenTvCast: () -> Unit,
    onOpenWirelessAdb: () -> Unit,
    onOpenCoverSettingsTab: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(context) { QuickTileOrderStore.init(context) }

    val cfg by QuickTileOrderStore.config.collectAsState()
    val settings by AppRepository.settingsFlow.collectAsState()
    val wirelessAdbState by WirelessAdbEngine.state.collectAsState()
    val toggleState by QuickActionsController.stateFlow.collectAsState()
    val thermal by SnapdragonThermalRamGovernor.state.collectAsState()
    val notifications by PixdeskNotificationListenerService.notifications.collectAsState()
    val media by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()
    val rollbackState by SafeRollbackWatchdog.state.collectAsState()
    val isFloatingKbOn by FlipControlAccessibilityService.floatingKeyboardActiveFlow.collectAsState()

    var isEditMode by remember { mutableStateOf(false) }
    var isPullSettingsOpen by remember { mutableStateOf(false) }
    var inlineStatusToast by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(inlineStatusToast) {
        if (inlineStatusToast != null) {
            delay(2500L)
            inlineStatusToast = null
        }
    }

    LaunchedEffect(controller.stage) {
        if (controller.stage == PanelStage.COLLAPSED) {
            isEditMode = false
            isPullSettingsOpen = false
        } else {
            quickActions.refreshNowAsync()
            PixdeskNotificationListenerService.refreshNow()
        }
    }

    BackHandler(enabled = controller.stage != PanelStage.COLLAPSED) {
        when {
            isEditMode -> isEditMode = false
            isPullSettingsOpen -> isPullSettingsOpen = false
            else -> controller.collapseImmediately()
        }
    }

    val animatedOffsetPx by animateFloatAsState(
        targetValue = controller.dragOffsetPx,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "oneui9_panel_spring"
    )
    val effectiveOffsetPx = if (controller.isDragging) controller.dragOffsetPx else animatedOffsetPx
    val progress = (effectiveOffsetPx / controller.expandedHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f)

    if (controller.stage == PanelStage.COLLAPSED && !controller.isDragging && progress < 0.01f) {
        return
    }

    val canUseDynamicBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !thermal.reducedEffects &&
        !toggleState.powerSaveEnabled

    fun showActionHint(msg: String) {
        inlineStatusToast = msg
    }

    val tileRegistry = remember(toggleState, settings, isFloatingKbOn, displayProfile.hasExternalDexDisplay) {
        mapOf(
            QuickToolId.WIFI.id to VerticalQuickTileSpec(
                QuickToolId.WIFI.id, "Wi-Fi", Icons.Outlined.Wifi, toggleState.wifiConnected, Color(0xFF38BDF8),
                onClick = { quickActions.toggleWifiDirect(onRefreshed = { quickActions.refreshNowAsync() }) },
                onLongClick = { quickActions.openWifiDetail() }
            ),
            QuickToolId.BLUETOOTH.id to VerticalQuickTileSpec(
                QuickToolId.BLUETOOTH.id, "Bluetooth", Icons.Outlined.Bluetooth, toggleState.bluetoothEnabled, Color(0xFF60A5FA),
                onClick = { quickActions.toggleBluetoothDirect(onRefreshed = { quickActions.refreshNowAsync() }) },
                onLongClick = { quickActions.openBluetoothDetail() }
            ),
            QuickToolId.MOBILE_DATA.id to VerticalQuickTileSpec(
                QuickToolId.MOBILE_DATA.id, "4G/5G", Icons.Outlined.SwapVert, toggleState.mobileDataConnected, Color(0xFF34D399),
                onClick = { quickActions.toggleMobileDataDirect(onRefreshed = { quickActions.refreshNowAsync() }) },
                onLongClick = { quickActions.openMobileDataDetail() }
            ),
            QuickToolId.HOTSPOT.id to VerticalQuickTileSpec(
                QuickToolId.HOTSPOT.id, "Điểm phát", Icons.Outlined.WifiTethering, toggleState.hotspotEnabled, Color(0xFFF59E0B),
                onClick = { quickActions.toggleHotspotDirect(onRefreshed = { quickActions.refreshNowAsync() }) },
                onLongClick = { quickActions.openHotspotDetail() }
            ),
            QuickToolId.DND.id to VerticalQuickTileSpec(
                QuickToolId.DND.id, "K.làm phiền", Icons.Outlined.DoNotDisturbOn, toggleState.dndEnabled, Color(0xFFA78BFA),
                onClick = { quickActions.toggleDnd(); quickActions.refreshNowAsync() },
                onLongClick = { quickActions.openDndPolicySettings() }
            ),
            QuickToolId.FLASHLIGHT.id to VerticalQuickTileSpec(
                QuickToolId.FLASHLIGHT.id, "Đèn pin",
                if (toggleState.flashlightOn) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
                toggleState.flashlightOn, Color(0xFFFACC15),
                onClick = { quickActions.toggleFlashlight(); quickActions.refreshNowAsync() }
            ),
            QuickToolId.AUTO_ROTATE.id to VerticalQuickTileSpec(
                QuickToolId.AUTO_ROTATE.id,
                if (settings.coverAutoRotateEnabled) "Tự xoay" else "Khóa xoay",
                if (settings.coverAutoRotateEnabled) Icons.Outlined.ScreenRotation else Icons.Outlined.ScreenLockRotation,
                settings.coverAutoRotateEnabled, Color(0xFF22D3EE),
                onClick = {
                    val next = !settings.coverAutoRotateEnabled
                    onUpdateSettings(settings.copy(coverAutoRotateEnabled = next, coverRotationDegrees = 0))
                    quickActions.setAutoRotateDirect(next)
                    showActionHint(if (next) "Đã bật Tự xoay màn phụ" else "Đã khóa hướng xoay")
                }
            ),
            QuickToolId.SOUND.id to VerticalQuickTileSpec(
                QuickToolId.SOUND.id,
                when (toggleState.ringerMode) {
                    AudioManager.RINGER_MODE_SILENT -> "Im lặng"
                    AudioManager.RINGER_MODE_VIBRATE -> "Rung"
                    else -> "Âm thanh"
                },
                when (toggleState.ringerMode) {
                    AudioManager.RINGER_MODE_SILENT -> Icons.Outlined.VolumeOff
                    AudioManager.RINGER_MODE_VIBRATE -> Icons.Outlined.Vibration
                    else -> Icons.Outlined.VolumeUp
                },
                toggleState.ringerMode != AudioManager.RINGER_MODE_SILENT, Color(0xFF38BDF8),
                onClick = { quickActions.cycleSoundMode(); quickActions.refreshNowAsync() },
                onLongClick = { quickActions.openSoundOutputSettings() }
            ),
            QuickToolId.POWER_SAVE.id to VerticalQuickTileSpec(
                QuickToolId.POWER_SAVE.id, "T.kiệm pin", Icons.Outlined.BatterySaver, toggleState.powerSaveEnabled, Color(0xFF4ADE80),
                onClick = { quickActions.togglePowerSavingDirect(onRefreshed = { quickActions.refreshNowAsync() }) }
            ),
            QuickToolId.LOCATION.id to VerticalQuickTileSpec(
                QuickToolId.LOCATION.id, "Vị trí", Icons.Outlined.LocationOn, toggleState.locationEnabled, Color(0xFF34D399),
                onClick = { quickActions.toggleLocationDirect(onRefreshed = { quickActions.refreshNowAsync() }) }
            ),
            QuickToolId.NFC.id to VerticalQuickTileSpec(
                QuickToolId.NFC.id, "NFC", Icons.Outlined.Nfc, toggleState.nfcEnabled, Color(0xFF818CF8),
                onClick = { quickActions.toggleNfcDirect(onRefreshed = { quickActions.refreshNowAsync() }) }
            ),
            QuickToolId.DARK_MODE.id to VerticalQuickTileSpec(
                QuickToolId.DARK_MODE.id, "Chế độ tối", Icons.Outlined.DarkMode, toggleState.darkModeEnabled, Color(0xFF818CF8),
                onClick = { quickActions.toggleDarkModeDirect(onRefreshed = { quickActions.refreshNowAsync() }) }
            ),
            QuickToolId.DEX_TV_CAST.id to VerticalQuickTileSpec(
                QuickToolId.DEX_TV_CAST.id,
                if (displayProfile.hasExternalDexDisplay) "DeX TV ✓" else "DeX TV",
                Icons.Outlined.CastConnected,
                displayProfile.hasExternalDexDisplay, Color(0xFF34D399),
                onClick = {
                    controller.collapseImmediately()
                    if (displayProfile.hasExternalDexDisplay) onLaunchDex() else onOpenTvCast()
                },
                onLongClick = { controller.collapseImmediately(); onOpenTvCast() }
            ),
            QuickToolId.LILY_AI.id to VerticalQuickTileSpec(
                QuickToolId.LILY_AI.id, "Alily AI", Icons.Outlined.AutoAwesome, true, Color(0xFF818CF8),
                onClick = { controller.collapseImmediately(); onOpenAlilyAi(false) },
                onLongClick = { controller.collapseImmediately(); onOpenAlilyAi(true) }
            ),
            QuickToolId.DRIVING_MODE.id to VerticalQuickTileSpec(
                QuickToolId.DRIVING_MODE.id, "Lái xe", Icons.Outlined.DirectionsCar, false, Color(0xFF38BDF8),
                onClick = { controller.collapseImmediately(); onOpenDrivingMode() }
            ),
            QuickToolId.FLOATING_KB.id to VerticalQuickTileSpec(
                QuickToolId.FLOATING_KB.id, "Phím gọn", Icons.Outlined.Keyboard, isFloatingKbOn, Color(0xFF38BDF8),
                onClick = {
                    val ok = FlipControlAccessibilityService.toggleFloatingKeyboard(targetCoverDisplayId)
                    showActionHint(if (ok) "Đã bật/tắt Bàn phím nổi thu gọn" else "Cần bật Trợ năng để hiện Bàn phím nổi")
                }
            ),
            QuickToolId.INNER_LOCK.id to VerticalQuickTileSpec(
                QuickToolId.INNER_LOCK.id, "Khóa trong", Icons.Outlined.DoNotTouch, settings.deadInnerScreenLockEnabled, Color(0xFFF97316),
                onClick = {
                    if (settings.deadInnerScreenLockEnabled) {
                        DeviceFoldStateMachine.setManualInnerBrokenLock(false)
                        onUpdateSettings(settings.copy(deadInnerScreenLockEnabled = false, innerTouchLocked = false))
                        DeviceFoldStateMachine.dispatchRestoreInnerImmediately()
                        showActionHint("Đã TẮT khóa màn trong — khôi phục cảm ứng màn trong 100%!")
                    } else {
                        showActionHint("Để tránh khóa nhầm màn trong: vào tab Trạng thái → Full Cover OS xác nhận 2 bước!")
                    }
                }
            ),
            QuickToolId.SCREENSHOT.id to VerticalQuickTileSpec(
                QuickToolId.SCREENSHOT.id, "Chụp màn", Icons.Outlined.Screenshot, false, Color(0xFF38BDF8),
                onClick = {
                    controller.collapseImmediately()
                    FlipControlAccessibilityService.performTakeScreenshot()
                }
            ),
            QuickToolId.LOCK_SCREEN.id to VerticalQuickTileSpec(
                QuickToolId.LOCK_SCREEN.id, "Tắt màn", Icons.Outlined.PowerSettingsNew, false, Color(0xFFF87171),
                onClick = {
                    controller.collapseImmediately()
                    FlipControlAccessibilityService.performLockScreen()
                }
            ),
            QuickToolId.WIRELESS_ADB.id to VerticalQuickTileSpec(
                QuickToolId.WIRELESS_ADB.id, "ADB Wi-Fi", Icons.Outlined.WifiLock, toggleState.wirelessAdbConnected, Color(0xFF34D399),
                onClick = { controller.collapseImmediately(); onOpenWirelessAdb() },
                onLongClick = { quickActions.openWirelessDebuggingSettings() }
            )
        )
    }

    val safeTopInset = WindowInsets.displayCutout.asPaddingValues().calculateTopPadding()
    val timeText = remember(toggleState.batteryPercent, toggleState.isCharging) {
        SimpleDateFormat("HH:mm · EEE dd/MM", Locale("vi", "VN")).format(Date())
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Lớp Scrim mờ + RenderEffect Blur (Android 12+) biến thiên 1:1 theo tiến độ kéo ngón tay
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = (progress * 0.72f).coerceIn(0f, 0.72f)
                    if (canUseDynamicBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val r = (progress * thermal.blurRadiusPx.coerceAtLeast(16)).coerceAtLeast(1f)
                        renderEffect = PlatformRenderEffect
                            .createBlurEffect(r, r, Shader.TileMode.CLAMP)
                            .asComposeRenderEffect()
                    }
                }
                .background(Color(0xFF030712))
                .clickable { controller.collapseImmediately() }
        )

        // 2. Bảng One UI 9 Liquid Glass trượt dọc xuống bằng graphicsLayer { translationY } (0ms recompose!)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(top = safeTopInset + 2.dp, start = 5.dp, end = 5.dp)
                .graphicsLayer {
                    val hiddenAbove = -controller.expandedHeightPx
                    translationY = (hiddenAbove + effectiveOffsetPx).coerceAtMost(0f)
                }
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.verticalGradient(
                        if (canUseDynamicBlur) listOf(Color(0xE0141B2D), Color(0xF00A101E))
                        else listOf(Color(0xF7101726), Color(0xFA070B14))
                    )
                )
                .border(1.dp, Color(0x42FFFFFF), RoundedCornerShape(24.dp))
                .padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            // HEADER: Giờ/Ngày · Pin · Alily AI · Sửa bố cục (Bút chì) · Cài đặt kéo · Thu gọn
            Row(
                modifier = Modifier.fillMaxWidth().height(38.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(timeText, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(
                        text = "${if (toggleState.isCharging) "⚡" else ""}${toggleState.batteryPercent}% · ${thermal.tier.label}",
                        color = Color(0xFF94A3B8),
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HeaderIconBtn(Icons.Outlined.AutoAwesome, Color(0xFF38BDF8)) {
                        controller.collapseImmediately()
                        onOpenAlilyAi(true)
                    }
                    HeaderIconBtn(Icons.Outlined.Edit, if (isEditMode) Color(0xFFFACC15) else Color.White) {
                        isPullSettingsOpen = false
                        isEditMode = !isEditMode
                        if (isEditMode) controller.snapTo(PanelStage.EXPANDED)
                    }
                    HeaderIconBtn(Icons.Outlined.Tune, if (isPullSettingsOpen) Color(0xFF38BDF8) else Color.White) {
                        isEditMode = false
                        isPullSettingsOpen = !isPullSettingsOpen
                        if (isPullSettingsOpen) controller.snapTo(PanelStage.EXPANDED)
                    }
                    HeaderIconBtn(Icons.Outlined.Settings, Color.White) {
                        controller.collapseImmediately()
                        onOpenCoverSettingsTab()
                    }
                    HeaderIconBtn(Icons.Outlined.KeyboardArrowUp, Color.White) {
                        controller.collapseImmediately()
                    }
                }
            }

            // Chuyển nhanh 1 chạm Điều khiển <-> Thông báo khi bật chế độ Tách đôi (SPLIT_PULL)
            if (cfg.pullMode == TopPullMode.SPLIT_PULL && !isEditMode && !isPullSettingsOpen) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SplitSwitchPill("Điều khiển", controller.activeChannel != PullChannel.NOTIFICATIONS, Modifier.weight(1f)) {
                        controller.switchChannel(PullChannel.QUICK_PANEL)
                    }
                    SplitSwitchPill("Thông báo (${notifications.size})", controller.activeChannel == PullChannel.NOTIFICATIONS, Modifier.weight(1f)) {
                        controller.switchChannel(PullChannel.NOTIFICATIONS)
                    }
                }
            }

            // Chỉ báo trạng thái gọn ngay trong bảng (ADB / DPI / Khóa màn trong / DeX)
            AnimatedVisibility(visible = inlineStatusToast != null) {
                inlineStatusToast?.let { msg ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF1E3A5F))
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(msg, color = Color(0xFFBAE6FD), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Banner Safe Rollback Watchdog 15s khi vừa đổi Compact DPI
            AnimatedVisibility(visible = rollbackState.isAwaitingConfirm) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF7C2D12))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "⏳ Hoàn tác DPI sau ${rollbackState.secondsRemaining}s",
                        color = Color(0xFFFFEDD5), fontSize = 9.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                    )
                    Text(
                        "Hoàn tác", color = Color.White, fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable {
                            SafeRollbackWatchdog.rollbackNow()
                            onUpdateSettings(settings.copy(coverCutoutMode = CoverCutoutRatioMode.SAFE_AREA.id))
                        }.padding(4.dp)
                    )
                    Text(
                        "Giữ ✓", color = Color(0xFF4ADE80), fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.clickable { SafeRollbackWatchdog.confirmKeepChanges() }.padding(4.dp)
                    )
                }
            }

            // =========================================================================
            // NẤC 1 (PEEK): 4–6 nút ghim ưu tiên + Thanh sáng mảnh + Thông báo mới nhất
            // =========================================================================
            if (controller.stage == PanelStage.PEEK && !isEditMode && !isPullSettingsOpen) {
                val peekTiles = cfg.pinnedPeekIds.mapNotNull { tileRegistry[it] }.take(6)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    peekTiles.forEach { tile ->
                        QuickCircleTile(
                            tile = tile,
                            modifier = Modifier.weight(1f),
                            onEditRequest = { isEditMode = true; controller.snapTo(PanelStage.EXPANDED) }
                        )
                    }
                }

                OneUiSliderBar(
                    icon = Icons.Outlined.Brightness6,
                    label = "Sáng",
                    value = toggleState.systemBrightnessFraction,
                    trailingTag = if (toggleState.autoBrightnessEnabled) "Auto ✓" else "Auto",
                    onTrailingClick = {
                        quickActions.toggleAutoBrightness()
                        quickActions.refreshNowAsync()
                    },
                    onValueChange = { quickActions.setSystemBrightnessFraction(it) }
                )

                notifications.firstOrNull()?.let { latest ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(Color(0x26FFFFFF))
                            .clickable { controller.snapTo(PanelStage.EXPANDED) }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Outlined.Notifications, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(14.dp))
                        Text(
                            "${latest.appName}: ${latest.title} — ${latest.text}",
                            color = Color(0xFFE2E8F0), fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else if (controller.activeChannel == PullChannel.NOTIFICATIONS && !isEditMode && !isPullSettingsOpen) {
                // NGĂN THÔNG BÁO (khi kéo mép trên bên trái ở chế độ Tách đôi)
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (notifications.isEmpty()) {
                        item {
                            Text(
                                "Chưa có thông báo mới trên điện thoại.",
                                color = Color(0xFF94A3B8), fontSize = 11.sp,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        items(notifications.size, key = { notifications[it].key }) { idx ->
                            val item = notifications[idx]
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(Color(0x24FFFFFF))
                                    .padding(9.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(item.appName, color = Color(0xFF38BDF8), fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                                Text(item.title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.text, color = Color(0xFFCBD5E1), fontSize = 9.8.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            } else {
                // =========================================================================
                // NẤC 2 (EXPANDED): CUỘN DỌC DUY NHẤT (EDIT MODE / CÀI ĐẶT KÉO / 5 NHÓM TÁC VỤ)
                // =========================================================================
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 4.dp)
                ) {
                    if (isPullSettingsOpen) {
                        item(key = "pull_settings_card") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0x24FFFFFF))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("Cài đặt kéo từ cạnh trên (One UI 9)", color = Color(0xFFBAE6FD), fontSize = 11.sp, fontWeight = FontWeight.Bold)

                                // Chế độ Gộp chung / Tách đôi
                                Text("Chế độ mở bảng", color = Color(0xFF94A3B8), fontSize = 9.5.sp)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TopPullMode.entries.forEach { m ->
                                        SheetActionChip(m.label, cfg.pullMode == m, Modifier.weight(1f)) {
                                            QuickTileOrderStore.update(context) { it.copy(pullMode = m) }
                                            FlipControlAccessibilityService.syncCoverConfig()
                                        }
                                    }
                                }

                                // Độ dày vùng kéo 16dp - 36dp
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Độ dày vùng kéo (${cfg.triggerHeightDp}dp)", color = Color.White, fontSize = 10.5.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MiniRoundStep("−") {
                                            QuickTileOrderStore.update(context) { it.copy(triggerHeightDp = it.triggerHeightDp - 4) }
                                            FlipControlAccessibilityService.syncCoverConfig()
                                        }
                                        MiniRoundStep("+") {
                                            QuickTileOrderStore.update(context) { it.copy(triggerHeightDp = it.triggerHeightDp + 4) }
                                            FlipControlAccessibilityService.syncCoverConfig()
                                        }
                                    }
                                }

                                // Chống xung đột One UI gốc: Chọn bề rộng vùng bắt kéo
                                Text("Vùng bắt kéo (Chống xung đột One UI gốc)", color = Color(0xFF94A3B8), fontSize = 9.5.sp)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    TopTriggerSpanMode.entries.forEach { sp ->
                                        SheetActionChip(sp.label, cfg.triggerSpanMode == sp, Modifier.weight(1f)) {
                                            QuickTileOrderStore.update(context) { it.copy(triggerSpanMode = sp) }
                                            FlipControlAccessibilityService.syncCoverConfig()
                                        }
                                    }
                                }

                                SheetSwitchRow("Tạm ưu tiên bảng ứng dụng", cfg.prioritizeAppPanel) { checked ->
                                    QuickTileOrderStore.update(context) { it.copy(prioritizeAppPanel = checked) }
                                    FlipControlAccessibilityService.syncCoverConfig()
                                }
                                SheetSwitchRow("Rung phản hồi (Haptic) 2 nấc", cfg.hapticFeedbackEnabled) { checked ->
                                    QuickTileOrderStore.update(context) { it.copy(hapticFeedbackEnabled = checked) }
                                }
                                SheetSwitchRow("Hiện nút chấm mở dự phòng 1 chạm", cfg.showFallbackMiniDot) { checked ->
                                    QuickTileOrderStore.update(context) { it.copy(showFallbackMiniDot = checked) }
                                    FlipControlAccessibilityService.syncCoverConfig()
                                }
                            }
                        }
                    } else if (isEditMode) {
                        item(key = "edit_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "★ Ghim Nấc 1 (4–6 nút) · ▲▼ Đổi thứ tự dọc",
                                    color = Color(0xFFFDE68A), fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "Mặc định",
                                    color = Color(0xFF38BDF8), fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable {
                                        QuickTileOrderStore.resetDefaults(context)
                                        showActionHint("Đã khôi phục bố cục nút mặc định")
                                    }.padding(4.dp)
                                )
                            }
                        }
                        items(cfg.orderedTileIds.size, key = { "ed_${cfg.orderedTileIds[it]}" }) { idx ->
                            val id = cfg.orderedTileIds[idx]
                            val spec = tileRegistry[id] ?: return@items
                            val isPinned = id in cfg.pinnedPeekIds
                            val isHidden = id in cfg.hiddenTileIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isHidden) Color(0x14FFFFFF) else Color(0x28FFFFFF))
                                    .padding(horizontal = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Icon(spec.icon, null, tint = Color.White, modifier = Modifier.size(17.dp))
                                Text(spec.label, color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                Text(
                                    if (isPinned) "★ Nấc 1" else "☆",
                                    color = if (isPinned) Color(0xFFFACC15) else Color(0xFF94A3B8),
                                    fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable {
                                        if (!QuickTileOrderStore.togglePinForStage1(context, id)) {
                                            showActionHint("Nấc 1 cần giữ từ 4 đến 6 tác vụ ghim!")
                                        }
                                    }.padding(4.dp)
                                )
                                Text("▲", color = Color.White, fontSize = 12.sp, modifier = Modifier.clickable {
                                    if (idx > 0) QuickTileOrderStore.moveTile(context, idx, idx - 1)
                                }.padding(4.dp))
                                Text("▼", color = Color.White, fontSize = 12.sp, modifier = Modifier.clickable {
                                    if (idx < cfg.orderedTileIds.lastIndex) QuickTileOrderStore.moveTile(context, idx, idx + 1)
                                }.padding(4.dp))
                                Text(
                                    if (isHidden) "Hiện" else "Ẩn",
                                    color = if (isHidden) Color(0xFF4ADE80) else Color(0xFFF87171),
                                    fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { QuickTileOrderStore.toggleHiddenTile(context, id) }.padding(4.dp)
                                )
                            }
                        }
                    } else {
                        // 1. NHÓM KẾT NỐI & HỆ THỐNG (2 Pill lớn One UI + Lưới 4 cột nút 44dp)
                        item(key = "grp_system_tiles") {
                            val visibleTiles = cfg.orderedTileIds
                                .filterNot { it in cfg.hiddenTileIds }
                                .mapNotNull { tileRegistry[it] }
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                val top2 = visibleTiles.take(2)
                                if (top2.isNotEmpty()) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        top2.forEach { t ->
                                            OneUiWidePill(t, Modifier.weight(1f)) { isEditMode = true }
                                        }
                                    }
                                }
                                visibleTiles.drop(2).chunked(4).forEach { rowTiles ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        rowTiles.forEach { t ->
                                            QuickCircleTile(t, Modifier.weight(1f)) { isEditMode = true }
                                        }
                                        repeat(4 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }

                        // 2. NHÓM THANH TRƯỢT TRỰC QUAN (Độ sáng + Auto & Âm lượng)
                        item(key = "grp_sliders") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0x20FFFFFF))
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                OneUiSliderBar(
                                    icon = Icons.Outlined.Brightness6,
                                    label = "Sáng",
                                    value = toggleState.systemBrightnessFraction,
                                    trailingTag = if (toggleState.autoBrightnessEnabled) "Auto ✓" else "Auto",
                                    onTrailingClick = {
                                        quickActions.toggleAutoBrightness()
                                        quickActions.refreshNowAsync()
                                    },
                                    onValueChange = { quickActions.setSystemBrightnessFraction(it) }
                                )
                                OneUiSliderBar(
                                    icon = Icons.Outlined.VolumeUp,
                                    label = "Âm lượng",
                                    value = toggleState.mediaVolumeFraction,
                                    trailingTag = "${(toggleState.mediaVolumeFraction * 100).toInt()}%",
                                    onTrailingClick = { quickActions.openSoundOutputSettings() },
                                    onValueChange = { quickActions.setMediaVolumeFraction(it) }
                                )
                            }
                        }

                        // 3. NHÓM FULL COVER OS (3 Tỷ lệ né camera, Xoay 4 hướng, Chuột/Đ.hướng, Phím gọn, Dead Lock & Rescue)
                        item(key = "grp_cover_os") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0x261E3A5F))
                                    .border(0.8.dp, Color(0x4438BDF8), RoundedCornerShape(18.dp))
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("Full Cover OS · Màn hình phụ", color = Color(0xFFBAE6FD), fontSize = 9.8.sp, fontWeight = FontWeight.Bold)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    CoverCutoutRatioMode.entries.forEach { mode ->
                                        val sel = settings.coverCutoutMode == mode.id
                                        SheetActionChip(mode.label, sel, Modifier.weight(1f)) {
                                            if (mode == CoverCutoutRatioMode.MINI_DESKTOP) {
                                                val ok = SafeRollbackWatchdog.applyCoverDpiWithWatchdog(context, targetCoverDisplayId, 240)
                                                if (ok) {
                                                    onUpdateSettings(settings.copy(coverCutoutMode = mode.id))
                                                    showActionHint("Đã áp Mini DPI 240 (15s tự hoàn tác)")
                                                } else {
                                                    showActionHint("Cần bật ADB Wi-Fi để đổi Mini DPI 240!")
                                                }
                                            } else {
                                                SafeRollbackWatchdog.rollbackNow()
                                                onUpdateSettings(settings.copy(coverCutoutMode = mode.id))
                                                showActionHint("Tỷ lệ màn phụ: ${mode.label}")
                                            }
                                        }
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    val nextDeg = (settings.coverRotationDegrees + 90) % 360
                                    SheetActionChip("Xoay ${settings.coverRotationDegrees}° ›", !settings.coverAutoRotateEnabled, Modifier.weight(1f)) {
                                        onUpdateSettings(settings.copy(coverAutoRotateEnabled = false, coverRotationDegrees = nextDeg))
                                        showActionHint("Đã xoay màn phụ sang ${nextDeg}°")
                                    }
                                    SheetActionChip("Đ.hướng", settings.virtualNavBarEnabled, Modifier.weight(0.9f)) {
                                        onUpdateSettings(settings.copy(virtualNavBarEnabled = !settings.virtualNavBarEnabled))
                                    }
                                    SheetActionChip("Cứu hộ #0", false, Modifier.weight(1f)) {
                                        FlipControlAccessibilityService.refreshInnerScreenSnapshotNow()
                                        InnerScreenRescueBridge.captureInnerDisplayFrameAsync("", "Màn hình trong")
                                        showActionHint("Đã chụp cửa sổ cứu hộ Display #0")
                                    }
                                }
                            }
                        }

                        // 4. NHÓM ĐA PHƯƠNG TIỆN (MEDIA CARD ONE UI 9)
                        item(key = "grp_media") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0x28FFFFFF))
                                    .clickable {
                                        controller.collapseImmediately()
                                        onOpenMusicPlayer()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(media.title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(media.artist, color = Color(0xFF94A3B8), fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                RoundMediaBtn(Icons.Outlined.SkipPrevious) {
                                    PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                                }
                                RoundMediaBtn(if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, highlight = true) {
                                    PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                                }
                                RoundMediaBtn(Icons.Outlined.SkipNext) {
                                    PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_NEXT)
                                }
                            }
                        }

                        // 5. NHÓM THÔNG BÁO THU GỌN (KHI DÙNG CHẾ ĐỘ GỘP CHUNG UNIFIED)
                        if (cfg.pullMode == TopPullMode.UNIFIED && notifications.isNotEmpty()) {
                            item(key = "grp_unified_notifs") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color(0x20FFFFFF))
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text("Thông báo gần nhất (${notifications.size})", color = Color(0xFF94A3B8), fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                                    notifications.take(3).forEach { n ->
                                        Text(
                                            "• ${n.appName}: ${n.title} — ${n.text}",
                                            color = Color(0xFFE2E8F0),
                                            fontSize = 9.8.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        // 6. NHÓM TÁC VỤ NHANH, ĐÓNG / ÉP DỪNG APP TREO, ĐIỀU HƯỚNG, SAMSUNG DeX & ALILY AI
                        item(key = "grp_nav_dex_ai") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                // Hàng ưu tiên cao nhất: luôn đóng / ép dừng được app đang chạy hoặc bị treo!
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    SheetActionChip("✕ Đóng app này", true, Modifier.weight(1.1f)) {
                                        controller.collapseImmediately()
                                        CoverTaskGuard.closeForegroundAppOnCoverAsync(
                                            context = context,
                                            coverDisplayId = targetCoverDisplayId,
                                            forceStopImmediately = false
                                        ) { _, msg -> showActionHint(msg) }
                                    }
                                    SheetActionChip("⚡ Ép dừng", false, Modifier.weight(0.9f)) {
                                        controller.collapseImmediately()
                                        CoverTaskGuard.closeForegroundAppOnCoverAsync(
                                            context = context,
                                            coverDisplayId = targetCoverDisplayId,
                                            forceStopImmediately = true
                                        ) { _, msg -> showActionHint(msg) }
                                    }
                                    SheetActionChip("● Màn chính", false, Modifier.weight(1f)) {
                                        controller.collapseImmediately()
                                        CoverTaskGuard.bringCoverLauncherToFront(context, targetCoverDisplayId)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    SheetActionChip("◀ Back", false, Modifier.weight(1f)) {
                                        controller.collapseImmediately()
                                        FlipControlAccessibilityService.performBack(targetCoverDisplayId)
                                    }
                                    val closeAll = rememberCloseAllButton(
                                        adbConnected = wirelessAdbState.isConnected,
                                        label = if (wirelessAdbState.isConnected) "▢ Đóng hết" else "▢ Xóa danh sách",
                                        warningLabel = "Chạm lại để đóng hẳn",
                                        onWarn = { showActionHint("Dữ liệu chưa lưu trong các ứng dụng sẽ mất.") }
                                    ) {
                                        controller.collapseImmediately()
                                        CoverTaskGuard.closeAllCoverAppsAsync(context, targetCoverDisplayId, wirelessAdbState.isConnected) { msg ->
                                            showActionHint(msg)
                                        }
                                    }
                                    SheetActionChip(closeAll.label, false, Modifier.weight(1f), closeAll.onClick)
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    SheetActionChip(
                                        if (displayProfile.hasExternalDexDisplay) "🖥 Mở DeX ✓" else "🖥 Xuất DeX",
                                        true, Modifier.weight(1f)
                                    ) {
                                        controller.collapseImmediately()
                                        if (displayProfile.hasExternalDexDisplay) onLaunchDex() else onOpenTvCast()
                                    }
                                    SheetActionChip("✦ Alily Giọng nói", true, Modifier.weight(1.2f)) {
                                        controller.collapseImmediately()
                                        onOpenAlilyAi(true)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // THANH KÉO ĐÁY (DRAG PILL): Vuốt ngược lên đóng bảng hoặc kéo xuống bung Nấc 2
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .pointerInput(Unit) {
                        var totalDy = 0f
                        detectVerticalDragGestures(
                            onDragStart = {
                                totalDy = 0f
                                controller.beginTopPull(controller.activeChannel, controller.dragOffsetPx)
                            },
                            onVerticalDrag = { _, dragAmount ->
                                totalDy += dragAmount
                                controller.updatePullOffset(controller.dragOffsetPx + dragAmount, cfg.hapticFeedbackEnabled)
                            },
                            onDragEnd = {
                                val pseudoVel = totalDy * 6f
                                if (abs(pseudoVel) > 380f && cfg.hapticFeedbackEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                controller.settleAfterDrag(pseudoVel)
                            }
                        )
                    }
                    .clickable {
                        if (controller.stage == PanelStage.PEEK) controller.snapTo(PanelStage.EXPANDED)
                        else controller.collapseImmediately()
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(46.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color(0x99FFFFFF))
                )
            }
        }
    }
}

@Composable
private fun HeaderIconBtn(icon: ImageVector, tint: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Color(0x28FFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun SplitSwitchPill(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Color(0xFF2563EB) else Color(0x22FFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OneUiWidePill(tile: VerticalQuickTileSpec, modifier: Modifier, onEditRequest: () -> Unit) {
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(if (tile.active) tile.activeTint.copy(alpha = 0.28f) else Color(0x22FFFFFF))
            .border(1.dp, if (tile.active) tile.activeTint else Color(0x24FFFFFF), RoundedCornerShape(22.dp))
            .combinedClickable(
                onClick = tile.onClick,
                onLongClick = { tile.onLongClick?.invoke() ?: onEditRequest() }
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier.size(30.dp).clip(CircleShape).background(if (tile.active) tile.activeTint else Color(0x33FFFFFF)),
            contentAlignment = Alignment.Center
        ) {
            Icon(tile.icon, null, tint = if (tile.active) Color(0xFF04101D) else Color.White, modifier = Modifier.size(16.dp))
        }
        Text(tile.label, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickCircleTile(tile: VerticalQuickTileSpec, modifier: Modifier, onEditRequest: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = tile.onClick,
                onLongClick = { tile.onLongClick?.invoke() ?: onEditRequest() }
            )
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (tile.active) tile.activeTint else Color(0x28FFFFFF)),
            contentAlignment = Alignment.Center
        ) {
            Icon(tile.icon, null, tint = if (tile.active) Color(0xFF04101D) else Color.White, modifier = Modifier.size(20.dp))
        }
        Text(tile.label, color = Color(0xFFE2E8F0), fontSize = 9.2.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun OneUiSliderBar(
    icon: ImageVector,
    label: String,
    value: Float,
    trailingTag: String,
    onTrailingClick: () -> Unit,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, label, tint = Color(0xFFBAE6FD), modifier = Modifier.size(17.dp))
        Slider(
            value = value.coerceIn(0f, 1f),
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color(0xFF38BDF8),
                inactiveTrackColor = Color(0x33FFFFFF)
            )
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0x2AFFFFFF))
                .clickable(onClick = onTrailingClick)
                .padding(horizontal = 7.dp, vertical = 4.dp)
        ) {
            Text(trailingTag, color = Color.White, fontSize = 9.2.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SheetActionChip(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(if (active) Color(0xFF2563EB) else Color(0x26FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 9.8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RoundMediaBtn(icon: ImageVector, highlight: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (highlight) Color.White else Color(0x2BFFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = if (highlight) Color(0xFF0B1120) else Color.White, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun MiniRoundStep(symbol: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color(0x33FFFFFF))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SheetSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, color = Color.White, fontSize = 10.5.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
