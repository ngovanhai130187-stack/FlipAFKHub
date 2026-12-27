package com.flipafk.hub.ui.driving

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flipafk.hub.data.AppRepository
import com.flipafk.hub.driving.DrivingCall
import com.flipafk.hub.driving.DrivingContact
import com.flipafk.hub.driving.DrivingCopilot
import com.flipafk.hub.driving.DrivingCopilotState
import com.flipafk.hub.driving.DrivingInbox
import com.flipafk.hub.driving.DrivingLayoutSpec
import com.flipafk.hub.driving.DrivingMapStyle
import com.flipafk.hub.driving.DrivingMapTileCache
import com.flipafk.hub.driving.DrivingNavigationSnapshot
import com.flipafk.hub.driving.DrivingNearbyPlace
import com.flipafk.hub.driving.DrivingNews
import com.flipafk.hub.driving.DrivingNewsBoard
import com.flipafk.hub.driving.DrivingWeather
import com.flipafk.hub.driving.DrivingWeatherReport
import com.flipafk.hub.driving.ObdReader
import com.flipafk.hub.driving.ObdState
import com.flipafk.hub.driving.drivingTimeLabel
import com.flipafk.hub.driving.DrivingPrefs
import com.flipafk.hub.driving.DrivingPrefsState
import com.flipafk.hub.driving.DrivingRouteEngine
import com.flipafk.hub.driving.DrivingThemeMode
import com.flipafk.hub.driving.FuelPriceBoard
import com.flipafk.hub.driving.FuelPrices
import com.flipafk.hub.driving.PlaceSearchResult
import com.flipafk.hub.driving.RoadMap
import com.flipafk.hub.driving.RoadNetworkEngine
import com.flipafk.hub.driving.TrafficHazardPoint
import com.flipafk.hub.driving.TrafficHazardType
import com.flipafk.hub.driving.TrafficRadarSnapshot
import com.flipafk.hub.driving.VietnamTrafficRadarEngine
import com.flipafk.hub.driving.formatDong
import com.flipafk.hub.model.DrivingVehicleType
import com.flipafk.hub.model.MediaPlaybackSnapshot
import com.flipafk.hub.model.PixdeskSettings
import com.flipafk.hub.service.PixdeskNotificationListenerService
import com.flipafk.hub.ui.DrivingMapCanvas
import com.flipafk.hub.ui.pixdesk.AppllamaTheme
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin

/** Các thao tác cần Activity, tách riêng để dựng thử giao diện không cần máy thật. */
interface DexDrivingActions {
    fun exit()
    fun requestLocation()
    fun listen()
    fun updateSettings(transform: (PixdeskSettings) -> PixdeskSettings)
    fun navigateTo(query: String)
    fun navigateTo(place: PlaceSearchResult)
    fun navigateToParkedCar()
    fun saveParkedCar()
    fun openGoogleMaps()
    fun openMusicApp()
    fun mediaKey(keyCode: Int)
    fun stepVolume(delta: Int)
    fun openNotificationAccess()
    fun chooseVoice(id: String)
    fun refreshFuelPrices()
    fun refreshToday()
    fun readNews()
    fun openLink(url: String)
    fun connectObd(address: String? = null)
    fun openGemini()
    fun answerCall()
    fun endCall()
    fun call(contact: DrivingContact)
    fun pickContact()
}

private val NoticeBlue = Color(0xFF1A73E8)

internal data class DrivingColors(
    val background: Color,
    val card: Color,
    val button: Color,
    val text: Color,
    val muted: Color,
    val accent: Color = Color(0xFF1A73E8),
    val onAccent: Color = Color.White,
    val good: Color = Color(0xFF16A34A),
    val danger: Color = Color(0xFFDC2626),
    val warning: Color = Color(0xFFB45309),
    /** Chữ cảnh báo trên nền thẻ, sáng hơn [warning] ở giao diện đêm. */
    val warningText: Color = warning
)

private val NightColors = DrivingColors(
    background = Color(0xFF05080F),
    card = Color(0xFF111927),
    button = Color(0xFF1F2A3D),
    text = Color(0xFFF1F5F9),
    muted = Color(0xFF9AA8BC),
    warningText = Color(0xFFFBBF24)
)
private val DayColors = DrivingColors(
    background = Color(0xFFE6ECF4),
    card = Color.White,
    button = Color(0xFFE3EAF4),
    text = Color(0xFF0F172A),
    muted = Color(0xFF475569)
)

/** Màu của theme đang dùng khi theme hợp với ngày hay đêm; theme sáng vẫn đổi sang nền tối ban đêm để không chói mắt. */
internal fun drivingColors(settings: PixdeskSettings, night: Boolean): DrivingColors {
    val base = if (night) NightColors else DayColors
    val palette = AppllamaTheme.paletteFor(settings)
    if (palette.isDark != night) return base
    val card = palette.lensCard.compositeOver(palette.ink)
    return base.copy(
        background = palette.ink,
        card = card,
        button = palette.field.compositeOver(card),
        text = palette.labelPrimary,
        muted = palette.labelSecondary,
        accent = palette.accent,
        onAccent = palette.accentInk
    )
}

private val LocalDrivingColors = staticCompositionLocalOf { NightColors }

private enum class DrivingPanel { SEARCH, SETTINGS, FUEL, TODAY, CAR }

@Composable
fun DexDrivingScreen(copilot: DrivingCopilot, prefs: DrivingPrefs, actions: DexDrivingActions) {
    val state by copilot.state.collectAsState()
    val nav by DrivingRouteEngine.state.collectAsState()
    val radar by VietnamTrafficRadarEngine.state.collectAsState()
    val media by PixdeskNotificationListenerService.mediaSnapshot.collectAsState()
    val notificationAccess by PixdeskNotificationListenerService.isConnected.collectAsState()
    val call by DrivingInbox.call.collectAsState()
    val prefsState by prefs.state.collectAsState()
    val settings by AppRepository.settingsFlow.collectAsState()
    val roadMap by RoadNetworkEngine.map.collectAsState()
    val fuel by FuelPrices.board.collectAsState()
    val news by DrivingNews.board.collectAsState()
    val weather by DrivingWeather.report.collectAsState()
    val obd by ObdReader.state.collectAsState()

    DexDrivingContent(
        state = state,
        nav = nav,
        radar = radar,
        media = media,
        notificationAccess = notificationAccess,
        call = call,
        prefs = prefsState,
        settings = settings,
        roadMap = roadMap,
        fuel = fuel,
        news = news,
        weather = weather,
        obd = obd,
        onUpdatePrefs = prefs::update,
        onDismissBreak = copilot::dismissBreakReminder,
        actions = actions
    )
}

