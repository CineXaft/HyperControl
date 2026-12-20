package com.cinexaft.hypercontrol.hook.systemui

import android.view.View
import com.cinexaft.hypercontrol.base.Entry.State
import io.github.libxposed.api.XposedInterface.ExceptionMode
import java.util.WeakHashMap

/** Use the shade's springs on the plugin's own properties, not a second View animator. */
internal class ControlCenterShadeMotion {
    companion object {
        const val SLOT = 44
        private const val PANEL = "$PLUGIN_NAMESPACE.controlcenter.panel.main.recyclerview"
        private const val ANIM = "miuix.animation"
        private const val EXPAND = "$PLUGIN_NAMESPACE.controlcenter.windowview.ControlCenterExpandController"
    }

    private enum class Mode { NATIVE, LOW, SHADE, SIMPLE_SHADE }
    private var active: Mode? = null

    private fun selection(): Mode = when {
        State.enb(SLOT) -> if (State.enb(ShadeTailHook.TAIL)) Mode.SIMPLE_SHADE else Mode.SHADE
        State.enb(ShadeTailHook.TAIL) -> Mode.LOW
        else -> Mode.NATIVE
    }

    fun forceLowEnd() = (active ?: selection()) == Mode.LOW

    fun installSpring(loader: ClassLoader) {
        val owner = loader.loadClass(EXPAND)
        val animator = loader.loadClass("${owner.name}\$expansionAnimator\$1")
        val config = loader.loadClass("$ANIM.base.AnimConfig")
        val field = animator.pluginField("animConfig", config)
        val style = loader.loadClass("$ANIM.utils.EaseManager\$EaseStyle")
        val ease = config.pluginField("ease", style)
        // Same spring as NotificationPanelExpansionAnimator. Keep this instance's listeners.
        val spring = loader.loadClass("$ANIM.utils.EaseManager").pluginMethod(
            "getStyle", style, Integer.TYPE, FloatArray::class.java, static = true
        )
        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(animator.getDeclaredConstructor(owner)) { chain ->
                chain.proceed().also {
                    val cfg = checkNotNull(field.get(chain.thisObject))
                    val original = ease.get(cfg)
                    val shade = spring.invoke(null, -2, floatArrayOf(.9f, .35f))
                    fun refresh(target: Any) = ease.set(target, if (State.enb(SLOT)) shade else original)
                    cfg.observeSetting(SLOT) { refresh(it) }
                    refresh(cfg)
                }
            }
        }
    }

    fun install(loader: ClassLoader) {
        val holder = loader.loadClass("$PANEL.MainPanelItemViewHolder")
        val bool = java.lang.Boolean.TYPE
        val float = java.lang.Float.TYPE
        val visible = holder.pluginMethod("changeVisible", Void.TYPE, bool, bool, bool)
        val location = holder.pluginMethod("prepareLocation", Void.TYPE)
        val scale = holder.pluginMethod("getExpandScale", float)
        val update = holder.pluginMethod("updateEases", Void.TYPE)
        val mirror = holder.pluginField("mirrorShowing", bool)
        val row = holder.pluginField("spreadRow", Integer.TYPE)
        val item = holder.getField("itemView")
        val opacity = holder.pluginField("expandAlpha", float)
        val shrinkX = holder.pluginField("shrinkX", float)
        val shrinkY = holder.pluginField("shrinkY", float)
        val ratio = holder.pluginField("expandScaleRatio", float)
        val centerX = holder.pluginField("centerX", float)
        val centerY = holder.pluginField("centerY", float)
        val fromHeader = holder.pluginField("centerYFromHeader", float)
        val originX = holder.pluginField("shrinkCenterX", float)
        val originY = holder.pluginField("shrinkCenterY", float)

        val config = loader.loadClass("$ANIM.base.AnimConfig")
        val newConfig = config.getConstructor()
        val property = loader.loadClass("$ANIM.property.FloatProperty")
        val style = loader.loadClass("$ANIM.utils.EaseManager\$EaseStyle")
        val spring = loader.loadClass("$ANIM.utils.EaseManager").pluginMethod(
            "getStyle", style, Integer.TYPE, FloatArray::class.java, static = true
        )
        val setEase = config.pluginMethod("setEase", config, style)
        val special = config.pluginMethod("setSpecial", config, property, style, FloatArray::class.java)
        val state = loader.loadClass("$ANIM.IStateStyle")
        val getAnim = loader.loadClass("$PANEL.ControlCenterViewHolder").pluginMethod("getAnim", state)
        val to = loader.loadClass("$ANIM.FolmeStyle").pluginMethod("to", state, Array<Any>::class.java)
        fun prop(name: String) = holder.pluginField(name, property, static = true)
        val alpha = prop("EXPAND_ALPHA")
        val size = prop("EXPAND_SCALE")
        val x = prop("SHRINK_X")
        val y = prop("SHRINK_Y")
        val empty = FloatArray(0)
        fun ease(damping: Float, response: Float) = spring.invoke(null, -2, floatArrayOf(damping, response))

        // Only holders entering via the ordinary animated show path get new origins.
        // Attach, mirror previews and the plugin's native low-end renderer bypass it.
        val entering = WeakHashMap<Any, Boolean>()
        val controller = loader.loadClass(EXPAND)
        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            // Both renderers keep their own state. Never change renderer mid-gesture.
            link(controller.pluginMethod("onStart", Void.TYPE)) { chain ->
                active = selection()
                chain.proceed()
            }
            link(controller.pluginMethod("onStop", Void.TYPE)) { chain ->
                try { chain.proceed() } finally {
                    entering.clear()
                    active = null
                }
            }
            link(visible) { chain ->
                val target = checkNotNull(chain.thisObject)
                val mode = active ?: selection()
                if (chain.getArg(1) != true || mode == Mode.NATIVE || mode == Mode.LOW) {
                    entering.remove(target)
                    return@link chain.proceed()
                }
                // A reversal or brightness preview must keep the in-flight geometry.
                if (chain.getArg(0) != true || chain.getArg(2) != false) return@link chain.proceed()
                // MiuiPanelAnimValueObjectImpl.setIndex / createVisibleAppearConfig.
                // No corner-distance delay: all tiles on a row share one notification index.
                val t = row.getInt(target).coerceIn(0, 9) / 10f
                val simple = mode == Mode.SIMPLE_SHADE
                val fade = ease(.8f + .1f * t, .4f + .2f * t)
                val zoom = if (simple) ease(.9f + .3f * t, .3f + .05f * t) else fade
                val move = ease(.8f + .15f * t, .35f + .1f * t)
                val cfg = newConfig.newInstance()
                val scaleProp = size.get(null)
                val xProp = x.get(null)
                val yProp = y.get(null)
                setEase.invoke(cfg, fade)
                special.invoke(cfg, scaleProp, zoom, empty)
                special.invoke(cfg, xProp, move, empty)
                special.invoke(cfg, yProp, move, empty)
                mirror.setBoolean(target, false)
                update.invoke(target) // keep the plugin's release and hide eases initialized
                // The shared renderer leaves shrinkX/Y at 1. Start a fully hidden tile
                // at the shade origin, but never rewind a partially reversed gesture.
                if (!simple && opacity.getFloat(target) <= .01f) {
                    shrinkX.setFloat(target, 0f)
                    shrinkY.setFloat(target, 0f)
                }
                entering[target] = simple
                to.invoke(getAnim.invoke(target), arrayOf(alpha.get(null), 1f, scaleProp, 1f, xProp, 1f, yProp, 1f, cfg))
                null
            }
            link(scale) { chain ->
                val target = chain.thisObject
                val simple = entering[target]
                if (simple == null) return@link chain.proceed()
                val start = if (simple) .9f else .5f
                start + (1f - start) * ratio.getFloat(target)
            }
            link(location) { chain ->
                val result = chain.proceed()
                val target = chain.thisObject
                val simple = entering[target]
                if (simple != null) {
                    val view = item.get(target) as View
                    val dx = if (simple) 0f else view.width * (if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) .25f else -.25f)
                    originX.setFloat(target, centerX.getFloat(target) + dx)
                    originY.setFloat(target, centerY.getFloat(target) - if (simple) 0f else fromHeader.getFloat(target))
                }
                result
            }
        }
    }
}
