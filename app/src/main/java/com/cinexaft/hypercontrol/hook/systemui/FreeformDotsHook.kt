package com.cinexaft.hypercontrol.hook.systemui

import android.graphics.Canvas
import android.view.View
import com.cinexaft.hypercontrol.base.Entry.State
import java.util.WeakHashMap

internal object FreeformDotsHook {
    private const val DOTS = "com.android.wm.shell.multitasking.miuimultiwinswitch." +
        "miuiwindowdecor.decoration.MiuiDecorationDotView"
    private const val TAG_FREEFORM_DOTS = 0x48430002
    private val MARKER = Any()

    fun install(loader: ClassLoader) {
        val draw = loader.loadClass(DOTS).pluginMethod("onDraw", Void.TYPE, Canvas::class.java)
        val views = WeakHashMap<View, Boolean>()
        PluginHookBatch().install {
            // This draws only the three circles, including the tablet top caption. The
            // caption surface, its hit area and the separately rendered menu stay intact.
            link(draw, deopt = false) { chain ->
                val view = chain.thisObject as View
                if (view.getTag(TAG_FREEFORM_DOTS) == null) {
                    view.setTag(TAG_FREEFORM_DOTS, MARKER)
                    synchronized(views) { views[view] = true }
                }
                if (State.enb(State.FREEFORM_DOTS)) null else chain.proceed()
            }
            State.on(State.FREEFORM_DOTS) {
                val snapshot = synchronized(views) { views.keys.toList() }
                for (view in snapshot) view.postInvalidate()
            }
        }
    }
}
