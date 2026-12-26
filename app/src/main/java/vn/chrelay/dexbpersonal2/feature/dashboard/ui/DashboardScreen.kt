package vn.chrelay.dexbpersonal2.feature.dashboard.ui

import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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

/** Trang DeX và TV: một việc chính theo trạng thái hiện tại, và các công tắc hay dùng. */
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
    var showFixes by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) { viewModel.refreshAll() }

    val heroTone = when (agg.verifiedDexMode) {
        VerifiedDexMode.DEX_ACTIVE_DIRECT, VerifiedDexMode.DEX_ACTIVE_VIRTUAL, VerifiedDexMode.DEX_ACTIVE_FALLBACK -> StatusTone.VERIFIED
        VerifiedDexMode.STARTING, VerifiedDexMode.STOPPING, VerifiedDexMode.MIRRORING_ONLY -> StatusTone.PENDING
        VerifiedDexMode.ERROR -> StatusTone.ERROR
        VerifiedDexMode.NO_DISPLAY -> StatusTone.NEUTRAL
    }

    val heroBadgeText = when (agg.verifiedDexMode) {
        VerifiedDexMode.DEX_ACTIVE_DIRECT, VerifiedDexMode.DEX_ACTIVE_VIRTUAL -> "DeX đang chạy"
        VerifiedDexMode.DEX_ACTIVE_FALLBACK -> "DeX dự phòng"
        VerifiedDexMode.STARTING -> "Đang mở…"
        VerifiedDexMode.STOPPING -> "Đang dừng…"
        VerifiedDexMode.MIRRORING_ONLY -> "Đang phản chiếu"
        VerifiedDexMode.ERROR -> "Cần kiểm tra"
        VerifiedDexMode.NO_DISPLAY -> "Chưa nối"
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "dex_main_hero") {
            OneUiSectionCard(
                title = agg.selectedDisplay?.name ?: "Chưa nối màn hình",
                subtitle = agg.selectedDisplay?.resolutionSummary ?: "Cắm cáp hoặc chiếu lên TV",
                trailing = { StatusPill(label = heroBadgeText, tone = heroTone) }
            ) {
                val error = ui.errorMessage
                val feedback = ui.actionFeedback
                if (!error.isNullOrBlank()) {
                    Notice(error, sem.errorContainer, sem.errorContent)
                    DexLogActions()
                } else if (!agg.controllerReady && agg.selectedDisplay != null) {
                    Notice("Màn hình đang chỉ phản chiếu điện thoại. Hãy kết nối để mở DeX.", sem.pendingContainer, sem.pendingContent)
                } else if (!feedback.isNullOrBlank()) {
                    Notice(feedback, sem.infoContainer, sem.infoContent)
                }

                when {
                    !agg.controllerReady -> MainButton(
                        text = if (agg.isWirelessPaired) "Kết nối" else "Thiết lập lần đầu",
                        icon = Icons.Outlined.Link
                    ) {
                        if (agg.isWirelessPaired) viewModel.quickConnectAdb() else onNavigateModule(DexbModuleRoute.WIRELESS_ADB)
                    }
                    agg.isBusy -> MainButton(heroBadgeText, icon = null, enabled = false) {}
                    agg.verifiedDexMode.isDesktopActive -> {
                        MainButton("Điều khiển DeX", Icons.Outlined.TouchApp) { DexbEngineManager.get(context).requestControl() }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SideButton("Sửa hình", Icons.Outlined.Build, Modifier.weight(1f)) { showFixes = !showFixes }
                            SideButton("Dừng DeX", Icons.Outlined.Stop, Modifier.weight(1f)) { viewModel.toggleDesktop() }
                        }
                        if (showFixes) DisplayFixes()
                    }
                    agg.selectedDisplay != null -> MainButton("Mở DeX", Icons.Outlined.PlayArrow) { viewModel.toggleDesktop() }
                    else -> MainButton("Chiếu lên TV", Icons.Outlined.Cast) { viewModel.openSmartView() }
                }
            }
        }

        item(key = "dex_compact_switches") {
            OneUiSectionCard {
                CompactSwitchRow(
                    title = "Tự mở DeX khi nối màn hình",
                    subtitle = null,
                    checked = agg.autoOpenDexEnabled,
                    onCheckedChange = { viewModel.toggleAutoOpenDex(it) }
                )
                CompactSwitchRow(
                    title = "Hình mượt trên TV không dây",
                    subtitle = "Nét giảm nhẹ, dùng từ lần mở DeX sau",
                    checked = agg.smoothWirelessEnabled,
                    onCheckedChange = { viewModel.toggleSmoothWireless(it) }
                )
                CompactSwitchRow(
                    title = "Tắt màn hình điện thoại",
                    subtitle = "Đỡ nóng máy khi dùng DeX",
                    checked = agg.phoneScreenOffEnabled,
                    onCheckedChange = { viewModel.togglePhoneScreenOff(it) }
                )
                CompactSwitchRow(
                    title = "Bàn phím ảo trên DeX",
                    subtitle = null,
                    checked = agg.softKeyboardEnabled,
                    onCheckedChange = { viewModel.toggleSoftKeyboard(it) }
                )
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun Notice(text: String, container: Color, content: Color) {
    Text(
        text = text,
        color = content,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(container)
            .padding(12.dp)
    )
}

@Composable
private fun MainButton(text: String, icon: ImageVector?, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().height(50.dp),
        shape = RoundedCornerShape(18.dp)
    ) {
        if (icon != null) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
        } else {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 16.sp, maxLines = 1)
    }
}

@Composable
private fun SideButton(text: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 12.dp)
    ) {
        Icon(icon, null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Các cách tự xử lý khi màn rời không hiện DeX hoặc hình bị giật. */
@Composable
private fun DisplayFixes() {
    val context = LocalContext.current
    Text(
        "Hình giật hoặc TV không hiện DeX? Mở lại DeX bằng cách khác. Nếu vẫn lỗi, chép nhật ký để gửi.",
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    SideButton("Mở lại bằng cách khác", Icons.Outlined.Refresh, Modifier.fillMaxWidth()) {
        Toast.makeText(context, "Đang mở lại DeX bằng cách khác…", Toast.LENGTH_SHORT).show()
        DexbEngineManager.get(context).switchOutputRoute { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    DexLogActions()
}

@Composable
private fun CompactSwitchRow(title: String, subtitle: String?, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
