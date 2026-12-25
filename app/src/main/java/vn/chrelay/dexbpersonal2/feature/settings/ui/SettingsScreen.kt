package vn.chrelay.dexbpersonal2.feature.settings.ui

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
import androidx.compose.material.icons.outlined.AddToQueue
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DisplaySettings
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MonitorHeart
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
import com.flipafk.hub.BuildConfig
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.model.DexbModuleRoute
import vn.chrelay.dexbpersonal2.core.model.ThemeMode

/**
 * Cài đặt gọn đẹp, lược bỏ toàn bộ phần rườm rà không cần thiết trên giao diện chính;
 * các công cụ nâng cao (Màn hình, Tự động hóa, Nhật ký giám sát) mở gọn bằng 1 chạm khi cần.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenSubModule: ((DexbModuleRoute) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val prefs = ui.preferences
    val sem = LocalDexbSemantics.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!ui.statusMessage.isNullOrBlank()) {
            item(key = "set_banner") {
                Surface(
                    color = if (ui.isError) sem.errorContainer else sem.infoContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = ui.statusMessage.orEmpty(),
                        color = if (ui.isError) sem.errorContent else sem.infoContent,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }

        item(key = "set_appearance_and_dex") {
            OneUiSectionCard(title = "Giao diện & Chế độ xuất DeX") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = prefs.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            label = { Text(mode.labelVi, fontSize = 12.sp) }
                        )
                    }
                }

                CompactSettingsSwitch(
                    title = "Ưu tiên Virtual 0x20541 (Z Flip 5)",
                    subtitle = "Thoát hẳn chế độ phản chiếu trên HDMI & TV Smart View",
                    checked = prefs.preferVirtualPresentation,
                    onCheckedChange = { viewModel.setPreferVirtualPresentation(it) }
                )
                CompactSettingsSwitch(
                    title = "Tự khôi phục màn hình khi rút cáp",
                    subtitle = "Hoàn trả sạch cài đặt hệ thống khi ngắt màn rời",
                    checked = prefs.autoRestoreOnDisconnect,
                    onCheckedChange = { viewModel.setAutoRestoreOnDisconnect(it) }
                )
            }
        }

        item(key = "set_quick_tools") {
            OneUiSectionCard(title = "Tiện ích nhanh") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.requestAddQuickTile() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.AddToQueue, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Ô Quick Tile", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { viewModel.openOverlayPermission() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Layers, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Quyền Overlay", fontSize = 12.sp)
                    }
                }
            }
        }

        if (onOpenSubModule != null) {
            item(key = "set_submodules") {
                OneUiSectionCard(title = "Quản lý nâng cao") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onOpenSubModule(DexbModuleRoute.EXTERNAL_DISPLAY) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.DisplaySettings, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Màn hình", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { onOpenSubModule(DexbModuleRoute.AUTOMATION) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Tự động", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { onOpenSubModule(DexbModuleRoute.SYSTEM_MONITOR) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.MonitorHeart, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Nhật ký", fontSize = 11.sp)
                        }
                    }
                    Text(
                        text = "DexB Personal 2.0 · ${BuildConfig.VERSION_NAME}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun CompactSettingsSwitch(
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
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
