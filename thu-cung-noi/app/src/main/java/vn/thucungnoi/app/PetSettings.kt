package vn.thucungnoi.app

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

data class PetConfig(
    val enabled: Boolean = false,
    val species: Species = Species.CAT,
    val coat: Int = 0,
    val name: String = "",
    val showName: Boolean = true,
    val size: Float = 72f,
    val energy: Energy = Energy.NORMAL,
    val toy: Toy = Toy.NONE,
    val sound: Boolean = true,
    val hideLandscape: Boolean = true,
    val startOnBoot: Boolean = false,
) {
    val coatStyle get() = species.coats[coat.coerceIn(species.coats.indices)]
}

/** Nơi lưu lựa chọn; màn cài đặt ghi vào, dịch vụ nghe thay đổi để áp dụng ngay. */
class PetSettings(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("pet", Context.MODE_PRIVATE)

    fun load(): PetConfig {
        val d = PetConfig()
        return PetConfig(
            enabled = prefs.getBoolean("enabled", d.enabled),
            species = enumOr(prefs.getString("species", null), d.species),
            coat = prefs.getInt("coat", d.coat),
            name = prefs.getString("name", d.name).orEmpty(),
            showName = prefs.getBoolean("showName", d.showName),
            size = prefs.getFloat("size", d.size).coerceIn(MIN_SIZE, MAX_SIZE),
            energy = enumOr(prefs.getString("energy", null), d.energy),
            toy = enumOr(prefs.getString("toy", null), d.toy),
            sound = prefs.getBoolean("sound", d.sound),
            hideLandscape = prefs.getBoolean("hideLandscape", d.hideLandscape),
            startOnBoot = prefs.getBoolean("startOnBoot", d.startOnBoot),
        )
    }

    fun update(change: (PetConfig) -> PetConfig): PetConfig {
        val c = change(load())
        prefs.edit {
            putBoolean("enabled", c.enabled)
            putString("species", c.species.name)
            putInt("coat", c.coat)
            putString("name", c.name)
            putBoolean("showName", c.showName)
            putFloat("size", c.size)
            putString("energy", c.energy.name)
            putString("toy", c.toy.name)
            putBoolean("sound", c.sound)
            putBoolean("hideLandscape", c.hideLandscape)
            putBoolean("startOnBoot", c.startOnBoot)
        }
        return c
    }

    fun listen(l: SharedPreferences.OnSharedPreferenceChangeListener) = prefs.registerOnSharedPreferenceChangeListener(l)
    fun unlisten(l: SharedPreferences.OnSharedPreferenceChangeListener) = prefs.unregisterOnSharedPreferenceChangeListener(l)

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default

    companion object {
        const val MIN_SIZE = 48f
        const val MAX_SIZE = 128f
    }
}
