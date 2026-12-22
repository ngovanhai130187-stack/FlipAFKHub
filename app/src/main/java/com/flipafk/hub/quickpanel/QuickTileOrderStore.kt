package com.flipafk.hub.quickpanel

import android.content.Context
import com.flipafk.hub.model.QuickToolId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class TopPullMode(val id: String, val label: String) {
    UNIFIED("unified", "Gộp chung"),
    SPLIT_PULL("split_pull", "Tách đôi (Trái/Phải)");

    companion object {
        fun fromId(id: String?): TopPullMode =
            entries.firstOrNull { it.id == id } ?: UNIFIED
    }
}

enum class TopTriggerSpanMode(val id: String, val label: String, val widthFraction: Float) {
    CENTER_60("center_60", "60% giữa (Nhường One UI)", 0.60f),
    CENTER_80("center_80", "80% rộng", 0.80f),
    FULL_100("full_100", "100% toàn mép", 1.00f);

    companion object {
        fun fromId(id: String?): TopTriggerSpanMode =
            entries.firstOrNull { it.id == id } ?: CENTER_80
    }
}

data class QuickPanelUserConfig(
    val pullEnabled: Boolean = true,
    val pullMode: TopPullMode = TopPullMode.UNIFIED,
    val triggerHeightDp: Int = 22,                 // Tùy chỉnh 16dp..36dp (hỗ trợ dùng 1 tay)
    val triggerSpanMode: TopTriggerSpanMode = TopTriggerSpanMode.CENTER_80,
    val prioritizeAppPanel: Boolean = true,        // Tạm ưu tiên bảng ứng dụng vs bảng hệ thống gốc One UI
    val showFallbackMiniDot: Boolean = false,      // Biểu tượng chấm nổi dự phòng 1 chạm
    val splitRatio: Float = 0.50f,                 // Trái: Thông báo · Phải: Bảng điều khiển nhanh
    val hapticFeedbackEnabled: Boolean = true,
    val pinnedPeekIds: List<String> = DEFAULT_PINNED_PEEK_IDS,
    val orderedTileIds: List<String> = DEFAULT_ORDERED_TILE_IDS,
    val hiddenTileIds: Set<String> = emptySet()
) {
    companion object {
        // 5 tác vụ ghim ưu tiên Nấc 1 (kéo nhẹ ~35% bấm được ngay!)
        val DEFAULT_PINNED_PEEK_IDS = listOf(
            QuickToolId.WIFI.id,
            QuickToolId.MOBILE_DATA.id,
            QuickToolId.BLUETOOTH.id,
            QuickToolId.FLASHLIGHT.id,
            QuickToolId.LILY_AI.id
        )

        val DEFAULT_ORDERED_TILE_IDS = listOf(
            QuickToolId.WIFI.id,
            QuickToolId.BLUETOOTH.id,
            QuickToolId.MOBILE_DATA.id,
            QuickToolId.HOTSPOT.id,
            QuickToolId.DND.id,
            QuickToolId.FLASHLIGHT.id,
            QuickToolId.AUTO_ROTATE.id,
            QuickToolId.SOUND.id,
            QuickToolId.POWER_SAVE.id,
            QuickToolId.LOCATION.id,
            QuickToolId.NFC.id,
            QuickToolId.DARK_MODE.id,
            QuickToolId.DEX_TV_CAST.id,
            QuickToolId.LILY_AI.id,
            QuickToolId.DRIVING_MODE.id,
            QuickToolId.FLOATING_KB.id,
            QuickToolId.INNER_LOCK.id,
            QuickToolId.SCREENSHOT.id,
            QuickToolId.LOCK_SCREEN.id,
            QuickToolId.WIRELESS_ADB.id
        )
    }
}

/**
 * Kho lưu trữ cấu hình One UI 9 Top-Edge Pull-Down Quick Control Panel:
 * - Lưu chế độ Gộp chung / Tách đôi, độ dày vùng kéo (16–36dp), bề rộng chống xung đột One UI,
 *   danh sách 4–6 nút ghim Nấc 1, thứ tự kéo-thả trục dọc & danh sách ẩn.
 * - Đồng bộ trực tiếp với JSON Backup/Restore của AppDisplayProfileStore (Cover OS) & Samsung DeX.
 */
object QuickTileOrderStore {
    private const val PREFS_NAME = "pixdesk_oneui9_quick_panel_v1"
    private const val KEY_JSON = "quick_panel_config_json"

    private val _config = MutableStateFlow(QuickPanelUserConfig())
    val config: StateFlow<QuickPanelUserConfig> = _config.asStateFlow()

