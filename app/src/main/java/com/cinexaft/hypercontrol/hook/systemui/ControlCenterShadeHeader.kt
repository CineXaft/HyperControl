package com.cinexaft.hypercontrol.hook.systemui

import android.content.Context
import android.content.res.Configuration
import android.view.View
import com.cinexaft.hypercontrol.base.Entry.State
import io.github.libxposed.api.XposedInterface.ExceptionMode

/** Drive the portrait date with expansion like the notification clock. Icons stay native. */
internal object ControlCenterShadeHeader {
    private const val SHADE = "com.android.systemui.controlcenter.shade"

    fun install(loader: ClassLoader) {
        val controller = loader.loadClass("$SHADE.ControlCenterHeaderExpandController")
        val callback = loader.loadClass("${controller.name}\$controlCenterCallback\$1")
        val header = loader.loadClass("$SHADE.CombinedHeaderController")
        val configs = loader.loadClass("com.miui.utils.configs.MiuiConfigs")
        val bool = java.lang.Boolean.TYPE
        val vertical = configs.pluginMethod("isVerticalMode", bool, Context::class.java, static = true)
        val tiny = configs.pluginMethod("isFlipTinyScreen", bool, Context::class.java, static = true)
        val lazy = loader.loadClass("dagger.Lazy")
        val get = lazy.pluginMethod("get", Any::class.java)
        val outer = callback.pluginField("this\$0", controller)
        val provider = controller.pluginField("headerController", lazy)
        val switching = header.pluginField("switching", bool)
        val date = header.getDeclaredField("controlCenterDateView").apply { isAccessible = true }
        val dx = controller.pluginField("normalControlDateTranslationX", Integer.TYPE)
        val expansion = callback.pluginMethod("onExpansionChanged", Void.TYPE, java.lang.Float.TYPE)
        val translate = controller.pluginMethod("access\$startFolmeAnimationTranslationX", Void.TYPE,
            controller, View::class.java, loader.loadClass("miuix.animation.IFolme"), Integer.TYPE, bool, static = true)

        fun dateFor(host: Any?): View? {
            val owner = get.invoke(provider.get(host)) ?: return null
            if (switching.getBoolean(owner)) return null
            val view = date.get(owner) as? View ?: return null
            if (view.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT) return null
            return view.takeIf { vertical.invoke(null, it.context) == true && tiny.invoke(null, it.context) == false }
        }

        var active: Boolean? = null
        fun enabled() = active ?: State.enb(ControlCenterShadeMotion.SLOT)
        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(callback.pluginMethod("onVisibleChanged", Void.TYPE, bool)) { chain ->
                val showing = chain.getArg(0) == true
                if (showing) active = State.enb(ControlCenterShadeMotion.SLOT)
                chain.proceed().also {
                    if (!showing) {
                        val restore = active == true
                        active = null
                        if (restore) dateFor(outer.get(chain.thisObject))?.translationX = 0f
                    }
                }
            }
            link(translate) { chain ->
                val view = chain.getArg(1) as? View
                if (!enabled() || view == null || chain.getArg(4) != true ||
                    dateFor(chain.getArg(0)) !== view) return@link chain.proceed()
                // Cancel just the date's independent X spring at its current position.
                chain.proceed(chain.args.toTypedArray().apply {
                    this[3] = view.translationX.toInt()
                    this[4] = false
                })
            }
            link(expansion) { chain ->
                chain.proceed().also {
                    if (!enabled()) return@also
                    val p = chain.getArg(0) as Float
                    if (p !in 0f..1f) return@also
                    val host = outer.get(chain.thisObject)
                    val view = dateFor(host) ?: return@also
                    // The simplified path has no separate spring to reset a hidden date.
                    view.translationX = if (p == 0f && State.enb(ShadeTailHook.TAIL)) 0f else dx.getInt(host) * (1f - p)
                }
            }
        }
    }
}
