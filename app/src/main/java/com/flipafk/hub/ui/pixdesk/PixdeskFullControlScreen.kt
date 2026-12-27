package com.flipafk.hub.ui.pixdesk

import vn.chrelay.dexbpersonal2.core.ipc.CursorStyle
import com.flipafk.hub.driving.DexDrivingActivity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.flipafk.hub.BuildConfig
import com.flipafk.hub.R
import com.flipafk.hub.data.PixdeskAutoUpdater
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.dex.DexDisplayTuning
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.withTheme
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.widget.DexWidgetProvider
import com.flipafk.hub.widget.PanelWidgetProvider
import kotlinx.coroutines.launch
import java.io.File

private enum class SettingsPage(val title: String, val summary: String, val icon: ImageVector) {
    LOOK("Theme và giao diện", "Màu, hình nền, biểu tượng", Icons.Outlined.Palette),
    WIDGET("Widget", "Lối tắt ở màn hình chính và màn ngoài", Icons.Outlined.Widgets),
    COVER("Màn hình ngoài", "Khi gập máy, cỡ và khung hình", Icons.Outlined.Smartphone),
    DEX("DeX và màn hình rời", "Tự mở, độ phân giải, con trỏ", Icons.Outlined.DesktopWindows),
    KEYBOARD("Bàn phím", "Tiếng Việt, chiều cao, bàn phím DeX", Icons.Outlined.Keyboard),
    ACCESS("Quyền và màn trong", "Trợ năng, gỡ lỗi Wi-Fi, khoá màn trong", Icons.Outlined.AdminPanelSettings),
    SYSTEM("Cập nhật và hệ thống", "Phiên bản, cài từ tệp, tắt hẳn", Icons.Outlined.SystemUpdate)
}

/**
 * Nơi duy nhất chứa mọi cài đặt của Pixdesk trên màn trong: một danh sách nhóm, mỗi nhóm mở ra một trang.
 */