    @Volatile private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_JSON, null) ?: return
        runCatching {
            val obj = JSONObject(raw)
            _config.value = parseFromJson(obj, QuickPanelUserConfig())
        }
    }

    fun update(context: Context, transform: (QuickPanelUserConfig) -> QuickPanelUserConfig) {
        init(context)
        val rawNext = transform(_config.value)
        val sanitizedOrder = (rawNext.orderedTileIds + QuickPanelUserConfig.DEFAULT_ORDERED_TILE_IDS).distinct()
        val sanitizedPinned = rawNext.pinnedPeekIds
            .filter { it !in rawNext.hiddenTileIds }
            .distinct()
            .take(6)
            .ifEmpty { QuickPanelUserConfig.DEFAULT_PINNED_PEEK_IDS.take(4) }
        val next = rawNext.copy(
            triggerHeightDp = rawNext.triggerHeightDp.coerceIn(16, 36),
            splitRatio = rawNext.splitRatio.coerceIn(0.35f, 0.65f),
            orderedTileIds = sanitizedOrder,
            pinnedPeekIds = sanitizedPinned
        )
        _config.value = next
        persist(context.applicationContext, next)
    }

    fun moveTile(context: Context, fromIndex: Int, toIndex: Int) {
        update(context) { cfg ->
            val list = cfg.orderedTileIds.toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices) return@update cfg
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            cfg.copy(orderedTileIds = list)
        }
    }

    /** Ghim hoặc bỏ ghim tác vụ trên Nấc 1 (giữ tối thiểu 4, tối đa 6 nút) */
    fun togglePinForStage1(context: Context, toolId: String): Boolean {
        init(context)
        val cur = _config.value.pinnedPeekIds
        if (toolId in cur) {
            if (cur.size <= 4) return false
            update(context) { it.copy(pinnedPeekIds = it.pinnedPeekIds - toolId) }
            return true
        }
        if (cur.size >= 6) return false
        update(context) {
            it.copy(
                hiddenTileIds = it.hiddenTileIds - toolId,
                pinnedPeekIds = it.pinnedPeekIds + toolId
            )
        }
        return true
    }

    fun toggleHiddenTile(context: Context, toolId: String) {
        update(context) { cfg ->
            val nextHidden = if (toolId in cfg.hiddenTileIds) cfg.hiddenTileIds - toolId else cfg.hiddenTileIds + toolId
            cfg.copy(
                hiddenTileIds = nextHidden,
                pinnedPeekIds = cfg.pinnedPeekIds.filterNot { it in nextHidden }
            )
        }
    }

    fun resetDefaults(context: Context) {
        update(context) { QuickPanelUserConfig() }
    }

    fun toJsonObject(): JSONObject {
        val c = _config.value
        return JSONObject().apply {
            put("pullEnabled", c.pullEnabled)
            put("pullMode", c.pullMode.id)
            put("triggerHeightDp", c.triggerHeightDp)
            put("triggerSpanMode", c.triggerSpanMode.id)
            put("prioritizeAppPanel", c.prioritizeAppPanel)
            put("showFallbackMiniDot", c.showFallbackMiniDot)
            put("splitRatio", c.splitRatio.toDouble())
            put("hapticFeedbackEnabled", c.hapticFeedbackEnabled)
            put("pinnedPeekIds", JSONArray(c.pinnedPeekIds))
            put("orderedTileIds", JSONArray(c.orderedTileIds))
            put("hiddenTileIds", JSONArray(c.hiddenTileIds.toList()))
        }
    }

    fun importFromJsonObject(context: Context, obj: JSONObject?) {
        if (obj == null) return
        init(context)
        val parsed = parseFromJson(obj, _config.value)
        update(context) { parsed }
    }

    private fun parseFromJson(obj: JSONObject, base: QuickPanelUserConfig): QuickPanelUserConfig {
        fun JSONArray?.toStrList(): List<String> =
            if (this == null) emptyList() else List(length()) { optString(it) }.filter { it.isNotBlank() }

        return base.copy(
            pullEnabled = obj.optBoolean("pullEnabled", base.pullEnabled),
            pullMode = TopPullMode.fromId(obj.optString("pullMode", base.pullMode.id)),
            triggerHeightDp = obj.optInt("triggerHeightDp", base.triggerHeightDp).coerceIn(16, 36),
            triggerSpanMode = TopTriggerSpanMode.fromId(obj.optString("triggerSpanMode", base.triggerSpanMode.id)),
            prioritizeAppPanel = obj.optBoolean("prioritizeAppPanel", base.prioritizeAppPanel),
            showFallbackMiniDot = obj.optBoolean("showFallbackMiniDot", base.showFallbackMiniDot),
            splitRatio = obj.optDouble("splitRatio", base.splitRatio.toDouble()).toFloat().coerceIn(0.35f, 0.65f),
            hapticFeedbackEnabled = obj.optBoolean("hapticFeedbackEnabled", base.hapticFeedbackEnabled),
            pinnedPeekIds = obj.optJSONArray("pinnedPeekIds").toStrList().ifEmpty { base.pinnedPeekIds },
            orderedTileIds = obj.optJSONArray("orderedTileIds").toStrList().ifEmpty { base.orderedTileIds },
            hiddenTileIds = obj.optJSONArray("hiddenTileIds").toStrList().toSet()
        )
    }

    private fun persist(appCtx: Context, cfg: QuickPanelUserConfig) {
        val obj = JSONObject().apply {
            put("pullEnabled", cfg.pullEnabled)
            put("pullMode", cfg.pullMode.id)
            put("triggerHeightDp", cfg.triggerHeightDp)
            put("triggerSpanMode", cfg.triggerSpanMode.id)
            put("prioritizeAppPanel", cfg.prioritizeAppPanel)
            put("showFallbackMiniDot", cfg.showFallbackMiniDot)
            put("splitRatio", cfg.splitRatio.toDouble())
            put("hapticFeedbackEnabled", cfg.hapticFeedbackEnabled)
            put("pinnedPeekIds", JSONArray(cfg.pinnedPeekIds))
            put("orderedTileIds", JSONArray(cfg.orderedTileIds))
            put("hiddenTileIds", JSONArray(cfg.hiddenTileIds.toList()))
        }
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, obj.toString())
            .apply()
    }
}
