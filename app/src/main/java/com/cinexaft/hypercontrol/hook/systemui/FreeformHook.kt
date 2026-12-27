package com.cinexaft.hypercontrol.hook.systemui

import android.graphics.Rect
import android.util.Log
import com.cinexaft.hypercontrol.base.HookScope
import com.cinexaft.hypercontrol.base.Entry.State
import java.util.concurrent.atomic.AtomicBoolean

object FreeformHook {
    private const val TAG = "HyperControl.Freeform"
    private const val DISABLE_FULLSCREEN_DRAG = 24
    private const val CONTROLLER = "com.android.wm.shell.multitasking.common.cover.MultiTaskingHotAreaController"
    private const val FULLSCREEN = 0
    private const val FREEFORM = 3

    @JvmStatic
    fun install(loader: ClassLoader) {
        // The OS4 WM Shell library supplies the controller shared by gesture and drop handlers.
        val controller = loader.loadClass(CONTROLLER)
        val area = loader.loadClass("$CONTROLLER\$HotArea")
        val hitTest = controller.pluginMethod(
            "getHotAreaAtPosition", area, java.lang.Float.TYPE, java.lang.Float.TYPE, Integer.TYPE
        )
        val origin = controller.pluginField("mOriginHotAreaType", Integer.TYPE)
        val dragType = loader.loadClass("$CONTROLLER\$DragType")
        val drag = controller.pluginField("mDragType", dragType)
        val task = checkNotNull(dragType.pluginField("DRAG_TASK", dragType, static = true).get(null))
        val type = area.pluginField("hotAreaType", Integer.TYPE)
        val region = area.pluginField("hotAreaRegion", Rect::class.java)
        val create = area.getDeclaredConstructor(Integer.TYPE, Rect::class.java, java.lang.Boolean.TYPE)
            .apply { isAccessible = true }
        val warned = AtomicBoolean()

        check(HookScope.install(hitTest, callback@{ chain ->
            val hit = chain.proceed() ?: return@callback null
            if (!State.enb(DISABLE_FULLSCREEN_DRAG)) return@callback hit
            try {
                val owner = chain.thisObject
                if (type.getInt(hit) != FULLSCREEN || drag.get(owner) !== task || origin.getInt(owner) != FREEFORM) {
                    return@callback hit
                }
                // Preserve the host's hit testing and leave its shared region and targets untouched.
                val bounds = region.get(hit) as? Rect ?: return@callback hit
                create.newInstance(FREEFORM, bounds, true)
            } catch (failure: Throwable) {
                if (warned.compareAndSet(false, true)) Log.w(TAG, "Keeping native drag target", failure)
                hit
            }
        }, TAG)) { "Cannot hook OS4 freeform hit testing" }
    }
}
