package com.flipafk.hub.ui.pixdesk

import android.widget.Toast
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.DoNotDisturbOn
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flipafk.hub.data.AccessibilityGuardManager
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppFolder
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.withWallpaper
import com.flipafk.hub.model.withWallpaperPhoto
import com.flipafk.hub.model.PixdeskWallpaperPreset
import com.flipafk.hub.ui.cover.followCoverRotation
import kotlinx.coroutines.launch

/** Mọi quyền Pixdesk cần, mỗi quyền một dòng kèm việc nó dùng để làm gì. */
@Composable
fun PixdeskPermissionWizardDialog(
    toggleState: SystemToggleState,
    isNotifConnected: Boolean,
    quickActions: QuickActionsController,
    onOpenWirelessAdb: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    // Đã kết nối thì Pixdesk tự bật Trợ năng được, người dùng không phải vào Cài đặt.
    val canEnableDirectly = toggleState.hasWriteSecureSettings || toggleState.wirelessAdbConnected
    val openAccessibility = {
        if (toggleState.accessibilityReady || !canEnableDirectly) {
            quickActions.openAccessibilitySettings()
        } else {
            AccessibilityGuardManager.enableAccessibilityDirectlyAsync(context) { ok ->
                quickActions.refreshNowAsync()
                if (ok) Toast.makeText(context, "Đã bật Trợ năng", Toast.LENGTH_SHORT).show() else quickActions.openAccessibilitySettings()
            }
        }
    }
    PixPageDialog("Quyền của Pixdesk", onDismiss) { palette ->
        @Composable
        fun Permission(icon: ImageVector, title: String, hint: String, granted: Boolean, onClick: () -> Unit) =
            PixCheckRow(icon, title, if (granted) "Đã cấp" else "Cấp quyền", granted, palette, hint, onClick)

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
        ) {
            item {
                PixCard(palette) {
                    PixCheckRow(
                        Icons.Outlined.Link, "Kết nối", if (toggleState.wirelessAdbConnected) "Đã kết nối" else "Kết nối",
                        toggleState.wirelessAdbConnected, palette, "Mở DeX, bật tắt nhanh, chạy app trên màn ngoài"
                    ) {
                        onDismiss()
                        onOpenWirelessAdb()
                    }
                    PixDivider(palette)
                    Permission(
                        Icons.Outlined.Accessibility, "Trợ năng", "Thao tác hộ trên màn ngoài và DeX, đọc mã ghép đôi",
                        toggleState.accessibilityReady, openAccessibility
                    )
                    PixDivider(palette)
                    Permission(
                        Icons.Outlined.Layers, "Hiện trên ứng dụng khác", "Giữ DeX và màn ngoài khi gập máy, chuyển app",
                        toggleState.canDrawOverlays, quickActions::openOverlayPermissionSettings
                    )
                }
            }
            if (!toggleState.accessibilityReady && !canEnableDirectly) {
                item {
                    PixCard(palette, contentPadding = PaddingValues(18.dp)) {
                        Text("Nút Trợ năng bị mờ?", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary)
                        Text(
                            "Mở thông tin ứng dụng, bấm dấu ba chấm góc trên rồi chọn \"Cho phép cài đặt bị hạn chế\". " +
                                "Hoặc kết nối trước, Pixdesk sẽ tự bật giúp.",
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = palette.labelSecondary,
                            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
                        )
                        PixNavRow(Icons.Outlined.Info, "Mở thông tin ứng dụng", null, palette) {
                            quickActions.openAppInfoToUnlockRestrictedSettings()
                        }
                    }
                }
            }
            item {
                PixCard(palette) {
                    Permission(
                        Icons.Outlined.Brightness6, "Sửa cài đặt hệ thống", "Độ sáng và tự xoay",
                        toggleState.canWriteSettings, quickActions::openWriteSettingsPermission
                    )
                    PixDivider(palette)
                    Permission(
                        Icons.Outlined.Notifications, "Đọc thông báo", "Hiện thông báo và điều khiển nhạc",
                        isNotifConnected, quickActions::openNotificationListenerSettings
                    )
                    PixDivider(palette)
                    Permission(
                        Icons.Outlined.DoNotDisturbOn, "Không làm phiền", "Bật tắt im lặng",
                        toggleState.hasDndPolicy, quickActions::openDndPolicySettings
                    )
                }
            }
        }
    }
}

