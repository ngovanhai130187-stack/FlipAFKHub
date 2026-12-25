package com.flipafk.hub.dex

import com.flipafk.hub.data.CoverSessionStore
import com.flipafk.hub.data.DexWindowPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test kiểm chứng toàn bộ logic responsive cho 4 bộ màn hình chuẩn:
 * 1. 16:9 Full HD Monitor (1920×1080, DELL E2314H)
 * 2. 16:9 4K TV (3840×2160 + TV Overscan 4%)
 * 3. 21:9 Ultrawide Monitor (2560×1080)
 * 4. 9:16 Portrait Display (1080×1920 — tự chuyển chia Trái/Phải sang Trên/Dưới)
 */
class ExternalDisplayManagerTest {

    @Test
    fun profile1_16by9_1080p_monitor() {
        assertEquals("16:9", ExternalDisplayManager.classifyAspectRatioLabel(1920, 1080))
        assertEquals(180, ExternalDisplayManager.computeSmartAutoDpi(1920, 1080, isTv = false))

        val full = ExternalDisplayManager.computeResponsiveBoundsPx(1920, 1080, 48, 0, DexWindowPlacement.FULLSCREEN)
        assertEquals(WindowBoundsPx(0, 0, 1920, 1032), full)

        val left = ExternalDisplayManager.computeResponsiveBoundsPx(1920, 1080, 48, 0, DexWindowPlacement.LEFT_HALF)
        val right = ExternalDisplayManager.computeResponsiveBoundsPx(1920, 1080, 48, 0, DexWindowPlacement.RIGHT_HALF)
        assertEquals(WindowBoundsPx(0, 0, 960, 1032), left)
        assertEquals(WindowBoundsPx(960, 0, 1920, 1032), right)

        val floating = ExternalDisplayManager.computeResponsiveBoundsPx(1920, 1080, 48, 0, DexWindowPlacement.FLOATING)
        assertTrue(floating.left > 0 && floating.right < 1920 && floating.bottom < 1032)

        assertEquals(0f to 0f, ExternalDisplayManager.mapNormalizedToDisplayPx(0f, 0f, 1920, 1080))
        assertEquals(1919f to 1079f, ExternalDisplayManager.mapNormalizedToDisplayPx(1f, 1f, 1920, 1080))
    }

    @Test
    fun profile2_16by9_4k_tv_with_overscan() {
        assertEquals("16:9", ExternalDisplayManager.classifyAspectRatioLabel(3840, 2160))
        assertEquals(360, ExternalDisplayManager.computeSmartAutoDpi(3840, 2160, isTv = true))
        assertTrue(ExternalDisplayManager.looksLikeTvDisplay("Samsung Smart TV 4K", 3840, 2160, isWireless = true))

        val (padX, padY) = ExternalDisplayManager.computeOverscanInsetsPx(3840, 2160, 4)
        assertEquals(77, padX)
        assertEquals(43, padY)

        val full = ExternalDisplayManager.computeResponsiveBoundsPx(3840, 2160, 96, 4, DexWindowPlacement.FULLSCREEN)
        assertEquals(WindowBoundsPx(77, 43, 3840 - 77, 2160 - 43 - 96), full)

        val (maxX, maxY) = ExternalDisplayManager.mapNormalizedToDisplayPx(1f, 1f, 3840, 2160)
        assertEquals(3839f, maxX, 0.01f)
        assertEquals(2159f, maxY, 0.01f)
    }

    @Test
    fun profile3_21by9_ultrawide_2560x1080() {
        assertEquals("21:9", ExternalDisplayManager.classifyAspectRatioLabel(2560, 1080))
        assertEquals(180, ExternalDisplayManager.computeSmartAutoDpi(2560, 1080, isTv = false))

        val (tw, th) = ExternalDisplayManager.resolveTargetSizePx(1920, 1080, DexAspectPreset.RATIO_21_9, DexResolutionOption.RES_1080P)
        assertEquals(2520, tw)
        assertEquals(1080, th)

        val left = ExternalDisplayManager.computeResponsiveBoundsPx(2560, 1080, 48, 0, DexWindowPlacement.LEFT_HALF)
        val right = ExternalDisplayManager.computeResponsiveBoundsPx(2560, 1080, 48, 0, DexWindowPlacement.RIGHT_HALF)
        assertEquals(1280, left.width)
        assertEquals(1280, right.width)
        assertEquals(left.right, right.left)

        val (midX, midY) = ExternalDisplayManager.mapNormalizedToDisplayPx(0.5f, 0.5f, 2560, 1080)
        assertEquals(1279.5f, midX, 0.1f)
        assertEquals(539.5f, midY, 0.1f)
    }

