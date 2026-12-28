package com.flipafk.hub.driving

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay

/**
 * Khi nào màn lái xe được giữ sáng. Đèn đỏ hay kẹt xe vẫn tính là đang lái; xe đã đỗ thì màn tắt theo cài đặt điện thoại.
 */
class DriveAwakePolicy(
    private val stopGraceMs: Long = 5 * 60_000L,
    private val routeGraceMs: Long = 10 * 60_000L
) {
    private var lastMovingAtMs = -1L
    private var movingSinceMs = -1L
    private var routeSinceMs = -1L

    fun onTick(nowMs: Long, moving: Boolean, routeActive: Boolean): Boolean {
        // GPS trong nhà hay nhảy tốc độ trong chốc lát: phải chạy liên tục mới tính.
        movingSinceMs = if (!moving) -1L else if (movingSinceMs < 0) nowMs else movingSinceMs
        if (moving && nowMs - movingSinceMs >= STEADY_MS) lastMovingAtMs = nowMs
        routeSinceMs = if (!routeActive) -1L else if (routeSinceMs < 0) nowMs else routeSinceMs
        if (lastMovingAtMs >= 0 && nowMs - lastMovingAtMs < stopGraceMs) return true
        // Quên tắt dẫn đường ở nhà cũng không được giữ sáng mãi.
        return routeActive && nowMs - maxOf(routeSinceMs, lastMovingAtMs) < routeGraceMs
    }
}

/** Giữ sáng màn đang hiện trong lúc xe chạy hoặc đang dẫn đường. */
@Composable
fun KeepAwakeWhileDriving(speedKmh: Int, routeActive: Boolean) {
    val view = LocalView.current
    val speed by rememberUpdatedState(speedKmh)
    val route by rememberUpdatedState(routeActive)
    val policy = remember { DriveAwakePolicy() }
    var awake by remember { mutableStateOf(false) }
    LaunchedEffect(speedKmh >= MOVING_KMH, routeActive) {
        while (true) {
            awake = policy.onTick(SystemClock.elapsedRealtime(), speed >= MOVING_KMH, route)
            delay(TICK_MS)
        }
    }
    DisposableEffect(view, awake) {
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = false }
    }
}

private const val MOVING_KMH = 10
private const val STEADY_MS = 10_000L
private const val TICK_MS = 15_000L
