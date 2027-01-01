package com.flipafk.hub.ui.pixdesk

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.ScreenSleepCheck
import com.flipafk.hub.dexb.DexOnly
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.dexb.DexbUiState
import com.flipafk.hub.driving.DexDrivingActivity
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PointerSizePreset
import com.flipafk.hub.model.SplitLayoutPreset
import com.flipafk.hub.remote.RemoteControlActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.chrelay.dexbpersonal2.core.ipc.AppLook
import vn.chrelay.dexbpersonal2.core.ipc.CursorStyle
import com.flipafk.hub.dex.DexDisplayTuning
import com.flipafk.hub.dex.DexWallpaperActivity

/** Mọi cài đặt của desktop trong một danh sách, nằm ngay ở trang Cài đặt chung. */
@Composable
fun DesktopSettingsSection(
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onHideApps: () -> Unit,
    /** Hai việc này làm trên điện thoại, nên cửa sổ cài đặt trên desktop không có. */
    onOpenAirMouse: (() -> Unit)? = null,
    onOpenTvCast: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val engine = remember(context) { DexbEngineManager.get(context) }
    val dex by engine.uiState.collectAsState()
    val applied by engine.appliedSummary.collectAsState("")
    val needsReopen by engine.needsReopen.collectAsState()
    LaunchedEffect(dex.desktopDisplayId, settings) { engine.refreshApplied() }
    fun toast(text: String) {
        if (text.isNotBlank()) Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
    // Lưu trước rồi mới gửi cho DeX đang chạy, vì bộ điều khiển đọc lại từ phần đã lưu.
    fun update(next: PixdeskSettings) {
        onUpdateSettings(next)
        engine.applySessionOptions(::toast)
    }
    fun rescale(next: PixdeskSettings) {
        onUpdateSettings(next)
        engine.reapplyDesktopScale(::toast)
    }
    fun openHereOrOnDex(activity: Class<*>) {
        if (dex.desktopDisplayId > 0) DexOnly.openFeature(context, activity) { error -> error?.let(::toast) }
        else context.startActivity(Intent(context, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    DexStatusCard(dex, needsReopen, applied, palette, onOpenTvCast) { engine.reopenDesktop(::toast) }
    PixSectionTitle("DeX", palette)
    PixCard(palette) {
        if (onOpenTvCast != null) {
            ActionRow(Icons.Outlined.Cast, "Kết nối màn hình hoặc TV", null, palette, onOpenTvCast)
            RowLine(palette)
        }
        if (onOpenAirMouse != null) {
            ActionRow(Icons.Outlined.Mouse, "Dùng điện thoại làm chuột", null, palette, onOpenAirMouse)
            RowLine(palette)
        }
        ToggleRow(
            Icons.Outlined.Smartphone, "Chỉ chạy trên DeX",
            "Ứng dụng và Lái xe mở trên màn rời, điện thoại tự thành bàn điều khiển", settings.dexOnlyMode, palette
        ) { onUpdateSettings(settings.copy(dexOnlyMode = it)) }
        RowLine(palette)
        ToggleRow(
            Icons.Outlined.Bolt, "Tự bật khi cắm màn hình", "Sau khi khởi động lại máy, cần có Wi-Fi", dex.autoOpenDexEnabled, palette
        ) { engine.setAutoOpenDex(it) }
        RowLine(palette)
        ActionRow(Icons.Outlined.DirectionsCar, "Chế độ lái xe", "Bản đồ, tốc độ, thời tiết, giá xăng, lỗi xe OBD", palette) {
            openHereOrOnDex(DexDrivingActivity::class.java)
        }
        RowLine(palette)
        ActionRow(Icons.Outlined.SettingsRemote, "Điều khiển TV, máy lạnh", "Samsung, LG, Android TV và bộ phát Broadlink", palette) {
            RemoteControlActivity.open(context)
        }
        RowLine(palette)
        ActionRow(Icons.Outlined.Image, "Hình nền desktop", "Chọn ảnh, dùng chung với màn hình chính của điện thoại", palette) {
            openHereOrOnDex(DexWallpaperActivity::class.java)
        }
        RowLine(palette)
        ActionRow(
            Icons.Outlined.VisibilityOff, "Ẩn ứng dụng",
            if (settings.hiddenPackages.isEmpty()) "Chọn nhiều ứng dụng cùng lúc để ẩn khỏi Pixdesk" else "Đang ẩn ${settings.hiddenPackages.size} ứng dụng", palette, onHideApps
        )
    }
    PixSectionTitle("Cửa sổ trên DeX", palette)
    PixCard(palette) {
        ToggleRow(
            Icons.Outlined.WebAsset, "Cửa sổ nổi", "Bật: app mở thành cửa sổ, kéo và đổi cỡ được. Tắt: app mở phủ hết màn", settings.floatingWindowsEnabled, palette
        ) { update(settings.copy(floatingWindowsEnabled = it)) }
        RowLine(palette)
        ChoiceRow(
            Icons.Outlined.PhoneAndroid, "Khổ ứng dụng trên DeX",
            "Tự động: YouTube, Facebook, TikTok… mở dạng điện thoại, phóng to thì chữ lớn như TV, và được mở lại nếu đang chạy sẵn trên điện thoại",
            listOf(AppLook.AUTO to "Tự động", AppLook.PHONE to "Mọi ứng dụng dạng điện thoại", AppLook.DESKTOP to "Dạng máy tính"),
            settings.dexAppLook, palette
        ) { update(settings.copy(dexAppLook = it)) }
        RowLine(palette)
        ToggleRow(
            Icons.Outlined.OpenInFull, "Nút trên cửa sổ",
            "Đưa chuột sát mép trên cửa sổ để hiện thanh kéo và nút xanh, vàng, đỏ; Cài đặt, Lái xe ở góc phải trên. Quay lại, Home, đa nhiệm dùng nút có sẵn của One UI (cần bật Trợ năng Pixdesk)", settings.dexWindowControls, palette
        ) { onUpdateSettings(settings.copy(dexWindowControls = it)) }
        RowLine(palette)
        ToggleRow(
            Icons.Outlined.CallToAction, "Tự ẩn thanh tác vụ", "Đưa chuột xuống đáy để hiện lại", settings.autoHideDexTaskbar, palette
        ) { update(settings.copy(autoHideDexTaskbar = it)) }
        RowLine(palette)
        ChoiceRow(
            Icons.Outlined.GridView, "Chia màn hình", "2, 3, 4 hoặc 6 cửa sổ cạnh nhau",
            SplitLayoutPreset.entries.map { it to it.label } + (null to "Thôi chia"), settings.splitLayout, palette
        ) { layout ->
            if (layout == null) {
                engine.splitDesktop(0, ::toast)
            } else {
                onUpdateSettings(settings.copy(splitLayout = layout))
                engine.arrangeSplitLayout(layout, ::toast)
            }
        }
    }
    PixSectionTitle("Màn hình", palette)
    PixCard(palette) {
        ChoiceRow(
            Icons.Outlined.ScreenRotation, "Hướng màn hình", null,
            listOf(0, 90, 180, 270).map { it to DexDisplayTuning.rotationLabel(it) }, settings.desktopRotationDegrees, palette
        ) {
            onUpdateSettings(settings.copy(desktopRotationDegrees = it))
            engine.reapplyOutputRotation(::toast)
        }
        RowLine(palette)
        ChoiceRow(
            Icons.Outlined.Hd, "Độ phân giải desktop", null,
            listOf("auto" to "Tự động", "720" to "720", "900" to "900", "1080" to "1080", "1440" to "1440"), settings.dexResolutionPreset, palette
        ) { update(settings.copy(dexResolutionPreset = it)) }
        RowLine(palette)
        ChoiceRow(
            Icons.Outlined.AspectRatio, "Tỷ lệ khung hình", null,
            listOf("auto" to "Tự động", "16:9" to "16:9", "16:10" to "16:10", "21:9" to "21:9", "4:3" to "4:3"), settings.dexAspectPreset, palette
        ) { update(settings.copy(dexAspectPreset = it)) }
        RowLine(palette)
        ChoiceRow(
            Icons.Outlined.FormatSize, "Cỡ hiển thị", null, listOf(85 to "Nhỏ", 100 to "Vừa", 120 to "Lớn"), settings.dexUiSizePercent, palette
        ) { rescale(settings.copy(dexUiSizePercent = it, autoFitDesktopScreen = true)) }
        RowLine(palette)
        ChoiceRow(
            Icons.Outlined.FormatSize, "DPI trên desktop", null,
            listOf<Pair<Int?, String>>(null to "Tự động") + listOf(160, 180, 200, 220, 248, 280, 320, 360).map { it to "$it dpi" },
            settings.desktopDpi.takeIf { !settings.autoFitDesktopScreen }, palette,
            shown = if (settings.autoFitDesktopScreen) "Tự động" else "${settings.desktopDpi} dpi"
        ) { dpi ->
            rescale(if (dpi == null) settings.copy(autoFitDesktopScreen = true) else settings.copy(desktopDpi = dpi, autoFitDesktopScreen = false))
        }
        RowLine(palette)
        ToggleRow(
            Icons.Outlined.FitScreen, "Tự động vừa màn hình",
            if (settings.autoFitDesktopScreen) "Chữ và nút tự vừa với màn rời" else "Đang dùng DPI chọn tay", settings.autoFitDesktopScreen, palette
        ) { rescale(settings.copy(autoFitDesktopScreen = it)) }
        RowLine(palette)
        ToggleRow(
            Icons.Outlined.DesktopWindows, "Tần số quét cao", "Chọn mức cao nhất màn rời hỗ trợ, tự hạ khi máy nóng", settings.boost120Hz, palette
        ) { update(settings.copy(boost120Hz = it)) }
    }
    PixSectionTitle("Chuột và bàn phím", palette)
    PixCard(palette) {
        ChoiceRow(
            Icons.Outlined.Mouse, "Kích thước con trỏ", null, PointerSizePreset.entries.map { it to it.label }, settings.pointerSize, palette
        ) { update(settings.copy(pointerSize = it)) }
        RowLine(palette)
        ChoiceRow(
            Icons.Outlined.Mouse, "Kiểu con trỏ chuột", null, CursorStyle.entries.map { it to it.label },
            CursorStyle.fromId(settings.cursorStyleId), palette
        ) { update(settings.copy(cursorStyleId = it.id)) }
        RowLine(palette)
        ChoiceRow(
            Icons.Outlined.Speed, "Độ nhạy bàn di", null,
            listOf(0.6f, 0.8f, 1f, 1.25f, 1.5f, 2f, 2.5f, 3f).map { it to "%.2fx".format(it) }, settings.touchSensitivity, palette,
            shown = "%.2fx".format(settings.touchSensitivity)
        ) { onUpdateSettings(settings.copy(touchSensitivity = it)) }
        RowLine(palette)
        ToggleRow(
            Icons.Outlined.TouchApp, "Màn ngoài làm bàn di chuột", "Điều khiển desktop ngay trên màn ngoài", settings.coverAsTouchpadOnDex, palette
        ) { update(settings.copy(coverAsTouchpadOnDex = it)) }
        RowLine(palette)
        ToggleRow(Icons.Outlined.Keyboard, "Bàn phím ảo trên desktop", null, dex.softKeyboardEnabled, palette) { engine.setSoftKeyboard(it, ::toast) }
    }
    PixSectionTitle("Pin và màn điện thoại", palette)
    PixCard(palette) {
        ToggleRow(
            Icons.Outlined.MobileOff, "Tắt màn điện thoại khi dùng desktop",
            "Tắt sau 8 giây không chạm mà không khóa máy, DeX vẫn chạy. Chạm, gập máy, bấm nút nguồn hoặc âm lượng để sáng lại", dex.phoneScreenOffEnabled, palette
        ) { engine.setPhoneScreenOff(it, ::toast) }
        RowLine(palette)
        ChoiceRow(
            Icons.Outlined.Bedtime, "Cho máy nghỉ khi bỏ quên DeX", "Theo cài đặt điện thoại: màn tắt đúng thời gian sáng màn hình của máy",
            listOf(-1 to "Theo cài đặt điện thoại", 0 to "Không bao giờ", 5 to "5 phút", 15 to "15 phút", 30 to "30 phút", 60 to "60 phút"), settings.dexRestMinutes, palette
        ) { update(settings.copy(dexRestMinutes = it)) }
        RowLine(palette)
        ScreenSleepRow(palette)
        RowLine(palette)
        ToggleRow(
            Icons.Outlined.BatteryChargingFull, "Sạc trực tiếp, bỏ qua pin",
            "Thử nghiệm. Cần sạc PD từ 25 W; sạc yếu hơn có thể làm sạc chập chờn", settings.directPowerEnabled, palette
        ) { update(settings.copy(directPowerEnabled = it)) }
        if (settings.directPowerEnabled) {
            RowLine(palette)
            ChoiceRow(
                Icons.Outlined.Tune, "Ngưỡng pin dùng điện trực tiếp", null,
                listOf(50, 60, 70, 80, 85, 90, 95, 100).map { it to "$it%" }, settings.directPowerLevel, palette
            ) { update(settings.copy(directPowerLevel = it)) }
        }
    }
}

/** DeX đang ở trạng thái nào thì các mục bên dưới có tác dụng ngay hay chờ tới lần mở sau. */
@Composable
private fun DexStatusCard(
    dex: DexbUiState, needsReopen: Boolean, applied: String, palette: AppllamaPalette, onConnect: (() -> Unit)?, onReopen: () -> Unit
) {
    val running = dex.desktopDisplayId > 0
    PixCard(palette, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            when {
                needsReopen -> "Cần mở lại DeX"
                dex.isBusy -> "DeX đang mở…"
                running -> "DeX đang chạy"
                dex.isConnected -> "DeX chưa chạy"
                else -> "Chưa kết nối bộ điều khiển DeX"
            },
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary
        )
        Text(
            when {
                needsReopen -> "Mục vừa đổi chỉ có tác dụng khi desktop được mở lại. Các ứng dụng đang mở trên DeX sẽ đóng."
                running -> if (applied.isEmpty()) "Đổi mục nào bên dưới là áp dụng ngay." else "Đổi là áp dụng ngay. Hiện tại: $applied"
                dex.isConnected -> "Các mục bên dưới được lưu lại và áp dụng khi mở DeX."
                else -> "Các mục bên dưới được lưu lại, nhưng chỉ chạy sau khi ghép đôi và mở DeX."
            },
            fontSize = 13.sp, lineHeight = 18.sp, color = palette.labelSecondary
        )
        when {
            needsReopen -> Button(onClick = onReopen, enabled = !dex.isBusy, modifier = Modifier.padding(top = 8.dp)) { Text("Mở lại DeX ngay") }
            !running && onConnect != null -> OutlinedButton(onClick = onConnect, modifier = Modifier.padding(top = 8.dp)) {
                Text(if (dex.isConnected) "Mở DeX" else "Kết nối")
            }
        }
    }
}

@Composable
private fun DesktopRow(
    icon: ImageVector, title: String, palette: AppllamaPalette, onClick: () -> Unit, role: Role = Role.Button,
    trailing: (@Composable () -> Unit)? = null, detail: @Composable () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable(role = role, onClick = onClick).heightIn(min = 60.dp).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(palette.accent),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, Modifier.size(21.dp), tint = palette.accentInk) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, color = palette.labelPrimary)
            detail()
        }
        trailing?.invoke()
    }
}

