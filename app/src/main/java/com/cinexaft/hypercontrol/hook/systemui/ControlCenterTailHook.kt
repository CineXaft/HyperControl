package com.cinexaft.hypercontrol.hook.systemui

import com.cinexaft.hypercontrol.base.Entry.State
import io.github.libxposed.api.XposedInterface.ExceptionMode

/** The plugin chooses its panel animation independently of SystemUI's shade flow. */
internal object ControlCenterTailHook {
    fun install(loader: ClassLoader) {
        val companion = loader.loadClass("$PLUGIN_NAMESPACE.controlcenter.panel.main.MainPanelController\$Companion")
        val lowEnd = companion.pluginMethod("getLowEndAnim", java.lang.Boolean.TYPE)
        val motion = ControlCenterShadeMotion()
        var rowsInstalled = false
        installFeature("notification-style control center rows") {
            motion.install(loader)
            rowsInstalled = true
        }
        installFeature("notification-style expansion spring") { motion.installSpring(loader) }
        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(lowEnd) { chain ->
                // The shared low-end renderer bypasses individual rows. With both options
                // enabled the rows supply the shade's simplified effect themselves.
                val low = if (rowsInstalled) motion.forceLowEnd() else State.enb(ShadeTailHook.TAIL)
                if (low) true else chain.proceed()
            }
        }
    }
}
