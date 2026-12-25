package vn.chrelay.dexbpersonal2.feature.settings.ui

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
import androidx.compose.material.icons.outlined.AddToQueue
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.DeveloperMode
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.BuildConfig
import vn.chrelay.dexbpersonal2.core.designsystem.KeyValueRow
import vn.chrelay.dexbpersonal2.core.designsystem.LocalDexbSemantics
import vn.chrelay.dexbpersonal2.core.designsystem.OneUiSectionCard
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.core.model.ThemeMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier
) {
    val ui by viewModel.uiState.collectAsState()
    val prefs = ui.preferences
    val sem = LocalDexbSemantics.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    var showImportDialog by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!ui.statusMessage.isNullOrBlank()) {
            item(key = "set_status_banner") {
                Surface(
                    color = if (ui.isError) sem.errorContainer else sem.infoContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = ui.statusMessage.orEmpty(),
                        color = if (ui.isError) sem.errorContent else sem.infoContent,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        }

        item(key = "set_theme_card") {
            OneUiSectionCard(
                title = "Giao diện One UI (Module H)",
                subtitle = "Hỗ trợ đầy đủ Dark Mode, Light Mode và tự thích ứng điện thoại / màn hình lớn"
            ) {
                Text("Chế độ hiển thị:", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = prefs.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            label = { Text(mode.labelVi) }
                        )
                    }
                }
            }
        }

        item(key = "set_behavior_card") {
            OneUiSectionCard(
                title = "Cấu hình bộ điều khiển & Xuất DeX",
                subtitle = "Lưu bằng Jetpack DataStore Preferences"
            ) {
                Text("Bộ điều khiển đặc quyền ưu tiên:", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PrivilegeBackend.entries.forEach { backend ->
                        FilterChip(
                            selected = prefs.preferredBackend == backend,
                            onClick = { viewModel.setPreferredBackend(backend) },
                            label = { Text(backend.labelVi) }
                        )
                    }
                }

                SettingsSwitchRow(
                    title = "Luôn ưu tiên VirtualDisplay 0x20541",
                    subtitle = "Khuyến nghị khi xuất HDMI / Smart View trên Z Flip 5 bị rơi về phản chiếu",
                    checked = prefs.preferVirtualPresentation,
                    onCheckedChange = { viewModel.setPreferVirtualPresentation(it) }
                )
                SettingsSwitchRow(
                    title = "Tự khôi phục màn hình khi rút cáp / ngắt TV",
                    subtitle = "Hoàn trả sạch các cờ AtomicSessionSetting khi kết thúc phiên",
                    checked = prefs.autoRestoreOnDisconnect,
                    onCheckedChange = { viewModel.setAutoRestoreOnDisconnect(it) }
                )
            }
        }

        item(key = "set_system_shortcuts") {
            OneUiSectionCard(title = "Tiện ích hệ thống & Quyền Android") {
                FilledTonalButton(
                    onClick = { viewModel.requestAddQuickTile() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.AddToQueue, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Thêm ô 'Desktop One UI' vào Cài đặt nhanh")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { viewModel.openDeveloperOptions() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.DeveloperMode, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Tùy chọn NPT")
                    }
                    OutlinedButton(
                        onClick = { viewModel.openOverlayPermission() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Layers, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Quyền Overlay")
                    }
                }
                OutlinedButton(
                    onClick = { viewModel.openNotificationSettings() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.Notifications, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Cài đặt thông báo (cho RemoteInput ghép đôi)")
                }
            }
        }

        item(key = "set_backup_card") {
            OneUiSectionCard(title = "Sao lưu, Khôi phục & Thông tin phiên bản") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.exportConfig() },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Backup, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Xuất JSON")
                    }
                    OutlinedButton(
                        onClick = { showImportDialog = true },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.Upload, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Nhập JSON")
                    }
                }
                OutlinedButton(
                    onClick = { viewModel.resetDefaults() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Outlined.RestartAlt, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Đặt lại cấu hình mặc định")
                }

                KeyValueRow("Kiến trúc", "DexB Personal 2.0 (8 Module MVVM + Clean)")
                KeyValueRow("Gói nội bộ", "vn.chrelay.dexbpersonal2")
                KeyValueRow("Phiên bản", "${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE})")
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    ui.exportedJson?.let { json ->
        AlertDialog(
            onDismissRequest = { viewModel.clearExportedJson() },
            title = { Text("Cấu hình DexB Personal 2.0 (JSON)") },
            text = {
                Text(json, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(json))
                    Toast.makeText(context, "Đã sao chép JSON cấu hình.", Toast.LENGTH_SHORT).show()
                    viewModel.clearExportedJson()
                }) { Text("Sao chép") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.clearExportedJson() }) { Text("Đóng") }
            }
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Khôi phục cấu hình từ JSON") },
            text = {
                OutlinedTextField(
                    value = importInput,
                    onValueChange = { importInput = it },
                    label = { Text("Dán nội dung JSON đã xuất") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.importConfig(importInput)
                    showImportDialog = false
                }) { Text("Khôi phục") }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("Hủy") }
            }
        )
    }
}

@Composable
private fun SettingsSwitchRow(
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
