package com.flipafk.hub.ui.cover

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flipafk.hub.data.CoverTvCastManager
import com.flipafk.hub.data.QuickActionsController
import com.flipafk.hub.data.WirelessAdbEngine
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.service.FlipControlAccessibilityService

/**
 * Trung tâm Phản chiếu Samsung DeX lên TV HOẠT ĐỘNG 100% TRÊN MÀN HÌNH NGOÀI (FLEX WINDOW):
 * - Quét trực tiếp TV không dây (Miracast / Smart View / MediaRouter Live Video) ngay bên trong Pixdesk
 *   và chạm 1 phát kết nối mà TUYỆT ĐỐI KHÔNG bật bảng "Mở điện thoại để tiếp tục"!
 * - Hỗ trợ bật Smart View trực tiếp trên màn hình ngoài (qua Wireless ADB --display #1 hoặc Quick Tile),
 *   xuất Samsung DeX ngay lên TV & mở Bàn di chuột/Remote ngay trên màn ngoài!
 */
@Composable
fun CoverTvCastDialog(
    displayProfile: DisplayProfile,
    quickActions: QuickActionsController,
    onLaunchDexOnExternal: (Int) -> Unit,
    onOpenRemoteTouchpad: () -> Unit,
    onOpenWirelessAdb: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val castState by CoverTvCastManager.state.collectAsState()
    val adbState by WirelessAdbEngine.state.collectAsState()
    val isA11yEnabled = FlipControlAccessibilityService.isEnabled

    val coverDisplayId = displayProfile.coverDisplayId
        ?: if (displayProfile.isCompactCover) displayProfile.displayId else null

    DisposableEffect(context) {
        CoverTvCastManager.startScanning(context)
        onDispose { CoverTvCastManager.stopScanning() }
    }

    val activeExtId = castState.connectedExternalDisplayId ?: displayProfile.externalDisplayId
    val activeExtName = castState.connectedExternalDisplayName
        ?: displayProfile.externalDisplayName
        ?: "TV / Màn hình rời DeX"
    val activeExtRes = castState.connectedResolution.ifBlank { displayProfile.externalResolutionText }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 580.dp),
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF0E131F),
            contentColor = Color.White
        ) {
            Column(
                modifier = Modifier
                    .border(1.2.dp, Color(0xFF2B3850), RoundedCornerShape(24.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header gọn rõ cho màn hình ngoài Z Flip 5
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF2563EB), Color(0xFF06B6D4))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.CastConnected, null, tint = Color.White, modifier = Modifier.size(19.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Chiếu TV & Samsung DeX",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "100% trên màn hình ngoài · Không cần mở máy",
                                fontSize = 10.sp,
                                color = Color(0xFF7DD3FC),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Outlined.Close, "Đóng", tint = Color(0xFFCBD5E1), modifier = Modifier.size(18.dp))
                    }
                }

                // 1. THẺ TRẠNG THÁI MÀN HÌNH RỜI / TV ĐANG KẾT NỐI
                if (activeExtId != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF0B2B22))
                            .border(1.dp, Color(0xFF10B981), RoundedCornerShape(18.dp))
                            .padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF34D399))
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeExtName,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Display #$activeExtId · $activeExtRes · ${if (castState.isWirelessDisplay) "Không dây (TV)" else "Có dây (HDMI/USB-C)"}",
                                    fontSize = 10.sp,
                                    color = Color(0xFFA7F3D0),
                                    maxLines = 1
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = {
                                    onLaunchDexOnExternal(activeExtId)
                                    onOpenRemoteTouchpad()
                                    onDismiss()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF10B981),
                                    contentColor = Color(0xFF052E16)
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                                modifier = Modifier.weight(1.25f).height(36.dp)
                            ) {
                                Icon(Icons.Outlined.DesktopWindows, null, Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Xuất DeX TV", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = {
                                    onOpenRemoteTouchpad()
                                    onDismiss()
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = Color(0xFF1E3A5F),
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp),
                                modifier = Modifier.weight(1f).height(36.dp)
                            ) {
                                Icon(Icons.Outlined.TouchApp, null, Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Remote", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }

                        if (castState.isWirelessDisplay) {
                            OutlinedButton(
                                onClick = {
                                    CoverTvCastManager.disconnectWirelessRoute()
                                    Toast.makeText(context, "Đã ngắt chiếu TV không dây", Toast.LENGTH_SHORT).show()
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.fillMaxWidth().height(32.dp)
                            ) {
                                Text("Ngắt chiếu TV", fontSize = 11.sp, color = Color(0xFFFCA5A5))
                            }
                        }
                    }
                } else {
                    // Trạng thái đang quét TV
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF172033))
                            .border(0.8.dp, Color(0xFF2B3B59), RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (castState.isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF38BDF8)
                            )
                        } else {
                            Icon(Icons.Outlined.Tv, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = castState.statusMessage,
                            fontSize = 10.5.sp,
                            color = Color(0xFFE2E8F0),
                            lineHeight = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // 2. DANH SÁCH TV QUÉT TRỰC TIẾP TRONG PIXDESK (KẾT NỐI NGAY KHÔNG MỞ CÀI ĐẶT!)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF141B2B))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "TV không dây quanh đây (${castState.routes.size})",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF93C5FD)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1E293B))
                                .clickable { CoverTvCastManager.rescanNow(context) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("Quét lại", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF38BDF8))
                        }
                    }

                    if (castState.routes.isEmpty()) {
                        Text(
                            text = "Chưa thấy TV hỗ trợ Miracast / Cast công khai. Hãy đảm bảo TV bật nguồn cùng Wi-Fi, hoặc bấm 1 trong 2 nút Smart View bên dưới (chạy thẳng trên màn ngoài!).",
                            fontSize = 10.5.sp,
                            color = Color(0xFF94A3B8),
                            lineHeight = 14.sp
                        )
                    } else {
                        castState.routes.forEach { route ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (route.isSelected) Color(0xFF16354D) else Color(0xFF1C2538))
                                    .border(
                                        width = 0.8.dp,
                                        color = if (route.isSelected) Color(0xFF38BDF8) else Color(0xFF2D3A54),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable(enabled = route.isEnabled) {
                                        if (route.isSelected) {
                                            if (activeExtId != null) {
                                                onLaunchDexOnExternal(activeExtId)
                                                onOpenRemoteTouchpad()
                                                onDismiss()
                                            }
                                        } else {
                                            val ok = CoverTvCastManager.connectToRoute(route.id)
                                            if (ok) {
                                                Toast.makeText(
                                                    context,
                                                    "Đang kết nối ${route.name} — sau khi TV nhận hình DeX sẽ tự bật!",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (route.isSelected) Icons.Outlined.CastConnected else Icons.Outlined.Tv,
                                    contentDescription = null,
                                    tint = if (route.isSelected) Color(0xFF38BDF8) else Color(0xFFCBD5E1),
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = route.name,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = route.statusText,
                                        fontSize = 10.sp,
                                        color = if (route.isSelected) Color(0xFF7DD3FC) else Color(0xFF94A3B8),
                                        maxLines = 1
                                    )
                                }
                                Text(
                                    text = when {
                                        route.isConnecting -> "Đang nối..."
                                        route.isSelected -> "Mở DeX"
                                        else -> "Kết nối"
                                    },
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (route.isSelected) Color(0xFF4ADE80) else Color(0xFF38BDF8)
                                )
                            }
                        }
                    }
                }

                // 3. MỞ SAMSUNG SMART VIEW NGAY TRÊN MÀN HÌNH NGOÀI (KHÔNG YÊU CẦU MỞ MÁY!)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF141B2B))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        text = "Kết nối Samsung Smart View ngay trên màn ngoài",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFDE68A)
                    )

                    Button(
                        onClick = {
                            CoverTvCastManager.triggerSmartViewStrictlyOnCover(
                                context = context,
                                quickActions = quickActions,
                                coverDisplayId = coverDisplayId,
                                preferQuickTile = false
                            )
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2563EB),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                        modifier = Modifier.fillMaxWidth().height(38.dp)
                    ) {
                        Icon(Icons.Outlined.Cast, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (adbState.isConnected) {
                                "Mở Smart View trên màn ngoài (ADB ✓)"
                            } else {
                                "Mở hộp thoại Smart View màn ngoài"
                            },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (isA11yEnabled) {
                                    CoverTvCastManager.triggerSmartViewStrictlyOnCover(
                                        context = context,
                                        quickActions = quickActions,
                                        coverDisplayId = coverDisplayId,
                                        preferQuickTile = true
                                    )
                                } else {
                                    Toast.makeText(
                                        context,
                                        "Bật Trợ năng Pixdesk để bấm nhanh ô Smart View trên màn ngoài!",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = Color(0xFF1F2937),
                                contentColor = Color(0xFFE2E8F0)
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Text("Ô Smart View", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }

                        FilledTonalButton(
                            onClick = {
                                onDismiss()
                                onOpenWirelessAdb()
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (adbState.isConnected) Color(0xFF14532D) else Color(0xFF3B2818),
                                contentColor = if (adbState.isConnected) Color(0xFFBBF7D0) else Color(0xFFFDE68A)
                            ),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Text(
                                text = if (adbState.isConnected) "ADB Wi-Fi ✓" else "Bật ADB Wi-Fi",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    Text(
                        text = if (adbState.isConnected) {
                            "Mẹo: Gỡ lỗi Wi-Fi (ADB) đang BẬT — Pixdesk tự ép Smart View mở trực tiếp trên màn ngoài #${coverDisplayId ?: 1}, KHÔNG hỏi mở màn hình trong. Hoặc cắm thẳng cáp USB-C/HDMI khi máy đang gập!"
                        } else {
                            "Mẹo: Cắm cáp USB-C/HDMI là tự xuất DeX 100% khi đang gập. Nếu dùng Smart View không dây mà One UI đòi mở máy, hãy bật 'ADB Wi-Fi' 1 lần ngay tại đây để mở thẳng Smart View trên màn ngoài!"
                        },
                        fontSize = 9.8.sp,
                        color = Color(0xFF94A3B8),
                        lineHeight = 13.5.sp
                    )
                }
            }
        }
    }
}
