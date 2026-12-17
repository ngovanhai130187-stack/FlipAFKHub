package com.flipafk.hub.dex

import android.app.Presentation
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.data.QuickActionsController

/**
 * Full Jetpack Compose Samsung DeX PC Desktop trên android.app.Presentation cho màn hình rời HDMI / USB-C / TV:
 * - Chạy ĐƯỢC NGAY trên Samsung Galaxy Z Flip 5 kể cả khi Samsung tắt DeX gốc (không cần root, không cần Force Desktop Mode!)
 * - Hiển thị ĐẦY ĐỦ 100% giao diện PC (hình nền, lối tắt Desktop, Dock nổi giữa, Menu Start toàn bộ app, Taskbar, Đồng hồ/Pin/Nhiệt độ)
 * - Tích hợp con trỏ Chuột Bay điều khiển trực tiếp từ điện thoại Z Flip 5
 * - Khi mở ứng dụng trên màn hình rời hoặc màn Mirror, tự ẩn thông minh để không che mất app đang chạy!
 */
class DexComposePresentation(
    private val hostContext: Context,
    private val externalDisplay: Display,
    private val appRepository: AppRepository,
    private val quickActions: QuickActionsController,
    private val useOverlayWindowType: Boolean = false,
    private val onAppLaunchedHidePresentation: () -> Unit = {},
    private val onExitDesktop: () -> Unit
) : Presentation(hostContext, externalDisplay),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    private var destroyed = false

    private val cursorNormX = mutableFloatStateOf(0.5f)
    private val cursorNormY = mutableFloatStateOf(0.5f)
    private val showVirtualCursor = mutableFloatStateOf(0f)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    override fun onCreate(savedInstanceState: Bundle?) {
        if (useOverlayWindowType && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Settings.canDrawOverlays(hostContext)) {
            window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        }
        super.onCreate(savedInstanceState)

        savedStateController.performAttach()
        savedStateController.performRestore(savedInstanceState)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        val composeView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(this@DexComposePresentation)
            setViewTreeViewModelStoreOwner(this@DexComposePresentation)
            setViewTreeSavedStateRegistryOwner(this@DexComposePresentation)
            setContent {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        DexDesktopScreen(
                            targetDisplayId = externalDisplay.displayId,
                            appRepository = appRepository,
                            quickActions = quickActions,
                            isRunningInPresentation = true,
                            onBeforeLaunchApp = onAppLaunchedHidePresentation,
                            onExitDesktop = onExitDesktop
                        )

                        // Lớp con trỏ chuột bay đồng bộ tức thì khi người dùng rê chuột từ màn hình Z Flip 5
                        if (showVirtualCursor.floatValue > 0f) {
                            val nx = cursorNormX.floatValue
                            val ny = cursorNormY.floatValue
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val x = nx * size.width
                                val y = ny * size.height
                                val arrow = Path().apply {
                                    moveTo(x, y)
                                    lineTo(x, y + 34f)
                                    lineTo(x + 10f, y + 25f)
                                    lineTo(x + 24f, y + 23f)
                                    close()
                                }
                                drawPath(arrow, color = Color.White)
                                drawPath(arrow, color = Color(0xFF0F172A), style = Stroke(width = 3f))
                            }
                        }
                    }
                }
            }
        }

        window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeViewModelStoreOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }

        setContentView(composeView)
    }

    fun updateCursorPosition(xNorm: Float, yNorm: Float) {
        cursorNormX.floatValue = xNorm.coerceIn(0f, 1f)
        cursorNormY.floatValue = yNorm.coerceIn(0f, 1f)
        showVirtualCursor.floatValue = 1f
    }

    override fun onStart() {
        super.onStart()
        if (!destroyed) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
    }

    override fun onStop() {
        if (!destroyed && lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        super.onStop()
    }

    override fun dismiss() {
        super.dismiss()
        if (!destroyed) {
            destroyed = true
            if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
            store.clear()
        }
    }
}
