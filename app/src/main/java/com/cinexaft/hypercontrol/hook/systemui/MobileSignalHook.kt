package com.cinexaft.hypercontrol.hook.systemui

/** OS4's outer VM switches between the normal cell provider and an AOSP satellite provider. */
internal object MobileSignalHook {
    fun install(loader: ClassLoader, flows: HostFlowPair) {
        val models = loader.loadClass("$MOBILE_MODELS.MobileIconsViewModel")
        val mobile = loader.loadClass("$MOBILE_MODELS.MiuiMobileIconVMImpl")
        val cell = loader.loadClass("$MOBILE_MODELS.MiuiCellularIconVM")
        val airplane = loader.loadClass("$SIGNAL_PIPELINE.airplane.domain.interactor.AirplaneModeInteractor")
        val state = loader.loadClass("kotlinx.coroutines.flow.StateFlow")
        val readonly = loader.loadClass("kotlinx.coroutines.flow.ReadonlyStateFlow")
        val visible = mobile.pluginField("isVisible", state)
        val current = mobile.pluginField("vmProvider", state)
        val satellite = cell.pluginField("satelliteVisible", readonly)
        val active = models.pluginField("activeMobileDataSubscriptionId", state)
        val subscriptions = models.pluginField("subscriptionIdsFlow", readonly)
        val interactor = models.pluginField("airplaneModeInteractor", airplane)
        val airplaneMode = airplane.pluginField("isAirplaneMode", readonly)
        val value = state.getMethod("getValue")
        val enabled = flows.flag(35)
        // The binder expects a host Pair(containerVisible, cellularVisible), never a Boolean.
        val hidden = loader.loadClass("kotlin.Pair").getConstructor(Any::class.java, Any::class.java)
            .newInstance(false, false)

        flows.onMobileCreated("mobile visibility") { parent, id, owner, cellular, scope ->
            if (id !in 0 until Int.MAX_VALUE) return@onMobileCreated
            val native = checkNotNull(visible.get(owner))
            val dataIds = checkNotNull(active.get(parent))
            val allIds = checkNotNull(subscriptions.get(parent))
            val flying = checkNotNull(airplaneMode.get(interactor.get(parent)))
            val provider = checkNotNull(current.get(owner))
            val satelliteVisible = checkNotNull(satellite.get(cellular))
            // Ignore stale ids during SIM changes, and don't infer a data SIM from a slot number.
            val hide = flows.combine4(dataIds, allIds, flying) { on, data, ids, air ->
                on == true && air == false && data is Int && data in 0 until Int.MAX_VALUE &&
                    data != id && ids is List<*> && ids.contains(id) && ids.contains(data)
            }(enabled)
            val updates = flows.combine4(hide, provider, satelliteVisible) { original, filter, selected, isSatellite ->
                if (filter == true && selected === cellular && isSatellite == false) hidden else original
            }(native)
            // The factory creates the outer state with (false, false) before its first collection.
            visible.set(owner, flows.stateIn(updates, scope, value.invoke(native)))
        }
    }
}
