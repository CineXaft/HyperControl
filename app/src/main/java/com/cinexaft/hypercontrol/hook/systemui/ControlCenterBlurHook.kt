package com.cinexaft.hypercontrol.hook.systemui

import com.cinexaft.hypercontrol.base.Entry.State
import io.github.libxposed.api.XposedInterface.ExceptionMode

/** Scale only the control center's blur signal, not expansion or the shared shade renderer. */
internal object ControlCenterBlurHook {
    fun install(loader: ClassLoader) {
        val delegate = loader.loadClass("com.miui.systemui.controlcenter.container.ControlCenterExpandControllerDelegate")
        val changed = delegate.pluginMethod("onBlurRatioChanged", Void.TYPE, java.lang.Float.TYPE)
        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(changed) { chain ->
                val percent = State.controlCenterBlur()
                if (percent == 100) return@link chain.proceed()
                val ratio = chain.getArg(0) as Float
                if (ratio <= 0f || !ratio.isFinite()) return@link chain.proceed()
                chain.proceed(arrayOf(ratio * (percent / 100f)))
            }
        }
    }
}
