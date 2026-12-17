package com.flipafk.hub.ui.pixdesk

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppFolder
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskWallpaperPreset

@Composable
fun PixdeskWallpaperDialog(
    settings: PixdeskSettings,
    onUpdate: (PixdeskSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            onUpdate(settings.copy(customWallpaperUri = uri.toString()))
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Đổi hình nền & Giao diện Pixdesk", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Đóng") }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(PixdeskWallpaperPreset.entries, key = { it.id }) { wp ->
                        val selected = settings.customWallpaperUri == null && settings.wallpaperPreset == wp
                        Box(
                            modifier = Modifier
                                .size(width = 108.dp, height = 68.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(wp.topLeftHex), Color(wp.topRightHex), Color(wp.bottomLeftHex), Color(wp.bottomRightHex))
                                    )
                                )
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) Color(0xFF2563EB) else Color.Gray.copy(alpha = 0.4f),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .clickable { onUpdate(settings.copy(wallpaperPreset = wp, customWallpaperUri = null)) }
                                .padding(8.dp),
                            contentAlignment = Alignment.BottomStart
                        ) {
                            Text(
                                text = wp.title,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (wp.isDark) Color.White else Color(0xFF111827),
                                maxLines = 1
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { picker.launch("image/*") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Image, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Chọn ảnh nền từ Thư viện máy", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun PixdeskHiddenAppsDialog(
    allApps: List<AppItem>,
    hiddenPackages: Set<String>,
    onToggleHidden: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(0.92f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Ứng dụng đã ẩn (${hiddenPackages.size})", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Đóng") }
                }
                Spacer(Modifier.height(6.dp))
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(allApps, key = { "hid_${it.packageName}" }) { app ->
                        val isHidden = app.packageName in hiddenPackages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onToggleHidden(app.packageName) }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            app.iconBitmap?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(app.label, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Switch(checked = isHidden, onCheckedChange = { onToggleHidden(app.packageName) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PixdeskCreateFolderDialog(
    visibleApps: List<AppItem>,
    onCreate: (String, List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var folderName by remember { mutableStateOf("") }
    var selectedPkgs by remember { mutableStateOf<Set<String>>(emptySet()) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(0.92f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Tạo thư mục mới", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Đóng") }
                }

                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    placeholder = { Text("Tên thư mục (VD: Công việc, Game AFK...)", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(visibleApps, key = { "cf_${it.packageName}" }) { app ->
                        val checked = app.packageName in selectedPkgs
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedPkgs = if (checked) selectedPkgs - app.packageName else selectedPkgs + app.packageName
                                }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            app.iconBitmap?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(app.label, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Checkbox(checked = checked, onCheckedChange = {
                                selectedPkgs = if (it) selectedPkgs + app.packageName else selectedPkgs - app.packageName
                            })
                        }
                    }
                }

                Button(
                    onClick = {
                        val finalName = folderName.trim().ifEmpty { "Thư mục" }
                        onCreate(finalName, selectedPkgs.toList())
                    },
                    enabled = selectedPkgs.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Tạo thư mục (${selectedPkgs.size} app)")
                }
            }
        }
    }
}

@Composable
fun PixdeskFolderViewerDialog(
    folder: AppFolder,
    appsByPackage: Map<String, AppItem>,
    onLaunchApp: (AppItem) -> Unit,
    onDeleteFolder: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val folderApps = folder.packageNames.mapNotNull { appsByPackage[it] }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.9f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(folder.name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Row {
                        IconButton(onClick = { onDeleteFolder(folder.id); onDismiss() }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Delete, "Xoá thư mục", tint = Color(0xFFDC2626))
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Close, "Đóng")
                        }
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(folderApps, key = { "fv_${it.packageName}" }) { app ->
                        Column(
                            modifier = Modifier
                                .width(64.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onDismiss(); onLaunchApp(app) }
                                .padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            app.iconBitmap?.let {
                                Image(bitmap = it.asImageBitmap(), contentDescription = app.label, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(app.label, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PixdeskFullSettingsDialog(
    settings: PixdeskSettings,
    toggleState: SystemToggleState,
    isNotifConnected: Boolean,
    quickActions: QuickActionsController,
    onUpdateSettings: (PixdeskSettings) -> Unit,
    onOpenAirMouse: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(0.93f),
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Cài đặt Pixdesk đầy đủ", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Đóng") }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(key = "perm_acc") {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Trợ năng (Bật/tắt nhanh & Chuột Bay)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (toggleState.accessibilityReady) "Đã bật • Sẵn sàng điều khiển trực tiếp" else "Chưa bật • Cần cho Quick Toggle & Air Mouse",
                                    fontSize = 11.sp,
                                    color = if (toggleState.accessibilityReady) Color(0xFF10B981) else Color(0xFFF59E0B)
                                )
                            }
                            FilledTonalButton(onClick = { quickActions.openAccessibilitySettings() }) {
                                Text("Mở", fontSize = 12.sp)
                            }
                        }
                    }

                    item(key = "perm_notif") {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Quyền Thông báo & MediaSession", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (isNotifConnected) "Đã bật • Đọc thông báo & nhạc thật" else "Chưa bật • Cần để hiện badge đỏ & thẻ nhạc",
                                    fontSize = 11.sp,
                                    color = if (isNotifConnected) Color(0xFF10B981) else Color(0xFFF59E0B)
                                )
                            }
                            FilledTonalButton(onClick = { quickActions.openNotificationListenerSettings() }) {
                                Text("Mở", fontSize = 12.sp)
                            }
                        }
                    }

                    item(key = "auto_mouse") {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Tự chuyển Chuột Bay sau 5s", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Khi cắm cáp HDMI/USB-C hoặc phản chiếu lên TV", fontSize = 11.sp, color = Color.Gray)
                            }
                            Switch(
                                checked = settings.autoMouseAfter5s,
                                onCheckedChange = { onUpdateSettings(settings.copy(autoMouseAfter5s = it)) }
                            )
                        }
                    }

                    item(key = "zflip5_dex_info") {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Lưu ý về Galaxy Z Flip 5 & Chế độ DeX", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "Samsung không trang bị Samsung DeX gốc ở firmware Z Flip 5. Pixdesk mô phỏng không gian Desktop/DeX-like ổn định bằng Android Multi-Window, Secondary Display Presentation (khi cắm cáp/phản chiếu TV), Good Lock MultiStar và Chuột Bay Gyroscope mà không cần root.",
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp
                                )
                            }
                        }
                    }

                    item(key = "open_tools") {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onDismiss(); onOpenAirMouse() }, modifier = Modifier.weight(1f)) {
                                Text("Mở Chuột Bay", fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = { quickActions.openGoodLockOrLabs() }, modifier = Modifier.weight(1f)) {
                                Text("Mở MultiStar", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
