package com.cinexaft.hypercontrol.hook.systemui

import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import com.cinexaft.hypercontrol.base.Entry
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

internal object ControlCenterShapeHook {
    private const val TAG = "HyperControl.ControlCenter"
    private const val FEATURE = 28
    private const val MAIN_TILE_TYPE = 8453
    // HyperOS clip enhancement: the glass fill is rendered from the view outline.
    private const val GLASS_CLIP = 0x2000
    // Reference contour fit: ~81px on dada's ~208px shortcut, keeping native corner drawing.
    private const val TILE_CORNER_RATIO = 0.39f
    private const val ROOT = "miui.systemui.controlcenter"
    private const val FACTORY = "$ROOT.panel.main.qs.QSListController"
    private val renderers = WeakHashMap<Class<*>, WeakReference<Renderer>>()

    fun install(host: ClassLoader) {
        State.addListener {
            val active = synchronized(renderers) { renderers.values.mapNotNull { it.get() } }
            active.forEach { it.refreshSetting() }
        }
        ControlCenterPlugin.install(host, ::installRenderer)
    }

    private fun installRenderer(loader: ClassLoader) {
        val factory = try {
            loader.loadClass(FACTORY)
        } catch (_: ClassNotFoundException) {
            Log.w(TAG, "Unsupported control-center tile factory")
            return
        }
        synchronized(renderers) {
            if (renderers[factory]?.get() != null) return
            try {
                val renderer = Renderer(factory)
                renderer.install()
                renderers[factory] = WeakReference(renderer)
            } catch (error: Throwable) {
                Log.w(TAG, "Could not install control-center tile renderer", error)
            }
        }
    }

    private class Tile(owner: View) {
        val owner = WeakReference(owner)
        // Drawable instances are owned by the plugin's tile and can outlive a single state update.
        val backgrounds = WeakHashMap<GradientDrawable, Radius>()
        var radius: Float? = null
        var glassOutline = false
        var updatingResources = false
    }

    private class Detail(icon: View) {
        val source = WeakReference(icon)
        var preview: WeakReference<View>? = null
        var previewRadius: Float? = null
    }

    private class Radius(val original: Float, val applied: Float)

    private class Renderer(factory: Class<*>) {
        private val loader = checkNotNull(factory.classLoader)
        private val tileClass = pluginClass("$ROOT.qs.tileview.QSTileItemView")
        private val iconClass = pluginClass("$ROOT.qs.tileview.QSTileItemIconView")
        private val imageClass = pluginClass("miui.systemui.widget.ImageView")
        private val holderClass = pluginClass("$ROOT.panel.main.qs.QSItemViewHolder")
        private val holderBase = pluginClass("$ROOT.panel.main.recyclerview.MainPanelItemViewHolder")
        private val detailClass = pluginClass("$ROOT.panel.secondary.detail.DetailPanelAnimator")
        private val detailSourceClass = pluginClass("$ROOT.panel.secondary.DetailFromView")
        private val floatType = Float::class.javaPrimitiveType!!
        private val boolType = Boolean::class.javaPrimitiveType!!

