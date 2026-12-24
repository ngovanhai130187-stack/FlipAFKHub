package com.flipafk.hub.dex

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.ui.pixdesk.PixdeskBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Activity lớp đáy Desktop chuẩn Samsung DeX (`CATEGORY_SECONDARY_HOME`) chạy trực tiếp trên Màn hình rời (HDMI / USB-C / DELL E2314H):
 * - KHÔNG dùng Presentation toàn màn hình che khuất app khác!
 * - Khi người dùng mở bất kỳ ứng dụng Android bên thứ 3 nào lên màn hình rời, Activity của ứng dụng đó hiển thị TỰ DO PHÍA TRÊN lớp đáy này.
 * - Thanh Taskbar, Popup App Drawer (với 4 chế độ cửa sổ) và Con trỏ chuột được CoverWorkspaceService duy trì nổi nhẹ ở lớp trên cùng (`FLAG_NOT_FOCUSABLE`).
 */
class DexDesktopActivity : ComponentActivity() {

    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private val wallpaperRefreshTick = mutableIntStateOf(0)

    private val wallpaperPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val current = appRepository.loadPixdeskSettings()
            appRepository.savePixdeskSettings(current.copy(customWallpaperUri = uri.toString()))
            wallpaperRefreshTick.intValue++
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)

        // Bảo đảm One UI 9 DeX CHỈ chạy độc lập trên màn hình rời (không chạy ngược trên màn hình điện thoại hay màn ngoài Flex!)
        val currentDisplayId = safeDisplayId()
        val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val curDisp = dm?.getDisplay(currentDisplayId)
        if (currentDisplayId == Display.DEFAULT_DISPLAY || (curDisp != null && DisplayProfile.isBuiltInCoverDisplay(curDisp))) {
            finish()
            return
        }
        CoverAppLauncher.registerExternalDesktopActivity(this, currentDisplayId)

        runCatching { enableEdgeToEdge() }
        runCatching { enterImmersiveDesktopMode() }
        handleTrampolineLaunchIntentIfPresent(intent, currentDisplayId)

        setContent {
            val dispId = safeDisplayId()
            val refreshTick = wallpaperRefreshTick.intValue
            val hasOverlayPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || Settings.canDrawOverlays(this)

            MaterialTheme(colorScheme = darkColorScheme()) {
                if (hasOverlayPermission) {
                    // Kiến trúc V1.2.0: Lớp đáy hình nền + đồng hồ + shortcut gọn sạch (Taskbar & App Drawer nổi qua WindowManager)
                    DexSecondaryHomeBackdrop(
                        targetDisplayId = dispId,
                        appRepository = appRepository,
                        refreshTick = refreshTick,
                        onLaunchApp = { app ->
                            val placement = CoverWorkspaceService.activeDexPlacement
                            CoverAppLauncher.launchAppOnExternalDisplay(
                                context = this,
                                packageName = app.packageName,
                                externalDisplayId = dispId,
                                placement = placement,
                                activityName = app.activityName
                            ) { res ->
                                if (res.launched && res.landedOnTargetDisplay) {
                                    CoverSessionStore.recordSession(
                                        WindowSessionCard(app.packageName, app.label, "Độc lập trên DeX")
                                    )
                                    CoverWorkspaceService.refreshDexTaskbar()
                                }
                            }
                        }
                    )
                } else {
                    // Chưa cấp quyền Overlay -> dự phòng hiển thị giao diện Compose đầy đủ ngay trong Activity
                    DexDesktopScreen(
                        targetDisplayId = dispId,
                        appRepository = appRepository,
                        quickActions = quickActions,
                        isRunningInPresentation = false,
                        externalRefreshTick = refreshTick,
                        onPickWallpaper = { wallpaperPickerLauncher.launch("image/*") },
                        onExitDesktop = { finish() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val dispId = safeDisplayId()
        if (dispId != Display.DEFAULT_DISPLAY) {
            handleTrampolineLaunchIntentIfPresent(intent, dispId)
        }
    }

    /**
     * Trampoline chuẩn Open Android DeX: khi người dùng mở ứng dụng từ điện thoại hoặc Taskbar mà firmware chặn
     * cross-display `launchDisplayId`, `DexDesktopActivity` (đang sống ngay trên màn rời!) sẽ tự khởi chạy ứng dụng con
     * trực tiếp trên chính màn hình rời mà KHÔNG cần ADB và KHÔNG phản chiếu về điện thoại!
     */
    private fun handleTrampolineLaunchIntentIfPresent(incoming: Intent?, externalDisplayId: Int) {
        val pkg = incoming?.getStringExtra(EXTRA_TRAMPOLINE_PKG)?.takeIf { it.isNotBlank() } ?: return
        val actName = incoming.getStringExtra(EXTRA_TRAMPOLINE_ACTIVITY)
        val placementName = incoming.getStringExtra(EXTRA_TRAMPOLINE_PLACEMENT)
        incoming.removeExtra(EXTRA_TRAMPOLINE_PKG)
        incoming.removeExtra(EXTRA_TRAMPOLINE_ACTIVITY)
        incoming.removeExtra(EXTRA_TRAMPOLINE_PLACEMENT)

        val placement = runCatching {
            if (!placementName.isNullOrBlank()) DexWindowPlacement.valueOf(placementName)
            else CoverWorkspaceService.activeDexPlacement
        }.getOrDefault(CoverWorkspaceService.activeDexPlacement)

        window.decorView.post {
            val launchIntent = packageManager.getLaunchIntentForPackage(pkg)?.apply {
                flags = if (placement == DexWindowPlacement.FULLSCREEN) {
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                } else {
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                }
            } ?: return@post
            val freeform = placement != DexWindowPlacement.FULLSCREEN
            val optsWithDisp = CoverAppLauncher.buildDesktopOptions(externalDisplayId, null, freeform).toBundle()
            val optsNoDisp = CoverAppLauncher.buildDesktopOptions(null, null, freeform).toBundle()
            val launched = runCatching { super.startActivity(launchIntent, optsWithDisp); true }.getOrDefault(false) ||
                runCatching { super.startActivity(launchIntent, optsNoDisp); true }.getOrDefault(false)
            if (launched) {
                val label = runCatching {
                    val ai = packageManager.getApplicationInfo(pkg, 0)
                    packageManager.getApplicationLabel(ai).toString()
                }.getOrDefault(pkg.substringAfterLast('.'))
                CoverSessionStore.recordSession(WindowSessionCard(pkg, label, "Độc lập trên DeX"))
                CoverWorkspaceService.refreshDexTaskbar()
            } else if (!actName.isNullOrBlank() && com.flipafk.hub.data.WirelessAdbEngine.isConnected()) {
                com.flipafk.hub.data.WirelessAdbEngine.launchAppOnExternalDisplayAsync(
                    packageName = pkg,
                    activityName = actName,
                    displayId = externalDisplayId,
                    freeform = freeform
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val dispId = safeDisplayId()
        activeDisplayId = dispId
        if (dispId != Display.DEFAULT_DISPLAY) {
            CoverAppLauncher.registerExternalDesktopActivity(this, dispId)
            CoverWorkspaceService.notifyDesktopActivityResumed(dispId)
        }
        // Đảm bảo Taskbar nổi + PopupHost + Con trỏ luôn sẵn sàng trên màn hình rời khi quay về Desktop!
        if (dispId != Display.DEFAULT_DISPLAY &&
            !CoverWorkspaceService.isSystemTaskbarActive &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || Settings.canDrawOverlays(this))
        ) {
            runCatching { CoverWorkspaceService.ensureDexOverlaysActive(this, dispId) }
        }
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        try {
            super.startActivity(intent, options)
        } catch (e: SecurityException) {
            val refusedByDisplay = e.message?.contains("launchDisplayId", ignoreCase = true) == true
            if (!refusedByDisplay) throw e
            val dispId = safeDisplayId()
            val pkg = intent.component?.packageName ?: intent.`package`
            val cls = intent.component?.className
            // Cơ chế Open Android DeX (LauncherActivity.java:1030):
            // 1. Nếu có ADB -> đẩy qua uid 2000 & kéo task về màn rời.
            if (!pkg.isNullOrBlank() && dispId != Display.DEFAULT_DISPLAY && com.flipafk.hub.data.WirelessAdbEngine.isConnected()) {
                com.flipafk.hub.data.WirelessAdbEngine.launchAppOnExternalDisplayAsync(
                    packageName = pkg,
                    activityName = cls,
                    displayId = dispId,
                    freeform = CoverWorkspaceService.activeDexPlacement != DexWindowPlacement.FULLSCREEN
                )
                return
            }
            // 2. Bỏ `launchDisplayId` khỏi options khi gọi trực tiếp từ DexDesktopActivity trên màn rời!
            val withoutDisplayOpts = CoverAppLauncher.buildDesktopOptions(
                displayId = null,
                bounds = null,
                freeform = CoverWorkspaceService.activeDexPlacement != DexWindowPlacement.FULLSCREEN
            ).toBundle()
            runCatching { super.startActivity(intent, withoutDisplayOpts) }
                .onFailure { throw e }
        }
    }

    override fun onDestroy() {
        if (activeDisplayId == safeDisplayId()) {
            activeDisplayId = null
            CoverAppLauncher.registerExternalDesktopActivity(null, Display.INVALID_DISPLAY)
        }
        super.onDestroy()
    }

    private fun safeDisplayId(): Int = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.displayId else null
    }.getOrNull() ?: Display.DEFAULT_DISPLAY

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveDesktopMode()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enterImmersiveDesktopMode()
    }

    @Suppress("DEPRECATION")
    private fun enterImmersiveDesktopMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }

    companion object {
        const val EXTRA_TRAMPOLINE_PKG = "extra_trampoline_pkg"
        const val EXTRA_TRAMPOLINE_ACTIVITY = "extra_trampoline_activity"
        const val EXTRA_TRAMPOLINE_PLACEMENT = "extra_trampoline_placement"

        @Volatile
        var activeDisplayId: Int? = null
    }
}

@Composable
private fun DexSecondaryHomeBackdrop(
    targetDisplayId: Int,
    appRepository: AppRepository,
    refreshTick: Int,
    onLaunchApp: (AppItem) -> Unit
) {
    val settings by AppRepository.settingsFlow.collectAsState()
    val extSnap by ExternalDisplayManager.state.collectAsState()
    val compatRev by DexAppCompatibilityFilter.revisionFlow.collectAsState()
    val desktopCtx = androidx.compose.ui.platform.LocalContext.current
    var shortcutApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activePlacement by remember { mutableStateOf(CoverWorkspaceService.activeDexPlacement) }
    var rememberedCount by remember(refreshTick) { mutableIntStateOf(DexWindowMemory.rememberedCount(desktopCtx)) }

    // CHỈ hiển thị các ứng dụng chạy 100% độc lập trên màn hình rời DeX (tự lọc & bỏ các app bị hạn chế!)
    LaunchedEffect(appRepository, refreshTick, compatRev, targetDisplayId, settings.hiddenPackages) {
        val loaded = withContext(Dispatchers.IO) {
            val raw = runCatching { appRepository.loadInstalledApps() }.getOrDefault(emptyList())
            DexAppCompatibilityFilter.filterAppsForExternalDex(
                context = desktopCtx,
                apps = raw,
                externalDisplayId = targetDisplayId,
                hiddenPackages = settings.hiddenPackages
            )
        }
        val pinned = loaded.filter { it.isPinned }
        val defaults = listOf(
            "com.android.chrome", "com.google.android.youtube", "com.sec.android.app.myfiles",
            "com.sec.android.gallery3d", "com.android.settings", "com.zing.zalo",
            "com.facebook.katana", "com.samsung.android.app.notes", "com.google.android.apps.maps"
        ).mapNotNull { pkg -> loaded.firstOrNull { it.packageName == pkg } }
        shortcutApps = (pinned + defaults + loaded).distinctBy { it.packageName }.take(15)
    }

    // Đồng hồ cập nhật theo sự kiện hệ thống ACTION_TIME_TICK (0 vòng lặp while(true) -> mát máy tuyệt đối!)
    DisposableEffect(desktopCtx) {
        nowMs = System.currentTimeMillis()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                nowMs = System.currentTimeMillis()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                desktopCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                desktopCtx.registerReceiver(receiver, filter)
            }
        }
        onDispose {
            runCatching { desktopCtx.unregisterReceiver(receiver) }
        }
    }

    val timeStr = remember(nowMs) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs)) }
    val dateStr = remember(nowMs) { SimpleDateFormat("EEEE, dd/MM/yyyy", Locale("vi", "VN")).format(Date(nowMs)) }

    val effectiveDexPreset = remember(settings.wallpaperPreset) {
        when (settings.wallpaperPreset) {
            com.flipafk.hub.model.PixdeskWallpaperPreset.APPLLAMA_OBSIDIAN,
            com.flipafk.hub.model.PixdeskWallpaperPreset.AMOLED_PURE -> com.flipafk.hub.model.PixdeskWallpaperPreset.S24_OCEAN_GLASS
            else -> settings.wallpaperPreset
        }
    }

    PixdeskBackdrop(
        preset = effectiveDexPreset,
        customWallpaperUri = settings.customWallpaperUri,
        appRepository = appRepository,
        uiStyle = settings.uiStyle
    ) {
        val overscanDpX = (extSnap.profile.overscanPercent * 6).dp
        val overscanDpY = (extSnap.profile.overscanPercent * 4).dp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0x141E40AF), Color(0x0A2563EB), Color(0x28172554))
                    )
                )
                .padding(
                    start = 32.dp + overscanDpX,
                    top = 32.dp + overscanDpY,
                    end = 32.dp + overscanDpX,
                    bottom = 82.dp + overscanDpY
                )
        ) {
            // Lưới shortcut ứng dụng góc trái chuẩn One UI 9 DeX — Icon TO RÕ 64dp trong khung kính lỏng!
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .width(380.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(shortcutApps, key = { "desk_${it.packageName}" }) { app ->
                    val bmp = remember(app.packageName, app.iconImageBitmap, app.iconBitmap) {
                        app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                    }
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color(0x38153363))
                            .border(0.9.dp, Color(0x4D93C5FD), RoundedCornerShape(22.dp))
                            .clickable { onLaunchApp(app) }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(66.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0x36FFFFFF))
                                .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(20.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = app.label,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(58.dp).clip(RoundedCornerShape(16.dp))
                                )
                            }
                        }
                        Text(
                            text = app.label,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            lineHeight = 16.sp,
                            style = TextStyle(
                                shadow = Shadow(Color(0xE6000000), Offset(0f, 1.5f), 5f)
                            )
                        )
                    }
                }
            }

            // Thẻ đồng hồ & bảng điều khiển One UI 9 Liquid Glass góc trên phải
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clip(RoundedCornerShape(28.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xCC183A6E), Color(0xDE10284F))
                        )
                    )
                    .border(
                        1.2.dp,
                        Brush.verticalGradient(listOf(Color(0x88BAE6FD), Color(0x33FFFFFF))),
                        RoundedCornerShape(28.dp)
                    )
                    .padding(horizontal = 26.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = "SAMSUNG DeX · S24 ULTRA",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF7DD3FC),
                    letterSpacing = 1.6.sp
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = timeStr,
                    fontSize = 52.sp,
                    fontWeight = FontWeight.Light,
                    color = Color.White,
                    letterSpacing = 1.2.sp
                )
                Text(
                    text = dateStr.replaceFirstChar { it.uppercase() },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFFE2E8F0)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (extSnap.activeDisplay.isConnected) extSnap.activeDisplay.statusBadgeText() else "One UI 9 DeX · Display #$targetDisplayId",
                    fontSize = 11.5.sp,
                    color = Color(0xFF93C5FD),
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(12.dp))
                // Bộ chọn chế độ cửa sổ chuẩn One UI 9 Liquid Glass (Cửa sổ nổi + Nhớ vị trí / Chia đôi / Toàn màn)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(
                        DexWindowPlacement.FLOATING to "Cửa sổ",
                        DexWindowPlacement.LEFT_HALF to "Trái 50%",
                        DexWindowPlacement.RIGHT_HALF to "Phải 50%",
                        DexWindowPlacement.FULLSCREEN to "Toàn màn"
                    ).forEach { (mode, lbl) ->
                        val selected = activePlacement == mode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (selected) Brush.horizontalGradient(listOf(Color(0xFF2563EB), Color(0xFF0EA5E9)))
                                    else Brush.horizontalGradient(listOf(Color(0x4D1E293B), Color(0x4D1E293B)))
                                )
                                .border(1.dp, if (selected) Color(0xAA93C5FD) else Color(0x38FFFFFF), RoundedCornerShape(14.dp))
                                .clickable {
                                    activePlacement = mode
                                    CoverWorkspaceService.activeDexPlacement = mode
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = lbl,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                // Lối tắt nhanh Samsung S24 Ultra ngay trên Desktop (Ứng dụng · Tìm kiếm · Alily AI · Bảng nhanh)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "⊞ Ứng dụng" to { CoverWorkspaceService.activeDexPresentation?.toggleStartMenuFromTouchpad() },
                        "🛍 Kho CH Play" to { CoverWorkspaceService.activeDexPresentation?.openPlayStoreFromRemote() },
                        "🔍 Tìm" to { CoverWorkspaceService.activeDexPresentation?.toggleSearchFromTouchpad() },
                        "✦ Alily AI" to { CoverWorkspaceService.activeDexPresentation?.openAlilyAiFromRemote() },
                        "⚙ Nhanh" to { CoverWorkspaceService.activeDexPresentation?.toggleQuickPanelFromTouchpad() }
                    ).forEach { (title, action) ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x3DFFFFFF))
                                .border(0.9.dp, Color(0x4DFFFFFF), RoundedCornerShape(14.dp))
                                .clickable { action() }
                                .padding(horizontal = 11.dp, vertical = 6.dp)
                        ) {
                            Text(title, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
                if (rememberedCount > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Đã nhớ vị trí $rememberedCount cửa sổ · Bấm để đặt lại",
                        fontSize = 10.5.sp,
                        color = Color(0xFFCBD5E1),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                DexWindowMemory.forgetAll(desktopCtx)
                                rememberedCount = 0
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}
