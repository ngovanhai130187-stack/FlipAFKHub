package com.flipafk.hub.cover

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.OrientationEventListener
import android.view.Surface
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import com.flipafk.hub.MainActivity
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.ui.cover.CoverWorkspaceScreen

/**
 * Activity chuyên biệt chạy mặc định thay thế Good Lock trên Màn hình ngoài Flex Window (720×748):
 * - Hỗ trợ xoay 4 chiều thực thụ (FULL_SENSOR + OrientationEventListener + fallback Compose rotation khi One UI khoá hướng màn ngoài)
 * - Mở thẳng lưới ứng dụng ngay khi gập Z Flip 5!
 */
class CoverActivity : ComponentActivity() {

    private lateinit var appRepository: AppRepository
    private lateinit var quickActions: QuickActionsController
    private lateinit var displayManager: DisplayManager
    private val displayProfileState = mutableStateOf<DisplayProfile?>(null)
    private val fallbackRotationState = mutableIntStateOf(0)

    private var autoRotateSensorEnabled = true
    private var manualRotationDeg = 0
    private var lastSensorDeg = 0
    private var orientationListener: OrientationEventListener? = null

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshProfile()
        override fun onDisplayRemoved(displayId: Int) = refreshProfile()
        override fun onDisplayChanged(displayId: Int) = refreshProfile()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySmoothFadeTransition(open = true)
        enableEdgeToEdge()

        appRepository = AppRepository(applicationContext)
        quickActions = QuickActionsController(applicationContext)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        refreshProfile()

        val initialSettings = appRepository.loadPixdeskSettings()
        applyCoverOrientationPolicy(initialSettings.coverAutoRotateEnabled, initialSettings.coverRotationDegrees)
        setupSensorRotationListener()

        setContent {
            val profile = displayProfileState.value ?: DisplayProfile.from(this, resources.configuration)
            val fallbackDeg = fallbackRotationState.intValue

            MaterialTheme(colorScheme = lightColorScheme()) {
                CoverWorkspaceScreen(
                    displayProfile = profile,
                    runningViaPresentation = false,
                    appRepository = appRepository,
                    quickActions = quickActions,
                    fallbackRotationDegrees = fallbackDeg,
                    onCoverRotationChanged = { autoSensor, deg ->
                        applyCoverOrientationPolicy(autoSensor, deg)
                    },
                    onExpandToInnerScreen = { expandToInnerScreen() },
                    onKeepOnCoverScreen = { routeToCoverIfAvailable(profile) },
                    onLaunchExternalDex = {
                        val extId = profile.externalDisplayId
                        if (extId != null && extId != Display.DEFAULT_DISPLAY) {
                            val svcIntent = Intent(this, CoverWorkspaceService::class.java)
                                .setAction(CoverWorkspaceService.ACTION_SHOW_DEX_PRESENTATION)
                            runCatching {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svcIntent) else startService(svcIntent)
                            }
                            Toast.makeText(this, "Đang xuất DeX lên màn hình rời #$extId", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "DeX chỉ chạy khi kết nối màn hình rời hoặc chiếu TV — đang mở Smart View", Toast.LENGTH_LONG).show()
                            quickActions.openTvMirrorOrSmartView()
                        }
                    },
                    onCloseCoverMode = { finish() }
                )
            }
        }
    }

    private fun setupSensorRotationListener() {
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (!autoRotateSensorEnabled || orientation == ORIENTATION_UNKNOWN) return
                val snapped = when {
                    orientation >= 330 || orientation <= 30 -> 0
                    orientation in 60..120 -> 270
                    orientation in 150..210 -> 180
                    orientation in 240..300 -> 90
                    else -> lastSensorDeg
                }
                if (snapped != lastSensorDeg) {
                    lastSensorDeg = snapped
                    updateEffectiveFallbackRotation(snapped)
                }
            }
        }
    }

    private fun applyCoverOrientationPolicy(autoSensor: Boolean, manualDeg: Int) {
        autoRotateSensorEnabled = autoSensor
        manualRotationDeg = ((manualDeg % 360) + 360) % 360

        requestedOrientation = if (autoSensor) {
            ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        } else {
            when (manualRotationDeg) {
                90 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }

        val desired = if (autoSensor) lastSensorDeg else manualRotationDeg
        updateEffectiveFallbackRotation(desired)
    }

    @Suppress("DEPRECATION")
    private fun updateEffectiveFallbackRotation(desiredDeg: Int) {
        val sysRot = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display?.rotation else windowManager.defaultDisplay?.rotation
        }.getOrNull() ?: Surface.ROTATION_0
        val sysDeg = when (sysRot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        // Tính góc xoay bù chính xác: nếu One UI đã tự xoay đúng góc mong muốn -> 0°, nếu One UI khoá hướng hoặc lệch góc -> bù chính xác!
        fallbackRotationState.intValue = ((desiredDeg - sysDeg) % 360 + 360) % 360
    }

    override fun onStart() {
        super.onStart()
        displayManager.registerDisplayListener(displayListener, null)
        orientationListener?.enable()
        refreshProfile()
        val latest = appRepository.loadPixdeskSettings()
        applyCoverOrientationPolicy(latest.coverAutoRotateEnabled, latest.coverRotationDegrees)
    }

    override fun onStop() {
        orientationListener?.disable()
        displayManager.unregisterDisplayListener(displayListener)
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        displayProfileState.value = DisplayProfile.from(this, newConfig)
        val desired = if (autoRotateSensorEnabled) lastSensorDeg else manualRotationDeg
        updateEffectiveFallbackRotation(desired)
    }

    override fun finish() {
        super.finish()
        applySmoothFadeTransition(open = false)
    }

    @Suppress("DEPRECATION")
    private fun applySmoothFadeTransition(open: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                if (open) OVERRIDE_TRANSITION_OPEN else OVERRIDE_TRANSITION_CLOSE,
                android.R.anim.fade_in,
                android.R.anim.fade_out
            )
        } else {
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    private fun refreshProfile() {
        displayProfileState.value = DisplayProfile.from(this, resources.configuration)
    }

    private fun expandToInnerScreen() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_FORCE_INNER, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = Display.DEFAULT_DISPLAY }
            runCatching { startActivity(intent, opts.toBundle()) }
        } else {
            runCatching { startActivity(intent) }
        }
    }

    private fun routeToCoverIfAvailable(profile: DisplayProfile) {
        val coverId = profile.coverDisplayId ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && coverId != profile.displayId) {
            val intent = Intent(this, CoverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = coverId }
            runCatching { startActivity(intent, opts.toBundle()) }
        }
    }
}
