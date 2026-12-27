package com.cinexaft.hypercontrol.hook.security;

import android.content.Context;
import android.util.Log;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.HookScope.Chain;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Filters the two recommendation sources while the native GDAppManager singleton assembles the dock. */
public final class SecurityHooks {
    private static final String TAG = "HyperControl.Security";
    private static final String CACHE_KEY = "sidebar.v2";
    private static final int HIDE_RECOMMENDATIONS = 23;
    private static final Class<?>[] APPEND_PARAMETERS = {
            Context.class, List.class, List.class, List.class, List.class, int.class
    };
    private static final AtomicBoolean RELOAD_QUEUED = new AtomicBoolean();
    private static boolean installationStarted;
    private static volatile Method loadDockApps;
    private static volatile WeakReference<Object> activeManager = new WeakReference<>(null);
    private static volatile Boolean lastApplied;

    private SecurityHooks() {}

    public static synchronized void install(Context context, ClassLoader loader) {
        if (installationStarted) return;
        installationStarted = true;
        State.on(HIDE_RECOMMENDATIONS, SecurityHooks::requestReload);
        HookScope.background("HC-Sidebar", TAG, "Sidebar initialization", () -> bindManager(context, loader));
    }

    private static void bindManager(Context context, ClassLoader loader) throws IllegalAccessException {
        Method load;
        try (DexCache cache = new DexCache(context.getApplicationInfo(), loader, false)) {
            load = cache.method(CACHE_KEY, true, scanner -> {
                DexScanner.MethodSpec match = findLoader(scanner);
                if (match == null) return DexCache.Result.EMPTY;
                Method resolved = cache.optionalMethod(match);
                if (resolved == null || Modifier.isStatic(resolved.getModifiers())) return DexCache.Result.EMPTY;
                return new DexCache.Result(Collections.emptyList(), List.of(resolved), Collections.emptyList());
            });
        }
        if (load == null) {
            Log.w(TAG, "Missing or ambiguous sidebar loader");
            return;
        }
        Class<?> manager = load.getDeclaringClass();
        Method append = findAppend(manager);
        if (append == null) {
            Log.w(TAG, "Missing or ambiguous sidebar append method");
            return;
        }
        load.setAccessible(true);
        if (!HookScope.install(append, SecurityHooks::onAppend, TAG)) return;
        if (!HookScope.install(load, SecurityHooks::onLoad, TAG)) return;
        loadDockApps = load;

        Object instance = existingManager(manager);
        if (instance != null) {
            activeManager = new WeakReference<>(instance);
            requestReload();
        }
    }

    private static DexScanner.MethodSpec findLoader(DexScanner scanner) {
        List<DexScanner.MethodSpec> candidates = scanner.findMethods(new DexScanner.MethodQuery()
                .returnType("V")
                .paramCount(0)
                .forbidModifiers(Modifier.STATIC)
                .requireStrings("GDAppManager")
                .anyStrings("loadDockApps: mDockAppList=", "loadDockApps : mDockAppList="));
        return candidates.size() == 1 ? candidates.get(0) : null;
    }

    private static Method findAppend(Class<?> manager) {
        Method match = null;
        for (Method method : manager.getDeclaredMethods()) {
            int modifiers = method.getModifiers();
            if (!Modifier.isPrivate(modifiers) || Modifier.isStatic(modifiers)
                    || method.getReturnType() != void.class
                    || !Arrays.equals(method.getParameterTypes(), APPEND_PARAMETERS)) continue;
            if (match != null) return null;
            match = method;
        }
        return match;
    }

    private static Object existingManager(Class<?> manager) throws IllegalAccessException {
        Object instance = null;
        for (Field field : manager.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || !manager.isAssignableFrom(field.getType())) continue;
            field.setAccessible(true);
            Object candidate = field.get(null);
            if (candidate == null) continue;
            if (instance != null && instance != candidate) return null;
            instance = candidate;
        }
        return instance;
    }

    private static Object onAppend(Chain chain) throws Throwable {
        if (State.enb(HIDE_RECOMMENDATIONS)) {
            int source = (Integer) chain.getArg(5);
            if (source == 1 || source == 2) return null;
        }
        return chain.proceed();
    }

    private static Object onLoad(Chain chain) throws Throwable {
        Object manager = chain.getThisObject();
        if (manager == null) return chain.proceed();
        activeManager = new WeakReference<>(manager);
        boolean enabled = State.enb(HIDE_RECOMMENDATIONS);
        Object result;
        synchronized (manager) {
            result = chain.proceed();
            lastApplied = enabled;
        }
        if (enabled != State.enb(HIDE_RECOMMENDATIONS)) requestReload();
        return result;
    }

    private static void requestReload() {
        Method load = loadDockApps;
        if (load == null || activeManager.get() == null) return;
        Boolean applied = lastApplied;
        if (applied != null && applied == State.enb(HIDE_RECOMMENDATIONS)) return;
        if (!RELOAD_QUEUED.compareAndSet(false, true)) return;
        HookScope.background("HC-Sidebar", TAG, "Sidebar live reload", () -> {
            try {
                Object instance = activeManager.get();
                if (instance == null) return;
                synchronized (instance) {
                    load.invoke(instance);
                }
            } finally {
                RELOAD_QUEUED.set(false);
            }
            Boolean after = lastApplied;
            if (after != null && after != State.enb(HIDE_RECOMMENDATIONS)) requestReload();
        });
    }
}
