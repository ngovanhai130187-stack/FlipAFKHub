package com.flipafk.hub.dexb

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.flipafk.hub.MainActivity
import vn.chrelay.dexbpersonal2.Dexb2Container
import vn.chrelay.dexbpersonal2.core.model.VerifiedDexMode

/**
 * Ô Cài đặt nhanh "Desktop One UI" đọc trạng thái xác minh thật từ **DexB Personal 2.0** (`Dexb2Container`):
 * Không bao giờ báo đang bật nếu chưa xác minh thật `DEX_ACTIVE_DIRECT` / `DEX_ACTIVE_VIRTUAL`.
 */
class DexbQuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val container = Dexb2Container.get(applicationContext)
        container.displayRepository.refreshDisplays()
        val dexSnap = container.dexControllerRepository.state.value
        val displays = container.displayRepository.state.value.connectedDisplays

        val isActive = dexSnap.verifiedMode.isDesktopActive
        tile.state = if (isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                dexSnap.verifiedMode == VerifiedDexMode.DEX_ACTIVE_VIRTUAL -> "Màn ảo"
                dexSnap.verifiedMode == VerifiedDexMode.DEX_ACTIVE_FALLBACK -> "Desktop Pixdesk"
                dexSnap.verifiedMode == VerifiedDexMode.DEX_ACTIVE_DIRECT -> "Cửa sổ tự do"
                displays.isEmpty() -> "Chờ màn hình ngoài"
                dexSnap.isControllerReady -> "Sẵn sàng mở DeX"
                else -> "Chờ kết nối ADB"
            }
        }
        tile.updateTile()
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_DEXB_TILE
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        fun refresh(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, DexbQuickTileService::class.java))
            }
        }
    }
}
