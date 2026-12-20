package com.cinexaft.hypercontrol.hook.systemui

import android.content.pm.ApplicationInfo
import com.cinexaft.hypercontrol.base.Entry
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal const val PLUGIN_NAMESPACE = "miui.systemui"

internal object ControlCenterPlugin {
    private val installed = java.util.WeakHashMap<ClassLoader, Boolean>()

    fun install(loader: ClassLoader) {
        val factory = loader.loadClass("${Targets.SYSTEM_UI}.shared.plugins.PluginInstance\$PluginFactory")
        val create = factory.pluginMethod("createClassLoader", ClassLoader::class.java)
        val app = factory.pluginField("pluginAppInfo", ApplicationInfo::class.java)
        Entry.mod.deoptimize(create)
        Reflect.linkH(create, { chain ->
            val result = chain.proceed()
            try {
                if (result is ClassLoader && (app.get(chain.thisObject) as? ApplicationInfo)?.packageName == "$PLUGIN_NAMESPACE.plugin") {
                    bind(result)
                }
            } catch (error: Throwable) {
                Reflect.log(error)
            }
            result
        }, ExceptionMode.PROTECTIVE)
    }

    @Synchronized
    private fun bind(loader: ClassLoader) {
        if (installed.put(loader, true) != null) return
        installFeature("control center low-end animation") { ControlCenterTailHook.install(loader) }
        installFeature("tile shape") { ControlCenterShapeHook.install(loader) }
        installFeature("island plugin") { SuperIslandHook.install(loader) }
    }
}

internal fun Class<*>.pluginField(name: String, expected: Class<*>, static: Boolean = false): Field =
    getDeclaredField(name).apply {
        check(type == expected && Modifier.isStatic(modifiers) == static) { "Unexpected field: $this" }
        isAccessible = true
    }

internal fun Class<*>.pluginMethod(
    name: String,
    result: Class<*>,
    vararg parameters: Class<*>,
    static: Boolean? = false
): Method = getDeclaredMethod(name, *parameters).apply {
    check(returnType == result && (static == null || Modifier.isStatic(modifiers) == static)) { "Unexpected method: $this" }
    isAccessible = true
}

/** Hooks remain inert until all of a renderer's lifecycle callbacks are installed. */
internal class PluginHookBatch(private val mode: ExceptionMode) {
    private val handles = ArrayList<HookHandle>()

    fun link(method: Executable, hook: Hooker) {
        Entry.mod.deoptimize(method)
        handles.add(Reflect.linkH(method, hook, mode))
    }

    fun install(register: PluginHookBatch.() -> Unit) {
        try {
            register()
        } catch (failure: Throwable) {
            for (index in handles.lastIndex downTo 0) {
                try {
                    handles[index].unhook()
                } catch (cleanup: Throwable) {
                    if (cleanup !== failure) failure.addSuppressed(cleanup)
                }
            }
            throw failure
        }
    }
}