    @Test
    fun profile4_9by16_portrait_1080x1920_vertical_split() {
        assertEquals("9:16", ExternalDisplayManager.classifyAspectRatioLabel(1080, 1920))
        assertEquals(180, ExternalDisplayManager.computeSmartAutoDpi(1080, 1920, isTv = false))

        val topHalf = ExternalDisplayManager.computeResponsiveBoundsPx(1080, 1920, 48, 2, DexWindowPlacement.LEFT_HALF)
        val bottomHalf = ExternalDisplayManager.computeResponsiveBoundsPx(1080, 1920, 48, 2, DexWindowPlacement.RIGHT_HALF)

        // Màn hình dọc 9:16 -> LEFT_HALF thành nửa TRÊN, RIGHT_HALF thành nửa DƯỚI (trải hết bề ngang an toàn)
        assertEquals(topHalf.left, bottomHalf.left)
        assertEquals(topHalf.right, bottomHalf.right)
        assertEquals(topHalf.bottom, bottomHalf.top)
        assertTrue(topHalf.height > 800 && bottomHalf.height > 800)

        val (maxX, maxY) = ExternalDisplayManager.mapNormalizedToDisplayPx(1f, 1f, 1080, 1920)
        assertEquals(1079f, maxX, 0.01f)
        assertEquals(1919f, maxY, 0.01f)
    }

    @Test
    fun dexAppCompatibilityFilter_excludesPhoneOnlyAndBlockedApps() {
        assertTrue(DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage("com.flipafk.hub"))
        assertTrue(DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage("com.samsung.android.goodlock"))
        assertTrue(DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage("com.samsung.android.multistar"))
        assertTrue(DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage("com.sec.android.app.launcher"))
        assertTrue(DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage("com.samsung.android.app.aodservice"))

        assertFalse(DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage("com.android.chrome"))
        assertFalse(DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage("com.google.android.youtube"))
        assertFalse(DexAppCompatibilityFilter.isIntrinsicPhoneOnlyPackage("com.zing.zalo"))

        val input = listOf(
            "com.flipafk.hub",
            "com.samsung.android.goodlock",
            "com.android.chrome",
            "com.google.android.youtube",
            "com.zing.zalo",
            "com.blocked.oem.app",
            "com.user.hidden.app"
        )
        val filtered = DexAppCompatibilityFilter.filterCompatiblePackagesPure(
            packages = input,
            hiddenPackages = setOf("com.user.hidden.app"),
            runtimeBlockedPackages = setOf("com.blocked.oem.app")
        )
        assertEquals(
            listOf("com.android.chrome", "com.google.android.youtube", "com.zing.zalo"),
            filtered
        )
    }

    @Test
    fun coverSessionStore_preservesLaunchGraceWindowAgainstTrailingWindowEvent() {
        CoverSessionStore.clearCoverUserAppLaunch()
        CoverSessionStore.recordCoverUserAppLaunch("com.zing.zalo")
        val launchMs = CoverSessionStore.state.value.lastCoverUserAppLaunchMs
        assertTrue(launchMs > 0L)

        // Trailing TYPE_WINDOW_STATE_CHANGED từ com.flipafk.hub ngay sau khi bấm mở app
        // TUYỆT ĐỐI không được xóa cửa sổ chống nhảy cảnh về Cover Home!
        CoverSessionStore.markPixdeskCoverActive()
        assertEquals("com.zing.zalo", CoverSessionStore.state.value.lastCoverUserAppPkg)
        assertEquals(launchMs, CoverSessionStore.state.value.lastCoverUserAppLaunchMs)
    }

