package com.flipafk.hub.ui.pixdesk

import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.CoverAspectPreset
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.QuickToolId
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService

/** Số hàng nút nhanh hiện sẵn, phần còn lại nằm sau "Xem thêm". */
private const val COLLAPSED_TILE_ROWS = 3

private data class PixTile(
    val icon: ImageVector,
    val label: String,
    val active: Boolean,
    val onClick: () -> Unit,
    val onLongClick: () -> Unit = onClick
)

/**
 * Màn hình Cài đặt nhanh & Tuỳ chỉnh Pixdesk v21 (One UI 9):
 * - Phản hồi tức thì 0ms qua QuickActionsController.stateFlow + BroadcastReceiver
 * - Thẻ Media/Audio + Thanh Độ sáng & Âm lượng trực tiếp
 * - Lưới 16 ô Quick Settings đầy đủ (Wi-Fi, BT, 4G, Điểm phát, Đèn pin, Tự xoay, DND, Vị trí, Máy bay, Khoá màn trong, Gỡ lỗi Wi-Fi, Thanh điều hướng, Âm thanh, Tiết kiệm pin, Phím ảo DeX, VI Telex/EN)
 * - Tuỳ chỉnh Bàn phím EN/VI Telex (cả nhập máy IME & phím ảo DeX), cỡ biểu tượng trong suốt 50%–160%, DPI One UI 9 DeX
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PixdeskQuickSettingsScreen(
    settings: PixdeskSettings,
    displayProfile: DisplayProfile,
    toggleState: SystemToggleState,
    mediaSnapshot: MediaPlaybackSnapshot,
    quickActions: QuickActionsController,
    widthDp: Int,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onRefreshToggles: () -> Unit,
    onSetWindowBrightness: (Float) -> Unit = {},
    onToggleInnerLock: (Boolean) -> Unit,
    onToggleNavBarOverlay: () -> Unit,
    onOpenWallpaperDialog: () -> Unit,
    onOpenHiddenAppsDialog: () -> Unit,
    onOpenFullPixdeskSettings: () -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onOpenWirelessAdbDialog: () -> Unit = onOpenPermissionWizard,
    onOpenDrivingMode: () -> Unit = {},
    onOpenLilyAi: () -> Unit = {},
    onOpenTvCast: () -> Unit = {}
) {
    val context = LocalContext.current
    val floatingKbActive by FlipControlAccessibilityService.floatingKeyboardActiveFlow.collectAsState()
    val virtualNavActive by FlipControlAccessibilityService.virtualNavBarActiveFlow.collectAsState()
    val isAppllama = settings.uiStyle.isAppllama
    val palette = AppllamaTheme.paletteFor(settings)
    val isDark = if (isAppllama) palette.isDark else settings.wallpaperPreset.isDark
    val cardBg = if (isAppllama) palette.lensCard else PixdeskColors.cardSurface(isDark)
    val btnBg = if (isAppllama) palette.surfaceRaised else PixdeskColors.softButtonSurface(isDark)
    val textMain = if (isAppllama) palette.labelPrimary else PixdeskColors.primaryText(isDark)
    val textSub = if (isAppllama) palette.labelSecondary else PixdeskColors.secondaryText(isDark)
    val cardBorderMod = Modifier

    val columns = if (widthDp < 270) 2 else 4
    val preferredKbDisplayId = displayProfile.externalDisplayId ?: displayProfile.displayId
    var editingTools by remember { mutableStateOf(false) }
    var showAllTiles by rememberSaveable { mutableStateOf(false) }

    val allTilesById: Map<String, PixTile> = mapOf(
        QuickToolId.WIFI.id to PixTile(
            icon = Icons.Outlined.Wifi,
            label = "Wi-Fi",
            active = toggleState.wifiConnected,
            onClick = { quickActions.toggleWifiDirect(onRefreshToggles, onOpenPermissionWizard) },
            onLongClick = { quickActions.openWifiDetail() }
        ),
        QuickToolId.BLUETOOTH.id to PixTile(
            icon = Icons.Outlined.Bluetooth,
            label = "Bluetooth",
            active = toggleState.bluetoothEnabled,
            onClick = { quickActions.toggleBluetoothDirect(onRefreshToggles, onOpenPermissionWizard) },
            onLongClick = { quickActions.openBluetoothDetail() }
        ),
        QuickToolId.MOBILE_DATA.id to PixTile(
            icon = Icons.Outlined.SwapVert,
            label = "Dữ liệu",
            active = toggleState.mobileDataConnected,
            onClick = { quickActions.toggleMobileDataDirect(onRefreshToggles, onOpenPermissionWizard) },
            onLongClick = { quickActions.openMobileDataDetail() }
        ),
        QuickToolId.HOTSPOT.id to PixTile(
            icon = Icons.Outlined.WifiTethering,
            label = "Điểm truy cập",
            active = toggleState.hotspotEnabled,
            onClick = { quickActions.toggleHotspotDirect(onRefreshToggles, onOpenPermissionWizard) },
            onLongClick = { quickActions.openHotspotDetail() }
        ),
        QuickToolId.FLASHLIGHT.id to PixTile(
            icon = if (toggleState.flashlightOn) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
            label = if (toggleState.flashlightOn && toggleState.maxTorchStrength > 1) "Đèn pin (${toggleState.torchStrength})" else "Đèn pin",
            active = toggleState.flashlightOn,
            onClick = { quickActions.toggleFlashlight(); onRefreshToggles() }
        ),
        QuickToolId.AUTO_ROTATE.id to PixTile(
            icon = if (settings.coverAutoRotateEnabled) Icons.Outlined.ScreenRotation else Icons.Outlined.ScreenLockRotation,
            label = "Tự xoay",
            active = settings.coverAutoRotateEnabled,
            onClick = {
                val nextAuto = !settings.coverAutoRotateEnabled
                quickActions.setAutoRotateDirect(nextAuto, onOpenPermissionWizard)
                onRefreshToggles()
                Toast.makeText(
                    context,
                    if (nextAuto) "Đã BẬT tự xoay — xoay hướng nào màn hình chủ động xoay hướng đó" else "Đã TẮT tự xoay màn hình",
                    Toast.LENGTH_SHORT
                ).show()
            }
        ),
        QuickToolId.DND.id to PixTile(
            icon = Icons.Outlined.DoNotDisturbOn,
            label = "Không phiền",
            active = toggleState.dndEnabled,
            onClick = { quickActions.toggleDnd(onOpenPermissionWizard); onRefreshToggles() },
            onLongClick = { quickActions.openDndPolicySettings() }
        ),
        QuickToolId.DRIVING_MODE.id to PixTile(
            icon = Icons.Outlined.DirectionsCar,
            label = "Lái xe",
            active = false,
            onClick = onOpenDrivingMode
        ),
        QuickToolId.LILY_AI.id to PixTile(
            icon = Icons.Outlined.AutoAwesome,
            label = "Lily AI",
            active = false,
            onClick = onOpenLilyAi
        ),
        QuickToolId.COVER_ASPECT.id to PixTile(
            icon = Icons.Outlined.AspectRatio,
            label = "Khung Auto",
            active = true,
            onClick = {
                onUpdateSettings(settings.copy(coverAspectPreset = CoverAspectPreset.NATIVE))
                WirelessAdbEngine.forceResetCoverDisplayToFactoryAsync(displayProfile.coverDisplayId) { _, msg ->
                    Toast.makeText(context, "Khung hình tự động Auto: $msg", Toast.LENGTH_SHORT).show()
                }
            }
        ),
        QuickToolId.LOCATION.id to PixTile(
            icon = Icons.Outlined.LocationOn,
            label = "Vị trí",
            active = toggleState.locationEnabled,
            onClick = { quickActions.toggleLocationDirect(onRefreshToggles, onOpenPermissionWizard) },
            onLongClick = { quickActions.openLocationDetail() }
        ),
        QuickToolId.AIRPLANE.id to PixTile(
            icon = Icons.Outlined.AirplanemodeActive,
            label = "Máy bay",
            active = toggleState.airplaneModeOn,
            onClick = { quickActions.toggleAirplaneDirect(onRefreshToggles, onOpenPermissionWizard) },
            onLongClick = { quickActions.openAirplaneDetail() }
        ),
        QuickToolId.NFC.id to PixTile(
            icon = Icons.Outlined.Nfc,
            label = "NFC",
            active = toggleState.nfcEnabled,
            onClick = { quickActions.toggleNfcDirect(onRefreshToggles, onOpenPermissionWizard) },
            onLongClick = { quickActions.openNfcDetail() }
        ),
        QuickToolId.DARK_MODE.id to PixTile(
            icon = Icons.Outlined.DarkMode,
            label = "Chế độ tối",
            active = toggleState.darkModeEnabled,
            onClick = { quickActions.toggleDarkModeDirect(onRefreshToggles, onOpenPermissionWizard) },
            onLongClick = { quickActions.openDisplaySettings() }
        ),
        QuickToolId.SCREENSHOT.id to PixTile(
            icon = Icons.Outlined.Screenshot,
            label = "Chụp màn",
            active = false,
            onClick = {
                if (!FlipControlAccessibilityService.performTakeScreenshot()) {
                    Toast.makeText(context, "Bật Trợ năng 'Pixdesk Quick Control' để chụp màn hình 1 chạm", Toast.LENGTH_SHORT).show()
                    onOpenPermissionWizard()
                }
            }
        ),
        QuickToolId.LOCK_SCREEN.id to PixTile(
            icon = Icons.Outlined.PowerSettingsNew,
            label = "Khoá màn",
            active = false,
            onClick = {
                if (!FlipControlAccessibilityService.performLockScreen()) {
                    Toast.makeText(context, "Bật Trợ năng 'Pixdesk Quick Control' để khoá màn hình 1 chạm", Toast.LENGTH_SHORT).show()
                    onOpenPermissionWizard()
                }
            }
        ),
        QuickToolId.INNER_LOCK.id to PixTile(
            icon = Icons.Outlined.DoNotTouch,
            label = "Khoá trong",
            active = settings.innerTouchLocked,
            onClick = { onToggleInnerLock(!settings.innerTouchLocked) }
        ),
        QuickToolId.WIRELESS_ADB.id to PixTile(
            icon = Icons.Outlined.WifiLock,
            label = "Gỡ lỗi Wi-Fi",
            active = toggleState.wirelessAdbConnected,
            onClick = onOpenWirelessAdbDialog
        ),
        QuickToolId.DEX_TV_CAST.id to PixTile(
            icon = Icons.Outlined.CastConnected,
            label = if (displayProfile.hasExternalDexDisplay) "DeX TV ✓" else "Chiếu TV DeX",
            active = displayProfile.hasExternalDexDisplay,
            onClick = onOpenTvCast
        ),
        QuickToolId.VIRTUAL_NAV.id to PixTile(
            icon = Icons.Outlined.Home,
            label = "Điều hướng",
            active = virtualNavActive || toggleState.virtualNavBarOn || settings.virtualNavBarEnabled,
            onClick = onToggleNavBarOverlay,
            onLongClick = {
                FlipControlAccessibilityService.toggleFloatingKeyboard(preferredKbDisplayId)
            }
        ),
        QuickToolId.SOUND.id to PixTile(
            icon = when (toggleState.ringerMode) {
                android.media.AudioManager.RINGER_MODE_SILENT -> Icons.Outlined.VolumeOff
                android.media.AudioManager.RINGER_MODE_VIBRATE -> Icons.Outlined.Vibration
                else -> Icons.Outlined.VolumeUp
            },
            label = when (toggleState.ringerMode) {
                android.media.AudioManager.RINGER_MODE_SILENT -> "Im lặng"
                android.media.AudioManager.RINGER_MODE_VIBRATE -> "Rung"
                else -> "Âm thanh"
            },
            active = toggleState.ringerMode != android.media.AudioManager.RINGER_MODE_SILENT,
            onClick = { quickActions.cycleSoundMode(); onRefreshToggles() },
            onLongClick = { quickActions.openSoundOutputSettings() }
        ),
        QuickToolId.POWER_SAVE.id to PixTile(
            icon = Icons.Outlined.BatterySaver,
            label = "Tiết kiệm pin",
            active = toggleState.powerSaveEnabled,
            onClick = { quickActions.togglePowerSavingDirect(onRefreshToggles, onOpenPermissionWizard) },
            onLongClick = { quickActions.openBatterySaverDetail() }
        ),
        QuickToolId.FLOATING_KB.id to PixTile(
            icon = Icons.Outlined.Keyboard,
            label = "Phím ảo",
            active = floatingKbActive,
            onClick = {
                if (!FlipControlAccessibilityService.toggleFloatingKeyboard(preferredKbDisplayId)) {
                    Toast.makeText(context, "Bật Trợ năng 'Pixdesk Quick Control' để mở Bàn phím ảo EN/VI trên DeX", Toast.LENGTH_LONG).show()
                    onOpenPermissionWizard()
                }
            },
            onLongClick = { quickActions.showInputMethodPicker() }
        ),
        QuickToolId.KB_LANG.id to PixTile(
            icon = Icons.Outlined.Translate,
            label = if (settings.keyboardVietnameseTelex) "VI · Telex" else "EN · English",
            active = settings.keyboardVietnameseTelex,
            onClick = {
                val nextVi = !settings.keyboardVietnameseTelex
                onUpdateSettings(settings.copy(keyboardVietnameseTelex = nextVi))
                Toast.makeText(
                    context,
                    if (nextVi) "Bàn phím: Tiếng Việt (gõ Telex)" else "Keyboard: English (US)",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onLongClick = { quickActions.openInputMethodSettings() }
        )
    )

    val quickTiles = settings.quickPanelToolIds.mapNotNull { allTilesById[it] }
        .ifEmpty { QuickToolId.defaultQuickSettingsIds.mapNotNull { allTilesById[it] } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 18.dp)
    ) {
        // Banner Chế độ Bật/Tắt Trực tiếp (Gỡ lỗi Wi-Fi tích hợp sẵn — thay Shizuku, làm 1 lần chạy vĩnh viễn!)
        if (!toggleState.wirelessAdbConnected) {
            item(key = "direct_mode_wireless_adb_pill") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(if (isAppllama) palette.brandChampagne else Color(0xFFDBEAFE))
                        .clickable { onOpenWirelessAdbDialog() }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Outlined.WifiLock, null, tint = if (isAppllama) palette.brandInk else Color(0xFF1D4ED8), modifier = Modifier.size(18.dp))
                    Text(
                        text = if (toggleState.wirelessAdbPaired) {
                            "Gỡ lỗi Wi-Fi đã ngắt. Chạm để kết nối lại"
                        } else {
                            "Ghép nối Gỡ lỗi Wi-Fi một lần để bật tắt nhanh và mở DeX"
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isAppllama) palette.brandInk else Color(0xFF1E3A8A),
                        lineHeight = 14.sp
                    )
                }
            }
        }

        // 1. Thẻ Phát nhạc nền SIÊU GỌN ĐẸP (chỉ nằm trong Điều khiển, thiết kế 1 hàng tinh gọn chuẩn One UI 9!)
        item(key = "pixdesk_media_card") {
            val hasMediaDuration = mediaSnapshot.durationMs > 0L
            val progress = if (hasMediaDuration) {
                (mediaSnapshot.positionMs.toFloat() / mediaSnapshot.durationMs.toFloat()).coerceIn(0f, 1f)
            } else if (mediaSnapshot.isPlaying) {
                0.5f
            } else {
                0.0f
            }
            val artBitmap = remember(mediaSnapshot.artwork) { mediaSnapshot.artwork?.asImageBitmap() }
            val accentCol = Color(mediaSnapshot.accentColorHex)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                accentCol.copy(alpha = if (isDark) 0.30f else 0.16f),
                                cardBg
                            )
                        )
                    )
                    .border(1.dp, if (isDark) Color(0x28FFFFFF) else Color(0x180F172A), RoundedCornerShape(22.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(accentCol.copy(alpha = 0.25f))
                            .clickable { quickActions.openSoundOutputSettings() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (artBitmap != null) {
                            Image(bitmap = artBitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            Icon(Icons.Outlined.MusicNote, null, Modifier.size(20.dp), tint = textMain)
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mediaSnapshot.title.ifBlank { "Chưa có nhạc nền" },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = textMain,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${mediaSnapshot.artist.ifBlank { mediaSnapshot.outputLabel }} · ${mediaSnapshot.outputLabel}",
                            fontSize = 10.5.sp,
                            color = textSub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(
                            onClick = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                            modifier = Modifier.size(32.dp)
                        ) { Icon(Icons.Outlined.SkipPrevious, "Trước", Modifier.size(20.dp), tint = textMain) }

                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(if (isAppllama) palette.accent else PixdeskColors.ToggleOnAmber)
                                .clickable {
                                    PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (mediaSnapshot.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = "Phát / Tạm dừng",
                                modifier = Modifier.size(20.dp),
                                tint = if (isAppllama) palette.accentInk else Color(0xFF111827)
                            )
                        }

                        IconButton(
                            onClick = { PixdeskNotificationListenerService.sendMediaAction(context, KeyEvent.KEYCODE_MEDIA_NEXT) },
                            modifier = Modifier.size(32.dp)
                        ) { Icon(Icons.Outlined.SkipNext, "Tiếp", Modifier.size(20.dp), tint = textMain) }
                    }
                }

                if (progress > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .clip(CircleShape)
                            .background(if (isDark) Color(0x28FFFFFF) else Color(0x1F0F172A))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(if (isAppllama) palette.brandChampagne else Color(0xFF2563EB))
                        )
                    }
                }
            }
        }

        // 1b. Bộ chỉnh Độ sáng & Âm lượng bằng nút Tăng/Giảm (− / +) siêu gọn, bấm cực chuẩn!
        item(key = "pixdesk_brightness_volume_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(cardBg)
                    .then(cardBorderMod)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Brightness6, "Độ sáng", tint = textMain, modifier = Modifier.size(18.dp))
                        Text("Độ sáng", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = textMain)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (toggleState.autoBrightnessEnabled) PixdeskColors.ToggleOnAmber else btnBg)
                                .clickable { quickActions.toggleAutoBrightness() }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (toggleState.autoBrightnessEnabled) "Tự động" else "Thủ công",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (toggleState.autoBrightnessEnabled) Color(0xFF111827) else textSub
                            )
                        }
                    }
                    CompactStepperButtons(
                        valueText = "${(toggleState.systemBrightnessFraction * 100).toInt()}%",
                        isDark = isDark,
                        onMinus = { quickActions.stepSystemBrightness(-0.10f, onSetWindowBrightness) },
                        onPlus = { quickActions.stepSystemBrightness(+0.10f, onSetWindowBrightness) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { quickActions.openVolumePanel() }
                            .padding(vertical = 2.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.VolumeUp, "Âm lượng", tint = textMain, modifier = Modifier.size(18.dp))
                        Text("Âm lượng", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = textMain)
                    }
                    CompactStepperButtons(
                        valueText = "${(toggleState.mediaVolumeFraction * 100).toInt()}%",
                        isDark = isDark,
                        onMinus = { quickActions.stepMediaVolume(-1) },
                        onPlus = { quickActions.stepMediaVolume(+1) }
                    )
                }

                if (toggleState.flashlightOn && toggleState.maxTorchStrength > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.FlashlightOn, null, tint = Color(0xFF10B981), modifier = Modifier.size(18.dp))
                            Text("Đèn pin", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = textMain)
                        }
                        CompactStepperButtons(
                            valueText = "${toggleState.torchStrength}/${toggleState.maxTorchStrength}",
                            isDark = isDark,
                            onMinus = {
                                quickActions.setFlashlightStrength((toggleState.torchStrength - 1).coerceAtLeast(1))
                                onRefreshToggles()
                            },
                            onPlus = {
                                quickActions.setFlashlightStrength((toggleState.torchStrength + 1).coerceAtMost(toggleState.maxTorchStrength))
                                onRefreshToggles()
                            }
                        )
                    }
                }
            }
        }

        // 2. Thanh tiêu đề + Tuỳ chỉnh THÊM / BỚT công cụ thanh tác vụ (hoạt động ngầm 100%, không chuyển hướng Cài đặt!)
        item(key = "pixdesk_quick_grid_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Nút nhanh",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textSub
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (editingTools) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(btnBg)
                                    .clickable {
                                        onUpdateSettings(settings.copy(quickPanelToolIds = QuickToolId.defaultQuickSettingsIds))
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text("Mặc định", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (editingTools) PixdeskColors.ToggleOnAmber else cardBg)
                                .clickable { editingTools = !editingTools }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (editingTools) "Xong" else "Sửa",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (editingTools) Color(0xFF111827) else textMain
                            )
                        }
                    }
                }

                if (editingTools) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(cardBg)
                            .then(cardBorderMod)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Chạm vào từng công cụ để THÊM (+) hoặc BỚT (−) khỏi thanh tác vụ:",
                            fontSize = 11.sp,
                            color = textSub
                        )
                        QuickToolId.entries.filter { it != QuickToolId.COVER_ASPECT }.chunked(3).forEach { rowIds ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowIds.forEach { tool ->
                                    val enabled = tool.id in settings.quickPanelToolIds
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (enabled) PixdeskColors.ToggleOnAmber else btnBg)
                                            .clickable {
                                                val cur = settings.quickPanelToolIds.toMutableList()
                                                if (enabled) {
                                                    if (cur.size > 2) cur.remove(tool.id)
                                                    else Toast.makeText(context, "Cần giữ tối thiểu 2 công cụ", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    cur.add(tool.id)
                                                }
                                                onUpdateSettings(settings.copy(quickPanelToolIds = cur))
                                            }
                                            .padding(horizontal = 6.dp, vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${if (enabled) "✓ " else "+ "}${tool.shortLabel}",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (enabled) Color(0xFF111827) else textMain,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                repeat(3 - rowIds.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }

        // 2b. Lưới Quick Settings tuỳ chỉnh
        item(key = "pixdesk_quick_grid") {
            val collapsedCount = columns * COLLAPSED_TILE_ROWS
            val shownTiles = if (showAllTiles) quickTiles else quickTiles.take(collapsedCount)
            val rows = shownTiles.chunked(columns)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(cardBg)
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            ) {
                rows.forEach { rowTiles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        rowTiles.forEach { tile ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .combinedClickable(
                                        onClick = tile.onClick,
                                        onLongClick = tile.onLongClick
                                    )
                                    .padding(vertical = 9.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .then(
                                            when {
                                                tile.active && isAppllama -> Modifier.background(palette.accent)
                                                tile.active -> Modifier.background(PixdeskColors.ActiveGlowBrush)
                                                else -> Modifier.background(btnBg)
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = tile.icon,
                                        contentDescription = tile.label,
                                        modifier = Modifier.size(21.dp),
                                        tint = when {
                                            tile.active && isAppllama -> palette.accentInk
                                            tile.active -> Color(0xFF111827)
                                            else -> textMain
                                        }
                                    )
                                }
                                Spacer(Modifier.height(7.dp))
                                Text(
                                    text = tile.label,
                                    fontSize = 11.sp,
                                    color = textMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                        repeat(columns - rowTiles.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
                if (quickTiles.size > collapsedCount) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { showAllTiles = !showAllTiles }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (showAllTiles) "Thu gọn" else "Xem thêm ${quickTiles.size - collapsedCount} nút",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.accent
                        )
                        Icon(
                            imageVector = if (showAllTiles) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = palette.accent
                        )
                    }
                }
            }
        }

        item(key = "pixdesk_settings_link") {
            PixCard(palette) {
                PixNavRow(Icons.Outlined.Settings, "Tất cả cài đặt", null, palette, onClick = onOpenFullPixdeskSettings)
            }
        }
    }
}

@Composable
private fun CompactStepperButtons(
    valueText: String,
    isDark: Boolean,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    val textMain = PixdeskColors.primaryText(isDark)
    val btnBg = PixdeskColors.softButtonSurface(isDark)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(
            modifier = Modifier.size(36.dp).clip(CircleShape).background(btnBg).clickable(onClick = onMinus),
            contentAlignment = Alignment.Center
        ) { Text("−", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = textMain) }

        Text(
            text = valueText,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = textMain,
            modifier = Modifier.widthIn(min = 56.dp),
            textAlign = TextAlign.Center
        )

        Box(
            modifier = Modifier.size(36.dp).clip(CircleShape).background(btnBg).clickable(onClick = onPlus),
            contentAlignment = Alignment.Center
        ) { Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = textMain) }
    }
}
