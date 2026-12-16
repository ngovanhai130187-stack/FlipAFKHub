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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.dex.DexExternalPresentation
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.DexCustomization
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.model.ThemeConfig
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.ui.FlipHubApp
import com.flipafk.hub.ui.theme.FlipTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private lateinit var displayManager: DisplayManager
    private val displayProfileState = mutableStateOf<DisplayProfile?>(null)
    private val themeConfigState = mutableStateOf(ThemeConfig())
    private var dexPresentation: DexExternalPresentation? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshDisplayAndPresentation()
        override fun onDisplayRemoved(displayId: Int) = refreshDisplayAndPresentation()
        override fun onDisplayChanged(displayId: Int) = refreshDisplayAndPresentation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        themeConfigState.value = appRepository.loadThemeConfig()

        refreshDisplayAndPresentation()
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
            val themeConfig = themeConfigState.value

            FlipTheme(
                themeConfig = themeConfig,
                forceAmoledEco = afkState.isRunning && afkState.ecoSmoothMode
            ) {
                FlipHubApp(
                    displayProfile = profile,
                    afkState = afkState,
                    themeConfig = themeConfig,
                    onUpdateThemeConfig = { updated ->
                        themeConfigState.value = updated
                        appRepository.saveThemeConfig(updated)
                    },
                    appRepository = appRepository,
                    quickActions = quickActions,
                    onStartAfk = { sendServiceAction(AfkForegroundService.ACTION_START) },
                    onTogglePauseAfk = { sendServiceAction(AfkForegroundService.ACTION_TOGGLE_PAUSE) },
                    onStopAfk = { sendServiceAction(AfkForegroundService.ACTION_STOP) },
                    onToggleWakeLock = { enabled ->
                        val i = Intent(this, AfkForegroundService::class.java).apply {
                            action = AfkForegroundService.ACTION_UPDATE_CONFIG
                            putExtra(AfkForegroundService.EXTRA_WAKELOCK, enabled)
                        }
                        startService(i)
                    },
                    onWindowBrightnessStep = { delta -> adjustWindowBrightness(delta) },
                    onSyncExternalDex = { dexConfig, batteryPct, tempC, afkText, pinned ->
                        syncPresentationVisuals(dexConfig, batteryPct, tempC, afkText, pinned)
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
        refreshDisplayAndPresentation()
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

    private fun refreshDisplayAndPresentation() {
        val profile = DisplayProfile.from(this, resources.configuration)
        displayProfileState.value = profile

        val extId = profile.externalDisplayId
        if (extId != null && extId != Display.DEFAULT_DISPLAY && extId != profile.displayId) {
            val extDisplay = displayManager.getDisplay(extId)
            if (extDisplay != null && dexPresentation == null) {
                runCatching {
                    dexPresentation = DexExternalPresentation(this, extDisplay).apply { show() }
                }
            }
        } else {
            dismissExternalPresentation()
        }
    }

    private fun syncPresentationVisuals(
        dexConfig: DexCustomization,
        batteryPct: Int,
        tempC: Float,
        afkText: String,
        pinned: List<AppItem>
    ) {
        dexPresentation?.updateVisuals(dexConfig, batteryPct, tempC, afkText, pinned)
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

    private fun adjustWindowBrightness(delta: Float) {
        val lp = window.attributes
        val current = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
        lp.screenBrightness = (current + delta).coerceIn(0.01f, 1.0f)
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