/**
 * Hộp thoại chọn danh sách App cho phép chạy trên màn hình ngoài Flex Window
 * + Nút mở nhanh Good Lock MultiStar để Samsung cấp quyền chạy toàn bộ app ngoài màn hình.
 */
@Composable
fun PixdeskCoverAppsDialog(
    allApps: List<AppItem>,
    coverAllowedPackages: Set<String>,
    onToggleCoverApp: (String) -> Unit,
    onEnableAll: () -> Unit,
    onOpenMultiStar: () -> Unit,
    onDismiss: () -> Unit
) {
    PixPageDialog("Ứng dụng trên màn ngoài", onDismiss) { palette ->
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
        ) {
            item {
                PixCard(palette, contentPadding = PaddingValues(18.dp)) {
                    Text(
                        "Samsung chặn vài ứng dụng ở màn ngoài. Thêm ứng dụng đó vào Good Lock, mục MultiStar, Launcher Widget để mở được.",
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = palette.labelSecondary
                    )
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenMultiStar, modifier = Modifier.weight(1f)) { Text("Mở MultiStar") }
                        OutlinedButton(onClick = onEnableAll, modifier = Modifier.weight(1f)) { Text("Bật tất cả") }
                    }
                }
            }
            items(allApps, key = { "cov_${it.packageName}" }) { app ->
                val enabled = coverAllowedPackages.isEmpty() || app.packageName in coverAllowedPackages
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onToggleCoverApp(app.packageName) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    (app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap())?.let {
                        Image(bitmap = it, contentDescription = null, modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)))
                    }
                    Text(app.label, fontSize = 15.sp, color = palette.labelPrimary, modifier = Modifier.weight(1f), maxLines = 1)
                    Switch(checked = enabled, onCheckedChange = { onToggleCoverApp(app.packageName) })
                }
            }
        }
    }
}

