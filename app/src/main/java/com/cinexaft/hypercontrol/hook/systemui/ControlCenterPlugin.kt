package com.cinexaft.hypercontrol.hook.systemui

import android.content.pm.ApplicationInfo
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.HookScope
import com.cinexaft.hypercontrol.base.HookScope.HookHandle
import com.cinexaft.hypercontrol.base.HookScope.Hooker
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
        HookScope.deoptimize(create)
        HookScope.linkH(create, { chain ->
            val result = chain.proceed()
            try {
                if (result is ClassLoader && (app.get(chain.thisObject) as? ApplicationInfo)?.packageName == "$PLUGIN_NAMESPACE.plugin") {
                    bind(result)
                }
            } catch (error: Throwable) {
                HookScope.log(error)
            }
            result
        }, HookScope.MODE_PROTECTIVE)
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
internal class PluginHookBatch(private val mode: Int = HookScope.MODE_PROTECTIVE) {
    private val handles = ArrayList<HookHandle>()

    fun link(method: Executable, hook: Hooker) = link(method, true, hook)

    fun link(method: Executable, deopt: Boolean, hook: Hooker) {
        if (deopt) HookScope.deoptimize(method)
        handles.add(HookScope.linkH(method, hook, mode))
    }

    fun linkGated(method: Executable, slot: Int, deopt: Boolean = false, hook: Hooker) {
        if (deopt) HookScope.deoptimize(method)
        handles.add(HookScope.linkH(method, HookScope.gated(slot, hook), mode))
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
