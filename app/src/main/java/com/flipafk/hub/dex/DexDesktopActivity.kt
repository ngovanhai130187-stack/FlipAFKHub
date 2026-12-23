package com.flipafk.hub.dex

import android.content.Context
import android.content.Intent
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
import kotlinx.coroutines.delay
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

    override fun onResume() {
        super.onResume()
        val dispId = safeDisplayId()
        activeDisplayId = dispId
        if (dispId != Display.DEFAULT_DISPLAY) {
            CoverAppLauncher.registerExternalDesktopActivity(this, dispId)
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
    val desktopCtx = androidx.compose.ui.platform.LocalContext.current
    var shortcutApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activePlacement by remember { mutableStateOf(CoverWorkspaceService.activeDexPlacement) }
    var rememberedCount by remember(refreshTick) { mutableIntStateOf(DexWindowMemory.rememberedCount(desktopCtx)) }

    LaunchedEffect(appRepository, refreshTick) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { appRepository.loadInstalledApps() }.getOrDefault(emptyList())
        }
        val pinned = loaded.filter { it.isPinned }
        val defaults = listOf(
            "com.android.chrome", "com.google.android.youtube", "com.sec.android.app.myfiles",
            "com.sec.android.gallery3d", "com.android.settings", "com.zing.zalo"
        ).mapNotNull { pkg -> loaded.firstOrNull { it.packageName == pkg } }
        shortcutApps = (pinned + defaults + loaded).distinctBy { it.packageName }.take(12)
    }

    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    val timeStr = remember(nowMs) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMs)) }
    val dateStr = remember(nowMs) { SimpleDateFormat("EEEE, dd/MM/yyyy", Locale("vi", "VN")).format(Date(nowMs)) }

    PixdeskBackdrop(
        preset = settings.wallpaperPreset,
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
                        listOf(Color(0x28040814), Color(0x18040814), Color(0x44040814))
                    )
                )
                .padding(
                    start = 28.dp + overscanDpX,
                    top = 28.dp + overscanDpY,
                    end = 28.dp + overscanDpX,
                    bottom = 68.dp + overscanDpY
                )
        ) {
            // Lưới shortcut ứng dụng góc trái chuẩn Desktop PC (nhấp chuột trái để mở ngay lên màn rời!)
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .width(210.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(shortcutApps, key = { "desk_${it.packageName}" }) { app ->
                    val bmp = remember(app.packageName, app.iconImageBitmap, app.iconBitmap) {
                        app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
                    }
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onLaunchApp(app) }
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = app.label,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                            )
                        }
                        Text(
                            text = app.label,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            style = TextStyle(
                                shadow = Shadow(Color(0xCC000000), Offset(0f, 1.5f), 4f)
                            )
                        )
                    }
                }
            }

            // Đồng hồ & trạng thái One UI 9 DeX góc trên phải (tối giản, không che cửa sổ app)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0x4A0B1120))
                    .border(0.8.dp, Color(0x33FFFFFF), RoundedCornerShape(22.dp))
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = timeStr,
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Light,
                    color = Color.White,
                    letterSpacing = 1.sp
                )
                Text(
                    text = dateStr.replaceFirstChar { it.uppercase() },
                    fontSize = 13.sp,
                    color = Color(0xFFDCE7F9)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (extSnap.activeDisplay.isConnected) extSnap.activeDisplay.statusBadgeText() else "Open Android DeX · Display #$targetDisplayId",
                    fontSize = 11.sp,
                    color = Color(0xFF7DD3FC),
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(10.dp))
                // Bộ chọn chế độ cửa sổ mặc định kiểu Open Android DeX (Cửa sổ nổi + Nhớ vị trí / Chia đôi / Toàn màn)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        DexWindowPlacement.FLOATING to "Cửa sổ",
                        DexWindowPlacement.LEFT_HALF to "Trái 50%",
                        DexWindowPlacement.RIGHT_HALF to "Phải 50%",
                        DexWindowPlacement.FULLSCREEN to "Toàn màn"
                    ).forEach { (mode, lbl) ->
                        val selected = activePlacement == mode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color(0xFF2563EB) else Color(0x441E293B))
                                .border(0.8.dp, if (selected) Color(0xFF93C5FD) else Color(0x33FFFFFF), RoundedCornerShape(10.dp))
                                .clickable {
                                    activePlacement = mode
                                    CoverWorkspaceService.activeDexPlacement = mode
                                }
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = lbl,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }
                if (rememberedCount > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Đã nhớ vị trí $rememberedCount cửa sổ · Bấm để đặt lại",
                        fontSize = 10.sp,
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
