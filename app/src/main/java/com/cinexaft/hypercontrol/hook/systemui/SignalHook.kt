package com.cinexaft.hypercontrol.hook.systemui

import android.os.Handler
import android.os.Looper
import android.view.View
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.util.WeakHashMap

class SignalHook : XposedInterface.Hooker, View.OnLayoutChangeListener {
    override fun intercept(chain: XposedInterface.Chain): Any? {
        val result = chain.proceed()
        val view = chain.thisObject as? View ?: return result
        val reference = WeakReference(view)
        onMain {
            reference.get()?.let { host ->
                try {
                    when {
                        mobileViewClass?.isInstance(host) == true -> track(host, "mobile_left_mobile_inout", 0, 1, true)
                        wifiViewClass?.isInstance(host) == true -> {
                            track(host, "wifi_activity", 1, 2, false)
                            track(host, "wifi_standard", 2, 4, false)
                        }
                    }
                } catch (error: Throwable) { Reflect.log(error) }
            }
        }
        return result
    }

    override fun onLayoutChange(view: View, left: Int, top: Int, right: Int, bottom: Int,
        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int) {
        try { tracked[view]?.let { apply(view, it) } }
        catch (error: Throwable) { Reflect.log(error) }
    }

    private fun track(host: View, name: String, slot: Int, bit: Int, collapse: Boolean) {
        val id = SystemUiHooks.id(host, name, ids, slot)
        val view = if (id > 0) host.findViewById<View>(id) else null
        if (view == null) return
        val saved = tracked[view] ?: Saved(bit, collapse, view).also {
            tracked[view] = it
            view.addOnLayoutChangeListener(this)
        }
        apply(view, saved)
    }

    companion object {
        // Values deliberately hold no View reference: detached status bar trees can be collected.
        private class Saved(val bit: Int, val collapse: Boolean, view: View) {
            var width = view.layoutParams?.width
            var height = view.layoutParams?.height
            var alpha = view.alpha
            var changed = false
        }
        private val tracked = WeakHashMap<View, Saved>()
        private val ids = IntArray(3)
        private val main = Handler(Looper.getMainLooper())
        private var mobileViewClass: Class<*>? = null
        private var wifiViewClass: Class<*>? = null
        private var installed = false

        @JvmStatic
        fun install(classLoader: ClassLoader) {
            if (installed) return
            try {
                mobileViewClass = loadClass(classLoader, "com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernStatusBarMobileView")
                wifiViewClass = loadClass(classLoader, "com.android.systemui.statusbar.pipeline.wifi.ui.view.ModernStatusBarWifiView")
                Reflect.hook(classLoader.loadClass("com.android.systemui.statusbar.pipeline.shared.ui.view.ModernStatusBarView")
                    .getDeclaredMethod("initView", String::class.java, classLoader.loadClass("kotlin.jvm.functions.Function0")), SignalHook())
                State.addListener(Runnable {
                    onMain {
                        tracked.entries.toList().forEach { (view, saved) ->
                            try { apply(view, saved) } catch (error: Throwable) { Reflect.log(error) }
                        }
                    }
                })
                installed = true
            } catch (error: Throwable) { Reflect.log(error) }
        }

        private fun onMain(block: () -> Unit) {
            if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
        }

        private fun loadClass(classLoader: ClassLoader, name: String): Class<*>? = try { classLoader.loadClass(name) }
            catch (_: ClassNotFoundException) { null }

        private fun apply(view: View, saved: Saved) {
            val hide = (State.signalMask() and saved.bit) != 0
            if (saved.collapse) {
                val params = view.layoutParams ?: return
                if (hide) {
                    // Capture only the dimensions we modify; retain margins, gravity and host LP subtype.
                    if (!saved.changed || params.width != 0) saved.width = params.width
                    if (!saved.changed || params.height != 0) saved.height = params.height
                    saved.changed = true
                    if (params.width != 0 || params.height != 0) {
                        params.width = 0
                        params.height = 0
                        view.layoutParams = params
                    }
                } else if (saved.changed) {
                    params.width = saved.width ?: params.width
                    params.height = saved.height ?: params.height
                    saved.changed = false
                    view.layoutParams = params
                }
            } else if (hide) {
                if (!saved.changed || view.alpha != 0f) saved.alpha = view.alpha
                saved.changed = true
                if (view.alpha != 0f) view.alpha = 0f
            } else if (saved.changed) {
                saved.changed = false
                view.alpha = saved.alpha
            }
        }
    }
}