@Composable
internal fun DexDrivingContent(
    state: DrivingCopilotState,
    nav: DrivingNavigationSnapshot,
    radar: TrafficRadarSnapshot,
    media: MediaPlaybackSnapshot,
    notificationAccess: Boolean,
    call: DrivingCall?,
    prefs: DrivingPrefsState,
    settings: PixdeskSettings,
    roadMap: RoadMap?,
    fuel: FuelPriceBoard,
    news: DrivingNewsBoard,
    weather: DrivingWeatherReport?,
    obd: ObdState,
    onUpdatePrefs: ((DrivingPrefsState) -> DrivingPrefsState) -> Unit,
    onDismissBreak: () -> Unit,
    actions: DexDrivingActions
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(5_000L)
        }
    }
    val night = remember(prefs.theme, now / 60_000L) { prefs.theme.isNight() }
    val colors = drivingColors(settings, night)
    var panel by remember { mutableStateOf<DrivingPanel?>(null) }
    // Đang gõ mà xe lăn bánh thì đóng bảng để người lái không cúi nhìn chữ.
    LaunchedEffect(state.isMoving) { if (state.isMoving) panel = null }

    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val spec = DrivingLayoutSpec.of(maxWidth.value, maxHeight.value)
        val base = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(base.density * spec.scale, 1f),
            LocalDrivingColors provides colors
        ) {
            MaterialTheme(colorScheme = if (night) darkColorScheme(primary = colors.accent, onPrimary = colors.onAccent) else lightColorScheme(primary = colors.accent, onPrimary = colors.onAccent)) {
                val map: @Composable (Modifier) -> Unit = { modifier ->
                    DrivingMapPanel(state, nav, radar, roadMap, prefs, night, settings.drivingVehicleType, modifier, onUpdatePrefs)
                }
                val music: @Composable (Modifier) -> Unit = { MusicCard(media, notificationAccess, actions, it) }
                val calls: @Composable (Modifier) -> Unit = {
                    CallCard(call, prefs.contacts, notificationAccess, canAdd = !state.isMoving, actions = actions, modifier = it)
                }
                val dock: @Composable (Modifier) -> Unit = {
                    Dock(state, prefs, settings, spec.stacked, it, actions, onOpen = { target -> panel = target })
                }
                if (spec.stacked) {
                    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Notices(state, nav, onDismissBreak, actions)
                        SpeedStrip(state, radar.activeProximityAlert, now, weather)
                        map(Modifier.weight(1f).fillMaxWidth())
                        CompactMusicCard(media, notificationAccess, actions)
                        if (call != null) calls(Modifier.fillMaxWidth()) else CompactContacts(prefs.contacts, canAdd = !state.isMoving, actions)
                        dock(Modifier.fillMaxWidth())
                    }
                } else {
                    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SpeedColumn(state, radar.activeProximityAlert, now, weather, Modifier.width(212.dp).fillMaxHeight()) {
                                FuelCard(fuel, prefs, settings.drivingVehicleType, now) { panel = DrivingPanel.FUEL }
                            }
                            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Notices(state, nav, onDismissBreak, actions)
                                map(Modifier.weight(1f).fillMaxWidth())
                            }
                            Column(Modifier.width(292.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                music(Modifier.weight(1f).fillMaxWidth())
                                calls(Modifier.weight(1f).fillMaxWidth())
                            }
                        }
                        dock(Modifier.fillMaxWidth())
                    }
                }

                when (panel) {
                    DrivingPanel.SEARCH -> SearchPanel(nav, actions) { panel = null }
                    DrivingPanel.SETTINGS -> SettingsPanel(state, prefs, settings, onUpdatePrefs, actions) { panel = null }
                    DrivingPanel.FUEL -> FuelPanel(fuel, prefs, now, onUpdatePrefs, actions) { panel = null }
                    DrivingPanel.TODAY -> TodayPanel(news, weather, now, actions) { panel = null }
                    DrivingPanel.CAR -> CarPanel(obd, actions) { panel = null }
                    null -> Unit
                }
            }
        }
    }
}

// region Khối dùng chung

@Composable
private fun DrivingCard(modifier: Modifier = Modifier, background: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(background ?: LocalDrivingColors.current.card)
            .padding(14.dp),
        content = content
    )
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    label: String,
    size: Dp = 64.dp,
    background: Color = LocalDrivingColors.current.button,
    tint: Color = LocalDrivingColors.current.text,
    onClick: () -> Unit
) {
    Box(
        Modifier.size(size).clip(CircleShape).background(background).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, label, Modifier.size(size * 0.5f), tint = tint) }
}

@Composable
private fun WideButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    background: Color = LocalDrivingColors.current.button,
    tint: Color = LocalDrivingColors.current.text,
    onClick: () -> Unit
) {
    Row(
        modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(18.dp)).background(background)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(24.dp), tint = tint)
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier, color: Color = LocalDrivingColors.current.muted) {
    Text(text, modifier, fontSize = 15.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// endregion

// region Tốc độ và cảnh báo

@Composable
private fun LimitSign(limitKmh: Int, size: Dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color.White).padding(size * 0.03f)
            .border(size * 0.11f, Color(0xFFDC2626), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text("$limitKmh", fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.Black, color = Color(0xFF0F172A))
    }
}

@Composable
private fun SpeedColumn(state: DrivingCopilotState, alert: TrafficHazardPoint?, now: Long, weather: DrivingWeatherReport?, modifier: Modifier, fuel: @Composable () -> Unit) {
    val c = LocalDrivingColors.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DrivingCard(Modifier.fillMaxWidth()) {
            Text(clockText(now), fontSize = 44.sp, fontWeight = FontWeight.Bold, color = c.text)
            Label(SimpleDateFormat("EEEE, d/M", Locale("vi", "VN")).format(Date(now)).replaceFirstChar { it.uppercase() })
            if (weather != null) Label(weather.short + if (weather.wet) " · Mưa ${weather.rainChance}%" else "", color = c.text)
            Label("Đã lái ${durationText(state.drivenMinutes)}")
        }
        val over = state.isOverSpeed
        DrivingCard(Modifier.fillMaxWidth().weight(1f), background = if (over) c.danger else null) {
            val text = if (over) Color.White else c.text
            Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (state.hasFreshGps) "${state.speedKmh}" else "--",
                        fontSize = 92.sp, lineHeight = 92.sp, fontWeight = FontWeight.Black, color = text
                    )
                    Label("km/h", color = if (over) Color.White else c.muted)
                }
                LimitSign(state.limitKmh, 76.dp)
                Label(limitCaption(state), color = if (over) Color.White else c.muted)
            }
        }
        if (alert != null) HazardCard(alert, Modifier.fillMaxWidth()) else fuel()
    }
}

