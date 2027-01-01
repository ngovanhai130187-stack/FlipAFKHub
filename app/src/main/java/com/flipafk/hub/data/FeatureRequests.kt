package com.flipafk.hub.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PixdeskFeature {
    DRIVING,
    LILY,
    CONNECT;

    companion object {
        fun fromName(name: String?): PixdeskFeature? = entries.firstOrNull { it.name == name }
    }
}

data class FeatureRequest(val feature: PixdeskFeature, val onCover: Boolean)

/** Yêu cầu mở thẳng một tính năng từ widget. Giao diện đúng màn hình nhận xong thì xoá yêu cầu. */
object FeatureRequests {
    private val _pending = MutableStateFlow<FeatureRequest?>(null)
    val pending: StateFlow<FeatureRequest?> = _pending.asStateFlow()

    fun open(feature: PixdeskFeature, onCover: Boolean) {
        _pending.value = FeatureRequest(feature, onCover)
    }

    fun consume(request: FeatureRequest) {
        _pending.compareAndSet(request, null)
    }
}
