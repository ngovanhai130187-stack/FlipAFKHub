package com.flipafk.hub.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.model.AppItem

/** Màu của bàn di DeX: xám than phẳng, chữ trắng, một màu nhấn. */
internal object DexPad {
    val Surface = Color(0xFF17171A)
    val Sheet = Color(0xFF252528)
    val Cell = Color(0xFF343438)
    val Selected = Color(0xFF3E7BFA)
    val Focused = Color(0xFF2C3F66)
    val Text = Color(0xFFF2F2F4)
    val Muted = Color(0xFFA6A6AD)
    val Icon = Color(0xFFDCDCE0)
}

/** Các nút nằm trên mặt bàn di. Khi [quarterTurn], cả lớp nút xoay 90° để đọc được lúc cầm ngang máy. */
@Composable
internal fun DexPadChrome(quarterTurn: Boolean, alpha: () -> Float, content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val modifier = if (quarterTurn) {
            Modifier.requiredSize(width = maxHeight, height = maxWidth).graphicsLayer { rotationZ = 90f; this.alpha = alpha() }
        } else {
            Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }
        }
        Box(modifier, content = content)
    }
}

@Composable
internal fun BoxScope.DexPadToolbar(
    keyboardActive: Boolean,
    onExit: () -> Unit,
    onKeyboard: () -> Unit,
    onGuide: () -> Unit,
    onRotate: () -> Unit
) {
    Row(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.clip(CircleShape).background(DexPad.Cell).clickable(role = Role.Button, onClick = onExit)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.Close, null, Modifier.size(18.dp), tint = DexPad.Text)
            Text("Thoát", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = DexPad.Text)
        }
        Spacer(Modifier.weight(1f))
        PadIcon(Icons.Outlined.Keyboard, "Bàn phím", if (keyboardActive) DexPad.Selected else DexPad.Icon, onKeyboard)
        PadIcon(Icons.Outlined.Info, "Cử chỉ và cài đặt bàn di", onClick = onGuide)
        PadIcon(Icons.Outlined.ScreenRotation, "Xoay bàn di", onClick = onRotate)
    }
}

/** Thanh điều hướng theo thứ tự của One UI: đa nhiệm, trang chủ, quay lại; thêm nút mở ứng dụng ở đầu. */
@Composable
internal fun BoxScope.DexPadNavBar(onApps: () -> Unit, onRecents: () -> Unit, onHome: () -> Unit, onBack: () -> Unit) {
    Row(
        Modifier.align(Alignment.BottomCenter).widthIn(max = 460.dp).fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        PadButton("Mở ứng dụng trên DeX", onApps) {
            Icon(Icons.Outlined.Apps, null, Modifier.size(22.dp), tint = DexPad.Icon)
        }
        PadNavKey("Đa nhiệm trên DeX", onRecents) { stroke ->
            listOf(0.24f, 0.5f, 0.76f).forEach { x ->
                drawLine(DexPad.Icon, Offset(size.width * x, size.height * 0.16f), Offset(size.width * x, size.height * 0.84f), stroke.width, StrokeCap.Round)
            }
        }
        PadNavKey("Màn hình chính DeX", onHome) { stroke ->
            drawRoundRect(
                DexPad.Icon,
                Offset(size.width * 0.12f, size.height * 0.12f),
                Size(size.width * 0.76f, size.height * 0.76f),
                CornerRadius(size.width * 0.28f),
                style = stroke
            )
        }
        PadNavKey("Quay lại trên DeX", onBack) { stroke ->
            val arrow = Path().apply {
                moveTo(size.width * 0.66f, size.height * 0.14f)
                lineTo(size.width * 0.32f, size.height * 0.5f)
                lineTo(size.width * 0.66f, size.height * 0.86f)
            }
            drawPath(arrow, DexPad.Icon, style = stroke)
        }
    }
}

@Composable
private fun PadNavKey(description: String, onClick: () -> Unit, draw: DrawScope.(Stroke) -> Unit) {
    PadButton(description, onClick) {
        Canvas(Modifier.size(20.dp)) {
            draw(Stroke(1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun PadIcon(icon: ImageVector, description: String, tint: Color = DexPad.Icon, onClick: () -> Unit) {
    PadButton(description, onClick) { Icon(icon, null, Modifier.size(22.dp), tint = tint) }
}

@Composable
private fun PadButton(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) { content() }
}

/** Dòng chữ mờ giữa bàn di, biến mất từ lần chạm đầu tiên. */
@Composable
internal fun DexPadHint(title: String, detail: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(
        modifier.padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, fontSize = 16.sp, color = DexPad.Text, textAlign = TextAlign.Center)
        Text(detail, fontSize = 13.sp, lineHeight = 18.sp, color = DexPad.Muted, textAlign = TextAlign.Center)
        Box(Modifier.padding(top = 10.dp)) { action() }
    }
}

/** Tấm trượt từ đáy của One UI. Chạm ra ngoài để đóng. */
@Composable
internal fun BoxScope.DexPadSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    // Màn ngoài có thể chạy trong cửa sổ không nhận phím Quay lại; ở đó chạm ra ngoài là đủ.
    if (LocalOnBackPressedDispatcherOwner.current != null) BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .matchParentSize()
            .background(Color(0x99000000))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Đóng", onClick = onDismiss)
    )
    BoxWithConstraints(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier
                .padding(8.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .heightIn(max = maxHeight * 0.86f)
                .clip(RoundedCornerShape(26.dp))
                .background(DexPad.Sheet)
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content
        )
    }
}

@Composable
internal fun DexPadTitle(text: String) = Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = DexPad.Muted)

/** Hàng lựa chọn một trong nhiều. */
@Composable
internal fun <T> DexPadChoices(options: List<Pair<T, String>>, selected: T?, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(DexPad.Cell).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { (value, label) ->
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (value == selected) DexPad.Selected else Color.Transparent)
                    .clickable(role = Role.RadioButton) { onSelect(value) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(label, fontSize = 13.sp, color = DexPad.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Dãy ứng dụng ghim, chạm để mở trên DeX. */
@Composable
internal fun DexPadApps(apps: List<AppItem>, onOpen: (AppItem) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        apps.forEach { app ->
            val bitmap = remember(app.packageName, app.iconImageBitmap, app.iconBitmap) {
                app.iconImageBitmap ?: app.iconBitmap?.asImageBitmap()
            }
            Column(
                Modifier.width(66.dp).clip(RoundedCornerShape(14.dp)).clickable { onOpen(app) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (bitmap != null) {
                    Image(bitmap, null, Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)), contentScale = ContentScale.Fit)
                } else {
                    Icon(Icons.Outlined.Apps, null, Modifier.size(44.dp).padding(8.dp), tint = DexPad.Icon)
                }
                Text(app.label, fontSize = 12.sp, color = DexPad.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Một dòng trong tấm trượt: tên, giá trị hiện tại, chạm để đổi hoặc mở. */
@Composable
internal fun DexPadRow(label: String, value: String = "", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), fontSize = 15.sp, color = DexPad.Text)
        if (value.isNotEmpty()) Text(value, fontSize = 13.sp, color = DexPad.Muted)
    }
}

/** Một cử chỉ: số ngón và việc nó làm. */
@Composable
internal fun DexPadGesture(gesture: String, result: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(gesture, Modifier.weight(1f), fontSize = 14.sp, color = DexPad.Text)
        Text(result, Modifier.weight(1f), fontSize = 14.sp, color = DexPad.Muted)
    }
}
