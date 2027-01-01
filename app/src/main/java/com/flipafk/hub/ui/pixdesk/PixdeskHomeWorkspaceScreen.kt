package com.flipafk.hub.ui.pixdesk

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.AppUpdateInfo
import com.flipafk.hub.data.AppUpdateUiState
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.data.WirelessAdbUiState
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.dexb.DexSettingsActivity
import com.flipafk.hub.log.AppJournal
import com.flipafk.hub.log.PixdeskLogActivity
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.remote.RemoteControlActivity

private const val DAY_MS = 24 * 60 * 60_000L
private const val PINNED_SLOTS = 5

/** Một tính năng chính trên Trang chủ. */
class PixHomeFeature(val icon: ImageVector, val title: String, val status: String, val onClick: () -> Unit)

/** Một dòng nhắc, kèm nút làm ngay. */
class PixHomeNotice(val text: String, val action: String, val onClick: () -> Unit)

/** Nối trạng thái của DeX, kết nối và nhật ký vào [PixHome]. */
@Composable
fun PixdeskHomeWorkspaceScreen(
    displayProfile: DisplayProfile,
    toggleState: SystemToggleState,
    settings: PixdeskSettings,
    link: WirelessAdbUiState,
    updateState: AppUpdateUiState,
    totalInstalledApps: Int,
    mouseCountdownSeconds: Int?,
    onToggleMasterEnabled: (Boolean) -> Unit,
    onOpenCoverWorkspace: () -> Unit,
    onOpenConnection: () -> Unit,
    onReconnect: () -> Unit,
    onOpenPermissionWizard: () -> Unit,
    onInstallAutoUpdate: (AppUpdateInfo) -> Unit,
    onOpenDexbOneUi: () -> Unit,
    onOpenDrivingMode: () -> Unit,
    onCancelCountdown: () -> Unit,
    pinnedApps: List<AppItem>,
    onLaunchApp: (AppItem) -> Unit
) {
    val context = LocalContext.current
    val palette = AppllamaTheme.paletteFor(settings)
    val dexEngine = remember(context) { DexbEngineManager.get(context) }
    val dexUi by dexEngine.uiState.collectAsState()
    val events by remember(context) { AppJournal.events(context.applicationContext) }.collectAsState(emptyList())
    val logStatus = remember(events) {
        val errors = AppJournal.errorsSince(events, System.currentTimeMillis() - DAY_MS)
        if (errors > 0) "$errors lỗi hôm nay" else "Không có lỗi"
    }
    val coverAppCount = if (settings.coverAllowedPackages.isEmpty()) totalInstalledApps else settings.coverAllowedPackages.size
    val showResult: (String) -> Unit = { if (it.isNotBlank()) Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    val displayName = (displayProfile.externalDisplayName ?: "màn hình rời")
        .takeIf { displayProfile.hasExternalDexDisplay || dexUi.desktopDisplayId > 0 }

    val update = updateState.availableUpdate
    val notices = buildList {
        if (mouseCountdownSeconds != null) {
            add(PixHomeNotice("Mở điều khiển DeX sau ${mouseCountdownSeconds}s", "Huỷ", onCancelCountdown))
        }
        if (!settings.pixdeskEnabled) add(PixHomeNotice("Pixdesk đang tắt", "Bật") { onToggleMasterEnabled(true) })
        if (!toggleState.accessibilityReady || !toggleState.canDrawOverlays) {
            add(PixHomeNotice("Còn thiếu quyền để chạy đủ tính năng", "Cấp quyền", onOpenPermissionWizard))
        }
        when {
            updateState.downloading -> add(PixHomeNotice("Đang tải bản mới", "${(updateState.downloadProgress * 100).toInt()}%") {})
            update != null -> add(
                PixHomeNotice(
                    "Có bản mới ${update.tagName.substringBefore(" ")}",
                    if (updateState.downloadedReadyToInstall) "Cài đặt" else "Cập nhật"
                ) { onInstallAutoUpdate(update) }
            )
        }
    }

    PixHome(
        palette = palette,
        hero = homeHero(
            connected = link.isConnected || dexUi.isConnected,
            paired = link.isPaired,
            needsRepair = link.needsRepair,
            displayName = displayName,
            dexRunning = dexUi.desktopDisplayId > 0 || dexUi.isRunningOnSelected,
            settling = link.isSettling
        ),
        busy = link.isBusy || link.isSettling && !dexUi.isConnected,
        notices = notices,
        features = listOf(
            PixHomeFeature(Icons.Outlined.DesktopWindows, "DeX và TV", if (displayName != null) "Đã cắm" else "Chưa cắm", onOpenDexbOneUi),
            PixHomeFeature(Icons.Outlined.Smartphone, "Màn ngoài", "$coverAppCount ứng dụng", onOpenCoverWorkspace),
            PixHomeFeature(Icons.Outlined.DirectionsCar, "Lái xe", "Bản đồ, biển báo", onOpenDrivingMode),
            PixHomeFeature(Icons.Outlined.Tune, "Cài đặt DeX", "Cửa sổ, chuột, màn hình") { DexSettingsActivity.open(context) },
            PixHomeFeature(Icons.Outlined.SettingsRemote, "Điều khiển xa", "TV, máy lạnh") { RemoteControlActivity.open(context) },
            PixHomeFeature(Icons.AutoMirrored.Outlined.ReceiptLong, "Nhật ký", logStatus) { PixdeskLogActivity.open(context) }
        ),
        pinnedApps = pinnedApps,
        onHeroAction = { action ->
            when (action) {
                HeroAction.PAIR -> onOpenConnection()
                HeroAction.RECONNECT -> onReconnect()
                HeroAction.CAST -> onOpenDexbOneUi()
                HeroAction.OPEN_DEX -> dexEngine.openDesktop(showResult)
                HeroAction.CONTROL -> dexEngine.requestControl()
            }
        },
        onStopDex = { dexEngine.toggleDesktop(dexUi.desktopDisplayId.takeIf { it > 0 } ?: dexUi.selectedDisplayId, showResult) },
        onLaunchApp = onLaunchApp
    )
}

/** Trang chủ: việc cần làm trước nhất, rồi sáu tính năng, rồi ứng dụng đã ghim. */
@Composable
fun PixHome(
    palette: AppllamaPalette,
    hero: HomeHero,
    busy: Boolean,
    notices: List<PixHomeNotice>,
    features: List<PixHomeFeature>,
    pinnedApps: List<AppItem>,
    onHeroAction: (HeroAction) -> Unit,
    onStopDex: () -> Unit,
    onLaunchApp: (AppItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 14.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PixHeroCard(hero.title, hero.detail, hero.stage, palette) {
            PixHeroButton(hero.actionLabel, palette, busy = busy) { onHeroAction(hero.action) }
            if (hero.canStopDex) PixHeroButton("Tắt DeX", palette, primary = false, onClick = onStopDex)
        }
        notices.forEach { HomeNotice(it, palette) }
        features.chunked(2).forEachIndexed { row, pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEachIndexed { column, feature ->
                    PixFeatureTile(
                        feature.icon, feature.title, feature.status, row * 2 + column, palette, Modifier.weight(1f), feature.onClick
                    )
                }
            }
        }
        if (pinnedApps.isNotEmpty()) PinnedApps(pinnedApps, palette, onLaunchApp)
    }
}

@Composable
private fun HomeNotice(notice: PixHomeNotice, palette: AppllamaPalette) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(palette.softAccent)
            .clickable(onClick = notice.onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            notice.text,
            fontSize = 14.sp,
            color = palette.softAccentInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(notice.action, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.softAccentInk)
    }
}

@Composable
private fun PinnedApps(apps: List<AppItem>, palette: AppllamaPalette, onLaunchApp: (AppItem) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(palette.lensCard).padding(14.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        apps.take(PINNED_SLOTS).forEach { app ->
            val image = app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
            Box(Modifier.size(50.dp).clip(RoundedCornerShape(15.dp)).clickable { onLaunchApp(app) }) {
                image?.let { Image(it, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
        }
        repeat((PINNED_SLOTS - apps.size).coerceAtLeast(0)) { Spacer(Modifier.size(50.dp)) }
    }
}
