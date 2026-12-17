package com.flipafk.hub.ui.pixdesk

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.R
import com.flipafk.hub.data.SystemToggleState
import com.flipafk.hub.model.AppItem
import com.flipafk.hub.model.PixdeskNotificationItem
import com.flipafk.hub.service.AfkForegroundService
import com.flipafk.hub.service.AfkSessionState

/**
 * Màn hình Thông báo (khớp Ảnh 1):
 * - Nút viên thuốc "Xoá tất cả" ở góc phải trên
 * - Các thẻ thông báo trắng bo góc lớn, có icon app, tên app + thời gian tương đối, tiêu đề đậm, nội dung, nút hành động và nút X đóng từng thẻ
 */
@Composable
fun PixdeskNotificationsScreen(
    notifications: List<PixdeskNotificationItem>,
    isListenerConnected: Boolean,
    toggleState: SystemToggleState,
    afkState: AfkSessionState,
    appsByPackage: Map<String, AppItem>,
    isDark: Boolean,
    onDismissOne: (String) -> Unit,
    onDismissAll: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenBatterySaver: () -> Unit,
    onLaunchPackage: (String) -> Unit
) {
    val cardBg = PixdeskColors.cardSurface(isDark)
    val btnBg = PixdeskColors.softButtonSurface(isDark)
    val textMain = PixdeskColors.primaryText(isDark)
    val textSub = PixdeskColors.secondaryText(isDark)

    val displayItems = remember(notifications, isListenerConnected, toggleState.batteryPercent, afkState.isRunning) {
        if (notifications.isNotEmpty()) {
            notifications
        } else {
            buildList {
                if (!isListenerConnected) {
                    add(
                        PixdeskNotificationItem(
                            key = "sys_grant_notif",
                            packageName = "com.flipafk.hub",
                            appName = "Pixdesk",
                            title = "Bật quyền đọc thông báo để hiển thị thông báo thật",
                            text = "Cho phép Pixdesk đọc thông báo và điều khiển nhạc Media trực tiếp trên màn hình ngoài Flex Window.",
                            postedAtMillis = System.currentTimeMillis(),
                            actionLabel = "Cấp quyền ngay",
                            isSystemFallback = true
                        )
                    )
                }
                add(
                    PixdeskNotificationItem(
                        key = "sys_battery_status",
                        packageName = "android",
                        appName = "UI Hệ thống",
                        title = "Nguồn pin ${toggleState.batteryPercent}% • ${toggleState.batteryTempC.toInt()}°C",
                        text = if (afkState.isRunning) {
                            "Đang treo AFK (${AfkForegroundService.formatDuration(afkState.elapsedSeconds)}). Nhiệt độ máy đang được theo dõi."
                        } else {
                            "Thiết bị sẵn sàng cho chế độ Pixdesk Flex Window & Desktop."
                        },
                        postedAtMillis = System.currentTimeMillis(),
                        actionLabel = "Bật Tiết kiệm pin",
                        isSystemFallback = true
                    )
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp)
    ) {
        // Hàng nút "Xoá tất cả" ở góc phải trên
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(cardBg)
                    .clickable(onClick = onDismissAll)
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "Xoá tất cả",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = textMain
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 14.dp)
        ) {
            items(displayItems, key = { it.key }) { item ->
                val appIcon = appsByPackage[item.packageName]?.iconBitmap
                val minutesAgo = ((System.currentTimeMillis() - item.postedAtMillis).coerceAtLeast(0L) / 60_000L)
                val timeAgoLabel = if (minutesAgo == 0L) "0 phút trước" else "$minutesAgo phút trước"

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(cardBg)
                        .clickable {
                            when (item.key) {
                                "sys_grant_notif" -> onOpenNotificationAccess()
                                "sys_battery_status" -> onOpenBatterySaver()
                                else -> onLaunchPackage(item.packageName)
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    // Icon ứng dụng tròn bên trái
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(btnBg),
                        contentAlignment = Alignment.Center
                    ) {
                        if (appIcon != null) {
                            Image(
                                bitmap = appIcon.asImageBitmap(),
                                contentDescription = item.appName,
                                modifier = Modifier.fillMaxSize().clip(CircleShape)
                            )
                        } else if (item.packageName == "com.flipafk.hub") {
                            Image(
                                painter = painterResource(id = R.drawable.app_avatar),
                                contentDescription = "Pixdesk",
                                modifier = Modifier.fillMaxSize().clip(CircleShape)
                            )
                        } else {
                            Icon(
                                Icons.Outlined.NotificationsActive,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = textMain
                            )
                        }
                    }

                    Spacer(Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${item.appName} · $timeAgoLabel",
                            fontSize = 11.sp,
                            color = textSub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = item.title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = textMain,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (item.text.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = item.text,
                                fontSize = 12.sp,
                                color = textMain.copy(alpha = 0.85f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                lineHeight = 16.sp
                            )
                        }
                        if (!item.actionLabel.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(btnBg)
                                    .clickable {
                                        when (item.key) {
                                            "sys_grant_notif" -> onOpenNotificationAccess()
                                            "sys_battery_status" -> onOpenBatterySaver()
                                            else -> onLaunchPackage(item.packageName)
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = item.actionLabel,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = textMain
                                )
                            }
                        }
                    }

                    if (!item.isSystemFallback) {
                        IconButton(
                            onClick = { onDismissOne(item.key) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Đóng",
                                modifier = Modifier.size(16.dp),
                                tint = textSub
                            )
                        }
                    }
                }
            }
        }
    }
}
