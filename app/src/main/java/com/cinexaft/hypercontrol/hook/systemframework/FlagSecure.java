package com.cinexaft.hypercontrol.hook.systemframework;

import android.util.Log;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.HookScope.Hooker;

import java.lang.reflect.Method;

/** Allows capturing secure windows using LiveSettings snapshot without extra observers. */
public final class FlagSecure {
    private static final String TAG = "HyperControl.FlagSecure";
    private static final Hooker HOOK = HookScope.override(State.FLAG_SECURE, Boolean.FALSE);
    private static boolean installed;

    private FlagSecure() {}

    public static synchronized void install(ClassLoader cl) {
        if (installed) return;
        installed = true;
        try {
            link(cl.loadClass("com.android.server.wm.WindowState").getDeclaredMethod("isSecureLocked"));
        } catch (Throwable error) {
            HookScope.log(error);
        }
        try {
            link(cl.loadClass("com.android.server.wm.WindowManagerServiceImpl")
                    .getDeclaredMethod("notAllowCaptureDisplay",
                            cl.loadClass("com.android.server.wm.RootWindowContainer"), int.class));
        } catch (Throwable error) {
            HookScope.log(error);
        }
    }

    private static void link(Method method) {
        if (method.getReturnType() != boolean.class) {
            throw new IllegalArgumentException("FlagSecure target must return boolean");
        }
        method.setAccessible(true);
        HookScope.hook(method, HOOK);
        Log.i(TAG, method.toString());
    }
}
