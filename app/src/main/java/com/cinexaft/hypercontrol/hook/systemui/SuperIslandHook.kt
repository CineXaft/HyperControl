package com.cinexaft.hypercontrol.hook.systemui

import android.util.Log
import com.cinexaft.hypercontrol.base.Entry
import com.cinexaft.hypercontrol.base.Entry.Bindings
import io.github.libxposed.api.XposedInterface.ExceptionMode
import java.util.WeakHashMap

internal object SuperIslandHook {
    const val TAG = "HyperControl.SuperIsland"
    const val ISLAND = "$PLUGIN_NAMESPACE.dynamicisland"
    const val CONTENT = "$ISLAND.window.content"
    private const val MEDIA_MINI_WINDOW = 32
    private val installed = WeakHashMap<Class<*>, Boolean>()

    fun install(pluginLoader: ClassLoader) {
        installOnce(pluginLoader, "$ISLAND.event.DynamicIslandEventCoordinator") { coordinator ->
            // canExpandedViewSlide also enforces freeform support, PiP and window state.
            // Only the coordinator's media whitelist query changes with slot 32.
            val slide = pluginLoader.loadClass("$CONTENT.DynamicIslandBaseContentView").pluginMethod(
                "canExpandedViewSlide", Boolean::class.javaPrimitiveType!!,
                pluginLoader.loadClass("$CONTENT.DynamicIslandContentView")
            )
            val whitelist = coordinator.pluginMethod(
                "mediaIslandSupportMiniWindow", Boolean::class.javaPrimitiveType!!, String::class.java
            )
            Entry.mod.deoptimize(slide)
            PluginHookBatch(ExceptionMode.PASSTHROUGH).install {
                link(whitelist, Bindings.override(MEDIA_MINI_WINDOW, true))
            }
        }
        installOnce(pluginLoader, "$CONTENT.DynamicIslandContentFakeView") { fake ->
            IslandPullDownHook(pluginLoader, fake).install()
        }
    }

    // Different plugin loaders can delegate to the same defining class.
    private inline fun installOnce(loader: ClassLoader, name: String, install: (Class<*>) -> Unit) {
        try {
            val owner = loader.loadClass(name)
            synchronized(installed) {
                if (installed.put(owner, true) != null) return
            }
            try {
                install(owner)
            } catch (failure: Throwable) {
                synchronized(installed) { installed.remove(owner) }
                throw failure
            }
        } catch (failure: Throwable) {
            Log.w(TAG, "Cannot install HyperOS 4 island hook for $name", failure)
        }
    }
}
