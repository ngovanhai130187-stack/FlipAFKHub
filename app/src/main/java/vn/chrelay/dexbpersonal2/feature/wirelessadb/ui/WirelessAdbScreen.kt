package vn.chrelay.dexbpersonal2.feature.wirelessadb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Security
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.designsystem.StatusPill
import vn.chrelay.dexbpersonal2.core.designsystem.StatusTone
import vn.chrelay.dexbpersonal2.core.model.AdbConnectionState
import vn.chrelay.dexbpersonal2.core.model.DexbModuleRoute
import vn.chrelay.dexbpersonal2.core.model.WirelessDebuggingStatus

/**
 * Kết nối Wireless ADB rút gọn chỉ còn **2 bước** siêu rõ (bỏ toàn bộ phần dài dòng 7 bước):
 * 1. Bật Gỡ lỗi không dây.
 * 2. Ghép đôi bằng mã 6 số -> tự động kết nối UID 2000 & tự chuyển sang Samsung DeX!
 */
@Composable
fun WirelessAdbScreen(
    viewModel: WirelessAdbViewModel,
    onOpenShizuku: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val snap = ui.snapshot
    val sem = LocalDexbSemantics.current
    var showAdvanced by remember { mutableStateOf(false) }

    val connTone = when (snap.connectionState) {
        AdbConnectionState.VERIFIED_CONNECTED -> StatusTone.VERIFIED
        AdbConnectionState.DISCOVERING_PORT, AdbConnectionState.CONNECTING -> StatusTone.PENDING
        AdbConnectionState.ERROR -> StatusTone.ERROR
        AdbConnectionState.PAIRED_DISCONNECTED -> StatusTone.INFO
        AdbConnectionState.UNPAIRED -> StatusTone.NEUTRAL
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "adb_status_compact") {
            OneUiSectionCard(
                title = "Kết nối Wireless ADB",
                subtitle = when (snap.wirelessDebuggingStatus) {
                    WirelessDebuggingStatus.ENABLED -> "Gỡ lỗi không dây: Đang bật"
                    WirelessDebuggingStatus.DISABLED -> "Gỡ lỗi không dây: Đang tắt"
                    WirelessDebuggingStatus.UNKNOWN -> if (snap.activePort > 0) "Cổng 127.0.0.1:${snap.activePort}" else "Chạm Kết nối để kiểm tra"
                },
                trailing = { StatusPill(snap.connectionState.labelVi, connTone) }
            ) {
                val err = ui.validationError ?: snap.lastError
                if (!err.isNullOrBlank()) {
                    Surface(color = sem.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(err, color = sem.errorContent, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                    }
                } else if (!ui.actionMessage.isNullOrBlank()) {
                    Surface(color = sem.infoContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(ui.actionMessage.orEmpty(), color = sem.infoContent, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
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
                        Text(if (snap.isVerifiedConnected) "Kết nối lại" else "Kết nối ngay")
                    }
                    if (snap.isVerifiedConnected) {
                        OutlinedButton(
                            onClick = { viewModel.disconnect() },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.LinkOff, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Ngắt")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { viewModel.refreshDetection() },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.Radar, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Dò cổng")
                        }
                    }
                }
            }
        }

        // Rút gọn còn ĐÚNG 2 BƯỚC đơn giản, đẹp, dễ bấm trên màn ngoài 3.4"
        item(key = "adb_two_steps") {
            OneUiSectionCard(title = "Thiết lập nhanh (Chỉ 2 bước)") {
                CompactStepRow(
                    step = "1",
                    title = "Bật Gỡ lỗi không dây",
                    subtitle = "Vào Tùy chọn nhà phát triển → bật Gỡ lỗi không dây"
                )
                OutlinedButton(
                    onClick = { viewModel.openDeveloperOptions() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.Settings, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Mở Tùy chọn nhà phát triển")
                }

                CompactStepRow(
                    step = "2",
                    title = "Ghép đôi mã 6 chữ số (1 lần duy nhất)",
                    subtitle = "Bấm nút dưới → mở 'Ghép nối bằng mã' → nhập 6 số vào thông báo"
                )
                FilledTonalButton(
                    onClick = { viewModel.startNotificationPairing() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.NotificationsActive, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Bật thông báo nhập mã 6 số")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = ui.pairingPortInput,
                        onValueChange = { viewModel.onPairingPortChanged(it) },
                        label = { Text("Cổng", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = ui.pairingCodeInput,
                        onValueChange = { viewModel.onPairingCodeChanged(it) },
                        label = { Text("Mã 6 số", fontSize = 12.sp) },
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
                    Icon(Icons.Outlined.VpnKey, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (snap.isPairingInProgress) "Đang xác thực…" else "Xác thực & Ghép đôi")
                }
            }
        }

        // Tùy chọn nâng cao thu gọn (Shizuku / Cổng thủ công / Đặt lại)
        item(key = "adb_advanced_collapsible") {
            OneUiSectionCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAdvanced = !showAdvanced }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Nâng cao (Shizuku · Cổng thủ công)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (showAdvanced) "Thu gọn" else "Mở",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (showAdvanced) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = ui.manualConnectPortInput,
                            onValueChange = { viewModel.onManualConnectPortChanged(it) },
                            label = { Text("Cổng dự phòng", fontSize = 12.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = { viewModel.saveManualPort() },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.padding(top = 6.dp)
                        ) {
                            Text("Lưu")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onOpenShizuku != null) {
                            FilledTonalButton(
                                onClick = onOpenShizuku,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Outlined.Security, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Dùng Shizuku")
                            }
                        }
                        OutlinedButton(
                            onClick = { viewModel.resetPairing() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Đặt lại")
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun CompactStepRow(
    step: String,
    title: String,
    subtitle: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = step,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
