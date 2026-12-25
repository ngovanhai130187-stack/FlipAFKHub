package vn.chrelay.dexbpersonal2.feature.monitor.ui

import android.widget.Toast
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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.chrelay.dexbpersonal2.core.designsystem.KeyValueRow
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.designsystem.StatusPill
import vn.chrelay.dexbpersonal2.core.designsystem.StatusTone
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SystemMonitorScreen(
    viewModel: SystemMonitorViewModel,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val health = ui.health
    val diag = ui.diagnostics
    val sem = LocalDexbSemantics.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    val thermalTone = when {
        health.thermalSeverityLevel >= 3 -> StatusTone.ERROR
        health.thermalSeverityLevel >= 1 -> StatusTone.PENDING
        else -> StatusTone.VERIFIED
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "mon_health_card") {
            OneUiSectionCard(
                title = "Giám sát phần cứng & Tiến trình (Module G)",
                subtitle = "Thông số trực tiếp từ PowerManager, ActivityManager và UID 2000",
                trailing = { StatusPill(health.thermalStatusLabel, thermalTone) }
            ) {
                KeyValueRow(
                    "Pin & Nhiệt độ",
                    if (health.batteryPercent >= 0) {
                        "${health.batteryPercent}% · ${"%.1f".format(health.batteryTempC)}°C" +
                            if (health.isCharging) " (Đang sạc)" else ""
                    } else {
                        "Chưa đọc được"
                    }
                )
                KeyValueRow("RAM đang dùng", "${health.memoryUsedMb} / ${health.memoryTotalMb} MB")
                KeyValueRow(
                    "Tiến trình UID 2000",
                    if (diag.controllerUid >= 0) "UID ${diag.controllerUid} · PID ${diag.controllerPid}" else "Chưa kết nối"
                )
                KeyValueRow(
                    "Ngoại vi đã định tuyến",
                    if (health.routedInputDevices.isEmpty()) "0 chuột/bàn phím rời" else health.routedInputDevices.joinToString(", ")
                )
                KeyValueRow("Chế độ màn hình thực", "${diag.sessionKind} (${diag.windowingMode})")

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.refreshNow() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Đo lại ngay")
                    }
                    OutlinedButton(
                        onClick = { viewModel.generateReport() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Xuất báo cáo")
                    }
                }
            }
        }

        item(key = "mon_logs_card") {
            OneUiSectionCard(
                title = "Nhật ký chẩn đoán sự kiện (Room)",
                subtitle = "Ghi nhận thật mọi sự kiện kết nối ADB, Shizuku, VirtualDisplay & lỗi",
                trailing = {
                    TextButton(onClick = { viewModel.clearDiagnosticLogs() }) {
                        Icon(Icons.Outlined.DeleteOutline, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Xóa")
                    }
                }
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = ui.selectedSeverityFilter == null,
                        onClick = { viewModel.setSeverityFilter(null) },
                        label = { Text("Tất cả (${ui.events.size})") }
                    )
                    DiagnosticSeverity.entries.forEach { sev ->
                        FilterChip(
                            selected = ui.selectedSeverityFilter == sev,
                            onClick = { viewModel.setSeverityFilter(sev) },
                            label = { Text(sev.labelVi) }
                        )
                    }
                }

                if (ui.events.isEmpty()) {
                    Text("Chưa có sự kiện chẩn đoán nào.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                    ui.events.take(40).forEach { ev ->
                        val sev = DiagnosticSeverity.fromKey(ev.severity)
                        val tone = when (sev) {
                            DiagnosticSeverity.ERROR -> StatusTone.ERROR
                            DiagnosticSeverity.WARN -> StatusTone.PENDING
                            DiagnosticSeverity.INFO -> StatusTone.INFO
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "[${fmt.format(Date(ev.timestampMs))}] ${ev.module} · ${ev.title}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    StatusPill(sev.labelVi, tone)
                                }
                                Text(ev.message, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    ui.exportedReport?.let { report ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissReport() },
            title = { Text("Báo cáo chẩn đoán DexB Personal 2.0") },
            text = {
                Text(
                    text = report.take(2000),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(report))
                    Toast.makeText(context, "Đã sao chép báo cáo chẩn đoán.", Toast.LENGTH_SHORT).show()
                    viewModel.dismissReport()
                }) {
                    Text("Sao chép")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissReport() }) {
                    Text("Đóng")
                }
            }
        )
    }
}