@Composable
private fun Detail(text: String?, palette: AppllamaPalette) {
    if (text != null) Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = palette.labelSecondary)
}

@Composable
private fun ActionRow(icon: ImageVector, title: String, subtitle: String?, palette: AppllamaPalette, onClick: () -> Unit) =
    DesktopRow(icon, title, palette, onClick) { Detail(subtitle, palette) }

/** Chọn thời gian sáng màn hình ngay tại đây, kể cả khi trang của Samsung đang bị khóa. */
@Composable
private fun ScreenSleepRow(palette: AppllamaPalette) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var check by remember { mutableStateOf<ScreenSleepCheck?>(null) }
    suspend fun refresh() {
        check = withContext(Dispatchers.IO) { runCatching { ScreenSleepCheck.read(context) }.getOrNull() }
    }
    LaunchedEffect(Unit) {
        while (true) {
            refresh()
            delay(SLEEP_CHECK_MS)
        }
    }
    val now = check
    ChoiceRow(
        Icons.Outlined.LightMode, "Thời gian sáng màn hình", now?.summary() ?: "Đang kiểm tra…",
        ScreenSleepCheck.CHOICES.map { it to ScreenSleepCheck.timeoutLabel(it) }, now?.timeoutMs ?: 0L, palette,
        shown = when {
            now == null -> ""
            now.chargingKeepsOn -> "Đang luôn sáng khi sạc"
            else -> ScreenSleepCheck.timeoutLabel(now.timeoutMs)
        }
    ) { wanted ->
        scope.launch {
            val error = withContext(Dispatchers.IO) { ScreenSleepCheck.apply(context, wanted) }
            refresh()
            Toast.makeText(
                context, error.ifBlank { "Màn hình sẽ tắt sau ${ScreenSleepCheck.timeoutLabel(wanted)} không chạm." }, Toast.LENGTH_LONG
            ).show()
        }
    }
}

