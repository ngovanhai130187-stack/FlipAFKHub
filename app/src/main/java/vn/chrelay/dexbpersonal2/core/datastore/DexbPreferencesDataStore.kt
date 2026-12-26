package vn.chrelay.dexbpersonal2.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import vn.chrelay.dexbpersonal2.core.model.PrivilegeBackend
import vn.chrelay.dexbpersonal2.feature.wirelessadb.data.LegacyAdbKey
import vn.chrelay.dexbpersonal2.core.model.ThemeMode
import java.io.IOException

private val Context.dexb2DataStore: DataStore<Preferences> by preferencesDataStore(name = "dexb_personal_2_prefs")

data class DexbPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val preferredBackend: PrivilegeBackend = PrivilegeBackend.WIRELESS_ADB,
    val wirelessPaired: Boolean = false,
    val manualAdbPort: Int = 0,
    val softKeyboardEnabled: Boolean = false,
    val phoneScreenOffEnabled: Boolean = false,
    val autoOpenDexEnabled: Boolean = true,
    val autoRestoreOnDisconnect: Boolean = true,
    val preferVirtualPresentation: Boolean = true,
    val smoothWirelessEnabled: Boolean = true,
    val legacyMigrated: Boolean = false
)

class DexbPreferencesDataStore(private val context: Context) {

    private val dataStore: DataStore<Preferences> = context.applicationContext.dexb2DataStore

