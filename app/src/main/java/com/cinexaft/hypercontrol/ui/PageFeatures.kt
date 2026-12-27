package com.cinexaft.hypercontrol.ui

import com.cinexaft.hypercontrol.base.Entry.Keys
import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.Entry.Targets
import com.cinexaft.hypercontrol.base.Registry
import com.cinexaft.hypercontrol.ui.NativeScreen.Pages.FRAMEWORK_GENERAL
import com.cinexaft.hypercontrol.ui.NativeScreen.Pages.SOUND
import com.cinexaft.hypercontrol.ui.NativeScreen.Pages.SYSTEM_UI_CONTROL_CENTER
import com.cinexaft.hypercontrol.ui.NativeScreen.Pages.SYSTEM_UI_STATUS

internal object PageFeatures {
    private val statusBar = intArrayOf(7, 8, 9, 10, 12, 35, 36, 37, State.TXT)
    private val controlCenter = intArrayOf(42, 43, 44, State.CC_BLUR, 28, 38, 39, State.SIM1_TXT, State.SIM2_TXT)
    private val sound = intArrayOf(State.HEADSET_AUTO, State.DEVICE_EFFECT)

    fun restartTarget(page: String): String? = when (page) {
        FRAMEWORK_GENERAL -> Targets.FRAMEWORK
        SYSTEM_UI_STATUS, SYSTEM_UI_CONTROL_CENTER, SOUND -> Targets.SYSTEM_UI
        else -> page
    }.takeIf(Targets::canRun)

    fun count(page: String, read: (String) -> String?): Int {
        val slots = when (page) {
            FRAMEWORK_GENERAL -> Registry.FRAMEWORK.slots
            SYSTEM_UI_STATUS -> statusBar
            SYSTEM_UI_CONTROL_CENTER -> controlCenter
            SOUND -> sound
            else -> Registry.find(page)?.takeIf { it.visiblePage }?.slots ?: return 0
        }
        val active = slots.count enabled@{ slot ->
            if ((slot == State.PASSKEY || slot == State.FREEFORM_UNLIMITED) &&
                page != Targets.FRAMEWORK && page != FRAMEWORK_GENERAL) return@enabled false
            if (page == Targets.SYSTEM_UI && slot in sound) return@enabled false
            val value = read(State.cfg(State.key(slot)))
            when (slot) {
                State.CC_BLUR -> value?.toIntOrNull()?.let { it in 0..99 } == true
                State.TXT, State.SIM1_TXT, State.SIM2_TXT -> !value.isNullOrBlank()
                else -> value == "1"
            }
        }
        if (page != Targets.FRAMEWORK) return active
        return active + (0..9).count { read(State.cfg(Keys.key(it))) == "1" }
    }
}
