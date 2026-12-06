package com.cinexaft.hypercontrol.hook.systemui

import android.util.Log
import android.view.View
import android.view.ViewGroup
import com.cinexaft.hypercontrol.base.Entry.Hooks
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.util.WeakHashMap

class SwapHook : XposedInterface.Hooker {
    override fun intercept(chain: XposedInterface.Chain): Any? {
        val result = chain.proceed()
        val host = chain.thisObject as? ViewGroup ?: return result
        if (container?.isInstance(host) != true) return result
        val saved = tracked.getOrPut(host) { Saved() }
        if (!saved.moving) schedule(host, saved)
        return result
    }

    companion object {
        private const val CONTAINER = "com.android.systemui.statusbar.views.MiuiStatusIconContainer"
        private val ids = IntArray(2)
        private var container: Class<*>? = null
        private var installed = false
        private val tracked = WeakHashMap<ViewGroup, Saved>()
        private class Saved {
            var wifi: WeakReference<View>? = null
            var next: WeakReference<View>? = null
            var previous: WeakReference<View>? = null
            var index = -1
            var moving = false
            var posted = false
        }

        @JvmStatic
        fun install(classLoader: ClassLoader) {
            if (installed) return
            try {
                container = classLoader.loadClass(CONTAINER)
                check(Hooks.install(Hooks.byNameCount(container!!, "onViewAdded", 1), SwapHook()))
                State.addListener(Runnable {
                    tracked.entries.toList().forEach { (host, saved) -> schedule(host, saved) }
                })
                installed = true
            } catch (error: Throwable) {
                Log.w(Hooks.TAG, "icon swap unavailable", error)
            }
        }

        private fun schedule(host: ViewGroup, saved: Saved) {
            if (saved.posted) return
            saved.posted = true
            val reference = WeakReference(host)
            if (!host.post {
                saved.posted = false
                reference.get()?.let { parent ->
                    try { order(parent, saved) } catch (error: Throwable) { Reflect.log(error) }
                }
            }) saved.posted = false
        }

        private fun order(parent: ViewGroup, saved: Saved) {
            // A queued add callback must never apply the setting it saw before being posted.
            if (!State.enabled(12)) {
                val wifi = saved.wifi?.get()
                if (wifi?.parent === parent && saved.index >= 0) {
                    saved.moving = true
                    try {
                        parent.removeView(wifi)
                        val next = saved.next?.get()?.let(parent::indexOfChild) ?: -1
                        val previous = saved.previous?.get()?.let(parent::indexOfChild) ?: -1
                        val index = when {
                            next >= 0 -> next
                            previous >= 0 -> previous + 1
                            else -> saved.index.coerceAtMost(parent.childCount)
                        }
                        parent.addView(wifi, index)
                    } finally { saved.moving = false }
                }
                saved.wifi = null
                saved.next = null
                saved.previous = null
                saved.index = -1
                return
            }
            val wifiId = SystemUiHooks.id(parent, "wifi_combo", ids, 0)
            val mobileId = SystemUiHooks.id(parent, "mobile_combo", ids, 1)
            if (wifiId <= 0 || mobileId <= 0) return
            var wifiIndex = -1
            var mobileIndex = -1
            for (i in 0 until parent.childCount) {
                val id = parent.getChildAt(i).id
                if (wifiIndex < 0 && id == wifiId) wifiIndex = i
                if (mobileIndex < 0 && id == mobileId) mobileIndex = i
            }
            if (wifiIndex < 0 || mobileIndex < 0 || wifiIndex < mobileIndex) return
            val wifi = parent.getChildAt(wifiIndex)
            if (saved.wifi?.get() !== wifi) {
                saved.wifi = WeakReference(wifi)
                saved.index = wifiIndex
                saved.next = parent.getChildAt(wifiIndex + 1)?.let { WeakReference(it) }
                saved.previous = parent.getChildAt(wifiIndex - 1)?.let { WeakReference(it) }
            }
            saved.moving = true
            try {
                parent.removeViewAt(wifiIndex)
                parent.addView(wifi, mobileIndex)
            } finally { saved.moving = false }
        }
    }
}
