package com.flipafk.hub.dex

import android.content.Context
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Bộ nhớ vị trí & kích thước cửa sổ theo từng ứng dụng (thiết kế theo kiến trúc `WindowMemory` của Open Android DeX):
 * - Lưu LRU tối đa [MAX_RECORDS] ứng dụng gần nhất cùng kích thước màn hình gốc `(dw, dh)` khi đo.
 * - Khi mở lại ứng dụng trên một màn hình rời khác độ phân giải/tỉ lệ (1080p -> 4K / 21:9 / xoay dọc),
 *   tự động nội suy tỉ lệ theo màn mới và giới hạn an toàn phía trên thanh Taskbar (chừa biên 4px).
 * - Nếu chưa có lịch sử, cung cấp bộ xếp tầng (Cascade) tự động để các cửa sổ không chồng khít lên nhau.
 */
object DexWindowMemory {

    private const val PREFS_NAME = "pixdesk_dex_window_memory_v1"
    private const val KEY_GEOMETRY = "window_geometry_lru"
    private const val KEY_ENABLED = "window_memory_enabled"
    private const val MAX_RECORDS = 120
    private const val SEP = "|"
    private const val MIN_PX = 120

    @Volatile
    private var cascadeIndex = 0

    fun isEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun keyFor(context: Context, packageName: String, activityName: String? = null): String {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return ""
        if (pkg != context.packageName) return pkg
        val act = activityName?.trim().orEmpty()
        if (act.isEmpty() || act == "?") return pkg
        return "$pkg/${act.substringAfterLast('.')}"
    }

    fun remember(
        context: Context,
        key: String,
        bounds: Rect,
        displayWidth: Int,
        displayHeight: Int
    ) {
        if (!isEnabled(context) || key.isBlank()) return
        if (bounds.width() < MIN_PX || bounds.height() < MIN_PX) return
        if (displayWidth <= 0 || displayHeight <= 0) return

        val records = loadRecords(context)
        val record = "$key ${bounds.left} ${bounds.top} ${bounds.right} ${bounds.bottom} $displayWidth $displayHeight"
        if (records.firstOrNull() == record) return

        val next = ArrayList<String>(min(records.size + 1, MAX_RECORDS))
        next.add(record)
        val prefix = "$key "
        for (existing in records) {
            if (existing.startsWith(prefix)) continue
            if (next.size >= MAX_RECORDS) break
            next.add(existing)
        }
        saveRecords(context, next)
    }

    fun recall(
        context: Context,
        key: String,
        displayWidth: Int,
        displayHeight: Int,
        bottomInsetPx: Int
    ): Rect? {
        if (!isEnabled(context) || key.isBlank()) return null
        if (displayWidth <= 0 || displayHeight <= 0) return null
        val prefix = "$key "
        val match = loadRecords(context).firstOrNull { it.startsWith(prefix) } ?: return null
        val parts = match.split(" ")
        if (parts.size < 7) return null
        val l = parts[1].toIntOrNull() ?: return null
        val t = parts[2].toIntOrNull() ?: return null
        val r = parts[3].toIntOrNull() ?: return null
        val b = parts[4].toIntOrNull() ?: return null
        val sw = parts[5].toIntOrNull() ?: return null
        val sh = parts[6].toIntOrNull() ?: return null
        val fitted = fitBoundsToDisplay(
            stored = WindowBoundsPx(l, t, r, b),
            storedDisplayW = sw,
            storedDisplayH = sh,
            targetDisplayW = displayWidth,
            targetDisplayH = displayHeight,
            bottomInsetPx = bottomInsetPx
        ) ?: return null
        return fitted.toAndroidRect()
    }

    fun rememberedCount(context: Context): Int = loadRecords(context).size

    fun forgetAll(context: Context) {
        cascadeIndex = 0
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_GEOMETRY)
            .apply()
    }

    /**
     * Thuật toán thuần Kotlin (kiểm thử được trên JVM) quy đổi kích thước cửa sổ đã lưu
     * sang màn hình mục tiêu theo tỉ lệ + kẹp an toàn phía trên thanh Taskbar.
     */
    fun fitBoundsToDisplay(
        stored: WindowBoundsPx,
        storedDisplayW: Int,
        storedDisplayH: Int,
        targetDisplayW: Int,
        targetDisplayH: Int,
        bottomInsetPx: Int
    ): WindowBoundsPx? {
        if (targetDisplayW <= 0 || targetDisplayH <= 0) return null
        var l = stored.left
        var t = stored.top
        var r = stored.right
        var b = stored.bottom
        if (storedDisplayW > 0 && storedDisplayH > 0 &&
            (storedDisplayW != targetDisplayW || storedDisplayH != targetDisplayH)
        ) {
            val sx = targetDisplayW.toFloat() / storedDisplayW.toFloat()
            val sy = targetDisplayH.toFloat() / storedDisplayH.toFloat()
            l = (l * sx).roundToInt()
            t = (t * sy).roundToInt()
            r = (r * sx).roundToInt()
            b = (b * sy).roundToInt()
        }
        val usableH = max(MIN_PX, targetDisplayH - bottomInsetPx)
        val maxW = max(MIN_PX, targetDisplayW - 4)
        val maxH = max(MIN_PX, usableH - 4)
        val w = min(r - l, maxW)
        val h = min(b - t, maxH)
        if (w < MIN_PX || h < MIN_PX) return null
        val clampedX = max(0, min(l, targetDisplayW - w))
        val clampedY = max(0, min(t, usableH - h))
        return WindowBoundsPx(clampedX, clampedY, clampedX + w, clampedY + h)
    }

    /**
     * Tính vị trí xếp tầng (Cascade) tự động khi mở cửa sổ nổi mới chưa có trong bộ nhớ.
     */
    fun nextCascadeBounds(
        displayWidth: Int,
        displayHeight: Int,
        bottomInsetPx: Int,
        density: Float
    ): WindowBoundsPx {
        val step = cascadeIndex
        cascadeIndex = (cascadeIndex + 1) % 6
        return computeCascadeBounds(displayWidth, displayHeight, bottomInsetPx, density, step)
    }

    fun computeCascadeBounds(
        displayWidth: Int,
        displayHeight: Int,
        bottomInsetPx: Int,
        density: Float,
        stepIndex: Int
    ): WindowBoundsPx {
        val d = density.coerceAtLeast(1f)
        val usableH = max(320, displayHeight - bottomInsetPx)
        val winW = (displayWidth * 0.68f).roundToInt().coerceIn((360 * d).roundToInt().coerceAtMost(displayWidth - 16), max(320, displayWidth - 32))
        val winH = (usableH * 0.78f).roundToInt().coerceIn((320 * d).roundToInt().coerceAtMost(usableH - 16), max(280, usableH - 24))
        val stepPx = (28 * d).roundToInt()
        val baseLeft = ((displayWidth - winW) / 4).coerceAtLeast((16 * d).roundToInt())
        val baseTop = (20 * d).roundToInt()
        val slot = stepIndex.mod(6)
        val x = (baseLeft + slot * stepPx).coerceIn(8, max(8, displayWidth - winW - 8))
        val y = (baseTop + slot * stepPx).coerceIn(8, max(8, usableH - winH - 8))
        return WindowBoundsPx(x, y, x + winW, y + winH)
    }

    private fun loadRecords(context: Context): List<String> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GEOMETRY, "")
            .orEmpty()
        if (raw.isEmpty()) return emptyList()
        return raw.split(SEP).filter { it.isNotBlank() }
    }

    private fun saveRecords(context: Context, records: List<String>) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GEOMETRY, records.joinToString(SEP))
            .apply()
    }
}
