package com.flipafk.hub.quickpanel

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.lang.ref.WeakReference

enum class PanelStage { COLLAPSED, PEEK, EXPANDED }
enum class PullChannel { UNIFIED, QUICK_PANEL, NOTIFICATIONS }

/**
 * Bộ điều khiển cử chỉ kéo từ cạnh trên xuống 2 nấc (1:1 finger tracking):
 * - Đọc trực tiếp dragOffsetPx bên trong graphicsLayer -> 0ms recompose toàn cây UI khi ngón tay đang kéo!
 * - Phát Haptic tick đúng 1 lần khi vượt ngưỡng Nấc 1 (PEEK ~38%) và Nấc 2 (EXPANDED ~72%).
 */
@Stable
class TopPullDownGestureController(
    private val onHapticTick: () -> Unit = {},
    private val onStageChanged: (PanelStage) -> Unit = {}
) {
    var stage by mutableStateOf(PanelStage.COLLAPSED)
        private set
    var activeChannel by mutableStateOf(PullChannel.UNIFIED)
        private set
    var isDragging by mutableStateOf(false)
        private set
    var dragOffsetPx by mutableFloatStateOf(0f)
        private set
    var panelHeightPx by mutableFloatStateOf(720f)
        private set

    val peekHeightPx: Float get() = (panelHeightPx * 0.40f).coerceAtLeast(160f)
    val expandedHeightPx: Float get() = (panelHeightPx * 0.94f).coerceAtLeast(320f)

    val normalizedProgress: Float
        get() = (dragOffsetPx / expandedHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f)

    private var crossedPeekHaptic = false
    private var crossedExpandHaptic = false

    fun updateViewportHeight(heightPx: Int) {
        if (heightPx > 120) {
            panelHeightPx = heightPx.toFloat()
            if (!isDragging) {
                dragOffsetPx = when (stage) {
                    PanelStage.COLLAPSED -> 0f
                    PanelStage.PEEK -> peekHeightPx
                    PanelStage.EXPANDED -> expandedHeightPx
                }
            }
        }
    }

    fun beginTopPull(channel: PullChannel, startOffsetPx: Float = 0f) {
        activeChannel = channel
        isDragging = true
        crossedPeekHaptic = stage != PanelStage.COLLAPSED
        crossedExpandHaptic = stage == PanelStage.EXPANDED
        dragOffsetPx = startOffsetPx.coerceIn(0f, expandedHeightPx)
    }

    fun updatePullOffset(nextOffsetPx: Float, hapticEnabled: Boolean) {
        val clamped = nextOffsetPx.coerceIn(0f, expandedHeightPx)
        dragOffsetPx = clamped
        if (hapticEnabled) {
            if (!crossedPeekHaptic && clamped >= peekHeightPx * 0.88f) {
                crossedPeekHaptic = true
                onHapticTick()
            } else if (crossedPeekHaptic && clamped < peekHeightPx * 0.65f) {
                crossedPeekHaptic = false
            }
            if (!crossedExpandHaptic && clamped >= expandedHeightPx * 0.72f) {
                crossedExpandHaptic = true
                onHapticTick()
            } else if (crossedExpandHaptic && clamped < expandedHeightPx * 0.56f) {
                crossedExpandHaptic = false
            }
        }
    }

    fun settleAfterDrag(velocityYPxPerSec: Float) {
        isDragging = false
        val nextStage = when {
            velocityYPxPerSec >= 1100f -> PanelStage.EXPANDED
            velocityYPxPerSec <= -950f -> PanelStage.COLLAPSED
            dragOffsetPx >= expandedHeightPx * 0.56f -> PanelStage.EXPANDED
            dragOffsetPx >= peekHeightPx * 0.48f -> PanelStage.PEEK
            else -> PanelStage.COLLAPSED
        }
        snapTo(nextStage)
    }

    fun switchChannel(channel: PullChannel) {
        activeChannel = channel
    }

    fun openQuick(channel: PullChannel = PullChannel.UNIFIED, expanded: Boolean = false) {
        activeChannel = channel
        snapTo(if (expanded) PanelStage.EXPANDED else PanelStage.PEEK)
    }

    fun snapTo(target: PanelStage) {
        isDragging = false
        stage = target
        dragOffsetPx = when (target) {
            PanelStage.COLLAPSED -> 0f
            PanelStage.PEEK -> peekHeightPx
            PanelStage.EXPANDED -> expandedHeightPx
        }
        onStageChanged(target)
    }

    fun collapseImmediately() {
        snapTo(PanelStage.COLLAPSED)
    }
}

/**
 * Cầu nối không độ trễ giữa vùng kéo cạnh trên hệ thống (AccessibilityService)
 * và bảng OneUi9QuickPanelSheet (Jetpack Compose) đang mở trên màn hình phụ CoverActivity.
 */
object OneUi9QuickPanelBus {
    private var activeCoverControllerRef: WeakReference<TopPullDownGestureController>? = null

    fun registerCoverController(controller: TopPullDownGestureController?) {
        activeCoverControllerRef = controller?.let { WeakReference(it) }
    }

    fun activeCoverController(): TopPullDownGestureController? = activeCoverControllerRef?.get()

    fun collapseActiveCoverPanel() {
        activeCoverControllerRef?.get()?.collapseImmediately()
    }
}
