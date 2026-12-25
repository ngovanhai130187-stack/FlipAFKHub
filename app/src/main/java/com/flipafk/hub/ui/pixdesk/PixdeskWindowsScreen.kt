package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.R
import com.flipafk.hub.data.SessionCloser
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.WindowSessionCard
import com.flipafk.hub.ui.rememberCloseAllButton

/**
 * Màn hình Đa nhiệm / Cửa sổ đang mở (khớp Ảnh 4):
 * - Các thẻ ứng dụng/phiên làm việc dạng card ngang có nút X góc phải trên, icon lớn, tên app đậm, nhãn ngữ cảnh ("Ở màn trong" / "Ở màn ngoài Flex")
 * - Nút viên thuốc ở giữa phía dưới: "Đóng tất cả" khi đóng thật được, "Xóa danh sách" khi chưa kết nối Gỡ lỗi Wi-Fi
 */
@Composable
fun PixdeskWindowsScreen(
    sessions: List<WindowSessionCard>,
    appsByPackage: Map<String, AppItem>,
    isDark: Boolean,
    taskScalePercent: Int = 100,
    adbConnected: Boolean,
    onResumeSession: (WindowSessionCard) -> Unit,
    onCloseSession: (String) -> Unit,
    onCloseAll: () -> Unit
) {
    val cardBg = PixdeskColors.cardSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)
    val scale = (taskScalePercent / 100f).coerceIn(0.70f, 1.40f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (sessions.isEmpty()) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardBg)
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = "Chưa có cửa sổ ứng dụng nào đang mở",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = textMain
                    )
                }
            }
        } else {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 2.dp)
            ) {
                items(sessions, key = { it.packageName }) { session ->
                    val app = appsByPackage[session.packageName]
                    val cachedImg = app?.iconImageBitmap ?: app?.iconBitmap?.asImageBitmap()
                    Box(
                        modifier = Modifier
                            .width((114f * scale).dp)
                            .height((178f * scale).dp)
                            .clip(RoundedCornerShape(28.dp))
                            .background(cardBg)
                            .clickable { onResumeSession(session) }
                            .padding(10.dp)
                    ) {
                        IconButton(
                            onClick = { onCloseSession(session.packageName) },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size((26f * scale).dp)
                        ) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = SessionCloser.closeOneLabel(adbConnected),
                                modifier = Modifier.size((16f * scale).dp),
                                tint = textSub
                            )
                        }

                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(top = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (session.packageName == "com.flipafk.hub") {
                                Image(
                                    painter = painterResource(id = R.drawable.app_avatar),
                                    contentDescription = session.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size((54f * scale).dp).clip(CircleShape)
                                )
                            } else if (cachedImg != null) {
                                Image(
                                    bitmap = cachedImg,
                                    contentDescription = session.label,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size((54f * scale).dp)
                                )
                            }

                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = session.label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = textMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = session.locationLabel,
                                fontSize = 11.sp,
                                color = textSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // Nút đóng tất cả / xóa danh sách ở giữa phía dưới giống Ảnh 4
            val closeAll = rememberCloseAllButton(adbConnected, onConfirmed = onCloseAll)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(cardBg)
                    .clickable(onClick = closeAll.onClick)
                    .padding(horizontal = 24.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = closeAll.label,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textMain
                )
            }
        }
    }
}