private const val SLEEP_CHECK_MS = 10_000L

@Composable
private fun ToggleRow(
    icon: ImageVector, title: String, subtitle: String?, checked: Boolean, palette: AppllamaPalette, onChange: (Boolean) -> Unit
) = DesktopRow(
    icon, title, palette, { onChange(!checked) }, Role.Switch,
    trailing = { Switch(checked = checked, onCheckedChange = onChange) }
) { Detail(subtitle, palette) }

/** Chạm để chọn trong danh sách nhỏ; giá trị đang dùng hiện dưới tên. */
@Composable
private fun <T> ChoiceRow(
    icon: ImageVector, title: String, subtitle: String?, options: List<Pair<T, String>>, selected: T, palette: AppllamaPalette,
    shown: String = options.firstOrNull { it.first == selected }?.second.orEmpty(), onSelect: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    DesktopRow(icon, title, palette, { open = true }) {
        Detail(subtitle, palette)
        Text(shown, fontSize = 13.sp, color = palette.accent)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label, fontWeight = if (value == selected) FontWeight.SemiBold else FontWeight.Normal) },
                    trailingIcon = if (value == selected) ({ Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)) }) else null,
                    onClick = {
                        open = false
                        onSelect(value)
                    }
                )
            }
        }
    }
}

@Composable
private fun RowLine(palette: AppllamaPalette) {
    HorizontalDivider(Modifier.padding(start = 54.dp), thickness = 0.7.dp, color = palette.hairline)
}
