package com.flipafk.hub.ui.pixdesk

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.flipafk.hub.BuildConfig
import com.flipafk.hub.R
import com.flipafk.hub.data.PixdeskAutoUpdater
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlinx.coroutines.launch
import java.io.File

/**
 * Trung tâm Cài đặt Pixdesk đầy đủ (khớp 5 ảnh mẫu cài đặt mới):
 * - Thanh công tắc lớn màu vàng amber "Đang bật"
 * - Khối Trạng thái (Avatar + Màn hình rời / Desktop / Phát không dây)
 * - Khối Nút nhanh (Phát qua Wi-Fi, Tắt màn điện thoại, Cửa sổ nổi, Tự bật desktop, Bàn di chuột, Khoá màn trong)
 * - Kết nối màn hình, Màn trong, Ứng dụng màn ngoài (App trên màn ngoài, Màn ngoài nâng cao mép trái, Thay màn chủ), Desktop (120Hz, Bàn di chuột 3 ngón, DPI, Kích thước con trỏ...)
 */
@Composable
fun PixdeskFullControlScreen(
    settings: PixdeskSettings,
    displayProfile: DisplayProfile,
    toggleState: SystemToggleState,
    totalInstalledApps: Int,
    quickActions: QuickActionsController,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onToggleInnerLock: (Boolean) -> Unit,
    onToggleAdvancedCoverBar: (Boolean) -> Unit,
    onOpenAirMouse: () -> Unit,
    onLaunchDexNow: () -> Unit = {},
    onOpenWallpaper: () -> Unit,
    onOpenCoverAppsPicker: () -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateState by PixdeskAutoUpdater.state.collectAsState()
    val isDark = settings.wallpaperPreset.isDark
    val cardBg = PixdeskColors.cardSurface(isDark)
    val btnBg = PixdeskColors.softButtonSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)
    val accentBlue = Color(0xFF2563EB)
    val accentAmber = PixdeskColors.ToggleOnAmber

    var showConnectGuide by remember { mutableStateOf(false) }

    // Trình chọn file .apk đã tải về trên máy để cập nhật đè trực tiếp không cần gỡ bản cũ
    val apkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(context, "Bật 'Cài đặt ứng dụng không xác định' cho Pixdesk để cập nhật trực tiếp", Toast.LENGTH_LONG).show()
            val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(permIntent) }
            return@rememberLauncherForActivityResult
        }
        runCatching {
            val outFile = File(context.cacheDir, "pixdesk_update.apk")
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
            val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
        }.onFailure {
            Toast.makeText(context, "Không thể mở file APK cập nhật", Toast.LENGTH_SHORT).show()
        }
    }

    val coverAppCount = if (settings.coverAllowedPackages.isEmpty()) totalInstalledApps else settings.coverAllowedPackages.size

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        // 1. Tiêu đề lớn "Pixdesk" + nút quay lại
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", tint = textMain)
                }
                Spacer(Modifier.width(4.dp))
                Column {
                    Text("Pixdesk", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = textMain)
                    Text("Cắm màn hình rời là lên desktop", fontSize = 12.sp, color = textSub)
                }
            }
        }

        // 2. Thanh công tắc tổng màu vàng amber "Đang bật"
        item(key = "master_toggle") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(if (settings.pixdeskEnabled) accentAmber else cardBg)
                    .clickable { onUpdateSettings(settings.copy(pixdeskEnabled = !settings.pixdeskEnabled)) }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (settings.pixdeskEnabled) "Đang bật" else "Đang tắt",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (settings.pixdeskEnabled) Color(0xFF111827) else textMain
                )
                Switch(
                    checked = settings.pixdeskEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(pixdeskEnabled = it)) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF0F172A),
                        checkedTrackColor = Color(0x550F172A)
                    )
                )
            }
        }

        // 3. Nút 1 chạm tắt Trợ năng khi đang bật (giúp app Ngân hàng & Game yêu cầu tắt Pixdesk Quick Control chạy mượt!)
        if (toggleState.accessibilityReady) {
            item(key = "compat_acc_banner") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(cardBg)
                        .clickable {
                            if (FlipControlAccessibilityService.disableServiceSelf()) {
                                Toast.makeText(context, "Đã tạm tắt Pixdesk Quick Control cho App Ngân hàng & Game!", Toast.LENGTH_LONG).show()
                            } else {
                                quickActions.openAccessibilitySettings()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier.size(34.dp).clip(CircleShape).background(Color(0xFF10B981)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.VerifiedUser, null, tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tạm tắt Pixdesk Quick Control", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = textMain)
                        Text("Chạm 1 lần nếu App Ngân hàng / Game yêu cầu tắt Trợ năng (DeX & nút nhanh vẫn hoạt động qua Wi-Fi ADB)", fontSize = 11.sp, color = textSub)
                    }
                }
            }
        }

        // 4. Khối Trạng thái (Ảnh 1)
        item(key = "status_card") {
            SectionTitle("Trạng thái", textSub)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(cardBg)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.app_avatar),
                    contentDescription = "Pixdesk Avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(86.dp)
                        .clip(RoundedCornerShape(26.dp))
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Column {
                        Text("Màn hình rời", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                        Text(
                            text = if (displayProfile.hasExternalDexDisplay) {
                                "Đã kết nối • ${displayProfile.externalDisplayName ?: "DeX Display"}"
                            } else {
                                "Chưa cắm"
                            },
                            fontSize = 12.sp,
                            color = if (displayProfile.hasExternalDexDisplay) Color(0xFF059669) else textSub
                        )
                    }
                    Column {
                        Text("One UI 9 DeX", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                        Text(
                            text = if (displayProfile.hasExternalDexDisplay) {
                                "Chạm để xuất One UI 9 DeX (${displayProfile.externalResolutionText}) ›"
                            } else {
                                "Cắm màn hình rời hoặc kết nối TV là lên One UI 9 DeX độc lập"
                            },
                            fontSize = 12.sp,
                            color = if (displayProfile.hasExternalDexDisplay) accentBlue else textSub,
                            modifier = Modifier.clickable(onClick = onLaunchDexNow)
                        )
                    }
                    Column {
                        Text("Phát không dây", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                        Text(
                            text = if (settings.wifiCastEnabled) "Đang bật • ${toggleState.localIpAddress}" else "Đang tắt",
                            fontSize = 12.sp,
                            color = if (settings.wifiCastEnabled) accentBlue else textSub
                        )
                    }
                }
            }
        }

        // 5. Khối Nút nhanh (Ảnh 1)
        item(key = "quick_buttons_block") {
            SectionTitle("Nút nhanh", textSub)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BigQuickPillCard(
                    icon = Icons.Outlined.Cast,
                    title = "Phát qua Wi-Fi",
                    subtitle = if (settings.wifiCastEnabled) "Đang bật" else "Đang tắt",
                    active = settings.wifiCastEnabled,
                    cardBg = cardBg,
                    btnBg = btnBg,
                    textMain = textMain,
                    textSub = textSub,
                    modifier = Modifier.weight(1f),
                    onClick = { onUpdateSettings(settings.copy(wifiCastEnabled = !settings.wifiCastEnabled)) }
                )
                BigQuickPillCard(
                    icon = Icons.Outlined.PhonelinkOff,
                    title = "Tắt màn điện thoại",
                    subtitle = if (settings.turnOffPhoneScreenOnDex) "Đang bật" else "Đang tắt",
                    active = settings.turnOffPhoneScreenOnDex,
                    cardBg = cardBg,
                    btnBg = btnBg,
                    textMain = textMain,
                    textSub = textSub,
                    modifier = Modifier.weight(1f),
                    onClick = { onUpdateSettings(settings.copy(turnOffPhoneScreenOnDex = !settings.turnOffPhoneScreenOnDex)) }
                )
            }

            Spacer(Modifier.height(10.dp))

            // 4 nút tròn: Cửa sổ nổi, Tự bật desktop, Bàn di chuột, Khoá màn trong
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(cardBg)
                    .padding(vertical = 14.dp, horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                CircleShortcutItem(
                    icon = Icons.Outlined.WebAsset,
                    label = "Cửa sổ nổi",
                    active = settings.floatingWindowsEnabled,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = { onUpdateSettings(settings.copy(floatingWindowsEnabled = !settings.floatingWindowsEnabled)) }
                )
                CircleShortcutItem(
                    icon = Icons.Outlined.Bolt,
                    label = "Tự bật\ndesktop",
                    active = settings.autoStartDesktopOnPlug,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = { onUpdateSettings(settings.copy(autoStartDesktopOnPlug = !settings.autoStartDesktopOnPlug)) }
                )
                CircleShortcutItem(
                    icon = Icons.Outlined.Mouse,
                    label = "Bàn di chuột",
                    active = settings.coverAsTouchpadOnDex,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = onOpenAirMouse
                )
                CircleShortcutItem(
                    icon = Icons.Outlined.DoNotTouch,
                    label = "Khoá màn\ntrong",
                    active = settings.innerTouchLocked,
                    btnBg = btnBg,
                    textMain = textMain,
                    onClick = { onToggleInnerLock(!settings.innerTouchLocked) }
                )
            }
        }

        // 6. Khối Kết nối màn hình (Ảnh 1 & Ảnh 3)
        item(key = "connect_screen_block") {
            SectionTitle("Kết nối màn hình", textSub)
            Spacer(Modifier.height(6.dp))
            SettingsGroupCard(cardBg) {
                SettingsSwitchItem(
                    icon = Icons.Outlined.Wifi,
                    iconBg = Color(0xFF0EA5E9),
                    title = "Phát desktop qua Wi-Fi",
                    subtitle = "Xem desktop trên TV, máy tính cùng mạng Wi-Fi (${toggleState.localIpAddress})",
                    checked = settings.wifiCastEnabled,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(wifiCastEnabled = it)) }
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.Link,
                    iconBg = Color(0xFF2563EB),
                    title = "Địa chỉ và mã",
                    subtitle = "Mã ${settings.wirelessPinCode} · Chạm để đổi mã mới",
                    textMain = textMain,
                    textSub = textSub,
                    onClick = {
                        val p1 = (100..999).random()
                        val p2 = (100..999).random()
                        onUpdateSettings(settings.copy(wirelessPinCode = "$p1 $p2"))
                    }
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.Cast,
                    iconBg = Color(0xFF3B82F6),
                    title = "Chiếu lên TV (Miracast)",
                    subtitle = "Chọn TV có Miracast / Samsung Smart View, khỏi gõ địa chỉ",
                    textMain = textMain,
                    textSub = textSub,
                    onClick = { quickActions.openTvMirrorOrSmartView() }
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.HelpOutline,
                    iconBg = Color(0xFF60A5FA),
                    title = "Cách kết nối & Cấp quyền",
                    subtitle = if (showConnectGuide) {
                        "1) Cắm cáp USB-C sang HDMI hoặc bật Smart View → Desktop tự lên.\n2) Sau 5s không chạm (chỉ khi đã cắm màn rời DeX), màn hình chuyển sang Bàn di chuột đa điểm.\n3) Chạm vào đây để mở Trình cấp quyền Trợ năng."
                    } else {
                        "Từng bước, đọc nếu chưa dùng lần nào"
                    },
                    textMain = textMain,
                    textSub = if (showConnectGuide) accentBlue else textSub,
                    onClick = {
                        if (showConnectGuide) onOpenPermissionWizard() else showConnectGuide = true
                    }
                )
            }
        }

        // 7. Khối Màn trong (Ảnh 2)
        item(key = "inner_screen_block") {
            SectionTitle("Màn trong", textSub)
            Spacer(Modifier.height(6.dp))
            SettingsGroupCard(cardBg) {
                SettingsSwitchItem(
                    icon = Icons.Outlined.DoNotTouch,
                    iconBg = Color(0xFF06B6D4),
                    title = "Khoá cảm ứng màn trong",
                    subtitle = "Cho màn trong hư hay tự bấm: bỏ mọi chạm trên màn trong (bật/tắt độc lập)",
                    checked = settings.innerTouchLocked,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = onToggleInnerLock
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.OpenInNew,
                    iconBg = Color(0xFF0284C7),
                    title = "Tự chuyển ra màn ngoài",
                    subtitle = "App, hộp thoại mở vào màn trong lúc gập máy sẽ hiện ở màn ngoài",
                    checked = settings.autoMoveToCoverEnabled,
                    textMain = textMain,
                    textSub = accentBlue,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoMoveToCoverEnabled = it)) }
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.AdminPanelSettings,
                    iconBg = Color(0xFF0284C7),
                    title = "Quyền Trợ năng & Gỡ lỗi không dây",
                    subtitle = if (toggleState.accessibilityReady) "Trợ năng đã bật ✅ · Chạm để xem tất cả quyền" else "Đang bị chặn? Chạm để mở khoá Cài đặt bị hạn chế",
                    textMain = textMain,
                    textSub = if (toggleState.accessibilityReady) Color(0xFF059669) else Color(0xFFD97706),
                    onClick = onOpenPermissionWizard
                )
            }
        }

        // 8. Khối Ứng dụng (Ảnh 3 - Chìa khoá chạy app trên màn ngoài!)
        item(key = "apps_cover_block") {
            SectionTitle("Ứng dụng", textSub)
            Spacer(Modifier.height(6.dp))
            SettingsGroupCard(cardBg) {
                SettingsActionItem(
                    icon = Icons.Outlined.Smartphone,
                    iconBg = accentAmber,
                    iconTint = Color(0xFF111827),
                    title = "App trên màn ngoài",
                    subtitle = "Đang cho $coverAppCount app chạy ở màn ngoài · Chạm để chọn & mở MultiStar",
                    textMain = textMain,
                    textSub = accentBlue,
                    onClick = onOpenCoverAppsPicker
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.GridView,
                    iconBg = accentAmber,
                    iconTint = Color(0xFF111827),
                    title = "App trên desktop",
                    subtitle = "Đã bật cho mọi app ($totalInstalledApps ứng dụng)",
                    textMain = textMain,
                    textSub = accentBlue,
                    onClick = onOpenCoverAppsPicker
                )
                SettingsDivider(isDark)
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Tỉ lệ khung hình màn ngoài Flex Window (đảm bảo vừa app & game)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Tỉ lệ khung hình màn ngoài (App & Game)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                        Text(
                            text = "Sửa gốc 720×748",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = accentBlue,
                            modifier = Modifier.clickable {
                                onUpdateSettings(
                                    settings.copy(
                                        coverUiScalePercent = 88,
                                        coverAspectPreset = com.flipafk.hub.model.CoverAspectPreset.NATIVE
                                    )
                                )
                                WirelessAdbEngine.forceResetCoverDisplayToFactoryAsync(displayProfile.coverDisplayId) { _, msg ->
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        com.flipafk.hub.model.CoverAspectPreset.entries.forEach { preset ->
                            val selected = settings.coverAspectPreset == preset
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) accentBlue else btnBg)
                                    .clickable {
                                        onUpdateSettings(settings.copy(coverAspectPreset = preset))
                                        displayProfile.coverDisplayId?.let { cId ->
                                            WirelessAdbEngine.applyCoverAspectPresetAsync(cId, preset)
                                        }
                                    }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = preset.shortLabel,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) Color.White else textMain,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    // Các nút tăng giảm (− / +) chính xác thay thế thanh kéo trượt
                    SettingsStepperRow(
                        title = "Mật độ màn hình ngoài (Flex)",
                        valueText = "${settings.coverUiScalePercent}%",
                        textMain = textMain,
                        btnBg = btnBg,
                        accent = accentBlue,
                        onMinus = {
                            val next = (settings.coverUiScalePercent - 5).coerceIn(75, 125)
                            onUpdateSettings(settings.copy(coverUiScalePercent = next))
                            displayProfile.coverDisplayId?.let { cId ->
                                WirelessAdbEngine.applyDisplayDensityAsync(cId, (306 * next / 100), isCoverDisplay = true)
                            }
                        },
                        onPlus = {
                            val next = (settings.coverUiScalePercent + 5).coerceIn(75, 125)
                            onUpdateSettings(settings.copy(coverUiScalePercent = next))
                            displayProfile.coverDisplayId?.let { cId ->
                                WirelessAdbEngine.applyDisplayDensityAsync(cId, (306 * next / 100), isCoverDisplay = true)
                            }
                        }
                    )
                    SettingsStepperRow(
                        title = "Cỡ biểu tượng ứng dụng",
                        valueText = "${settings.iconScalePercent}%",
                        textMain = textMain,
                        btnBg = btnBg,
                        accent = accentBlue,
                        onMinus = { onUpdateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent - 10).coerceIn(50, 160))) },
                        onPlus = { onUpdateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent + 10).coerceIn(50, 160))) }
                    )
                    SettingsStepperRow(
                        title = "Kích cỡ bàn phím ảo",
                        valueText = "${settings.keyboardHeightPercent}%",
                        textMain = textMain,
                        btnBg = btnBg,
                        accent = accentBlue,
                        onMinus = { onUpdateSettings(settings.copy(keyboardHeightPercent = (settings.keyboardHeightPercent - 4).coerceIn(18, 62))) },
                        onPlus = { onUpdateSettings(settings.copy(keyboardHeightPercent = (settings.keyboardHeightPercent + 4).coerceIn(18, 62))) }
                    )
                    SettingsStepperRow(
                        title = "Kích cỡ cửa sổ tác vụ",
                        valueText = "${settings.taskScalePercent}%",
                        textMain = textMain,
                        btnBg = btnBg,
                        accent = accentBlue,
                        onMinus = { onUpdateSettings(settings.copy(taskScalePercent = (settings.taskScalePercent - 5).coerceIn(70, 140))) },
                        onPlus = { onUpdateSettings(settings.copy(taskScalePercent = (settings.taskScalePercent + 5).coerceIn(70, 140))) }
                    )
                }
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.AutoAwesome,
                    iconBg = accentAmber,
                    iconTint = Color(0xFF111827),
                    title = "Biểu tượng trong suốt (bỏ nền trắng)",
                    subtitle = "Tự động lọc nền trắng icon ứng dụng, chỉ hiển thị biểu tượng trong suốt sắc nét",
                    checked = settings.transparentIconsEnabled,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(transparentIconsEnabled = it)) }
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.Translate,
                    iconBg = Color(0xFF2563EB),
                    title = "Bàn phím Tiếng Việt (Telex) / English",
                    subtitle = if (settings.keyboardVietnameseTelex) "Đang bật: Tiếng Việt kiểu gõ Telex (Nhập máy & Bàn phím ảo DeX)" else "Đang bật: English (US) · Chạm để đổi sang Tiếng Việt Telex",
                    checked = settings.keyboardVietnameseTelex,
                    textMain = textMain,
                    textSub = accentBlue,
                    onCheckedChange = { onUpdateSettings(settings.copy(keyboardVietnameseTelex = it)) }
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.Keyboard,
                    iconBg = Color(0xFF2563EB),
                    title = "Bàn phím hệ thống Pixdesk (EN/VI Telex)",
                    subtitle = "Bật bàn phím Pixdesk IME để gõ tiếng Việt Telex / English trực tiếp trên máy",
                    textMain = textMain,
                    textSub = textSub,
                    onClick = { quickActions.openInputMethodSettings() }
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.KeyboardAlt,
                    iconBg = Color(0xFF0EA5E9),
                    title = "Bật / Tắt bàn phím ảo trên DeX",
                    subtitle = "Hiển thị bàn phím ảo One UI 9 (có nút đổi VI Telex ↔ EN) ngay trên màn hình DeX",
                    textMain = textMain,
                    textSub = textSub,
                    onClick = {
                        val targetId = displayProfile.externalDisplayId ?: displayProfile.displayId
                        if (!FlipControlAccessibilityService.toggleFloatingKeyboard(targetId)) {
                            Toast.makeText(context, "Bật Trợ năng 'Pixdesk Quick Control' để mở Bàn phím ảo DeX", Toast.LENGTH_LONG).show()
                            onOpenPermissionWizard()
                        }
                    }
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.Home,
                    iconBg = accentAmber,
                    iconTint = Color(0xFF111827),
                    title = "Thanh điều hướng ảo (◁ ○ ▢ ⌨)",
                    subtitle = "Hiển thị thanh điều hướng mượt & nút mở bàn phím nổi (kéo lên/xuống được)",
                    checked = settings.virtualNavBarEnabled,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(virtualNavBarEnabled = it)) }
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.Tune,
                    iconBg = accentAmber,
                    iconTint = Color(0xFF111827),
                    title = "Màn ngoài nâng cao",
                    subtitle = "Launcher Pixdesk ở màn ngoài. Thanh nhỏ mép trái: chạm mở app, vuốt ra xem gần đây, giữ để quay lại",
                    checked = settings.advancedCoverLauncher,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = onToggleAdvancedCoverBar
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.PhoneAndroid,
                    iconBg = accentAmber,
                    iconTint = Color(0xFF111827),
                    title = "Thay màn chủ Samsung bằng Pixdesk",
                    subtitle = "Bật: ưu tiên mở Pixdesk ở màn ngoài qua Widget & MultiStar",
                    checked = settings.replaceSamsungCoverHome,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(replaceSamsungCoverHome = it)) }
                )
            }
        }

        // 9. Khối Desktop chuyên sâu (Ảnh 4 & Ảnh 5)
        item(key = "desktop_pro_block") {
            SectionTitle("Desktop", textSub)
            Spacer(Modifier.height(6.dp))
            SettingsGroupCard(cardBg) {
                SettingsSwitchItem(
                    icon = Icons.Outlined.Bolt,
                    iconBg = accentBlue,
                    title = "Tự bật khi cắm màn hình",
                    subtitle = "Cắm màn hình rời là desktop tự lên, không cần mở Pixdesk",
                    checked = settings.autoStartDesktopOnPlug,
                    textMain = textMain,
                    textSub = accentBlue,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoStartDesktopOnPlug = it)) }
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.WebAsset,
                    iconBg = accentBlue,
                    title = "Cửa sổ nổi",
                    subtitle = "App mở thành cửa sổ trên màn rời, kéo và đổi cỡ được",
                    checked = settings.floatingWindowsEnabled,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(floatingWindowsEnabled = it)) }
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.Dashboard,
                    iconBg = accentBlue,
                    title = "Chia màn hình",
                    subtitle = "Đang chọn: ${settings.splitLayout.label} (2, 3, 4 hoặc 6 cửa sổ cạnh nhau)",
                    textMain = textMain,
                    textSub = textSub,
                    onClick = { onUpdateSettings(settings.copy(splitLayout = settings.splitLayout.next())) }
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.Image,
                    iconBg = accentBlue,
                    title = "Hình nền",
                    subtitle = "Ảnh của bạn, dùng cho launcher và desktop",
                    textMain = textMain,
                    textSub = textSub,
                    onClick = onOpenWallpaper
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.PhonelinkOff,
                    iconBg = accentBlue,
                    title = "Tắt màn điện thoại khi dùng desktop",
                    subtitle = "Chỉ áp dụng khi cắm màn rời DeX: sau 5 giây tự chuyển sang Bàn di chuột đen",
                    checked = settings.turnOffPhoneScreenOnDex,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(turnOffPhoneScreenOnDex = it)) }
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.Mouse,
                    iconBg = accentBlue,
                    title = "Màn ngoài làm bàn di chuột",
                    subtitle = "1 ngón di/chạm/kéo · 2 ngón cuộn dọc/ngang & chạm bấm phải · 3 ngón chạm bấm giữa, vuốt xuống Desktop, lên Gần đây, trái/phải đổi cửa sổ",
                    checked = settings.coverAsTouchpadOnDex,
                    textMain = textMain,
                    textSub = accentBlue,
                    onCheckedChange = { onUpdateSettings(settings.copy(coverAsTouchpadOnDex = it)) }
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.Speed,
                    iconBg = accentBlue,
                    title = "Ép xung 120 Hz",
                    subtitle = "Desktop chạy tần số quét cao nhất màn rời hỗ trợ, tối đa 120 Hz",
                    checked = settings.boost120Hz,
                    textMain = textMain,
                    textSub = textSub,
                    onCheckedChange = { onUpdateSettings(settings.copy(boost120Hz = it)) }
                )
                SettingsDivider(isDark)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("DPI màn rời DeX: ${settings.desktopDpi} dpi", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = textMain)
                        Text("Bấm − / + để chỉnh kích thước hiển thị DeX", fontSize = 11.sp, color = textSub)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(36.dp).clip(CircleShape).background(btnBg).clickable {
                                val nextDpi = (settings.desktopDpi - 16).coerceIn(160, 360)
                                onUpdateSettings(settings.copy(desktopDpi = nextDpi))
                                displayProfile.externalDisplayId?.let { extId -> WirelessAdbEngine.applyDisplayDensityAsync(extId, nextDpi) }
                            },
                            contentAlignment = Alignment.Center
                        ) { Text("−", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = textMain) }
                        Box(
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(btnBg).clickable {
                                onUpdateSettings(settings.copy(desktopDpi = 240))
                                displayProfile.externalDisplayId?.let { extId -> WirelessAdbEngine.applyDisplayDensityAsync(extId, null) }
                            }.padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) { Text("${settings.desktopDpi}", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = accentBlue) }
                        Box(
                            modifier = Modifier.size(36.dp).clip(CircleShape).background(btnBg).clickable {
                                val nextDpi = (settings.desktopDpi + 16).coerceIn(160, 360)
                                onUpdateSettings(settings.copy(desktopDpi = nextDpi))
                                displayProfile.externalDisplayId?.let { extId -> WirelessAdbEngine.applyDisplayDensityAsync(extId, nextDpi) }
                            },
                            contentAlignment = Alignment.Center
                        ) { Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = textMain) }
                    }
                }
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.NearMe,
                    iconBg = accentBlue,
                    title = "Kích thước con trỏ",
                    subtitle = settings.pointerSize.label,
                    textMain = textMain,
                    textSub = accentBlue,
                    onClick = { onUpdateSettings(settings.copy(pointerSize = settings.pointerSize.next())) }
                )
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.ScreenRotation,
                    iconBg = accentBlue,
                    title = "Hướng màn hình",
                    subtitle = if (settings.desktopLandscape) "Ngang" else "Dọc",
                    textMain = textMain,
                    textSub = accentBlue,
                    onClick = { onUpdateSettings(settings.copy(desktopLandscape = !settings.desktopLandscape)) }
                )
                SettingsDivider(isDark)
                SettingsSwitchItem(
                    icon = Icons.Outlined.AspectRatio,
                    iconBg = accentBlue,
                    title = "Tự động vừa màn hình",
                    subtitle = "Bật · tỷ lệ theo màn ${displayProfile.externalResolutionText}, desktop luôn gọn trong màn",
                    checked = settings.autoFitDesktopScreen,
                    textMain = textMain,
                    textSub = accentBlue,
                    onCheckedChange = { onUpdateSettings(settings.copy(autoFitDesktopScreen = it)) }
                )
            }
        }

        // 10. Tự động cập nhật từ GitHub Releases không cần gỡ bản cũ (Cố định chữ ký + FileProvider)
        item(key = "app_update_block") {
            SectionTitle("Cập nhật tự động Pixdesk (Giữ nguyên dữ liệu)", textSub)
            Spacer(Modifier.height(6.dp))
            SettingsGroupCard(cardBg) {
                SettingsActionItem(
                    icon = Icons.Outlined.SystemUpdate,
                    iconBg = Color(0xFF10B981),
                    title = if (updateState.availableUpdate != null) {
                        "Tải & Cập nhật ngay ${updateState.availableUpdate!!.tagName}"
                    } else {
                        "Kiểm tra cập nhật tự động (${BuildConfig.VERSION_NAME})"
                    },
                    subtitle = updateState.statusMessage
                        ?: "Mã build ${BuildConfig.VERSION_CODE} · Chạm để kiểm tra & tải tự động từ GitHub Releases",
                    textMain = textMain,
                    textSub = Color(0xFF059669),
                    onClick = {
                        val upd = updateState.availableUpdate
                        if (upd != null) {
                            scope.launch {
                                PixdeskAutoUpdater.downloadAndInstallUpdate(
                                    context = context,
                                    info = upd,
                                    targetDisplayId = displayProfile.displayId
                                )
                            }
                        } else {
                            scope.launch { PixdeskAutoUpdater.checkForUpdates(force = true) }
                        }
                    }
                )
                if (updateState.downloading) {
                    LinearProgressIndicator(
                        progress = { updateState.downloadProgress },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
                SettingsDivider(isDark)
                SettingsActionItem(
                    icon = Icons.Outlined.Upgrade,
                    iconBg = accentBlue,
                    title = "Cài đè từ file APK đã tải sẵn trong máy",
                    subtitle = "Chọn file .apk thủ công nếu đã tải sẵn từ trình duyệt",
                    textMain = textMain,
                    textSub = textSub,
                    onClick = {
                        apkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                    }
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, color: Color) {
    Text(
        text = title,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier.padding(start = 6.dp)
    )
}

@Composable
private fun SettingsGroupCard(bg: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(bg)
            .padding(vertical = 6.dp),
        content = content
    )
}

@Composable
private fun SettingsDivider(isDark: Boolean) {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = if (isDark) Color(0xFF263044) else Color(0xFFE5EAF2),
        thickness = 0.7.dp
    )
}

@Composable
private fun BigQuickPillCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    cardBg: Color,
    btnBg: Color,
    textMain: Color,
    textSub: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(cardBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (active) PixdeskColors.ToggleOnAmber else btnBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(19.dp), tint = if (active) Color(0xFF111827) else textMain)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = textMain, maxLines = 2, lineHeight = 16.sp)
            Text(subtitle, fontSize = 11.sp, color = textSub)
        }
    }
}

