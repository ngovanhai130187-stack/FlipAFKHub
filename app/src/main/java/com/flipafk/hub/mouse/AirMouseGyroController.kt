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
 * Bộ xử lý Chuột Bay (Air Mouse) bằng cảm biến Con quay hồi chuyển (Gyroscope) chuẩn Samsung DeX:
 * - Lọc rung tay (Deadzone)
 * - Gia tốc phi tuyến (Pointer Acceleration): nghiêng nhẹ chính xác từng pixel, vẩy nhanh lướt cả màn hình TV
 * - Làm mượt EMA tránh giật khung hình
 */
class AirMouseGyroController(
    context: Context,
    private val onDeltaMove: (dxPx: Float, dyPx: Float) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private var isRunning = false
    private var lastTimestampNs = 0L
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
        smoothVx = 0f
        smoothVy = 0f
        isRunning = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        return isRunning
    }

    fun stop() {
        if (!isRunning) return
        sensorManager.unregisterListener(this)
        isRunning = false
        lastTimestampNs = 0L
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GYROSCOPE) return
        if (lastTimestampNs == 0L) {
            lastTimestampNs = event.timestamp
            return
        }

        val dt = ((event.timestamp - lastTimestampNs) * 1e-9f).coerceIn(0.001f, 0.05f)
        lastTimestampNs = event.timestamp

        // Khi cầm điện thoại dọc như điều khiển TV:
        // - Xoay cổ tay trái/phải quanh trục Z (hoặc Y tùy góc nghiêng) -> di chuyển ngang X
        // - Nghiêng mũi máy lên/xuống quanh trục X -> di chuyển dọc Y
        val rawYaw: Float
        val rawPitch: Float
        if (isLandscapeHold) {
            rawYaw = -(event.values[2] * 0.85f + event.values[0] * 0.35f)
            rawPitch = -event.values[1]
        } else {
            rawYaw = -(event.values[2] * 0.85f + event.values[1] * 0.45f)
            rawPitch = -event.values[0]
        }

        // Lọc rung tay (Deadzone)
        val deadzone = 0.042f
        val vx = if (abs(rawYaw) < deadzone) 0f else rawYaw - sign(rawYaw) * deadzone
        val vy = if (abs(rawPitch) < deadzone) 0f else rawPitch - sign(rawPitch) * deadzone

        // Làm mượt EMA
        val alpha = 0.38f
        smoothVx = smoothVx + alpha * (vx - smoothVx)
        smoothVy = smoothVy + alpha * (vy - smoothVy)

        if (abs(smoothVx) < 0.004f && abs(smoothVy) < 0.004f) return

        // Đường cong gia tốc con trỏ (Pointer Acceleration giống chuột bay Samsung/DeX)
        val baseScale = 1150f * sensitivity
        val dx = sign(smoothVx) * abs(smoothVx).pow(1.28f) * baseScale * dt
        val dy = sign(smoothVy) * abs(smoothVy).pow(1.28f) * baseScale * dt

        onDeltaMove(dx, dy)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