    val preferencesFlow: Flow<DexbPreferences> = dataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs ->
            DexbPreferences(
                themeMode = ThemeMode.fromKey(prefs[KEY_THEME_MODE]),
                preferredBackend = PrivilegeBackend.fromKey(prefs[KEY_PREFERRED_BACKEND]),
                wirelessPaired = prefs[KEY_WIRELESS_PAIRED] ?: false,
                manualAdbPort = prefs[KEY_MANUAL_ADB_PORT] ?: 0,
                softKeyboardEnabled = prefs[KEY_SOFT_KEYBOARD] ?: false,
                phoneScreenOffEnabled = prefs[KEY_PHONE_SCREEN_OFF] ?: false,
                autoOpenDexEnabled = prefs[KEY_AUTO_OPEN_DEX] ?: true,
                autoRestoreOnDisconnect = prefs[KEY_AUTO_RESTORE] ?: true,
                preferVirtualPresentation = prefs[KEY_PREFER_VIRTUAL] ?: true,
                smoothWirelessEnabled = prefs[KEY_SMOOTH_WIRELESS] ?: true,
                legacyMigrated = prefs[KEY_LEGACY_MIGRATED] ?: false
            )
        }

    suspend fun current(): DexbPreferences = preferencesFlow.first()

    /**
     * Di chuyển tự động 1 lần trạng thái ghép đôi Wireless ADB và tùy chọn cũ từ bản V1.5.0 (`dexb_wireless` / `dexb_user`)
     * để người dùng đã ghép đôi trước đó không phải mất công ghép lại.
     */
    suspend fun migrateFromLegacyIfNeeded() {
        val snap = current()
        if (!snap.wirelessPaired && LegacyAdbKey.isPaired(context)) {
            dataStore.edit { it[KEY_WIRELESS_PAIRED] = true }
        }
        if (!snap.legacyMigrated) {
            val legacyWireless = context.getSharedPreferences("dexb_wireless", Context.MODE_PRIVATE)
            val legacyUser = context.getSharedPreferences("dexb_user", Context.MODE_PRIVATE)
            val legacyPaired = legacyWireless.getBoolean("paired", false)
            val legacyPreferredWireless = legacyWireless.getBoolean("preferred", true)
            val legacyPort = legacyWireless.getInt("connectionPort", 0)
            val legacySoftKb = legacyUser.getBoolean("softKeyboard", false)
            val legacyPhoneOff = legacyUser.getBoolean("phoneScreenOff", false)

            dataStore.edit { p ->
                if (legacyPaired) p[KEY_WIRELESS_PAIRED] = true
                if (legacyPort in 1..65535) p[KEY_MANUAL_ADB_PORT] = legacyPort
                p[KEY_PREFERRED_BACKEND] = if (legacyPreferredWireless) {
                    PrivilegeBackend.WIRELESS_ADB.storageKey
                } else {
                    PrivilegeBackend.SHIZUKU.storageKey
                }
                p[KEY_SOFT_KEYBOARD] = legacySoftKb
                // Mặc định BẬT tự chuyển sang DeX + Virtual 0x20541 khi cắm màn hình rời/TV
                p[KEY_AUTO_OPEN_DEX] = true
                p[KEY_PREFER_VIRTUAL] = true
                p[KEY_PHONE_SCREEN_OFF] = legacyPhoneOff
                p[KEY_LEGACY_MIGRATED] = true
                p[KEY_AUTO_DEX_V21_APPLIED] = true
            }
            return
        }
        // Nâng cấp 1 lần từ V2.0.0 -> V2.1.0: bật tự chuyển từ phản chiếu sang DeX & ưu tiên Virtual 0x20541
        val rawPrefs = dataStore.data.catch { emit(emptyPreferences()) }.first()
        if (rawPrefs[KEY_AUTO_DEX_V21_APPLIED] != true) {
            dataStore.edit { p ->
                p[KEY_AUTO_OPEN_DEX] = true
                p[KEY_PREFER_VIRTUAL] = true
                p[KEY_AUTO_DEX_V21_APPLIED] = true
            }
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[KEY_THEME_MODE] = mode.storageKey }
    }

    suspend fun setPreferredBackend(backend: PrivilegeBackend) {
        dataStore.edit { it[KEY_PREFERRED_BACKEND] = backend.storageKey }
    }

    suspend fun setWirelessPaired(paired: Boolean) {
        dataStore.edit { it[KEY_WIRELESS_PAIRED] = paired }
    }

    suspend fun setManualAdbPort(port: Int) {
        dataStore.edit { it[KEY_MANUAL_ADB_PORT] = port.coerceIn(0, 65535) }
    }

    suspend fun setSoftKeyboardEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_SOFT_KEYBOARD] = enabled }
    }

    suspend fun setPhoneScreenOffEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_PHONE_SCREEN_OFF] = enabled }
    }

    suspend fun setAutoOpenDexEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_OPEN_DEX] = enabled }
    }

    suspend fun setAutoRestoreOnDisconnect(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_RESTORE] = enabled }
    }

    suspend fun setPreferVirtualPresentation(prefer: Boolean) {
        dataStore.edit { it[KEY_PREFER_VIRTUAL] = prefer }
    }

    suspend fun setSmoothWirelessEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_SMOOTH_WIRELESS] = enabled }
    }

    suspend fun resetAllDefaults() {
        dataStore.edit { p ->
            val keepPaired = p[KEY_WIRELESS_PAIRED] ?: false
            val keepPort = p[KEY_MANUAL_ADB_PORT] ?: 0
            p.clear()
            p[KEY_WIRELESS_PAIRED] = keepPaired
            p[KEY_MANUAL_ADB_PORT] = keepPort
            p[KEY_LEGACY_MIGRATED] = true
        }
    }

    suspend fun exportToJson(): String {
        val cur = current()
        return JSONObject().apply {
            put("app", "DexB Personal 2.0")
            put("schemaVersion", 1)
            put("themeMode", cur.themeMode.storageKey)
            put("preferredBackend", cur.preferredBackend.storageKey)
            put("manualAdbPort", cur.manualAdbPort)
            put("softKeyboardEnabled", cur.softKeyboardEnabled)
            put("phoneScreenOffEnabled", cur.phoneScreenOffEnabled)
            put("autoOpenDexEnabled", cur.autoOpenDexEnabled)
            put("autoRestoreOnDisconnect", cur.autoRestoreOnDisconnect)
            put("preferVirtualPresentation", cur.preferVirtualPresentation)
            put("smoothWirelessEnabled", cur.smoothWirelessEnabled)
        }.toString(2)
    }

    suspend fun importFromJson(rawJson: String): Result<Unit> = runCatching {
        val obj = JSONObject(rawJson)
        dataStore.edit { p ->
            if (obj.has("themeMode")) p[KEY_THEME_MODE] = ThemeMode.fromKey(obj.optString("themeMode")).storageKey
            if (obj.has("preferredBackend")) p[KEY_PREFERRED_BACKEND] = PrivilegeBackend.fromKey(obj.optString("preferredBackend")).storageKey
            if (obj.has("manualAdbPort")) p[KEY_MANUAL_ADB_PORT] = obj.optInt("manualAdbPort", 0).coerceIn(0, 65535)
            if (obj.has("softKeyboardEnabled")) p[KEY_SOFT_KEYBOARD] = obj.optBoolean("softKeyboardEnabled", false)
            if (obj.has("phoneScreenOffEnabled")) p[KEY_PHONE_SCREEN_OFF] = obj.optBoolean("phoneScreenOffEnabled", false)
            if (obj.has("autoOpenDexEnabled")) p[KEY_AUTO_OPEN_DEX] = obj.optBoolean("autoOpenDexEnabled", false)
            if (obj.has("autoRestoreOnDisconnect")) p[KEY_AUTO_RESTORE] = obj.optBoolean("autoRestoreOnDisconnect", true)
            if (obj.has("preferVirtualPresentation")) p[KEY_PREFER_VIRTUAL] = obj.optBoolean("preferVirtualPresentation", false)
            if (obj.has("smoothWirelessEnabled")) p[KEY_SMOOTH_WIRELESS] = obj.optBoolean("smoothWirelessEnabled", true)
        }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_PREFERRED_BACKEND = stringPreferencesKey("preferred_backend")
        private val KEY_WIRELESS_PAIRED = booleanPreferencesKey("wireless_paired")
        private val KEY_MANUAL_ADB_PORT = intPreferencesKey("manual_adb_port")
        private val KEY_SOFT_KEYBOARD = booleanPreferencesKey("soft_keyboard")
        private val KEY_PHONE_SCREEN_OFF = booleanPreferencesKey("phone_screen_off")
        private val KEY_AUTO_OPEN_DEX = booleanPreferencesKey("auto_open_dex")
        private val KEY_AUTO_RESTORE = booleanPreferencesKey("auto_restore")
        private val KEY_PREFER_VIRTUAL = booleanPreferencesKey("prefer_virtual")
        private val KEY_SMOOTH_WIRELESS = booleanPreferencesKey("smooth_wireless")
        private val KEY_LEGACY_MIGRATED = booleanPreferencesKey("legacy_migrated")
        private val KEY_AUTO_DEX_V21_APPLIED = booleanPreferencesKey("auto_dex_v21_applied")
    }
}
