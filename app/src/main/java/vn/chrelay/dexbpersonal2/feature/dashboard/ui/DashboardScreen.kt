package vn.chrelay.dexbpersonal2.feature.dashboard.ui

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
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PhonelinkOff
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.TouchApp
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.dexb.DexbEngineManager
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.designsystem.StatusPill
import vn.chrelay.dexbpersonal2.core.designsystem.StatusTone
import vn.chrelay.dexbpersonal2.core.model.DexbModuleRoute
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode
import vn.chrelay.dexbpersonal2.feature.dex.ui.DexLogActions

/**
 * Giao diện chính Samsung DeX siêu gọn (tối ưu cả màn ngoài Z Flip 5 3.4" lẫn màn trong & màn rời):
 * - Chỉ giữ trạng thái thực, nút mở/tắt DeX 1 chạm, chiếu TV Smart View và 3 công tắc thiết yếu.
 * - Khi cắm màn hình rời/TV + bật 'Tự chuyển sang DeX', máy tự thoát phản chiếu vào One UI Desktop hoàn toàn tự động.
 */
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onNavigateModule: (DexbModuleRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val agg = ui.aggregate
    val sem = LocalDexbSemantics.current
    val context = LocalContext.current

    val heroTone = when (agg.verifiedDexMode) {
        VerifiedDexMode.DEX_ACTIVE_DIRECT, VerifiedDexMode.DEX_ACTIVE_VIRTUAL, VerifiedDexMode.DEX_ACTIVE_FALLBACK -> StatusTone.VERIFIED
        VerifiedDexMode.STARTING, VerifiedDexMode.STOPPING, VerifiedDexMode.MIRRORING_ONLY -> StatusTone.PENDING
        VerifiedDexMode.ERROR -> StatusTone.ERROR
        VerifiedDexMode.NO_DISPLAY -> StatusTone.NEUTRAL
    }

    val heroBadgeText = when (agg.verifiedDexMode) {
        VerifiedDexMode.DEX_ACTIVE_DIRECT, VerifiedDexMode.DEX_ACTIVE_VIRTUAL -> "DeX đang chạy"
        VerifiedDexMode.DEX_ACTIVE_FALLBACK -> "Desktop Pixdesk đang chạy"
        VerifiedDexMode.STARTING -> "Đang chuyển…"
        VerifiedDexMode.STOPPING -> "Đang dừng…"
        VerifiedDexMode.MIRRORING_ONLY -> "Đang phản chiếu"
        VerifiedDexMode.ERROR -> "Cần kiểm tra"
        VerifiedDexMode.NO_DISPLAY -> "Chờ màn hình"
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "dex_main_hero") {
            OneUiSectionCard(
                title = agg.selectedDisplay?.name ?: "Chưa cắm màn hình rời",
                subtitle = agg.selectedDisplay?.resolutionSummary ?: "Cắm cáp USB-C/HDMI hoặc bật Smart View TV",
                trailing = { StatusPill(label = heroBadgeText, tone = heroTone) }
            ) {
                val feedbackErr = ui.errorMessage
                val feedbackOk = ui.actionFeedback
                if (!feedbackErr.isNullOrBlank()) {
                    Surface(
                        color = sem.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = feedbackErr,
                            color = sem.errorContent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    DexLogActions()
                } else if (!agg.controllerReady && agg.selectedDisplay != null) {
                    Surface(
                        color = sem.pendingContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (agg.isWirelessPaired) {
                                "Màn hình đang phản chiếu — bấm Kết nối ADB để tự chuyển sang Samsung DeX."
                            } else {
                                "Màn hình đang phản chiếu — ghép đôi Wireless ADB (2 bước) để chuyển sang Samsung DeX."
                            },
                            color = sem.pendingContent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else if (!feedbackOk.isNullOrBlank()) {
                    Surface(
                        color = sem.infoContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = feedbackOk,
                            color = sem.infoContent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Nút hành động chính 1 chạm
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when {
                        !agg.controllerReady && !agg.isWirelessPaired -> {
                            Button(
                                onClick = { onNavigateModule(DexbModuleRoute.WIRELESS_ADB) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Outlined.Link, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Kết nối ADB (2 bước)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        !agg.controllerReady -> {
                            Button(
                                onClick = { viewModel.quickConnectAdb() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Outlined.Link, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Kết nối ADB & Mở DeX", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        else -> {
                            Button(
                                onClick = { viewModel.toggleDesktop() },
                                enabled = !agg.isBusy && agg.selectedDisplay != null,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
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
                                    text = if (agg.verifiedDexMode.isDesktopActive) "Dừng Samsung DeX" else "Mở Samsung DeX",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = { viewModel.refreshAll() },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Làm mới", modifier = Modifier.size(18.dp))
                    }
                }

                // Hàng phụ gọn: chiếu TV không dây, và mở DeX bằng màn ảo khi đang phản chiếu
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.openSmartView() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Cast, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Chiếu TV", maxLines = 1)
                    }
                    if (agg.controllerReady && agg.selectedDisplay != null && !agg.verifiedDexMode.isDesktopActive) {
                        FilledTonalButton(
                            onClick = { viewModel.startDesktopVirtual() },
                            enabled = !agg.isBusy,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.Layers, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("DeX màn ảo", maxLines = 1)
                        }
                    } else if (agg.verifiedDexMode.isDesktopActive) {
                        FilledTonalButton(
                            onClick = { DexbEngineManager.get(context).requestControl() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.TouchApp, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Điều khiển", maxLines = 1)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onNavigateModule(DexbModuleRoute.WIRELESS_ADB) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.DesktopWindows, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (agg.controllerReady) "UID 2000 ✓" else "Kết nối", maxLines = 1)
                        }
                    }
                }
            }
        }

        item(key = "dex_compact_switches") {
            OneUiSectionCard {
                CompactSwitchRow(
                    icon = Icons.Outlined.AutoAwesome,
                    title = "Tự chuyển sang DeX khi kết nối",
                    subtitle = "Cắm cáp HDMI/TV là tự thoát phản chiếu",
                    checked = agg.autoOpenDexEnabled,
                    onCheckedChange = { viewModel.toggleAutoOpenDex(it) }
                )
                CompactSwitchRow(
                    icon = Icons.Outlined.PhonelinkOff,
                    title = "Tắt màn hình điện thoại",
                    subtitle = "Giảm nhiệt khi đang xuất DeX",
                    checked = agg.phoneScreenOffEnabled,
                    onCheckedChange = { viewModel.togglePhoneScreenOff(it) }
                )
                CompactSwitchRow(
                    icon = Icons.Outlined.Keyboard,
                    title = "Bàn phím ảo trên DeX",
                    subtitle = "Hiện phím cảm ứng trên màn rời",
                    checked = agg.softKeyboardEnabled,
                    onCheckedChange = { viewModel.toggleSoftKeyboard(it) }
                )
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun CompactSwitchRow(
    icon: ImageVector,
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
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
