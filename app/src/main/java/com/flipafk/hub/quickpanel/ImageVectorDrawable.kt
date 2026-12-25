package com.flipafk.hub.quickpanel

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorPath

/** Vẽ biểu tượng Material của Compose trong lớp phủ dùng View, để hai bảng kéo có cùng biểu tượng. */
internal class ImageVectorDrawable(private val vector: ImageVector, color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val paths = vector.root.filterIsInstance<VectorPath>().map {
        PathParser().addPathNodes(it.pathData).toPath().asAndroidPath()
    }

    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / vector.viewportWidth, bounds.height() / vector.viewportHeight)
        paths.forEach { canvas.drawPath(it, paint) }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
