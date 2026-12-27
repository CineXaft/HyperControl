package com.cinexaft.hypercontrol.hook.systemframework.core;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;

/** Cached reflection helpers for system_server hooks. */
public final class R {
    private static final Object[] EMPTY = new Object[0];

    private static final class CachedMethod {
        final Method method;
        final Class<?>[] params;

        CachedMethod(Method method) {
            this.method = method;
            this.params = method.getParameterTypes();
        }
    }

    private static final ClassValue<ConcurrentHashMap<String, Field>> FIELD_CACHE = new ClassValue<>() {
        @Override protected ConcurrentHashMap<String, Field> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };
    private static final ClassValue<ConcurrentHashMap<String, Method>> NO_ARG_CACHE = new ClassValue<>() {
        @Override protected ConcurrentHashMap<String, Method> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };
    private static final ClassValue<ConcurrentHashMap<String, CachedMethod[]>> METHOD_CACHE = new ClassValue<>() {
        @Override protected ConcurrentHashMap<String, CachedMethod[]> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    private R() {}

    public static boolean a(Class<?> ty, Object v) {
        if (!ty.isPrimitive()) return v == null || ty.isInstance(v);
        if (ty == int.class) return v instanceof Integer;
        if (ty == boolean.class) return v instanceof Boolean;
        return ty == long.class && v instanceof Long;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void rethrow(Throwable e) throws T { throw (T) e; }

    public static Object call(Object t, String name, Object[] arguments) {
        if (arguments.length == 0) return noArgs(t, name);
        try {
            Class<?> cls = t.getClass();
            ConcurrentHashMap<String, CachedMethod[]> cache = METHOD_CACHE.get(cls);
            CachedMethod[] candidates = cache.get(name);
            if (candidates == null) {
                candidates = collectMethods(cls, name);
                CachedMethod[] existing = cache.putIfAbsent(name, candidates);
                if (existing != null) candidates = existing;
            }
            outer:
            for (CachedMethod candidate : candidates) {
                Class<?>[] params = candidate.params;
                if (params.length != arguments.length) continue;
                for (int idx = 0; idx < params.length; idx++) {
                    if (!a(params[idx], arguments[idx])) continue outer;
                }
                return candidate.method.invoke(t, arguments);
            }
            throw new NoSuchMethodException(cls.getName() + "#" + name);
        } catch (Throwable e) {
            rethrow(e);
            return null;
        }
    }

    private static CachedMethod[] collectMethods(Class<?> cls, String name) {
        ArrayList<CachedMethod> matched = new ArrayList<>(2);
        for (Class<?> owner = cls; owner != null; owner = owner.getSuperclass()) {
            for (Method method : owner.getDeclaredMethods()) {
                if (!name.equals(method.getName())) continue;
                method.setAccessible(true);
                matched.add(new CachedMethod(method));
            }
        }
        return matched.toArray(new CachedMethod[0]);
    }

    public static Field getF(Class<?> ty, String name) throws NoSuchFieldException {
        if (ty == null) throw new NoSuchFieldException(name);
        ConcurrentHashMap<String, Field> cache = FIELD_CACHE.get(ty);
        Field cached = cache.get(name);
        if (cached != null) return cached;
        for (Class<?> o = ty; o != null; o = o.getSuperclass()) {
            try {
                Field fld = o.getDeclaredField(name);
                fld.setAccessible(true);
                cache.putIfAbsent(name, fld);
                return fld;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(ty.getName() + "#" + name);
    }

    public static Object get(Object t, String name) {
        try { return getF(t.getClass(), name).get(t); }
        catch (Throwable e) { rethrow(e); return null; }
    }

    public static Object noArgs(Object t, String name) {
        try {
            Class<?> cls = t.getClass();
            ConcurrentHashMap<String, Method> cache = NO_ARG_CACHE.get(cls);
            Method cached = cache.get(name);
            if (cached != null) return cached.invoke(t, EMPTY);
            for (Class<?> owner = cls; owner != null; owner = owner.getSuperclass()) {
                try {
                    Method method = owner.getDeclaredMethod(name);
                    method.setAccessible(true);
                    cache.putIfAbsent(name, method);
                    return method.invoke(t, EMPTY);
                } catch (NoSuchMethodException ignored) {}
            }
            throw new NoSuchMethodException(cls.getName() + "#" + name);
        } catch (Throwable e) {
            rethrow(e);
            return null;
        }
    }

    public static void set(Object t, String name, Object v) {
        try { getF(t.getClass(), name).set(t, v); }
        catch (Throwable e) { rethrow(e); }
    }

    public static boolean stack(String... names) {
        // Walk lazily via StackWalker (API 34+) instead of materializing the full StackTraceElement[].
        return StackWalker.getInstance().walk(stream -> stream.limit(24).anyMatch(frame -> {
            String method = frame.getMethodName();
            for (String name : names) {
                if (name.equals(method)) return true;
            }
            return false;
        }));
    }
}
