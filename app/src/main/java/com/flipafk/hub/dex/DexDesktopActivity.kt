package com.flipafk.hub.dex

import android.content.Context
import android.content.pm.ActivityInfo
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
import androidx.compose.runtime.mutableIntStateOf
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.DisplayProfile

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

        enableEdgeToEdge()
        enterImmersiveDesktopMode()

        setContent {
            val dispId = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.displayId else null
            }.getOrNull() ?: Display.DEFAULT_DISPLAY
            val refreshTick = wallpaperRefreshTick.intValue

            MaterialTheme(colorScheme = darkColorScheme()) {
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

    override fun onResume() {
        super.onResume()
        activeDisplayId = safeDisplayId()
    }

    override fun onDestroy() {
        if (activeDisplayId == safeDisplayId()) {
            activeDisplayId = null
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