@Composable
private fun CircleShortcutItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    btnBg: Color,
    textMain: Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(74.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (active) PixdeskColors.ToggleOnAmber else btnBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (active) Color(0xFF111827) else textMain)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 11.sp, color = textMain, textAlign = TextAlign.Center, lineHeight = 13.sp)
    }
}

@Composable
private fun SettingsSwitchItem(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color = Color.White,
    title: String,
    subtitle: String,
    checked: Boolean,
    textMain: Color,
    textSub: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = textMain)
            Text(subtitle, fontSize = 11.sp, color = textSub, lineHeight = 15.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsActionItem(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color = Color.White,
    title: String,
    subtitle: String,
    textMain: Color,
    textSub: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = textMain)
            Text(subtitle, fontSize = 11.sp, color = textSub, lineHeight = 15.sp)
        }
    }
}

@Composable
private fun SettingsStepperRow(
    title: String,
    valueText: String,
    textMain: Color,
    btnBg: Color,
    accent: Color,
    onMinus: () -> Unit,
    onPlus: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = textMain,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(btnBg)
                .clickable(onClick = onMinus),
            contentAlignment = Alignment.Center
        ) {
            Text("−", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = textMain)
        }
        Text(
            text = valueText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = accent,
            modifier = Modifier.widthIn(min = 52.dp),
            textAlign = TextAlign.Center
        )
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(btnBg)
                .clickable(onClick = onPlus),
            contentAlignment = Alignment.Center
        ) {
            Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = textMain)
        }
    }
}
