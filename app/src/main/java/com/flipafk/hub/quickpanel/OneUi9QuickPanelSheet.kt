package com.flipafk.hub.quickpanel

import android.media.AudioManager
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.flipafk.hub.cover.SafeRollbackWatchdog
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskNotificationItem
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.QuickToolId
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.pixdesk.AppllamaPalette
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import com.flipafk.hub.ui.pixdesk.PixChoiceRow
import com.flipafk.hub.ui.pixdesk.PixDivider
import com.flipafk.hub.ui.pixdesk.PixStepperRow
import com.flipafk.hub.ui.pixdesk.PixSwitchRow
import com.flipafk.hub.ui.pixdesk.fadeUnderHeader
import com.flipafk.hub.ui.rememberCloseAllButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay

private data class QuickTileSpec(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val active: Boolean,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null
)

/**
 * Bảng kéo từ cạnh trên của màn ngoài, theo màu của theme.
 * Kéo nhẹ: các nút đã ghim, độ sáng và thông báo mới nhất. Kéo hết: thêm nút, âm lượng, nhạc, thông báo và thao tác với app.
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
    val notifications by PixdeskNotificationListenerService.notifications.collectAsState()
    val media by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()
    val rollbackState by SafeRollbackWatchdog.state.collectAsState()
    val isFloatingKbOn by FlipControlAccessibilityService.floatingKeyboardActiveFlow.collectAsState()

    var isEditMode by remember { mutableStateOf(false) }
    var isPullSettingsOpen by remember { mutableStateOf(false) }
    var inlineStatusToast by remember { mutableStateOf<String?>(null) }

    var showAllTiles by remember { mutableStateOf(false) }
    val palette = AppllamaTheme.coverPaletteFor(settings)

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
            showAllTiles = false
        } else {
            quickActions.refreshNowAsync()
            PixdeskNotificationListenerService.refreshNow()
        }
    }

    BackHandler(enabled = controller.stage != PanelStage.COLLAPSED) {
        when {
            isEditMode -> {
                isEditMode = false
                isPullSettingsOpen = false
            }
            else -> controller.collapseImmediately()
        }
    }

    val hiddenY = -controller.expandedHeightPx
    val animatedY by animateFloatAsState(
        targetValue = when {
            controller.isDragging -> hiddenY + controller.dragOffsetPx
            controller.stage == PanelStage.COLLAPSED -> hiddenY
            else -> 0f
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "quick_panel_slide"
    )
    val translationY = (if (controller.isDragging) hiddenY + controller.dragOffsetPx else animatedY).coerceAtMost(0f)
    val progress = (1f - translationY / hiddenY).coerceIn(0f, 1f)

    if (controller.stage == PanelStage.COLLAPSED && !controller.isDragging && progress < 0.01f) {
        return
    }

    fun showActionHint(msg: String) {
        inlineStatusToast = msg
    }

    val tileRegistry = remember(toggleState, settings, isFloatingKbOn, displayProfile.hasExternalDexDisplay) {
        mapOf(
            QuickToolId.WIFI.id to QuickTileSpec(
                QuickToolId.WIFI.id, "Wi-Fi", Icons.Outlined.Wifi, toggleState.wifiConnected,
                onClick = { quickActions.toggleWifiDirect(onRefreshed = { quickActions.refreshNowAsync() }) },
                onLongClick = { quickActions.openWifiDetail() }
            ),
            QuickToolId.BLUETOOTH.id to QuickTileSpec(
                QuickToolId.BLUETOOTH.id, "Bluetooth", Icons.Outlined.Bluetooth, toggleState.bluetoothEnabled,
                onClick = { quickActions.toggleBluetoothDirect(onRefreshed = { quickActions.refreshNowAsync() }) },
                onLongClick = { quickActions.openBluetoothDetail() }
            ),
            QuickToolId.MOBILE_DATA.id to QuickTileSpec(
                QuickToolId.MOBILE_DATA.id, "Dữ liệu", Icons.Outlined.SwapVert, toggleState.mobileDataConnected,
                onClick = { quickActions.toggleMobileDataDirect(onRefreshed = { quickActions.refreshNowAsync() }) },
                onLongClick = { quickActions.openMobileDataDetail() }
            ),
            QuickToolId.HOTSPOT.id to QuickTileSpec(
                QuickToolId.HOTSPOT.id, "Điểm phát", Icons.Outlined.WifiTethering, toggleState.hotspotEnabled,
                onClick = { quickActions.toggleHotspotDirect(onRefreshed = { quickActions.refreshNowAsync() }) },
                onLongClick = { quickActions.openHotspotDetail() }
            ),
            QuickToolId.DND.id to QuickTileSpec(
                QuickToolId.DND.id, "Không phiền", Icons.Outlined.DoNotDisturbOn, toggleState.dndEnabled,
                onClick = { quickActions.toggleDnd(); quickActions.refreshNowAsync() },
                onLongClick = { quickActions.openDndPolicySettings() }
            ),
            QuickToolId.FLASHLIGHT.id to QuickTileSpec(
                QuickToolId.FLASHLIGHT.id, "Đèn pin",
                if (toggleState.flashlightOn) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
                toggleState.flashlightOn,
                onClick = { quickActions.toggleFlashlight(); quickActions.refreshNowAsync() }
            ),
            QuickToolId.AUTO_ROTATE.id to QuickTileSpec(
                QuickToolId.AUTO_ROTATE.id,
                if (settings.coverAutoRotateEnabled) "Tự xoay" else "Khóa xoay",
                if (settings.coverAutoRotateEnabled) Icons.Outlined.ScreenRotation else Icons.Outlined.ScreenLockRotation,
                settings.coverAutoRotateEnabled,
                onClick = {
                    val next = !settings.coverAutoRotateEnabled
                    quickActions.setAutoRotateDirect(next)
                    showActionHint(if (next) "Đã bật Tự xoay của máy" else "Đã khóa xoay của máy")
                }
            ),
            QuickToolId.SOUND.id to QuickTileSpec(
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
                toggleState.ringerMode != AudioManager.RINGER_MODE_SILENT,
                onClick = { quickActions.cycleSoundMode(); quickActions.refreshNowAsync() },
                onLongClick = { quickActions.openSoundOutputSettings() }
            ),
            QuickToolId.POWER_SAVE.id to QuickTileSpec(
                QuickToolId.POWER_SAVE.id, "Tiết kiệm pin", Icons.Outlined.BatterySaver, toggleState.powerSaveEnabled,
                onClick = { quickActions.togglePowerSavingDirect(onRefreshed = { quickActions.refreshNowAsync() }) }
            ),
            QuickToolId.LOCATION.id to QuickTileSpec(
                QuickToolId.LOCATION.id, "Vị trí", Icons.Outlined.LocationOn, toggleState.locationEnabled,
                onClick = { quickActions.toggleLocationDirect(onRefreshed = { quickActions.refreshNowAsync() }) }
            ),
            QuickToolId.NFC.id to QuickTileSpec(
                QuickToolId.NFC.id, "NFC", Icons.Outlined.Nfc, toggleState.nfcEnabled,
                onClick = { quickActions.toggleNfcDirect(onRefreshed = { quickActions.refreshNowAsync() }) }
            ),
            QuickToolId.DARK_MODE.id to QuickTileSpec(
                QuickToolId.DARK_MODE.id, "Chế độ tối", Icons.Outlined.DarkMode, toggleState.darkModeEnabled,
                onClick = { quickActions.toggleDarkModeDirect(onRefreshed = { quickActions.refreshNowAsync() }) }
            ),
            QuickToolId.DEX_TV_CAST.id to QuickTileSpec(
                QuickToolId.DEX_TV_CAST.id,
                if (displayProfile.hasExternalDexDisplay) "DeX: đã cắm" else "DeX và TV",
                Icons.Outlined.CastConnected,
                displayProfile.hasExternalDexDisplay,
                onClick = {
                    controller.collapseImmediately()
                    if (displayProfile.hasExternalDexDisplay) onLaunchDex() else onOpenTvCast()
                },
                onLongClick = { controller.collapseImmediately(); onOpenTvCast() }
            ),
            QuickToolId.LILY_AI.id to QuickTileSpec(
                QuickToolId.LILY_AI.id, "Lily AI", Icons.Outlined.AutoAwesome, false,
                onClick = { controller.collapseImmediately(); onOpenAlilyAi(false) },
                onLongClick = { controller.collapseImmediately(); onOpenAlilyAi(true) }
            ),
            QuickToolId.DRIVING_MODE.id to QuickTileSpec(
                QuickToolId.DRIVING_MODE.id, "Lái xe", Icons.Outlined.DirectionsCar, false,
                onClick = { controller.collapseImmediately(); onOpenDrivingMode() }
            ),
            QuickToolId.FLOATING_KB.id to QuickTileSpec(
                QuickToolId.FLOATING_KB.id, "Bàn phím", Icons.Outlined.Keyboard, isFloatingKbOn,
                onClick = {
                    val ok = FlipControlAccessibilityService.toggleFloatingKeyboard(targetCoverDisplayId)
                    showActionHint(if (ok) "Đã đổi bàn phím nổi" else "Cần bật Trợ năng để hiện Bàn phím nổi")
                }
            ),
            QuickToolId.INNER_LOCK.id to QuickTileSpec(
                QuickToolId.INNER_LOCK.id, "Khoá màn trong", Icons.Outlined.DoNotTouch, settings.deadInnerScreenLockEnabled,
                onClick = {
                    if (settings.deadInnerScreenLockEnabled) {
                        DeviceFoldStateMachine.setManualInnerBrokenLock(false)
                        onUpdateSettings(settings.copy(deadInnerScreenLockEnabled = false, innerTouchLocked = false))
                        DeviceFoldStateMachine.dispatchRestoreInnerImmediately()
                        showActionHint("Đã mở khoá màn trong")
                    } else {
                        showActionHint("Bật ở Cài đặt, mục Quyền và cứu hộ")
                    }
                }
            ),
            QuickToolId.SCREENSHOT.id to QuickTileSpec(
                QuickToolId.SCREENSHOT.id, "Chụp hình", Icons.Outlined.Screenshot, false,
                onClick = {
                    controller.collapseImmediately()
                    FlipControlAccessibilityService.performTakeScreenshot()
                }
            ),
            QuickToolId.LOCK_SCREEN.id to QuickTileSpec(
                QuickToolId.LOCK_SCREEN.id, "Tắt màn", Icons.Outlined.PowerSettingsNew, false,
                onClick = {
                    controller.collapseImmediately()
                    FlipControlAccessibilityService.performLockScreen()
                }
            ),
            QuickToolId.WIRELESS_ADB.id to QuickTileSpec(
                QuickToolId.WIRELESS_ADB.id, "Gỡ lỗi Wi-Fi", Icons.Outlined.WifiLock, toggleState.wirelessAdbConnected,
                onClick = { controller.collapseImmediately(); onOpenWirelessAdb() },
                onLongClick = { quickActions.openWirelessDebuggingSettings() }
            )
        )
    }

    val safeTopInset = WindowInsets.displayCutout.asPaddingValues().calculateTopPadding()
    val timeText = remember(toggleState.batteryPercent, toggleState.isCharging) {
        SimpleDateFormat("HH:mm · EEEE, d/M", Locale("vi", "VN")).format(Date())
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress * 0.6f }
                .background(Color.Black)
                .clickable { controller.collapseImmediately() }
        )

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(top = safeTopInset)
                .graphicsLayer { this.translationY = translationY }
                .clip(RoundedCornerShape(bottomStart = 26.dp, bottomEnd = 26.dp))
                .background(palette.surface.copy(alpha = 1f))
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (isEditMode) "Sắp xếp bảng" else "$timeText · ${toggleState.batteryPercent}%",
                    color = palette.labelPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp)
                )
                if (isEditMode) {
                    HeaderButton(Icons.Outlined.Check, "Xong", palette) {
                        isEditMode = false
                        isPullSettingsOpen = false
                    }
                } else {
                    HeaderButton(Icons.Outlined.Edit, "Sắp xếp bảng", palette) {
                        isEditMode = true
                        controller.snapTo(PanelStage.EXPANDED)
                    }
                    HeaderButton(Icons.Outlined.Settings, "Cài đặt", palette) {
                        controller.collapseImmediately()
                        onOpenCoverSettingsTab()
                    }
                }
            }

            if (isEditMode) {
                PanelTabs(listOf(false to "Các nút", true to "Cách kéo"), isPullSettingsOpen, palette) { isPullSettingsOpen = it }
            } else if (cfg.pullMode == TopPullMode.SPLIT_PULL) {
                PanelTabs(
                    listOf(false to "Điều khiển", true to "Thông báo"),
                    controller.activeChannel == PullChannel.NOTIFICATIONS,
                    palette
                ) { controller.switchChannel(if (it) PullChannel.NOTIFICATIONS else PullChannel.QUICK_PANEL) }
            }

            AnimatedVisibility(visible = inlineStatusToast != null) {
                inlineStatusToast?.let { message ->
                    Text(message, color = palette.labelSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
                }
            }

            AnimatedVisibility(visible = rollbackState.isAwaitingConfirm) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Trả về cỡ cũ sau ${rollbackState.secondsRemaining} giây",
                        color = palette.labelPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 4.dp)
                    )
                    PanelTextButton("Trả về", false, palette) {
                        SafeRollbackWatchdog.rollbackNow()
                        onUpdateSettings(settings.copy(coverCutoutMode = CoverCutoutRatioMode.SAFE_AREA.id))
                    }
                    PanelTextButton("Giữ", true, palette) { SafeRollbackWatchdog.confirmKeepChanges() }
                }
            }

            if (controller.stage == PanelStage.PEEK && !isEditMode) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    cfg.pinnedPeekIds.mapNotNull { tileRegistry[it] }.take(6).forEach { tile ->
                        PanelTile(tile, palette, Modifier.weight(1f))
                    }
                }
                BrightnessSlider(toggleState, quickActions, palette)
                notifications.firstOrNull()?.let { latest ->
                    PanelCard(palette, Modifier.clickable { controller.snapTo(PanelStage.EXPANDED) }) { NotificationLine(latest, palette) }
                }
            } else {
                val listState = rememberLazyListState()
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false).fadeUnderHeader(listState),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isEditMode && isPullSettingsOpen) {
                        item(key = "pull_settings") { PullSettings(cfg, palette) }
                    } else if (isEditMode) {
                        item(key = "edit_help") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Ghim 4 đến 6 nút để hiện khi kéo nhẹ",
                                    color = palette.labelTertiary, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(start = 4.dp)
                                )
                                PanelTextButton("Mặc định", false, palette) { QuickTileOrderStore.resetDefaults(context) }
                            }
                        }
                        items(cfg.orderedTileIds.size, key = { "ed_${cfg.orderedTileIds[it]}" }) { index ->
                            tileRegistry[cfg.orderedTileIds[index]]?.let { tile ->
                                EditTileRow(tile, index, cfg, palette) { showActionHint("Cần ghim từ 4 đến 6 nút") }
                            }
                        }
                    } else if (controller.activeChannel == PullChannel.NOTIFICATIONS) {
                        if (notifications.isEmpty()) {
                            item {
                                Text(
                                    "Chưa có thông báo mới",
                                    color = palette.labelTertiary, fontSize = 13.sp,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        items(notifications.size, key = { notifications[it].key }) { index ->
                            PanelCard(palette) { NotificationLine(notifications[index], palette) }
                        }
                    } else {
                        item(key = "tiles") {
                            val tiles = cfg.orderedTileIds.filterNot { it in cfg.hiddenTileIds }.mapNotNull { tileRegistry[it] }
                            val shown = if (showAllTiles) tiles else tiles.take(COMPACT_TILE_COUNT)
                            PanelCard(palette) {
                                shown.chunked(4).forEach { row ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        row.forEach { PanelTile(it, palette, Modifier.weight(1f)) }
                                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                                if (tiles.size > COMPACT_TILE_COUNT) {
                                    Text(
                                        text = if (showAllTiles) "Thu gọn" else "Xem thêm ${tiles.size - COMPACT_TILE_COUNT} nút",
                                        color = palette.accent,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(CircleShape)
                                            .clickable { showAllTiles = !showAllTiles }
                                            .padding(vertical = 7.dp)
                                    )
                                }
                            }
                        }
                        item(key = "sliders") {
                            PanelCard(palette) {
                                BrightnessSlider(toggleState, quickActions, palette)
                                PanelSlider(
                                    icon = Icons.Outlined.VolumeUp,
                                    label = "Âm lượng",
                                    value = toggleState.mediaVolumeFraction,
                                    trailing = "${(toggleState.mediaVolumeFraction * 100).toInt()}%",
                                    trailingActive = false,
                                    palette = palette,
                                    onTrailingClick = { quickActions.openSoundOutputSettings() },
                                    onValueChange = { quickActions.setMediaVolumeFraction(it) }
                                )
                            }
                        }
                        if (media.hasActiveSession || media.isPlaying) {
                            item(key = "media") {
                                PanelCard(palette, Modifier.clickable { controller.collapseImmediately(); onOpenMusicPlayer() }) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TwoLines(media.title, media.artist, palette, Modifier.weight(1f))
                                        HeaderButton(Icons.Outlined.SkipPrevious, "Bài trước", palette) {
                                            PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                                        }
                                        HeaderButton(if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, "Phát hoặc dừng", palette) {
                                            PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                                        }
                                        HeaderButton(Icons.Outlined.SkipNext, "Bài tiếp", palette) {
                                            PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_NEXT)
                                        }
                                    }
                                }
                            }
                        }
                        if (cfg.pullMode == TopPullMode.UNIFIED && notifications.isNotEmpty()) {
                            item(key = "notifications") {
                                PanelCard(palette) {
                                    notifications.take(3).forEachIndexed { index, notification ->
                                        if (index > 0) PixDivider(palette)
                                        NotificationLine(notification, palette)
                                    }
                                }
                            }
                        }
                        item(key = "app_actions") {
                            val closeAll = rememberCloseAllButton(
                                adbConnected = wirelessAdbState.isConnected,
                                label = if (wirelessAdbState.isConnected) "Đóng hết" else "Xoá danh sách",
                                warningLabel = "Chạm lần nữa",
                                onWarn = { showActionHint("Dữ liệu chưa lưu trong các ứng dụng sẽ mất") }
                            ) {
                                controller.collapseImmediately()
                                CoverTaskGuard.closeAllCoverAppsAsync(context, targetCoverDisplayId, wirelessAdbState.isConnected, ::showActionHint)
                            }
                            fun closeCurrentApp(force: Boolean) {
                                controller.collapseImmediately()
                                CoverTaskGuard.closeForegroundAppOnCoverAsync(
                                    context = context,
                                    coverDisplayId = targetCoverDisplayId,
                                    forceStopImmediately = force
                                ) { _, message -> showActionHint(message) }
                            }
                            val appActions = listOf(
                                QuickTileSpec("back", "Quay lại", Icons.AutoMirrored.Outlined.ArrowBack, false, onClick = {
                                    controller.collapseImmediately()
                                    FlipControlAccessibilityService.performBack(targetCoverDisplayId)
                                }),
                                QuickTileSpec("home", "Màn chính", Icons.Outlined.Home, false, onClick = {
                                    controller.collapseImmediately()
                                    CoverTaskGuard.bringCoverLauncherToFront(context, targetCoverDisplayId)
                                }),
                                QuickTileSpec(
                                    "close", "Đóng app", Icons.Outlined.Close, false,
                                    onClick = { closeCurrentApp(force = false) },
                                    onLongClick = { closeCurrentApp(force = true) }
                                ),
                                QuickTileSpec("close_all", closeAll.label, Icons.Outlined.ClearAll, false, onClick = closeAll.onClick)
                            )
                            PanelCard(palette) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    appActions.forEach { PanelTile(it, palette, Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }

            // Vuốt lên để đóng, kéo xuống để mở hết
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
                Box(Modifier.width(44.dp).height(4.dp).clip(CircleShape).background(palette.labelTertiary.copy(alpha = 0.6f)))
            }
        }
    }
}

/** Số nút hiện sẵn khi mở hết bảng, còn lại nằm sau "Xem thêm". */
internal const val COMPACT_TILE_COUNT = 8

