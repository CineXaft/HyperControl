package com.cinexaft.hypercontrol.hook.security;

import android.content.Context;
import android.util.Log;
import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.Entry.Hooks;
import com.cinexaft.hypercontrol.base.Entry.State;
import com.cinexaft.hypercontrol.base.SettingsHook.Reflect;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

/** Skips recommendation appends; reloads the native list in both directions on configuration changes. */
public final class SecurityHooks {
    private static final String TAG = "HyperControl.Security";
    private static final Class<?>[] PARAMETERS = {
        Context.class, List.class, List.class, List.class, List.class, int.class
    };
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "HC-Sidebar");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final List<Host> HOSTS = new ArrayList<>();
    // One load must see one option value even when a switch changes halfway through a package scan.
    private static final ThreadLocal<Boolean> LOADING = new ThreadLocal<>();
    private static boolean installing;
    private static boolean lastEnabled;
    private static volatile Method reload;

    private SecurityHooks() { }

    public static synchronized void install(ClassLoader loader) {
        if (installing) return;
        installing = true;
        lastEnabled = State.enabled(23);
        State.addListener(() -> {
            boolean enabled = State.enabled(23);
            if (enabled == lastEnabled) return;
            lastEnabled = enabled;
            synchronized (HOSTS) {
                HOSTS.removeIf(host -> host.owner.get() == null);
                for (Host host : HOSTS) request(host);
            }
        });
        // Neither DexKit nor a native reload (which reads packages/preferences) runs on the UI thread.
        WORK.execute(() -> locate(loader));
    }

    private static void locate(ClassLoader loader) {
        try {
            Entry.loadDexKitLibrary();
            try (DexKitBridge dex = DexKitBridge.create(loader, false)) {
                // New and old anchors are intentionally combined, then uniqueness is enforced.
                Set<Method> loaders = new LinkedHashSet<>();
                Set<Field> lists = new LinkedHashSet<>();
                for (String anchor : new String[]{"loadDockApps: mDockAppList=", "loadDockApps : mDockAppList="}) {
                    var matches = dex.findMethod(new FindMethod().matcher(new MethodMatcher()
                            .usingEqStrings("GDAppManager", anchor)
                            .returnType(void.class).paramCount(0)));
                    for (var match : matches) {
                        loaders.add(match.getMethodInstance(loader));
                        for (var usage : match.getUsingFields()) {
                            if (!usage.getField().getClassName().equals(match.getClassName())) continue;
                            Field field = usage.getField().getFieldInstance(loader);
                            if (!Modifier.isStatic(field.getModifiers()) && List.class.isAssignableFrom(field.getType()))
                                lists.add(field);
                        }
                    }
                }
                if (loaders.size() != 1) {
                    Log.w(TAG, "Sidebar loader not unique; feature inactive: " + loaders.size());
                    return;
                }
                Method caller = loaders.iterator().next();
                if (Modifier.isStatic(caller.getModifiers())) return;
                Method target = find(caller.getDeclaringClass());
                if (target == null) {
                    Log.w(TAG, "Sidebar append signature missing or ambiguous; feature inactive");
                    return;
                }
                caller.setAccessible(true);
                Entry.module.deoptimize(caller);
                AtomicBoolean reported = new AtomicBoolean();
                if (!Hooks.install(target, chain -> {
                    Boolean loading = LOADING.get();
                    if (loading != null ? loading : State.enabled(23)) {
                        int source = (Integer) chain.getArg(5);
                        if (source == 1 || source == 2) {
                            if (reported.compareAndSet(false, true))
                                Log.i(TAG, "Sidebar recommendation append blocked; pinned apps unchanged");
                            return null;
                        }
                    }
                    return chain.proceed();
                }, TAG)) return;
                if (!Hooks.install(caller, chain -> {
                    Object owner = chain.getThisObject();
                    if (owner == null) return chain.proceed();
                    Host host = host(owner);
                    Object result;
                    // Use the native manager monitor too. Older loaders and their callers already
                    // hold it; an extra Host monitor would invert locks during a background reload.
                    synchronized (owner) {
                        Boolean previous = LOADING.get();
                        boolean enabled = State.enabled(23);
                        LOADING.set(enabled);
                        try {
                            result = chain.proceed();
                            host.applied = enabled;
                            host.ready = true;
                        } finally {
                            if (previous == null) LOADING.remove(); else LOADING.set(previous);
                        }
                    }
                    request(host);
                    return result;
                }, TAG)) return;
                reload = caller;
                // A loader may have completed while DexKit was scanning. Read a unique existing
                // singleton, never invoke a factory/constructor and accidentally start an unused dock.
                Object singleton = singleton(caller.getDeclaringClass());
                if (singleton != null && populated(singleton, lists)) {
                    Host host = host(singleton);
                    synchronized (singleton) {
                        if (!host.ready) {
                            host.ready = true;
                            host.applied = !State.enabled(23); // reconcile the pre-hook list once
                        }
                    }
                }
                synchronized (HOSTS) { for (Host host : HOSTS) request(host); }
            }
        } catch (Throwable error) { Reflect.log(error); }
    }

    private static Host host(Object owner) {
        synchronized (HOSTS) {
            HOSTS.removeIf(host -> host.owner.get() == null);
            for (Host host : HOSTS) if (host.owner.get() == owner) return host;
            Host host = new Host(owner);
            HOSTS.add(host);
            return host;
        }
    }

    private static void request(Host host) {
        if (reload == null || !host.ready || host.applied == State.enabled(23)
                || !host.queued.compareAndSet(false, true)) return;
        WORK.execute(() -> {
            boolean succeeded = false;
            try {
                Object owner = host.owner.get();
                if (owner == null) return;
                synchronized (owner) {
                    if (host.applied != State.enabled(23)) reload.invoke(owner);
                }
                succeeded = true;
            } catch (Throwable error) { Log.w(TAG, "Sidebar live reload failed", error); }
            finally {
                host.queued.set(false);
                // Coalesce fast toggles; never leave the final option behind an older completed load.
                // On a host failure wait for the next option/native load rather than retry forever.
                if (succeeded) request(host);
            }
        });
    }

    private static Object singleton(Class<?> owner) throws IllegalAccessException {
        Object found = null;
        for (Field field : owner.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || !owner.isAssignableFrom(field.getType())) continue;
            field.setAccessible(true);
            Object candidate = field.get(null);
            if (candidate == null) continue;
            if (found != null && found != candidate) return null;
            found = candidate;
        }
        return found;
    }

    private static boolean populated(Object owner, Set<Field> lists) throws IllegalAccessException {
        for (Field field : lists) {
            if (!field.getDeclaringClass().isInstance(owner)) continue;
            field.setAccessible(true);
            Object value = field.get(owner);
            if (value instanceof List<?> list && !list.isEmpty()) return true;
        }
        return false; // an unobserved empty/uninitialized instance must not be loaded prematurely
    }

    private static final class Host {
        final WeakReference<Object> owner;
        final AtomicBoolean queued = new AtomicBoolean();
        volatile boolean ready;
        volatile boolean applied;
        Host(Object owner) { this.owner = new WeakReference<>(owner); }
    }

    private static Method find(Class<?> owner) {
        Method found = null;
        for (Method method : owner.getDeclaredMethods()) {
            int modifiers = method.getModifiers();
            if (!Modifier.isPrivate(modifiers) || Modifier.isStatic(modifiers)
                    || method.getReturnType() != void.class
                    || !Arrays.equals(method.getParameterTypes(), PARAMETERS)) continue;
            if (found != null) return null;
            found = method;
        }
        return found;
    }
}