@Composable
private fun SpeedStrip(state: DrivingCopilotState, alert: TrafficHazardPoint?, now: Long, weather: DrivingWeatherReport?) {
    val c = LocalDrivingColors.current
    val over = state.isOverSpeed
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DrivingCard(Modifier.weight(1f).fillMaxHeight(), background = if (over) c.danger else null) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (state.hasFreshGps) "${state.speedKmh}" else "--",
                    fontSize = 52.sp, lineHeight = 54.sp, fontWeight = FontWeight.Black, color = if (over) Color.White else c.text
                )
                LimitSign(state.limitKmh, 48.dp)
            }
        }
        if (alert != null) HazardCard(alert, Modifier.weight(1f)) else DrivingCard(Modifier.weight(1f)) {
            Text(clockText(now), fontSize = 32.sp, fontWeight = FontWeight.Bold, color = c.text)
            Label(weather?.short ?: "Đã lái ${durationText(state.drivenMinutes)}")
        }
    }
}

@Composable
private fun HazardCard(alert: TrafficHazardPoint, modifier: Modifier) {
    val (visual, badge) = mapHazardToVisual(alert.type, alert.speedLimitKmh)
    DrivingCard(modifier, background = LocalDrivingColors.current.warning) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VnRoadSignGraphic(visual, badge, 48.dp, junctionExits = alert.junctionExits)
            Column {
                Text("${alert.distanceMeters} m", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text(hazardTitle(alert), fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (alert.type == TrafficHazardType.TRAFFIC_LIGHT) Text("Tự nhìn màu đèn", fontSize = 13.sp, lineHeight = 16.sp, color = Color.White, maxLines = 1)
            }
        }
    }
}

private fun hazardTitle(point: TrafficHazardPoint): String = if (point.junctionLabel.isNotBlank()) point.name else point.type.label

private fun limitCaption(state: DrivingCopilotState) = when {
    state.isOverSpeed -> "Quá ${state.speedKmh - state.limitKmh} km/h"
    state.limitFromMap -> "Giới hạn theo bản đồ"
    else -> "Giới hạn bạn đặt"
}

private fun clockText(now: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(now))

private fun durationText(minutes: Int): String =
    if (minutes < 60) "$minutes phút" else "${minutes / 60} giờ ${minutes % 60} phút"

@Composable
private fun Notices(
    state: DrivingCopilotState,
    nav: DrivingNavigationSnapshot,
    onDismissBreak: () -> Unit,
    actions: DexDrivingActions
) {
    val c = LocalDrivingColors.current
    when {
        !state.hasLocationPermission ->
            Notice("Chưa có quyền vị trí nên chưa có tốc độ và chỉ đường.", NoticeBlue, "Cấp quyền", actions::requestLocation)
        state.breakDue ->
            Notice("Bạn đã lái ${durationText(state.drivenMinutes)}. Hãy nghỉ một chút.", c.warning, "Đã rõ", onDismissBreak)
        state.listening ->
            Notice(state.heard.ifBlank { "Đang nghe… Ví dụ: \"đến chợ Bến Thành\", \"bài tiếp\"" }, NoticeBlue, "Dừng", actions::listen)
        state.vietnameseVoiceMissing ->
            Notice("Máy chưa có giọng đọc tiếng Việt. Hãy cài trong Cài đặt Chuyển văn bản thành giọng nói.", c.warning)
        nav.isCalculatingRoute -> Notice(nav.statusText, NoticeBlue)
    }
}

@Composable
private fun Notice(text: String, background: Color, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(background).padding(horizontal = 16.dp, vertical = 8.dp)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(text, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (action != null) WideButton(action, background = Color.White, tint = Color(0xFF0F172A), onClick = onAction)
    }
}

// endregion

// region Bản đồ

