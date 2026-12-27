package com.cinexaft.hypercontrol.hook.systemui

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.HookScope
import com.cinexaft.hypercontrol.base.HookScope.Chain
import com.cinexaft.hypercontrol.hook.systemui.SuperIslandHook.CONTENT
import com.cinexaft.hypercontrol.hook.systemui.SuperIslandHook.ISLAND
import com.cinexaft.hypercontrol.hook.systemui.SuperIslandHook.TAG

internal class IslandPullDownHook(loader: ClassLoader, private val fake: Class<*>) {
    private companion object {
        const val STRETCH = 31
        val FLOAT = Float::class.javaPrimitiveType!!
        val INT = Int::class.javaPrimitiveType!!
        val BOOLEAN = Boolean::class.javaPrimitiveType!!
        val RELEASE_METHODS = arrayOf(
            "onTrackingFakeViewStart", "onTrackingFakeViewReset", "resetFakeViewState",
            "cancelExpandViewTrackingAnim", "updateViewStateWhenOpenAnimStart", "onDetachedFromWindow"
        )
    }

    private val base = loader.loadClass("$CONTENT.DynamicIslandBaseContentView")
    private val params = loader.loadClass("$CONTENT.FakeViewTrackingParams")
    private val tracker = loader.loadClass("${fake.name}\$ExpandedTracker")
    private val listener = loader.loadClass("${fake.name}\$mAnimConfig\$1")
    private val updater = loader.loadClass("$ISLAND.anim.ui.animator.IslandPropertyUpdater")
    private val newUpdater = updater.getDeclaredConstructor(base).apply { isAccessible = true }
    private val updateBlur = updater.pluginMethod("updateContentBlur", Void.TYPE, View::class.java, FLOAT)
    private val expanded = base.pluginField("fakeExpandedView", FrameLayout::class.java)
    private val contentTracker = fake.pluginField("contentTracker", tracker)
    private val restingHeight = fake.pluginField("mFakeViewHeight", INT)
    private val trackingParams = fake.pluginField("mFakeViewTrackingParams", params)
    private val alpha = params.pluginField("alpha", FLOAT)
    private val tracked = tracker.pluginField("tracked", BOOLEAN)
    private val updateTrack = tracker.pluginMethod("updateTrack", Void.TYPE, FLOAT)

    private val main = Handler(Looper.getMainLooper())
    private var session: Stretch? = null
    private var frameOwner: View? = null
    @Volatile private var ready = false

    fun install() {
        check(fake.superclass == base && base.superclass == FrameLayout::class.java)
        for (name in listOf("onTrackingFakeViewUpdate", "updateFVOffsetYWhenMWAnimating")) {
            HookScope.deoptimize(fake.pluginMethod(name, Void.TYPE, FLOAT))
        }
        HookScope.deoptimize(fake.pluginMethod("access\$onFakeViewTrackingParamsUpdated", Void.TYPE, fake, static = true))
        HookScope.deoptimize(listener.pluginMethod("onUpdate", Void.TYPE, Any::class.java, Collection::class.java))
        PluginHookBatch(HookScope.MODE_PASSTHROUGH).install {
            link(fake.pluginMethod("onFakeViewTrackingParamsUpdated", Void.TYPE)) { chain ->
                if (!enabled()) return@link chain.proceed()
                val previous = frameOwner
                frameOwner = chain.thisObject as View
                try {
                    chain.proceed()
                } finally {
                    frameOwner = previous
                }
            }
            link(updateTrack, ::onOffset)
            link(tracker.pluginMethod("finishTrack", Void.TYPE), ::endTrack)
            for (name in RELEASE_METHODS) releaseBefore(name)
            releaseBefore("setVisibility", INT, visibility = true)
            releaseBefore("updateExpandedViewScaleForFreeform", FLOAT, BOOLEAN)
            State.on(STRETCH) { if (!State.enb(STRETCH)) session?.release(true) }
            ready = true
        }
    }

