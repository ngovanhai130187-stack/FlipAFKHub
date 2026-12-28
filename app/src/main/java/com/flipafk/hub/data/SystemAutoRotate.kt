package com.flipafk.hub.data

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.flipafk.hub.model.PixdeskSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Cách xoay màn ngoài: theo cảm biến khi máy bật tự xoay, theo góc đã chọn khi máy khóa xoay. */
data class CoverRotationPolicy(val autoSensor: Boolean, val manualDegrees: Int)

/**
 * Chế độ xoay của MÁY (`Settings.System.ACCELEROMETER_ROTATION`) là nguồn duy nhất.
 * `PixdeskSettings.coverAutoRotateEnabled` chỉ là bản sao của nó để giao diện hiển thị;
 * muốn đổi thì gọi `QuickActionsController.setAutoRotateDirect`, không ghi thẳng vào cài đặt.
 */
object SystemAutoRotate {

    private var observer: ContentObserver? = null

    val coverPolicyFlow: Flow<CoverRotationPolicy>
        get() = AppRepository.settingsFlow.map(::policyOf).distinctUntilChanged()

    fun policyOf(settings: PixdeskSettings): CoverRotationPolicy =
        if (settings.coverAutoRotateEnabled) {
            CoverRotationPolicy(autoSensor = true, manualDegrees = 0)
        } else {
            CoverRotationPolicy(autoSensor = false, manualDegrees = normalizeDegrees(settings.coverRotationDegrees))
        }

    fun isEnabled(context: Context): Boolean =
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1

    /** Bắt đầu theo dõi nút Tự xoay của máy (gọi nhiều lần vô hại) và đồng bộ ngay. Gọi trên main thread. */
    fun start(context: Context) {
        val app = context.applicationContext
        if (observer == null) {
            val created = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = sync(app)
            }
            runCatching {
                app.contentResolver.registerContentObserver(
                    Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, created
                )
            }.onSuccess { observer = created }
        }
        sync(app)
    }

    fun sync(context: Context) {
        val repository = AppRepository(context.applicationContext)
        val current = repository.loadPixdeskSettings()
        val next = mirror(current, isEnabled(context))
        if (next != current) repository.savePixdeskSettings(next)
    }

    /** Khi máy bật tự xoay thì bỏ góc chọn tay; khi máy khóa xoay thì giữ góc đã chọn. */
    fun mirror(settings: PixdeskSettings, systemAutoRotate: Boolean): PixdeskSettings = settings.copy(
        coverAutoRotateEnabled = systemAutoRotate,
        coverRotationDegrees = if (systemAutoRotate) 0 else settings.coverRotationDegrees
    )

    /** Phần app còn phải tự xoay sau khi hệ thống đã xoay [systemDegrees]. */
    fun remainingRotation(desiredDegrees: Int, systemDegrees: Int): Int =
        normalizeDegrees(desiredDegrees - systemDegrees)

    /** Hướng giao diện ứng với góc cầm máy [orientation]; nằm giữa hai hướng thì giữ [current]. */
    fun snap(orientation: Int, current: Int): Int = when {
        orientation >= 340 || orientation in 0..20 -> 0
        orientation in 70..110 -> 270
        orientation in 160..200 -> 180
        orientation in 250..290 -> 90
        else -> current
    }

    fun normalizeDegrees(degrees: Int): Int = ((degrees % 360) + 360) % 360
}

/** Chọn góc cố định cho màn ngoài: lưu góc rồi khóa xoay của máy, để cảm biến không xoay đè lên. */
fun lockCoverRotation(
    settings: PixdeskSettings,
    degrees: Int,
    quickActions: QuickActionsController,
    save: (PixdeskSettings) -> Unit
) {
    save(settings.copy(coverRotationDegrees = SystemAutoRotate.normalizeDegrees(degrees)))
    if (settings.coverAutoRotateEnabled) quickActions.setAutoRotateDirect(false)
}
