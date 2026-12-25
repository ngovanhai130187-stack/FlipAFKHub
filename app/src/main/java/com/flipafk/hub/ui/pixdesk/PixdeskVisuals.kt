package com.flipafk.hub.ui.pixdesk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.model.PixdeskWallpaperPreset

enum class PixdeskTab {
    HOME,
    APPS,
    SETTINGS,
    WINDOWS,
    NOTIFICATIONS
}

/** Màu theo theme đang dùng. [isDark] khác theme (chế độ ngoài nắng) thì dùng bộ màu sáng hoặc tối chung. */
object PixdeskColors {
    val BadgeRed = Color(0xFFFF453A)

    val softAccent: Color
        @Composable @ReadOnlyComposable get() = (LocalPixPalette.current ?: AppllamaTheme.White).softAccent

    @Composable
    @ReadOnlyComposable
    private fun palette(isDark: Boolean): AppllamaPalette =
        LocalPixPalette.current?.takeIf { it.isDark == isDark } ?: if (isDark) AppllamaTheme.Dark else AppllamaTheme.White

    @Composable
    @ReadOnlyComposable
    fun cardSurface(isDark: Boolean): Color = palette(isDark).lensCard

    @Composable
    @ReadOnlyComposable
    fun softButtonSurface(isDark: Boolean): Color = palette(isDark).surfaceRaised

    @Composable
    @ReadOnlyComposable
    fun primaryText(isDark: Boolean): Color = palette(isDark).labelPrimary

    @Composable
    @ReadOnlyComposable
    fun secondaryText(isDark: Boolean): Color = palette(isDark).labelSecondary
}

/**
 * Nền Pixdesk siêu nhẹ (1-pass Brush GPU + giải mã ảnh nền bất đồng bộ RGB_565 trên IO thread)
 * -> Giảm tải GPU/RAM tối đa, chống nóng máy & giữ 120fps trên Z Flip 5 Flex Window.
 */
@Composable
fun PixdeskBackdrop(
    preset: PixdeskWallpaperPreset,
    customWallpaperUri: String?,
    appRepository: AppRepository,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    // SỬA TRIỆT ĐỂ LỖI ĐỔI HÌNH NỀN: LUÔN tôn trọng gradient preset mà người dùng đã chọn, kể cả khi đang bật Appllama Đen / Sáng!
    val bgBrush = remember(preset) {
        Brush.linearGradient(
            colors = listOf(
                Color(preset.topLeftHex),
                Color(preset.topRightHex),
                Color(preset.bottomLeftHex),
                Color(preset.bottomRightHex)
            )
        )
    }

    val customBitmap by produceState<ImageBitmap?>(initialValue = null, customWallpaperUri) {
        value = if (customWallpaperUri.isNullOrBlank()) {
            null
        } else {
            appRepository.loadSampledWallpaper(customWallpaperUri, maxDimPx = 1280)?.asImageBitmap()
        }
    }

    val scrimColor = remember(preset.isDark) {
        if (preset.isDark) Color(0x4A000000) else Color(0x24FFFFFF)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        if (customBitmap != null) {
            Image(
                bitmap = customBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Lớp phủ nhẹ giữ chữ sắc nét trên mọi ảnh sáng/tối từ thư viện
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor)
            )
        }
        content()
    }
}

/**
 * Đồng hồ theo sự kiện hệ thống `Intent.ACTION_TIME_TICK` (0 vòng lặp while(true) -> tiết kiệm pin & không sinh nhiệt!).
 */
@Composable
fun rememberSystemMinuteClockMillis(context: Context): Long {
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    DisposableEffect(context) {
        nowMillis = System.currentTimeMillis()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                nowMillis = System.currentTimeMillis()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }
    return nowMillis
}