    private fun onMain() = Looper.myLooper() === main.looper
    private fun enabled() = ready && onMain() && State.enb(STRETCH)

    private fun endTrack(chain: Chain): Any? {
        if (onMain() && session?.source === chain.thisObject) session?.release(false)
        return chain.proceed()
    }

    private fun onOffset(chain: Chain): Any? {
        if (!enabled()) return chain.proceed()
        val source = chain.thisObject ?: return chain.proceed()
        val owner = frameOwner
        frameOwner = null
        if (owner == null || !owner.isAttachedToWindow || owner.visibility != View.VISIBLE
            || contentTracker.get(owner) !== source || !tracked.getBoolean(source)
        ) return endTrack(chain)
        val offset = chain.getArg(0) as Float
        val stretch = runCatching { render(owner, source, offset) }.onFailure {
            ready = false
            session?.release(true)
            Log.w(TAG, "Island stretch disabled", it)
        }.getOrNull() ?: return endTrack(chain)
        stretch.offset = offset
        return if (offset > 0f) chain.proceed(arrayOf(0f)) else chain.proceed()
    }

    private fun render(owner: View, source: Any, offset: Float): Stretch? {
        val opacity = alpha.getFloat(trackingParams.get(owner))
        val scale = IslandPullDownPolicy.scale(restingHeight.getInt(owner), offset, opacity)
        if (scale == 0f) return null
        val group = expanded.get(owner) as? FrameLayout ?: return null
        if (group.childCount != 1) return null
        val view = group.getChildAt(0) ?: return null
        val stretch = session?.takeIf { it.view === view && it.source === source } ?: run {
            session?.release(false)
            Stretch(owner, source, view).also {
                session = it
                view.addOnAttachStateChangeListener(it)
            }
        }
        if (!view.isPivotSet || view.pivotY != 0f) view.pivotY = 0f
        if (view.scaleY != scale) view.scaleY = scale
        val blur = IslandPullDownPolicy.blurFraction(opacity)
        if (stretch.blur != blur) {
            updateBlur.invoke(stretch.properties, view, blur)
            stretch.blur = blur
        }
        return stretch
    }

    private inner class Stretch(val owner: View, val source: Any, val view: View) : View.OnAttachStateChangeListener {
        private val originalScale = view.scaleY
        private val hadPivot = view.isPivotSet
        private val pivotY = view.pivotY
        val properties = newUpdater.newInstance(owner)
        var blur = 0f
        var offset = 0f

        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) = release(true)

        fun release(replay: Boolean) {
            if (session !== this) return
            session = null
            try {
                view.removeOnAttachStateChangeListener(this)
                if (view.scaleY != originalScale) view.scaleY = originalScale
                if (!hadPivot) view.resetPivot()
                else if (view.pivotY != pivotY) view.pivotY = pivotY
                if (blur != 0f) {
                    blur = 0f
                    updateBlur.invoke(properties, view, 0f)
                }
            } catch (failure: Throwable) {
                Log.w(TAG, "Cannot restore island tracking state", failure)
            }
            if (replay && offset > 0f) {
                try {
                    if (tracked.getBoolean(source)) updateTrack.invoke(source, offset)
                } catch (failure: Throwable) {
                    Log.w(TAG, "Cannot replay island track offset", failure)
                }
            }
        }
    }

    private fun PluginHookBatch.releaseBefore(name: String, vararg args: Class<*>, visibility: Boolean = false) {
        link(fake.pluginMethod(name, Void.TYPE, *args)) { chain ->
            if (ready && (!visibility || chain.getArg(0) != View.VISIBLE)) {
                val owner = chain.thisObject as View
                session?.takeIf { it.owner === owner }?.let { stretch ->
                    if (onMain()) stretch.release(true) else main.post { stretch.release(true) }
                }
            }
            chain.proceed()
        }
    }
}
