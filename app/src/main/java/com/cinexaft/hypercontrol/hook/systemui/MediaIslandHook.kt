package com.cinexaft.hypercontrol.hook.systemui

import android.util.Log
import com.cinexaft.hypercontrol.base.Entry
import com.cinexaft.hypercontrol.base.Entry.Hooks
import com.cinexaft.hypercontrol.base.Entry.State
import io.github.libxposed.api.XposedInterface.Invoker.Type
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

internal object MediaIslandHook {
    private const val FEATURE = 0
    private const val TAG = "HyperControl.MediaIsland"
    private const val PACKAGE = "com.android.systemui.statusbar.notification.mediaisland"

    fun install(loader: ClassLoader) {
        val mediaData = loader.loadClass("com.android.systemui.media.controls.shared.model.MediaData")
        var installed = false
        for (name in arrayOf("MiuiIslandMediaController", "MiuiIslandMediaControllerImpl")) {
            val callback = Hooks.bySignature(loader, "$PACKAGE.$name\$mediaDataChangeListener\$1",
                "onMediaDataChanged", arrayOf(mediaData), Void.TYPE) ?: continue
            try {
                installed = installLive(callback, mediaData) || installed
            } catch (error: ReflectiveOperationException) {
                Log.w(TAG, "Live refresh unavailable for $name", error)
                installed = Hooks.install(callback) { chain ->
                    if (State.enabled(FEATURE) && chain.getArg(0) != null) null else chain.proceed()
                } || installed
            }
        }
        if (!installed) Log.w(TAG, "Media island callback unavailable")
    }

    private fun installLive(callback: Method, mediaData: Class<*>): Boolean {
        val owner = callback.declaringClass.getDeclaredField("this\$0").apply { isAccessible = true }
        val top = owner.type.getDeclaredField("topMediaData").apply { isAccessible = true }
        if (top.type != mediaData) throw NoSuchFieldException("Unexpected topMediaData type")
        val original = Entry.module.getInvoker(callback).setType(Type.ORIGIN)
        // A null entry tracks a listener with no media held back. Real callbacks replace
        // this value even while hidden, so a removed session cannot be restored later.
        val suppressed = Collections.synchronizedMap(WeakHashMap<Any, Any?>())
        val hooked = Hooks.install(callback) { chain ->
            val listener = chain.thisObject ?: return@install chain.proceed()
            val data = chain.getArg(0)
            val hidden = State.enabled(FEATURE)
            suppressed[listener] = if (hidden) data else null
            when {
                !hidden || data == null -> chain.proceed()
                top.get(owner.get(listener)) != null -> chain.proceed(arrayOfNulls<Any>(1))
                else -> null
            }
        }
        if (!hooked) return false

        State.addListener {
            val hidden = State.enabled(FEATURE)
            val listeners = synchronized(suppressed) { suppressed.keys.toList() }
            for (listener in listeners) {
                try {
                    val shown = top.get(owner.get(listener))
                    if (hidden && shown != null) {
                        suppressed[listener] = shown
                        // Native teardown removes the view, detaches the binder and
                        // unregisters casting callbacks for this controller.
                        original.invoke(listener, null)
                    } else if (!hidden) {
                        val pending = suppressed[listener] ?: continue
                        if (shown == null) original.invoke(listener, pending)
                        suppressed[listener] = null
                    }
                } catch (error: Throwable) {
                    Log.w(TAG, "Cannot refresh the media island", error)
                }
            }
        }
        return true
    }
}
