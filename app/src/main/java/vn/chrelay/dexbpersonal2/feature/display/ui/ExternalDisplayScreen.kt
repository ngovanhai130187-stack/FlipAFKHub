package vn.chrelay.dexbpersonal2.feature.display.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DisplaySettings
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.chrelay.dexbpersonal2.core.designsystem.KeyValueRow
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.designsystem.StatusPill
import vn.chrelay.dexbpersonal2.core.designsystem.StatusTone

@Composable
fun ExternalDisplayScreen(
    viewModel: ExternalDisplayViewModel,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val sem = LocalDexbSemantics.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "disp_live_card") {
            OneUiSectionCard(
                title = "Màn hình ngoài đang kết nối (Module E)",
                subtitle = "Giám sát thời gian thực HDMI / USB-C / DisplayPort / TV Smart View / Miracast",
                trailing = {
                    StatusPill(
                        label = "${ui.connectedDisplays.size} màn hình",
                        tone = if (ui.connectedDisplays.isNotEmpty()) StatusTone.VERIFIED else StatusTone.NEUTRAL
                    )
                }
            ) {
                if (!ui.statusBanner.isNullOrBlank()) {
                    Surface(color = sem.infoContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(ui.statusBanner.orEmpty(), color = sem.infoContent, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                    }
                }

                if (ui.connectedDisplays.isEmpty()) {
                    Text(
                        "Chưa phát hiện màn hình ngoài. Hãy cắm cáp USB-C sang HDMI hoặc bấm 'Mở Smart View / TV' để kết nối không dây.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    ui.connectedDisplays.forEach { disp ->
                        val selected = disp.displayId == ui.selectedDisplayId
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.selectDisplay(disp.displayId) },
                            shape = RoundedCornerShape(18.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else sem.cardBorder
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Icon(Icons.Outlined.DisplaySettings, null, tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.width(8.dp))
                                        Text("${disp.name} (#${disp.displayId})", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    StatusPill(
                                        label = if (selected) "Đang chọn" else disp.connectionType.labelVi,
                                        tone = if (selected) StatusTone.VERIFIED else StatusTone.INFO
                                    )
                                }
                                KeyValueRow("Độ phân giải · Tần số", disp.resolutionSummary)
                                KeyValueRow("Mật độ hiển thị", "${disp.densityDpi} dpi")
                                KeyValueRow("Nguồn kết nối", disp.connectionType.labelVi)
                                KeyValueRow(
                                    "canHostTasks",
                                    when (disp.canHostTasks) {
                                        true -> "true (Hỗ trợ Direct)"
                                        false -> "false (Dùng Virtual 0x20541)"
                                        null -> "Chưa kiểm tra"
                                    }
                                )
                                KeyValueRow("Windowing Mode", disp.verifiedWindowingMode ?: "Chưa xác minh")
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.openSmartViewPicker() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Cast, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mở Smart View / TV")
                    }
                    FilledTonalButton(
                        onClick = { viewModel.scanWirelessTv() },
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Radar, null, modifier = Modifier.size(16.dp))
                    }
                    OutlinedButton(
                        onClick = { viewModel.refreshDisplays() },
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        item(key = "disp_saved_profiles") {
            OneUiSectionCard(
                title = "Hồ sơ màn hình đã lưu (Room)",
                subtitle = "Ghi nhớ cấu hình riêng cho từng màn hình / TV từng kết nối"
            ) {
                if (ui.savedProfiles.isEmpty()) {
                    Text(
                        "Chưa có hồ sơ màn hình nào. Kết nối màn hình ngoài hoặc TV để tự lưu cấu hình.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    ui.savedProfiles.forEach { profile ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(profile.displayName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "${profile.lastWidth}×${profile.lastHeight} · ${profile.lastRefreshHz} Hz · ${profile.connectionType}",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { viewModel.deleteProfile(profile.displayKey) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Xóa hồ sơ", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Ưu tiên VirtualDisplay 0x20541", fontSize = 13.sp)
                                    Switch(
                                        checked = profile.preferVirtualPresentation,
                                        onCheckedChange = { viewModel.toggleProfilePreferVirtual(profile.displayKey, it) }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Tự mở DeX cho màn hình này", fontSize = 13.sp)
                                    Switch(
                                        checked = profile.autoLaunchDex,
                                        onCheckedChange = { viewModel.toggleProfileAutoLaunch(profile.displayKey, it) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
