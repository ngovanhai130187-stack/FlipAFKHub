package vn.chrelay.dexbpersonal2.feature.dashboard.ui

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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.DisplaySettings
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.PhonelinkOff
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vn.chrelay.dexbpersonal2.core.designsystem.KeyValueRow
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.designsystem.StatusPill
import vn.chrelay.dexbpersonal2.core.designsystem.StatusTone
import vn.chrelay.dexbpersonal2.core.model.DexbModuleRoute
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onNavigateModule: (DexbModuleRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val agg = ui.aggregate
    val sem = LocalDexbSemantics.current

    val heroTone = when (agg.verifiedDexMode) {
        VerifiedDexMode.DEX_ACTIVE_DIRECT, VerifiedDexMode.DEX_ACTIVE_VIRTUAL -> StatusTone.VERIFIED
        VerifiedDexMode.STARTING, VerifiedDexMode.STOPPING -> StatusTone.PENDING
        VerifiedDexMode.MIRRORING_ONLY -> StatusTone.PENDING
        VerifiedDexMode.ERROR -> StatusTone.ERROR
        VerifiedDexMode.NO_DISPLAY -> StatusTone.NEUTRAL
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "dash_hero") {
            OneUiSectionCard(
                title = "Trạng thái One UI Desktop",
                subtitle = "Chỉ xác nhận đang chạy sau khi kiểm tra thật Binder UID 2000 & màn hình",
                trailing = {
                    StatusPill(label = agg.verifiedDexMode.labelVi, tone = heroTone)
                }
            ) {
                val screenDesc = agg.selectedDisplay?.let {
                    "${it.name} · ${it.resolutionSummary} (${it.connectionType.labelVi})"
                } ?: "Chưa phát hiện màn hình HDMI / USB-C hoặc TV Smart View"

                KeyValueRow("Màn hình mục tiêu", screenDesc)
                KeyValueRow(
                    "Bộ điều khiển UID 2000",
                    if (agg.controllerReady) "Đã xác minh (${agg.activeBackend.labelVi})" else "Chưa kết nối (${agg.activeBackend.labelVi})",
                    valueColor = if (agg.controllerReady) sem.verifiedContent else sem.pendingContent
                )
                KeyValueRow("Gỡ lỗi không dây", agg.wirelessDebuggingStatus.labelVi)

                if (!ui.errorMessage.isNullOrBlank()) {
                    Surface(
                        color = sem.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = ui.errorMessage.orEmpty(),
                            color = sem.errorContent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else if (!ui.actionFeedback.isNullOrBlank()) {
                    Surface(
                        color = sem.infoContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = ui.actionFeedback.orEmpty(),
                            color = sem.infoContent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { viewModel.toggleDesktop() },
                        enabled = !agg.isBusy && agg.selectedDisplay != null && agg.controllerReady,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        colors = if (agg.verifiedDexMode.isDesktopActive) {
                            ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        } else {
                            ButtonDefaults.buttonColors()
                        }
                    ) {
                        if (agg.isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = if (agg.verifiedDexMode.isDesktopActive) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (agg.verifiedDexMode.isDesktopActive) "Dừng DeX" else "Mở One UI DeX",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { viewModel.refreshAll() },
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Làm mới", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        if (!agg.mirroringDiagnosis.isNullOrBlank()) {
            item(key = "dash_mirror_diagnosis") {
                OneUiSectionCard(
                    title = "Chẩn đoán: Đang ở chế độ phản chiếu",
                    trailing = {
                        StatusPill(label = "Cần xử lý", tone = StatusTone.PENDING, icon = Icons.Outlined.ErrorOutline)
                    }
                ) {
                    Text(
                        text = agg.mirroringDiagnosis,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!agg.controllerReady && !agg.isWirelessPaired) {
                            FilledTonalButton(
                                onClick = { onNavigateModule(DexbModuleRoute.WIRELESS_ADB) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Ghép đôi Wireless ADB")
                            }
                        } else if (!agg.controllerReady) {
                            FilledTonalButton(
                                onClick = { viewModel.quickConnectAdb() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Kết nối ADB UID 2000")
                            }
                        } else {
                            FilledTonalButton(
                                onClick = { viewModel.startDesktopVirtual() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Ép VirtualDisplay 0x20541")
                            }
                        }
                        OutlinedButton(
                            onClick = { onNavigateModule(DexbModuleRoute.SYSTEM_MONITOR) },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Xem nhật ký")
                        }
                    }
                }
            }
        }

        item(key = "dash_quick_controls") {
            OneUiSectionCard(title = "Điều khiển nhanh") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.Keyboard, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Bàn phím ảo trên màn hình DeX", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("Giữ bàn phím cảm ứng ngay cả khi gắn phím cứng", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Switch(
                        checked = agg.softKeyboardEnabled,
                        onCheckedChange = { viewModel.toggleSoftKeyboard(it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.PhonelinkOff, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Tắt tấm nền điện thoại khi chạy DeX", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("Tiết kiệm pin & giảm nhiệt Snapdragon 8 Gen 2", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Switch(
                        checked = agg.phoneScreenOffEnabled,
                        onCheckedChange = { viewModel.togglePhoneScreenOff(it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.openSmartView() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Cast, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Chiếu TV Smart View")
                    }
                    OutlinedButton(
                        onClick = { onNavigateModule(DexbModuleRoute.DEX_CONTROLLER) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.DesktopWindows, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mở DeX nâng cao")
                    }
                }
            }
        }

        item(key = "dash_modules_grid") {
            OneUiSectionCard(
                title = "8 Module DexB Personal 2.0",
                subtitle = "Chạm để mở trực tiếp từng phân hệ độc lập"
            ) {
                val tiles = listOf(
                    ModuleTileSpec(
                        route = DexbModuleRoute.WIRELESS_ADB,
                        icon = Icons.Outlined.Wifi,
                        status = if (agg.isWirelessPaired && agg.controllerReady) "Đã xác minh" else if (agg.isWirelessPaired) "Đã ghép đôi" else "Chưa ghép",
                        tone = if (agg.controllerReady) StatusTone.VERIFIED else if (agg.isWirelessPaired) StatusTone.PENDING else StatusTone.NEUTRAL
                    ),
                    ModuleTileSpec(
                        route = DexbModuleRoute.SHIZUKU,
                        icon = Icons.Outlined.Security,
                        status = if (agg.isShizukuRunning) "Đang chạy" else "Chờ bật",
                        tone = if (agg.isShizukuRunning) StatusTone.INFO else StatusTone.NEUTRAL
                    ),
                    ModuleTileSpec(
                        route = DexbModuleRoute.DEX_CONTROLLER,
                        icon = Icons.Outlined.DesktopWindows,
                        status = if (agg.verifiedDexMode.isDesktopActive) "Đang chạy" else "Chờ mở",
                        tone = heroTone
                    ),
                    ModuleTileSpec(
                        route = DexbModuleRoute.EXTERNAL_DISPLAY,
                        icon = Icons.Outlined.DisplaySettings,
                        status = "${agg.connectedDisplays.size} màn hình",
                        tone = if (agg.connectedDisplays.isNotEmpty()) StatusTone.VERIFIED else StatusTone.NEUTRAL
                    ),
                    ModuleTileSpec(
                        route = DexbModuleRoute.AUTOMATION,
                        icon = Icons.Outlined.AutoAwesome,
                        status = "${agg.enabledAutomationCount} quy tắc bật",
                        tone = if (agg.enabledAutomationCount > 0) StatusTone.INFO else StatusTone.NEUTRAL
                    ),
                    ModuleTileSpec(
                        route = DexbModuleRoute.SYSTEM_MONITOR,
                        icon = Icons.Outlined.MonitorHeart,
                        status = if (agg.health.batteryPercent >= 0) "${agg.health.batteryPercent}% · ${agg.health.batteryTempC}°C" else "Giám sát",
                        tone = if (agg.health.thermalSeverityLevel >= 3) StatusTone.ERROR else StatusTone.NEUTRAL
                    ),
                    ModuleTileSpec(
                        route = DexbModuleRoute.SETTINGS,
                        icon = Icons.Outlined.Settings,
                        status = "Giao diện & Lưu trữ",
                        tone = StatusTone.NEUTRAL
                    )
                )
                tiles.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { spec ->
                            ModuleShortcutTile(
                                spec = spec,
                                onClick = { onNavigateModule(spec.route) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        if (agg.recentSessions.isNotEmpty()) {
            item(key = "dash_recent_sessions") {
                val fmt = SimpleDateFormat("HH:mm · dd/MM", Locale.getDefault())
                OneUiSectionCard(title = "Lịch sử phiên DeX gần nhất (Room)") {
                    agg.recentSessions.forEach { session ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${session.displayName} (#${session.displayId})",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    StatusPill(
                                        label = if (session.success) "Thành công" else "Thất bại",
                                        tone = if (session.success) StatusTone.VERIFIED else StatusTone.ERROR
                                    )
                                }
                                Text(
                                    text = "${fmt.format(Date(session.timestampMs))} · ${session.sessionMode} · ${session.controllerBackend}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = session.detail,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

private data class ModuleTileSpec(
    val route: DexbModuleRoute,
    val icon: ImageVector,
    val status: String,
    val tone: StatusTone
)

@Composable
private fun ModuleShortcutTile(
    spec: ModuleTileSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalDexbSemantics.current
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, sem.cardBorder)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(spec.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(
                    text = spec.route.moduleCode,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = spec.route.shortTitleVi,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            StatusPill(label = spec.status, tone = spec.tone)
        }
    }
}