@Composable
private fun DrivingMapPanel(
    state: DrivingCopilotState,
    nav: DrivingNavigationSnapshot,
    radar: TrafficRadarSnapshot,
    roadMap: RoadMap?,
    prefs: DrivingPrefsState,
    night: Boolean,
    vehicle: DrivingVehicleType,
    modifier: Modifier,
    onUpdatePrefs: ((DrivingPrefsState) -> DrivingPrefsState) -> Unit
) {
    val traffic = prefs.showTraffic
    val c = LocalDrivingColors.current
    val tileTick by DrivingMapTileCache.tileTick.collectAsState()
    val tileScale = (LocalDensity.current.density * 0.8f).coerceAtLeast(1f)
    val hasFix = nav.hasRealGpsFix || nav.isDemoSimulating

    var follow by remember { mutableStateOf(true) }
    var cameraLat by remember { mutableDoubleStateOf(nav.currentLat) }
    var cameraLon by remember { mutableDoubleStateOf(nav.currentLon) }
    var zoom by remember { mutableFloatStateOf(FOLLOW_ZOOM) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var shownRoute by remember { mutableLongStateOf(nav.routeFitVersion) }
    var lastTouchMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(follow, nav.currentLat, nav.currentLon) {
        if (follow) {
            cameraLat = nav.currentLat
            cameraLon = nav.currentLon
        }
    }
    // Có lộ trình mới: cho xem toàn tuyến vài giây rồi tự quay về bám xe.
    LaunchedEffect(nav.routeFitVersion) {
        if (nav.routeFitVersion == shownRoute || !nav.isRouteActive) return@LaunchedEffect
        shownRoute = nav.routeFitVersion
        val fit = DrivingMapTileCache.computeRouteCameraBounds(
            nav.routePolyline, viewport.width.toFloat(), viewport.height.toFloat(), 256f * tileScale
        ) ?: return@LaunchedEffect
        follow = false
        cameraLat = fit.first
        cameraLon = fit.second
        zoom = fit.third
        delay(OVERVIEW_MS)
        zoom = FOLLOW_ZOOM
        follow = true
    }
    // Kéo bản đồ xong mà xe đang chạy thì tự bám lại xe, khỏi phải bấm thêm nút.
    LaunchedEffect(lastTouchMs, state.isMoving) {
        if (follow || lastTouchMs == 0L || !state.isMoving) return@LaunchedEffect
        delay(RETURN_TO_CAR_MS)
        zoom = FOLLOW_ZOOM
        follow = true
    }

    // Chưa có dữ liệu đường hoặc lộ trình thì vẫn dùng bản đồ phẳng, để không hiện khung trống.
    val roadView = prefs.roadView3d && follow && hasFix && (roadMap != null || nav.isRouteActive)
    val headingUp = follow && nav.isRouteActive
    val heading = smoothHeading(if (nav.isRouteActive || nav.isDemoSimulating) nav.currentHeadingDeg else radar.headingDegrees)
    val rotation = if (headingUp) -heading else 0f
    val latestRotation by rememberUpdatedState(rotation)

    fun zoomBy(delta: Float) {
        zoom = (zoom + delta).coerceIn(5f, 19f)
    }

    Box(modifier.clip(RoundedCornerShape(24.dp)).background(c.card).clipToBounds().onSizeChanged { viewport = it }) {
        if (roadView) RoadScene3d(
            nav, radar, roadMap, vehicle, night, state.speedKmh,
            Modifier.fillMaxSize().padding(bottom = if (nav.isRouteActive) 72.dp else 0.dp),
            topInset = if (nav.isRouteActive) 128.dp else 40.dp
        ) else Box(
            Modifier.fillMaxSize().pointerInput(tileScale) {
                detectTransformGestures { _, pan, pinch, _ ->
                    if (pinch > 0f && pinch != 1f) zoomBy(log2(pinch))
                    val z = floor(zoom).toInt()
                    val tilePx = 256.0 * tileScale * 2.0.pow((zoom - z).toDouble())
                    val rad = Math.toRadians(-latestRotation.toDouble())
                    val dx = pan.x * cos(rad) - pan.y * sin(rad)
                    val dy = pan.x * sin(rad) + pan.y * cos(rad)
                    val (tx, ty) = DrivingMapTileCache.latLonToTileFloat(cameraLat, cameraLon, z)
                    val (lat, lon) = DrivingMapTileCache.tileFloatToLatLon(tx - dx / tilePx, ty - dy / tilePx, z)
                    cameraLat = lat
                    cameraLon = lon
                    follow = false
                    lastTouchMs = System.currentTimeMillis()
                }
            }
        ) {
            DrivingMapCanvas(
                modifier = Modifier.fillMaxSize(),
                navState = nav,
                radarState = radar,
                vehicleType = vehicle,
                liveUserLat = nav.currentLat,
                liveUserLon = nav.currentLon,
                hasRealLocationFix = hasFix,
                cameraLat = cameraLat,
                cameraLon = cameraLon,
                cameraZoom = zoom,
                followMyLocation = follow,
                mapStyle = when {
                    traffic -> DrivingMapStyle.GOOGLE_TRAFFIC
                    night -> DrivingMapStyle.DARK_NAV
                    else -> DrivingMapStyle.GOOGLE_ROAD
                },
                is3dPerspective = headingUp,
                mapRotation = rotation,
                smoothHeading = heading,
                radarPulse = 1f,
                tileTick = tileTick,
                tileScale = tileScale
            )
        }

        val step = nav.nextStep
        if (nav.isRouteActive && step != null) {
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().padding(10.dp)
                    .clip(RoundedCornerShape(20.dp)).background(Color(0xFF0B7A43)).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ManeuverIcon(step.maneuver, 52.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        DrivingRouteEngine.formatDistanceShort(nav.distanceToNextManeuverMeters),
                        fontSize = 32.sp, lineHeight = 34.sp, fontWeight = FontWeight.Black, color = Color.White
                    )
                    Text(step.shortHeadline(), fontSize = 20.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        Column(
            Modifier.align(Alignment.CenterEnd).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!follow) RoundButton(Icons.Outlined.MyLocation, "Về vị trí xe", 56.dp, c.accent, c.onAccent) {
                zoom = FOLLOW_ZOOM
                follow = true
            }
            RoundButton(
                if (prefs.roadView3d) Icons.Outlined.Map else Icons.Outlined.ViewInAr, if (prefs.roadView3d) "Xem bản đồ" else "Xem đường 3D", 56.dp, c.card
            ) {
                follow = true
                onUpdatePrefs { it.copy(roadView3d = !it.roadView3d) }
            }
            if (!roadView) {
                RoundButton(Icons.Outlined.Add, "Phóng to", 56.dp, c.card) { zoomBy(1f) }
                RoundButton(Icons.Outlined.Remove, "Thu nhỏ", 56.dp, c.card) { zoomBy(-1f) }
                RoundButton(
                    Icons.Outlined.Traffic, if (traffic) "Tắt lớp giao thông" else "Bật lớp giao thông", 56.dp,
                    if (traffic) c.accent else c.card, if (traffic) c.onAccent else c.text
                ) { onUpdatePrefs { it.copy(showTraffic = !it.showTraffic) } }
            }
        }

        val coming = radar.upcomingAlerts.filter { it.distanceMeters >= 10 }.take(3)
        if (roadView && coming.isNotEmpty()) Column(
            Modifier.align(Alignment.CenterStart).padding(10.dp).clip(RoundedCornerShape(20.dp)).background(c.card.copy(alpha = 0.92f)).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            coming.forEach { point ->
                val (visual, badge) = mapHazardToVisual(point.type, point.speedLimitKmh)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VnRoadSignGraphic(visual, badge, 38.dp, junctionExits = point.junctionExits)
                    Text("${point.distanceMeters} m", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.text)
                }
            }
        }

        if (nav.isRouteActive) {
            Row(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().background(c.card).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    val minutes = (nav.remainingDurationSec / 60).coerceAtLeast(1)
                    val arrival = clockText(System.currentTimeMillis() + nav.remainingDurationSec * 1000L)
                    Text(
                        "Đến lúc $arrival · ${durationText(minutes)} · ${DrivingRouteEngine.formatDistanceShort(nav.remainingDistanceMeters)}",
                        fontSize = 21.sp, fontWeight = FontWeight.Bold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Label(nav.destinationLabel)
                }
                WideButton("Dừng", icon = Icons.Outlined.Close, background = c.danger, tint = Color.White) { DrivingRouteEngine.clearRoute() }
            }
        } else {
            val place = when {
                !hasFix -> "Đang chờ GPS…"
                else -> nav.currentStreetName.ifBlank { radar.detectedRoadName }.ifBlank { nav.currentAddressLabel }
            }
            if (place.isNotBlank()) Text(
                place,
                Modifier.align(Alignment.BottomStart).padding(12.dp).clip(RoundedCornerShape(14.dp)).background(c.card)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Xoay theo đường ngắn nhất, để hướng 359° sang 1° không quay trọn một vòng. */
@Composable
private fun smoothHeading(target: Float): Float {
    var unwrapped by remember { mutableFloatStateOf(target) }
    LaunchedEffect(target) {
        val turn = ((target - unwrapped) % 360f + 540f) % 360f - 180f
        unwrapped += turn
    }
    return animateFloatAsState(unwrapped, tween(400), label = "driving_heading").value
}

private const val FOLLOW_ZOOM = 16.5f
private const val OVERVIEW_MS = 6_000L
private const val RETURN_TO_CAR_MS = 10_000L

// endregion

// region Nhạc và cuộc gọi

@Composable
private fun MusicCard(media: MediaPlaybackSnapshot, notificationAccess: Boolean, actions: DexDrivingActions, modifier: Modifier) {
    val c = LocalDrivingColors.current
    val art = remember(media.artwork) { media.artwork?.asImageBitmap() }
    DrivingCard(modifier) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = actions::openMusicApp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.size(60.dp).clip(RoundedCornerShape(16.dp)).background(c.button), contentAlignment = Alignment.Center) {
                if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(Icons.Outlined.MusicNote, null, Modifier.size(32.dp), tint = c.muted)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (media.hasActiveSession) media.title else "Mở nhạc",
                    fontSize = 19.sp, fontWeight = FontWeight.Bold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Label(if (media.hasActiveSession) media.artist else "Chạm để mở")
            }
        }
        Spacer(Modifier.weight(1f, fill = false).height(10.dp))
        if (notificationAccess) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                RoundButton(Icons.Outlined.SkipPrevious, "Bài trước", 60.dp) { actions.mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                RoundButton(
                    if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    if (media.isPlaying) "Tạm dừng" else "Phát", 76.dp, c.accent, c.onAccent
                ) { actions.mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                RoundButton(Icons.Outlined.SkipNext, "Bài tiếp", 60.dp) { actions.mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT) }
            }
        } else {
            WideButton("Cấp quyền thông báo", Modifier.fillMaxWidth(), background = c.accent, tint = c.onAccent, onClick = actions::openNotificationAccess)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            WideButton("Nhỏ", Modifier.weight(1f), Icons.Outlined.VolumeDown) { actions.stepVolume(-1) }
            WideButton("To", Modifier.weight(1f), Icons.Outlined.VolumeUp) { actions.stepVolume(1) }
        }
    }
}

/** Bản một hàng cho màn dọc, để dành chỗ cho bản đồ. */
@Composable
private fun CompactMusicCard(media: MediaPlaybackSnapshot, notificationAccess: Boolean, actions: DexDrivingActions) {
    val c = LocalDrivingColors.current
    DrivingCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = actions::openMusicApp)) {
                Text(
                    if (media.hasActiveSession) media.title else "Mở nhạc",
                    fontSize = 19.sp, fontWeight = FontWeight.Bold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Label(if (media.hasActiveSession) media.artist else "Chạm để mở")
            }
            if (notificationAccess) {
                RoundButton(Icons.Outlined.SkipPrevious, "Bài trước", 52.dp) { actions.mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                RoundButton(
                    if (media.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    if (media.isPlaying) "Tạm dừng" else "Phát", 60.dp, c.accent, c.onAccent
                ) { actions.mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                RoundButton(Icons.Outlined.SkipNext, "Bài tiếp", 52.dp) { actions.mediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT) }
            } else {
                WideButton("Cấp quyền", background = c.accent, tint = c.onAccent, onClick = actions::openNotificationAccess)
            }
        }
    }
}

