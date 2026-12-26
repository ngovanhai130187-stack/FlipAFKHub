package vn.chrelay.dexbpersonal2.feature.settings.data

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.flipafk.hub.R
import com.flipafk.hub.dexb.DexbQuickTileService
import kotlinx.coroutines.flow.Flow
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferences
import vn.chrelay.dexbpersonal2.core.datastore.DexbPreferencesDataStore
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.core.model.ThemeMode

interface SettingsRepository {
    val preferencesFlow: Flow<DexbPreferences>
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setPreferredBackend(backend: PrivilegeBackend)
    suspend fun setAutoOpenDexEnabled(enabled: Boolean)
    suspend fun setAutoRestoreOnDisconnect(enabled: Boolean)
    suspend fun setSmoothWirelessEnabled(enabled: Boolean)
    suspend fun setPreferVirtualPresentation(prefer: Boolean)
    suspend fun exportConfigJson(): String
    suspend fun importConfigJson(rawJson: String): Result<Unit>
    suspend fun resetDefaults()
    fun requestAddQuickSettingsTile(onResult: (String) -> Unit)
    fun openDeveloperOptions(): Boolean
    fun openOverlayPermissionSettings(): Boolean
    fun openNotificationSettings(): Boolean
}

class SettingsRepositoryImpl(
    private val context: Context,
    private val preferencesDataStore: DexbPreferencesDataStore
) : SettingsRepository {

    override val preferencesFlow: Flow<DexbPreferences> = preferencesDataStore.preferencesFlow

    override suspend fun setThemeMode(mode: ThemeMode) = preferencesDataStore.setThemeMode(mode)

    override suspend fun setPreferredBackend(backend: PrivilegeBackend) =
        preferencesDataStore.setPreferredBackend(backend)

    override suspend fun setAutoOpenDexEnabled(enabled: Boolean) =
        preferencesDataStore.setAutoOpenDexEnabled(enabled)

    override suspend fun setAutoRestoreOnDisconnect(enabled: Boolean) =
        preferencesDataStore.setAutoRestoreOnDisconnect(enabled)

    override suspend fun setSmoothWirelessEnabled(enabled: Boolean) =
        preferencesDataStore.setSmoothWirelessEnabled(enabled)

    override suspend fun setPreferVirtualPresentation(prefer: Boolean) =
        preferencesDataStore.setPreferVirtualPresentation(prefer)

    override suspend fun exportConfigJson(): String = preferencesDataStore.exportToJson()

    override suspend fun importConfigJson(rawJson: String): Result<Unit> =
        preferencesDataStore.importFromJson(rawJson)

    override suspend fun resetDefaults() = preferencesDataStore.resetAllDefaults()

    override fun requestAddQuickSettingsTile(onResult: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onResult("Kéo thanh Cài đặt nhanh và thêm ô 'Desktop One UI' thủ công.")
            return
        }
        val statusBar = context.getSystemService(StatusBarManager::class.java)
        if (statusBar == null) {
            onResult("Không tìm thấy StatusBarManager trên thiết bị.")
            return
        }
        runCatching {
            statusBar.requestAddTileService(
                ComponentName(context, DexbQuickTileService::class.java),
                "Desktop One UI",
                Icon.createWithResource(context, R.drawable.ic_dexb_desktop),
                context.mainExecutor
            ) { code ->
                val msg = when (code) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Đã thêm ô Desktop One UI vào thanh Cài đặt nhanh."
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Ô Desktop One UI đã có sẵn trên thanh Cài đặt nhanh."
                    else -> "Bạn có thể thêm ô Desktop One UI thủ công trong phần sửa Quick Settings."
                }
                onResult(msg)
            }
        }.onFailure {
            onResult("Không thể yêu cầu thêm Quick Tile: ${it.message}")
        }
    }

    override fun openDeveloperOptions(): Boolean {
        val intents = listOf(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (i in intents) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(i); true }.getOrDefault(false)) return true
        }
        return false
    }

    override fun openOverlayPermissionSettings(): Boolean {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    override fun openNotificationSettings(): Boolean {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }
}
