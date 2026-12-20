package com.cinexaft.hypercontrol.hook.systemui

internal object IslandPullDownPolicy {
    fun scale(height: Int, offset: Float, alpha: Float): Float {
        val tracked = height + offset
        if (height <= 0 || !offset.isFinite() || !alpha.isFinite() || tracked <= 0f) return 0f
        val scale = (tracked / height).coerceIn(1f, 1.6f)
        return if (scale <= 1.001f && alpha >= 0.999f) 0f else scale
    }

    // Host supports 40 px of blur; keep 2 px steps and let the host convert to pixels.
    fun blurFraction(alpha: Float): Float = ((1f - alpha).coerceIn(0f, 1f) * 20f).toInt() / 20f
}
