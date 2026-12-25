package com.flipafk.hub.dex

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.DexWindowPlacement
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.dexb.DexbEngineManager
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.service.CoverWorkspaceService

/**
 * Desktop riêng của Pixdesk trên màn rời, dùng khi One UI không mở được Samsung DeX.
 * Bộ điều khiển UID 2000 mở Activity này trên màn ảo, nên nó và các app mở từ đây chạy độc lập với điện thoại.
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

            MaterialTheme(colorScheme = darkColorScheme()) {
                DexDesktopScreen(
                    targetDisplayId = dispId,
                    appRepository = appRepository,
                    quickActions = quickActions,
                    isRunningInPresentation = false,
                    externalRefreshTick = refreshTick,
                    onPickWallpaper = { wallpaperPickerLauncher.launch("image/*") },
                    onExitDesktop = {
                        val dexb = DexbEngineManager.get(applicationContext)
                        val output = dexb.uiState.value.sessionOutputId
                        if (output > 0) dexb.execute(output, open = false) { } else finish()
                    }
                )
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
