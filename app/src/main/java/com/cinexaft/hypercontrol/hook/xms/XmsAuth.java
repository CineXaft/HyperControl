package com.cinexaft.hypercontrol.hook.xms;

import android.content.Context;
import android.os.Bundle;
import android.util.Log;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

/** Focus-notification auth bypass inside Xiaomi XMSF. */
public final class XmsAuth {
    private static final String TAG = "HyperControl.XMS";
    private static final String CACHE_KEY = "xms.auth.v1";
    private static final String SUCCESS_ANCHOR = "Auth is successful";
    private static final String BUNDLE_DESC = "Landroid/os/Bundle;";
    private static volatile boolean installed;

    private XmsAuth() {}

    public static synchronized void install(Context context, ClassLoader loader) {
        if (installed) return;
        var info = context.getApplicationInfo();
        try (DexCache cache = new DexCache(info, loader, false)) {
            DexCache.Result cached = cache.peek(CACHE_KEY);
            if (cached != null) {
                apply(cached.methods);
                return;
            }
        }
        HookScope.background("HC-XmsDex", TAG, "Focus auth", () -> {
            List<Method> pair;
            try (DexCache cache = new DexCache(info, loader, false)) {
                pair = cache.methods(CACHE_KEY, false, scanner -> findPair(scanner, cache));
            }
            apply(pair);
        });
    }

    private static DexCache.Result findPair(DexScanner scanner, DexCache cache) {
        for (String classDesc : scanner.findClassesUsingString(SUCCESS_ANCHOR)) {
            List<DexScanner.MethodSpec> methods = scanner.classMethods(classDesc);
            DexScanner.MethodSpec successSpec = uniqueBundleMethod(methods, 0);
            DexScanner.MethodSpec failSpec = uniqueBundleMethod(methods, 1);
            if (successSpec == null || failSpec == null) continue;
            Method success = cache.optionalMethod(successSpec);
            Method fail = cache.optionalMethod(failSpec);
            if (success != null && fail != null) {
                return new DexCache.Result(Collections.emptyList(), List.of(success, fail), Collections.emptyList());
            }
        }
        return DexCache.Result.EMPTY;
    }

    private static DexScanner.MethodSpec uniqueBundleMethod(List<DexScanner.MethodSpec> methods, int paramCount) {
        DexScanner.MethodSpec match = null;
        for (DexScanner.MethodSpec spec : methods) {
            if (!BUNDLE_DESC.equals(spec.returnTypeDescriptor()) || spec.paramCount() != paramCount) continue;
            if (match != null) return null;
            match = spec;
        }
        return match;
    }

    private static synchronized void apply(List<Method> pair) {
        if (installed) return;
        if (pair == null || pair.size() != 2) {
            Log.w(TAG, "auth session not found; feature inactive");
            return;
        }
        Method success = pair.get(0);
        Method fail = pair.get(1);
        if (!HookScope.install(fail, chain -> {
            if (!State.enb(13)) return chain.proceed();
            Object arg = chain.getArg(0);
            if (arg == null || arg instanceof Bundle || arg instanceof CharSequence) {
                return chain.proceed();
            }
            try {
                return success.invoke(chain.getThisObject());
            } catch (ReflectiveOperationException error) {
                HookScope.log(error);
                return chain.proceed();
            }
        }, TAG)) return;
        installed = true;
        Log.i(TAG, "focus-auth result hook installed: " + fail);
    }
}
