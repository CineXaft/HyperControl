package com.cinexaft.hypercontrol.hook.systemui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.Hooks

/** Discover the real plugin loader, without forcing plugin creation or touching its cache. */
internal object ControlCenterPlugin {
    private const val TAG = "HyperControl.ControlCenter"
    private const val PACKAGE = "miui.systemui.plugin"

    fun install(host: ClassLoader, onLoader: (ClassLoader) -> Unit) {
        var installed = false
        // dada: called before Class.forName(..., true, loader) initializes the plugin.
        val factory = Hooks.bySignature(host,
            "com.android.systemui.shared.plugins.PluginInstance\$PluginFactory",
            "createClassLoader", emptyArray(), ClassLoader::class.java)
        if (factory != null) {
            try {
                val info = factory.declaringClass.getDeclaredField("pluginAppInfo").apply {
                    check(type == ApplicationInfo::class.java)
                    isAccessible = true
                }
                installed = Hooks.install(factory, { chain ->
                    val result = chain.proceed()
                    // Do not catch or replay a failed native invocation.
                    try {
                        if ((info.get(chain.thisObject) as? ApplicationInfo)?.packageName == PACKAGE &&
                            result is ClassLoader) onLoader(result)
                    } catch (error: Throwable) {
                        Log.w(TAG, "Plugin loader notification failed", error)
                    }
                    result
                }, TAG)
            } catch (error: Throwable) {
                Log.w(TAG, "Plugin loader factory unavailable", error)
            }
        }
        // Both inspected hosts use this lifecycle callback. It is also a fallback
        // for hosts whose private factory layout differs; never hook the old
        // onPluginConnected default method, which these controllers bypass.
        try {
            val plugin = host.loadClass("com.android.systemui.plugins.Plugin")
            val lifecycle = host.loadClass("com.android.systemui.plugins.PluginLifecycleManager")
            val loaded = Hooks.bySignature(host,
                "com.miui.systemui.controlcenter.container.ControlCenterContentController",
                "onPluginLoaded", arrayOf(plugin, Context::class.java, lifecycle), Void.TYPE)
            if (loaded != null) {
                val callback = Hooks.install(loaded, { chain ->
                    try {
                        val context = chain.getArg(1) as? Context
                        if (context?.packageName == PACKAGE) onLoader(context.classLoader)
                    } catch (error: Throwable) {
                        Log.w(TAG, "Control-center plugin context unavailable", error)
                    }
                    chain.proceed()
                }, TAG)
                installed = callback || installed
            }
        } catch (error: Throwable) {
            Log.w(TAG, "Control-center plugin lifecycle unavailable", error)
        }
        if (!installed) Log.w(TAG, "No supported control-center plugin loader; shape hook skipped")
    }
}