@Composable
private fun PanelCard(palette: AppllamaPalette, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.lensCard)
            .then(modifier)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        content = content
    )
}

@Composable
private fun HeaderButton(icon: ImageVector, description: String, palette: AppllamaPalette, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(38.dp).clip(CircleShape).background(palette.surfaceRaised).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, description, Modifier.size(19.dp), tint = palette.labelPrimary)
    }
}

@Composable
private fun PanelTextButton(label: String, primary: Boolean, palette: AppllamaPalette, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (primary) palette.accentInk else palette.labelPrimary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (primary) palette.accent else palette.surfaceRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    )
}

@Composable
private fun PanelTabs(
    tabs: List<Pair<Boolean, String>>,
    selected: Boolean,
    palette: AppllamaPalette,
    onSelect: (Boolean) -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth().clip(CircleShape).background(palette.surfaceRaised).padding(3.dp)) {
        tabs.forEach { (value, label) ->
            val active = value == selected
            Text(
                text = label,
                color = if (active) palette.accentInk else palette.labelPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (active) palette.accent else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(vertical = 7.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PanelTile(tile: QuickTileSpec, palette: AppllamaPalette, modifier: Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = tile.onClick, onLongClick = tile.onLongClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier.size(44.dp).clip(CircleShape).background(if (tile.active) palette.accent else palette.surfaceRaised),
            contentAlignment = Alignment.Center
        ) {
            Icon(tile.icon, null, Modifier.size(21.dp), tint = if (tile.active) palette.accentInk else palette.labelPrimary)
        }
        Text(tile.label, color = palette.labelPrimary, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TwoLines(title: String, body: String, palette: AppllamaPalette, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(title, color = palette.labelPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(body, color = palette.labelTertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun NotificationLine(notification: PixdeskNotificationItem, palette: AppllamaPalette) {
    TwoLines("${notification.appName}: ${notification.title}", notification.text, palette)
}

@Composable
private fun BrightnessSlider(toggleState: SystemToggleState, quickActions: QuickActionsController, palette: AppllamaPalette) {
    PanelSlider(
        icon = Icons.Outlined.Brightness6,
        label = "Độ sáng",
        value = toggleState.systemBrightnessFraction,
        trailing = "Tự động",
        trailingActive = toggleState.autoBrightnessEnabled,
        palette = palette,
        onTrailingClick = {
            quickActions.toggleAutoBrightness()
            quickActions.refreshNowAsync()
        },
        onValueChange = { quickActions.setSystemBrightnessFraction(it) }
    )
}

@Composable
private fun PanelSlider(
    icon: ImageVector,
    label: String,
    value: Float,
    trailing: String,
    trailingActive: Boolean,
    palette: AppllamaPalette,
    onTrailingClick: () -> Unit,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, label, Modifier.size(20.dp), tint = palette.labelSecondary)
        Slider(
            value = value.coerceIn(0f, 1f),
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = palette.accent,
                activeTrackColor = palette.accent,
                inactiveTrackColor = palette.surfaceRaised
            )
        )
        Text(
            text = trailing,
            color = if (trailingActive) palette.accentInk else palette.labelPrimary,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier
                .width(66.dp)
                .clip(CircleShape)
                .background(if (trailingActive) palette.accent else palette.surfaceRaised)
                .clickable(onClick = onTrailingClick)
                .padding(vertical = 6.dp)
        )
    }
}

@Composable
private fun PullSettings(cfg: QuickPanelUserConfig, palette: AppllamaPalette) {
    val context = LocalContext.current
    fun change(transform: (QuickPanelUserConfig) -> QuickPanelUserConfig) {
        QuickTileOrderStore.update(context, transform)
        FlipControlAccessibilityService.syncCoverConfig()
    }
    PanelCard(palette) {
        PixChoiceRow("Khi kéo xuống", TopPullMode.entries.map { it to it.label }, cfg.pullMode, palette) { mode ->
            change { it.copy(pullMode = mode) }
        }
        PixChoiceRow("Vùng nhận thao tác kéo", TopTriggerSpanMode.entries.map { it to it.label }, cfg.triggerSpanMode, palette) { span ->
            change { it.copy(triggerSpanMode = span) }
        }
        PixStepperRow(
            title = "Độ dày vùng kéo",
            value = "${cfg.triggerHeightDp}",
            palette = palette,
            onMinus = { change { it.copy(triggerHeightDp = it.triggerHeightDp - 4) } },
            onPlus = { change { it.copy(triggerHeightDp = it.triggerHeightDp + 4) } }
        )
        PixSwitchRow("Ưu tiên bảng của Pixdesk", "Thay cho bảng của máy", cfg.prioritizeAppPanel, palette) { on ->
            change { it.copy(prioritizeAppPanel = on) }
        }
        PixSwitchRow("Rung khi kéo", null, cfg.hapticFeedbackEnabled, palette) { on -> change { it.copy(hapticFeedbackEnabled = on) } }
        PixSwitchRow("Nút chấm để mở bảng", null, cfg.showFallbackMiniDot, palette) { on -> change { it.copy(showFallbackMiniDot = on) } }
    }
}

@Composable
private fun EditTileRow(tile: QuickTileSpec, index: Int, cfg: QuickPanelUserConfig, palette: AppllamaPalette, onPinRefused: () -> Unit) {
    val context = LocalContext.current
    val pinned = tile.id in cfg.pinnedPeekIds
    val hidden = tile.id in cfg.hiddenTileIds
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.lensCard)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val ink = if (hidden) palette.labelTertiary else palette.labelPrimary
        Icon(tile.icon, null, Modifier.size(19.dp), tint = ink)
        Text(
            tile.label, color = ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 10.dp)
        )
        EditButton(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, "Ghim", if (pinned) palette.accent else palette.labelTertiary) {
            if (!QuickTileOrderStore.togglePinForStage1(context, tile.id)) onPinRefused()
        }
        EditButton(Icons.Outlined.KeyboardArrowUp, "Lên", palette.labelPrimary) {
            if (index > 0) QuickTileOrderStore.moveTile(context, index, index - 1)
        }
        EditButton(Icons.Outlined.KeyboardArrowDown, "Xuống", palette.labelPrimary) {
            if (index < cfg.orderedTileIds.lastIndex) QuickTileOrderStore.moveTile(context, index, index + 1)
        }
        EditButton(if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (hidden) "Hiện" else "Ẩn", ink) {
            QuickTileOrderStore.toggleHiddenTile(context, tile.id)
        }
    }
}

@Composable
private fun EditButton(icon: ImageVector, description: String, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, Modifier.size(20.dp), tint = tint)
    }
}
