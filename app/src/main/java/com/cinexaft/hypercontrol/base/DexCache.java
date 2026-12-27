package com.cinexaft.hypercontrol.base;

import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

/** Cross-process persistent DEX descriptor cache with negative caching; loads FastDexScanner only on miss. */
public final class DexCache implements Closeable {
    private static final String TAG = "HyperControl.Dex";
    private static final byte STATUS_ABSENT = 0;
    private static final byte STATUS_PRESENT = 1;
    private static final int MAX_ENTRIES = 4096;

    @FunctionalInterface
    public interface Query {
        Result find(DexScanner scanner) throws Throwable;
    }

    public static final class Result {
        public static final Result EMPTY = new Result(Collections.emptyList(), Collections.emptyList(), Collections.emptyList());
        public final List<Class<?>> classes;
        public final List<Method> methods;
        public final List<Field> fields;

        public Result(List<Class<?>> classes, List<Method> methods, List<Field> fields) {
            this.classes = classes;
            this.methods = methods;
            this.fields = fields;
        }

        public boolean isEmpty() {
            return classes.isEmpty() && methods.isEmpty() && fields.isEmpty();
        }
    }

    public final ClassLoader loader;
    private final ApplicationInfo info;
    private final boolean apkOnly;
    private final String stamp;
    private HashMap<String, Result> preloaded;
    private DexScanner scanner;
    private boolean closed;
    private boolean incomplete;

    public DexCache(ApplicationInfo info, ClassLoader loader, boolean apkOnly) {
        this.info = info;
        this.loader = loader;
        this.apkOnly = apkOnly;
        this.stamp = buildStamp(info, apkOnly);
    }

    public Method method(String key, Query query) {
        return method(key, true, query);
    }

    public Method method(String key, boolean cacheNegative, Query query) {
        Result result = resolve(key, cacheNegative, query);
        return result != null && result.methods.size() == 1 ? result.methods.get(0) : null;
    }

    public List<Method> methods(String key, boolean cacheNegative, Query query) {
        Result result = resolve(key, cacheNegative, query);
        return result == null ? Collections.emptyList() : result.methods;
    }

    /** Cache a complete method search, preserving the scanner's order across split APKs. */
    public List<Method> methods(String key, DexScanner.MethodQuery query) {
        return methods(key, true, scanner -> {
            List<Method> found = new ArrayList<>();
            for (DexScanner.MethodSpec spec : scanner.findMethods(query)) {
                Method method = optionalMethod(spec);
                if (method != null && !found.contains(method)) found.add(method);
            }
            return new Result(Collections.emptyList(), found, Collections.emptyList());
        });
    }

    public Class<?> owner(String key, boolean cacheNegative, Query query) {
        Result result = resolve(key, cacheNegative, query);
        return result != null && result.classes.size() == 1 ? result.classes.get(0) : null;
    }

    public Result members(String key, boolean cacheNegative, Query query) {
        return resolve(key, cacheNegative, query);
    }

    /** Reads a validated cache entry without opening FastDexScanner; returns null on miss. */
    public Result peek(String key) {
        if (closed) throw new IllegalStateException("DexCache closed");
        File cacheFile = cacheFile(key);
        if (stamp == null || cacheFile == null || !cacheFile.isFile()) return null;
        return readCache(cacheFile, stamp, key, loader);
    }

    /** Stop at the first miss so the caller can move the rest of the batch off the main thread. */
    public boolean preload(String... keys) {
        preloaded = new HashMap<>();
        for (String key : keys) {
            Result hit = peek(key);
            if (hit == null) return false;
            preloaded.put(key, hit);
        }
        return true;
    }

    public Method optionalMethod(DexScanner.MethodSpec spec) {
        try {
            return resolveMethod(loader, spec.className(), spec.name, spec.descriptor);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            incomplete = true;
            return null;
        }
    }