@Composable
private fun CompactContacts(contacts: List<DrivingContact>, canAdd: Boolean, actions: DexDrivingActions) {
    val showAdd = canAdd && contacts.size < DrivingPrefs.MAX_CONTACTS
    if (contacts.isEmpty() && !showAdd) return
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        contacts.forEach { contact ->
            WideButton(contact.name, Modifier.weight(1f), background = LocalDrivingColors.current.card) { actions.call(contact) }
        }
        if (showAdd) RoundButton(Icons.Outlined.PersonAdd, "Thêm số quen", 56.dp, onClick = actions::pickContact)
    }
}

@Composable
private fun CallCard(
    call: DrivingCall?,
    contacts: List<DrivingContact>,
    notificationAccess: Boolean,
    canAdd: Boolean,
    actions: DexDrivingActions,
    modifier: Modifier
) {
    val c = LocalDrivingColors.current
    if (call != null) {
        DrivingCard(modifier, background = if (call.isIncoming) c.good else null) {
            val text = if (call.isIncoming) Color.White else c.text
            Label(if (call.isIncoming) "Cuộc gọi đến · ${call.appName}" else "Đang gọi · ${call.appName}", color = text)
            Text(call.caller, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f, fill = false).height(12.dp))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                if (call.isIncoming) WideButton(
                    "Nghe", Modifier.weight(1f).height(76.dp), Icons.Outlined.Call, Color.White, Color(0xFF166534), actions::answerCall
                )
                if (call.hangUp != null) WideButton(
                    if (call.isIncoming) "Từ chối" else "Kết thúc", Modifier.weight(1f).height(76.dp),
                    Icons.Outlined.CallEnd, c.danger, Color.White, actions::endCall
                )
            }
        }
        return
    }
    DrivingCard(modifier) {
        Text("Gọi nhanh", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = c.text)
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            contacts.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    pair.forEach { contact -> WideButton(contact.name, Modifier.weight(1f)) { actions.call(contact) } }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (contacts.size < DrivingPrefs.MAX_CONTACTS && canAdd) {
                WideButton("Thêm số quen", Modifier.fillMaxWidth(), Icons.Outlined.PersonAdd, onClick = actions::pickContact)
            } else if (contacts.isEmpty()) {
                Label("Thêm số quen khi xe dừng")
            }
            if (!notificationAccess) Text("Cần quyền thông báo để nghe máy tại đây", fontSize = 15.sp, color = c.muted)
        }
    }
}

