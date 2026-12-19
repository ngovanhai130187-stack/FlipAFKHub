package com.flipafk.hub.ui.pixdesk

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppFolder
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskUiStyle
import com.flipafk.hub.model.PixdeskWallpaperPreset
import kotlinx.coroutines.launch

/**
 * Trình Hướng Dẫn Mở Khoá Quyền Trợ Năng (Restricted Settings) trên Samsung Galaxy Z Flip 5:
 * Giải quyết triệt để lỗi "Điện thoại chặn không cho bật Pixdesk Quick Control".
 */
@Composable
fun PixdeskPermissionWizardDialog(
    toggleState: SystemToggleState,
    isNotifConnected: Boolean,
    quickActions: QuickActionsController,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(0.94f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Mở khoá quyền Pixdesk (Z Flip 5)", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Close, "Đóng")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // BƯỚC 0 (MỚI — KHUYÊN DÙNG): Chế độ bật/tắt hệ thống trực tiếp không qua bảng nhanh One UI (Shizuku)
                    item(key = "step0_shizuku_direct") {
                        PermissionStepCard(
                            stepTitle = "BẬT/TẮT NGẦM TRỰC TIẾP (Shizuku — không qua One UI)",
                            description = "Kích hoạt 1 lần bằng Gỡ lỗi không dây ngay trên Z Flip 5 (không cần PC, không root). Giúp Wi-Fi, Bluetooth, 4G/5G, Điểm truy cập cá nhân, Vị trí, Máy bay tự bật/tắt ngầm trong 30ms mà KHÔNG phải kéo bảng nhanh One UI!",
                            granted = toggleState.shizukuReady,
                            buttonText = if (toggleState.shizukuReady) "Đã kết nối Shizuku trực tiếp" else "Kết nối / Cấp quyền Shizuku",
                            onClick = { quickActions.requestDirectModeShizuku() }
                        )
                    }

                    // Bước 1: Mở khoá Cài đặt bị hạn chế (Restricted Settings trên Android 13-16 Samsung One UI)
                    item(key = "step1_restricted") {
                        Surface(
                            color = Color(0xFFFFFBEB),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "BƯỚC 1 (QUAN TRỌNG): Mở khoá 'Cài đặt bị hạn chế'",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF92400E)
                                )
                                Text(
                                    "Samsung One UI mặc định khoá Trợ năng cho file APK cài ngoài. Hãy bấm nút bên dưới → nhìn góc trên bên phải bấm dấu 3 chấm (⋮) → chọn 'Cho phép cài đặt bị hạn chế'.",
                                    fontSize = 11.sp,
                                    color = Color(0xFF78350F),
                                    lineHeight = 15.sp
                                )
                                Button(
                                    onClick = { quickActions.openAppInfoToUnlockRestrictedSettings() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Mở Thông tin App Pixdesk (Bước 1)", fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // Bước 2: Bật Pixdesk Quick Control trong Trợ năng
                    item(key = "step2_accessibility") {
                        PermissionStepCard(
                            stepTitle = "BƯỚC 2: Bật Trợ năng 'Pixdesk Quick Control'",
                            description = "Sau Bước 1, vào Ứng dụng đã cài đặt → Pixdesk Quick Control → Bật. Mở khoá: Bật/tắt Wi-Fi, 4G, Bluetooth, Hotspot trực tiếp + Chuột Bay + Thanh mép trái màn ngoài.",
                            granted = toggleState.accessibilityReady,
                            buttonText = "Mở Trợ năng (Bước 2)",
                            onClick = { quickActions.openAccessibilitySettings() }
                        )
                    }

                    // Bước 2.5: Quyền Hiển thị trên ứng dụng khác (Overlay cho DeX & Màn ngoài bền vững)
                    item(key = "step2b_overlay") {
                        PermissionStepCard(
                            stepTitle = "BƯỚC 3: Hiển thị trên ứng dụng khác (Overlay)",
                            description = "Giữ giao diện PC DeX trên màn hình rời và Cover Presentation trên màn ngoài không bị tắt khi gập máy hay chuyển app.",
                            granted = toggleState.canDrawOverlays,
                            buttonText = "Cấp quyền Overlay",
                            onClick = { quickActions.openOverlayPermissionSettings() }
                        )
                    }

                    // Bước 3: Quyền Sửa cài đặt hệ thống (Độ sáng & Tự xoay)
                    item(key = "step3_write_settings") {
                        PermissionStepCard(
                            stepTitle = "BƯỚC 4: Sửa cài đặt hệ thống",
                            description = "Cho phép bật/tắt Tự xoay màn hình & kéo thanh Độ sáng trực tiếp không chuyển trang.",
                            granted = toggleState.canWriteSettings,
                            buttonText = "Cấp quyền Sửa cài đặt",
                            onClick = { quickActions.openWriteSettingsPermission() }
                        )
                    }

                    // Bước 5: Quyền Thông báo & MediaSession
                    item(key = "step4_notifications") {
                        PermissionStepCard(
                            stepTitle = "BƯỚC 5: Quyền đọc Thông báo & Nhạc",
                            description = "Hiện danh sách thông báo thật, chấm đỏ đếm thông báo & điều khiển nhạc trên Quick Panel.",
                            granted = isNotifConnected,
                            buttonText = "Mở quyền Thông báo",
                            onClick = { quickActions.openNotificationListenerSettings() }
                        )
                    }

                    // Bước 6: Không làm phiền (DND)
                    item(key = "step5_dnd") {
                        PermissionStepCard(
                            stepTitle = "BƯỚC 6: Quyền Không làm phiền (DND)",
                            description = "Bật/tắt chế độ Không làm phiền & Im lặng 1 chạm ngay trên Pixdesk.",
                            granted = toggleState.hasDndPolicy,
                            buttonText = "Mở quyền Không làm phiền",
                            onClick = { quickActions.openDndPolicySettings() }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionStepCard(
    stepTitle: String,
    description: String,
    granted: Boolean,
    buttonText: String,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stepTitle, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (granted) {
                    Icon(Icons.Outlined.CheckCircle, null, tint = Color(0xFF10B981), modifier = Modifier.size(18.dp))
                }
            }
            Text(description, fontSize = 11.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                Text(if (granted) "Đã cấp quyền ✅ ($buttonText)" else buttonText, fontSize = 12.sp)
            }
        }
    }
}

/**
 * Hộp thoại chọn danh sách App cho phép chạy trên màn hình ngoài Flex Window
 * + Nút mở nhanh Good Lock MultiStar để Samsung cấp quyền chạy toàn bộ app ngoài màn hình.
 */
@Composable
fun PixdeskCoverAppsDialog(
    allApps: List<AppItem>,
    coverAllowedPackages: Set<String>,
    onToggleCoverApp: (String) -> Unit,
    onEnableAll: () -> Unit,
    onOpenMultiStar: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(0.94f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("App trên màn ngoài Flex Window", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Close, "Đóng")
                    }
                }

                // Giải thích cách để One UI cho phép chạy mọi app trên Flex Window
                Surface(
                    color = Color(0xFFEFF6FF),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Mẹo Z Flip 5: Bật 'Đa cửa sổ cho tất cả ứng dụng' trong Labs và thêm Pixdesk + app bạn chọn vào Good Lock → MultiStar → Launcher Widget để One UI cho phép chạy mượt 100% app ngoài màn hình.",
                            fontSize = 11.sp,
                            color = Color(0xFF1E3A8A),
                            lineHeight = 14.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onOpenMultiStar, modifier = Modifier.weight(1f).height(34.dp), contentPadding = PaddingValues(0.dp)) {
                                Text("Mở MultiStar", fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = onEnableAll, modifier = Modifier.weight(1f).height(34.dp), contentPadding = PaddingValues(0.dp)) {
                                Text("Bật tất cả (${allApps.size})", fontSize = 11.sp)
                            }
                        }
                    }
                }

                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(allApps, key = { "cov_${it.packageName}" }) { app ->
                        val enabled = coverAllowedPackages.isEmpty() || app.packageName in coverAllowedPackages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onToggleCoverApp(app.packageName) }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            app.iconBitmap?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(app.label, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Switch(checked = enabled, onCheckedChange = { onToggleCoverApp(app.packageName) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PixdeskWallpaperDialog(
    settings: PixdeskSettings,
    appRepository: AppRepository,
    onUpdate: (PixdeskSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val persisted = appRepository.persistPickedWallpaper(uri) ?: uri.toString()
                onUpdate(settings.copy(customWallpaperUri = persisted))
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Đổi hình nền & Giao diện Pixdesk", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Đóng") }
                }

                // Bộ chọn phong cách giao diện điện thoại (Appllama Đen / Appllama Sáng / Pastel Cổ điển)
                Text("Phong cách giao diện điện thoại", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PixdeskUiStyle.entries.forEach { st ->
                        val isSel = settings.uiStyle == st
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    when {
                                        isSel && st == PixdeskUiStyle.APPLLAMA_DARK -> Color(0xFF141414)
                                        isSel && st == PixdeskUiStyle.APPLLAMA_LIGHT -> Color(0xFFF0DCC8)
                                        isSel -> Color(0xFF2563EB)
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    }
                                )
                                .border(
                                    width = if (isSel) 1.5.dp else 0.8.dp,
                                    color = if (isSel) Color(0xFFF0DCC8) else Color.Gray.copy(alpha = 0.3f),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    val matchingWp = when (st) {
                                        PixdeskUiStyle.APPLLAMA_DARK -> PixdeskWallpaperPreset.APPLLAMA_OBSIDIAN
                                        PixdeskUiStyle.APPLLAMA_LIGHT -> PixdeskWallpaperPreset.APPLLAMA_LIGHT
                                        PixdeskUiStyle.PASTEL_CLASSIC -> PixdeskWallpaperPreset.PASTEL_SKY_CREAM
                                    }
                                    onUpdate(settings.copy(uiStyle = st, wallpaperPreset = matchingWp, customWallpaperUri = null))
                                }
                                .padding(vertical = 9.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = st.label,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = when {
                                    isSel && st == PixdeskUiStyle.APPLLAMA_DARK -> Color(0xFFF0DCC8)
                                    isSel && st == PixdeskUiStyle.APPLLAMA_LIGHT -> Color(0xFF221C16)
                                    isSel -> Color.White
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1
                            )
                        }
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(PixdeskWallpaperPreset.entries, key = { it.id }) { wp ->
                        val selected = settings.customWallpaperUri == null && settings.wallpaperPreset == wp
                        Box(
                            modifier = Modifier
                                .size(width = 108.dp, height = 68.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(wp.topLeftHex), Color(wp.topRightHex), Color(wp.bottomLeftHex), Color(wp.bottomRightHex))
                                    )
                                )
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) Color(0xFF2563EB) else Color.Gray.copy(alpha = 0.4f),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .clickable { onUpdate(settings.copy(wallpaperPreset = wp, customWallpaperUri = null)) }
                                .padding(8.dp),
                            contentAlignment = Alignment.BottomStart
                        ) {
                            Text(
                                text = wp.title,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (wp.isDark) Color.White else Color(0xFF111827),
                                maxLines = 1
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { picker.launch("image/*") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Image, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Chọn ảnh nền từ Thư viện máy", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun PixdeskHiddenAppsDialog(
    allApps: List<AppItem>,
    hiddenPackages: Set<String>,
    onToggleHidden: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(0.92f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Ứng dụng đã ẩn (${hiddenPackages.size})", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Đóng") }
                }
                Spacer(Modifier.height(6.dp))
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(allApps, key = { "hid_${it.packageName}" }) { app ->
                        val isHidden = app.packageName in hiddenPackages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onToggleHidden(app.packageName) }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            app.iconBitmap?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(app.label, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Switch(checked = isHidden, onCheckedChange = { onToggleHidden(app.packageName) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PixdeskCreateFolderDialog(
    visibleApps: List<AppItem>,
    onCreate: (String, List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var folderName by remember { mutableStateOf("") }
    var selectedPkgs by remember { mutableStateOf<Set<String>>(emptySet()) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(0.92f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Tạo thư mục mới", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Đóng") }
                }

                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    placeholder = { Text("Tên thư mục (VD: Công việc, Game AFK...)", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(visibleApps, key = { "cf_${it.packageName}" }) { app ->
                        val checked = app.packageName in selectedPkgs
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedPkgs = if (checked) selectedPkgs - app.packageName else selectedPkgs + app.packageName
                                }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            app.iconBitmap?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(app.label, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Checkbox(checked = checked, onCheckedChange = {
                                selectedPkgs = if (it) selectedPkgs + app.packageName else selectedPkgs - app.packageName
                            })
                        }
                    }
                }

                Button(
                    onClick = {
                        val finalName = folderName.trim().ifEmpty { "Thư mục" }
                        onCreate(finalName, selectedPkgs.toList())
                    },
                    enabled = selectedPkgs.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Tạo thư mục (${selectedPkgs.size} app)")
                }
            }
        }
    }
}

@Composable
fun PixdeskFolderViewerDialog(
    folder: AppFolder,
    appsByPackage: Map<String, AppItem>,
    onLaunchApp: (AppItem) -> Unit,
    onDeleteFolder: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val folderApps = folder.packageNames.mapNotNull { appsByPackage[it] }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.9f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(folder.name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Row {
                        IconButton(onClick = { onDeleteFolder(folder.id); onDismiss() }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Delete, "Xoá thư mục", tint = Color(0xFFDC2626))
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Close, "Đóng")
                        }
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(folderApps, key = { "fv_${it.packageName}" }) { app ->
                        Column(
                            modifier = Modifier
                                .width(64.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onDismiss(); onLaunchApp(app) }
                                .padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            app.iconBitmap?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = app.label, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(app.label, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