        private val createHolder = method(factory, "createViewHolder", holderBase,
            ViewGroup::class.java, Int::class.javaPrimitiveType!!)
        private val itemFrame = method(holderClass, "getItemFrame", ViewGroup::class.java)
        private val ownerIcon = field(tileClass, "icon", iconClass)
        // The older marble renderer has no small-card mode on QSTileItemView.
        private val smallCard = optionalMember { field(tileClass, "isSmallCard", boolType) }
        private val setSmallCard = smallCard?.let { method(tileClass, "setSmallCard", Void.TYPE, boolType) }
        // The newer list also binds pre-existing holders; retry tracking after its native bind.
        private val listItem = smallCard?.let { pluginClass("$ROOT.panel.main.recyclerview.MainPanelListItem") }
        private val bindHolder = listItem?.let {
            optionalMember { method(factory, "onBindViewHolder", Void.TYPE, holderBase, it) }
        }
        private val listItemType = listItem?.takeIf { bindHolder != null }?.let {
            method(it, "getType", Int::class.javaPrimitiveType!!)
        }
        private val holderOwner = bindHolder?.let {
            method(holderBase, "getOwner", pluginClass("$ROOT.panel.main.MainPanelContent"))
        }
        private val card = field(iconClass, "card", boolType)
        private val detailTile = field(iconClass, "isDetailTile", boolType)
        private val setDetailTile = optionalMember { method(iconClass, "setDetailTile", Void.TYPE, boolType) }
        private val image = field(iconClass, "icon", imageClass)
        private val tileSize = field(iconClass, "tileSize", floatType)
        private val nativeRadius = field(iconClass, "_cornerRadius", floatType)
        private val enabledBg = field(iconClass, "enabledBg", Drawable::class.java)
        private val disabledBg = field(iconClass, "disabledBg", Drawable::class.java)
        private val getRadius = method(iconClass, "getCornerRadius", floatType)
        private val setRadius = method(iconClass, "setCornerRadius", Void.TYPE, floatType)
        private val outlineClass = pluginClass("${iconClass.name}\$icon\$1\$1")
        // Resolve this extension only on the newer renderer; marble keeps the drawable path.
        private val blurFlags = smallCard?.let { optionalMember {
            method(pluginClass("miui.systemui.util.MiBackgroundStyle"),
                "getMiBackgroundBlurEnhanceFlagCompat", Int::class.javaPrimitiveType!!, View::class.java)
        } }
        private val isBionicsMode = blurFlags?.let { method(it.declaringClass, "isBionicsMode", boolType) }
        private val provideOutline = blurFlags?.let {
            method(outlineClass, "getOutline", Void.TYPE, View::class.java, Outline::class.java)
        }
        private val outlineOwner = provideOutline?.let { field(outlineClass, "this\$0", iconClass) }
        private val updateBlurClip = provideOutline?.let {
            method(iconClass, "updateBackgroundBlurEnhanceFlag", Void.TYPE)
        }
        private val themeClass = pluginClass("miui.systemui.util.ThemeUtils")
        private val themeInstance = field(themeClass, "INSTANCE", themeClass)
        private val defaultTheme = method(themeClass, "getDefaultPluginTheme", boolType)
        private val updateResources = method(iconClass, "updateResources", Void.TYPE)
        private val updateIcon = method(iconClass, "updateIconInternal", Void.TYPE,
            loader.loadClass("com.android.systemui.plugins.qs.QSTile\$State"),
            boolType, boolType, boolType, boolType)
        private val detailSource = field(detailClass, "fromView", detailSourceClass)
        private val lastDetailGeometry = field(detailClass, "lastAnimValue", pluginClass("${detailClass.name}\$AnimValue"))
        private val expandDetail = method(detailClass, "expand", Void.TYPE)
        private val updateDetailSource = method(detailClass, "checkAndUpdateFromView", boolType)
        private val completeDetail = method(detailClass, "onAnimComplete", Void.TYPE)
        private val detailFrame = method(detailClass, "frameCallback", Void.TYPE)
        private val fakeView = method(detailClass, "getFakeView", ViewGroup::class.java)
        private val isDetailCollapsed = detailClass.getMethod("isCollapsed").apply {
            check(returnType == boolType)
        }

        // Hook callbacks access views and these maps only on the SystemUI main thread.
        private val tiles = WeakHashMap<View, Tile>()
        private val details = WeakHashMap<Any, Detail>()
        private var activeDetail: Detail? = null
        private val outlineBounds = Rect()
        private var loggedGlassOutline = false
        private var enabled = State.enabled(FEATURE)
        @Volatile private var ready = false

