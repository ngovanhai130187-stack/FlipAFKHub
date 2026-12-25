package vn.chrelay.dexbpersonal2.feature.dex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DexControllerScreen(
    viewModel: DexControllerViewModel,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val snap = ui.snapshot
    val diag = snap.diagnostics
    val sem = LocalDexbSemantics.current

    val modeTone = when (snap.verifiedMode) {
        VerifiedDexMode.DEX_ACTIVE_DIRECT, VerifiedDexMode.DEX_ACTIVE_VIRTUAL, VerifiedDexMode.DEX_ACTIVE_FALLBACK -> StatusTone.VERIFIED
        VerifiedDexMode.STARTING, VerifiedDexMode.STOPPING, VerifiedDexMode.MIRRORING_ONLY -> StatusTone.PENDING
        VerifiedDexMode.ERROR -> StatusTone.ERROR
        VerifiedDexMode.NO_DISPLAY -> StatusTone.NEUTRAL
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "dex_control_card") {
            OneUiSectionCard(
                title = "Samsung DeX trên màn rời",
                subtitle = "Tự chọn cách mở phù hợp với bản One UI của máy",
                trailing = { StatusPill(snap.verifiedMode.labelVi, modeTone) }
            ) {
                if (ui.displays.isNotEmpty()) {
                    Text("Chọn màn hình đầu ra:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ui.displays.forEach { d ->
                            FilterChip(
                                selected = ui.selectedDisplay?.displayId == d.displayId,
                                onClick = { viewModel.selectDisplay(d.displayId) },
                                label = { Text("${d.name} (#${d.displayId})") }
                            )
                        }
                    }
                } else {
                    Text(
                        "Hãy cắm cáp USB-C sang HDMI hoặc bật phản chiếu TV Smart View trước khi khởi chạy Desktop.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!ui.bannerMessage.isNullOrBlank()) {
                    Surface(
                        color = if (ui.bannerIsError) sem.errorContainer else sem.infoContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = ui.bannerMessage.orEmpty(),
                            color = if (ui.bannerIsError) sem.errorContent else sem.infoContent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                Button(
                    onClick = { viewModel.startAutoMode() },
                    enabled = !snap.isBusy && snap.isControllerReady && ui.selectedDisplay != null,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (snap.isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Icon(Icons.Outlined.PlayArrow, null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Mở Samsung DeX")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.startVirtualPresentationMode() },
                        enabled = !snap.isBusy && snap.isControllerReady && ui.selectedDisplay != null,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Layers, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mở bằng màn ảo")
                    }
                    OutlinedButton(
                        onClick = { viewModel.stopDesktop() },
                        enabled = !snap.isBusy && snap.isDesktopRunning,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Outlined.Stop, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Trả về mặc định")
                    }
                }
            }
        }

        item(key = "dex_log_card") {
            OneUiSectionCard(
                title = "Nhật ký mở DeX",
                subtitle = "Ghi từng bước và lỗi nguyên văn của One UI. Hãy gửi kèm khi DeX không lên."
            ) {
                DexLogActions()
            }
        }

        item(key = "dex_options_card") {
            OneUiSectionCard(title = "Tùy chọn phiên Desktop & Ngoại vi") {
                DexToggleItem(
                    title = "Luôn mở bằng màn ảo",
                    subtitle = "Bỏ qua bước thử trực tiếp trên màn rời. Chỉ bật khi cách tự động không chạy.",
                    checked = snap.preferVirtualPresentation,
                    onCheckedChange = { viewModel.setPreferVirtualPresentation(it) }
                )
                DexToggleItem(
                    title = "Hiện bàn phím ảo khi gắn bàn phím cứng",
                    subtitle = "Thiết lập DISPLAY_IME_POLICY_LOCAL = 0 trên màn hình Desktop",
                    checked = snap.softKeyboardEnabled,
                    onCheckedChange = { viewModel.setSoftKeyboard(it) }
                )
                DexToggleItem(
                    title = "Tắt tấm nền màn hình điện thoại",
                    subtitle = "Chỉ kích hoạt khi màn hình HDMI/TV ngoài đang hoạt động xác minh",
                    checked = snap.phoneScreenOffEnabled,
                    onCheckedChange = { viewModel.setPhoneScreenOff(it) }
                )
            }
        }

        item(key = "dex_verified_telemetry") {
            OneUiSectionCard(
                title = "Thông số xác minh trực tiếp từ UID 2000",
                trailing = {
                    OutlinedButton(
                        onClick = { viewModel.verifyRealState() },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.FactCheck, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Xác minh", fontSize = 12.sp)
                    }
                }
            ) {
                KeyValueRow("Nguồn đặc quyền", "${snap.controllerInfo.backend.labelVi} (UID ${diag.controllerUid})")
                KeyValueRow("PID tiến trình", if (diag.controllerPid > 0) "${diag.controllerPid}" else "—")
                KeyValueRow("Loại phiên thực tế", diag.sessionKind)
                KeyValueRow("Windowing Mode", diag.windowingMode)
                KeyValueRow("VirtualDisplay ID", if (diag.virtualDisplayId > 0) "#${diag.virtualDisplayId}" else "Không dùng")
                KeyValueRow("canHostTasks", diag.canHostTasks?.toString() ?: "Chưa đọc")
                KeyValueRow("Cờ Freeform/Desktop", if (diag.freeformFlagsApplied) "Đã bật tạm (Atomic)" else "Mặc định hệ thống")
                KeyValueRow("Top Activity", diag.topComponent.ifBlank { "—" })
                KeyValueRow(
                    "Chuột/Phím đã định tuyến",
                    if (diag.routedInputs.isEmpty()) "0 thiết bị rời" else diag.routedInputs.joinToString(", ")
                )
                if (diag.note.isNotBlank()) {
                    Text(diag.note, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun DexToggleItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
