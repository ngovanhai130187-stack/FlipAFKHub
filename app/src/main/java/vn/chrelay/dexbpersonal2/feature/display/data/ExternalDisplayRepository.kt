package vn.chrelay.dexbpersonal2.feature.display.data

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import com.flipafk.hub.data.CoverTvCastManager
import com.flipafk.hub.model.DisplayProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import vn.chrelay.dexbpersonal2.core.database.DisplayProfileDao
import vn.chrelay.dexbpersonal2.core.database.DisplayProfileEntity
import vn.chrelay.dexbpersonal2.core.ipc.ShellDesktopProtocol
import vn.chrelay.dexbpersonal2.core.model.DiagnosticSeverity
import vn.chrelay.dexbpersonal2.core.model.DisplayConnectionType
import vn.chrelay.dexbpersonal2.core.model.ExternalDisplayInfo
import vn.chrelay.dexbpersonal2.feature.monitor.data.SystemMonitorRepository
import kotlin.math.roundToInt

data class ExternalDisplaySnapshot(
    val connectedDisplays: List<ExternalDisplayInfo> = emptyList(),
    val selectedDisplayId: Int = -1,
    val lastUpdatedMs: Long = 0L
) {
    val selectedDisplay: ExternalDisplayInfo?
        get() = connectedDisplays.firstOrNull { it.displayId == selectedDisplayId }
            ?: connectedDisplays.firstOrNull()
}

interface ExternalDisplayRepository {
    val state: StateFlow<ExternalDisplaySnapshot>
    fun observeSavedProfiles(): Flow<List<DisplayProfileEntity>>
    fun refreshDisplays()
    fun selectDisplay(displayId: Int)
    /** Giữ lựa chọn ở màn đang chạy DeX khi cắm thêm màn khác; -1 khi DeX không chạy. */
    fun holdSelection(displayId: Int) = Unit
    fun updateDisplayCapabilities(displayId: Int, canHostTasks: Boolean?, windowingMode: String?)
    suspend fun setProfileAutoLaunch(displayKey: String, enabled: Boolean)
    suspend fun setProfilePreferVirtual(displayKey: String, prefer: Boolean)
    suspend fun deleteSavedProfile(displayKey: String)
    suspend fun getSavedProfile(displayKey: String): DisplayProfileEntity?
    fun scanWirelessTvRoutes()
    fun openSmartViewOrCastSettings(): Boolean
    fun getPhysicalDisplay(displayId: Int): Display?
}

/**
 * Chọn màn cho DeX: giữ màn đang chạy DeX, nếu không thì ưu tiên màn vừa cắm, rồi mới tới màn đang chọn.
 */
internal fun chooseDisplay(selected: Int, held: Int, previous: Set<Int>, connected: List<Int>): Int = when {
    connected.isEmpty() -> -1
    held in connected -> held
    else -> connected.lastOrNull { it !in previous }
        ?: selected.takeIf { it in connected }
        ?: connected.first()
}