    public Field optionalField(DexScanner.FieldSpec spec) {
        try {
            Field field = loader.loadClass(spec.className()).getDeclaredField(spec.name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | LinkageError ignored) {
            incomplete = true;
            return null;
        }
    }

    public Result resolve(String key, boolean cacheNegative, Query query) {
        Result hit = preloaded == null ? null : preloaded.remove(key);
        if (hit == null) hit = peek(key);
        if (hit != null) return hit;
        incomplete = false;
        Result result;
        try {
            result = query.find(openScanner());
        } catch (Throwable error) {
            Log.w(TAG, "DEX query failed for " + key, error);
            return null;
        }
        if (result == null) result = Result.EMPTY;
        if (incomplete) return result;
        if (result.isEmpty() && !cacheNegative) return result;
        File cacheFile = cacheFile(key);
        if (stamp != null && cacheFile != null) writeCache(cacheFile, stamp, key, result);
        return result;
    }

    private DexScanner openScanner() throws Exception {
        if (scanner != null) return scanner;
        Class<?> scannerClass = DexHostLoader.loadClass("dex", "com.cinexaft.hypercontrol.base.FastDexScanner");
        Method open = scannerClass.getMethod("open", ApplicationInfo.class, ClassLoader.class, boolean.class);
        scanner = (DexScanner) open.invoke(null, info, loader, apkOnly);
        return scanner;
    }

    private File cacheFile(String key) {
        if (info == null || info.dataDir == null || info.dataDir.isEmpty()) return null;
        return new File(new File(info.dataDir, "cache/hypercontrol"), key);
    }

    static String buildStamp(ApplicationInfo info, boolean apkOnly) {
        if (info == null || info.sourceDir == null) return null;
        StringBuilder sb = new StringBuilder(192);
        sb.append("3|").append(Build.VERSION.INCREMENTAL)
                .append('|').append(info.packageName)
                .append('|').append(Build.FINGERPRINT)
                .append('|').append(apkOnly);
        if (!appendApk(sb, info.sourceDir)) return null;
        if (info.splitSourceDirs != null) {
            for (String split : info.splitSourceDirs) {
                if (split != null && !appendApk(sb, split)) return null;
            }
        }
        return sb.toString();
    }

    private static boolean appendApk(StringBuilder sb, String path) {
        File file = new File(path);
        long size = file.length();
        long modified = file.lastModified();
        if (size <= 0 || modified <= 0) return false;
        sb.append('|').append(path).append(':').append(size).append(':').append(modified);
        return true;
    }

    static Result readCache(File file, String expectedStamp, String expectedKey, ClassLoader loader) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (!expectedStamp.equals(in.readUTF())) return null;
            if (!expectedKey.equals(in.readUTF())) return null;
            byte status = in.readByte();
            if (status == STATUS_ABSENT) {
                return in.read() == -1 ? Result.EMPTY : null;
            }
            if (status != STATUS_PRESENT) return null;
            int classCount = readCount(in);
            List<Class<?>> classes = classCount == 0 ? Collections.emptyList() : new ArrayList<>(classCount);
            for (int i = 0; i < classCount; i++) {
                classes.add(loader.loadClass(in.readUTF()));
            }
            int methodCount = readCount(in);
            List<Method> methods = methodCount == 0 ? Collections.emptyList() : new ArrayList<>(methodCount);
            for (int i = 0; i < methodCount; i++) {
                String cls = in.readUTF();
                String name = in.readUTF();
                String desc = in.readUTF();
                methods.add(resolveMethod(loader, cls, name, desc));
            }
            int fieldCount = readCount(in);
            List<Field> fields = fieldCount == 0 ? Collections.emptyList() : new ArrayList<>(fieldCount);
            for (int i = 0; i < fieldCount; i++) {
                String cls = in.readUTF();
                String name = in.readUTF();
                Field field = loader.loadClass(cls).getDeclaredField(name);
                field.setAccessible(true);
                fields.add(field);
            }
            return in.read() == -1 ? new Result(classes, methods, fields) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void writeCache(File file, String stamp, String key, Result result) {
        File dir = file.getParentFile();
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())) return;
        File tmp = null;
        try {
            tmp = File.createTempFile("dex", ".tmp", dir);
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
                out.writeUTF(stamp);
                out.writeUTF(key);
                if (result.isEmpty()) {
                    out.writeByte(STATUS_ABSENT);
                } else {
                    out.writeByte(STATUS_PRESENT);
                    out.writeInt(result.classes.size());
                    for (Class<?> c : result.classes) out.writeUTF(c.getName());
                    out.writeInt(result.methods.size());
                    for (Method m : result.methods) {
                        out.writeUTF(m.getDeclaringClass().getName());
                        out.writeUTF(m.getName());
                        out.writeUTF(methodDescriptor(m));
                    }
                    out.writeInt(result.fields.size());
                    for (Field f : result.fields) {
                        out.writeUTF(f.getDeclaringClass().getName());
                        out.writeUTF(f.getName());
                    }
                }
            }
            if (!tmp.renameTo(file)) Log.w(TAG, "Cannot publish " + key);
        } catch (Exception error) {
            Log.w(TAG, "Cannot cache " + key, error);
        } finally {
            if (tmp != null && tmp.exists()) tmp.delete();
        }
    }

    private static int readCount(DataInputStream in) throws Exception {
        int count = in.readInt();
        if (count < 0 || count > MAX_ENTRIES) throw new IllegalArgumentException("Invalid count: " + count);
        return count;
    }

    public static String methodDescriptor(Method method) {
        StringBuilder sb = new StringBuilder(64);
        sb.append('(');
        for (Class<?> param : method.getParameterTypes()) {
            sb.append(DexScanner.classToDescriptor(param));
        }
        sb.append(')').append(DexScanner.classToDescriptor(method.getReturnType()));
        return sb.toString();
    }

    public static Method resolveMethod(ClassLoader loader, String className, String methodName, String descriptor)
            throws ReflectiveOperationException {
        Class<?> owner = loader.loadClass(className);
        Class<?>[] params = parseParamTypes(loader, descriptor);
        Method method = owner.getDeclaredMethod(methodName, params);
        method.setAccessible(true);
        return method;
    }

    static Class<?>[] parseParamTypes(ClassLoader loader, String descriptor) throws ClassNotFoundException {
        int close = descriptor.indexOf(')');
        if (descriptor.isEmpty() || descriptor.charAt(0) != '(' || close < 0) {
            throw new IllegalArgumentException("Invalid descriptor: " + descriptor);
        }
        if (close == 1) return new Class<?>[0];
        List<Class<?>> list = new ArrayList<>(4);
        int pos = 1;
        while (pos < close) {
            int start = pos;
            char c = descriptor.charAt(pos++);
            while (c == '[') c = descriptor.charAt(pos++);
            if (c == 'L') {
                int semi = descriptor.indexOf(';', pos);
                if (semi < 0 || semi > close) throw new IllegalArgumentException(descriptor);
                pos = semi + 1;
            }
            list.add(loadDescriptorType(loader, descriptor.substring(start, pos)));
        }
        return list.toArray(new Class<?>[0]);
    }

    private static Class<?> loadDescriptorType(ClassLoader loader, String desc) throws ClassNotFoundException {
        if (desc.length() == 1) {
            return switch (desc.charAt(0)) {
                case 'Z' -> boolean.class;
                case 'B' -> byte.class;
                case 'C' -> char.class;
                case 'S' -> short.class;
                case 'I' -> int.class;
                case 'J' -> long.class;
                case 'F' -> float.class;
                case 'D' -> double.class;
                case 'V' -> void.class;
                default -> throw new ClassNotFoundException(desc);
            };
        }
        if (desc.charAt(0) == 'L') {
            return loader.loadClass(desc.substring(1, desc.length() - 1).replace('/', '.'));
        }
        // Array descriptor in Class.forName uses '/' replaced with '.' (e.g. "[Ljava.lang.String;", "[I").
        return Class.forName(desc.replace('/', '.'), false, loader);
    }

    @Override
    public void close() {
        closed = true;
        preloaded = null;
        if (scanner != null) {
            scanner.close();
            scanner = null;
        }
    }
}
