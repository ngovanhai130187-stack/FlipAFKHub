package vn.auracam.s24.pipeline

import vn.auracam.s24.scene.Fx

/** Mọi thanh trượt, 0..1. */
data class Look(
    val sceneId: String = "moonlit_lake",
    val realism: Float = 0.75f,
    val rim: Float = 0.55f,
    val blur: Float = 0.25f,
    val smooth: Float = 0.40f,
    val eyes: Float = 0.30f,
    val tone: Float = 0.35f,
    val jaw: Float = 0.15f,
    val sculpt: Float = 0.25f,
    val fx: Map<Fx, Float> = emptyMap(),
    val lut: String = "none",
    val lutAmount: Float = 0.6f,
    val grain: Float = 0.25f,
) {
    /** Thanh "Làm đẹp" chung kéo cả nhóm theo tỉ lệ dễ nhìn. */
    fun withBeauty(v: Float) = copy(smooth = v, eyes = v * 0.75f, tone = v * 0.85f, jaw = v * 0.35f, sculpt = v * 0.6f)
    companion object { const val NO_SCENE = "none" }
}
