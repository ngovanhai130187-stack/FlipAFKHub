package com.flipafk.hub.ui.pixdesk

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.flipafk.hub.data.QuickActionsController
import vn.chrelay.dexbpersonal2.ui.DexBPersonal2Root

/**
 * Bảng màu tương thích ngược cho thẻ lối tắt DeX trên Home/Cover của Pixdesk.
 */
object DexbSkinColors {
    val BgTop = Color(0xFF101214)
    val BgBottom = Color(0xFF14171B)
    val CardTop = Color(0xFF1E232A)
    val CardBottom = Color(0xFF222830)
    val PillTop = Color(0xFF1F252C)
    val PillBottom = Color(0xFF222830)
    val Stroke = Color(0xFF424B56)
    val PrimaryBtn = Color(0xFF2F5368)
    val SecondaryBtn = Color(0xFF222830)
    val DangerBtn = Color(0xFF7F1D1D)
    val StepCircle = Color(0xFF1D3442)
    val GreenBg = Color(0xFF21372D)
    val GreenText = Color(0xFF81C995)
    val AmberBg = Color(0xFF36332A)
    val AmberText = Color(0xFFEECB83)
    val White = Color(0xFFE8EAED)
    val Muted = Color(0xFFAAB4BE)

    val PageBrush = Brush.verticalGradient(listOf(BgTop, BgBottom))
    val CardBrush = Brush.verticalGradient(listOf(CardTop, CardBottom))
    val PillBrush = Brush.verticalGradient(listOf(PillTop, PillBottom))
}

/**
 * Điểm tích hợp chính thức của **DexB Personal 2.0** (`vn.chrelay.dexbpersonal2`) bên trong Pixdesk:
 * Thay thế toàn bộ màn hình xuất DeX / phản chiếu TV cũ bằng kiến trúc **8 Module Clean Architecture + MVVM**
 * (Dashboard, Wireless ADB, Shizuku, Samsung DeX Controller, External Display, Automation, System Monitor, Settings)
 * hỗ trợ Dark/Light Mode & Responsive.
 */
@Composable
fun DexbOneUiDesktopScreen(
    isCompactCover: Boolean = false,
    coverDisplayId: Int? = null,
    quickActions: QuickActionsController? = null,
    onBack: () -> Unit
) {
    DexBPersonal2Root(onBack = onBack)
}
