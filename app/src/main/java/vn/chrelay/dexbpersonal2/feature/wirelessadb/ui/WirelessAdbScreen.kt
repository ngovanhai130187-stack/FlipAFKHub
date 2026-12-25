package vn.chrelay.dexbpersonal2.feature.wirelessadb.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.chrelay.dexbpersonal2.core.designsystem.KeyValueRow
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.designsystem.StatusPill
import vn.chrelay.dexbpersonal2.core.designsystem.StatusTone
import vn.chrelay.dexbpersonal2.core.model.AdbConnectionState
import vn.chrelay.dexbpersonal2.core.model.WirelessDebuggingStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WirelessAdbScreen(
    viewModel: WirelessAdbViewModel,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val snap = ui.snapshot
    val sem = LocalDexbSemantics.current

    val connTone = when (snap.connectionState) {
        AdbConnectionState.VERIFIED_CONNECTED -> StatusTone.VERIFIED
        AdbConnectionState.DISCOVERING_PORT, AdbConnectionState.CONNECTING -> StatusTone.PENDING
        AdbConnectionState.ERROR -> StatusTone.ERROR
        AdbConnectionState.PAIRED_DISCONNECTED -> StatusTone.INFO
        AdbConnectionState.UNPAIRED -> StatusTone.NEUTRAL
    }

    val debugTone = when (snap.wirelessDebuggingStatus) {
        WirelessDebuggingStatus.ENABLED -> StatusTone.VERIFIED
        WirelessDebuggingStatus.DISABLED -> StatusTone.ERROR
        WirelessDebuggingStatus.UNKNOWN -> StatusTone.NEUTRAL
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "adb_session_card") {
            OneUiSectionCard(
                title = "Phiên Wireless ADB cục bộ (UID 2000)",
                subtitle = "1 khóa RSA-2048 duy nhất · mDNS có MulticastLock · Không giả lập kết nối",
                trailing = { StatusPill(snap.connectionState.labelVi, connTone) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Gỡ lỗi không dây hệ thống", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    StatusPill(snap.wirelessDebuggingStatus.labelVi, debugTone)
                }
                KeyValueRow("Trạng thái ghép đôi", if (snap.isPaired) "Đã ghép đôi" else "Chưa ghép đôi")
                KeyValueRow(
                    "Cổng dò mDNS (connect)",
                    if (snap.discoveredConnectPort > 0) "${snap.discoveredConnectPort}" else "Chưa phát hiện"
                )
                KeyValueRow(
                    "Cổng đang dùng",
                    if (snap.activePort > 0) "127.0.0.1:${snap.activePort}" else "Chưa kết nối"
                )
                if (snap.connectedSinceMs > 0L) {
                    val fmt = SimpleDateFormat("HH:mm:ss · dd/MM", Locale.getDefault())
                    KeyValueRow("Xác minh lúc", fmt.format(Date(snap.connectedSinceMs)), valueColor = sem.verifiedContent)
                }

                val bannerErr = ui.validationError ?: snap.lastError
                if (!bannerErr.isNullOrBlank()) {
                    Surface(color = sem.errorContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(bannerErr, color = sem.errorContent, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                    }
                } else if (!ui.actionMessage.isNullOrBlank() || snap.lastStatusMessage.isNotBlank()) {
                    Surface(color = sem.infoContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            ui.actionMessage ?: snap.lastStatusMessage,
                            color = sem.infoContent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.connect(forceRetry = true) },
                        enabled = snap.isPaired && snap.connectionState != AdbConnectionState.CONNECTING,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Link, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (snap.isVerifiedConnected) "Kết nối lại" else "Kết nối ADB")
                    }
                    OutlinedButton(
                        onClick = { viewModel.disconnect() },
                        enabled = snap.isVerifiedConnected || snap.connectionState == AdbConnectionState.CONNECTING,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.LinkOff, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ngắt kết nối")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.refreshDetection() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Radar, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Phát hiện & dò cổng")
                    }
                    OutlinedButton(
                        onClick = { viewModel.openDeveloperOptions() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Settings, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Tùy chọn NPT")
                    }
                }
            }
        }

        item(key = "adb_pairing_card") {
            OneUiSectionCard(
                title = "Ghép đôi & Xác thực mã 6 số",
                subtitle = "Bật Gỡ lỗi không dây → chọn 'Ghép nối thiết bị bằng mã ghép nối'"
            ) {
                FilledTonalButton(
                    onClick = { viewModel.startNotificationPairing() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.NotificationsActive, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Bật thông báo nhập mã (không cần rời hộp thoại)")
                }

                Text(
                    text = "Hoặc nhập trực tiếp (khi chạy chia đôi màn hình / cửa sổ pop-up):",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = ui.pairingPortInput,
                        onValueChange = { viewModel.onPairingPortChanged(it) },
                        label = { Text("Cổng ghép đôi") },
                        placeholder = { Text("VD: 38415") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = ui.pairingCodeInput,
                        onValueChange = { viewModel.onPairingCodeChanged(it) },
                        label = { Text("Mã 6 chữ số") },
                        placeholder = { Text("123456") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }

                Button(
                    onClick = { viewModel.submitDirectPairing() },
                    enabled = !snap.isPairingInProgress,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.VpnKey, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (snap.isPairingInProgress) "Đang xác thực mã…" else "Xác thực & Ghép đôi")
                }
            }
        }

        item(key = "adb_manual_port_card") {
            OneUiSectionCard(
                title = "Quản lý cổng kết nối & Đặt lại phiên",
                subtitle = "Chỉ cần nhập cổng kết nối thủ công nếu mạng Wi-Fi chặn gói tin mDNS"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = ui.manualConnectPortInput,
                        onValueChange = { viewModel.onManualConnectPortChanged(it) },
                        label = { Text("Cổng dự phòng (tùy chọn)") },
                        placeholder = { Text("Để trống = tự dò mDNS") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = { viewModel.saveManualPort() },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        Text("Lưu cổng")
                    }
                }

                OutlinedButton(
                    onClick = { viewModel.resetPairing() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Outlined.DeleteOutline, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Đặt lại trạng thái ghép đôi")
                }
            }
        }

        if (snap.errorHistory.isNotEmpty()) {
            item(key = "adb_error_history") {
                OneUiSectionCard(title = "Theo dõi lỗi Wireless ADB gần đây") {
                    snap.errorHistory.forEach { err ->
                        Surface(
                            color = sem.errorContainer.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = err,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Normal,
                                color = sem.errorContent,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
