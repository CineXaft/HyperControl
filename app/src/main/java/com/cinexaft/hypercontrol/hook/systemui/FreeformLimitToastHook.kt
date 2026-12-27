package com.cinexaft.hypercontrol.hook.systemui

import com.cinexaft.hypercontrol.base.Entry.State
import com.cinexaft.hypercontrol.base.HookScope

/** Suppresses the WM Shell max-window toast when unlimited freeform is enabled. */
internal object FreeformLimitToastHook {
    private const val LISTENER = "com.android.wm.shell.multitasking.miuimultiwinswitch." +
        "miuiwindowdecor.handlemenu.MiuiCaptionClickListener"

    fun install(loader: ClassLoader) {
        val listener = loader.loadClass(LISTENER)
        val toast = listener.pluginMethod("showMaxFreeformToastIfNeeded", Void.TYPE)
        for (declared in listener.declaredMethods) {
            HookScope.deoptimize(declared)
        }
        HookScope.linkH(toast, HookScope.override(State.FREEFORM_UNLIMITED, null), HookScope.MODE_PROTECTIVE)
    }
}
