package com.flipafk.hub.ui.cover

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.BuildConfig
import com.flipafk.hub.cover.AppDisplayProfileStore
import com.flipafk.hub.cover.CoverCutoutRatioMode
import com.flipafk.hub.cover.InnerRescueState
import com.flipafk.hub.cover.InnerScreenRescueBridge
import com.flipafk.hub.cover.SafeRollbackWatchdog
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.PixdeskAutoUpdater
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.SystemAutoRotate
import com.flipafk.hub.data.lockCoverRotation
import com.flipafk.hub.fold.DeviceFoldStateMachine
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.model.PixdeskWallpaperPreset
import com.flipafk.hub.model.withTheme
import com.flipafk.hub.model.withWallpaper
import com.flipafk.hub.model.withWallpaperPhoto
import com.flipafk.hub.service.FlipControlAccessibilityService
import com.flipafk.hub.ui.pixdesk.AppllamaPalette
import com.flipafk.hub.ui.pixdesk.PixCard
import com.flipafk.hub.ui.pixdesk.PixChoiceRow
import com.flipafk.hub.ui.pixdesk.PixDivider
import com.flipafk.hub.ui.pixdesk.PixLayout
import com.flipafk.hub.ui.pixdesk.PixNavRow
import com.flipafk.hub.ui.pixdesk.PixStepperRow
import com.flipafk.hub.ui.pixdesk.PixSwitchRow
import com.flipafk.hub.ui.pixdesk.PixThemePicker
import com.flipafk.hub.ui.pixdesk.fadeUnderHeader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private enum class CoverSettingsGroup(val title: String, val icon: ImageVector) {
    LOOK("Theme và hình nền", Icons.Outlined.Palette),
    SCREEN("Cỡ và hướng màn hình", Icons.Outlined.AspectRatio),
    FOLD("Khi gập máy", Icons.Outlined.Smartphone),
    SAFETY("Quyền và cứu hộ", Icons.Outlined.AdminPanelSettings),
    SYSTEM("Cập nhật và sao lưu", Icons.Outlined.SystemUpdate)
}

/** Những việc trang cài đặt cần nhờ màn hình ngoài làm. */
class CoverSettingsActions(
    val update: (PixdeskSettings) -> Unit,
    val openInnerScreen: () -> Unit,
    val stayOnCover: () -> Unit,
    val openDex: () -> Unit,
    val hideApps: () -> Unit,
    val setCoverService: (Boolean) -> Unit,
    val openWirelessAdb: () -> Unit,
    val toggleAccessibility: () -> Unit,
    val rotationRestored: (PixdeskSettings) -> Unit,
    val shutdown: () -> Unit
)

