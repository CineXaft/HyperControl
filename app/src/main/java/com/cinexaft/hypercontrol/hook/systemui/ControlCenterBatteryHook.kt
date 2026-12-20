package com.cinexaft.hypercontrol.hook.systemui

import android.os.Looper
import android.view.View
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import io.github.libxposed.api.XposedInterface.ExceptionMode
import java.lang.ref.WeakReference
import java.util.WeakHashMap

internal object ControlCenterBatteryHook {
    private const val SHOW_PERCENT = 38
    private const val PERCENT_STYLE = 3
    private const val CC_HEADER = 6 // ControlCenterStatusBarIcon.onFinishInflate sets this before attach.

    fun install(loader: ClassLoader) {
        val int = Int::class.javaPrimitiveType!!
        val meter = loader.loadClass("$STATUS_BAR.views.MiuiBatteryMeterView")
        val tag = meter.pluginField("mLayoutFromTag", int)
        val original = meter.pluginField("mStoreRealStyle", int)
        val style = meter.pluginMethod("onBatteryStyleChanged", Void.TYPE, int)
        val controller = loader.loadClass("${Targets.SYSTEM_UI}.controlcenter.shade.ControlCenterHeaderExpandController")
        val callback = loader.loadClass("${controller.name}\$controlCenterCallback\$1")
        val owner = callback.pluginField("this\$0", controller)
        val state = controller.pluginField("oldState", int)
        val listener = loader.loadClass("${controller.name}\$statusBarStateListener\$1")
        val meters = WeakHashMap<View, Boolean>()
        var visible: WeakReference<Any>? = null
        var show = false

        fun refresh() {
            val next = State.enb(SHOW_PERCENT) && visible?.get()?.let { state.getInt(it) } == 0
            if (show == next) return
            show = next
            for (view in meters.keys.toList()) {
                if (view.isAttachedToWindow && tag.getInt(view) == CC_HEADER) style.invoke(view, original.getInt(view))
            }
        }

        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(callback.pluginMethod("onVisibleChanged", Void.TYPE, Boolean::class.javaPrimitiveType!!)) { chain ->
                val result = chain.proceed()
                val host = owner.get(chain.thisObject)
                if (chain.getArg(0) == true) visible = WeakReference(host)
                else if (visible?.get() === host) visible = null
                refresh()
                result
            }
            link(listener.pluginMethod("onStateChanged", Void.TYPE, int)) { chain ->
                chain.proceed().also { if (visible != null) refresh() }
            }
            // The native battery controller delivers the current style on every attach.
            link(style) { chain ->
                val view = chain.thisObject as View
                if (Looper.myLooper() !== Looper.getMainLooper() || tag.getInt(view) != CC_HEADER) return@link chain.proceed()
                meters[view] = true
                if (!show) return@link chain.proceed()
                val requested = chain.getArg(0) as Int
                try { chain.proceed(arrayOf(PERCENT_STYLE)) } finally { original.setInt(view, requested) }
            }
            meters.observeSetting(SHOW_PERCENT) { refresh() }
        }
    }
}
