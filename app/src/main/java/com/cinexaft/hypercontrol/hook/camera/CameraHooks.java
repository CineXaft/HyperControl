package com.cinexaft.hypercontrol.hook.camera;

import android.content.pm.ApplicationInfo;
import android.util.Log;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.HookScope;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class CameraHooks {
    private static final String TAG = "HyperControl.Camera";
    private static final String CACHE_KEY = "camera.palette.v2";

    private CameraHooks() {}

    private static boolean isTargetMode(Object arg) {
        if (!(arg instanceof Integer mode)) return false;
        return switch (mode) {
            case 163, 167, 171, 175, 225 -> true;
            default -> false;
        };
    }

    public static void install(ClassLoader loader, ApplicationInfo info) {
        DexCache.Result cached;
        try (DexCache cache = new DexCache(info, loader, true)) {
            cached = cache.peek(CACHE_KEY);
        }
        if (cached != null) {
            hookTargets(cached.methods);
            return;
        }
        HookScope.background("HC-CameraDex", TAG, "Style palette", () -> {
            List<Method> targets;
            try (DexCache cache = new DexCache(info, loader, true)) {
                targets = cache.methods(CACHE_KEY, true, scanner -> findTargets(scanner, cache));
            }
            hookTargets(targets);
        });
    }

    private static DexCache.Result findTargets(DexScanner scanner, DexCache cache) {
        String style = "ComponentRunningPictureStyleMM";
        String version = "camera.feature.styleVersion";
        List<DexScanner.MethodSpec> versionMethods = scanner.findMethods(
                new DexScanner.MethodQuery().protoShorty("I").requireStrings(version)
        );
        List<DexScanner.MethodSpec> primary = new ArrayList<>();
        if (!versionMethods.isEmpty()) {
            String[] versionRefs = new String[versionMethods.size()];
            for (int idx = 0; idx < versionMethods.size(); idx++) {
                versionRefs[idx] = versionMethods.get(idx).ref();
            }
            List<DexScanner.MethodSpec> candidates = scanner.findMethods(
                    new DexScanner.MethodQuery()
                            .requireModifiers(Modifier.STATIC)
                            .protoShorty("ZI")
                            .requireInvokesAny(versionRefs)
            );
            for (DexScanner.MethodSpec candidate : candidates) {
                if (!scanner.findCallers(candidate, style).isEmpty()) {
                    primary.add(candidate);
                }
            }
        }
        List<DexScanner.MethodSpec> chosen = primary;
        if (chosen.isEmpty()) {
            chosen = scanner.findMethods(
                    new DexScanner.MethodQuery()
                            .requireModifiers(Modifier.STATIC)
                            .protoShorty("ZIL")
                            .requireStrings(style, version, "isSupportMiCamStyle = ", "isSupportMiCamStyleEdit = ")
            );
        }
        if (chosen.size() != 1) return DexCache.Result.EMPTY;

        DexScanner.MethodSpec check = chosen.get(0);
        Method checkMethod = cache.optionalMethod(check);
        if (checkMethod == null) return DexCache.Result.EMPTY;

        List<Method> resolved = new ArrayList<>(8);
        resolved.add(checkMethod);
        Set<String> seen = new HashSet<>();
        for (DexScanner.MethodSpec caller : scanner.findCallers(check, null)) {
            if (seen.add(caller.ref())) {
                Method callerMethod = cache.optionalMethod(caller);
                if (callerMethod != null) resolved.add(callerMethod);
            }
        }
        return new DexCache.Result(Collections.emptyList(), resolved, Collections.emptyList());
    }

    private static void hookTargets(List<Method> targets) {
        if (targets.isEmpty()) return;
        Method check = targets.get(0);
        boolean byMode = check.getParameterCount() == 1;
        HookScope.hook(check, chain ->
                Boolean.TRUE.equals(chain.proceed())
                        || (Entry.State.enb(Entry.State.PALETTE) && (!byMode || isTargetMode(chain.getArg(0))))
        );
        Log.i(TAG, "Style check: " + check);
        for (int idx = 1; idx < targets.size(); idx++) {
            Method caller = targets.get(idx);
            HookScope.run(TAG, "Deoptimize style caller", () -> HookScope.deoptimize(caller));
        }
    }
}
