package com.flipafk.hub.driving

import android.content.IntentFilter
import android.content.Intent
import android.content.BroadcastReceiver
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.flipafk.hub.model.DrivingVehicleType
import com.flipafk.hub.voice.VietnameseVoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Thanh HUD Lái xe nổi chạy song song NGAY TRÊN GOOGLE MAPS (V1.0.8):
 * - Hiển thị biểu tượng loại xe, đồng hồ tốc độ GPS trực tiếp, biển báo giới hạn tốc độ P.127,
 *   mũi tên dẫn đường (rẽ trái / phải / đi thẳng), tên đường, cảnh báo Camera phạt nguội, Biển báo & Đèn giao thông!
 * - Người đọc giọng nói Tiếng Việt (`vi-VN`) cảnh báo tự động theo lộ trình & khi đến gần biển báo / đèn đỏ / camera / quá tốc độ.
 * - Có thể kéo thả đặt ở bất kỳ góc nào trên màn hình, không che bản đồ dẫn đường!
 */
object DrivingHudOverlayController {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _isRunning = MutableStateFlow(false)
    val isRunningFlow: StateFlow<Boolean> = _isRunning.asStateFlow()

    private var appCtx: Context? = null
    private var wm: WindowManager? = null
    private var hudView: View? = null
    private var hudLp: WindowManager.LayoutParams? = null

    private var vehicleBadge: TextView? = null
    private var speedText: TextView? = null
    private var limitBadge: TextView? = null
    private var alertTitleText: TextView? = null
    private var alertSubText: TextView? = null
    private var voiceBtn: TextView? = null

    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null
    private var radarJob: Job? = null
    private var navJob: Job? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var screenReceiver: BroadcastReceiver? = null

    /** Tắt màn hình mà không dẫn đường thì ngừng GPS, vì thanh nổi không ai nhìn thấy. */
    private fun watchScreen(ctx: Context) {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> if (!DrivingRouteEngine.state.value.isRouteActive) stopGpsListener()
                    Intent.ACTION_SCREEN_ON -> if (locationListener == null) startGpsListener(ctx)
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        runCatching { ContextCompat.registerReceiver(ctx, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }
            .onSuccess { screenReceiver = receiver }
    }

    /** Màn lái xe của Pixdesk đang hiện: ẩn thanh nổi và để màn đó tự đọc cảnh báo. */
    @Volatile private var hidden = false
    @Volatile private var currentSpeedKmh = 0
    @Volatile private var fallbackLimitKmh = 60
    @Volatile private var voiceEnabled = true
    @Volatile private var voiceSpeechRate = 0.85f
    @Volatile private var activeVehicleType = DrivingVehicleType.CAR
    @Volatile private var lastOverSpeedSpokenMs = 0L
    @Volatile private var lastAnyVoiceSpokenMs = 0L
    @Volatile private var lastAlertedHazardId = ""
    @Volatile private var lastSpokenNavCueSeq = 0L
    private val spokenHazardKeys = LinkedHashSet<String>()

    fun start(
        context: Context,
        speedLimitKmh: Int = 60,
        enableVoice: Boolean = true,
        vehicleType: DrivingVehicleType = DrivingVehicleType.CAR,
        voiceRate: Float = 0.85f
    ): Boolean {
        val ctx = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(ctx)) {
            Toast.makeText(ctx, "Bật quyền 'Hiển thị trên ứng dụng khác' để chạy HUD nổi cùng Google Maps", Toast.LENGTH_LONG).show()
            return false
        }
        appCtx = ctx
        fallbackLimitKmh = speedLimitKmh.coerceIn(40, 120)
        voiceEnabled = enableVoice
        voiceSpeechRate = voiceRate.coerceIn(0.72f, 1.05f)
        activeVehicleType = vehicleType
        VietnamTrafficRadarEngine.setActiveVehicleType(vehicleType)
        spokenHazardKeys.clear()

        mainHandler.post {
            showHudWindow(ctx)
            vehicleBadge?.text = vehicleGlyph(activeVehicleType)
            initTts(ctx)
            startGpsListener(ctx)
            watchScreen(ctx)
            observeStreams()
            _isRunning.value = true
        }
        return true
    }

    fun setHidden(hide: Boolean) {
        if (hidden == hide) return
        hidden = hide
        mainHandler.post { hudView?.visibility = if (hidden) View.GONE else View.VISIBLE }
    }