class ExternalDisplayRepositoryImpl(
    private val context: Context,
    private val displayProfileDao: DisplayProfileDao,
    private val monitorRepository: SystemMonitorRepository
) : ExternalDisplayRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayManager = context.getSystemService(DisplayManager::class.java)

    private val _state = MutableStateFlow(ExternalDisplaySnapshot())
    override val state: StateFlow<ExternalDisplaySnapshot> = _state.asStateFlow()

    private val capabilitiesCache = LinkedHashMap<Int, Pair<Boolean?, String?>>()

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            refreshDisplays()
            monitorRepository.recordEvent(
                "ExternalDisplay",
                DiagnosticSeverity.INFO,
                "Phát hiện màn hình mới (#$displayId)",
                "DisplayManager báo có màn hình kết nối."
            )
        }

        override fun onDisplayRemoved(displayId: Int) {
            capabilitiesCache.remove(displayId)
            refreshDisplays()
            monitorRepository.recordEvent(
                "ExternalDisplay",
                DiagnosticSeverity.INFO,
                "Đã ngắt màn hình (#$displayId)",
                "DisplayManager báo màn hình đã rời khỏi hệ thống."
            )
        }

        override fun onDisplayChanged(displayId: Int) {
            refreshDisplays()
        }
    }

    init {
        runCatching { displayManager.registerDisplayListener(displayListener, mainHandler) }
        refreshDisplays()
    }

    override fun observeSavedProfiles(): Flow<List<DisplayProfileEntity>> = displayProfileDao.observeAll()

    override fun getPhysicalDisplay(displayId: Int): Display? =
        runCatching { displayManager.getDisplay(displayId) }.getOrNull()

    @Suppress("DEPRECATION")
    override fun refreshDisplays() {
        val presDisplays = runCatching {
            displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        }.getOrDefault(emptyArray())
        val presIds = HashSet<Int>()
        val collected = LinkedHashMap<Int, Display>()

        for (d in presDisplays) {
            if (isIgnoredDisplay(d)) continue
            presIds.add(d.displayId)
            collected[d.displayId] = d
        }
        val allDisplays = runCatching { displayManager.displays }.getOrDefault(emptyArray())
        for (d in allDisplays) {
            if (collected.containsKey(d.displayId) || isIgnoredDisplay(d)) continue
            if (DisplayProfile.isRealExternalDisplay(d, presIds)) {
                collected[d.displayId] = d
            }
        }

        val infos = collected.values.map { d ->
            val mode = d.mode
            val dm = DisplayMetrics()
            runCatching { d.getRealMetrics(dm) }
            val name = d.name?.takeIf { it.isNotBlank() } ?: "Màn hình ngoài #${d.displayId}"
            val connType = classifyConnectionType(d, name)
            val key = "${connType.storageKey}_${name.lowercase().replace(Regex("[^a-z0-9]+"), "_")}"
            val caps = capabilitiesCache[d.displayId]
            ExternalDisplayInfo(
                displayId = d.displayId,
                uniqueKey = key,
                name = name,
                width = mode?.physicalWidth ?: dm.widthPixels.coerceAtLeast(1),
                height = mode?.physicalHeight ?: dm.heightPixels.coerceAtLeast(1),
                refreshHz = mode?.refreshRate?.roundToInt()?.coerceAtLeast(1) ?: 60,
                densityDpi = dm.densityDpi.coerceAtLeast(120),
                connectionType = connType,
                canHostTasks = caps?.first,
                verifiedWindowingMode = caps?.second
            )
        }

        // Z Flip 5 đổi 24↔120 Hz liên tục: bỏ qua khi danh sách màn rời không đổi để khỏi ghi Room và chạy lại luồng DeX.
        if (_state.value.lastUpdatedMs > 0L && _state.value.connectedDisplays == infos) return

        val now = System.currentTimeMillis()
        _state.update { cur ->
            val nextSelected = chooseDisplay(
                selected = cur.selectedDisplayId,
                held = heldDisplayId,
                previous = cur.connectedDisplays.mapTo(HashSet()) { it.displayId },
                connected = infos.map { it.displayId }
            )
            cur.copy(
                connectedDisplays = infos,
                selectedDisplayId = nextSelected,
                lastUpdatedMs = now
            )
        }

        // Lưu/cập nhật hồ sơ màn hình thật vào Room
        if (infos.isNotEmpty()) {
            scope.launch {
                for (info in infos) {
                    runCatching {
                        val existing = displayProfileDao.getByKey(info.uniqueKey)
                        displayProfileDao.upsert(
                            DisplayProfileEntity(
                                displayKey = info.uniqueKey,
                                displayName = info.name,
                                connectionType = info.connectionType.storageKey,
                                lastWidth = info.width,
                                lastHeight = info.height,
                                lastRefreshHz = info.refreshHz,
                                canHostTasks = info.canHostTasks ?: existing?.canHostTasks,
                                autoLaunchDex = existing?.autoLaunchDex ?: false,
                                preferVirtualPresentation = existing?.preferVirtualPresentation
                                    ?: (info.connectionType == DisplayConnectionType.WIRELESS_SMART_VIEW),
                                customDpi = existing?.customDpi ?: 0,
                                lastSeenMs = now
                            )
                        )
                    }
                }
            }
        }
    }

    private fun isIgnoredDisplay(display: Display): Boolean {
        if (display.displayId == Display.DEFAULT_DISPLAY) return true
        // Màn trong/Flex Window của Z Flip 5 cũng có thể nằm trong nhóm PRESENTATION: không bao giờ coi là màn rời.
        if (DisplayProfile.physicalType(display) == DisplayProfile.TYPE_INTERNAL || DisplayProfile.isBuiltInCoverDisplay(display)) return true
        val n = display.name.orEmpty()
        return n == ShellDesktopProtocol.VIRTUAL_DISPLAY_NAME ||
            n == "Pixdesk One UI" ||
            n.startsWith("DexB Personal")
    }

    private fun classifyConnectionType(display: Display, name: String): DisplayConnectionType {
        val rawType = DisplayProfile.physicalType(display)
        val lower = name.lowercase()
        return when {
            rawType == DisplayProfile.TYPE_EXTERNAL -> DisplayConnectionType.WIRED_HDMI_USBC
            rawType == DisplayProfile.TYPE_WIFI || rawType == DisplayProfile.TYPE_VIRTUAL -> DisplayConnectionType.WIRELESS_SMART_VIEW
            rawType == DisplayProfile.TYPE_OVERLAY -> DisplayConnectionType.VIRTUAL_OVERLAY
            lower.contains("wifi") || lower.contains("wfd") || lower.contains("smart") ||
                lower.contains("miracast") || lower.contains("cast") || lower.contains("tv") ->
                DisplayConnectionType.WIRELESS_SMART_VIEW
            else -> DisplayConnectionType.WIRED_HDMI_USBC
        }
    }

    @Volatile
    private var heldDisplayId = -1

    override fun holdSelection(displayId: Int) {
        heldDisplayId = displayId
    }

    override fun selectDisplay(displayId: Int) {
        _state.update { it.copy(selectedDisplayId = displayId) }
    }

    override fun updateDisplayCapabilities(displayId: Int, canHostTasks: Boolean?, windowingMode: String?) {
        capabilitiesCache[displayId] = canHostTasks to windowingMode
        _state.update { cur ->
            cur.copy(
                connectedDisplays = cur.connectedDisplays.map { info ->
                    if (info.displayId == displayId) {
                        info.copy(
                            canHostTasks = canHostTasks ?: info.canHostTasks,
                            verifiedWindowingMode = windowingMode ?: info.verifiedWindowingMode
                        )
                    } else {
                        info
                    }
                }
            )
        }
    }

    override suspend fun setProfileAutoLaunch(displayKey: String, enabled: Boolean) {
        displayProfileDao.updateAutoLaunch(displayKey, enabled)
    }

    override suspend fun setProfilePreferVirtual(displayKey: String, prefer: Boolean) {
        displayProfileDao.updatePreferVirtual(displayKey, prefer)
    }

    override suspend fun deleteSavedProfile(displayKey: String) {
        displayProfileDao.deleteByKey(displayKey)
    }

    override suspend fun getSavedProfile(displayKey: String): DisplayProfileEntity? =
        displayProfileDao.getByKey(displayKey)

    override fun scanWirelessTvRoutes() {
        runCatching { CoverTvCastManager.startScanning(context) }
        refreshDisplays()
    }

    override fun openSmartViewOrCastSettings(): Boolean {
        val intents = listOf(
            Intent("com.samsung.wfd.LAUNCH_WFD_PICKER_DLG"),
            Intent(Settings.ACTION_CAST_SETTINGS),
            Intent(Settings.ACTION_DISPLAY_SETTINGS)
        )
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }
}
