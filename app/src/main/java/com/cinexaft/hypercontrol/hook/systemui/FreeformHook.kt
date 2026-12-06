package com.cinexaft.hypercontrol.hook.systemui

import android.graphics.Rect
import com.cinexaft.hypercontrol.base.Entry.Hooks
import com.cinexaft.hypercontrol.base.Entry.State

object FreeformHook {
    private const val HOT_AREAS =
        "com.android.wm.shell.multitasking.miuimultiwinswitch.MulWinSwitchHotAreaController"

    private const val MODERN_HOT_AREAS =
        "com.android.wm.shell.multitasking.common.cover.MultiTaskingHotAreaController"

    @JvmStatic
    fun install(loader: ClassLoader) {
        val controller = try { loader.loadClass(MODERN_HOT_AREAS) }
            catch (_: ClassNotFoundException) { loader.loadClass(HOT_AREAS) }
        val area = loader.loadClass("${controller.name}\$HotArea")
        val origin = controller.getDeclaredMethod("getOriginHotAreaType").apply { isAccessible = true }
        val dragType = controller.getDeclaredField("mDragType").apply { isAccessible = true }
        val type = area.getDeclaredField("hotAreaType").apply { isAccessible = true }
        val region = area.getDeclaredField("hotAreaRegion").apply { isAccessible = true }
        val exclusions = if (controller.name == HOT_AREAS) {
            area.getDeclaredField("excludeRegion").apply { isAccessible = true }
        } else null
        val constructor = area.getDeclaredConstructor(
            Int::class.javaPrimitiveType, Rect::class.java, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val getHotArea = controller.getDeclaredMethod(
            "getHotAreaAtPosition", Float::class.javaPrimitiveType, Float::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        check(Hooks.install(getHotArea) { chain ->
            val current = chain.proceed()
            // Only task drags originating in freeform mode; leave icons and split/fullscreen tasks alone.
            if (current == null || !State.enabled(24) || type.getInt(current) != 0
                || origin.invoke(chain.thisObject) != 3
                || (dragType.get(chain.thisObject) as? Enum<*>)?.name != "DRAG_TASK") {
                current
            } else {
                // Copy the hit region, not the shared HotArea: move/up and animations must agree.
                val replacement = constructor.newInstance(3, region.get(current), true)
                if (exclusions != null) {
                    @Suppress("UNCHECKED_CAST")
                    (exclusions.get(replacement) as MutableList<Any>).addAll(exclusions.get(current) as List<Any>)
                }
                replacement
            }
        }) { "Freeform fullscreen hot area hook could not be installed" }
    }
}
