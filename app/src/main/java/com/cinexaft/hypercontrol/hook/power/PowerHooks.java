package com.cinexaft.hypercontrol.hook.power;

import android.content.Context;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;

/** Blocks PowerKeeper cloud sync, process kills and bulk battery whitelist overwrites. */
public final class PowerHooks {
    private static final String TAG = "HyperControl.Power";
    private static final String COMMON_ADAPTER = Entry.Targets.POWER + ".utils.CommonAdapter";
    private static final HookScope.Hooker BULK_WHITELIST_GUARD = HookScope.gated(
            Entry.State.POWER_WHITELIST,
            chain -> {
                if (chain.getArg(1) instanceof Object[] names && names.length > 1) {
                    Log.i(TAG, "Blocked bulk battery whitelist change: " + names.length + " packages");
                    return null;
                }
                return chain.proceed();
            }
    );

    private PowerHooks() {}

    public static void install(ClassLoader classLoader) throws ClassNotFoundException {
        HookScope.hook(
                classLoader,
                Entry.Targets.POWER + ".cloudcontrol.LocalUpdateUtils",
                "startCloudSyncData",
                void.class,
                HookScope.override(4, null),
                Context.class,
                boolean.class
        );
        HookScope.hook(
                classLoader,
                "miui.process.ProcessManager",
                "kill",
                boolean.class,
                HookScope.override(3, Boolean.FALSE),
                classLoader.loadClass("miui.process.ProcessConfig")
        );
        Class<?> idleController = classLoader.loadClass("android.os.IDeviceIdleController");
        for (String name : new String[]{"addPowerSaveWhitelistApps", "removePowerSaveWhitelistApps"}) {
            Method method = HookScope.sig(
                    classLoader, COMMON_ADAPTER, name, new Class<?>[]{idleController, String[].class}, void.class
            );
            if (method != null && HookScope.install(method, BULK_WHITELIST_GUARD, TAG)) {
                Log.i(TAG, "Battery whitelist: " + method);
            }
        }
    }
}
