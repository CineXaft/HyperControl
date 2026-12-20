package com.cinexaft.hypercontrol.hook.systemui

import android.content.Context
import android.util.Log
import com.cinexaft.hypercontrol.base.Entry.State
import io.github.libxposed.api.XposedInterface.ExceptionMode

internal object ShadeTailHook {
    const val TAIL = 43
    private const val FLOW = "kotlinx.coroutines.flow"

    fun install(loader: ClassLoader) {
        val actor = loader.loadClass("com.miui.systemui.shade.MiuiShadeInteractor")
        val constructor = actor.getDeclaredConstructor(
            loader.loadClass("kotlinx.coroutines.CoroutineScope"), Context::class.java,
            loader.loadClass("com.android.systemui.controlcenter.policy.ControlCenterControllerImpl")
        )
        val readonly = loader.loadClass("$FLOW.ReadonlyStateFlow")
        val lowEnd = actor.pluginField("lowEndAnim", readonly)
        val constant = loader.loadClass("$FLOW.StateFlowKt")
            .pluginMethod("MutableStateFlow", loader.loadClass("$FLOW.StateFlowImpl"), Any::class.java, static = true)
            .invoke(null, true)
        val simplified = readonly.getDeclaredConstructor(loader.loadClass("$FLOW.MutableStateFlow"))
            .apply { isAccessible = true }.newInstance(constant)

        // HyperOS reads lowEndAnim.$$delegate_0 directly. Keep the original flow live
        // so disabling the option restores the latest system decision, not a snapshot.
        PluginHookBatch(ExceptionMode.PROTECTIVE).install {
            link(constructor) { chain ->
                chain.proceed().also {
                    val owner = checkNotNull(chain.thisObject)
                    val original = checkNotNull(lowEnd.get(owner))
                    fun applyMode(target: Any) {
                        val desired = if (State.enb(TAIL)) simplified else original
                        if (lowEnd.get(target) !== desired) lowEnd.set(target, desired)
                        Log.i("HyperControl.ShadeTail", "Native low-end override: ${lowEnd.get(target) === simplified}")
                    }
                    owner.observeSetting(TAIL) { applyMode(it) }
                    applyMode(owner)
                }
            }
        }
    }
}
