package com.cinexaft.hypercontrol.hook.security;

import android.content.Context;
import android.util.Log;

import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.Entry.Hooks;
import com.cinexaft.hypercontrol.base.Entry.State;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface.Chain;

/** Filters the two recommendation sources while the native manager assembles the dock. */
public final class SecurityHooks {
    private static final String TAG = "HyperControl.Security";
    private static final int HIDE_RECOMMENDATIONS = 23;
    private static final Class<?>[] APPEND_PARAMETERS = {
            Context.class, List.class, List.class, List.class, List.class, int.class
    };
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "HC-Sidebar");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final ThreadLocal<Boolean> LOAD_SETTING = new ThreadLocal<>();
    private static final List<Host> HOSTS = new ArrayList<>();
    private static boolean installationStarted;
    private static volatile Method loadDockApps;

    private SecurityHooks() {}

    public static synchronized void install(ClassLoader loader) {
        if (installationStarted) return;
        installationStarted = true;
        State.on(HIDE_RECOMMENDATIONS, SecurityHooks::refreshHosts);
        WORKER.execute(() -> bindManager(loader));
    }

    private static void bindManager(ClassLoader loader) {
        try {
            Entry.loadDK();
            Method load;
            List<Field> lists;
            try (DexKitBridge bridge = DexKitBridge.create(loader, false)) {
                MethodData match = findLoader(bridge);
                if (match == null) {
                    Log.w(TAG, "Missing or ambiguous sidebar loader");
                    return;
                }
                load = match.getMethodInstance(loader);
                if (Modifier.isStatic(load.getModifiers())) return;
                lists = nativeListFields(match, loader);
            }

            Class<?> manager = load.getDeclaringClass();
            Method append = findAppend(manager);
            if (append == null) {
                Log.w(TAG, "Missing or ambiguous sidebar append method");
                return;
            }
            load.setAccessible(true);
            if (!Hooks.install(append, SecurityHooks::onAppend, TAG)) return;
            if (!Hooks.install(load, SecurityHooks::onLoad, TAG)) return;
            loadDockApps = load;
            refreshHosts();

            // The process may already have populated the dock while DexKit was running.
            Object instance = existingManager(manager);
            if (instance != null) {
                Host host = hostFor(instance);
                synchronized (instance) {
                    if (host.applied == null && hasLoadedApps(instance, lists)) {
                        host.previouslyPopulated = true;
                    }
                }
                host.requestRefresh();
            }
        } catch (Throwable error) {
            Log.w(TAG, "Sidebar initialization failed", error);
        }
    }

    private static MethodData findLoader(DexKitBridge bridge) {
        // Both ROMs have the same tag and signature. Check the exact log literal in one scan.
        FindMethod query = new FindMethod().matcher(new MethodMatcher()
                .addEqString("GDAppManager").returnType(void.class).paramCount(0));
        MethodData match = null;
        for (MethodData candidate : bridge.findMethod(query)) {
            List<String> strings = candidate.getUsingStrings();
            if (!strings.contains("loadDockApps: mDockAppList=")
                    && !strings.contains("loadDockApps : mDockAppList=")) continue;
            if (match != null) return null;
            match = candidate;
        }
        return match;
    }

    private static List<Field> nativeListFields(MethodData load, ClassLoader loader)
            throws ReflectiveOperationException {
        List<Field> lists = new ArrayList<>();
        for (var usage : load.getUsingFields()) {
            var field = usage.getField();
            if (!load.getClassName().equals(field.getClassName())) continue;
            Field member = field.getFieldInstance(loader);
            if (!Modifier.isStatic(member.getModifiers()) && List.class.isAssignableFrom(member.getType())
                    && !lists.contains(member)) {
                lists.add(member);
            }
        }
        return lists;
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

    private static boolean hasLoadedApps(Object manager, List<Field> lists) throws IllegalAccessException {
        for (Field field : lists) {
            field.setAccessible(true);
            if (field.get(manager) instanceof List<?> apps && !apps.isEmpty()) return true;
        }
        return false;
    }

    private static Object onAppend(Chain chain) throws Throwable {
        Boolean snapshot = LOAD_SETTING.get();
        if (snapshot != null ? snapshot : State.enb(HIDE_RECOMMENDATIONS)) {
            int source = (Integer) chain.getArg(5);
            if (source == 1 || source == 2) return null;
        }
        return chain.proceed();
    }

    private static Object onLoad(Chain chain) throws Throwable {
        Object manager = chain.getThisObject();
        if (manager == null) return chain.proceed();
        Host host = hostFor(manager);
        Object result;
        // Share the native monitor. An entire load (including nested appends) sees one setting.
        synchronized (manager) {
            Boolean previous = LOAD_SETTING.get();
            boolean enabled = State.enb(HIDE_RECOMMENDATIONS);
            LOAD_SETTING.set(enabled);
            try {
                result = chain.proceed();
                host.applied = enabled;
                host.completedLoads++;
            } finally {
                if (previous == null) LOAD_SETTING.remove();
                else LOAD_SETTING.set(previous);
            }
        }
        host.requestRefresh();
        return result;
    }

    private static Host hostFor(Object manager) {
        synchronized (HOSTS) {
            for (int index = HOSTS.size() - 1; index >= 0; index--) {
                Host host = HOSTS.get(index);
                Object existing = host.manager.get();
                if (existing == manager) return host;
                if (existing == null) HOSTS.remove(index);
            }
            Host host = new Host(manager);
            HOSTS.add(host);
            return host;
        }
    }

    private static void refreshHosts() {
        // Never enter a manager monitor under the registry lock. A native load can hold it already.
        synchronized (HOSTS) {
            for (int index = HOSTS.size() - 1; index >= 0; index--) {
                Host host = HOSTS.get(index);
                if (host.manager.get() == null) HOSTS.remove(index);
                else host.requestRefresh();
            }
        }
    }

    private static final class Host {
        final WeakReference<Object> manager;
        final AtomicBoolean queued = new AtomicBoolean();
        volatile Boolean applied; // null until a native load has completed successfully
        volatile boolean previouslyPopulated; // verified native lists, even if the first reload fails
        int completedLoads; // guarded by the native manager monitor

        Host(Object manager) {
            this.manager = new WeakReference<>(manager);
        }

        boolean needsRefresh() {
            Boolean last = applied;
            return last == null ? previouslyPopulated : last != State.enb(HIDE_RECOMMENDATIONS);
        }

        void requestRefresh() {
            if (loadDockApps != null && needsRefresh() && queued.compareAndSet(false, true)) {
                WORKER.execute(this::reload);
            }
        }

        void reload() {
            try {
                Object instance = manager.get();
                if (instance == null) return;
                synchronized (instance) {
                    if (needsRefresh()) {
                        int before = completedLoads;
                        loadDockApps.invoke(instance);
                        // Another hook can short-circuit the native load. Avoid a busy retry loop.
                        if (completedLoads == before) return;
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "Sidebar live reload failed", error);
                return;
            } finally {
                queued.set(false);
            }
            // Catch changes delivered while this task was queued or running.
            requestRefresh();
        }
    }
}
