package com.flipafk.hub.ui.pixdesk

import android.widget.Toast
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.data.WirelessAdbNotificationHelper
import com.flipafk.hub.model.AppFolder
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskUiStyle
import com.flipafk.hub.model.PixdeskWallpaperPreset
import com.flipafk.hub.ui.cover.followCoverRotation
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
    onOpenWirelessAdb: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val wizardCtx = LocalContext.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.followCoverRotation().fillMaxSize(0.94f),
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
                    // BƯỚC 0 (THAY SHIZUKU HOÀN TOÀN): Gỡ lỗi Wi-Fi tích hợp sẵn ngay trong Pixdesk — ghép nối 1 lần dùng vĩnh viễn!
                    item(key = "step0_wireless_adb") {
                        PermissionStepCard(
                            stepTitle = "GỠ LỖI WI-FI TÍCH HỢP (Thay Shizuku — làm 1 lần)",
                            description = "Ghép nối mã 6 số trực tiếp ngay trong Pixdesk (không cần cài Shizuku, không cần PC, không root). Tự động kích hoạt: Wi-Fi, Bluetooth, 4G/5G, Điểm truy cập, Vị trí, Máy bay ngầm 25ms + mở chế độ Desktop DeX thực thụ trên màn rời!",
                            granted = toggleState.wirelessAdbConnected,
                            buttonText = when {
                                toggleState.wirelessAdbConnected -> "Đã kết nối Gỡ lỗi Wi-Fi trực tiếp"
                                toggleState.wirelessAdbPaired -> "Đã ghép nối · Kết nối lại ngay"
                                else -> "Mở ghép nối Gỡ lỗi Wi-Fi (1 lần)"
                            },
                            onClick = {
                                onDismiss()
                                onOpenWirelessAdb()
                            }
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
                                    "Samsung One UI (Android 14–16) mặc định khoá Trợ năng cho APK cài ngoài:\n1) Nếu nút bị mờ/báo 'Cài đặt bị hạn chế', hãy bấm Mở Trợ năng trước 1 lần.\n2) Sau đó bấm nút bên dưới → góc trên phải bấm dấu 3 chấm (⋮) → chọn 'Cho phép cài đặt bị hạn chế' (hoặc ghép Gỡ lỗi Wi-Fi ở trên để tự mở khoá 100%).",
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

                    // Bước 2: Bật Pixdesk Quick Control trong Trợ năng (tự bật 1 chạm nếu đã có quyền hệ thống/ADB!)
                    item(key = "step2_accessibility") {
                        val canAutoEnable = toggleState.hasWriteSecureSettings || toggleState.wirelessAdbConnected
                        PermissionStepCard(
                            stepTitle = "BƯỚC 2: Bật Trợ năng 'Pixdesk Quick Control'",
                            description = if (canAutoEnable) {
                                "Đã có quyền hệ thống/ADB — bấm nút bên dưới để tự động mở khoá & bật Trợ năng 'Pixdesk Quick Control' ngay trong 1 chạm!"
                            } else {
                                "Sau Bước 1, vào Ứng dụng đã cài đặt → Pixdesk Quick Control → Bật. Mở khoá: Bật/tắt Wi-Fi, 4G, Bluetooth, Hotspot trực tiếp + Chuột Bay + Thanh mép trái màn ngoài."
                            },
                            granted = toggleState.accessibilityReady,
                            buttonText = if (canAutoEnable && !toggleState.accessibilityReady) {
                                "Bật Trợ năng ngay (1 chạm)"
                            } else {
                                "Mở Trợ năng (Bước 2)"
                            },
                            onClick = {
                                if (canAutoEnable && !toggleState.accessibilityReady) {
                                    AccessibilityGuardManager.enableAccessibilityDirectlyAsync(wizardCtx) { ok ->
                                        quickActions.refreshNowAsync()
                                        if (ok) {
                                            Toast.makeText(
                                                wizardCtx,
                                                "Đã bật Trợ năng 'Pixdesk Quick Control' thành công! ✅",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        } else {
                                            quickActions.openAccessibilitySettings()
                                        }
                                    }
                                } else {
                                    quickActions.openAccessibilitySettings()
                                }
                            }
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
            modifier = Modifier.followCoverRotation().fillMaxSize(0.94f),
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
                            val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            cachedImg?.let {
                                Image(bitmap = it, contentDescription = null, modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)))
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

/**
 * Hộp thoại Ghép nối Gỡ lỗi Wi-Fi tích hợp sẵn trong Pixdesk (thay thế hoàn toàn Shizuku!):
 * Tự động dò IP / Cổng ghép nối / Cổng kết nối bằng NsdManager -> nhập mã 6 số 1 lần là chạy vĩnh viễn!
 */
@Composable
fun PixdeskWirelessAdbDialog(
    quickActions: QuickActionsController,
    onConnected: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val adbState by WirelessAdbEngine.state.collectAsState()

    var hostInput by remember { mutableStateOf(adbState.discoveredHost.ifBlank { "127.0.0.1" }) }
    var pairPortInput by remember { mutableStateOf(adbState.discoveredPairPort) }
    var pairCodeInput by remember { mutableStateOf("") }
    var connectPortInput by remember { mutableStateOf(adbState.discoveredConnectPort) }
    var hasNotifPermission by remember { mutableStateOf(WirelessAdbNotificationHelper.hasNotificationPermission(context)) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
        if (granted) {
            WirelessAdbEngine.startPairingNotificationFlow(context)
            quickActions.openWirelessDebuggingSettings()
        }
    }

    DisposableEffect(Unit) {
        WirelessAdbEngine.startPortDiscovery(context)
        onDispose { WirelessAdbEngine.stopPortDiscoveryIfIdle() }
    }

    LaunchedEffect(adbState.discoveredHost, adbState.discoveredPairPort, adbState.discoveredConnectPort) {
        if (adbState.discoveredHost.isNotBlank() && (hostInput.isBlank() || hostInput == "127.0.0.1")) {
            hostInput = adbState.discoveredHost
        }
        if (adbState.discoveredPairPort.isNotBlank()) {
            pairPortInput = adbState.discoveredPairPort
        }
        if (adbState.discoveredConnectPort.isNotBlank()) {
            connectPortInput = adbState.discoveredConnectPort
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color(0xFFF3F4F6),
        disabledTextColor = Color(0xFF9CA3AF),
        focusedContainerColor = Color(0xFF242936),
        unfocusedContainerColor = Color(0xFF1E222D),
        focusedBorderColor = Color(0xFFFDE6C4),
        unfocusedBorderColor = Color(0xFF6B7280),
        focusedLabelColor = Color(0xFFFDE6C4),
        unfocusedLabelColor = Color(0xFFE5E7EB),
        focusedPlaceholderColor = Color(0xFF9CA3AF),
        unfocusedPlaceholderColor = Color(0xFF9CA3AF),
        cursorColor = Color(0xFFFDE6C4)
    )
    val statusFailed = adbState.statusMessage.contains("thất bại", ignoreCase = true) ||
        adbState.statusMessage.contains("không đúng", ignoreCase = true) ||
        adbState.statusMessage.contains("Chưa kết nối được", ignoreCase = true) ||
        adbState.statusMessage.contains("Không tìm thấy", ignoreCase = true) ||
        adbState.statusMessage.contains("Lỗi", ignoreCase = true)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.followCoverRotation().fillMaxWidth(0.94f).heightIn(max = 680.dp),
            shape = RoundedCornerShape(26.dp),
            color = Color(0xFF161922),
            contentColor = Color.White
        ) {
            Column(
                modifier = Modifier
                    .border(1.5.dp, Color(0xFF475569), RoundedCornerShape(26.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Gỡ lỗi Wi-Fi tích hợp", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFDE6C4))
                        Text("Ghép nối 1 lần — thay thế hoàn toàn Shizuku", fontSize = 12.sp, color = Color(0xFFD1D5DB))
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Close, "Đóng", tint = Color(0xFFE5E7EB))
                    }
                }

                // Trạng thái hiện tại tương phản cao
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            when {
                                adbState.isConnected -> Color(0xFF0E2F23)
                                statusFailed -> Color(0xFF3A1619)
                                adbState.isPaired -> Color(0xFF2D2518)
                                else -> Color(0xFF222733)
                            }
                        )
                        .border(
                            1.dp,
                            when {
                                adbState.isConnected -> Color(0xFF22C55E)
                                statusFailed -> Color(0xFFEF4444)
                                adbState.isPaired -> Color(0xFFF59E0B)
                                else -> Color(0xFF4B5563)
                            },
                            RoundedCornerShape(16.dp)
                        )
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (adbState.isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFFFDE6C4))
                    } else if (adbState.isConnected) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = Color(0xFF4ADE80), modifier = Modifier.size(18.dp))
                    }
                    Text(
                        text = adbState.statusMessage,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        lineHeight = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = "Cách ghép nối siêu nhanh (KHÔNG cần chia đôi màn hình):\n1. Bấm nút vàng 'Bật thông báo nhập mã & Mở Cài đặt' bên dưới.\n2. Bật 'Gỡ lỗi không dây' → chọn 'Ghép nối thiết bị bằng mã ghép nối'.\n3. Kéo thanh thông báo xuống → chạm 'Nhập mã 6 số':\n   • Nếu đã tự dò cổng: chỉ cần gõ 6 số rồi Gửi.\n   • Nếu chưa thấy cổng: gõ 'CỔNG MÃ' (VD: 41235 123456) rồi Gửi!",
                    fontSize = 12.sp,
                    color = Color(0xFFE5E7EB),
                    lineHeight = 17.sp
                )

                Button(
                    onClick = {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && !hasNotifPermission) {
                            notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            WirelessAdbEngine.startPairingNotificationFlow(context)
                            quickActions.openWirelessDebuggingSettings()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFDE6C4),
                        contentColor = Color(0xFF111827)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (adbState.isPairingModeActive) {
                            "Đang chờ mã qua thông báo · Mở lại Gỡ lỗi Wi-Fi"
                        } else {
                            "Bật thông báo nhập mã & Mở Cài đặt"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (adbState.isPairingModeActive) {
                    OutlinedButton(
                        onClick = { WirelessAdbEngine.stopPairingNotificationFlow(context, cancelNotification = true) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Tắt thông báo chờ mã", fontSize = 12.sp, color = Color(0xFFE5E7EB))
                    }
                }

                if (!hasNotifPermission && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    Text(
                        text = "Lưu ý: Cần cấp quyền Thông báo để Pixdesk hiện ô nhập mã 6 số ngay trên màn hình Ghép nối.",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFFCD34D),
                        lineHeight = 15.sp
                    )
                }

                HorizontalDivider(color = Color(0x33FFFFFF))

                Text(
                    text = "Hoặc nhập thủ công ngay tại đây:",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFFD1D5DB)
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pairPortInput,
                        onValueChange = { pairPortInput = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Cổng ghép nối", fontSize = 12.sp) },
                        placeholder = { Text("VD: 41235", fontSize = 12.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = pairCodeInput,
                        onValueChange = { pairCodeInput = it.filter { ch -> ch.isDigit() }.take(6) },
                        label = { Text("Mã 6 số", fontSize = 12.sp) },
                        placeholder = { Text("123456", fontSize = 12.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hostInput,
                        onValueChange = { hostInput = it },
                        label = { Text("IP máy", fontSize = 12.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1.2f)
                    )
                    OutlinedTextField(
                        value = connectPortInput,
                        onValueChange = { connectPortInput = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Cổng kết nối", fontSize = 12.sp) },
                        placeholder = { Text("Tự dò", fontSize = 12.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f)
                    )
                }

                Button(
                    onClick = {
                        scope.launch {
                            val ok = WirelessAdbEngine.pairAndConnect(
                                context = context,
                                hostRaw = hostInput,
                                pairingPortRaw = pairPortInput,
                                pairingCodeRaw = pairCodeInput,
                                connectPortRaw = connectPortInput
                            )
                            if (ok) onConnected()
                        }
                    },
                    enabled = !adbState.isBusy && pairPortInput.isNotBlank() && pairCodeInput.length == 6,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFDE6C4),
                        contentColor = Color(0xFF111827),
                        disabledContainerColor = Color(0xFF374151),
                        disabledContentColor = Color(0xFF9CA3AF)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Ghép nối & Kích hoạt vĩnh viễn", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                // Kết nối trực tiếp không cần nhập mã (dùng sau khi đã ghép nối 1 lần hoặc nhập thẳng IP + Cổng kết nối!)
                if (!adbState.isConnected) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                val ok = WirelessAdbEngine.reconnect(context, hostInput, connectPortInput)
                                if (ok) onConnected()
                            }
                        },
                        enabled = !adbState.isBusy,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF2563EB),
                            contentColor = Color.White,
                            disabledContainerColor = Color(0xFF374151),
                            disabledContentColor = Color(0xFF9CA3AF)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (connectPortInput.isNotBlank()) {
                                "Kết nối ngay tới cổng $connectPortInput (không cần mã)"
                            } else {
                                "Tự dò & Kết nối Gỡ lỗi Wi-Fi ngay"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { WirelessAdbEngine.startPortDiscovery(context) },
                        enabled = !adbState.isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Dò lại cổng", fontSize = 11.sp, color = Color(0xFFE5E7EB))
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch { WirelessAdbEngine.resetCredentials(context) }
                        },
                        enabled = !adbState.isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Đặt lại khoá ADB", fontSize = 11.sp, color = Color(0xFFFCA5A5))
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
    val customPreview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, settings.customWallpaperUri) {
        value = if (settings.customWallpaperUri.isNullOrBlank()) null
        else appRepository.loadSampledWallpaper(settings.customWallpaperUri, 480)?.asImageBitmap()
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.followCoverRotation().fillMaxWidth(0.92f),
            shape = RoundedCornerShape(22.dp),
            color = if (settings.wallpaperPreset.isDark) Color(0xFF15294A) else Color(0xFFF8FBFF),
            contentColor = if (settings.wallpaperPreset.isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Đổi hình nền & Giao diện", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) { Icon(Icons.Outlined.Close, "Đóng", Modifier.size(18.dp)) }
                }

                // 3 phong cách giao diện gọn trong 1 hàng (chuẩn Galaxy S24 Ultra — không nền đen!)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    PixdeskUiStyle.entries.forEach { st ->
                        val isSel = settings.uiStyle == st
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    when {
                                        isSel && st == PixdeskUiStyle.APPLLAMA_DARK -> Color(0xFF1D4ED8)
                                        isSel && st == PixdeskUiStyle.APPLLAMA_LIGHT -> Color(0xFFDBEAFE)
                                        isSel -> Color(0xFF2563EB)
                                        else -> Color(0x2264748B)
                                    }
                                )
                                .border(
                                    width = if (isSel) 1.4.dp else 0.7.dp,
                                    color = if (isSel) Color(0xFF60A5FA) else Color.Gray.copy(alpha = 0.3f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    val matchingWp = when (st) {
                                        PixdeskUiStyle.APPLLAMA_DARK -> if (settings.wallpaperPreset.isDark) settings.wallpaperPreset else PixdeskWallpaperPreset.S24_OCEAN_GLASS
                                        PixdeskUiStyle.APPLLAMA_LIGHT -> if (!settings.wallpaperPreset.isDark) settings.wallpaperPreset else PixdeskWallpaperPreset.S24_AURORA_SKY
                                        PixdeskUiStyle.PASTEL_CLASSIC -> if (!settings.wallpaperPreset.isDark) settings.wallpaperPreset else PixdeskWallpaperPreset.PASTEL_SKY_CREAM
                                    }
                                    onUpdate(settings.copy(uiStyle = st, wallpaperPreset = matchingWp))
                                }
                                .padding(vertical = 7.dp, horizontal = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = st.label,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = when {
                                    isSel && st == PixdeskUiStyle.APPLLAMA_DARK -> Color.White
                                    isSel && st == PixdeskUiStyle.APPLLAMA_LIGHT -> Color(0xFF0F294E)
                                    isSel -> Color.White
                                    else -> if (settings.wallpaperPreset.isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
                                },
                                maxLines = 1
                            )
                        }
                    }
                }

                // Dải màu nền gọn đẹp 1 hàng ngang
                LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    items(PixdeskWallpaperPreset.entries, key = { it.id }) { wp ->
                        val selected = settings.customWallpaperUri == null && settings.wallpaperPreset == wp
                        Box(
                            modifier = Modifier
                                .size(width = 82.dp, height = 50.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(wp.topLeftHex), Color(wp.topRightHex), Color(wp.bottomLeftHex), Color(wp.bottomRightHex))
                                    )
                                )
                                .border(
                                    width = if (selected) 2.2.dp else 0.8.dp,
                                    color = if (selected) Color(0xFFF0DCC8) else Color.Gray.copy(alpha = 0.4f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    val syncedStyle = when {
                                        settings.uiStyle == PixdeskUiStyle.PASTEL_CLASSIC -> PixdeskUiStyle.PASTEL_CLASSIC
                                        wp.isDark -> PixdeskUiStyle.APPLLAMA_DARK
                                        else -> PixdeskUiStyle.APPLLAMA_LIGHT
                                    }
                                    onUpdate(settings.copy(uiStyle = syncedStyle, wallpaperPreset = wp, customWallpaperUri = null))
                                }
                                .padding(6.dp),
                            contentAlignment = Alignment.BottomStart
                        ) {
                            Text(
                                text = wp.title,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (wp.isDark) Color.White else Color(0xFF111827),
                                maxLines = 1
                            )
                        }
                    }
                }

                // Ảnh từ thư viện gọn trong 1 hàng cùng nút chọn ảnh
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (customPreview != null) {
                        Image(
                            bitmap = customPreview!!,
                            contentDescription = "Ảnh nền hiện tại",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp))
                        )
                        TextButton(
                            onClick = { onUpdate(settings.copy(customWallpaperUri = null)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Gỡ ảnh", color = Color(0xFFEF7759), fontSize = 11.sp)
                        }
                    }
                    Button(
                        onClick = { picker.launch("image/*") },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFF0DCC8),
                            contentColor = Color(0xFF2B2725)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        Icon(Icons.Outlined.Image, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Chọn ảnh từ Thư viện", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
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
    onUnhideAll: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("ALL") }
    val hiddenCount = remember(allApps, hiddenPackages) { allApps.count { it.packageName in hiddenPackages } }
    val visibleCount = allApps.size - hiddenCount
    val filteredApps = remember(allApps, hiddenPackages, query, filter) {
        val q = query.trim().lowercase()
        allApps.filter { app ->
            val matchFilter = when (filter) {
                "VISIBLE" -> app.packageName !in hiddenPackages
                "HIDDEN" -> app.packageName in hiddenPackages
                else -> true
            }
            val matchQuery = q.isEmpty() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q)
            matchFilter && matchQuery
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.followCoverRotation().fillMaxSize(0.92f),
            shape = RoundedCornerShape(26.dp),
            color = Color(0xFFF6FAFF),
            contentColor = Color(0xFF0F172A)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tắt / Mở ẩn ứng dụng", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
                        Text("Đang hiện $visibleCount · Đã ẩn $hiddenCount ứng dụng", fontSize = 11.sp, color = Color(0xFF475569))
                    }
                    if (hiddenCount > 0) {
                        TextButton(onClick = onUnhideAll, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("Hiện tất cả", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB))
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Đóng", tint = Color(0xFF0F172A)) }
                }

                Spacer(Modifier.height(6.dp))

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Tìm tên ứng dụng...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Outlined.Close, "Xoá", Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        Triple("ALL", "Tất cả", allApps.size),
                        Triple("VISIBLE", "Đang hiện", visibleCount),
                        Triple("HIDDEN", "Đã ẩn", hiddenCount)
                    ).forEach { (id, title, cnt) ->
                        val sel = filter == id
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (sel) Color(0xFF2563EB) else Color(0xFFE2EEFF))
                                .clickable { filter = id }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "$title ($cnt)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (sel) Color.White else Color(0xFF1E3A5F)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Gạt TẮT để ẩn bớt ứng dụng khỏi giao diện app · Gạt BẬT để hiện lại ngay",
                    fontSize = 10.5.sp,
                    color = Color(0xFF64748B)
                )
                Spacer(Modifier.height(8.dp))

                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filteredApps, key = { "hid_${it.packageName}" }) { app ->
                        val isVisible = app.packageName !in hiddenPackages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isVisible) Color.White else Color(0xFFEFF4FB))
                                .border(1.dp, Color(0x221D4ED8), RoundedCornerShape(16.dp))
                                .clickable { onToggleHidden(app.packageName) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            cachedImg?.let {
                                Image(
                                    bitmap = it,
                                    contentDescription = null,
                                    alpha = if (isVisible) 1f else 0.45f,
                                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp))
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isVisible) Color(0xFF0F172A) else Color(0xFF64748B),
                                    maxLines = 1
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(
                                        imageVector = if (isVisible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp),
                                        tint = if (isVisible) Color(0xFF2563EB) else Color(0xFF94A3B8)
                                    )
                                    Text(
                                        text = if (isVisible) "Đang hiện" else "Đã ẩn",
                                        fontSize = 10.5.sp,
                                        color = if (isVisible) Color(0xFF2563EB) else Color(0xFF94A3B8)
                                    )
                                }
                            }
                            Switch(
                                checked = isVisible,
                                onCheckedChange = { onToggleHidden(app.packageName) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = Color(0xFF2563EB)
                                )
                            )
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
            modifier = Modifier.followCoverRotation().fillMaxSize(0.92f),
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
                    placeholder = { Text("Tên thư mục (VD: Công việc, Giải trí...)", fontSize = 12.sp) },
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
                            val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            cachedImg?.let {
                                Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(28.dp))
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
            modifier = Modifier.followCoverRotation().fillMaxWidth(0.9f),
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
                            val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            cachedImg?.let {
                                Image(bitmap = it, contentDescription = app.label, contentScale = ContentScale.Fit, modifier = Modifier.size(44.dp))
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