// endregion

// region Thanh nút dưới

private data class DockItem(val label: String, val icon: ImageVector, val highlighted: Boolean = false, val onClick: () -> Unit)

@Composable
private fun Dock(
    state: DrivingCopilotState,
    prefs: DrivingPrefsState,
    settings: PixdeskSettings,
    stacked: Boolean,
    modifier: Modifier,
    actions: DexDrivingActions,
    onOpen: (DrivingPanel) -> Unit
) {
    val c = LocalDrivingColors.current
    val moving = state.isMoving
    val items = buildList {
        add(DockItem(if (state.listening) "Đang nghe" else "Ra lệnh", Icons.Outlined.Mic, highlighted = true, onClick = actions::listen))
        // Xe chạy thì ô tìm kiếm nhường chỗ cho giọng nói; các điểm hay đến vẫn chỉ cần một chạm.
        if (!moving) add(DockItem("Tìm nơi đến", Icons.Outlined.Search) { onOpen(DrivingPanel.SEARCH) })
        if (settings.drivingHomeAddress.isNotBlank()) add(DockItem("Về nhà", Icons.Outlined.Home) { actions.navigateTo(settings.drivingHomeAddress) })
        if (settings.drivingWorkAddress.isNotBlank()) add(DockItem("Công ty", Icons.Outlined.WorkOutline) { actions.navigateTo(settings.drivingWorkAddress) })
        add(DockItem("Trạm xăng", Icons.Outlined.LocalGasStation) { actions.navigateTo(DrivingNearbyPlace.FUEL.query) })
        if (stacked && !moving) add(DockItem("Giá xăng", Icons.Outlined.Sell) { onOpen(DrivingPanel.FUEL) })
        add(DockItem("Bãi đỗ", Icons.Outlined.LocalParking) { actions.navigateTo(DrivingNearbyPlace.PARKING.query) })
        // Đang chạy thì nghe tin thay vì đọc chữ.
        add(DockItem("Tin mới", Icons.Outlined.Newspaper) { if (moving) actions.readNews() else onOpen(DrivingPanel.TODAY) })
        add(DockItem("Gemini", Icons.Outlined.AutoAwesome, onClick = actions::openGemini))
        if (!moving) add(DockItem("Đồng hồ xe", Icons.Outlined.Speed) { onOpen(DrivingPanel.CAR); actions.connectObd() })
        add(DockItem("Google Maps", Icons.Outlined.Map, onClick = actions::openGoogleMaps))
        if (!moving) {
            add(
                if (prefs.parkedCar == null) DockItem("Nhớ chỗ đỗ", Icons.Outlined.PushPin, onClick = actions::saveParkedCar)
                else DockItem("Tìm xe", Icons.Outlined.DirectionsCar, onClick = actions::navigateToParkedCar)
            )
            add(DockItem("Cài đặt", Icons.Outlined.Settings) { onOpen(DrivingPanel.SETTINGS) })
        }
        add(DockItem("Thoát", Icons.Outlined.Close, onClick = actions::exit))
    }
    val rows = if (stacked) items.chunked(5) else listOf(items)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                row.forEach { item ->
                    Column(
                        Modifier.weight(1f).height(if (stacked) 68.dp else 84.dp).clip(RoundedCornerShape(20.dp))
                            .background(if (item.highlighted) c.accent else c.card).clickable(onClick = item.onClick),
                        Arrangement.Center, Alignment.CenterHorizontally
                    ) {
                        val tint = if (item.highlighted) c.onAccent else c.text
                        Icon(item.icon, null, Modifier.size(if (stacked) 28.dp else 34.dp), tint = tint)
                        Text(
                            item.label, fontSize = if (stacked) 12.sp else if (items.size > 10) 13.sp else 15.sp, fontWeight = FontWeight.SemiBold, color = tint,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                repeat(if (stacked) 5 - row.size else 0) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// endregion

// region Bảng tìm kiếm và cài đặt

/** Vẽ ngay trong màn này thay vì dùng Dialog, để giữ đúng tỷ lệ phóng và luôn nằm trên màn rời. */
@Composable
private fun PanelFrame(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalDrivingColors.current
    Box(
        Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = onClose)
            .imePadding().padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.card)
                .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = c.text)
                RoundButton(Icons.Outlined.Close, "Đóng", 56.dp, onClick = onClose)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp), content = content)
        }
    }
}

@Composable
private fun SearchPanel(nav: DrivingNavigationSnapshot, actions: DexDrivingActions, onClose: () -> Unit) {
    val c = LocalDrivingColors.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var query by remember { mutableStateOf("") }
    fun close() {
        DrivingRouteEngine.clearSearchSuggestions()
        onClose()
    }
    PanelFrame("Tìm nơi đến", ::close) {
        OutlinedTextField(
            query, { query = it; DrivingRouteEngine.searchPlacesAsync(context, it) },
            Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Tên nơi đến hoặc địa chỉ") },
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 20.sp)
        )
        nav.searchSuggestions.take(5).forEach { place ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.button)
                    .clickable { actions.navigateTo(place); close() }.padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(place.title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val distance = place.distanceMeters?.let { DrivingRouteEngine.formatDistanceShort(it) }
                Label(listOfNotNull(distance, place.subtitle.takeIf { it.isNotBlank() }).joinToString(" · "))
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            listOf(DrivingNearbyPlace.CHARGING, DrivingNearbyPlace.HOSPITAL).forEach { place ->
                WideButton(place.label, Modifier.weight(1f)) { actions.navigateTo(place.query); close() }
            }
        }
        if (query.isNotBlank()) WideButton("Chỉ đường", Modifier.fillMaxWidth(), Icons.Outlined.Directions, c.accent, c.onAccent) {
            actions.navigateTo(query)
            close()
        }
    }
}

