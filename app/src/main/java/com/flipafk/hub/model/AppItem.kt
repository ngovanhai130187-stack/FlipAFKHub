package com.flipafk.hub.model

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable

@Immutable
data class AppItem(
    val packageName: String,
    val label: String,
    val iconBitmap: Bitmap?,
    val isPinned: Boolean = false,
    val isAfkTagged: Boolean = false
)
