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
import com.flipafk.hub.model.PixdeskUiStyle
import com.flipafk.hub.model.PixdeskWallpaperPreset
import com.flipafk.hub.model.QuickToolId
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.service.PixdeskNotificationListenerService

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
    onOpenDrivingMode: () -> Unit = {}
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
    val cardBorderMod = if (isAppllama) Modifier.border(1.dp, palette.hairlineStrong, RoundedCornerShape(28.dp)) else Modifier

    val columns = if (widthDp < 270) 2 else 4
    val preferredKbDisplayId = displayProfile.externalDisplayId ?: displayProfile.displayId
    var editingTools by remember { mutableStateOf(false) }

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
            label = if (settings.coverAutoRotateEnabled) "Tự xoay: BẬT" else "Tự xoay: TẮT",
            active = settings.coverAutoRotateEnabled,
            onClick = {
                val nextAuto = !settings.coverAutoRotateEnabled
                quickActions.setAutoRotateDirect(nextAuto, onOpenPermissionWizard)
                onUpdateSettings(settings.copy(coverAutoRotateEnabled = nextAuto, coverRotationDegrees = 0))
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
            label = "Không làm phiền",
            active = toggleState.dndEnabled,
            onClick = { quickActions.toggleDnd(onOpenPermissionWizard); onRefreshToggles() },
            onLongClick = { quickActions.openDndPolicySettings() }
        ),
        QuickToolId.DRIVING_MODE.id to PixTile(
            icon = Icons.Outlined.DirectionsCar,
            label = "Hỗ trợ Lái xe",
            active = false,
            onClick = onOpenDrivingMode
        ),
        QuickToolId.COVER_ASPECT.id to PixTile(
            icon = Icons.Outlined.AspectRatio,
            label = settings.coverAspectPreset.shortLabel,
            active = settings.coverAspectPreset != CoverAspectPreset.NATIVE,
            onClick = {
                val nextPreset = settings.coverAspectPreset.next()
                onUpdateSettings(settings.copy(coverAspectPreset = nextPreset, coverUiScalePercent = nextPreset.uiScalePct))
                displayProfile.coverDisplayId?.let { cId ->
                    WirelessAdbEngine.applyCoverAspectPresetAsync(cId, nextPreset)
                }
                Toast.makeText(context, "Khung màn ngoài: ${nextPreset.label}", Toast.LENGTH_SHORT).show()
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
            label = "Khoá màn trong",
            active = settings.innerTouchLocked,
            onClick = { onToggleInnerLock(!settings.innerTouchLocked) }
        ),
        QuickToolId.WIRELESS_ADB.id to PixTile(
            icon = Icons.Outlined.WifiLock,
            label = "Gỡ lỗi Wi-Fi",
            active = toggleState.wirelessAdbConnected,
            onClick = onOpenWirelessAdbDialog
        ),
        QuickToolId.VIRTUAL_NAV.id to PixTile(
            icon = Icons.Outlined.Home,
            label = "Thanh điều hướng",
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
            label = if (floatingKbActive) "Phím ảo: BẬT" else "Phím ảo DeX",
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
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 18.dp)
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
                            "Đã ghép nối Gỡ lỗi Wi-Fi · Chạm để kết nối lại & bật/tắt nhanh ngầm + mở DeX thực thụ ›"
                        } else {
                            "Ghép nối Gỡ lỗi Wi-Fi (1 lần, thay Shizuku) để tự bật/tắt ngầm Wi-Fi, BT, 4G, Điểm phát & xuất DeX thực thụ ›"
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isAppllama) palette.brandInk else Color(0xFF1E3A8A),
                        lineHeight = 14.sp
                    )
                }
            }
        }

        // Banner 1 chạm Tạm tắt Trợ năng nếu đang bật (giúp 100% app Ngân hàng & Game yêu cầu tắt Pixdesk Quick Control chạy ngay!)
        if (toggleState.accessibilityReady) {
            item(key = "acc_bank_compat_pill") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardBg)
                        .then(cardBorderMod)
                        .clickable {
                            if (FlipControlAccessibilityService.disableServiceSelf()) {
                                onRefreshToggles()
                                Toast.makeText(context, "Đã tạm tắt Pixdesk Quick Control — App Ngân hàng & Game hoạt động bình thường!", Toast.LENGTH_LONG).show()
                            } else {
                                quickActions.openAccessibilitySettings()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Outlined.VerifiedUser, null, tint = Color(0xFF10B981), modifier = Modifier.size(18.dp))
                    Text(
                        text = "App Ngân hàng / Game yêu cầu tắt Trợ năng? Chạm để tắt nhanh Pixdesk Quick Control (DeX & nút nhanh vẫn chạy qua Wi-Fi ADB)",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = textMain,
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
                        onMinus = { quickActions.setSystemBrightnessFraction((toggleState.systemBrightnessFraction - 0.1f).coerceIn(0.05f, 1f), onSetWindowBrightness) },
                        onPlus = { quickActions.setSystemBrightnessFraction((toggleState.systemBrightnessFraction + 0.1f).coerceIn(0.05f, 1f), onSetWindowBrightness) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.VolumeUp, "Âm lượng", tint = textMain, modifier = Modifier.size(18.dp))
                        Text("Âm lượng", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = textMain)
                    }
                    CompactStepperButtons(
                        valueText = "${(toggleState.mediaVolumeFraction * 100).toInt()}%",
                        isDark = isDark,
                        onMinus = { quickActions.setMediaVolumeFraction((toggleState.mediaVolumeFraction - 0.1f).coerceIn(0f, 1f)) },
                        onPlus = { quickActions.setMediaVolumeFraction((toggleState.mediaVolumeFraction + 0.1f).coerceIn(0f, 1f)) }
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
                        text = "Công cụ thanh tác vụ (${quickTiles.size})",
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
                                text = if (editingTools) "Xong ✓" else "+ / − Thêm bớt công cụ",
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
                        QuickToolId.entries.chunked(3).forEach { rowIds ->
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
            val rows = quickTiles.chunked(columns)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { rowTiles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowTiles.forEach { tile ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(cardBg)
                                    .then(
                                        if (isAppllama) Modifier.border(1.dp, if (tile.active) palette.brandChampagne.copy(alpha = 0.55f) else palette.hairline, RoundedCornerShape(24.dp))
                                        else Modifier
                                    )
                                    .combinedClickable(
                                        onClick = tile.onClick,
                                        onLongClick = tile.onLongClick
                                    )
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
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
            }
        }

        // 3. Thẻ Tuỳ chỉnh ĐẦY ĐỦ: Thanh kéo Giao diện màn ngoài, DPI màn rời DeX, Bàn phím, Tác vụ & Độ nhạy chạm!
        item(key = "pixdesk_customize_card") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(cardBg)
                    .then(cardBorderMod)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Tuỳ chỉnh giao diện, bàn phím & tác vụ", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = textSub)

                // 1. Thanh kéo Thay đổi giao diện màn hình ngoài (Flex Window) — HOẠT ĐỘNG TRỰC TIẾP!
                SliderStepperBlock(
                    title = "Giao diện màn hình ngoài (Flex)",
                    valueText = "${settings.coverUiScalePercent}%",
                    value = settings.coverUiScalePercent.toFloat(),
                    valueRange = 75f..125f,
                    isDark = isDark,
                    onValueChange = { next ->
                        val v = next.toInt().coerceIn(75, 125)
                        onUpdateSettings(settings.copy(coverUiScalePercent = v))
                    },
                    onValueChangeFinished = {
                        displayProfile.coverDisplayId?.let { cId ->
                            WirelessAdbEngine.applyDisplayDensityAsync(cId, (306 * settings.coverUiScalePercent / 100), isCoverDisplay = true)
                        }
                    },
                    onMinus = {
                        val v = (settings.coverUiScalePercent - 5).coerceIn(75, 125)
                        onUpdateSettings(settings.copy(coverUiScalePercent = v))
                        displayProfile.coverDisplayId?.let { cId ->
                            WirelessAdbEngine.applyDisplayDensityAsync(cId, (306 * v / 100), isCoverDisplay = true)
                        }
                    },
                    onPlus = {
                        val v = (settings.coverUiScalePercent + 5).coerceIn(75, 125)
                        onUpdateSettings(settings.copy(coverUiScalePercent = v))
                        displayProfile.coverDisplayId?.let { cId ->
                            WirelessAdbEngine.applyDisplayDensityAsync(cId, (306 * v / 100), isCoverDisplay = true)
                        }
                    }
                )

                // Chọn khung hình & tỉ lệ vừa khít cho App, Ngân hàng & Game trên màn ngoài (720×748)
                Text("Tỉ lệ khung hình App & Game màn ngoài", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = textSub)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    CoverAspectPreset.entries.forEach { preset ->
                        val sel = settings.coverAspectPreset == preset
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) PixdeskColors.ToggleOnAmber else btnBg)
                                .clickable {
                                    onUpdateSettings(settings.copy(coverAspectPreset = preset, coverUiScalePercent = preset.uiScalePct))
                                    displayProfile.coverDisplayId?.let { cId ->
                                        WirelessAdbEngine.applyCoverAspectPresetAsync(cId, preset)
                                    }
                                    Toast.makeText(context, "Đã áp dụng tỉ lệ: ${preset.label}", Toast.LENGTH_SHORT).show()
                                }
                                .padding(vertical = 7.dp, horizontal = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = preset.shortLabel,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (sel) Color(0xFF111827) else textMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 3 chế độ khung hình màn hình ngoài (Tràn Flex / Gọn tránh Camera / Chuẩn One UI)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val modes = listOf("fit_full" to "Tràn Flex", "safe_4_3" to "Tránh Camera", "natural" to "Chuẩn One UI")
                    modes.forEach { (id, label) ->
                        val sel = settings.coverLayoutMode == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (sel) PixdeskColors.ToggleOnAmber else btnBg)
                                .clickable { onUpdateSettings(settings.copy(coverLayoutMode = id)) }
                                .padding(vertical = 7.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (sel) Color(0xFF111827) else textMain,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Chọn số cột ứng dụng màn ngoài (3 / 4 / 5 cột) + Đặt lại cỡ gốc
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(3, 4, 5).forEach { cols ->
                        val sel = settings.coverGridColumns == cols
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (sel) PixdeskColors.ToggleOnAmber else btnBg)
                                .clickable { onUpdateSettings(settings.copy(coverGridColumns = cols)) }
                                .padding(vertical = 7.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Lưới $cols cột",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (sel) Color(0xFF111827) else textMain,
                                maxLines = 1
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(btnBg)
                            .clickable {
                                onUpdateSettings(settings.copy(coverUiScalePercent = 88, iconScalePercent = 100, coverGridColumns = 4, coverAspectPreset = CoverAspectPreset.NATIVE))
                                WirelessAdbEngine.forceResetCoverDisplayToFactoryAsync(displayProfile.coverDisplayId) { _, msg ->
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                            .padding(vertical = 7.dp, horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Gốc", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB))
                    }
                }

                // 2. Thanh kéo Thay đổi giao diện / DPI màn hình rời One UI 9 DeX (160 - 360 dpi)
                SliderStepperBlock(
                    title = "Giao diện / DPI One UI 9 DeX",
                    valueText = "${settings.desktopDpi} dpi",
                    value = settings.desktopDpi.toFloat(),
                    valueRange = 160f..360f,
                    isDark = isDark,
                    onValueChange = { next ->
                        val dpi = next.toInt().coerceIn(160, 360)
                        onUpdateSettings(settings.copy(desktopDpi = dpi))
                    },
                    onValueChangeFinished = {
                        displayProfile.externalDisplayId?.let { extId ->
                            WirelessAdbEngine.applyDisplayDensityAsync(extId, settings.desktopDpi)
                        }
                    },
                    onMinus = {
                        val dpi = (settings.desktopDpi - 12).coerceIn(160, 360)
                        onUpdateSettings(settings.copy(desktopDpi = dpi))
                        displayProfile.externalDisplayId?.let { extId ->
                            WirelessAdbEngine.applyDisplayDensityAsync(extId, dpi)
                        }
                    },
                    onPlus = {
                        val dpi = (settings.desktopDpi + 12).coerceIn(160, 360)
                        onUpdateSettings(settings.copy(desktopDpi = dpi))
                        displayProfile.externalDisplayId?.let { extId ->
                            WirelessAdbEngine.applyDisplayDensityAsync(extId, dpi)
                        }
                    }
                )

                // 3. Thanh kéo Tăng/Giảm Kích cỡ bàn phím (18% - 62%) + cập nhật TẠI CHỖ tức thì!
                SliderStepperBlock(
                    title = "Kích cỡ bàn phím",
                    valueText = "${settings.keyboardHeightPercent}%",
                    value = settings.keyboardHeightPercent.toFloat(),
                    valueRange = 18f..62f,
                    isDark = isDark,
                    onValueChange = { next ->
                        onUpdateSettings(settings.copy(keyboardHeightPercent = next.toInt().coerceIn(18, 62)))
                    },
                    onMinus = { onUpdateSettings(settings.copy(keyboardHeightPercent = (settings.keyboardHeightPercent - 4).coerceIn(18, 62))) },
                    onPlus = { onUpdateSettings(settings.copy(keyboardHeightPercent = (settings.keyboardHeightPercent + 4).coerceIn(18, 62))) }
                )

                ActionPillRow(
                    title = "Ngôn ngữ gõ (Nhập máy & DeX)",
                    pillText = if (settings.keyboardVietnameseTelex) "Tiếng Việt (Telex)" else "English",
                    highlightAmber = settings.keyboardVietnameseTelex,
                    isDark = isDark,
                    onClick = {
                        val nextVi = !settings.keyboardVietnameseTelex
                        onUpdateSettings(settings.copy(keyboardVietnameseTelex = nextVi))
                        Toast.makeText(
                            context,
                            if (nextVi) "Đã chuyển: Tiếng Việt (kiểu gõ Telex)" else "Switched to English",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )

                ActionPillRow(
                    title = "Bàn phím ảo EN/VI trên DeX",
                    pillText = if (floatingKbActive) "Đang bật ⌨" else "Bật phím ảo ⌨",
                    highlightAmber = floatingKbActive,
                    isDark = isDark,
                    onClick = {
                        if (!FlipControlAccessibilityService.toggleFloatingKeyboard(preferredKbDisplayId)) {
                            Toast.makeText(context, "Bật Trợ năng 'Pixdesk Quick Control' để mở Bàn phím ảo EN/VI trên DeX", Toast.LENGTH_LONG).show()
                            onOpenPermissionWizard()
                        }
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Bàn phím hệ thống (EN/VI Telex)",
                        fontSize = 14.sp,
                        color = textMain,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(btnBg)
                                .clickable { quickActions.openInputMethodSettings() }
                                .padding(horizontal = 11.dp, vertical = 6.dp)
                        ) { Text("Bật IME", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = textMain) }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(PixdeskColors.ToggleOnAmber)
                                .clickable { quickActions.showInputMethodPicker() }
                                .padding(horizontal = 11.dp, vertical = 6.dp)
                        ) { Text("Chọn phím", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF111827)) }
                    }
                }

                // 4. Thanh kéo Tăng/Giảm Kích cỡ các tác vụ, thanh điều hướng & Taskbar (70% - 140%)
                SliderStepperBlock(
                    title = "Kích cỡ tác vụ & điều hướng",
                    valueText = "${settings.taskScalePercent}%",
                    value = settings.taskScalePercent.toFloat(),
                    valueRange = 70f..140f,
                    isDark = isDark,
                    onValueChange = { next ->
                        onUpdateSettings(settings.copy(taskScalePercent = next.toInt().coerceIn(70, 140)))
                    },
                    onMinus = { onUpdateSettings(settings.copy(taskScalePercent = (settings.taskScalePercent - 5).coerceIn(70, 140))) },
                    onPlus = { onUpdateSettings(settings.copy(taskScalePercent = (settings.taskScalePercent + 5).coerceIn(70, 140))) }
                )

                // 5. Thanh kéo Tăng/Giảm Độ nhạy chạm & Bàn di chuột (0.6x - 3.0x)
                SliderStepperBlock(
                    title = "Độ nhạy chạm / Bàn di chuột",
                    valueText = "${"%.2f".format(settings.touchSensitivity)}x",
                    value = settings.touchSensitivity,
                    valueRange = 0.6f..3.0f,
                    isDark = isDark,
                    onValueChange = { next ->
                        onUpdateSettings(settings.copy(touchSensitivity = next.coerceIn(0.6f, 3.0f)))
                    },
                    onMinus = { onUpdateSettings(settings.copy(touchSensitivity = (settings.touchSensitivity - 0.15f).coerceIn(0.6f, 3.0f))) },
                    onPlus = { onUpdateSettings(settings.copy(touchSensitivity = (settings.touchSensitivity + 0.15f).coerceIn(0.6f, 3.0f))) }
                )

                // 6. Cỡ giao diện màn trong & Cỡ biểu tượng
                SliderStepperBlock(
                    title = "Cỡ giao diện màn trong",
                    valueText = "${settings.uiScalePercent}%",
                    value = settings.uiScalePercent.toFloat(),
                    valueRange = 70f..120f,
                    isDark = isDark,
                    onValueChange = { next ->
                        onUpdateSettings(settings.copy(uiScalePercent = next.toInt().coerceIn(70, 120)))
                    },
                    onMinus = { onUpdateSettings(settings.copy(uiScalePercent = (settings.uiScalePercent - 5).coerceIn(70, 120))) },
                    onPlus = { onUpdateSettings(settings.copy(uiScalePercent = (settings.uiScalePercent + 5).coerceIn(70, 120))) }
                )

                SliderStepperBlock(
                    title = "Cỡ biểu tượng trong suốt",
                    valueText = "${settings.iconScalePercent}%",
                    value = settings.iconScalePercent.toFloat(),
                    valueRange = 50f..160f,
                    isDark = isDark,
                    onValueChange = { next ->
                        onUpdateSettings(settings.copy(iconScalePercent = next.toInt().coerceIn(50, 160)))
                    },
                    onMinus = { onUpdateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent - 5).coerceIn(50, 160))) },
                    onPlus = { onUpdateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent + 5).coerceIn(50, 160))) }
                )

                ActionPillRow(
                    title = "Biểu tượng trong suốt (bỏ nền trắng)",
                    pillText = if (settings.transparentIconsEnabled) "Đang bật" else "Tắt",
                    highlightAmber = settings.transparentIconsEnabled,
                    isDark = isDark,
                    onClick = { onUpdateSettings(settings.copy(transparentIconsEnabled = !settings.transparentIconsEnabled)) }
                )

                ActionPillRow(
                    title = "Phạm vi thanh điều hướng ảo",
                    pillText = if (settings.virtualNavBarCoverOnly) "Chỉ màn ngoài" else "Mọi màn hình",
                    highlightAmber = !settings.virtualNavBarCoverOnly && settings.virtualNavBarEnabled,
                    isDark = isDark,
                    onClick = { onUpdateSettings(settings.copy(virtualNavBarCoverOnly = !settings.virtualNavBarCoverOnly)) }
                )

                ActionPillRow(
                    title = "Chấm đếm thông báo",
                    pillText = if (settings.showNotificationBadge) "Đang bật" else "Đang tắt",
                    highlightAmber = settings.showNotificationBadge,
                    isDark = isDark,
                    onClick = { onUpdateSettings(settings.copy(showNotificationBadge = !settings.showNotificationBadge)) }
                )

                ActionPillRow(
                    title = "Phong cách giao diện",
                    pillText = settings.uiStyle.label,
                    highlightAmber = settings.uiStyle.isAppllama,
                    isDark = isDark,
                    onClick = {
                        val nextStyle = settings.uiStyle.next()
                        val nextWp = when (nextStyle) {
                            PixdeskUiStyle.APPLLAMA_DARK -> PixdeskWallpaperPreset.APPLLAMA_OBSIDIAN
                            PixdeskUiStyle.APPLLAMA_LIGHT -> PixdeskWallpaperPreset.APPLLAMA_LIGHT
                            PixdeskUiStyle.PASTEL_CLASSIC -> PixdeskWallpaperPreset.PASTEL_SKY_CREAM
                        }
                        onUpdateSettings(settings.copy(uiStyle = nextStyle, wallpaperPreset = nextWp, customWallpaperUri = null))
                    }
                )

                ActionPillRow(title = "Hình nền", pillText = "Đổi", isDark = isDark, onClick = onOpenWallpaperDialog)

                ActionPillRow(
                    title = "Ứng dụng đã ẩn",
                    pillText = if (settings.hiddenPackages.isEmpty()) "Mở" else "Mở (${settings.hiddenPackages.size})",
                    isDark = isDark,
                    onClick = onOpenHiddenAppsDialog
                )

                ActionPillRow(
                    title = "Ghim thanh Dock",
                    pillText = settings.dockPinMode.label,
                    isDark = isDark,
                    onClick = { onUpdateSettings(settings.copy(dockPinMode = settings.dockPinMode.next())) }
                )

                ActionPillRow(
                    title = "Cài đặt Pixdesk đầy đủ",
                    pillText = "Mở",
                    isDark = isDark,
                    onClick = onOpenFullPixdeskSettings
                )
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