    @Test
    fun v130_defaultThemeIsBrightS24UltraNotBlack() {
        val defaults = com.flipafk.hub.model.PixdeskSettings()
        assertEquals(com.flipafk.hub.model.PixdeskUiStyle.APPLLAMA_LIGHT, defaults.uiStyle)
        assertEquals(com.flipafk.hub.model.PixdeskWallpaperPreset.S24_AURORA_SKY, defaults.wallpaperPreset)
        assertFalse(defaults.wallpaperPreset.isDark)
        // Bảo đảm không có preset hình nền nào dùng nền đen tuyền #000000
        com.flipafk.hub.model.PixdeskWallpaperPreset.entries.forEach { preset ->
            assertTrue("Preset ${preset.id} must not be pure black", preset.topLeftHex != 0xFF000000L)
            assertTrue("Preset ${preset.id} must not be pure black", preset.bottomRightHex != 0xFF000000L)
        }
    }

    @Test
    fun v131_toggleHiddenAppsRemovesAndRestoresAcrossPhoneCoverAndDex() {
        val allPkgs = listOf("com.android.chrome", "com.zing.zalo", "com.game.clutter", "com.app.unused")
        val afterHide = setOf("com.game.clutter", "com.app.unused")
        val visibleAfterHide = DexAppCompatibilityFilter.filterCompatiblePackagesPure(
            packages = allPkgs,
            hiddenPackages = afterHide,
            runtimeBlockedPackages = emptySet()
        )
        assertEquals(listOf("com.android.chrome", "com.zing.zalo"), visibleAfterHide)

        // Bật hiện lại 1 app
        val afterUnhideOne = afterHide - "com.game.clutter"
        val visibleAfterUnhideOne = DexAppCompatibilityFilter.filterCompatiblePackagesPure(
            packages = allPkgs,
            hiddenPackages = afterUnhideOne,
            runtimeBlockedPackages = emptySet()
        )
        assertEquals(listOf("com.android.chrome", "com.zing.zalo", "com.game.clutter"), visibleAfterUnhideOne)

        // Hiện lại tất cả
        val visibleAll = DexAppCompatibilityFilter.filterCompatiblePackagesPure(
            packages = allPkgs,
            hiddenPackages = emptySet(),
            runtimeBlockedPackages = emptySet()
        )
        assertEquals(allPkgs, visibleAll)
    }

    @Test
    fun v132_dexPlayStoreAutoInstallFlowAndOfficialButtonLabels() {
        assertTrue(DexPlayStoreManager.catalog.size >= 20)
        assertTrue(DexPlayStoreManager.isOfficialPlayStoreInstallButtonLabel("Cài đặt"))
        assertTrue(DexPlayStoreManager.isOfficialPlayStoreInstallButtonLabel("Install"))
        assertTrue(DexPlayStoreManager.isOfficialPlayStoreInstallButtonLabel("Cập nhật"))
        assertTrue(DexPlayStoreManager.isOfficialPlayStoreInstallButtonLabel("Update"))
        assertFalse(DexPlayStoreManager.isOfficialPlayStoreInstallButtonLabel("Gỡ cài đặt"))
        assertFalse(DexPlayStoreManager.isOfficialPlayStoreInstallButtonLabel("Uninstall"))

        DexPlayStoreManager.clearPendingAutoInstall()
        DexPlayStoreManager.setAutoClickInstallEnabled(true)
        assertFalse(DexPlayStoreManager.hasActiveAutoClickWindow())

        DexPlayStoreManager.beginPendingAutoInstall("com.google.android.youtube", "YouTube", 2)
        assertTrue(DexPlayStoreManager.hasActiveAutoClickWindow())

        DexPlayStoreManager.markAutoClickFired()
        assertFalse(DexPlayStoreManager.hasActiveAutoClickWindow())

        val (shouldAutoLaunch, label, dispId) = DexPlayStoreManager.onPackageInstalled("com.google.android.youtube")
        assertTrue(shouldAutoLaunch)
        assertEquals("YouTube", label)
        assertEquals(2, dispId)
        assertEquals(null, DexPlayStoreManager.state.value.pendingPackageName)
    }

