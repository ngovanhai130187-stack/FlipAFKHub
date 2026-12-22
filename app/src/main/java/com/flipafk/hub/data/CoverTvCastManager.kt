package com.flipafk.hub.data

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaRouter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import com.flipafk.hub.model.DisplayProfile
import com.flipafk.hub.service.CoverWorkspaceService
import com.flipafk.hub.service.FlipControlAccessibilityService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class CastTvRouteItem(
    val id: String,
    val name: String,
    val description: String,
    val statusText: String,
    val isSelected: Boolean,
    val isConnecting: Boolean,
    val isEnabled: Boolean,
    val hasPresentationDisplay: Boolean
)

data class CoverTvCastState(
    val isScanning: Boolean = false,
    val routes: List<CastTvRouteItem> = emptyList(),
    val connectedExternalDisplayId: Int? = null,
    val connectedExternalDisplayName: String? = null,
    val connectedResolution: String = "",
    val isWirelessDisplay: Boolean = false,
    val isDexShowing: Boolean = false,
    val statusMessage: String = "Sẵn sàng quét TV / Miracast ngay trên màn hình ngoài"
)

/**
 * Bộ quét & kết nối TV (Miracast / Smart View / Live Video Display) hoạt động 100% NGAY TRÊN MÀN HÌNH NGOÀI:
 * - Sử dụng MediaRouter (ROUTE_TYPE_LIVE_VIDEO) + DisplayManager công khai của Android:
 *   quét & kết nối trực tiếp TV ngay trong hộp thoại Pixdesk trên Flex Window, TUYỆT ĐỐI KHÔNG nhảy sang
 *   Cài đặt hệ thống hay hiện bảng "Mở điện thoại để tiếp tục"!
 * - Hỗ trợ mở Smart View / Cast giữ nguyên trên màn hình ngoài qua Wireless ADB (--display <coverId>)
 *   hoặc nút Smart View trên Quick Panel màn ngoài khi TV chỉ hiện trong dịch vụ riêng của Samsung.
 */
object CoverTvCastManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(CoverTvCastState())
    val state: StateFlow<CoverTvCastState> = _state.asStateFlow()

    private var appContext: Context? = null
    private var mediaRouter: MediaRouter? = null
    private var displayManager: DisplayManager? = null
    private val routeMap = LinkedHashMap<String, MediaRouter.RouteInfo>()
    private var activeConsumers = 0
    private var callbacksRegistered = false

    private val routerCallback = object : MediaRouter.SimpleCallback() {
        override fun onRouteSelected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) {
            refreshStateInternal()
        }

        override fun onRouteUnselected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) {
            refreshStateInternal()
        }

        override fun onRouteAdded(router: MediaRouter, info: MediaRouter.RouteInfo) {
            refreshStateInternal()
        }

        override fun onRouteRemoved(router: MediaRouter, info: MediaRouter.RouteInfo) {
            refreshStateInternal()
        }

        override fun onRouteChanged(router: MediaRouter, info: MediaRouter.RouteInfo) {
            refreshStateInternal()
        }

        override fun onRoutePresentationDisplayChanged(router: MediaRouter, info: MediaRouter.RouteInfo) {
            refreshStateInternal()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshStateInternal()
        override fun onDisplayRemoved(displayId: Int) = refreshStateInternal()
        override fun onDisplayChanged(displayId: Int) = refreshStateInternal()
    }

    fun startScanning(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        activeConsumers++
        mainHandler.post {
            if (mediaRouter == null) {
                mediaRouter = runCatching {
                    ctx.getSystemService(Context.MEDIA_ROUTER_SERVICE) as? MediaRouter
                }.getOrNull()
            }
            if (displayManager == null) {
                displayManager = runCatching {
                    ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                }.getOrNull()
            }
            if (!callbacksRegistered) {
                runCatching {
                    mediaRouter?.addCallback(
                        MediaRouter.ROUTE_TYPE_LIVE_VIDEO,
                        routerCallback,
                        MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN or MediaRouter.CALLBACK_FLAG_UNFILTERED_EVENTS
                    )
                }
                runCatching {
                    displayManager?.registerDisplayListener(displayListener, mainHandler)
                }
                callbacksRegistered = true
            }
            triggerWifiDisplayScanBestEffort()
            _state.update { it.copy(isScanning = true) }
            refreshStateInternal()
        }
    }

    fun stopScanning() {
        mainHandler.post {
            activeConsumers = (activeConsumers - 1).coerceAtLeast(0)
            if (activeConsumers == 0 && callbacksRegistered) {
                runCatching { mediaRouter?.removeCallback(routerCallback) }
                runCatching { displayManager?.unregisterDisplayListener(displayListener) }
                callbacksRegistered = false
                _state.update { it.copy(isScanning = false) }
            }
        }
    }

    fun rescanNow(context: Context) {
        appContext = context.applicationContext
        mainHandler.post {
            if (mediaRouter == null) {
                mediaRouter = runCatching {
                    context.applicationContext.getSystemService(Context.MEDIA_ROUTER_SERVICE) as? MediaRouter
                }.getOrNull()
            }
            if (displayManager == null) {
                displayManager = runCatching {
                    context.applicationContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                }.getOrNull()
            }
            runCatching {
                mediaRouter?.removeCallback(routerCallback)
                mediaRouter?.addCallback(
                    MediaRouter.ROUTE_TYPE_LIVE_VIDEO,
                    routerCallback,
                    MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN or MediaRouter.CALLBACK_FLAG_UNFILTERED_EVENTS
                )
                callbacksRegistered = true
            }
            triggerWifiDisplayScanBestEffort()
            _state.update {
                it.copy(
                    isScanning = true,
                    statusMessage = "Đang quét TV Smart View / Miracast quanh đây..."
                )
            }
            refreshStateInternal()
        }
    }

    private fun triggerWifiDisplayScanBestEffort() {
        // Kích hoạt WifiDisplay scan hệ thống nếu ROM hỗ trợ (hoàn toàn an toàn, không crash nếu bị chặn quyền)
        runCatching {
            val dm = displayManager ?: return@runCatching
            dm.javaClass.getMethod("scanWifiDisplays").invoke(dm)
        }
    }

    @Suppress("DEPRECATION")
    fun connectToRoute(routeId: String): Boolean {
        val router = mediaRouter ?: return false
        val target = routeMap[routeId] ?: return false
        return runCatching {
            router.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO, target)
            _state.update {
                it.copy(statusMessage = "Đang kết nối tới ${target.name}...")
            }
            mainHandler.postDelayed({ refreshStateInternal() }, 600L)
            mainHandler.postDelayed({ refreshStateInternal() }, 1800L)
            true
        }.getOrElse {
            _state.update {
                it.copy(statusMessage = "Không thể kết nối trực tiếp tới ${target.name} — hãy thử nút Smart View bên dưới.")
            }
            false
        }
    }

    @Suppress("DEPRECATION")
    fun disconnectWirelessRoute(): Boolean {
        val router = mediaRouter ?: return false
        return runCatching {
            val defRoute = router.defaultRoute
            router.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO, defRoute)
            runCatching {
                val dm = displayManager
                dm?.javaClass?.getMethod("disconnectWifiDisplay")?.invoke(dm)
            }
            _state.update { it.copy(statusMessage = "Đã ngắt kết nối chiếu TV không dây.") }
            mainHandler.postDelayed({ refreshStateInternal() }, 450L)
            true
        }.getOrDefault(false)
    }

    /**
     * Mở Samsung Smart View / Cast giữ nguyên trên màn hình ngoài (KHÔNG hỏi mở màn hình trong!):
     * 1. Ưu tiên Wireless ADB `am start --display <coverId>` (vượt 100% chặn Cài đặt của One UI trên Flex Window!).
     * 2. Dự phòng Accessibility bấm thẳng ô "Smart View" ngay trên Quick Panel màn hình ngoài.
     * 3. Dự phòng mở trực tiếp hộp thoại Smart View nổi (`CastingDialogActivity`) gắn chặt `launchDisplayId = coverId`.
     */
    fun triggerSmartViewStrictlyOnCover(
        context: Context,
        quickActions: QuickActionsController,
        coverDisplayId: Int?,
        preferQuickTile: Boolean = false
    ) {
        val resolvedCoverId = coverDisplayId?.takeIf { it != Display.DEFAULT_DISPLAY }
            ?: CoverAppLauncher.resolveActivePhoneDisplayId(context)

        if (preferQuickTile && FlipControlAccessibilityService.isEnabled) {
            _state.update { it.copy(statusMessage = "Đang mở ô Smart View trên bảng điều khiển nhanh...") }
            FlipControlAccessibilityService.toggleOneUiQuickTile(
                keywords = listOf("smart view", "smartview", "phan chieu", "trinh chieu", "cast", "screen mirroring"),
                friendlyName = "Smart View",
                allowRetap = false,
                onFinished = { ok ->
                    if (!ok) {
                        quickActions.openTvMirrorOrSmartView(preferredDisplayId = resolvedCoverId)
                    }
                    mainHandler.postDelayed({ refreshStateInternal() }, 900L)
                }
            )
            return
        }

        if (resolvedCoverId != Display.DEFAULT_DISPLAY && WirelessAdbEngine.isConnected()) {
            _state.update { it.copy(statusMessage = "Đang mở Smart View ngay trên màn hình ngoài #$resolvedCoverId...") }
            WirelessAdbEngine.launchSmartViewOnDisplayAsync(resolvedCoverId) { adbOk ->
                if (!adbOk) {
                    quickActions.openTvMirrorOrSmartView(preferredDisplayId = resolvedCoverId)
                }
                mainHandler.postDelayed({ refreshStateInternal() }, 900L)
            }
            return
        }

        _state.update { it.copy(statusMessage = "Đang mở hộp thoại Smart View trên màn hiện tại...") }
        quickActions.openTvMirrorOrSmartView(preferredDisplayId = resolvedCoverId)
        mainHandler.postDelayed({ refreshStateInternal() }, 1000L)
    }

    @Suppress("DEPRECATION")
    fun refreshStateInternal() {
        val ctx = appContext ?: return
        val dm = displayManager ?: (ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
        val router = mediaRouter ?: (ctx.getSystemService(Context.MEDIA_ROUTER_SERVICE) as? MediaRouter)

        var extDisplay: Display? = null
        var extRes = ""
        var isWireless = false
        if (dm != null) {
            val presIds = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .filter { it.displayId != Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON }
                .map { it.displayId }
                .toSet()
            extDisplay = dm.displays.firstOrNull { DisplayProfile.isRealExternalDisplay(it, presIds) }
            if (extDisplay != null) {
                val metrics = android.util.DisplayMetrics()
                runCatching { extDisplay.getRealMetrics(metrics) }
                if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                    extRes = "${maxOf(metrics.widthPixels, metrics.heightPixels)}×${minOf(metrics.widthPixels, metrics.heightPixels)}"
                }
                isWireless = CoverAppLauncher.isWirelessOrMirrorDisplay(extDisplay)
            }
        }

        val discovered = mutableListOf<CastTvRouteItem>()
        routeMap.clear()
        if (router != null) {
            val defaultRoute = runCatching { router.defaultRoute }.getOrNull()
            val selectedRoute = runCatching { router.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO) }.getOrNull()
            val count = runCatching { router.routeCount }.getOrDefault(0)
            for (i in 0 until count) {
                val info = runCatching { router.getRouteAt(i) }.getOrNull() ?: continue
                if (info == defaultRoute) continue
                val supportsVideo = (info.supportedTypes and MediaRouter.ROUTE_TYPE_LIVE_VIDEO) != 0
                if (!supportsVideo) continue
                val nameStr = runCatching { info.getName(ctx)?.toString() }.getOrNull()?.trim().orEmpty()
                if (nameStr.isBlank()) continue
                val descStr = runCatching { info.description?.toString()?.trim() }.getOrNull().orEmpty()
                val statusStr = runCatching { info.status?.toString()?.trim() }.getOrNull().orEmpty()
                val isSelected = selectedRoute != null && info == selectedRoute
                val isConnecting = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    runCatching { info.isConnecting }.getOrDefault(false)
                } else false
                val isEnabled = runCatching { info.isEnabled }.getOrDefault(true)
                val hasPres = runCatching { info.presentationDisplay != null }.getOrDefault(false)
                val id = "${i}_${nameStr}_${descStr}"
                routeMap[id] = info
                discovered.add(
                    CastTvRouteItem(
                        id = id,
                        name = nameStr,
                        description = descStr,
                        statusText = when {
                            isSelected && hasPres -> "Đang chiếu lên TV"
                            isConnecting -> "Đang kết nối..."
                            isSelected -> "Đã chọn"
                            statusStr.isNotBlank() -> statusStr
                            else -> "Sẵn sàng kết nối không dây"
                        },
                        isSelected = isSelected,
                        isConnecting = isConnecting,
                        isEnabled = isEnabled,
                        hasPresentationDisplay = hasPres
                    )
                )
            }
        }

        val dexShowing = CoverWorkspaceService.isDexPresentationShowing
        val msg = when {
            extDisplay != null -> "Đã kết nối ${extDisplay.name.ifBlank { "TV / Màn rời #${extDisplay.displayId}" }} (${extRes.ifBlank { "Full HD" }}) — dùng DeX trực tiếp trên màn ngoài!"
            discovered.isNotEmpty() -> "Tìm thấy ${discovered.size} TV không dây — chạm tên TV để chiếu ngay không cần mở máy!"
            else -> "Đang quét TV Miracast/Smart View... Cắm cáp USB-C/HDMI hoặc bật Smart View trên màn ngoài."
        }

        _state.update {
            it.copy(
                routes = discovered,
                connectedExternalDisplayId = extDisplay?.displayId,
                connectedExternalDisplayName = extDisplay?.name?.ifBlank { "Màn hình rời #${extDisplay.displayId}" },
                connectedResolution = extRes,
                isWirelessDisplay = isWireless,
                isDexShowing = dexShowing,
                statusMessage = msg
            )
        }
    }
}
