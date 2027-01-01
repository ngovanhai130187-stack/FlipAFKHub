package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flipafk.hub.ui.cover.followCoverRotation

/** Trang phủ kín màn đang dùng, có tiêu đề và nút quay lại. Dùng chung cho màn trong và màn ngoài. */
@Composable
fun PixPageDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.(AppllamaPalette) -> Unit) {
    val palette = (LocalPixPalette.current ?: AppllamaTheme.OneLight).solid()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.followCoverRotation().fillMaxSize().background(palette.ink).padding(horizontal = 14.dp)
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Quay lại", tint = palette.labelPrimary) }
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = palette.labelPrimary)
            }
            content(palette)
        }
    }
}

/** Một điều kiện hay quyền: [hint] nói nó dùng để làm gì, [status] nói đã xong chưa. Chạm để mở chỗ bật. */
@Composable
fun PixCheckRow(
    icon: ImageVector,
    title: String,
    status: String,
    ok: Boolean,
    palette: AppllamaPalette,
    hint: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 54.dp).padding(vertical = if (hint == null) 0.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = palette.labelSecondary)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.labelPrimary)
            if (hint != null) Text(hint, fontSize = 12.sp, lineHeight = 16.sp, color = palette.labelTertiary)
        }
        Text(status, fontSize = 13.sp, color = if (ok) palette.labelTertiary else palette.labelPrimary)
        Icon(
            if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            null,
            Modifier.size(20.dp),
            tint = if (ok) palette.success else palette.warning
        )
    }
}