        fun install() {
            val hooks = mutableListOf<XposedInterface.HookHandle>()
            fun attach(target: Method, hooker: XposedInterface.Hooker) {
                Entry.module.deoptimize(target)
                hooks += Reflect.hook(target, hooker)
            }
            try {
                attach(createHolder) { chain ->
                    val holder = chain.proceed()
                    if (onMain() && chain.getArg(1) == MAIN_TILE_TYPE && holder?.javaClass == holderClass) {
                        safely { track(holder) }
                    }
                    holder
                }
                bindHolder?.let { target ->
                    attach(target) { chain ->
                        val result = chain.proceed()
                        val holder = chain.getArg(0)
                        if (onMain() && holder?.javaClass == holderClass) safely {
                            // The compact controller delegates here too, with its own owner.
                            if (holderOwner?.invoke(holder) === chain.thisObject &&
                                listItemType?.invoke(chain.getArg(1)) == MAIN_TILE_TYPE) {
                                track(holder)
                            } else {
                                untrack(holder)
                            }
                        }
                        result
                    }
                }
                provideOutline?.let { target ->
                    attach(target) { chain ->
                        val result = chain.proceed()
                        if (onMain()) safely {
                            val icon = outlineOwner?.get(chain.thisObject) as? View ?: return@safely
                            val view = chain.getArg(0) as? ImageView ?: return@safely
                            val outline = chain.getArg(1) as? Outline ?: return@safely
                            if (view.outlineProvider === chain.thisObject && image.get(icon) === view) {
                                applyGlassOutline(icon, view, outline)
                            }
                        }
                        result
                    }
                }
                updateBlurClip?.let { target ->
                    attach(target) { chain ->
                        val result = chain.proceed()
                        if (onMain()) safely { refreshTracked(chain.thisObject) }
                        result
                    }
                }
                // The detail animation reads the radius through the holder's small forwarding method.
                if (provideOutline != null) Entry.module.deoptimize(method(holderClass, "getCornerRadius", floatType))
                attach(getRadius) { chain ->
                    val original = chain.proceed()
                    if (!onMain()) original else {
                        val icon = chain.thisObject
                        tiles[icon]?.takeUnless { it.updatingResources }?.radius
                            ?: details.values.firstOrNull { it.preview?.get() === icon }?.previewRadius
                            ?: original
                    }
                }
                attach(updateResources) { chain ->
                    val icon = chain.thisObject as? View
                    val tile = if (onMain() && icon != null) tiles[icon] else null
                    if (icon == null || tile == null || tile.updatingResources) {
                        chain.proceed()
                    } else {
                        // The host writes its own radius from getCornerRadius() during updateSize().
                        tile.updatingResources = true
                        val result = try { chain.proceed() } finally { tile.updatingResources = false }
                        safely { refresh(icon, tile, nativeResize = true) }
                        result
                    }
                }
                attach(updateIcon) { chain ->
                    val result = chain.proceed()
                    if (onMain()) safely { refreshTracked(chain.thisObject) }
                    result
                }
                setSmallCard?.let { target ->
                    attach(target) { chain ->
                        val result = chain.proceed()
                        if (onMain()) safely { refreshTracked(ownerIcon.get(chain.thisObject)) }
                        result
                    }
                }
                setDetailTile?.let { target ->
                    attach(target) { chain ->
                        val result = chain.proceed()
                        if (onMain()) safely { refreshTracked(chain.thisObject) }
                        result
                    }
                }
                attach(expandDetail) { chain ->
                    val animator = chain.thisObject
                    if (!onMain() || animator == null) {
                        chain.proceed()
                    } else {
                        val previous = details.remove(animator)
                        safely { sourceTile(animator)?.let { details[animator] = Detail(it) } }
                        val result = try { chain.proceed() } catch (error: Throwable) {
                            details.remove(animator)
                            if (previous != null) details[animator] = previous
                            throw error
                        }
                        safely { finishDetail(previous) }
                        result
                    }
                }
                attach(updateDetailSource) { chain ->
                    val result = chain.proceed()
                    if (onMain() && result == true) safely {
                        val animator = chain.thisObject ?: return@safely
                        val previous = details[animator]
                        val source = sourceTile(animator)
                        if (previous?.source?.get() !== source) {
                            details.remove(animator)
                            if (source != null) details[animator] = Detail(source)
                            // The plugin's cache checks locations and size but ignores radius.
                            val oldRadius = previous?.source?.get()?.let { tiles[it]?.radius }
                            val newRadius = source?.let { tiles[it]?.radius }
                            if (oldRadius != null || newRadius != null || previous?.previewRadius != null) {
                                lastDetailGeometry.set(animator, null)
                            }
                            finishDetail(previous)
                        }
                    }
                    result
                }
                attach(detailFrame) { chain ->
                    val detail = if (onMain()) details[chain.thisObject] else null
                    val source = detail?.source?.get()
                    if (detail == null || source == null || tiles[source]?.radius == null) {
                        chain.proceed()
                    } else {
                        safely {
                            val preview = fakeView.invoke(chain.thisObject) as? View
                            if (detail.preview?.get() !== preview) {
                                detail.preview = preview?.let(::WeakReference)
                                detail.previewRadius = null
                            }
                        }
                        val previous = activeDetail
                        activeDetail = detail
                        try { chain.proceed() } finally { activeDetail = previous }
                    }
                }
                attach(setRadius) { chain ->
                    val result = chain.proceed()
                    val detail = if (onMain()) activeDetail else null
                    if (detail != null) safely {
                        val icon = chain.thisObject as? View
                        val radius = chain.getArg(0) as? Float
                        if (icon != null && radius != null && radius.isFinite() && detail.preview?.get() === icon) {
                            val imageView = image.get(icon) as ImageView
                            val usesOutlineRadius = isGlassGlyph(imageView) ||
                                (enabledBg.get(icon) !is GradientDrawable && disabledBg.get(icon) !is GradientDrawable)
                            if (usesOutlineRadius) {
                                // The native setter updates only fill drawables; glyph-only glass
                                // needs the same interpolated radius in its outline.
                                detail.previewRadius = radius.coerceAtLeast(0f)
                                imageView.invalidateOutline()
                            } else if (isBionicsMode != null && detail.previewRadius != null) {
                                // The preview has switched back to a native drawable outline.
                                detail.previewRadius = null
                                imageView.invalidateOutline()
                            }
                        }
                    }
                    result
                }
                attach(completeDetail) { chain ->
                    val result = chain.proceed()
                    if (onMain()) safely {
                        val animator = chain.thisObject
                        if (animator != null && isDetailCollapsed.invoke(animator) == true) {
                            finishDetail(details.remove(animator))
                        }
                    }
                    result
                }
                ready = true
                Log.i(TAG, "Installed native shortcut tile radius hooks")
            } catch (error: Throwable) {
                hooks.asReversed().forEach { safely { it.unhook() } }
                throw error
            }
        }

