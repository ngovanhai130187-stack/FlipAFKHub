package com.flipafk.hub.ui.pixdesk

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.PairingAssistant
import com.flipafk.hub.data.PairingStep
import com.flipafk.hub.data.PairingUi
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.data.WirelessAdbUiState
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Những điều kiện Android cần để ghép đôi và giữ kết nối. */
data class ConnectChecks(
    val wifi: Boolean = true,
    /** Tuỳ chọn nhà phát triển đã mở, hoặc Pixdesk đủ quyền để tự mở. */
    val developerOptions: Boolean = true,
    val wirelessDebugging: Boolean = true,
    val usbDebugging: Boolean = true,
    val accessibility: Boolean = true
)

/** Trang kết nối, phủ kín màn đang dùng. Dùng chung cho màn trong và màn ngoài. */
@Composable
fun PixdeskConnectDialog(onConnected: () -> Unit, onDismiss: () -> Unit) {
    PixPageDialog("Kết nối", onDismiss) { palette -> ConnectPanel(palette, onConnected = onConnected) }
}

@Composable
fun ConnectPanel(palette: AppllamaPalette, onOpenShizuku: (() -> Unit)? = null, onConnected: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link by WirelessAdbEngine.state.collectAsState()
    val pairing by PairingAssistant.ui.collectAsState()
    val checks by produceState(ConnectChecks(), context) {
        while (true) {
            value = withContext(Dispatchers.Default) { readChecks(context) }
            delay(3_000L)
        }
    }
    var wasConnected by remember { mutableStateOf(link.isConnected) }
    LaunchedEffect(link.isConnected) {
        if (link.isConnected && !wasConnected) onConnected()
        wasConnected = link.isConnected
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { PairingAssistant.start(context) }

    ConnectContent(
        palette = palette,
        link = link,
        pairing = pairing,
        checks = checks,
        onPair = {
            if (PairingAssistant.canAskForCode(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) PairingAssistant.start(context)
            else askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        },
        onStopPairing = { PairingAssistant.stop(context) },
        onReconnect = { scope.launch { WirelessAdbEngine.reconnect(context) } },
        onRenewKey = { scope.launch { WirelessAdbEngine.resetCredentials(context) } },
        onOpenWifi = { context.openSettings(Settings.ACTION_WIFI_SETTINGS) },
        onOpenDeviceInfo = { context.openSettings(Settings.ACTION_DEVICE_INFO_SETTINGS) },
        onOpenDeveloper = { WirelessAdbEngine.openDeveloperWirelessDebugging(context) },
        onOpenAccessibility = { context.openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) },
        onOpenShizuku = onOpenShizuku
    )
}

private fun Context.openSettings(action: String) {
    try {
        startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun readChecks(context: Context): ConnectChecks {
    fun isOn(key: String) = runCatching { Settings.Global.getInt(context.contentResolver, key, 0) == 1 }.getOrDefault(false)
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION")
    val wifi = runCatching {
        connectivity.allNetworks.any { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }.getOrDefault(true)
    val developer = isOn(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) ||
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
    return ConnectChecks(wifi, developer, isOn("adb_wifi_enabled"), isOn(Settings.Global.ADB_ENABLED), FlipControlAccessibilityService.current != null)
}

@Composable
fun ConnectContent(
    palette: AppllamaPalette,
    link: WirelessAdbUiState,
    pairing: PairingUi,
    checks: ConnectChecks,
    onPair: () -> Unit,
    onStopPairing: () -> Unit,
    onReconnect: () -> Unit,
    onRenewKey: () -> Unit,
    onOpenWifi: () -> Unit,
    onOpenDeviceInfo: () -> Unit,
    onOpenDeveloper: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenShizuku: (() -> Unit)?
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val running = pairing.isRunning && !link.isConnected
        val canReconnect = link.isPaired && !link.isConnected
        PixHeroCard(
            title = when {
                link.isConnected -> "Đã kết nối"
                running && pairing.step == PairingStep.FAILED -> "Chưa ghép được"
                running -> "Đang ghép đôi"
                link.needsRepair -> "Cần ghép đôi lại"
                link.isSettling -> "Đang kết nối"
                canReconnect -> "Đang mất kết nối"
                else -> "Ghép đôi để bắt đầu"
            },
            detail = when {
                link.isConnected && !checks.usbDebugging -> "Bật thêm Gỡ lỗi USB để không mất kết nối khi rời Wi-Fi."
                link.isConnected -> "DeX, nút nhanh và màn ngoài đã sẵn sàng. Lần sau Pixdesk tự nối lại."
                running -> pairing.message
                !checks.wifi -> "Hãy nối Wi-Fi trước. Android chỉ cho ghép đôi khi điện thoại có Wi-Fi."
                !checks.developerOptions -> "Mở Tuỳ chọn nhà phát triển trước: vào Thông tin phần mềm, chạm 7 lần vào Số hiệu bản tạo rồi quay lại đây."
                else -> link.statusMessage
            },
            stage = if (link.isConnected) 1 else 0,
            palette = palette
        ) {
            when {
                link.isConnected -> PixHeroButton("Kiểm tra lại", palette, primary = false, busy = link.isBusy, onClick = onReconnect)
                running -> {
                    PixHeroButton("Mở lại Cài đặt", palette, busy = pairing.step == PairingStep.PAIRING, onClick = onOpenDeveloper)
                    PixHeroButton("Dừng", palette, primary = false, onClick = onStopPairing)
                }
                !checks.wifi -> PixHeroButton("Mở Wi-Fi", palette, onClick = onOpenWifi)
                !checks.developerOptions -> PixHeroButton("Mở Thông tin điện thoại", palette, onClick = onOpenDeviceInfo)
                canReconnect -> {
                    PixHeroButton("Kết nối lại", palette, busy = link.isBusy || link.isSettling, onClick = onReconnect)
                    PixHeroButton("Ghép đôi", palette, primary = false, onClick = onPair)
                }
                else -> PixHeroButton(if (link.needsRepair) "Ghép đôi lại" else "Ghép đôi", palette, busy = link.isBusy, onClick = onPair)
            }
        }

        if (!link.isConnected) {
            PixCard(palette, contentPadding = PaddingValues(18.dp)) {
                Text("Cách ghép đôi", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary)
                StepLine("1", "Bấm Ghép đôi. Pixdesk mở trang Cài đặt của máy.", palette)
                StepLine("2", "Vào Gỡ lỗi không dây, bật lên rồi chạm \"Ghép nối thiết bị bằng mã ghép nối\".", palette)
                StepLine(
                    "3",
                    if (checks.accessibility) "Để nguyên hộp mã. Pixdesk tự đọc 6 số và nối; nếu không đọc được, chạm Bấm mã trên dải Pixdesk ở đầu màn hình."
                    else "Để nguyên hộp mã, chạm Bấm mã trên dải Pixdesk ở đầu màn hình rồi bấm 6 số.",
                    palette
                )
                Text(
                    "Đừng quay về Pixdesk khi hộp mã đang mở: Android sẽ đóng hộp và mã hết hiệu lực.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = palette.labelSecondary,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
        }

        PixCard(palette) {
            PixCheckRow(Icons.Outlined.Wifi, "Wi-Fi", if (checks.wifi) "Đã nối" else "Chưa nối", checks.wifi, palette, onClick = onOpenWifi)
            PixDivider(palette)
            PixCheckRow(
                Icons.Outlined.WifiLock, "Gỡ lỗi không dây", if (checks.wirelessDebugging) "Đang bật" else "Đang tắt",
                checks.wirelessDebugging, palette, onClick = onOpenDeveloper
            )
            PixDivider(palette)
            PixCheckRow(
                Icons.Outlined.Usb, "Gỡ lỗi USB", if (checks.usbDebugging) "Đang bật" else "Nên bật để giữ kết nối",
                checks.usbDebugging, palette, onClick = onOpenDeveloper
            )
            PixDivider(palette)
            PixCheckRow(
                Icons.Outlined.Accessibility, "Trợ năng Pixdesk", if (checks.accessibility) "Đang bật" else "Bật để tự đọc mã",
                checks.accessibility, palette, onClick = onOpenAccessibility
            )
        }

        var more by rememberSaveable { mutableStateOf(false) }
        PixCard(palette) {
            PixNavRow(Icons.Outlined.Build, "Khi vẫn không nối được", if (more) "Thu gọn" else null, palette) { more = !more }
            if (more) {
                Text(
                    "Tắt \"Chặn tự động\" trong Cài đặt, mục Bảo mật, nếu dòng Gỡ lỗi bị mờ. " +
                        "Không bấm \"Thu hồi ủy quyền gỡ lỗi\" và không tắt Tùy chọn nhà phát triển, vì cả hai làm máy quên Pixdesk.",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = palette.labelSecondary,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                PixDivider(palette)
                PixNavRow(Icons.Outlined.Key, "Tạo khoá mới", null, palette, onClick = onRenewKey)
                if (onOpenShizuku != null) {
                    PixDivider(palette)
                    PixNavRow(Icons.Outlined.Security, "Dùng Shizuku", null, palette, onClick = onOpenShizuku)
                }
            }
        }
    }
}

@Composable
private fun StepLine(number: String, text: String, palette: AppllamaPalette) {
    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(palette.softAccent), contentAlignment = Alignment.Center) {
            Text(number, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.softAccentInk)
        }
        Text(text, fontSize = 15.sp, lineHeight = 21.sp, color = palette.labelPrimary, modifier = Modifier.weight(1f).padding(top = 2.dp))
    }
}
