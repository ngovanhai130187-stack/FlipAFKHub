package com.flipafk.hub.perf

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThermalPerfTier(
    val label: String,
    val blurRadiusPx: Int,
    val statusPollMs: Long,
    val reducedEffects: Boolean,
    val maxFreeformHint: Int
) {
    // Tối ưu nhiệt SD 8 Gen 2 (V1.2.1): dùng kính mờ vector nhẹ thay vì hardware cross-window blur liên tục -> giảm mạnh nhiệt GPU & pin!
    NORMAL("Mát & Mượt", 0, 60_000L, false, 5),
    BALANCED("Cân bằng nhiệt", 0, 90_000L, true, 3),
    COOL_GUARD("Bảo vệ nhiệt SD 8 Gen 2", 0, 120_000L, true, 2)
}

data class ThermalRamSnapshot(
    val tier: ThermalPerfTier = ThermalPerfTier.NORMAL,
    val thermalStatusCode: Int = 0,
    val availRamMb: Long = 3200L,
    val totalRamMb: Long = 8192L,
    val lowRam: Boolean = false,
    val batteryPercent: Int = 80
) {
    val blurRadiusPx: Int get() = tier.blurRadiusPx
    val reducedEffects: Boolean get() = tier.reducedEffects
    val shortBadgeVi: String
        get() {
            val ramGb = availRamMb / 1024f
            return "${tier.label} · RAM ${"%.1f".format(ramGb)}GB"
        }
}

/**
 * Bộ điều tốc Nhiệt & RAM tối ưu riêng cho Snapdragon 8 Gen 2 trên khung gập Samsung Galaxy Z Flip 5:
 * - Giám sát PowerManager.OnThermalStatusChangedListener (API 29+), RAM trống và pin yếu (< 20%).
 * - Tự động hạ bán kính blur kính lỏng One UI 9 và giản lược hiệu ứng Alily AI khi máy nóng hoặc pin yếu
 *   nhằm giữ ổn định 60fps trên màn hình rời DeX và tránh tụt xung (thermal throttling).
 */
object SnapdragonThermalRamGovernor {

    private val _state = MutableStateFlow(ThermalRamSnapshot())
    val state: StateFlow<ThermalRamSnapshot> = _state.asStateFlow()

    @Volatile private var started = false
    @Volatile private var appCtx: Context? = null
    private var thermalListenerRef: Any? = null

    fun start(context: Context) {
        appCtx = context.applicationContext
        if (started) {
            refreshNow()
            return
        }
        started = true
        val ctx = context.applicationContext
        val pm = runCatching { ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            val listener = PowerManager.OnThermalStatusChangedListener { status ->
                evaluateInternal(status)
            }
            thermalListenerRef = listener
            runCatching { pm.addThermalStatusListener(listener) }
            val current = runCatching { pm.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
            evaluateInternal(current)
        } else {
            evaluateInternal(0)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        val ctx = appCtx
        val listener = thermalListenerRef
        thermalListenerRef = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && ctx != null && listener is PowerManager.OnThermalStatusChangedListener) {
            val pm = runCatching { ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
            runCatching { pm?.removeThermalStatusListener(listener) }
        }
    }

    fun refreshNow() {
        val ctx = appCtx ?: return
        val pm = runCatching { ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
        val status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            runCatching { pm.currentThermalStatus }.getOrDefault(0)
        } else 0
        evaluateInternal(status)
    }

    private fun evaluateInternal(thermalStatus: Int) {
        val ctx = appCtx ?: return
        val am = runCatching { ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager }.getOrNull()
        val memInfo = ActivityManager.MemoryInfo()
        if (am != null) runCatching { am.getMemoryInfo(memInfo) }
        val availMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(256L)
        val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1024L)
        val lowRam = memInfo.lowMemory || availMb < 1100L

        val bm = runCatching { ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager }.getOrNull()
        val batPct = runCatching {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        }.getOrNull()?.takeIf { it in 1..100 } ?: 80

        val tier = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE ->
                ThermalPerfTier.COOL_GUARD
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) ||
                lowRam || batPct <= 18 ->
                ThermalPerfTier.BALANCED
            else ->
                ThermalPerfTier.NORMAL
        }

        _state.value = ThermalRamSnapshot(
            tier = tier,
            thermalStatusCode = thermalStatus,
            availRamMb = availMb,
            totalRamMb = totalMb,
            lowRam = lowRam,
            batteryPercent = batPct
        )
    }
}