@Composable
fun PixdeskFullControlScreen(
    settings: PixdeskSettings,
    displayProfile: DisplayProfile,
    toggleState: SystemToggleState,
    totalInstalledApps: Int,
    quickActions: QuickActionsController,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onSetAutoRotate: (Boolean) -> Unit,
    onToggleInnerLock: (Boolean) -> Unit,
    onToggleAdvancedCoverBar: (Boolean) -> Unit,
    onToggleVirtualNavBar: (Boolean) -> Unit,
    onOpenAirMouse: () -> Unit,
    onOpenTvCast: () -> Unit,
    onOpenWallpaper: () -> Unit,
    onOpenHiddenApps: () -> Unit,
    onOpenCoverAppsPicker: () -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onOpenWirelessAdb: () -> Unit,
    onRepairCoverGeometry: () -> Unit,
    onDisableAccessibility: () -> Unit,
    onShutdownPixdeskCompletely: () -> Unit,
    onBack: () -> Unit
) {
    val palette = AppllamaTheme.paletteFor(settings)
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    val goBack = { if (page != null) page = null else onBack() }
    BackHandler(onBack = goBack)

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = goBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", tint = palette.labelPrimary)
            }
            Text(
                text = page?.title ?: "Cài đặt",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = palette.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        key(page) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().fadeUnderHeader(listState),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when (page) {
                            null -> PixCard(palette) {
                                SettingsPage.entries.forEachIndexed { index, entry ->
                                    if (index > 0) PixDivider(palette)
                                    SettingsPageRow(entry, palette) { page = entry }
                                }
                            }
                            SettingsPage.COVER -> CoverSettings(
                                settings, totalInstalledApps, palette, onUpdateSettings, onSetAutoRotate,
                                onToggleAdvancedCoverBar, onOpenCoverAppsPicker, onRepairCoverGeometry
                            )
                            SettingsPage.DEX -> DexSettings(settings, displayProfile, palette, onUpdateSettings, onOpenAirMouse, onOpenTvCast)
                            SettingsPage.LOOK -> LookSettings(
                                settings, palette, onUpdateSettings, onOpenWallpaper, onOpenHiddenApps, onToggleVirtualNavBar
                            )
                            SettingsPage.WIDGET -> WidgetSettings(palette)
                            SettingsPage.KEYBOARD -> KeyboardSettings(settings, displayProfile, palette, quickActions, onUpdateSettings, onOpenPermissionWizard)
                            SettingsPage.ACCESS -> AccessSettings(
                                settings, toggleState, palette, onToggleInnerLock, onOpenPermissionWizard, onOpenWirelessAdb, onDisableAccessibility
                            )
                            SettingsPage.SYSTEM -> SystemSettings(settings, displayProfile, palette, onShutdownPixdeskCompletely)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPageRow(page: SettingsPage, palette: AppllamaPalette, onClick: () -> Unit) {
    if (palette.isMinimal) {
        PixNavRow(page.icon, page.title, null, palette, onClick = onClick)
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(palette.surfaceRaised),
            contentAlignment = Alignment.Center
        ) {
            Icon(page.icon, null, Modifier.size(22.dp), tint = palette.accent)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(page.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary)
            Text(page.summary, fontSize = 12.sp, color = palette.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = palette.labelTertiary)
    }
}

/** Những mục ít dùng, chỉ hiện khi bấm mở. */
@Composable
private fun AdvancedSection(palette: AppllamaPalette, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Nâng cao", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.labelSecondary, modifier = Modifier.weight(1f))
        Icon(
            if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            if (expanded) "Thu gọn" else "Mở",
            Modifier.size(20.dp),
            tint = palette.labelTertiary
        )
    }
    if (expanded) content()
}

@Composable
private fun WidgetSettings(palette: AppllamaPalette) {
    val context = LocalContext.current
    fun pin(provider: Class<*>) {
        val manager = AppWidgetManager.getInstance(context)
        val pinned = manager.isRequestPinAppWidgetSupported &&
            manager.requestPinAppWidget(ComponentName(context, provider), null, null)
        if (!pinned) Toast.makeText(context, "Hãy giữ màn hình chính, chọn Widget rồi tìm Pixdesk", Toast.LENGTH_LONG).show()
    }
    WidgetCard("Lối tắt Pixdesk", "Màn ngoài, DeX, Lái xe và Lily AI", R.drawable.widget_preview_panel, 92.dp, palette) {
        pin(PanelWidgetProvider::class.java)
    }
    WidgetCard("Bật tắt DeX", "Một chạm, đổi màu khi DeX đang chạy", R.drawable.widget_preview_dex, 92.dp, palette) {
        pin(DexWidgetProvider::class.java)
    }
    WidgetCard("Màn hình ngoài", "Đồng hồ và ba lối tắt khi gập máy", R.drawable.widget_preview_cover, 170.dp, palette, onAdd = null)
    Text(
        text = "Để thêm widget màn ngoài, mở Cài đặt của máy, chọn Màn hình ngoài, Widget, rồi chọn Pixdesk.",
        fontSize = 13.sp,
        color = palette.labelSecondary,
        modifier = Modifier.padding(horizontal = 16.dp)
    )
}

@Composable
private fun WidgetCard(
    title: String,
    description: String,
    @DrawableRes preview: Int,
    previewHeight: Dp,
    palette: AppllamaPalette,
    onAdd: (() -> Unit)?
) {
    PixCard(palette) {
        Column(modifier = Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(palette.surfaceRaised).padding(14.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(painterResource(preview), null, Modifier.height(previewHeight))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.labelPrimary)
                    Text(description, fontSize = 12.sp, color = palette.labelTertiary)
                }
                if (onAdd != null) {
                    Text(
                        text = "Thêm",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accentInk,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.accent)
                            .clickable(onClick = onAdd)
                            .padding(horizontal = 18.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CoverSettings(
    settings: PixdeskSettings,
    totalInstalledApps: Int,
    palette: AppllamaPalette,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onSetAutoRotate: (Boolean) -> Unit,
    onToggleAdvancedCoverBar: (Boolean) -> Unit,
    onOpenCoverAppsPicker: () -> Unit,
    onRepairCoverGeometry: () -> Unit
) {
    val appCount = if (settings.coverAllowedPackages.isEmpty()) totalInstalledApps else settings.coverAllowedPackages.size
    PixCard(palette) {
        PixSwitchRow("Dùng Pixdesk khi gập máy", "Thay cho Good Lock", settings.replaceSamsungCoverHome, palette) {
            onUpdateSettings(settings.copy(replaceSamsungCoverHome = it))
        }
        PixDivider(palette)
        PixSwitchRow("Tự chuyển app ra màn ngoài", "Khi app mở ở màn trong lúc đang gập", settings.autoMoveToCoverEnabled, palette) {
            onUpdateSettings(settings.copy(autoMoveToCoverEnabled = it))
        }
        PixDivider(palette)
        PixSwitchRow("Tự xoay màn hình", "Chung với nút Tự xoay của máy", settings.coverAutoRotateEnabled, palette, onSetAutoRotate)
        PixDivider(palette)
        PixSwitchRow("Chạm hai lần để tắt màn hình", null, settings.doubleTapToSleepEnabled, palette) {
            onUpdateSettings(settings.copy(doubleTapToSleepEnabled = it))
        }
    }
    PixCard(palette) {
        PixNavRow(null, "Ứng dụng trên màn ngoài", "$appCount", palette, onClick = onOpenCoverAppsPicker)
        PixDivider(palette)
        PixStepperRow(
            title = "Cỡ giao diện",
            value = "${settings.coverUiScalePercent}%",
            palette = palette,
            onMinus = { onUpdateSettings(settings.copy(coverUiScalePercent = (settings.coverUiScalePercent - 5).coerceIn(75, 125))) },
            onPlus = { onUpdateSettings(settings.copy(coverUiScalePercent = (settings.coverUiScalePercent + 5).coerceIn(75, 125))) }
        )
        PixDivider(palette)
        PixChoiceRow("Số cột ứng dụng", listOf(3 to "3", 4 to "4", 5 to "5"), settings.coverGridColumns, palette) {
            onUpdateSettings(settings.copy(coverGridColumns = it))
        }
    }
    AdvancedSection(palette) {
        PixCard(palette) {
            PixChoiceRow(
                title = "Khung hình",
                options = listOf("fit_full" to "Chuẩn", "safe_4_3" to "Gọn", "natural" to "One UI"),
                selected = settings.coverLayoutMode,
                palette = palette
            ) { onUpdateSettings(settings.copy(coverLayoutMode = it)) }
            PixDivider(palette)
            PixNavRow(null, "Khôi phục cỡ và khung gốc", null, palette, onClick = onRepairCoverGeometry)
            PixDivider(palette)
            PixSwitchRow("Thanh mở app ở mép trái", null, settings.advancedCoverLauncher, palette, onToggleAdvancedCoverBar)
            PixDivider(palette)
            PixSwitchRow("An toàn cho app ngân hàng", "Tự ẩn lớp phủ khi mở ngân hàng hoặc game", settings.bankingSafeModeEnabled, palette) {
                onUpdateSettings(settings.copy(bankingSafeModeEnabled = it))
            }
        }
    }
}

@Composable
private fun DexSettings(
    settings: PixdeskSettings,
    displayProfile: DisplayProfile,
    palette: AppllamaPalette,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onOpenAirMouse: () -> Unit,
    onOpenTvCast: () -> Unit
) {
    val context = LocalContext.current
    val engine = remember(context) { DexbEngineManager.get(context) }
    val dex by engine.uiState.collectAsState()
    val setDpi: (Int) -> Unit = { dpi ->
        onUpdateSettings(settings.copy(desktopDpi = dpi.coerceIn(160, 360), autoFitDesktopScreen = false))
        engine.reapplyDesktopScale()
    }
    PixCard(palette) {
        PixNavRow(Icons.Outlined.Cast, "Kết nối màn hình hoặc TV", null, palette, onClick = onOpenTvCast)
        PixDivider(palette)
        PixNavRow(Icons.Outlined.SettingsRemote, "Dùng điện thoại làm chuột", null, palette, onClick = onOpenAirMouse)
    }
    val applied by engine.appliedSummary.collectAsState("")
    LaunchedEffect(dex.desktopDisplayId, settings) { engine.refreshApplied() }
    fun toast(text: String) {
        if (text.isNotBlank()) Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
    // Lưu trước rồi mới gửi cho DeX đang chạy, vì bộ điều khiển đọc lại từ phần đã lưu.
    fun update(next: PixdeskSettings) {
        onUpdateSettings(next)
        engine.applySessionOptions(::toast)
    }

    PixSectionTitle("Khi dùng DeX", palette)
    PixCard(palette) {
        PixSwitchRow("Tự bật khi cắm màn hình", "Sau khi khởi động lại máy, cần có Wi-Fi", dex.autoOpenDexEnabled, palette) { engine.setAutoOpenDex(it) }
        PixDivider(palette)
        PixSwitchRow(
            "Tắt màn điện thoại",
            "Tắt sau 8 giây không chạm. Chạm, gập máy hoặc bấm nút nguồn để sáng lại",
            dex.phoneScreenOffEnabled, palette
        ) { engine.setPhoneScreenOff(it) }
        PixDivider(palette)
        PixSwitchRow("Tự mở bàn di chuột trên điện thoại", "Khi bật, màn ngoài luôn sáng", settings.coverAsTouchpadOnDex, palette) {
            update(settings.copy(coverAsTouchpadOnDex = it))
        }
        PixDivider(palette)
        PixSwitchRow("Bàn phím ảo trên desktop", null, dex.softKeyboardEnabled, palette) { engine.setSoftKeyboard(it, ::toast) }
    }
    PixSectionTitle("Cửa sổ", palette)
    PixCard(palette) {
        PixSwitchRow("Cửa sổ nổi", "App mở dạng cửa sổ thay vì toàn màn hình", settings.floatingWindowsEnabled, palette) {
            update(settings.copy(floatingWindowsEnabled = it))
        }
        PixDivider(palette)
        PixSwitchRow("Tự ẩn thanh tác vụ", "Đưa chuột xuống đáy để hiện lại", settings.autoHideDexTaskbar, palette) {
            update(settings.copy(autoHideDexTaskbar = it))
        }
        PixDivider(palette)
        PixNavRow(null, "Chia màn hình", settings.splitLayout.label, palette) {
            val next = settings.splitLayout.next()
            onUpdateSettings(settings.copy(splitLayout = next))
            engine.arrangeSplitLayout(next, ::toast)
        }
        PixDivider(palette)
        PixNavRow(null, "Hình nền", null, palette) {
            val pick = Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Chọn hình nền").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(pick) }.isFailure) toast("Máy không mở được phần chọn hình nền.")
        }
    }
    PixSectionTitle("Hình ảnh", palette)
    PixCard(palette) {
        PixSwitchRow(
            "Tần số quét cao", "Chọn mức cao nhất màn rời hỗ trợ, tự hạ khi máy nóng", settings.boost120Hz, palette
        ) { update(settings.copy(boost120Hz = it)) }
        PixDivider(palette)
        PixChoiceRow(
            "Độ phân giải", listOf("auto" to "Tự động", "720" to "720", "900" to "900", "1080" to "1080", "1440" to "1440"),
            settings.dexResolutionPreset, palette
        ) { update(settings.copy(dexResolutionPreset = it)) }
        PixDivider(palette)
        PixChoiceRow(
            "Tỷ lệ khung hình", listOf("auto" to "Tự động", "16:9" to "16:9", "16:10" to "16:10", "21:9" to "21:9", "4:3" to "4:3"),
            settings.dexAspectPreset, palette
        ) { update(settings.copy(dexAspectPreset = it)) }
        PixDivider(palette)
        PixNavRow(null, "Hướng màn rời", DexDisplayTuning.rotationLabel(settings.desktopRotationDegrees), palette) {
            onUpdateSettings(settings.copy(desktopRotationDegrees = (settings.desktopRotationDegrees + 90) % 360))
            engine.reapplyOutputRotation(::toast)
        }
        PixDivider(palette)
        PixSwitchRow(
            title = "Tự vừa màn hình",
            subtitle = if (settings.autoFitDesktopScreen) "Theo màn rời ${displayProfile.externalResolutionText}" else null,
            checked = settings.autoFitDesktopScreen,
            palette = palette
        ) {
            onUpdateSettings(settings.copy(autoFitDesktopScreen = it))
            engine.reapplyDesktopScale()
        }
        PixDivider(palette)
        PixChoiceRow("Cỡ hiển thị", listOf(85 to "Nhỏ", 100 to "Vừa", 120 to "Lớn"), settings.dexUiSizePercent, palette) {
            onUpdateSettings(settings.copy(dexUiSizePercent = it, autoFitDesktopScreen = true))
            engine.reapplyDesktopScale()
        }
        PixDivider(palette)
        PixStepperRow(
            title = "DPI",
            value = if (settings.autoFitDesktopScreen) "Tự động" else "${settings.desktopDpi} dpi",
            palette = palette,
            onMinus = { setDpi(settings.desktopDpi - 12) },
            onPlus = { setDpi(settings.desktopDpi + 12) }
        )
        if (applied.isNotEmpty()) {
            PixDivider(palette)
            PixNavRow(null, "Đang chạy", applied, palette) { engine.refreshApplied() }
        }
    }
    PixSectionTitle("Con trỏ của bàn di", palette)
    PixCard(palette) {
        PixNavRow(null, "Kích thước", settings.pointerSize.label, palette) {
            onUpdateSettings(settings.copy(pointerSize = settings.pointerSize.next()))
        }
        PixDivider(palette)
        val cursor = CursorStyle.fromId(settings.cursorStyleId)
        PixNavRow(null, "Kiểu", cursor.label, palette) {
            update(settings.copy(cursorStyleId = CursorStyle.entries[(cursor.ordinal + 1) % CursorStyle.entries.size].id))
        }
        PixDivider(palette)
        PixStepperRow(
            title = "Độ nhạy",
            value = "%.2fx".format(settings.touchSensitivity),
            palette = palette,
            onMinus = { onUpdateSettings(settings.copy(touchSensitivity = (settings.touchSensitivity - 0.15f).coerceIn(0.6f, 3.0f))) },
            onPlus = { onUpdateSettings(settings.copy(touchSensitivity = (settings.touchSensitivity + 0.15f).coerceIn(0.6f, 3.0f))) }
        )
    }
    PixSectionTitle("Pin", palette)
    PixCard(palette) {
        PixSwitchRow(
            "Sạc trực tiếp, bỏ qua pin",
            "Thử nghiệm. Cần sạc PD từ 25 W; sạc yếu hơn có thể làm sạc chập chờn",
            settings.directPowerEnabled, palette
        ) { update(settings.copy(directPowerEnabled = it)) }
        if (settings.directPowerEnabled) {
            PixDivider(palette)
            PixStepperRow(
                "Dùng điện trực tiếp từ", "${settings.directPowerLevel}%", palette,
                onMinus = { update(settings.copy(directPowerLevel = (settings.directPowerLevel - 5).coerceIn(50, 100))) },
                onPlus = { update(settings.copy(directPowerLevel = (settings.directPowerLevel + 5).coerceIn(50, 100))) }
            )
        }
    }
    PixCard(palette) {
        PixNavRow(null, "Chế độ lái xe", null, palette) {
            context.startActivity(Intent(context, DexDrivingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

@Composable
private fun LookSettings(
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onOpenWallpaper: () -> Unit,
    onOpenHiddenApps: () -> Unit,
    onToggleVirtualNavBar: (Boolean) -> Unit
) {
    PixCard(palette) {
        PixThemePicker(settings.uiStyle, palette) { onUpdateSettings(settings.withTheme(it)) }
    }
    PixCard(palette) {
        PixNavRow(null, "Hình nền", null, palette, onClick = onOpenWallpaper)
        PixDivider(palette)
        PixStepperRow(
            title = "Cỡ giao diện màn trong",
            value = "${settings.uiScalePercent}%",
            palette = palette,
            onMinus = { onUpdateSettings(settings.copy(uiScalePercent = (settings.uiScalePercent - 5).coerceIn(70, 120))) },
            onPlus = { onUpdateSettings(settings.copy(uiScalePercent = (settings.uiScalePercent + 5).coerceIn(70, 120))) }
        )
    }
    PixCard(palette) {
        PixStepperRow(
            title = "Cỡ biểu tượng",
            value = "${settings.iconScalePercent}%",
            palette = palette,
            onMinus = { onUpdateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent - 10).coerceIn(50, 160))) },
            onPlus = { onUpdateSettings(settings.copy(iconScalePercent = (settings.iconScalePercent + 10).coerceIn(50, 160))) }
        )
        PixDivider(palette)
        PixSwitchRow("Bỏ nền trắng của biểu tượng", null, settings.transparentIconsEnabled, palette) {
            onUpdateSettings(settings.copy(transparentIconsEnabled = it))
        }
        PixDivider(palette)
        PixSwitchRow("Số đếm thông báo", null, settings.showNotificationBadge, palette) {
            onUpdateSettings(settings.copy(showNotificationBadge = it))
        }
        PixDivider(palette)
        PixNavRow(null, "Ứng dụng đã ẩn", "${settings.hiddenPackages.size}", palette, onClick = onOpenHiddenApps)
    }
    AdvancedSection(palette) {
        PixCard(palette) {
            PixNavRow(null, "Thanh Dock", settings.dockPinMode.label, palette) {
                onUpdateSettings(settings.copy(dockPinMode = settings.dockPinMode.next()))
            }
            PixDivider(palette)
            PixStepperRow(
                title = "Cỡ thanh Dock và cửa sổ",
                value = "${settings.taskScalePercent}%",
                palette = palette,
                onMinus = { onUpdateSettings(settings.copy(taskScalePercent = (settings.taskScalePercent - 5).coerceIn(70, 140))) },
                onPlus = { onUpdateSettings(settings.copy(taskScalePercent = (settings.taskScalePercent + 5).coerceIn(70, 140))) }
            )
            PixDivider(palette)
            PixSwitchRow("Thanh điều hướng ảo", null, settings.virtualNavBarEnabled, palette, onToggleVirtualNavBar)
            if (settings.virtualNavBarEnabled) {
                PixDivider(palette)
                PixSwitchRow("Chỉ hiện ở màn ngoài", null, settings.virtualNavBarCoverOnly, palette) {
                    onUpdateSettings(settings.copy(virtualNavBarCoverOnly = it))
                }
            }
        }
    }
}

@Composable
private fun KeyboardSettings(
    settings: PixdeskSettings,
    displayProfile: DisplayProfile,
    palette: AppllamaPalette,
    quickActions: QuickActionsController,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onOpenPermissionWizard: () -> Unit
) {
    val context = LocalContext.current
    val floatingKeyboardActive by FlipControlAccessibilityService.floatingKeyboardActiveFlow.collectAsState()
    PixCard(palette) {
        PixChoiceRow("Ngôn ngữ gõ", listOf(true to "Tiếng Việt (Telex)", false to "English"), settings.keyboardVietnameseTelex, palette) {
            onUpdateSettings(settings.copy(keyboardVietnameseTelex = it))
        }
        PixDivider(palette)
        PixStepperRow(
            title = "Chiều cao bàn phím",
            value = "${settings.keyboardHeightPercent}%",
            palette = palette,
            onMinus = { onUpdateSettings(settings.copy(keyboardHeightPercent = (settings.keyboardHeightPercent - 4).coerceIn(18, 62))) },
            onPlus = { onUpdateSettings(settings.copy(keyboardHeightPercent = (settings.keyboardHeightPercent + 4).coerceIn(18, 62))) }
        )
        PixDivider(palette)
        PixSwitchRow("Bàn phím ảo trên DeX", null, floatingKeyboardActive, palette) {
            if (!FlipControlAccessibilityService.toggleFloatingKeyboard(displayProfile.externalDisplayId ?: displayProfile.displayId)) {
                Toast.makeText(context, "Cần bật Trợ năng để mở bàn phím ảo", Toast.LENGTH_LONG).show()
                onOpenPermissionWizard()
            }
        }
    }
    PixCard(palette) {
        PixNavRow(null, "Bật bàn phím Pixdesk trong máy", null, palette) { quickActions.openInputMethodSettings() }
        PixDivider(palette)
        PixNavRow(null, "Đổi bàn phím đang dùng", null, palette) { quickActions.showInputMethodPicker() }
    }
}

@Composable
private fun AccessSettings(
    settings: PixdeskSettings,
    toggleState: SystemToggleState,
    palette: AppllamaPalette,
    onToggleInnerLock: (Boolean) -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onOpenWirelessAdb: () -> Unit,
    onDisableAccessibility: () -> Unit
) {
    PixCard(palette) {
        PixNavRow(null, "Quyền của Pixdesk", if (toggleState.accessibilityReady) "Trợ năng đã bật" else "Còn thiếu", palette, onClick = onOpenPermissionWizard)
        PixDivider(palette)
        PixNavRow(null, "Gỡ lỗi Wi-Fi", if (toggleState.wirelessAdbConnected) "Đã kết nối" else "Chưa kết nối", palette, onClick = onOpenWirelessAdb)
        if (toggleState.accessibilityReady) {
            PixDivider(palette)
            PixNavRow(null, "Tạm tắt Trợ năng", "Cho app ngân hàng", palette, onClick = onDisableAccessibility)
        }
    }
    PixCard(palette) {
        PixSwitchRow("Khoá cảm ứng màn trong", "Khi màn trong hỏng hoặc tự bấm", settings.innerTouchLocked, palette, onToggleInnerLock)
    }
}

@Composable
private fun SystemSettings(
    settings: PixdeskSettings,
    displayProfile: DisplayProfile,
    palette: AppllamaPalette,
    onShutdownPixdeskCompletely: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateState by PixdeskAutoUpdater.state.collectAsState()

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

    val update = updateState.availableUpdate
    PixCard(palette) {
        PixNavRow(
            icon = null,
            title = if (update != null) "Cập nhật ${update.tagName}" else "Kiểm tra cập nhật",
            value = when {
                updateState.checking -> "Đang tìm…"
                updateState.downloading -> "${(updateState.downloadProgress * 100).toInt()}%"
                update != null -> null
                else -> BuildConfig.VERSION_NAME.substringBefore('-')
            },
            palette = palette
        ) {
            if (update != null) {
                PixdeskAutoUpdater.startDownloadAndInstall(context = context, info = update, targetDisplayId = displayProfile.displayId)
            } else {
                scope.launch { PixdeskAutoUpdater.checkForUpdates(force = true) }
            }
        }
        if (updateState.downloading) {
            LinearProgressIndicator(progress = { updateState.downloadProgress }, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
        }
        updateState.statusMessage?.takeIf { update == null }?.let { msg ->
            Text(msg, fontSize = 12.sp, color = palette.labelTertiary, modifier = Modifier.padding(bottom = 10.dp))
        }
        PixDivider(palette)
        PixNavRow(null, "Cài từ tệp APK", null, palette) {
            apkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
        }
    }
    if (settings.pixdeskEnabled) {
        PixCard(palette) {
            PixNavRow(Icons.Outlined.PowerSettingsNew, "Tắt hẳn Pixdesk", null, palette, danger = true, onClick = onShutdownPixdeskCompletely)
        }
    }
}