        private fun itemView(holder: Any): View? =
            (itemFrame.invoke(holder) as? View)?.takeIf { it.javaClass == tileClass }

        private fun track(holder: Any) {
            val owner = itemView(holder) ?: return
            val icon = ownerIcon.get(owner) as? View ?: return
            if (icon.javaClass != iconClass || card.getBoolean(icon) || detailTile.getBoolean(icon)) return
            refreshSetting()
            refresh(icon, tiles.getOrPut(icon) { Tile(owner) })
        }

        private fun untrack(holder: Any) {
            val owner = itemView(holder) ?: return
            val icon = ownerIcon.get(owner) as? View ?: return
            val tile = tiles.remove(icon) ?: return
            restore(tile)
            if (tile.radius != null) (image.get(icon) as ImageView).apply {
                invalidateOutline()
                invalidate()
            }
            details.values.filter { it.source.get() === icon }.forEach { detail ->
                detail.previewRadius = null
                detail.preview?.get()?.let { (image.get(it) as ImageView).invalidateOutline() }
            }
        }

        fun refreshSetting() {
            if (!onMain()) return
            val current = State.enabled(FEATURE)
            if (enabled == current) return
            enabled = current
            tiles.entries.toList().forEach { (icon, tile) -> safely { refresh(icon, tile) } }
        }

        private fun sourceTile(animator: Any): View? {
            val holder = detailSource.get(animator)
            if (holder?.javaClass != holderClass) return null
            val owner = itemFrame.invoke(holder) ?: return null
            val icon = ownerIcon.get(owner) as? View ?: return null
            return icon.takeIf { tiles.containsKey(it) }
        }

        private fun finishDetail(detail: Detail?) {
            if (detail == null) return
            detail.preview?.get()?.let { (image.get(it) as ImageView).invalidateOutline() }
            refreshTracked(detail.source.get())
        }

        private fun refreshTracked(candidate: Any?) {
            val icon = candidate as? View ?: return
            tiles[icon]?.let { refresh(icon, it) }
        }

        private fun isGlassGlyph(view: ImageView): Boolean {
            val flags = blurFlags ?: return false
            if ((view.drawable as? LayerDrawable)?.numberOfLayers != 1) return false
            // The plugin updates only the current mode's flag; GLASS_CLIP can remain set
            // across a Bionics-to-Classic change. Require the current mode as well.
            return isBionicsMode?.invoke(null) == true && (flags.invoke(null, view) as Int) and GLASS_CLIP != 0
        }

        private fun applyGlassOutline(icon: View, view: ImageView, outline: Outline) {
            val tile = tiles[icon]
            val radius = if (tile != null) {
                if (!tile.glassOutline || tile.updatingResources) return
                tile.radius
            } else {
                details.values.firstOrNull { it.preview?.get() === icon }?.previewRadius
            } ?: return
            if (!isGlassGlyph(view) || !outline.getRect(outlineBounds) || outlineBounds.isEmpty) return
            // Keep the native bounds, alpha, provider and compositor flags. Only replace the
            // round-rect radius, including when ART has inlined the original radius getter.
            outline.setRoundRect(outlineBounds, radius)
            if (tile != null && !loggedGlassOutline) {
                loggedGlassOutline = true
                Log.i(TAG, "Applied glass shortcut outline (radius=${radius}px)")
            }
        }