@Composable
private fun SliderStepperBlock(
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    isDark: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    val textMain = PixdeskColors.primaryText(isDark)
    // Toàn bộ thanh kéo thả đã đổi thành nút Tăng / Giảm (− / +) siêu gọn, dễ bấm chuẩn xác!
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = textMain,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        CompactStepperButtons(
            valueText = valueText,
            isDark = isDark,
            onMinus = onMinus,
            onPlus = onPlus
        )
    }
}

@Composable
private fun StepperRow(
    title: String,
    valueText: String,
    isDark: Boolean,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    val textMain = PixdeskColors.primaryText(isDark)
    val btnBg = PixdeskColors.softButtonSurface(isDark)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, fontSize = 15.sp, color = textMain)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                modifier = Modifier.size(38.dp).clip(CircleShape).background(btnBg).clickable(onClick = onMinus),
                contentAlignment = Alignment.Center
            ) { Text("−", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = textMain) }

            Text(
                text = valueText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = textMain,
                modifier = Modifier.widthIn(min = 56.dp),
                textAlign = TextAlign.Center
            )

            Box(
                modifier = Modifier.size(38.dp).clip(CircleShape).background(btnBg).clickable(onClick = onPlus),
                contentAlignment = Alignment.Center
            ) { Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = textMain) }
        }
    }
}

@Composable
private fun ActionPillRow(
    title: String,
    pillText: String,
    isDark: Boolean,
    highlightAmber: Boolean = false,
    onClick: () -> Unit
) {
    val textMain = PixdeskColors.primaryText(isDark)
    val bg = if (highlightAmber) PixdeskColors.ToggleOnAmber else PixdeskColors.softButtonSurface(isDark)
    val fg = if (highlightAmber) Color(0xFF111827) else textMain
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, fontSize = 15.sp, color = textMain, modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .background(bg)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) { Text(text = pillText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = fg) }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%02d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
