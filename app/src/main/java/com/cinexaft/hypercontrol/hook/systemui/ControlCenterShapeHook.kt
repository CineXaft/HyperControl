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
import com.cinexaft.hypercontrol.base.Entry
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import io.github.libxposed.api.XposedInterface.ExceptionMode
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
        fun radius(view: Any) = maxOf(original[view] ?: corner.getFloat(view), size.getFloat(view) * .39f)

        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            for (name in arrayOf("setDisabledBg", "setEnabledBg")) {
                link(icon.pluginMethod(name, Void.TYPE, Drawable::class.java)) { chain ->
                    val bg = chain.getArg(0) as? Drawable
                    if (bg == null || !State.enb(ROUNDED_TILES)) chain.proceed()
                    else chain.proceed(arrayOf(round(bg, radius(chain.thisObject!!))))
                }
            }
            // ART may inline the small setters, so also handle the returned backgrounds.
            for (name in arrayOf("getDisabledBackgroundDrawable", "getActiveBackgroundDrawable", "getBackgroundDrawable")) {
                link(icon.pluginMethod(name, Drawable::class.java, state)) { chain ->
                    val bg = chain.proceed()
                    if (bg is Drawable && State.enb(ROUNDED_TILES)) round(bg, radius(chain.thisObject!!)) else bg
                }
            }
            link(icon.pluginMethod("updateCornerRadius", Void.TYPE)) { chain ->
                chain.proceed().also {
                    val view = chain.thisObject!!
                    original[view] = corner.getFloat(view)
                    if (State.enb(ROUNDED_TILES)) corner.setFloat(view, radius(view))
                }
            }
            link(icon.pluginMethod("getCornerRadius", java.lang.Float.TYPE)) { chain ->
                if (State.enb(ROUNDED_TILES)) radius(chain.thisObject!!) else chain.proceed()
            }
            // OS4 glass tiles skip both background setters and use the image's outline as the fill.
            installFeature("glass tile outline") {
                val provider = loader.loadClass("${icon.name}\$icon\$1\$1")
                val card = icon.pluginField("card", java.lang.Boolean.TYPE)
                val detail = icon.pluginField("isDetailTile", java.lang.Boolean.TYPE)
                val bounds = Rect()
                link(provider.pluginMethod("getOutline", Void.TYPE, View::class.java, Outline::class.java)) { chain ->
                    val result = chain.proceed()
                    val image = chain.getArg(0) as? ImageView ?: return@link result
                    val tile = image.parent ?: return@link result
                    if (image.outlineProvider !== chain.thisObject || !icon.isInstance(tile) ||
                        (image.drawable as? LayerDrawable)?.numberOfLayers != 1 ||
                        card.getBoolean(tile) || detail.getBoolean(tile)) return@link result
                    original.getOrPut(tile) { corner.getFloat(tile) }
                    val outline = chain.getArg(1) as Outline
                    if (State.enb(ROUNDED_TILES) && outline.getRect(bounds) && !bounds.isEmpty) {
                        outline.setRoundRect(bounds, radius(tile))
                    }
                    result
                }
            }
            Entry.mod.deoptimize(icon.pluginMethod("updateResources", Void.TYPE))
            original.observeSetting(ROUNDED_TILES) { views ->
                val tiles = views.keys.toList()
                val type = tiles.firstOrNull()?.javaClass ?: return@observeSetting
                val update = type.getMethod("updateResources")
                val image = type.getMethod("getIcon")
                for (view in tiles) {
                    update.invoke(view)
                    (image.invoke(view) as ImageView).invalidateOutline()
                }
            }
        }
    }
}
