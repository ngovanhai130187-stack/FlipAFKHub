package com.flipafk.hub.model

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap

@Immutable
data class AppItem(
    val packageName: String,
    val activityName: String? = null,
    val label: String,
    val iconBitmap: Bitmap? = null,
    val iconImageBitmap: ImageBitmap? = null,
    val isPinned: Boolean = false
)
