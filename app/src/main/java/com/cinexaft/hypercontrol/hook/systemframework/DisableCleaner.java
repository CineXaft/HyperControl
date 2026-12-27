package com.cinexaft.hypercontrol.hook.systemframework;

import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;

/** Suppresses automatic process cleanups. Explicit force-stop and manual single-app actions stay intact. */
public final class DisableCleaner {
    private static final String TAG = "HyperControl.Cleaner";
    private static boolean installed;

    private DisableCleaner() {}

    public static synchronized void install(ClassLoader loader) {
        if (installed) return;
        installed = true;
        hook(loader, "com.android.server.am.ActivityManagerService", "checkExcessivePowerUsage");
        hook(loader, "com.android.server.am.ActivityManagerShellCommand", "runKillAll");
        hook(loader, "com.miui.cameraopt.adapter.ProcessManagerAdapter", "killApplication");
        hook(loader, "com.android.server.am.psc.OomAdjuster", "shouldKillExcessiveProcesses");
        hook(loader, "com.android.server.am.PhantomProcessList", "trimPhantomProcessesIfNecessary");
        hook(loader, "com.android.server.am.ProcessMemoryCleaner", "checkBackgroundProcCompact");
        hook(loader, "com.android.server.am.ProcessPowerCleaner", "handleAutoLockOff");
        if (!hook(loader, "com.android.server.am.SystemPressureControllerNative", "nStartPressureMonitor")) {
            hook(loader, "com.android.server.am.SystemPressureController", "nStartPressureMonitor");
        }
        hook(loader, "com.android.server.wm.RecentTasks", "trimInactiveRecentTasks");
        hookTrim(loader, "com.android.server.am.psc.OomAdjuster", "updateAndTrimProcessLSP",
                long.class, long.class, long.class, int.class, boolean.class);
    }

    private static boolean hook(ClassLoader loader, String owner, String name) {
        try {
            Class<?> type = loader.loadClass(owner);
            int matched = 0;
            for (Method method : type.getDeclaredMethods()) {
                if (!method.getName().equals(name)) continue;
                method.setAccessible(true);
                HookScope.hook(method, HookScope.override(State.CLEANER, zero(method.getReturnType())));
                matched++;
                Log.i(TAG, "Hook " + method);
            }
            if (matched == 0) Log.w(TAG, "Signature changed, skipped: " + owner + "#" + name);
            return matched > 0;
        } catch (ClassNotFoundException | LinkageError unavailable) {
            Log.w(TAG, "Target unavailable, skipped: " + owner + "#" + name);
            return false;
        } catch (Throwable error) {
            HookScope.log(error);
            return false;
        }
    }

    private static void hookTrim(ClassLoader loader, String owner, String name, Class<?>... parameters) {
        Method method = HookScope.sig(loader, owner, name, parameters, void.class);
        if (method == null) {
            Log.w(TAG, "Signature changed, skipped: " + owner + "#" + name);
            return;
        }
        if (HookScope.run(TAG, "trim hook", () -> HookScope.hook(method, HookScope.gated(State.CLEANER, chain ->
                chain.proceed(new Object[]{
                        chain.getArg(0), chain.getArg(1), 0L, chain.getArg(3), chain.getArg(4)
                }))))) Log.i(TAG, "Hook trim " + method);
    }

    private static Object zero(Class<?> type) {
        if (type == void.class) return null;
        if (type == boolean.class) return Boolean.FALSE;
        if (type == long.class) return 0L;
        if (type == double.class) return 0d;
        if (type == float.class) return 0f;
        if (type == int.class || type == short.class || type == byte.class || type == char.class) return 0;
        return null;
    }
}