/** Giá của loại nhiên liệu hợp với xe, luôn kèm ngày để người lái biết giá mới hay cũ. */
@Composable
private fun FuelCard(fuel: FuelPriceBoard, prefs: DrivingPrefsState, vehicle: DrivingVehicleType, now: Long, onClick: () -> Unit) {
    val c = LocalDrivingColors.current
    val main = fuel.mainFor(vehicle)
    DrivingCard(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick)) {
        Label(main?.name ?: "Giá xăng dầu")
        Text(
            main?.let { "${formatDong(it.forZone(prefs.fuelZone2))} đ" } ?: if (fuel.loading) "Đang tải…" else "Chưa có",
            fontSize = 26.sp, fontWeight = FontWeight.Bold, color = c.text
        )
        if (main != null) FuelDate(fuel, now, short = true)
    }
}

@Composable
private fun FuelDate(fuel: FuelPriceBoard, now: Long, short: Boolean = false) {
    val date = fuel.priceDate ?: return
    val old = fuel.isOld(now)
    Label(
        when {
            old && short -> "Giá cũ, ngày ${date.dayOfMonth}/${date.monthValue}"
            old -> "Dữ liệu cũ: nguồn cập nhật lần cuối ngày ${date.dayOfMonth}/${date.monthValue}/${date.year}"
            short -> "Ngày ${date.dayOfMonth}/${date.monthValue}"
            else -> "Nguồn cập nhật ngày ${date.dayOfMonth}/${date.monthValue}/${date.year}"
        },
        color = if (old) LocalDrivingColors.current.warningText else LocalDrivingColors.current.muted
    )
}

@Composable
private fun FuelPanel(
    fuel: FuelPriceBoard,
    prefs: DrivingPrefsState,
    now: Long,
    onUpdatePrefs: ((DrivingPrefsState) -> DrivingPrefsState) -> Unit,
    actions: DexDrivingActions,
    onClose: () -> Unit
) {
    val c = LocalDrivingColors.current
    PanelFrame("Giá xăng dầu", onClose) {
        ChoiceRow("Khu vực", listOf(false, true), prefs.fuelZone2, { if (it) "Vùng 2" else "Vùng 1" }) { zone2 -> onUpdatePrefs { it.copy(fuelZone2 = zone2) } }
        Text(
            "Vùng 2 là vùng xa kho xăng dầu, giá cao hơn. Giá tính theo lít.",
            fontSize = 15.sp, color = c.muted
        )
        fuel.prices.forEach { price ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.button).padding(horizontal = 16.dp, vertical = 12.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically
            ) {
                Text(price.name, Modifier.weight(1f), fontSize = 19.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${formatDong(price.forZone(prefs.fuelZone2))} đ", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c.text)
            }
        }
        if (fuel.prices.isNotEmpty()) {
            FuelDate(fuel, now)
            Label("Nguồn: ${fuel.source}")
        }
        if (fuel.lastCheckFailed) Label("Lần tải vừa rồi không được. Hãy kiểm tra mạng.", color = c.warningText)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            WideButton(if (fuel.loading) "Đang tải…" else "Cập nhật", Modifier.weight(1f), Icons.Outlined.Refresh, onClick = actions::refreshFuelPrices)
            WideButton("Tới trạm gần nhất", Modifier.weight(1f), Icons.Outlined.LocalGasStation, c.accent, c.onAccent) {
                actions.navigateTo(DrivingNearbyPlace.FUEL.query)
                onClose()
            }
        }
    }
}

/** Thời tiết quanh xe và tin giao thông mới nhất, mỗi tin kèm giờ đăng. */
@Composable
private fun TodayPanel(news: DrivingNewsBoard, weather: DrivingWeatherReport?, now: Long, actions: DexDrivingActions, onClose: () -> Unit) {
    val c = LocalDrivingColors.current
    PanelFrame("Hôm nay", onClose) {
        if (weather == null) {
            Label("Chưa có thời tiết: cần mạng và vị trí GPS.")
        } else {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.button).padding(16.dp)) {
                Text(weather.short, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = c.text)
                Label("Cảm giác ${weather.feelsLike}° · Gió ${weather.windKmh} km/h · Mưa trong 6 giờ tới ${weather.rainChance}%")
            }
        }
        if (news.items.isNotEmpty() && news.today(now).isEmpty()) Label("Chưa có tin mới của hôm nay", color = c.warningText)
        news.items.take(12).forEach { item ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.button)
                    .clickable { actions.openLink(item.link) }.padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(item.title, fontSize = 18.sp, lineHeight = 24.sp, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Label("${item.source} · ${drivingTimeLabel(item.publishedAtMs, now)}")
            }
        }
        if (news.checkedAtMs > 0) Label("Kiểm tra lúc ${drivingTimeLabel(news.checkedAtMs, now)}. Thời tiết: Open-Meteo.")
        if (news.lastCheckFailed) Label("Lần tải vừa rồi không được. Hãy kiểm tra mạng.", color = c.warningText)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            WideButton(if (news.loading) "Đang tải…" else "Cập nhật", Modifier.weight(1f), Icons.Outlined.Refresh, onClick = actions::refreshToday)
            WideButton("Đọc to", Modifier.weight(1f), Icons.AutoMirrored.Outlined.VolumeUp, c.accent, c.onAccent, actions::readNews)
        }
    }
}