/** Trang Cài đặt trên màn ngoài: vài nhóm, mỗi nhóm mở ra một trang nhỏ. */
@Composable
fun CoverSettingsPage(
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    coverDisplayId: Int,
    hasExternalDisplay: Boolean,
    coverServiceActive: Boolean,
    accessibilityReady: Boolean,
    isCurrentPage: Boolean,
    quickActions: QuickActionsController,
    appRepository: AppRepository,
    actions: CoverSettingsActions
) {
    var group by rememberSaveable { mutableStateOf<CoverSettingsGroup?>(null) }
    BackHandler(enabled = isCurrentPage && group != null) { group = null }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        group?.let { current ->
            Row(modifier = Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { group = null }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", tint = palette.labelPrimary)
                }
                Text(current.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = palette.labelPrimary)
            }
        }
        key(group) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().fadeUnderHeader(listState),
                contentPadding = PaddingValues(top = 4.dp, bottom = if (palette.layout == PixLayout.SCENE) 60.dp else 22.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (group) {
                            null -> GroupList(palette, hasExternalDisplay, actions) { group = it }
                            CoverSettingsGroup.LOOK -> LookGroup(settings, palette, appRepository, actions.update)
                            CoverSettingsGroup.SCREEN -> ScreenGroup(settings, palette, coverDisplayId, quickActions, actions)
                            CoverSettingsGroup.FOLD -> FoldGroup(settings, palette, coverServiceActive, quickActions, actions)
                            CoverSettingsGroup.SAFETY -> SafetyGroup(settings, palette, accessibilityReady, actions)
                            CoverSettingsGroup.SYSTEM -> SystemGroup(palette, coverDisplayId, appRepository, actions)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupList(
    palette: AppllamaPalette,
    hasExternalDisplay: Boolean,
    actions: CoverSettingsActions,
    onOpen: (CoverSettingsGroup) -> Unit
) {
    val dexLabel = if (hasExternalDisplay) "DeX: đã cắm" else "DeX và TV"
    if (!palette.isMinimal) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ShortcutButton(Icons.Outlined.OpenInFull, "Màn trong", palette, Modifier.weight(1f), actions.openInnerScreen)
        ShortcutButton(
            Icons.Outlined.DesktopWindows,
            dexLabel,
            palette, Modifier.weight(1f), actions.openDex
        )
    }
    PixCard(palette) {
        if (palette.isMinimal) {
            PixNavRow(Icons.Outlined.OpenInFull, "Màn trong", null, palette, onClick = actions.openInnerScreen)
            PixNavRow(Icons.Outlined.DesktopWindows, dexLabel, null, palette, onClick = actions.openDex)
        }
        CoverSettingsGroup.entries.forEachIndexed { index, entry ->
            if (index > 0) PixDivider(palette)
            PixNavRow(entry.icon, entry.title, null, palette) { onOpen(entry) }
        }
    }
}

@Composable
private fun ShortcutButton(icon: ImageVector, label: String, palette: AppllamaPalette, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(palette.lensCard)
            .clickable(onClick = onClick)
            .heightIn(min = 54.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = palette.accent)
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LookGroup(
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    appRepository: AppRepository,
    update: (PixdeskSettings) -> Unit
) {
    PixCard(palette) { PixThemePicker(settings.uiStyle, palette) { update(settings.withTheme(it)) } }
    PixCard(palette) {
        Column(modifier = Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Hình nền", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.labelPrimary)
            PixdeskWallpaperPreset.entries.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { wallpaper ->
                        val selected = settings.customWallpaperUri == null && settings.wallpaperPreset == wallpaper
                        WallpaperChoice(wallpaper, selected, palette, Modifier.weight(1f)) { update(settings.withWallpaper(wallpaper)) }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            // Giao diện chạy dạng lớp phủ không có Activity để nhận ảnh trả về.
            if (LocalActivityResultRegistryOwner.current != null) {
                WallpaperPhotoRow(settings, palette, appRepository, update)
            }
        }
    }
    PixCard(palette) {
        PixSwitchRow("Tương phản cao ngoài nắng", "Nền đen, chữ trắng", settings.coverSunlightHighContrast, palette) {
            update(settings.copy(coverSunlightHighContrast = it))
        }
    }
}

@Composable
private fun WallpaperPhotoRow(
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    appRepository: AppRepository,
    update: (PixdeskSettings) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestSettings by rememberUpdatedState(settings)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = appRepository.persistPickedWallpaper(uri)
            if (saved != null) {
                update(latestSettings.withWallpaperPhoto(saved))
            } else {
                Toast.makeText(context, "Không đọc được ảnh này", Toast.LENGTH_SHORT).show()
            }
        }
    }
    PixNavRow(Icons.Outlined.Image, "Chọn ảnh của bạn", if (settings.customWallpaperUri != null) "Đang dùng" else null, palette) {
        runCatching { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            .onFailure { Toast.makeText(context, "Máy không mở được trình chọn ảnh", Toast.LENGTH_SHORT).show() }
    }
}

@Composable
private fun WallpaperChoice(
    wallpaper: PixdeskWallpaperPreset,
    selected: Boolean,
    palette: AppllamaPalette,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Column(modifier = modifier.clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(wallpaper.topLeftHex), Color(wallpaper.topRightHex), Color(wallpaper.bottomLeftHex), Color(wallpaper.bottomRightHex))
                    )
                )
                .border(if (selected) 2.5.dp else 1.dp, if (selected) palette.accent else palette.hairlineStrong, shape)
        )
        Text(
            text = wallpaper.title,
            fontSize = 11.5.sp,
            color = if (selected) palette.accent else palette.labelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ScreenGroup(
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    coverDisplayId: Int,
    quickActions: QuickActionsController,
    actions: CoverSettingsActions
) {
    val context = LocalContext.current
    PixCard(palette) {
        PixStepperRow(
            title = "Cỡ biểu tượng",
            value = "${settings.iconScalePercent}%",
            palette = palette,
            onMinus = { actions.update(settings.copy(iconScalePercent = (settings.iconScalePercent - 10).coerceIn(50, 160))) },
            onPlus = { actions.update(settings.copy(iconScalePercent = (settings.iconScalePercent + 10).coerceIn(50, 160))) }
        )
        PixDivider(palette)
        PixStepperRow(
            title = "Cỡ giao diện",
            value = "${settings.coverUiScalePercent}%",
            palette = palette,
            onMinus = { actions.update(settings.copy(coverUiScalePercent = (settings.coverUiScalePercent - 5).coerceIn(75, 125))) },
            onPlus = { actions.update(settings.copy(coverUiScalePercent = (settings.coverUiScalePercent + 5).coerceIn(75, 125))) }
        )
        PixDivider(palette)
        PixChoiceRow("Số cột ứng dụng", listOf(3 to "3", 4 to "4", 5 to "5"), settings.coverGridColumns, palette) {
            actions.update(settings.copy(coverGridColumns = it))
        }
    }
    PixCard(palette) {
        PixSwitchRow("Tự xoay màn hình", "Chung với nút Tự xoay của máy. Ứng dụng khác xoay theo khi đã kết nối Gỡ lỗi không dây", settings.coverAutoRotateEnabled, palette) {
            quickActions.setAutoRotateDirect(it)
        }
        PixDivider(palette)
        PixChoiceRow(
            title = "Giữ cố định một hướng",
            options = listOf(0, 90, 180, 270).map { it to "$it°" },
            selected = if (settings.coverAutoRotateEnabled) null else settings.coverRotationDegrees,
            palette = palette
        ) { degrees -> if (degrees != null) lockCoverRotation(settings, degrees, quickActions, actions.update) }
        PixDivider(palette)
        PixChoiceRow(
            title = "Khung quanh camera",
            options = CoverCutoutRatioMode.entries.map { it to it.label },
            selected = CoverCutoutRatioMode.fromId(settings.coverCutoutMode),
            palette = palette
        ) { mode ->
            if (mode != CoverCutoutRatioMode.MINI_DESKTOP) {
                SafeRollbackWatchdog.rollbackNow()
                actions.update(settings.copy(coverCutoutMode = mode.id))
            } else if (SafeRollbackWatchdog.applyCoverDpiWithWatchdog(context, coverDisplayId, 240)) {
                actions.update(settings.copy(coverCutoutMode = mode.id))
            } else {
                Toast.makeText(context, "Cần kết nối Gỡ lỗi Wi-Fi để thu nhỏ giao diện", Toast.LENGTH_SHORT).show()
                actions.openWirelessAdb()
            }
        }
        PixDivider(palette)
        PixSwitchRow("Thanh điều hướng ảo", null, settings.virtualNavBarEnabled, palette) {
            actions.update(settings.copy(virtualNavBarEnabled = it))
        }
    }
}

@Composable
private fun FoldGroup(
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    coverServiceActive: Boolean,
    quickActions: QuickActionsController,
    actions: CoverSettingsActions
) {
    PixCard(palette) {
        PixSwitchRow("Dùng Pixdesk khi gập máy", "Thay cho Good Lock", settings.replaceSamsungCoverHome, palette) {
            actions.update(settings.copy(replaceSamsungCoverHome = it))
        }
        PixDivider(palette)
        PixSwitchRow("Giữ Pixdesk chạy nền", null, coverServiceActive, palette, actions.setCoverService)
        PixDivider(palette)
        PixSwitchRow("Tự bật sau khi khởi động lại", null, settings.bootAutoStartCoverOs, palette) {
            actions.update(settings.copy(bootAutoStartCoverOs = it))
        }
        PixDivider(palette)
        PixSwitchRow("Chạm hai lần để tắt màn hình", null, settings.doubleTapToSleepEnabled, palette) {
            actions.update(settings.copy(doubleTapToSleepEnabled = it))
        }
        PixDivider(palette)
        PixNavRow(null, "Chạm hai lần để bật màn hình", null, palette) { quickActions.openDoubleTapWakeSettings() }
    }
    PixCard(palette) {
        PixNavRow(null, "Ẩn bớt ứng dụng", "${settings.hiddenPackages.size}", palette, onClick = actions.hideApps)
        PixDivider(palette)
        PixNavRow(null, "Ở lại màn ngoài", null, palette, onClick = actions.stayOnCover)
    }
}

@Composable
private fun SafetyGroup(
    settings: PixdeskSettings,
    palette: AppllamaPalette,
    accessibilityReady: Boolean,
    actions: CoverSettingsActions
) {
    val context = LocalContext.current
    val rescue by InnerScreenRescueBridge.state.collectAsState()
    val innerMirror by FlipControlAccessibilityService.innerScreenMirrorFlow.collectAsState()
    var confirmInnerLock by remember { mutableStateOf(false) }
    PixCard(palette) {
        PixNavRow(null, "Trợ năng", if (accessibilityReady) "Đang bật" else "Đang tắt", palette, onClick = actions.toggleAccessibility)
        PixDivider(palette)
        PixNavRow(null, "Gỡ lỗi Wi-Fi", null, palette, onClick = actions.openWirelessAdb)
        PixDivider(palette)
        PixSwitchRow("An toàn cho app ngân hàng", "Tự ẩn lớp phủ khi mở ngân hàng hoặc game", settings.bankingSafeModeEnabled, palette) {
            actions.update(settings.copy(bankingSafeModeEnabled = it))
        }
        PixDivider(palette)
        PixSwitchRow(
            title = "Phím âm lượng khẩn cấp",
            subtitle = "Giảm âm: nhấn 2 lần về màn chính, giữ để gỡ treo",
            checked = settings.emergencyHardwareKeysEnabled,
            palette = palette
        ) { actions.update(settings.copy(emergencyHardwareKeysEnabled = it)) }
        if (settings.emergencyHardwareKeysEnabled) {
            Text(
                text = "Tăng âm: giữ để gọi Lily, nhấn 3 lần để trả cỡ chữ gốc",
                fontSize = 12.sp,
                color = palette.labelTertiary,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }
    }
    PixCard(palette) {
        PixSwitchRow("Khoá màn trong bị hỏng", "Chặn chạm ở màn trong", settings.deadInnerScreenLockEnabled, palette) { enable ->
            confirmInnerLock = enable
            if (!enable) {
                DeviceFoldStateMachine.setManualInnerBrokenLock(false)
                actions.update(settings.copy(deadInnerScreenLockEnabled = false, innerTouchLocked = false))
                DeviceFoldStateMachine.dispatchRestoreInnerImmediately("cover_switch_off")
                Toast.makeText(context, "Đã mở khoá màn trong", Toast.LENGTH_SHORT).show()
            }
        }
        if (confirmInnerLock && !settings.deadInnerScreenLockEnabled) {
            Text(
                text = "Chỉ bật khi màn trong đã hỏng: màn trong sẽ không nhận chạm nữa. Muốn mở lại, tắt công tắc này hoặc giữ phím giảm âm.",
                fontSize = 13.sp,
                color = palette.labelSecondary
            )
            PixNavRow(null, "Vẫn khoá màn trong", null, palette, danger = true) {
                confirmInnerLock = false
                DeviceFoldStateMachine.setManualInnerBrokenLock(true)
                actions.update(settings.copy(deadInnerScreenLockEnabled = true))
            }
        }
        PixDivider(palette)
        PixNavRow(null, "Xem màn trong từ đây", if (rescue.isActive) "Ẩn" else null, palette) {
            if (rescue.isActive) {
                InnerScreenRescueBridge.dismiss()
            } else {
                FlipControlAccessibilityService.refreshInnerScreenSnapshotNow()
                InnerScreenRescueBridge.captureInnerDisplayFrameAsync(
                    packageName = innerMirror?.packageName ?: "",
                    appLabel = innerMirror?.appLabel ?: "Màn hình trong"
                )
            }
        }
        if (rescue.isActive) InnerScreenPreview(rescue, palette, actions.openDex)
    }
}

@Composable
private fun InnerScreenPreview(rescue: InnerRescueState, palette: AppllamaPalette, onOpenDex: () -> Unit) {
    val scope = rememberCoroutineScope()
    val bitmap = rescue.previewBitmap
    Text(rescue.statusHint, fontSize = 12.sp, color = palette.labelTertiary, modifier = Modifier.padding(bottom = 8.dp))
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "Hình màn trong, chạm để bấm",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
                .clip(RoundedCornerShape(12.dp))
                .pointerInput(bitmap) {
                    detectTapGestures { offset ->
                        InnerScreenRescueBridge.forwardTapNormalized(
                            (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                            (offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        )
                        scope.launch {
                            delay(550L)
                            InnerScreenRescueBridge.captureInnerDisplayFrameAsync(rescue.stuckPackageName, rescue.stuckLabel)
                        }
                    }
                }
        )
        Spacer(Modifier.height(10.dp))
    } else if (rescue.isFlagSecureDetected) {
        PixNavRow(null, "Đưa ra TV hoặc màn hình rời", null, palette, onClick = onOpenDex)
    }
}

@Composable
private fun SystemGroup(
    palette: AppllamaPalette,
    coverDisplayId: Int,
    appRepository: AppRepository,
    actions: CoverSettingsActions
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by PixdeskAutoUpdater.state.collectAsState()
    val update = state.availableUpdate
    PixCard(palette) {
        PixNavRow(
            icon = null,
            title = if (update != null) "Cập nhật ${update.tagName}" else "Kiểm tra cập nhật",
            value = when {
                state.checking -> "Đang tìm…"
                state.downloading -> "${(state.downloadProgress * 100).toInt()}%"
                update != null -> null
                else -> BuildConfig.VERSION_NAME.substringBefore('-')
            },
            palette = palette
        ) {
            when {
                state.downloading || state.checking -> Unit
                update != null -> PixdeskAutoUpdater.startDownloadAndInstall(context, update, targetDisplayId = coverDisplayId)
                else -> scope.launch { PixdeskAutoUpdater.checkForUpdates(force = true) }
            }
        }
        if (state.downloading) {
            LinearProgressIndicator(progress = { state.downloadProgress }, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
        }
        state.statusMessage?.takeIf { update == null }?.let { message ->
            Text(message, fontSize = 12.sp, color = palette.labelTertiary, modifier = Modifier.padding(bottom = 10.dp))
        }
    }
    PixCard(palette) {
        PixNavRow(null, "Sao lưu cài đặt", null, palette) { backUpSettings(context) }
        PixDivider(palette)
        PixNavRow(null, "Khôi phục cài đặt", null, palette) { restoreSettings(context, appRepository, actions.rotationRestored) }
    }
    PixCard(palette) {
        PixNavRow(Icons.Outlined.PowerSettingsNew, "Tắt hẳn Pixdesk", null, palette, danger = true, onClick = actions.shutdown)
    }
}

private fun backupFile(context: Context) = File(context.filesDir, "pixdesk_cover_os_backup.json")

private fun backUpSettings(context: Context) {
    val json = AppDisplayProfileStore.exportFullCoverOsBackupJson(context)
    runCatching { backupFile(context).writeText(json) }
    runCatching {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PixdeskCoverOS", json))
    }
    Toast.makeText(context, "Đã sao lưu cài đặt vào máy và bộ nhớ tạm", Toast.LENGTH_SHORT).show()
}

private fun restoreSettings(context: Context, appRepository: AppRepository, onRestored: (PixdeskSettings) -> Unit) {
    val copied = runCatching {
        context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
    }.getOrNull()
    val json = copied?.takeIf { it.startsWith("{") }
        ?: runCatching { backupFile(context).takeIf { it.exists() }?.readText() }.getOrNull()
    if (json.isNullOrBlank() || !AppDisplayProfileStore.importFullCoverOsBackupJson(context, appRepository, json)) {
        Toast.makeText(context, "Chưa có bản sao lưu nào", Toast.LENGTH_SHORT).show()
        return
    }
    // Bản sao lưu không được đè lên chế độ xoay hiện tại của máy.
    SystemAutoRotate.sync(context)
    FlipControlAccessibilityService.syncCoverConfig()
    onRestored(AppRepository.settingsFlow.value)
    Toast.makeText(context, "Đã khôi phục cài đặt", Toast.LENGTH_SHORT).show()
}
