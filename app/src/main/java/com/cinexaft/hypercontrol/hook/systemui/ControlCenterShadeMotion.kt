package com.cinexaft.hypercontrol.hook.systemui

import android.view.View
import com.cinexaft.hypercontrol.base.Entry.State
import java.lang.reflect.Method

/** Use the shade's springs on the plugin's own properties, not a second View animator. */
internal class ControlCenterShadeMotion {
    companion object {
        const val SLOT = 44
        private const val TAG_SHADE_ENTER = 0x48430004
        private const val PANEL = "$PLUGIN_NAMESPACE.controlcenter.panel.main.recyclerview"
        private const val ANIM = "miuix.animation"
        private const val EXPAND = "$PLUGIN_NAMESPACE.controlcenter.windowview.ControlCenterExpandController"
        // The two options are independent. Only SIMPLE without SHADE uses the low-end renderer.
        private const val SIMPLE = 1
        private const val SHADE = 2
    }

    private var active: Int? = null
    @Volatile private var hasEntering = false
    @Volatile private var tokenSimple = Any()
    @Volatile private var tokenFull = Any()
    private fun selection() = (if (State.enb(SLOT)) SHADE else 0) or
        (if (State.enb(ShadeTailHook.TAIL)) SIMPLE else 0)

    fun forceLowEnd() = (active ?: selection()) == SIMPLE

    private fun springMethod(loader: ClassLoader) = loader.loadClass("$ANIM.utils.EaseManager").pluginMethod(
        "getStyle", loader.loadClass("$ANIM.utils.EaseManager\$EaseStyle"), Integer.TYPE, FloatArray::class.java, static = true
    )

    private fun Method.spring(damping: Float, response: Float) = invoke(null, -2, floatArrayOf(damping, response))

