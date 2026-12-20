package com.cinexaft.hypercontrol.hook.settings

import com.cinexaft.hypercontrol.base.Entry.Bindings
import com.cinexaft.hypercontrol.base.Entry.Targets

object SettingsHooks {
    private const val DISABLE_SIMPLIFIED_COLOR_MODE = 25

    @JvmStatic
    fun install(classLoader: ClassLoader) {
        Bindings.hook(
            classLoader,
            "${Targets.SETTINGS}.display.ScreenEffectFragment",
            "isSupportSimplifiedColormode",
            Boolean::class.javaPrimitiveType!!,
            Bindings.override(DISABLE_SIMPLIFIED_COLOR_MODE, false),
        )
    }
}
