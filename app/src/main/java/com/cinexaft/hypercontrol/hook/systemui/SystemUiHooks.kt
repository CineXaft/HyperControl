package com.cinexaft.hypercontrol.hook.systemui

import com.cinexaft.hypercontrol.base.HookScope
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import java.lang.ref.WeakReference

internal const val STATUS_BAR = "${Targets.SYSTEM_UI}.statusbar"
internal const val SIGNAL_PIPELINE = "$STATUS_BAR.pipeline"
internal const val MOBILE_MODELS = "$SIGNAL_PIPELINE.mobile.ui.viewmodel"

/** Entry installs once per process, before Application.attach publishes the initial settings. */
object SystemUiHooks {
    @JvmStatic
    fun install(loader: ClassLoader) {
        val flows = HostFlowPair(loader)
        installFeature("signal indicators") { SignalHook.install(loader, flows) }
        installFeature("mobile type on Wi-Fi") { MobileWifiHook.install(loader, flows) }
        installFeature("mobile signal options") { MobileSignalHook.install(loader, flows) }
        installFeature("mobile type text") { MobileTextHook.install(loader, flows) }
        installFeature("control center battery percentage") { ControlCenterBatteryHook.install(loader) }
        installFeature("control center carrier rows") { ControlCenterCarrierHook.install(loader) }
        installFeature("control center background blur") { ControlCenterBlurHook.install(loader) }
        installFeature("Wi-Fi slot order") { SwapHook.install(loader) }
        installFeature("freeform drag") { FreeformHook.install(loader) }
        installFeature("freeform menu dots") { FreeformDotsHook.install(loader) }
        installFeature("freeform gesture line") { FreeformGestureLineHook.install(loader) }
        installFeature("freeform limit toast") { FreeformLimitToastHook.install(loader) }
        installFeature("SystemUI plugin") { ControlCenterPlugin.install(loader) }
        installFeature("media island") { MediaIslandHook.install(loader) }
        installFeature("lockscreen notifications") { LockscreenNotificationHook.install(loader) }
        installFeature("shade icons") { ShadeIconsHook.install(loader) }
        installFeature("shade tail") { ShadeTailHook.install(loader) }
        installFeature("notification-style control center header") { ControlCenterShadeHeader.install(loader) }
    }
}

internal fun installFeature(name: String, install: HookScope.Action): Boolean =
    HookScope.run("HyperControl.SystemUI", name, install)

internal inline fun <Owner : Any> Owner.observeSetting(slot: Int, crossinline update: (Owner) -> Unit) {
    val reference = WeakReference(this)
    State.on(this, slot) { reference.get()?.let { owner -> update(owner) } }
}
