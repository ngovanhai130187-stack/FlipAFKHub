package com.flipafk.hub.dex

import android.app.Presentation
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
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
 * Full Jetpack Compose Samsung DeX PC Desktop trên màn hình rời HDMI / USB-C / TV (v11.0):
 * - Chạy trực tiếp giao diện PC DeX đầy đủ trên Z Flip 5 kể cả khi Samsung tắt DeX gốc
 * - Hỗ trợ điều khiển Chuột chuẩn PC (Click trái, Click đúp, Chuột phải mở menu ngữ cảnh, Cuộn 2 ngón, Kéo thả)
 *   bằng cách bơm MotionEvent chuẩn từng pixel trực tiếp vào ComposeView trên màn hình rời -> 100% chính xác!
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var rootComposeView: ComposeView? = null

    private val cursorNormX = mutableFloatStateOf(0.5f)
    private val cursorNormY = mutableFloatStateOf(0.5f)
    private val showVirtualCursor = mutableStateOf(true)
    private val clickPulseActive = mutableStateOf(false)

    private var isDragging = false
    private var dragDownTime = 0L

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

                        // Con trỏ chuột PC căn đỉnh mũi tên chính xác 100% tại (x, y)
                        if (showVirtualCursor.value) {
                            val nx = cursorNormX.floatValue
                            val ny = cursorNormY.floatValue
                            val pulse = clickPulseActive.value
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val x = nx * size.width
                                val y = ny * size.height
                                if (pulse) {
                                    drawCircle(
                                        color = Color(0xCC60A5FA),
                                        radius = 18f,
                                        center = Offset(x, y),
                                        style = Stroke(width = 3.5f)
                                    )
                                }
                                val arrow = Path().apply {
                                    moveTo(x, y)
                                    lineTo(x, y + 36f)
                                    lineTo(x + 10f, y + 27f)
                                    lineTo(x + 19f, y + 42f)
                                    lineTo(x + 24f, y + 39f)
                                    lineTo(x + 15f, y + 24f)
                                    lineTo(x + 29f, y + 24f)
                                    close()
                                }
                                drawPath(arrow, color = Color.White)
                                drawPath(arrow, color = Color(0xFF0F172A), style = Stroke(width = 2.8f))
                            }
                        }
                    }
                }
            }
        }
        rootComposeView = composeView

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
        showVirtualCursor.value = true
        if (isDragging) {
            dispatchMotion(MotionEvent.ACTION_MOVE, dragDownTime, SystemClock.uptimeMillis())
        }
    }

    fun dispatchLeftClick(): Boolean {
        if (!isShowing || rootComposeView == null) return false
        mainHandler.post {
            triggerPulse()
            val downTime = SystemClock.uptimeMillis()
            dispatchMotion(MotionEvent.ACTION_DOWN, downTime, downTime)
            mainHandler.postDelayed({
                dispatchMotion(MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis())
            }, 38L)
        }
        return true
    }

    fun dispatchDoubleClick(): Boolean {
        if (!isShowing || rootComposeView == null) return false
        dispatchLeftClick()
        mainHandler.postDelayed({ dispatchLeftClick() }, 105L)
        return true
    }

    fun dispatchRightClickContextMenu(): Boolean {
        if (!isShowing || rootComposeView == null) return false
        mainHandler.post {
            triggerPulse()
            val downTime = SystemClock.uptimeMillis()
            dispatchMotion(MotionEvent.ACTION_DOWN, downTime, downTime)
            mainHandler.postDelayed({
                dispatchMotion(MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis())
            }, 580L)
        }
        return true
    }

    fun dispatchScroll(deltaX: Float, deltaY: Float): Boolean {
        val v = rootComposeView ?: return false
        if (!isShowing || v.width <= 0 || v.height <= 0) return false
        mainHandler.post {
            val startX = (cursorNormX.floatValue * v.width).coerceIn(20f, (v.width - 20).toFloat())
            val startY = (cursorNormY.floatValue * v.height).coerceIn(20f, (v.height - 20).toFloat())
            val steps = 5
            val downTime = SystemClock.uptimeMillis()
            sendTouchPoint(v, MotionEvent.ACTION_DOWN, downTime, downTime, startX, startY)
            for (step in 1..steps) {
                val frac = step / steps.toFloat()
                val curX = (startX + deltaX * frac).coerceIn(8f, (v.width - 8).toFloat())
                val curY = (startY + deltaY * frac).coerceIn(8f, (v.height - 8).toFloat())
                mainHandler.postDelayed({
                    sendTouchPoint(v, MotionEvent.ACTION_MOVE, downTime, SystemClock.uptimeMillis(), curX, curY)
                }, step * 22L)
            }
            mainHandler.postDelayed({
                val endX = (startX + deltaX).coerceIn(8f, (v.width - 8).toFloat())
                val endY = (startY + deltaY).coerceIn(8f, (v.height - 8).toFloat())
                sendTouchPoint(v, MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis(), endX, endY)
            }, (steps + 1) * 22L)
        }
        return true
    }

    fun setDragHold(active: Boolean): Boolean {
        if (!isShowing || rootComposeView == null) return false
        mainHandler.post {
            if (active && !isDragging) {
                isDragging = true
                dragDownTime = SystemClock.uptimeMillis()
                dispatchMotion(MotionEvent.ACTION_DOWN, dragDownTime, dragDownTime)
            } else if (!active && isDragging) {
                isDragging = false
                dispatchMotion(MotionEvent.ACTION_UP, dragDownTime, SystemClock.uptimeMillis())
            }
        }
        return true
    }

    private fun triggerPulse() {
        clickPulseActive.value = true
        mainHandler.postDelayed({ clickPulseActive.value = false }, 160L)
    }

    private fun dispatchMotion(action: Int, downTime: Long, eventTime: Long) {
        val v = rootComposeView ?: return
        if (v.width <= 0 || v.height <= 0) return
        val x = (cursorNormX.floatValue * v.width).coerceIn(2f, (v.width - 2).toFloat())
        val y = (cursorNormY.floatValue * v.height).coerceIn(2f, (v.height - 2).toFloat())
        sendTouchPoint(v, action, downTime, eventTime, x, y)
    }

    private fun sendTouchPoint(view: ComposeView, action: Int, downTime: Long, eventTime: Long, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        runCatching { view.dispatchTouchEvent(ev) }
        ev.recycle()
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
        mainHandler.removeCallbacksAndMessages(null)
        isDragging = false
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