        private fun refresh(icon: View, tile: Tile, nativeResize: Boolean = false) {
            val owner = tile.owner.get()
            val imageView = image.get(icon) as ImageView
            val previous = tile.radius
            // Match the reference proportion instead of the device's absolute 24dp, which
            // looks squarer on dada's larger tiles. Never shrink a rounder native value.
            val desired = maxOf(nativeRadius.getFloat(icon), tileSize.getFloat(icon) * TILE_CORNER_RATIO)
            val active = if (details.values.any { it.source.get() === icon }) previous != null else enabled
            val backgrounds = listOfNotNull(enabledBg.get(icon) as? Drawable,
                disabledBg.get(icon) as? Drawable).distinct()
            if (nativeResize) backgrounds.forEach { tile.backgrounds.remove(it) }

            tile.radius = null
            tile.glassOutline = false
            try {
                if (active && owner != null && ownerIcon.get(owner) === icon && !card.getBoolean(icon) &&
                    smallCard?.getBoolean(owner) != true && !detailTile.getBoolean(icon) &&
                    desired > 0f && desired < tileSize.getFloat(icon) / 2f) {
                    if (imageView.outlineProvider?.javaClass != outlineClass) return
                    if (isGlassGlyph(imageView)) {
                        // This layer contains only the icon: the compositor paints the fill
                        // from the native outline. Do not mutate any leftover fill drawables.
                        restore(tile)
                        tile.glassOutline = true
                        tile.radius = desired
                        return
                    }
                    val visible = imageView.drawable as? LayerDrawable
                    val fill = backgrounds.filter { background ->
                        visible != null && (0 until visible.numberOfLayers).any { visible.getDrawable(it) === background }
                    }
                    // Outside the glass path, the native provider uses the first gradient
                    // background even when the visible layer currently contains only the glyph.
                    val outline = backgrounds.firstOrNull { it is GradientDrawable }
                    if (fill.isEmpty()) {
                        val glyphOnly = visible?.numberOfLayers == 1
                        val usesNativeOutline = outline != null || defaultTheme.invoke(themeInstance.get(null)) == true
                        if (!glyphOnly || !usesNativeOutline) return
                    }
                    val edited = (fill + listOfNotNull(outline)).distinct()
                    if (edited.any { it.javaClass != GradientDrawable::class.java ||
                            (it as GradientDrawable).shape != GradientDrawable.RECTANGLE || it.cornerRadii != null } ||
                        edited.any { it.mutate() !== it }) return
                    edited.forEach { background ->
                        val drawable = background as GradientDrawable
                        val actual = drawable.cornerRadius
                        if (actual != desired) {
                            val saved = tile.backgrounds[drawable]
                            val original = if (saved?.applied == actual) saved.original else actual
                            tile.backgrounds[drawable] = Radius(original, desired)
                            drawable.cornerRadius = desired
                        }
                    }
                    tile.radius = desired
                }
            } finally {
                if (tile.radius == null) restore(tile)
                if (previous != null || tile.radius != null) {
                    imageView.apply {
                        invalidateOutline()
                        invalidate()
                    }
                }
            }
        }

        private fun restore(tile: Tile) {
            val entries = tile.backgrounds.entries.iterator()
            while (entries.hasNext()) {
                val (background, saved) = entries.next()
                safely {
                    if (background.cornerRadius == saved.applied) background.cornerRadius = saved.original
                }
                entries.remove()
            }
        }

        private fun onMain() = ready && Looper.myLooper() == Looper.getMainLooper()

        private fun pluginClass(name: String) = loader.loadClass(name).apply {
            check(classLoader === loader)
        }
    }

    private fun field(owner: Class<*>, name: String, type: Class<*>): Field =
        owner.getDeclaredField(name).apply {
            check(this.type == type)
            isAccessible = true
        }

    private fun method(owner: Class<*>, name: String, result: Class<*>, vararg params: Class<*>): Method =
        owner.getDeclaredMethod(name, *params).apply {
            check(returnType == result)
            isAccessible = true
        }

    private inline fun <T> optionalMember(block: () -> T): T? = try {
        block()
    } catch (_: NoSuchFieldException) {
        null
    } catch (_: NoSuchMethodException) {
        null
    }

    private inline fun safely(block: () -> Unit) {
        try { block() } catch (error: Throwable) { Log.w(TAG, "Shortcut tile refresh failed", error) }
    }
}
