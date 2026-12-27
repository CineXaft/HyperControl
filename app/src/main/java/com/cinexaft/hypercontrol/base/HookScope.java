package com.cinexaft.hypercontrol.base;

import android.util.Log;

import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedInterface.ExceptionMode;

/**
 * Micro-kernel hook facade isolating all libxposed API descriptors inside root classes.dex so
 * dynamically mapped assets/h/*.dex partitions survive LSPosed per-boot package obfuscation.
 */
public final class HookScope {
    public static final String TAG = "HyperControl";
    public static final int MODE_PROTECTIVE = 0;
    public static final int MODE_PASSTHROUGH = 1;

    private HookScope() {}

    @FunctionalInterface public interface Action { void install() throws Throwable; }

    @FunctionalInterface
    public interface Hooker {
        Object intercept(Chain chain) throws Throwable;
    }

    public static final class Chain {
        XposedInterface.Chain raw;

        Chain() {}
        Chain(XposedInterface.Chain raw) { this.raw = raw; }

        public Object proceed() throws Throwable { return raw.proceed(); }
        public Object proceed(Object[] args) throws Throwable { return raw.proceed(args); }
        public Object getThisObject() { return raw.getThisObject(); }
        public Object getArg(int index) { return raw.getArg(index); }
        public List<Object> getArgs() { return raw.getArgs(); }
    }

    // Reentrant per-thread Chain box: saves/restores raw across nested hook calls and clears to
    // null on top-level exit so no libxposed Chain reference is ever retained.
    private static final ThreadLocal<Chain> CHAIN_POOL = ThreadLocal.withInitial(Chain::new);

    static Object dispatch(Hooker hook, XposedInterface.Chain raw) throws Throwable {
        Chain box = CHAIN_POOL.get();
        XposedInterface.Chain prev = box.raw;
        box.raw = raw;
        try {
            return hook.intercept(box);
        } finally {
            box.raw = prev;
        }
    }

    public static final class HookHandle {
        private final XposedInterface.HookHandle raw;

        HookHandle(XposedInterface.HookHandle raw) { this.raw = raw; }

        public void unhook() { raw.unhook(); }
    }

    private static final class OverrideHooker implements Hooker {
        final int slot;
        final Object value;

        OverrideHooker(int slot, Object value) {
            this.slot = slot;
            this.value = value;
        }

        @Override public Object intercept(Chain chain) throws Throwable {
            return Entry.State.enb(slot) ? value : chain.proceed();
        }
    }

    private static final class OverrideBridge implements XposedInterface.Hooker {
        private final int slot;
        private final Object value;

        OverrideBridge(int slot, Object value) {
            this.slot = slot;
            this.value = value;
        }

        @Override public Object intercept(XposedInterface.Chain raw) throws Throwable {
            return Entry.State.enb(slot) ? value : raw.proceed();
        }
    }

    private static final class GatedHooker implements Hooker {
        final int slot;
        final Hooker delegate;

        GatedHooker(int slot, Hooker delegate) {
            this.slot = slot;
            this.delegate = delegate;
        }

        @Override public Object intercept(Chain chain) throws Throwable {
            return Entry.State.enb(slot) ? delegate.intercept(chain) : chain.proceed();
        }
    }

    private static final class GatedBridge implements XposedInterface.Hooker {
        private final int slot;
        private final Hooker delegate;

        GatedBridge(int slot, Hooker delegate) {
            this.slot = slot;
            this.delegate = delegate;
        }

        @Override public Object intercept(XposedInterface.Chain raw) throws Throwable {
            return Entry.State.enb(slot) ? dispatch(delegate, raw) : raw.proceed();
        }
    }

    private static final class DelegateBridge implements XposedInterface.Hooker {
        private final Hooker hook;

        DelegateBridge(Hooker hook) { this.hook = hook; }

        @Override public Object intercept(XposedInterface.Chain raw) throws Throwable {
            return dispatch(hook, raw);
        }
    }

    public static boolean run(String tag, String feature, Action action) {
        try {
            action.install();
            return true;
        } catch (Throwable failure) {
            Log.w(tag, "Cannot install " + feature, failure);
            return false;
        }
    }

    public static void background(String name, String tag, String feature, Action action) {
        Thread thread = new Thread(() -> run(tag, feature, action), name);
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    public static Method sig(ClassLoader loader, String owner, String name,
                             Class<?>[] parameters, Class<?> result) {
        try {
            Method method = loader.loadClass(owner).getDeclaredMethod(name, parameters);
            if (method.getReturnType() != result) return null;
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    public static void hook(ClassLoader loader, String owner, String name, Class<?> result,
                            Hooker hook, Class<?>... parameters) {
        hook(loader, owner, name, result, MODE_PROTECTIVE, hook, parameters);
    }

    public static void hook(ClassLoader loader, String owner, String name, Class<?> result,
                            int mode, Hooker hook, Class<?>... parameters) {
        Method method = sig(loader, owner, name, parameters, result);
        if (method == null) Log.w(TAG, "Signature changed, skipped: " + owner + "#" + name);
        else linkH(method, hook, mode);
    }

    public static Hooker override(int slot, Object value) {
        return new OverrideHooker(slot, value);
    }

    /** Wraps a hook so disabled feature slots bypass Chain dispatch with zero allocations. */
    public static Hooker gated(int slot, Hooker hook) {
        return new GatedHooker(slot, hook);
    }

    public static boolean deoptimize(Executable target) {
        Entry mod = Entry.mod;
        return mod != null && mod.deoptimize(target);
    }

    /** Throwing form: callers that install a batch own the handles and rollback. */
    public static HookHandle linkH(Executable target, Hooker hook, int mode) {
        XposedInterface.Hooker bridge;
        if (hook instanceof OverrideHooker ov) {
            bridge = new OverrideBridge(ov.slot, ov.value);
        } else if (hook instanceof GatedHooker gated) {
            bridge = new GatedBridge(gated.slot, gated.delegate);
        } else {
            bridge = new DelegateBridge(hook);
        }
        ExceptionMode exMode = mode == MODE_PASSTHROUGH
                ? ExceptionMode.PASSTHROUGH : ExceptionMode.PROTECTIVE;
        XposedInterface.HookHandle handle = Entry.mod.hook(target)
                .setExceptionMode(exMode)
                .intercept(bridge);
        return new HookHandle(handle);
    }

    public static HookHandle hook(Method method, Hooker hook) {
        return linkH(method, hook, MODE_PROTECTIVE);
    }

    /** Optional sites that explicitly require deoptimization. */
    public static boolean install(Method method, Hooker hook) {
        return install(method, hook, TAG);
    }

    public static boolean install(Method method, Hooker hook, String tag) {
        if (method == null) return false;
        try {
            deoptimize(method);
            hook(method, hook);
        } catch (Throwable error) {
            log(error);
            return false;
        }
        if (Log.isLoggable(tag, Log.DEBUG)) Log.d(tag, method.toString());
        return true;
    }

    public static void log(Throwable error) { Log.e(TAG, "Hook error", error); }
}
