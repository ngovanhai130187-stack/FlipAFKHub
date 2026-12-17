package com.flipafk.hub

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.CoverAppLauncher
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.dex.DexExternalPresentation
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DexCustomization
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.ui.pixdesk.PixdeskApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private lateinit var displayManager: DisplayManager
    private val displayProfileState = mutableStateOf<DisplayProfile?>(null)
    private var dexPresentation: DexExternalPresentation? = null
    private var launchedDexDisplayId: Int? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshDisplayAndExternalDex()
        override fun onDisplayRemoved(displayId: Int) = refreshDisplayAndExternalDex()
        override fun onDisplayChanged(displayId: Int) = refreshDisplayAndExternalDex()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager

        refreshDisplayAndExternalDex()
        requestNotificationPermissionIfNeeded()

        lifecycleScope.launch {
            AfkForegroundService.state.collect { state ->
                applyWindowAfkFlags(
                    keepScreenOn = state.isRunning && !state.isPaused && state.keepScreenOn,
                    dimLevel = if (state.isRunning && !state.isPaused) state.dimLevel else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                )
            }
        }

        setContent {
            val afkState by AfkForegroundService.state.collectAsState()
            val profile = displayProfileState.value ?: DisplayProfile.from(this, resources.configuration)

            MaterialTheme(colorScheme = lightColorScheme()) {
                PixdeskApp(
                    displayProfile = profile,
                    afkState = afkState,
                    appRepository = appRepository,
                    quickActions = quickActions,
                    onStartAfk = { sendServiceAction(AfkForegroundService.ACTION_START) },
                    onTogglePauseAfk = { sendServiceAction(AfkForegroundService.ACTION_TOGGLE_PAUSE) },
                    onStopAfk = { sendServiceAction(AfkForegroundService.ACTION_STOP) },
                    onSetWindowBrightness = { frac -> setWindowBrightness(frac) },
                    onLaunchDexDesktop = { targetId ->
                        dismissExternalPresentation()
                        CoverAppLauncher.launchDexDesktopOnDisplay(this, targetId)
                    },
                    onSyncExternalDex = { dexConfig, batteryPct, tempC, apps ->
                        dexPresentation?.updateVisuals(dexConfig, batteryPct, tempC, apps)
                    },
                    onExternalCursorMove = { x, y ->
                        dexPresentation?.updateCursorPosition(x, y)
                    },
                    onExternalCursorClick = {
                        dexPresentation?.performCursorClick()
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        displayManager.registerDisplayListener(displayListener, null)
        refreshDisplayAndExternalDex()
    }

    override fun onStop() {
        displayManager.unregisterDisplayListener(displayListener)
        dismissExternalPresentation()
        super.onStop()
    }

    override fun onDestroy() {
        dismissExternalPresentation()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        displayProfileState.value = DisplayProfile.from(this, newConfig)
    }

    /**
     * Khi cắm màn hình rời (Dell/HDMI/USB-C/TV):
     * 1. Ưu tiên khởi chạy DexDesktopActivity (Activity máy tính PC thực thụ khớp Ảnh 1) lên màn hình rời
     *    để MỌI ứng dụng (Chrome, YouTube, Zalo, CH Play...) mở được ĐÈ LÊN TRÊN giống Samsung DeX!
     * 2. CHỈ dùng DexExternalPresentation làm phương án dự phòng nếu thiết bị không cho mở Activity lên màn rời.
     */
    private fun refreshDisplayAndExternalDex() {
        val profile = DisplayProfile.from(this, resources.configuration)
        displayProfileState.value = profile

        val settings = appRepository.loadPixdeskSettings()
        val extId = profile.externalDisplayId

        if (profile.hasExternalDexDisplay && extId != null && extId != Display.DEFAULT_DISPLAY && extId != profile.displayId) {
            if (settings.autoStartDesktopOnPlug && launchedDexDisplayId != extId) {
                dismissExternalPresentation()
                val activityStarted = CoverAppLauncher.launchDexDesktopOnDisplay(this, extId)
                if (activityStarted) {
                    launchedDexDisplayId = extId
                } else {
                    val extDisplay = displayManager.getDisplay(extId)
                    if (extDisplay != null && dexPresentation == null) {
                        runCatching {
                            dexPresentation = DexExternalPresentation(this, extDisplay).apply { show() }
                        }
                    }
                }
            }
        } else {
            launchedDexDisplayId = null
            dismissExternalPresentation()
        }
    }

    private fun dismissExternalPresentation() {
        runCatching { dexPresentation?.dismiss() }
        dexPresentation = null
    }

    private fun applyWindowAfkFlags(keepScreenOn: Boolean, dimLevel: Float) {
        if (keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val lp = window.attributes
        if (lp.screenBrightness != dimLevel) {
            lp.screenBrightness = dimLevel
            window.attributes = lp
        }
    }

    private fun setWindowBrightness(fraction: Float) {
        val lp = window.attributes
        lp.screenBrightness = fraction.coerceIn(0.02f, 1.0f)
        window.attributes = lp
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, AfkForegroundService::class.java).setAction(action)
        if (action == AfkForegroundService.ACTION_START && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(this, intent)
        } else {
            startService(intent)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
