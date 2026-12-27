package com.cinexaft.hypercontrol.hook.systemui

import android.content.Context

/** Same effect selector used by MiSound. Never force an unavailable profile or change volume. */
internal class NativeAudioEffects(private val context: Context) {
    private val type = context.classLoader.loadClass("android.media.audiofx.AudioEffectCenter")
    private val instance = type.pluginMethod("getInstance", type, Context::class.java, static = true)
    private val select = type.pluginMethod("setEffectActive", Void.TYPE, String::class.java, java.lang.Boolean.TYPE)
    private val available = type.pluginMethod("isEffectAvailable", java.lang.Boolean.TYPE, String::class.java)
    private val current = runCatching { type.pluginMethod("getActiveEffect", String::class.java) }.getOrNull()
    private val active = if (current == null) type.pluginMethod("isEffectActive", java.lang.Boolean.TYPE, String::class.java) else null
    private val effects = listOf("dolby", "misound", "none")

    private fun center() = checkNotNull(instance.invoke(null, context))

    fun read(): String? {
        val host = center()
        if (current == null) return effects.firstOrNull { active?.invoke(host, it) == true }
        return when (val name = current.invoke(host)) {
            "classic" -> "dolby"
            "balance" -> "misound"
            else -> (name as? String)?.takeIf { it in effects }
        }
    }

    fun apply(effect: String): Boolean {
        val host = center()
        if (effect !in effects || available.invoke(host, effect) != true) return false
        select.invoke(host, effect, true)
        return true
    }
}
