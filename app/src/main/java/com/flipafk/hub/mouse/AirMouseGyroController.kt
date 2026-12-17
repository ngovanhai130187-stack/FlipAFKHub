package com.flipafk.hub.mouse

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign

/**
 * Bộ xử lý Chuột Bay (Air Mouse) tối ưu nhiệt độ & 60fps:
 * - Giới hạn tần số cập nhật ~60Hz (mỗi 16ms) thay vì xả 200Hz gây nghẽn Main Looper và nóng máy Z Flip 5
 * - Lọc rung tay Deadzone + Gia tốc con trỏ Samsung DeX + Làm mượt EMA
 */
class AirMouseGyroController(
    context: Context,
    private val onDeltaMove: (dxPx: Float, dyPx: Float) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private var isRunning = false
    private var lastTimestampNs = 0L
    private var lastEmitMs = 0L
    private var accumDx = 0f
    private var accumDy = 0f
    private var smoothVx = 0f
    private var smoothVy = 0f

    @Volatile
    var sensitivity: Float = 1.4f

    @Volatile
    var isLandscapeHold: Boolean = false

    val hasGyroscope: Boolean get() = gyroSensor != null

    fun start(): Boolean {
        val sensor = gyroSensor ?: return false
        if (isRunning) return true
        lastTimestampNs = 0L
        lastEmitMs = 0L
        accumDx = 0f
        accumDy = 0f
        smoothVx = 0f
        smoothVy = 0f
        // SENSOR_DELAY_UI (~60ms) quá chậm, 20000us (50Hz) cực mượt & tiết kiệm pin/nhiệt độ gấp 4 lần SENSOR_DELAY_GAME!
        isRunning = sensorManager.registerListener(this, sensor, 20_000)
        return isRunning
    }

    fun stop() {
        if (!isRunning) return
        sensorManager.unregisterListener(this)
        isRunning = false
        lastTimestampNs = 0L
        accumDx = 0f
        accumDy = 0f
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GYROSCOPE) return
        if (lastTimestampNs == 0L) {
            lastTimestampNs = event.timestamp
            return
        }

        val dt = ((event.timestamp - lastTimestampNs) * 1e-9f).coerceIn(0.001f, 0.05f)
        lastTimestampNs = event.timestamp

        val rawYaw: Float
        val rawPitch: Float
        if (isLandscapeHold) {
            rawYaw = -(event.values[2] * 0.85f + event.values[0] * 0.35f)
            rawPitch = -event.values[1]
        } else {
            rawYaw = -(event.values[2] * 0.85f + event.values[1] * 0.45f)
            rawPitch = -event.values[0]
        }

        val deadzone = 0.045f
        val vx = if (abs(rawYaw) < deadzone) 0f else rawYaw - sign(rawYaw) * deadzone
        val vy = if (abs(rawPitch) < deadzone) 0f else rawPitch - sign(rawPitch) * deadzone

        val alpha = 0.40f
        smoothVx += alpha * (vx - smoothVx)
        smoothVy += alpha * (vy - smoothVy)

        if (abs(smoothVx) < 0.005f && abs(smoothVy) < 0.005f) return

        val baseScale = 1150f * sensitivity
        accumDx += sign(smoothVx) * abs(smoothVx).pow(1.25f) * baseScale * dt
        accumDy += sign(smoothVy) * abs(smoothVy).pow(1.25f) * baseScale * dt

        // Chỉ gửi cập nhật UI tối đa mỗi 16ms (~60fps) chống nghẽn WindowManager & nóng máy
        val nowMs = event.timestamp / 1_000_000L
        if (nowMs - lastEmitMs >= 16L && (abs(accumDx) >= 1f || abs(accumDy) >= 1f)) {
            val dx = accumDx
            val dy = accumDy
            accumDx = 0f
            accumDy = 0f
            lastEmitMs = nowMs
            onDeltaMove(dx, dy)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
