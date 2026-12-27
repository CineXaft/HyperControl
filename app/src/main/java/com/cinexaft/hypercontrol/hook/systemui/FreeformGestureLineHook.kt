package com.cinexaft.hypercontrol.hook.systemui

import android.content.res.Configuration
import android.graphics.Canvas
import android.view.Display
import android.view.View
import android.view.WindowManager
import com.cinexaft.hypercontrol.base.Entry.State
import java.util.WeakHashMap

internal object FreeformGestureLineHook {
    private const val DECOR = "com.android.wm.shell.multitasking.miuimultiwinswitch." +
        "miuiwindowdecor.decoration.MiuiDecoration"
    private const val FREEFORM = 5
    private const val TAG_FREEFORM_LINE = 0x48430001
    private val MARKER = Any()

    fun install(loader: ClassLoader) {
        val bottom = loader.loadClass("${DECOR}BottomView")
        val draw = bottom.pluginMethod("onDraw", Void.TYPE, Canvas::class.java)
        val host = loader.loadClass("${DECOR}RootViewHost")
        val root = host.pluginField("mRootView", loader.loadClass("${DECOR}RootView"))
        val layout = host.pluginMethod(
            "createOrRelayoutView", Void.TYPE, Display::class.java, Configuration::class.java,
            WindowManager.LayoutParams::class.java, String::class.java
        )
        val window = loader.loadClass("android.app.WindowConfiguration")
        val config = Configuration::class.java.pluginField("windowConfiguration", window)
        val mode = window.pluginMethod("getWindowingMode", Integer.TYPE)
        val lines = WeakHashMap<View, Boolean>()

        PluginHookBatch().install {
            // The host reuses BottomView for split and home captions. Read the task's
            // configuration on each relayout, not the SystemUI context's display mode.
            link(layout, deopt = false) { chain ->
                chain.proceed().also {
                    val view = root.get(chain.thisObject) as? View ?: return@also
                    if (!bottom.isInstance(view)) return@also
                    val freeform = (chain.getArg(3) as? String)?.startsWith("BottomCaption of Task=") == true &&
                        mode.invoke(config.get(chain.getArg(1))) == FREEFORM
                    view.setTag(TAG_FREEFORM_LINE, if (freeform) MARKER else null)
                    val changed = synchronized(lines) {
                        if (freeform) lines.put(view, true) == null else lines.remove(view) != null
                    }
                    if (changed && State.enb(State.FREEFORM_LINE)) view.postInvalidate()
                }
            }
            linkGated(draw, State.FREEFORM_LINE) { chain ->
                val view = chain.thisObject as View
                if (view.getTag(TAG_FREEFORM_LINE) === MARKER) null else chain.proceed()
            }
            State.on(State.FREEFORM_LINE) {
                val snapshot = synchronized(lines) { lines.keys.toList() }
                for (view in snapshot) view.postInvalidate()
            }
        }
    }
}
