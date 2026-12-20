package com.flipafk.hub.driving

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
 * Thanh HUD Lái xe nổi phong cách Apple chạy song song NGAY TRÊN GOOGLE MAPS:
 * - Hiển thị tốc độ GPS trực tiếp, biển báo giới hạn tốc độ P.127, cảnh báo Camera phạt nguội & Đèn tín hiệu giao thông!
 * - Người đọc giọng nói Tiếng Việt (`vi-VN`) cảnh báo tự động khi đến gần camera / đèn đỏ / vượt tốc độ.
 * - Có thể kéo thả đặt ở bất kỳ góc nào trên màn hình Google Maps, không che bản đồ dẫn đường!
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

    private var speedText: TextView? = null
    private var limitBadge: TextView? = null
    private var alertTitleText: TextView? = null
    private var alertSubText: TextView? = null
    private var voiceBtn: TextView? = null

    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null
    private var radarJob: Job? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    @Volatile private var currentSpeedKmh = 0
    @Volatile private var fallbackLimitKmh = 60
    @Volatile private var voiceEnabled = true
    @Volatile private var lastOverSpeedSpokenMs = 0L
    @Volatile private var lastAlertedHazardId = ""
    @Volatile private var lastAlertedHazardMs = 0L

    fun start(context: Context, speedLimitKmh: Int = 60, enableVoice: Boolean = true): Boolean {
        val ctx = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !Settings.canDrawOverlays(ctx)) {
            Toast.makeText(ctx, "Bật quyền 'Hiển thị trên ứng dụng khác' để chạy HUD nổi cùng Google Maps", Toast.LENGTH_LONG).show()
            return false
        }
        appCtx = ctx
        fallbackLimitKmh = speedLimitKmh.coerceIn(40, 120)
        voiceEnabled = enableVoice

        mainHandler.post {
            showHudWindow(ctx)
            initTts(ctx)
            startGpsListener(ctx)
            observeRadar()
            _isRunning.value = true
        }
        return true
    }

    fun stop() {
        mainHandler.post {
            radarJob?.cancel()
            radarJob = null
            stopGpsListener()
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

    private fun initTts(ctx: Context) {
        runCatching { tts?.shutdown() }
        var local: TextToSpeech? = null
        local = TextToSpeech(ctx) { status ->
            val engine = local
            if (status == TextToSpeech.SUCCESS && engine != null) {
                val res = runCatching { engine.setLanguage(Locale("vi", "VN")) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    runCatching { engine.setLanguage(Locale.getDefault()) }
                }
                runCatching { engine.setSpeechRate(1.04f) }
                tts = engine
                ttsReady = true
            }
        }
    }

    private fun speak(text: String) {
        if (!voiceEnabled || !ttsReady) return
        runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pixdesk_hud_${System.currentTimeMillis()}")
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
                VietnamTrafficRadarEngine.updateLocation(location.latitude, location.longitude)
                mainHandler.post { updateHudUi(VietnamTrafficRadarEngine.state.value) }
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        locationListener = listener
        runCatching {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1200L, 2f, listener, Looper.getMainLooper())
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 4000L, 15f, listener, Looper.getMainLooper())
            }
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (last != null) {
                VietnamTrafficRadarEngine.updateLocation(last.latitude, last.longitude)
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

    private fun observeRadar() {
        radarJob?.cancel()
        radarJob = scope.launch {
            VietnamTrafficRadarEngine.state.collect { snap ->
                updateHudUi(snap)
            }
        }
    }

    private fun updateHudUi(snap: TrafficRadarSnapshot) {
        val activeLimit = snap.detectedRoadMaxSpeedKmh ?: fallbackLimitKmh
        val overSpeed = currentSpeedKmh > activeLimit

        speedText?.text = "$currentSpeedKmh"
        speedText?.setTextColor(if (overSpeed) Color.parseColor("#FF453A") else Color.WHITE)
        limitBadge?.text = "$activeLimit"

        val cam = snap.nearestCamera
        val light = snap.nearestTrafficLight
        val school = snap.nearestSchool
        val now = System.currentTimeMillis()

        when {
            overSpeed -> {
                alertTitleText?.text = "VƯỢT TỐC ĐỘ +${currentSpeedKmh - activeLimit} km/h"
                alertTitleText?.setTextColor(Color.parseColor("#FF453A"))
                alertSubText?.text = "Giới hạn $activeLimit km/h · Vui lòng giảm tốc!"
                if (now - lastOverSpeedSpokenMs >= 12_000L) {
                    lastOverSpeedSpokenMs = now
                    speak("Cảnh báo vượt quá tốc độ! Bạn đang chạy $currentSpeedKmh trên giới hạn $activeLimit ki lô mét trên giờ.")
                }
            }
            cam != null && cam.distanceMeters <= 700 -> {
                alertTitleText?.text = "📷 Camera phạt nguội · ${cam.distanceMeters}m"
                alertTitleText?.setTextColor(Color.parseColor("#FF9F0A"))
                alertSubText?.text = cam.name
                if (cam.distanceMeters <= 500 && (lastAlertedHazardId != cam.id || now - lastAlertedHazardMs >= 30_000L)) {
                    lastAlertedHazardId = cam.id
                    lastAlertedHazardMs = now
                    val limText = cam.speedLimitKmh ?: activeLimit
                    speak("Chú ý phía trước ${cam.distanceMeters} mét có camera phạt nguội. Tốc độ tối đa $limText ki lô mét trên giờ.")
                }
            }
            light != null && light.distanceMeters <= 300 -> {
                alertTitleText?.text = "🚦 Đèn giao thông · ${light.distanceMeters}m"
                alertTitleText?.setTextColor(Color.parseColor("#FFD60A"))
                alertSubText?.text = "Chuẩn bị giảm tốc & quan sát đèn đỏ"
                if (light.distanceMeters <= 180 && (lastAlertedHazardId != light.id || now - lastAlertedHazardMs >= 35_000L)) {
                    lastAlertedHazardId = light.id
                    lastAlertedHazardMs = now
                    speak("Phía trước ${light.distanceMeters} mét có ngã tư đèn tín hiệu giao thông.")
                }
            }
            school != null && school.distanceMeters <= 250 -> {
                alertTitleText?.text = "🏫 Khu trường học · ${school.distanceMeters}m"
                alertTitleText?.setTextColor(Color.parseColor("#FACC15"))
                alertSubText?.text = school.name
            }
            else -> {
                alertTitleText?.text = snap.detectedRoadName.ifBlank { "Radar Lái xe · Google Maps" }
                alertTitleText?.setTextColor(Color.parseColor("#30D158"))
                alertSubText?.text = if (cam != null) {
                    "Camera gần nhất: ${cam.distanceMeters}m · ${snap.lightsInAreaCount} đèn"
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
            setPadding(dp(12), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0B0E14"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#38FFFFFF"))
            }
        }

        // Tốc độ GPS lớn
        val speedCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, dp(10), 0)
        }
        val spTv = TextView(ctx).apply {
            text = "0"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val unitTv = TextView(ctx).apply {
            text = "km/h"
            textSize = 9f
            setTextColor(Color.parseColor("#9CA3AF"))
        }
        speedText = spTv
        speedCol.addView(spTv)
        speedCol.addView(unitTv)
        root.addView(speedCol)

        // Biển báo tròn P.127 giới hạn tốc độ
        val limTv = TextView(ctx).apply {
            text = "$fallbackLimitKmh"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0F172A"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(dp(3), Color.parseColor("#DC2626"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(10) }
        }
        limitBadge = limTv
        root.addView(limTv)

        // Cảnh báo Camera / Đèn đỏ / Tên đường
        val infoCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(168), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val tTv = TextView(ctx).apply {
            text = "Radar Lái xe · Google Maps"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#30D158"))
            maxLines = 1
        }
        val sTv = TextView(ctx).apply {
            text = "Đang định vị GPS & quét camera..."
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
            textSize = 13f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2A303C"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(6) }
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
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#3F2326"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(6) }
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

        // Hỗ trợ kéo thả thanh HUD mượt mà sang bất kỳ vị trí nào trên Google Maps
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
            manager.addView(root, lp)
            hudView = root
            hudLp = lp
        }
    }
}