    @Test
    fun v140_dexbOneUiDesktopEngineConstantsAndState() {
        // Xác minh bộ cờ Trusted VirtualDisplay 0x20541 (132417) & Launcher chính chủ Samsung One UI Desktop
        assertEquals(0x20541, com.flipafk.hub.dexb.DexbDesktopService.VIRTUAL_DISPLAY_FLAGS)
        assertEquals(132417, com.flipafk.hub.dexb.DexbDesktopService.VIRTUAL_DISPLAY_FLAGS)
        assertEquals(
            "com.sec.android.app.launcher/com.honeyspace.dexservice.SecondaryLauncher",
            com.flipafk.hub.dexb.DexbDesktopService.LAUNCHER
        )
        assertEquals("PRESENTATION_REQUIRED", com.flipafk.hub.dexb.DexbDesktopService.PRESENTATION_REQUIRED)
        assertEquals("com.flipafk.hub.dexb.wireless", com.flipafk.hub.dexb.DexbWirelessController.AUTHORITY)
        assertEquals(0xffff9b, com.flipafk.hub.dexb.IDexbDesktop.Stub.TRANSACTION_destroy)

        // Kiểm tra định dạng mã phiên 32 ký tự hex (chống chèn lệnh shell)
        assertTrue(com.flipafk.hub.dexb.DexbLocalAdb.isValidToken("0123456789abcdef0123456789abcdef"))
        assertFalse(com.flipafk.hub.dexb.DexbLocalAdb.isValidToken("short"))
        assertFalse(com.flipafk.hub.dexb.DexbLocalAdb.isValidToken("0123456789abcdef0123456789abcde;rm"))

        // Kiểm tra trạng thái UI tóm tắt DexB
        val idle = com.flipafk.hub.dexb.DexbUiState()
        assertEquals("Chờ thiết lập", idle.stateLabel)
        assertEquals("Chưa xong", idle.setupLabel)
        assertFalse(idle.isRunningOnSelected)

        val running = com.flipafk.hub.dexb.DexbUiState(
            isConnected = true,
            sessionOutputId = 2,
            selectedDisplayId = 2,
            screens = listOf(com.flipafk.hub.dexb.DexbScreenSummary(2, "DELL E2314H", 1920, 1080, 60, isWireless = false))
        )
        assertEquals("Đang chạy", running.stateLabel)
        assertEquals("Sẵn sàng", running.setupLabel)
        assertTrue(running.isRunningOnSelected)
        assertEquals("1920 × 1080  ·  60 Hz", running.selectedScreen?.resolutionLabel)
        assertEquals("Màn hình cáp ngoài", running.selectedScreen?.connectionTypeLabel)
    }

    @Test
    fun v150_dexbUnifiedWirelessTvAndWiredFallback() {
        val smartTv = com.flipafk.hub.dexb.DexbScreenSummary(
            displayId = 3,
            name = "[TV] Samsung 7 Series",
            width = 1920,
            height = 1080,
            refreshHz = 60,
            isWireless = true
        )
        assertEquals("Phản chiếu TV không dây", smartTv.connectionTypeLabel)
        assertEquals("1920 × 1080  ·  60 Hz", smartTv.resolutionLabel)

        // Mọi lỗi từ chối direct task hosting trên TV Smart View / HDMI mirror-only đều tự động rơi về Trusted VirtualDisplay 0x20541
        assertTrue(com.flipafk.hub.dexb.DexbDesktopService.shouldFallbackToPresentation("One UI chưa bật cửa sổ tự do."))
        assertTrue(com.flipafk.hub.dexb.DexbDesktopService.shouldFallbackToPresentation("Chế độ cửa sổ chưa được hỗ trợ: mode=undefined"))
        assertTrue(com.flipafk.hub.dexb.DexbDesktopService.shouldFallbackToPresentation("canHostTasks false"))
        assertTrue(com.flipafk.hub.dexb.DexbDesktopService.shouldFallbackToPresentation("SecurityException: secondary_home not allowed"))
        assertFalse(com.flipafk.hub.dexb.DexbDesktopService.shouldFallbackToPresentation("Màn hình ngoài đã ngắt."))
        assertFalse(com.flipafk.hub.dexb.DexbDesktopService.shouldFallbackToPresentation(null))
    }
}
