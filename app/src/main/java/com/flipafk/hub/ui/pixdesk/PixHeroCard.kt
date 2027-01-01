package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val STAGES = listOf("Ghép đôi", "Màn hình", "DeX")

/** Thẻ lớn đầu trang: đang ở bước nào và nút để làm bước kế tiếp. */
@Composable
fun PixHeroCard(
    title: String,
    detail: String,
    stage: Int,
    palette: AppllamaPalette,
    modifier: Modifier = Modifier,
    buttons: @Composable RowScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(30.dp))
            .background(palette.hero)
            .padding(22.dp)
    ) {
        StageTrack(stage, palette)
        Text(
            title,
            fontSize = 26.sp,
            lineHeight = 31.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.heroInk,
            modifier = Modifier.padding(top = 20.dp)
        )
        Text(
            detail,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            color = palette.heroInk.copy(alpha = 0.78f),
            modifier = Modifier.padding(top = 5.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            content = buttons
        )
    }
}

@Composable
private fun StageTrack(stage: Int, palette: AppllamaPalette) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        STAGES.forEachIndexed { index, label ->
            val done = index < stage
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(if (done) palette.heroAccent else palette.heroInk.copy(alpha = 0.22f))
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (done) Icon(Icons.Outlined.Check, "Đã xong", Modifier.size(14.dp), tint = palette.heroAccent)
                    Text(label, fontSize = 12.sp, color = palette.heroInk.copy(alpha = if (done) 1f else 0.7f), maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun RowScope.PixHeroButton(
    label: String,
    palette: AppllamaPalette,
    primary: Boolean = true,
    busy: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 50.dp)
            .clip(CircleShape)
            .background(if (primary) palette.heroAccent else palette.heroInk.copy(alpha = 0.16f))
            .clickable(enabled = !busy, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        val ink: Color = if (primary) palette.heroAccentInk else palette.heroInk
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = ink)
        else Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
    }
}
