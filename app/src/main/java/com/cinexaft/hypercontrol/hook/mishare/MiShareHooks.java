package com.cinexaft.hypercontrol.hook.mishare;

import android.content.Context;
import android.util.Log;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;

public final class MiShareHooks {
    public static final int KEEP_VISIBLE = 29, OPEN_WITH_MT = 30, AUTO_ACCEPT = 34,
            APK_WITH_MT = 40, UNLOCK_TURBO = 41;
    static final String TAG = "HyperControl.MiShare";

    private MiShareHooks() {}

    public static synchronized void install(Context context) {
        Context application = context.getApplicationContext();
        Context app = application != null ? application : context;
        DexCache dex = new DexCache(app.getApplicationInfo(), app.getClassLoader(), false);
        if (dex.preload(KeepVisible.CACHE_KEY, TurboMode.CACHE_KEY,
                OpenWithMt.VIEWER_KEY, OpenWithMt.INTENT_KEY, AutoAccept.CACHE_KEY)) {
            installAll(app, dex);
        } else {
            HookScope.background("HC-MiShareDex", TAG, "MiShare hooks", () -> installAll(app, dex));
        }
    }

    private static void installAll(Context context, DexCache dex) {
        try (dex) {
            HookScope.run(TAG, "Everyone", () -> KeepVisible.install(context, dex));
            HookScope.run(TAG, "Turbo support", () -> TurboMode.install(dex));
            HookScope.run(TAG, "Received-file", () -> OpenWithMt.install(dex));
            HookScope.run(TAG, "Auto-accept", () -> AutoAccept.install(dex));
        }
    }

    static Method uniqueNoArg(DexCache dex, String key, String anchor, String returnType) {
        var matches = dex.methods(key, new DexScanner.MethodQuery().excludeSystemPackages()
                .requireStrings(anchor).paramCount(0).returnType(returnType));
        return matches.size() == 1 ? matches.get(0) : null;
    }

    static boolean hook(String key, Method method, HookScope.Hooker hook) {
        if (!HookScope.install(method, hook, TAG)) {
            Log.w(TAG, "Skipped " + key);
            return false;
        }
        Log.i(TAG, key + " " + method);
        return true;
    }
}
