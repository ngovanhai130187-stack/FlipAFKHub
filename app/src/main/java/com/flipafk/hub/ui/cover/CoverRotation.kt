package com.flipafk.hub.ui.cover

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.util.VelocityTrackerAddPointsFix
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.flipafk.hub.data.CoverSessionStore

/** Góc (0/90/180/270) mà app đang tự xoay giao diện trên màn ngoài. */
val LocalCoverRotation = compositionLocalOf { 0 }

/**
 * Compose 1.7 tính tốc độ vuốt bằng tọa độ GỐC của cửa sổ, còn quãng kéo thì bằng tọa độ đã xoay.
 * Khi giao diện được xoay bằng `graphicsLayer`, nội dung đi theo ngón tay nhưng lúc thả tay lại trôi ngược chiều
 * (180°) hoặc không trôi (90°/270°). Cách tính cũ dùng tọa độ đã xoay cho cả hai nên đúng ở mọi góc.
 * Gọi trước khi dựng giao diện.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun useRotationAwareFling() {
    VelocityTrackerAddPointsFix = false
}

/**
 * Báo góc xoay trong lúc giao diện này đang hiện, để vùng kéo ở mép trên vật lý không chặn thao tác
 * khi mép trên của giao diện đã nằm ở cạnh khác.
 */
@Composable
fun ReportCoverRotation(degrees: Int) {
    LifecycleResumeEffect(degrees) {
        CoverSessionStore.setCoverUiRotation(degrees)
        onPauseOrDispose { CoverSessionStore.setCoverUiRotation(0) }
    }
}

/** Dialog nằm ở cửa sổ riêng nên không được xoay theo giao diện; đặt modifier này lên nội dung gốc của Dialog. */
@Composable
fun Modifier.followCoverRotation(): Modifier = rotatedLayout(LocalCoverRotation.current)

internal fun Modifier.rotatedLayout(degrees: Int): Modifier {
    if (degrees == 0) return this
    val quarterTurn = degrees % 180 != 0
    return layout { measurable, constraints ->
        val placeable = measurable.measure(
            if (quarterTurn) {
                Constraints(
                    minWidth = constraints.minHeight,
                    maxWidth = constraints.maxHeight,
                    minHeight = constraints.minWidth,
                    maxHeight = constraints.maxWidth
                )
            } else {
                constraints
            }
        )
        val width = if (quarterTurn) placeable.height else placeable.width
        val height = if (quarterTurn) placeable.width else placeable.height
        layout(width, height) {
            placeable.placeWithLayer((width - placeable.width) / 2, (height - placeable.height) / 2) {
                rotationZ = degrees.toFloat()
            }
        }
    }
}
