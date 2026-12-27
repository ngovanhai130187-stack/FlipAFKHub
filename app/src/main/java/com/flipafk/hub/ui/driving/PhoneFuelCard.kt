package com.flipafk.hub.ui.driving

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.driving.DrivingPrefs
import com.flipafk.hub.driving.DrivingNews
import com.flipafk.hub.driving.DrivingToday
import com.flipafk.hub.driving.DrivingWeather
import com.flipafk.hub.driving.drivingTimeLabel
import com.flipafk.hub.driving.FuelPrices
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import com.flipafk.hub.driving.formatDong
import com.flipafk.hub.model.DrivingVehicleType

/** Thời tiết và tin giao thông mới nhất trên màn lái xe của điện thoại. [PhoneFuelCard] lo việc làm mới. */
@Composable
internal fun PhoneTodayCard(card: Color, border: Color, text: Color, muted: Color) {
    val context = LocalContext.current
    val news by DrivingNews.board.collectAsState()
    val weather by DrivingWeather.report.collectAsState()
    var open by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val fresh = news.today(now).isNotEmpty()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(card).border(1.dp, border, RoundedCornerShape(20.dp))
            .clickable {
                open = !open
                if (news.items.isEmpty()) DrivingNews.refresh(context, force = true)
            }.padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            weather?.let { "${it.short} · Mưa ${it.rainChance}%" } ?: "Tin đi đường",
            fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = text, maxLines = 1
        )
        if (news.items.isEmpty()) {
            Text(if (news.loading) "Đang tải tin…" else "Chưa tải được tin, chạm để thử lại", fontSize = 11.sp, color = muted)
        } else if (!fresh) {
            Text("Chưa có tin mới của hôm nay", fontSize = 11.sp, color = Color(0xFFD97706))
        }
        news.items.take(if (open) 8 else 2).forEach { item ->
            Column(
                Modifier.fillMaxWidth().clickable(enabled = open && item.link.startsWith("https://")) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            ) {
                Text(item.title, fontSize = 12.5.sp, lineHeight = 17.sp, color = text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${item.source} · ${drivingTimeLabel(item.publishedAtMs, now)}", fontSize = 11.sp, color = muted, maxLines = 1)
            }
        }
    }
}

/** Giá xăng dầu trên màn lái xe của điện thoại: một dòng, chạm để xem đủ các loại. */
@Composable
internal fun PhoneFuelCard(vehicle: DrivingVehicleType, card: Color, inner: Color, border: Color, text: Color, muted: Color, accent: Color, onAccent: Color) {
    val context = LocalContext.current
    val fuel by FuelPrices.board.collectAsState()
    val drivingPrefs = remember { DrivingPrefs.get(context) }
    val prefs by drivingPrefs.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                DrivingToday.refresh(context)
                delay(60_000L)
            }
        }
    }

    val main = fuel.mainFor(vehicle)
    val old = main != null && fuel.isOld(System.currentTimeMillis())
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(card).border(1.dp, border, RoundedCornerShape(20.dp))
            .clickable {
                open = !open
                if (main == null) FuelPrices.refresh(context, force = true)
            }.padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(main?.name ?: "Giá xăng dầu", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = text, maxLines = 1)
                Text(
                    when {
                        main == null -> if (fuel.loading) "Đang tải giá…" else "Chưa tải được, chạm để thử lại"
                        old -> "Giá cũ, ngày ${fuel.priceDate?.dayOfMonth}/${fuel.priceDate?.monthValue}"
                        else -> "${fuel.source}, ngày ${fuel.priceDate?.dayOfMonth}/${fuel.priceDate?.monthValue}"
                    },
                    fontSize = 11.sp, color = if (old) Color(0xFFD97706) else muted, maxLines = 1
                )
            }
            if (main != null) Text("${formatDong(main.forZone(prefs.fuelZone2))} đ/lít", fontSize = 17.sp, fontWeight = FontWeight.Black, color = text)
        }
        if (open && main != null) {
            fuel.prices.forEach { price ->
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Text(price.name, Modifier.weight(1f), fontSize = 12.5.sp, color = text, maxLines = 1)
                    Text("${formatDong(price.forZone(prefs.fuelZone2))} đ", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = text)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(false to "Vùng 1", true to "Vùng 2").forEach { (zone2, label) ->
                    val on = prefs.fuelZone2 == zone2
                    Text(
                        label,
                        Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) accent else inner)
                            .clickable { drivingPrefs.update { it.copy(fuelZone2 = zone2) } }.padding(horizontal = 14.dp, vertical = 8.dp),
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (on) onAccent else text
                    )
                }
                Text("Vùng 2 xa kho, giá cao hơn", fontSize = 11.sp, color = muted, maxLines = 1)
            }
        }
    }
}
