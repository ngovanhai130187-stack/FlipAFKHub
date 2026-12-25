package com.flipafk.hub.driving

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class DrivingContact(val name: String, val number: String)

data class ParkedCar(val lat: Double, val lon: Double, val savedAtMs: Long)

data class DrivingPrefsState(
    val theme: DrivingThemeMode = DrivingThemeMode.AUTO,
    val readMessages: Boolean = false,
    val showTraffic: Boolean = false,
    val roadView3d: Boolean = true,
    /** Giá xăng dầu theo Vùng 2 thay vì Vùng 1. */
    val fuelZone2: Boolean = false,
    val contacts: List<DrivingContact> = emptyList(),
    val parkedCar: ParkedCar? = null
)

/** Cài đặt riêng của màn lái xe trên DeX. Loại xe, giọng đọc và địa chỉ dùng chung với màn lái xe trên điện thoại. */
class DrivingPrefs private constructor(context: Context) {

    private val prefs = context.getSharedPreferences("pixdesk_driving", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<DrivingPrefsState> = _state.asStateFlow()

    fun update(transform: (DrivingPrefsState) -> DrivingPrefsState) {
        val next = transform(_state.value)
        _state.value = next
        val contacts = JSONArray()
        next.contacts.forEach { contacts.put(JSONObject().put("name", it.name).put("number", it.number)) }
        prefs.edit()
            .putString("theme", next.theme.name)
            .putBoolean("read_messages", next.readMessages)
            .putBoolean("traffic", next.showTraffic)
            .putBoolean("view_3d", next.roadView3d)
            .putBoolean("fuel_zone_2", next.fuelZone2)
            .putString("contacts", contacts.toString())
            .putString("parked", next.parkedCar?.let { "${it.lat},${it.lon},${it.savedAtMs}" })
            .apply()
    }

    private fun load() = DrivingPrefsState(
        theme = DrivingThemeMode.entries.firstOrNull { it.name == prefs.getString("theme", null) } ?: DrivingThemeMode.AUTO,
        readMessages = prefs.getBoolean("read_messages", false),
        showTraffic = prefs.getBoolean("traffic", false),
        roadView3d = prefs.getBoolean("view_3d", true),
        fuelZone2 = prefs.getBoolean("fuel_zone_2", false),
        contacts = runCatching {
            val arr = JSONArray(prefs.getString("contacts", "[]"))
            (0 until arr.length()).map { arr.getJSONObject(it) }
                .map { DrivingContact(it.getString("name"), it.getString("number")) }
        }.getOrDefault(emptyList()),
        parkedCar = runCatching {
            prefs.getString("parked", null)?.split(",")?.let { ParkedCar(it[0].toDouble(), it[1].toDouble(), it[2].toLong()) }
        }.getOrNull()
    )

    companion object {
        const val MAX_CONTACTS = 4

        @Volatile
        private var instance: DrivingPrefs? = null

        fun get(context: Context): DrivingPrefs = instance ?: synchronized(this) {
            instance ?: DrivingPrefs(context.applicationContext).also { instance = it }
        }
    }
}