    fun installSpring(loader: ClassLoader) {
        val owner = loader.loadClass(EXPAND)
        val animator = loader.loadClass("${owner.name}\$expansionAnimator\$1")
        val config = loader.loadClass("$ANIM.base.AnimConfig")
        val style = springMethod(loader)
        val field = animator.pluginField("animConfig", config)
        val ease = config.pluginField("ease", style.returnType)
        // Same spring as NotificationPanelExpansionAnimator. Keep this instance's listeners.
        PluginHookBatch().install {
            link(animator.getDeclaredConstructor(owner)) { chain ->
                chain.proceed().also {
                    val cfg = checkNotNull(field.get(chain.thisObject))
                    val original = ease.get(cfg)
                    val shade = style.spring(.9f, .35f)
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
        fun metric(name: String) = holder.pluginField(name, float)
        val opacity = metric("expandAlpha")
        val shrink = arrayOf(metric("shrinkX"), metric("shrinkY"))
        val ratio = metric("expandScaleRatio")
        val centerX = metric("centerX")
        val centerY = metric("centerY")
        val fromHeader = metric("centerYFromHeader")
        val originX = metric("shrinkCenterX")
        val originY = metric("shrinkCenterY")

        val style = springMethod(loader)
        val config = loader.loadClass("$ANIM.base.AnimConfig")
        val newConfig = config.getConstructor()
        val property = loader.loadClass("$ANIM.property.FloatProperty")
        val setEase = config.pluginMethod("setEase", config, style.returnType)
        val special = config.pluginMethod("setSpecial", config, property, style.returnType, FloatArray::class.java)
        val state = loader.loadClass("$ANIM.IStateStyle")
        val getAnim = loader.loadClass("$PANEL.ControlCenterViewHolder").pluginMethod("getAnim", state)
        val to = loader.loadClass("$ANIM.FolmeStyle").pluginMethod("to", state, Array<Any>::class.java)
        fun prop(name: String) = holder.pluginField(name, property, static = true)
        val alpha = prop("EXPAND_ALPHA")
        val size = prop("EXPAND_SCALE")
        val x = prop("SHRINK_X")
        val y = prop("SHRINK_Y")
        val empty = FloatArray(0)
        val alphaProp = checkNotNull(alpha.get(null))
        val scaleProp = checkNotNull(size.get(null))
        val xProp = checkNotNull(x.get(null))
        val yProp = checkNotNull(y.get(null))
        // Precompute all 20 (row 0..9 x simple/full) Folme.to() argument arrays once to eliminate
        // per-tile reflection, AnimConfig construction, boxing and Object[9] allocations on pull-down.
        val presetArgs = Array<Array<Any>>(20) { idx ->
            val simple = idx >= 10
            val t = (idx % 10) / 10f
            val fade = style.spring(.8f + .1f * t, .4f + .2f * t)
            val zoom = if (simple) style.spring(.9f + .3f * t, .3f + .05f * t) else fade
            val move = style.spring(.8f + .15f * t, .35f + .1f * t)
            val cfg = newConfig.newInstance()
            setEase.invoke(cfg, fade)
            special.invoke(cfg, scaleProp, zoom, empty)
            special.invoke(cfg, xProp, move, empty)
            special.invoke(cfg, yProp, move, empty)
            arrayOf(alphaProp, 1f, scaleProp, 1f, xProp, 1f, yProp, 1f, cfg)
        }

        // Only holders entering via the ordinary animated show path get new origins.
        // Attach, mirror previews and the plugin's native low-end renderer bypass it.
        val controller = loader.loadClass(EXPAND)
        PluginHookBatch().install {
            // Both renderers keep their own state. Never change renderer mid-gesture.
            link(controller.pluginMethod("onStart", Void.TYPE)) { chain ->
                active = selection()
                chain.proceed()
            }
            link(controller.pluginMethod("onStop", Void.TYPE)) { chain ->
                try { chain.proceed() } finally {
                    if (hasEntering) {
                        hasEntering = false
                        tokenSimple = Any()
                        tokenFull = Any()
                    }
                    active = null
                }
            }
            linkGated(visible, SLOT, deopt = false) { chain ->
                val target = checkNotNull(chain.thisObject)
                val mode = active ?: selection()
                if (chain.getArg(1) != true || mode and SHADE == 0) {
                    if (hasEntering) (item.get(target) as? View)?.setTag(TAG_SHADE_ENTER, null)
                    return@linkGated chain.proceed()
                }
                // A reversal or brightness preview must keep the in-flight geometry.
                if (chain.getArg(0) != true || chain.getArg(2) != false) return@linkGated chain.proceed()
                // MiuiPanelAnimValueObjectImpl.setIndex / createVisibleAppearConfig.
                // No corner-distance delay: all tiles on a row share one notification index.
                val clampedRow = row.getInt(target).coerceIn(0, 9)
                val simple = mode and SIMPLE != 0
                val args = presetArgs[if (simple) clampedRow + 10 else clampedRow]
                mirror.setBoolean(target, false)
                update.invoke(target) // keep the plugin's release and hide eases initialized
                // The shared renderer leaves shrinkX/Y at 1. Start a fully hidden tile
                // at the shade origin, but never rewind a partially reversed gesture.
                if (!simple && opacity.getFloat(target) <= .01f) {
                    for (axis in shrink) axis.setFloat(target, 0f)
                }
                (item.get(target) as View).setTag(TAG_SHADE_ENTER, if (simple) tokenSimple else tokenFull)
                hasEntering = true
                to.invoke(getAnim.invoke(target), args)
                null
            }
            linkGated(scale, SLOT, deopt = false) { chain ->
                if (!hasEntering) return@linkGated chain.proceed()
                val target = chain.thisObject ?: return@linkGated chain.proceed()
                val tag = (item.get(target) as? View)?.getTag(TAG_SHADE_ENTER)
                val simple = when {
                    tag === tokenSimple -> true
                    tag === tokenFull -> false
                    else -> return@linkGated chain.proceed()
                }
                val start = if (simple) .9f else .5f
                start + (1f - start) * ratio.getFloat(target)
            }
            linkGated(location, SLOT, deopt = false) { chain ->
                val result = chain.proceed()
                if (!hasEntering) return@linkGated result
                val target = chain.thisObject ?: return@linkGated result
                val view = item.get(target) as View
                val tag = view.getTag(TAG_SHADE_ENTER)
                val simple = when {
                    tag === tokenSimple -> true
                    tag === tokenFull -> false
                    else -> return@linkGated result
                }
                val dx = if (simple) 0f else view.width * (if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) .25f else -.25f)
                originX.setFloat(target, centerX.getFloat(target) + dx)
                originY.setFloat(target, centerY.getFloat(target) - if (simple) 0f else fromHeader.getFloat(target))
                result
            }
        }
    }
}
