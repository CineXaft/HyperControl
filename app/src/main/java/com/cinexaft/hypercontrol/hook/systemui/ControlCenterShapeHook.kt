/*
 * Adapted from HyperCeiler CCGridForHyperOSKt (from YunZiA).
 * Copyright (C) 2023-2026 HyperCeiler Contributions
 * SPDX-License-Identifier: AGPL-3.0-only
 * Distributed without warranty. https://www.gnu.org/licenses/agpl-3.0.html
 */
package com.cinexaft.hypercontrol.hook.systemui

import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.widget.ImageView
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.HookScope
import java.util.WeakHashMap

internal object ControlCenterShapeHook {
    private const val ROUNDED_TILES = 28

    private fun round(drawable: Drawable, radius: Float): Drawable {
        var current: Drawable? = drawable
        var depth = 0
        while (current is DrawableWrapper && depth < 4) {
            current = current.drawable
            depth++
        }
        if (current is GradientDrawable) {
            if (current.cornerRadius == radius) return drawable
            val target = current.mutate() as? GradientDrawable ?: current
            target.cornerRadius = radius
            if (depth == 0) return target
        }
        return drawable
    }

    fun install(loader: ClassLoader) {
        val icon = loader.loadClass("$PLUGIN_NAMESPACE.controlcenter.qs.tileview.QSTileItemIconView")
        val state = loader.loadClass("${Targets.SYSTEM_UI}.plugins.qs.QSTile\$State")
        val size = icon.pluginField("tileSize", java.lang.Float.TYPE)
        val corner = icon.pluginField("_cornerRadius", java.lang.Float.TYPE)
        val original = WeakHashMap<Any, Float>()
        fun radius(view: Any): Float {
            val orig = synchronized(original) { original[view] } ?: corner.getFloat(view)
            return maxOf(orig, size.getFloat(view) * .39f)
        }

        PluginHookBatch().install {
            for (name in arrayOf("setDisabledBg", "setEnabledBg")) {
                linkGated(icon.pluginMethod(name, Void.TYPE, Drawable::class.java), ROUNDED_TILES) { chain ->
                    val bg = chain.getArg(0) as? Drawable
                    if (bg == null) chain.proceed()
                    else chain.proceed(arrayOf(round(bg, radius(chain.thisObject!!))))
                }
            }
            // Deoptimize callers so ART does not inline setDisabledBg/setEnabledBg.
            runCatching {
                HookScope.deoptimize(icon.pluginMethod(
                    "updateIconInternal", Void.TYPE, state,
                    java.lang.Boolean.TYPE, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE
                ))
            }
            runCatching {
                HookScope.deoptimize(icon.pluginMethod("liteIconUpdate", Void.TYPE, state, Drawable::class.java))
            }
            link(icon.pluginMethod("updateCornerRadius", Void.TYPE), deopt = false) { chain ->
                chain.proceed().also {
                    val view = chain.thisObject!!
                    synchronized(original) { original[view] = corner.getFloat(view) }
                    if (State.enb(ROUNDED_TILES)) corner.setFloat(view, radius(view))
                }
            }
            linkGated(icon.pluginMethod("getCornerRadius", java.lang.Float.TYPE), ROUNDED_TILES) { chain ->
                radius(chain.thisObject!!)
            }
            // OS4 glass tiles skip both background setters and use the image's outline as the fill.
            installFeature("glass tile outline") {
                val provider = loader.loadClass("${icon.name}\$icon\$1\$1")
                val card = icon.pluginField("card", java.lang.Boolean.TYPE)
                val detail = icon.pluginField("isDetailTile", java.lang.Boolean.TYPE)
                val boundsPool = ThreadLocal.withInitial(::Rect)
                link(provider.pluginMethod("getOutline", Void.TYPE, View::class.java, Outline::class.java), deopt = false) { chain ->
                    val result = chain.proceed()
                    val image = chain.getArg(0) as? ImageView ?: return@link result
                    val tile = image.parent ?: return@link result
                    val enabled = State.enb(ROUNDED_TILES)
                    if (!enabled && synchronized(original) { original.containsKey(tile) }) return@link result
                    if (image.outlineProvider !== chain.thisObject || !icon.isInstance(tile) ||
                        (image.drawable as? LayerDrawable)?.numberOfLayers != 1 ||
                        card.getBoolean(tile) || detail.getBoolean(tile)) return@link result
                    synchronized(original) { original.getOrPut(tile) { corner.getFloat(tile) } }
                    if (!enabled) return@link result
                    val outline = chain.getArg(1) as Outline
                    val bounds = boundsPool.get()!!
                    if (outline.getRect(bounds) && !bounds.isEmpty) {
                        outline.setRoundRect(bounds, radius(tile))
                    }
                    result
                }
            }
            val updateResources = icon.pluginMethod("updateResources", Void.TYPE)
            HookScope.deoptimize(updateResources)
            val getters = WeakHashMap<Class<*>, java.lang.reflect.Method>()
            original.observeSetting(ROUNDED_TILES) { views ->
                val snapshot = synchronized(views) { views.keys.toList() }
                for (view in snapshot) {
                    val type = view.javaClass
                    val image = getters.getOrPut(type) { type.getMethod("getIcon") }
                    updateResources.invoke(view)
                    (image.invoke(view) as ImageView).invalidateOutline()
                }
            }
        }
    }
}
