package com.cinexaft.hypercontrol.hook.systemui

/** The OS4 binders already handle false (mobile) and resource/standard 0 (Wi-Fi). */
internal object SignalHook {
    private const val WIFI_MODEL = "$SIGNAL_PIPELINE.wifi.ui.viewmodel.WifiViewModel"

    fun install(loader: ClassLoader, flows: HostFlowPair) {
        fun indicator(owner: String, getter: String, slot: Int, hidden: Any) = installFeature(getter) {
            val filter = flows.combine(flows.flag(slot)) { native, hide -> if (hide == true) hidden else native }
            flows.hook(loader.loadClass(owner), getter) { _, source -> filter(source) }
        }
        indicator("$MOBILE_MODELS.MiuiMobileIconVMImpl", "getInOutVisible", 7, false)
        indicator(WIFI_MODEL, "getActivityInOutRes", 8, 0)
        indicator(WIFI_MODEL, "getWifiStandard", 9, 0)
    }
}
