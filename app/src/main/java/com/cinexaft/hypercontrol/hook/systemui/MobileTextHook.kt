package com.cinexaft.hypercontrol.hook.systemui

import com.cinexaft.hypercontrol.base.Entry.State

internal object MobileTextHook {
    fun install(loader: ClassLoader, flows: HostFlowPair) {
        val mobile = loader.loadClass("$MOBILE_MODELS.MiuiMobileIconVMImpl")
        val state = loader.loadClass("kotlinx.coroutines.flow.StateFlow")
        val name = mobile.pluginField("showName", state)
        val value = state.getMethod("getValue")
        val combine = flows.combine3(flows.setting(State.TXT) { State.mobTxt() }, flows.flag(37), ::displayName)

        // The factory copies showName into the outer VM. Both native labels read this same state.
        flows.onMobileCreated("mobile text") { _, _, owner, _, scope ->
            val native = checkNotNull(name.get(owner))
            val initial = displayName(value.invoke(native), State.mobTxt(), State.enb(37))
            name.set(owner, flows.stateIn(combine(native), scope, initial))
        }
    }

    private fun displayName(native: Any?, override: Any?, lowercase: Any?): String? {
        val name = native as? String
        if (name.isNullOrEmpty()) return name
        if (override is String && override.isNotEmpty()) return override
        return if (lowercase == true && name == "5GA") "5Ga" else name
    }
}
