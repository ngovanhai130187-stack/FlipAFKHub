package vn.chrelay.dexbpersonal2.feature.shizuku.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.chrelay.dexbpersonal2.core.designsystem.KeyValueRow
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.designsystem.StatusPill
import vn.chrelay.dexbpersonal2.core.designsystem.StatusTone
import vn.chrelay.dexbpersonal2.core.model.ShizukuState

@Composable
fun ShizukuScreen(
    viewModel: ShizukuViewModel,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val snap = ui.snapshot
    val sem = LocalDexbSemantics.current

    val tone = when (snap.state) {
        ShizukuState.VERIFIED_CONNECTED -> StatusTone.VERIFIED
        ShizukuState.BINDING, ShizukuState.PERMISSION_REQUIRED -> StatusTone.PENDING
        ShizukuState.ERROR -> StatusTone.ERROR
        ShizukuState.NOT_INSTALLED, ShizukuState.STOPPED -> StatusTone.NEUTRAL
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "shizuku_status") {
            OneUiSectionCard(
                title = "Quản lý Shizuku API (Module C)",
                subtitle = "Nguồn đặc quyền dự phòng song song với Wireless ADB cục bộ",
                trailing = { StatusPill(snap.state.labelVi, tone) }
            ) {
                KeyValueRow("Cài đặt ứng dụng", if (snap.isInstalled) "Đã cài (moe.shizuku.privileged.api)" else "Chưa cài đặt")
                KeyValueRow("Shizuku Binder", if (snap.isBinderAlive) "Đang hoạt động" else "Không phản hồi")
                KeyValueRow("Quyền truy cập", if (snap.isPermissionGranted) "Đã cấp quyền" else "Chưa cấp")
                KeyValueRow("Phiên bản API", if (snap.apiVersion > 0) "v${snap.apiVersion}" else "—")
                KeyValueRow("UID thực thi", if (snap.shizukuUid >= 0) "${snap.shizukuUid}" else "—")
                KeyValueRow(
                    "Ưu tiên hiện tại",
                    if (ui.isSelectedAsDefaultBackend) "Shizuku API" else "Wireless ADB cục bộ"
                )

                val infoMsg = ui.feedbackMessage ?: snap.statusMessage
                if (infoMsg.isNotBlank()) {
                    Surface(
                        color = if (snap.lastError != null) sem.errorContainer else sem.infoContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = infoMsg,
                            color = if (snap.lastError != null) sem.errorContent else sem.infoContent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!snap.isPermissionGranted && snap.isBinderAlive) {
                        Button(
                            onClick = { viewModel.requestPermission() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.Shield, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Xin quyền Shizuku")
                        }
                    } else {
                        Button(
                            onClick = { viewModel.bindUserService() },
                            enabled = snap.isBinderAlive && snap.isPermissionGranted && !snap.isVerifiedConnected,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.Link, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Gắn UserService")
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.unbindUserService() },
                        enabled = snap.isVerifiedConnected,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.LinkOff, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ngắt UserService")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.refreshStatus() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Kiểm tra lại")
                    }
                    OutlinedButton(
                        onClick = { viewModel.openShizukuApp() },
                        enabled = snap.isInstalled,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.OpenInNew, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mở Shizuku")
                    }
                }
            }
        }

        item(key = "shizuku_backend_switch") {
            OneUiSectionCard(
                title = "Chọn nguồn đặc quyền mặc định",
                subtitle = "Bạn có thể dùng Wireless ADB cục bộ (không cần cài thêm app) hoặc Shizuku API"
            ) {
                if (!ui.isSelectedAsDefaultBackend) {
                    Button(
                        onClick = { viewModel.setAsPreferredBackend() },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.CheckCircle, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Đặt Shizuku làm bộ điều khiển ưu tiên")
                    }
                } else {
                    OutlinedButton(
                        onClick = { viewModel.switchBackToWirelessAdb() },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Chuyển ưu tiên về Wireless ADB cục bộ")
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