/** Đồng hồ và mã lỗi đọc từ xe qua bộ ELM327. */
@Composable
private fun CarPanel(obd: ObdState, actions: DexDrivingActions, onClose: () -> Unit) {
    val c = LocalDrivingColors.current
    PanelFrame("Đồng hồ xe", onClose) {
        when (obd.status) {
            ObdState.Status.ON -> {
                Label("Đang nối ${obd.deviceName}")
                listOf(
                    "Vòng tua" to obd.rpm?.let { "$it v/ph" },
                    "Tốc độ" to obd.speedKmh?.let { "$it km/h" },
                    "Nước làm mát" to obd.coolantC?.let { "$it °C" },
                    "Mức nhiên liệu" to obd.fuelPercent?.let { "$it%" },
                    "Điện áp" to obd.volts?.let { "%.1f V".format(Locale.US, it) }
                ).chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                        pair.forEach { (name, value) ->
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(c.button).padding(14.dp)) {
                                Label(name)
                                Text(value ?: "Xe không gửi", fontSize = if (value == null) 18.sp else 28.sp, fontWeight = FontWeight.Bold, color = c.text)
                            }
                        }
                    }
                }
                val faults = obd.faults
                Text(
                    when {
                        faults == null -> "Chưa đọc được mã lỗi"
                        faults.isEmpty() -> "Không có mã lỗi"
                        else -> "Mã lỗi: ${faults.joinToString(", ")}"
                    },
                    fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = if (faults.isNullOrEmpty()) c.text else c.danger
                )
            }
            ObdState.Status.CONNECTING -> Label("Đang nối ${obd.deviceName}…")
            ObdState.Status.OFF -> {
                Text(obd.message.ifBlank { "Cần bộ OBD-II ELM327 Bluetooth đã ghép đôi với điện thoại." }, fontSize = 18.sp, color = c.text)
                obd.devices.take(6).forEach { (address, name) -> WideButton(name, Modifier.fillMaxWidth()) { actions.connectObd(address) } }
                WideButton("Thử lại", Modifier.fillMaxWidth(), Icons.Outlined.Refresh, c.accent, c.onAccent) { actions.connectObd() }
            }
        }
    }
}

@Composable
private fun SettingsPanel(
    state: DrivingCopilotState,
    prefs: DrivingPrefsState,
    settings: PixdeskSettings,
    onUpdatePrefs: ((DrivingPrefsState) -> DrivingPrefsState) -> Unit,
    actions: DexDrivingActions,
    onClose: () -> Unit
) {
    val c = LocalDrivingColors.current
    var home by remember { mutableStateOf(settings.drivingHomeAddress) }
    var work by remember { mutableStateOf(settings.drivingWorkAddress) }
    // Lưu cả khi bảng tự đóng lúc xe lăn bánh.
    DisposableEffect(Unit) {
        onDispose {
            if (home != settings.drivingHomeAddress || work != settings.drivingWorkAddress) {
                actions.updateSettings { it.copy(drivingHomeAddress = home.trim(), drivingWorkAddress = work.trim()) }
            }
        }
    }
    PanelFrame("Cài đặt lái xe", onClose) {
        ToggleRow("Đọc cảnh báo và chỉ đường", settings.drivingVoiceEnabled) { on -> actions.updateSettings { it.copy(drivingVoiceEnabled = on) } }
        if (state.voices.size > 1) ChoiceRow("Giọng đọc, chạm để nghe thử", state.voices, state.voices.firstOrNull { it.id == state.voiceId }, { it?.label.orEmpty() }, perRow = 3) { voice ->
            if (voice != null) actions.chooseVoice(voice.id)
        }
        ToggleRow("Tự đọc tin nhắn mới", prefs.readMessages) { on -> onUpdatePrefs { it.copy(readMessages = on) } }
        ChoiceRow("Giao diện", DrivingThemeMode.entries, prefs.theme, { it.label }) { value -> onUpdatePrefs { it.copy(theme = value) } }
        ChoiceRow(
            "Loại xe", listOf(DrivingVehicleType.CAR, DrivingVehicleType.SUV, DrivingVehicleType.TRUCK, DrivingVehicleType.MOTORBIKE),
            settings.drivingVehicleType, { it.shortLabel }
        ) { value -> actions.updateSettings { it.copy(drivingVehicleType = value) } }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Giới hạn tốc độ", fontSize = 19.sp, color = c.text)
                Label("Dùng khi bản đồ không có số liệu")
            }
            RoundButton(Icons.Outlined.Remove, "Giảm giới hạn", 52.dp) {
                actions.updateSettings { it.copy(drivingSpeedLimitKmh = (it.drivingSpeedLimitKmh - 10).coerceIn(30, 120)) }
            }
            Text("${settings.drivingSpeedLimitKmh}", Modifier.padding(horizontal = 16.dp), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = c.text)
            RoundButton(Icons.Outlined.Add, "Tăng giới hạn", 52.dp) {
                actions.updateSettings { it.copy(drivingSpeedLimitKmh = (it.drivingSpeedLimitKmh + 10).coerceIn(30, 120)) }
            }
        }
        OutlinedTextField(home, { home = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Địa chỉ nhà") })
        OutlinedTextField(work, { work = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Địa chỉ công ty") })
        if (prefs.parkedCar != null) WideButton("Lưu lại chỗ đỗ xe tại đây", Modifier.fillMaxWidth(), Icons.Outlined.PushPin, onClick = actions::saveParkedCar)
        prefs.contacts.forEach { contact ->
            WideButton("Bỏ ${contact.name} khỏi gọi nhanh", Modifier.fillMaxWidth(), Icons.Outlined.PersonRemove) {
                onUpdatePrefs { it.copy(contacts = it.contacts - contact) }
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).clickable { onChange(!checked) },
        Arrangement.SpaceBetween, Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f), fontSize = 19.sp, color = LocalDrivingColors.current.text)
        Switch(checked, onChange)
    }
}

@Composable
private fun <T> ChoiceRow(title: String, options: List<T>, selected: T, label: (T) -> String, perRow: Int = 4, onSelect: (T) -> Unit) {
    val c = LocalDrivingColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontSize = 19.sp, color = c.text)
        options.chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                row.forEach { option ->
                    val on = option == selected
                    WideButton(label(option), Modifier.weight(1f), background = if (on) c.accent else c.button, tint = if (on) c.onAccent else c.text) { onSelect(option) }
                }
                repeat(if (options.size > perRow) perRow - row.size else 0) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// endregion