    fun updateVehicleType(vehicleType: DrivingVehicleType) {
        activeVehicleType = vehicleType
        VietnamTrafficRadarEngine.setActiveVehicleType(vehicleType)
        spokenHazardKeys.clear()
        mainHandler.post {
            vehicleBadge?.text = vehicleGlyph(vehicleType)
        }
    }

    fun updateVoiceRate(rate: Float) {
        voiceSpeechRate = rate.coerceIn(0.72f, 1.05f)
        mainHandler.post {
            runCatching { tts?.setSpeechRate(voiceSpeechRate) }
        }
    }

    fun stop() {
        mainHandler.post {
            radarJob?.cancel()
            radarJob = null
            navJob?.cancel()
            navJob = null
            stopGpsListener()
            screenReceiver?.let { r -> runCatching { appCtx?.unregisterReceiver(r) } }
            screenReceiver = null
            runCatching {
                tts?.stop()
                tts?.shutdown()
            }
            tts = null
            ttsReady = false
            val v = hudView
            val manager = wm
            if (v != null && manager != null) {
                runCatching { manager.removeViewImmediate(v) }
            }
            hudView = null
            hudLp = null
            wm = null
            _isRunning.value = false
        }
    }

    private fun vehicleGlyph(type: DrivingVehicleType): String = when (type) {
        DrivingVehicleType.CAR -> "🚗"
        DrivingVehicleType.MOTORBIKE -> "🏍"
        DrivingVehicleType.TRUCK -> "🚚"
        DrivingVehicleType.SUV -> "🚙"
        DrivingVehicleType.ARROW -> "➤"
    }

    private fun initTts(ctx: Context) {
        runCatching { tts?.shutdown() }
        var local: TextToSpeech? = null
        local = TextToSpeech(ctx) { status ->
            val engine = local
            if (status == TextToSpeech.SUCCESS && engine != null) {
                if (!VietnameseVoice.apply(engine, ctx)) runCatching { engine.setLanguage(Locale.getDefault()) }
                runCatching { engine.setSpeechRate(voiceSpeechRate) }
                tts = engine
                ttsReady = true
            }
        }
    }

