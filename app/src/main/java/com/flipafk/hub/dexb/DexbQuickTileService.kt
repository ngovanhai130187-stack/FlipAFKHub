package com.flipafk.hub.dexb

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.flipafk.hub.MainActivity

/**
 * Ô Cài đặt nhanh "Desktop One UI" giúp bật/tắt Samsung One UI Desktop trực tiếp từ thanh Quick Settings —
 * sao chép nguyên bản `DeskTile.java` trong DexB Cá Nhân 1.6!
 */
class DexbQuickTileService : TileService() {

    private var revision: Int = 0

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val rev = ++revision
        val engine = DexbEngineManager.get(this)
        val screens = engine.screens()

        tile.state = Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (screens.isEmpty()) "Chờ màn hình ngoài" else "Điều khiển màn hình ngoài"
        }
        tile.updateTile()

        val svc = engine.service
        if (screens.size == 1 && svc != null) {
            val dispId = screens[0].displayId
            engine.worker.execute {
                val isFreeform = runCatching { svc.mode(dispId) == "freeform" }.getOrDefault(false)
                engine.mainHandler.post {
                    if (rev != revision) return@post
                    val currentTile = qsTile ?: return@post
                    currentTile.state = if (isFreeform) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        currentTile.subtitle = if (isFreeform) "Cửa sổ tự do" else "Mở desktop One UI"
                    }
                    currentTile.updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        revision++
        super.onStopListening()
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
