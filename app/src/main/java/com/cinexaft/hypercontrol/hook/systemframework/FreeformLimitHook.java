package com.cinexaft.hypercontrol.hook.systemframework;

import android.util.Log;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.HookScope.Hooker;

import java.lang.reflect.Method;

/** Lifts the active freeform window cap in system_server using LiveSettings snapshots. */
public final class FreeformLimitHook {
    private static final String TAG = "HyperControl.FreeformLimit";
    private static final String STRATEGY = "com.android.server.wm.MiuiFreeFormStackDisplayStrategy";
    private static final Hooker HOOK = HookScope.override(State.FREEFORM_UNLIMITED, 256);
    private static boolean installed;

    private FreeformLimitHook() {}

    public static synchronized void install(ClassLoader loader) throws ClassNotFoundException {
        if (installed) return;
        installed = true;
        Class<?> strategy = loader.loadClass(STRATEGY);
        Method target = null;
        for (Method method : strategy.getDeclaredMethods()) {
            String name = method.getName();
            if ("getMaxMiuiFreeFormStackCount".equals(name) && method.getReturnType() == int.class) {
                target = method;
            } else if ("onMiuiFreeFormStasckAdded".equals(name) || "onMiuiFreeFormStackAdded".equals(name)) {
                HookScope.deoptimize(method);
            }
        }
        if (target == null) {
            Log.w(TAG, "getMaxMiuiFreeFormStackCount not found in " + STRATEGY);
            return;
        }
        target.setAccessible(true);
        HookScope.deoptimize(target);
        HookScope.hook(target, HOOK);
        Log.i(TAG, "Installed freeform limit hook at " + target);
    }
}