    private fun speak(text: String, isCritical: Boolean = false) {
        if (hidden || !voiceEnabled || !ttsReady || text.isBlank() || DrivingCopilot.isActive) return
        val now = System.currentTimeMillis()
        val minGap = if (isCritical) 3_500L else 7_000L
        if (now - lastAnyVoiceSpokenMs < minGap) return
        lastAnyVoiceSpokenMs = now
        runCatching {
            tts?.setSpeechRate(voiceSpeechRate)
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pixdesk_hud_${now}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGpsListener(ctx: Context) {
        stopGpsListener()
        val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        locationManager = lm
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val kmh = if (location.hasSpeed()) (location.speed * 3.6f).roundToInt().coerceAtLeast(0) else 0
                currentSpeedKmh = kmh
                val bearing = if (location.hasBearing()) location.bearing else null
                VietnamTrafficRadarEngine.updateLocation(location.latitude, location.longitude, bearing)
                DrivingRouteEngine.updateLiveGps(location.latitude, location.longitude, bearing, kmh)
                mainHandler.post {
                    updateHudUi(VietnamTrafficRadarEngine.state.value, DrivingRouteEngine.state.value)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        locationListener = listener
        runCatching {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1100L, 2f, listener, Looper.getMainLooper())
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 4000L, 15f, listener, Looper.getMainLooper())
            }
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null) {
                VietnamTrafficRadarEngine.updateLocation(last.latitude, last.longitude)
                DrivingRouteEngine.updateLiveGps(last.latitude, last.longitude, null, 0)
            }
        }
    }

    private fun stopGpsListener() {
        val lm = locationManager
        val l = locationListener
        if (lm != null && l != null) {
            runCatching { lm.removeUpdates(l) }
        }
        locationManager = null
        locationListener = null
    }

    private fun observeStreams() {
        radarJob?.cancel()
        navJob?.cancel()
        radarJob = scope.launch {
            VietnamTrafficRadarEngine.state.collect { snap ->
                updateHudUi(snap, DrivingRouteEngine.state.value)
            }
        }
        navJob = scope.launch {
            DrivingRouteEngine.state.collect { nav ->
                if (nav.voiceCueSeq > lastSpokenNavCueSeq && nav.latestVoiceCue.isNotBlank()) {
                    lastSpokenNavCueSeq = nav.voiceCueSeq
                    speak(nav.latestVoiceCue)
                }
                updateHudUi(VietnamTrafficRadarEngine.state.value, nav)
            }
        }
    }

    private fun updateHudUi(snap: TrafficRadarSnapshot, nav: DrivingNavigationSnapshot) {
        val effectiveSpeed = if (nav.isDemoSimulating && nav.simulatedSpeedKmh > 0) nav.simulatedSpeedKmh else currentSpeedKmh
        val activeLimit = snap.detectedRoadMaxSpeedKmh ?: fallbackLimitKmh
        val overSpeed = effectiveSpeed >= activeLimit + 3

        speedText?.text = "$effectiveSpeed"
        speedText?.setTextColor(if (overSpeed) Color.parseColor("#FF453A") else Color.WHITE)
        limitBadge?.text = "$activeLimit"

        val cam = snap.nearestCamera
        val light = snap.nearestTrafficLight
        val sign = snap.nearestRoadSign
        val prox = snap.activeProximityAlert
        val nextStep = nav.nextStep
        val roadName = snap.detectedRoadName.ifBlank { nav.currentStreetName }
        val now = System.currentTimeMillis()
        val vehicle = activeVehicleType

        when {
            overSpeed -> {
                alertTitleText?.text = "VƯỢT TỐC ĐỘ +${effectiveSpeed - activeLimit} km/h"
                alertTitleText?.setTextColor(Color.parseColor("#FF453A"))
                alertSubText?.text = "${vehicle.shortLabel} · Giới hạn $activeLimit km/h"
                if (now - lastOverSpeedSpokenMs >= 20_000L) {
                    lastOverSpeedSpokenMs = now
                    speak(
                        VietnamTrafficRadarEngine.buildOverspeedVoicePrompt(effectiveSpeed, activeLimit, vehicle),
                        isCritical = true
                    )
                }
            }
            prox != null -> {
                val isUrgentNear = prox.distanceMeters <= 45
                val iconPrefix = when (prox.type) {
                    TrafficHazardType.SPEED_CAMERA -> "📷"
                    TrafficHazardType.TRAFFIC_LIGHT -> "🚦"
                    TrafficHazardType.JUNCTION -> "✚"
                    TrafficHazardType.NO_CARS, TrafficHazardType.NO_MOTORBIKES, TrafficHazardType.NO_TRUCKS,
                    TrafficHazardType.HEIGHT_WEIGHT_LIMIT, TrafficHazardType.NO_OVERTAKING,
                    TrafficHazardType.NO_STOP_PARK, TrafficHazardType.NO_PARKING,
                    TrafficHazardType.NO_ENTRY, TrafficHazardType.NO_LEFT_TURN,
                    TrafficHazardType.NO_UTURN, TrafficHazardType.STOP_SIGN -> "⛔"
                    else -> "⚠"
                }
                alertTitleText?.text = "$iconPrefix Còn ${prox.distanceMeters} m"
                alertTitleText?.setTextColor(
                    Color.parseColor(if (isUrgentNear) "#FF453A" else if (prox.distanceMeters <= 100) "#FF9F0A" else "#FFD60A")
                )
                alertSubText?.text = prox.name
                val movingOrDemo = nav.isDemoSimulating || effectiveSpeed >= 5
                val key = "${vehicle.id}_${prox.id}"
                if (movingOrDemo &&
                    key !in spokenHazardKeys &&
                    VietnamTrafficRadarEngine.shouldAutoSpeakHazard(prox, vehicle, effectiveSpeed)
                ) {
                    spokenHazardKeys.add(key)
                    if (spokenHazardKeys.size > 36) {
                        spokenHazardKeys.iterator().let { it.next(); it.remove() }
                    }
                    lastAlertedHazardId = key
                    speak(
                        VietnamTrafficRadarEngine.buildProximityVoicePrompt(prox, activeLimit, vehicle),
                        isCritical = prox.type.isCriticalSafety
                    )
                }
            }
            cam != null && cam.distanceMeters <= 500 -> {
                alertTitleText?.text = "📷 Camera · ${cam.distanceMeters}m"
                alertTitleText?.setTextColor(Color.parseColor("#FF9F0A"))
                alertSubText?.text = cam.name
            }
            light != null && light.distanceMeters <= 220 -> {
                alertTitleText?.text = "🚦 Đèn giao thông · ${light.distanceMeters}m"
                alertTitleText?.setTextColor(Color.parseColor("#FFD60A"))
                alertSubText?.text = light.name
            }
            sign != null && sign.distanceMeters <= 200 -> {
                alertTitleText?.text = "⚠ Biển báo · ${sign.distanceMeters} m"
                alertTitleText?.setTextColor(Color.parseColor("#FACC15"))
                alertSubText?.text = sign.name
            }
            nav.isRouteActive && nextStep != null -> {
                alertTitleText?.text = "${nextStep.maneuver.arrowSymbol} ${DrivingRouteEngine.formatDistanceShort(nav.distanceToNextManeuverMeters)} · ${nextStep.maneuver.viAction}"
                alertTitleText?.setTextColor(Color.parseColor("#38BDF8"))
                alertSubText?.text = nextStep.roadName.ifBlank { roadName.ifBlank { nav.destinationLabel } }
            }
            else -> {
                alertTitleText?.text = roadName.ifBlank { "HUD Lái xe · ${vehicle.shortLabel}" }
                alertTitleText?.setTextColor(Color.parseColor("#30D158"))
                alertSubText?.text = if (cam != null) {
                    "Cam: ${cam.distanceMeters}m · ${snap.lightsInAreaCount} đèn · ${snap.signsInAreaCount} biển"
                } else {
                    snap.sourceLabel
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showHudWindow(ctx: Context) {
        if (hudView != null) return
        val manager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = manager
        val d = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(9), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0B0E14"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#38FFFFFF"))
            }
        }

        // Biểu tượng loại xe đang lái
        val vTv = TextView(ctx).apply {
            text = vehicleGlyph(activeVehicleType)
            textSize = 15f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1E293B"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) }
        }
        vehicleBadge = vTv
        root.addView(vTv)

        // Tốc độ GPS lớn
        val speedCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, dp(8), 0)
        }
        val spTv = TextView(ctx).apply {
            text = "0"
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val unitTv = TextView(ctx).apply {
            text = "km/h"
            textSize = 8.5f
            setTextColor(Color.parseColor("#9CA3AF"))
        }
        speedText = spTv
        speedCol.addView(spTv)
        speedCol.addView(unitTv)
        root.addView(speedCol)

        // Biển báo tròn P.127 giới hạn tốc độ
        val limTv = TextView(ctx).apply {
            text = "$fallbackLimitKmh"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0F172A"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(dp(3), Color.parseColor("#DC2626"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) }
        }
        limitBadge = limTv
        root.addView(limTv)

        // Hướng dẫn lộ trình / Camera / Đèn đỏ / Biển báo / Tên đường
        val infoCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(162), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val tTv = TextView(ctx).apply {
            text = "HUD Lái xe · Pixdesk"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#30D158"))
            maxLines = 1
        }
        val sTv = TextView(ctx).apply {
            text = "Đang định vị GPS & quét biển báo..."
            textSize = 9.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = 1
        }
        alertTitleText = tTv
        alertSubText = sTv
        infoCol.addView(tTv)
        infoCol.addView(sTv)
        root.addView(infoCol)

        // Nút bật/tắt giọng đọc
        val vBtn = TextView(ctx).apply {
            text = if (voiceEnabled) "🔊" else "🔇"
            textSize = 12.5f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2A303C"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(5) }
            setOnClickListener {
                voiceEnabled = !voiceEnabled
                text = if (voiceEnabled) "🔊" else "🔇"
            }
        }
        voiceBtn = vBtn
        root.addView(vBtn)

        // Nút đóng HUD
        val closeBtn = TextView(ctx).apply {
            text = "✕"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#3F2326"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(5) }
            setOnClickListener { stop() }
        }
        root.addView(closeBtn)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(42)
        }

        // Hỗ trợ kéo thả thanh HUD mượt mà sang bất kỳ vị trí nào
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        root.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = lp.x
                    startY = lp.y
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downRawX).toInt()
                    val dy = (ev.rawY - downRawY).toInt()
                    if (kotlin.math.abs(dx) > 6 || kotlin.math.abs(dy) > 6) {
                        lp.x = startX + dx
                        lp.y = (startY + dy).coerceAtLeast(dp(12))
                        runCatching { manager.updateViewLayout(root, lp) }
                        true
                    } else false
                }
                else -> false
            }
        }

        runCatching {
            root.visibility = if (hidden) View.GONE else View.VISIBLE
            manager.addView(root, lp)
            hudView = root
            hudLp = lp
        }
    }
}