@Composable
fun PixdeskWallpaperDialog(
    settings: PixdeskSettings,
    appRepository: AppRepository,
    onUpdate: (PixdeskSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val palette = AppllamaTheme.paletteFor(settings)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val persisted = appRepository.persistPickedWallpaper(uri) ?: uri.toString()
                onUpdate(settings.withWallpaperPhoto(persisted))
            }
        }
    }
    val customPreview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, settings.customWallpaperUri) {
        value = if (settings.customWallpaperUri.isNullOrBlank()) null
        else appRepository.loadSampledWallpaper(settings.customWallpaperUri, 480)?.asImageBitmap()
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.followCoverRotation().fillMaxWidth(0.92f),
            shape = RoundedCornerShape(22.dp),
            color = palette.surface.copy(alpha = 1f),
            contentColor = palette.labelPrimary
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Hình nền", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) { Icon(Icons.Outlined.Close, "Đóng", Modifier.size(18.dp)) }
                }

                // Dải màu nền gọn đẹp 1 hàng ngang
                LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    items(PixdeskWallpaperPreset.entries, key = { it.id }) { wp ->
                        val selected = settings.customWallpaperUri == null && settings.wallpaperPreset == wp
                        Box(
                            modifier = Modifier
                                .size(width = 82.dp, height = 50.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(wp.topLeftHex), Color(wp.topRightHex), Color(wp.bottomLeftHex), Color(wp.bottomRightHex))
                                    )
                                )
                                .border(
                                    width = if (selected) 2.2.dp else 0.8.dp,
                                    color = if (selected) palette.accent else Color.Gray.copy(alpha = 0.4f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    onUpdate(settings.withWallpaper(wp))
                                }
                                .padding(6.dp),
                            contentAlignment = Alignment.BottomStart
                        ) {
                            Text(
                                text = wp.title,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (wp.isDark) Color.White else Color(0xFF111827),
                                maxLines = 1
                            )
                        }
                    }
                }

                // Ảnh từ thư viện gọn trong 1 hàng cùng nút chọn ảnh
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (customPreview != null) {
                        Image(
                            bitmap = customPreview!!,
                            contentDescription = "Ảnh nền hiện tại",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp))
                        )
                        TextButton(
                            onClick = { onUpdate(settings.copy(customWallpaperUri = null)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Gỡ ảnh", color = Color(0xFFEF7759), fontSize = 11.sp)
                        }
                    }
                    Button(
                        onClick = { picker.launch("image/*") },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.accentInk
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        Icon(Icons.Outlined.Image, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Chọn ảnh từ Thư viện", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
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
    onUnhideAll: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("ALL") }
    val hiddenCount = remember(allApps, hiddenPackages) { allApps.count { it.packageName in hiddenPackages } }
    val visibleCount = allApps.size - hiddenCount
    val filteredApps = remember(allApps, hiddenPackages, query, filter) {
        val q = query.trim().lowercase()
        allApps.filter { app ->
            val matchFilter = when (filter) {
                "VISIBLE" -> app.packageName !in hiddenPackages
                "HIDDEN" -> app.packageName in hiddenPackages
                else -> true
            }
            val matchQuery = q.isEmpty() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q)
            matchFilter && matchQuery
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.followCoverRotation().fillMaxSize(0.92f),
            shape = RoundedCornerShape(26.dp),
            color = Color(0xFFF6FAFF),
            contentColor = Color(0xFF0F172A)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tắt / Mở ẩn ứng dụng", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
                        Text("Đang hiện $visibleCount · Đã ẩn $hiddenCount ứng dụng", fontSize = 11.sp, color = Color(0xFF475569))
                    }
                    if (hiddenCount > 0) {
                        TextButton(onClick = onUnhideAll, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("Hiện tất cả", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2563EB))
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) { Icon(Icons.Outlined.Close, "Đóng", tint = Color(0xFF0F172A)) }
                }

                Spacer(Modifier.height(6.dp))

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Tìm tên ứng dụng...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Outlined.Close, "Xoá", Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        Triple("ALL", "Tất cả", allApps.size),
                        Triple("VISIBLE", "Đang hiện", visibleCount),
                        Triple("HIDDEN", "Đã ẩn", hiddenCount)
                    ).forEach { (id, title, cnt) ->
                        val sel = filter == id
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (sel) Color(0xFF2563EB) else Color(0xFFE2EEFF))
                                .clickable { filter = id }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "$title ($cnt)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (sel) Color.White else Color(0xFF1E3A5F)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Gạt TẮT để ẩn bớt ứng dụng khỏi giao diện app · Gạt BẬT để hiện lại ngay",
                    fontSize = 10.5.sp,
                    color = Color(0xFF64748B)
                )
                Spacer(Modifier.height(8.dp))

                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(filteredApps, key = { "hid_${it.packageName}" }) { app ->
                        val isVisible = app.packageName !in hiddenPackages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isVisible) Color.White else Color(0xFFEFF4FB))
                                .border(1.dp, Color(0x221D4ED8), RoundedCornerShape(16.dp))
                                .clickable { onToggleHidden(app.packageName) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            cachedImg?.let {
                                Image(
                                    bitmap = it,
                                    contentDescription = null,
                                    alpha = if (isVisible) 1f else 0.45f,
                                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp))
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isVisible) Color(0xFF0F172A) else Color(0xFF64748B),
                                    maxLines = 1
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(
                                        imageVector = if (isVisible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                        contentDescription = null,
                                        modifier = Modifier.size(12.dp),
                                        tint = if (isVisible) Color(0xFF2563EB) else Color(0xFF94A3B8)
                                    )
                                    Text(
                                        text = if (isVisible) "Đang hiện" else "Đã ẩn",
                                        fontSize = 10.5.sp,
                                        color = if (isVisible) Color(0xFF2563EB) else Color(0xFF94A3B8)
                                    )
                                }
                            }
                            Switch(
                                checked = isVisible,
                                onCheckedChange = { onToggleHidden(app.packageName) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = Color(0xFF2563EB)
                                )
                            )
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
            modifier = Modifier.followCoverRotation().fillMaxSize(0.92f),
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
                    placeholder = { Text("Tên thư mục (VD: Công việc, Giải trí...)", fontSize = 12.sp) },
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
                            val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            cachedImg?.let {
                                Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(28.dp))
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
            modifier = Modifier.followCoverRotation().fillMaxWidth(0.9f),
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
                            val cachedImg = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                            cachedImg?.let {
                                Image(bitmap = it, contentDescription = app.label, contentScale = ContentScale.Fit, modifier = Modifier.size(44.dp))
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
