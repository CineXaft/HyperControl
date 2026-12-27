package com.cinexaft.hypercontrol;

import com.cinexaft.hypercontrol.base.DexCache;
import com.cinexaft.hypercontrol.base.DexHostLoader;
import com.cinexaft.hypercontrol.base.DexScanner;
import com.cinexaft.hypercontrol.base.Entry;
import com.cinexaft.hypercontrol.base.FastDexScanner;
import com.cinexaft.hypercontrol.base.HookScope;
import com.cinexaft.hypercontrol.base.ProcessGate;
import com.cinexaft.hypercontrol.hook.systemframework.core.Engine;
import com.cinexaft.hypercontrol.hook.systemframework.core.R;
import com.cinexaft.hypercontrol.ui.NativeScreen.Pages;
import com.cinexaft.hypercontrol.ui.PageFeatures;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Standalone host-JVM regression suite for HyperControl's pure-Java core. */
public final class CoreRegressionTest {
    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        Path tempRoot = args.length > 0 ? Path.of(args[0]) : Files.createTempDirectory("hc-test-");
        Files.createDirectories(tempRoot);
        Path d8Jar = args.length > 1 ? Path.of(args[1]) : null;
        Path releaseApk = args.length > 2 ? Path.of(args[2]) : null;

        run("ProcessGate allowlist and SecurityCenter role bits", CoreRegressionTest::testProcessGate);
        run("Page restart targets and active counts", CoreRegressionTest::testPageFeatures);
        run("Active counts for every app and subpage", CoreRegressionTest::testActiveCounts);
        run("DexScanner MethodSpec & descriptor utilities", CoreRegressionTest::testMethodSpec);
        run("DexCache positive/negative/corrupt round-trips", () -> testDexCache(tempRoot));
        run("LiveSettings 64-bit masks & weak-ref pruning", CoreRegressionTest::testLiveSettings);
        run("Framework R reflection cache", CoreRegressionTest::testReflectionCache);
        run("HookScope reentrant Chain pool & GatedBridge", CoreRegressionTest::testHookScopeDispatch);
        run("Engine lazy per-feature rule grouping", CoreRegressionTest::testEngineLazyRules);
        if (d8Jar != null && Files.isRegularFile(d8Jar)) {
            run("FastDexScanner synthetic DEX + STORED/DEFLATED APK", () -> testFastDexScanner(tempRoot, d8Jar));
        }
        if (releaseApk != null && Files.isRegularFile(releaseApk)) {
            run("FastDexScanner real release APK scan", () -> testReleaseApkScan(releaseApk));
        }

        System.out.printf("CoreRegressionTest: %d passed, %d failed%n", passed, failed);
        if (failed > 0) System.exit(1);
    }

    private interface TestBody {
        void run() throws Exception;
    }

    private static void run(String name, TestBody body) {
        try {
            body.run();
            passed++;
            System.out.println("[PASS] " + name);
        } catch (Throwable error) {
            failed++;
            System.out.println("[FAIL] " + name + ": " + error);
            error.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void testProcessGate() {
        assertEquals(ProcessGate.NONE, ProcessGate.roles(null, "a"), "null package");
        assertEquals(ProcessGate.NONE, ProcessGate.roles("a", null), "null process");
        assertEquals(ProcessGate.NONE, ProcessGate.roles("com.unknown.app", "com.unknown.app"), "unknown pkg");

        assertEquals(ProcessGate.DEFAULT, ProcessGate.roles(Entry.Targets.SETTINGS, Entry.Targets.SETTINGS), "settings main");
        assertEquals(ProcessGate.NONE, ProcessGate.roles(Entry.Targets.SETTINGS, "com.android.settings:remote"), "settings :remote blocked");
        assertEquals(ProcessGate.DEFAULT, ProcessGate.roles(Entry.Targets.SYSTEM_UI, Entry.Targets.SYSTEM_UI), "systemui main");
        assertEquals(ProcessGate.DEFAULT, ProcessGate.roles(Entry.Targets.CAMERA, Entry.Targets.CAMERA), "camera main");
        assertEquals(ProcessGate.NONE, ProcessGate.roles(Entry.Targets.CAMERA, "com.android.camera:service"), "camera subproc blocked");
        assertEquals(ProcessGate.DEFAULT, ProcessGate.roles(Entry.Targets.WECHAT, Entry.Targets.WECHAT), "wechat main");
        assertEquals(ProcessGate.NONE, ProcessGate.roles(Entry.Targets.WECHAT, "com.tencent.mm:push"), "wechat push blocked");
        assertEquals(ProcessGate.DEFAULT, ProcessGate.roles(Entry.Targets.POWER, Entry.Targets.POWER), "power main");
        assertEquals(ProcessGate.NONE, ProcessGate.roles(Entry.Targets.POWER, "com.miui.powerkeeper:service"), "power subproc blocked");
        assertEquals(ProcessGate.DEFAULT, ProcessGate.roles(Entry.Targets.SCANNER, Entry.Targets.SCANNER), "scanner main");

        assertEquals(ProcessGate.DEFAULT, ProcessGate.roles(Entry.Targets.XMS, Entry.Targets.XMS), "xms main");
        assertEquals(ProcessGate.DEFAULT, ProcessGate.roles(Entry.Targets.XMS, "com.xiaomi.xmsf:services"), "xms :services allowed");
        assertEquals(ProcessGate.NONE, ProcessGate.roles(Entry.Targets.XMS, "com.xiaomi.xmsf:other"), "xms other blocked");

        int scMain = ProcessGate.roles(Entry.Targets.SECURITY, Entry.Targets.SECURITY);
        assertEquals(ProcessGate.SC_SIDEBAR | ProcessGate.SC_CLIPBOARD | ProcessGate.SC_PASSKEY, scMain, "sc main");
        assertEquals(ProcessGate.SC_SIDEBAR, ProcessGate.roles(Entry.Targets.SECURITY, "com.miui.securitycenter:ui"), "sc :ui");
        assertEquals(ProcessGate.SC_CLIPBOARD, ProcessGate.roles(Entry.Targets.SECURITY, "com.miui.securitycenter.remote"), "sc .remote");
        assertEquals(ProcessGate.SC_PASSKEY, ProcessGate.roles(Entry.Targets.SECURITY, "com.miui.securitycenter.cache"), "sc .cache");
        assertEquals(ProcessGate.SC_PASSKEY, ProcessGate.roles(Entry.Targets.SECURITY, "com.miui.securitycenter:cache"), "sc :cache");
        assertEquals(ProcessGate.NONE, ProcessGate.roles(Entry.Targets.SECURITY, "com.miui.securitycenter.power"), "sc .power blocked");
    }

    private static void testPageFeatures() {
        PageFeatures features = PageFeatures.INSTANCE;
        for (String page : List.of(Pages.SYSTEM_UI_STATUS, Pages.SYSTEM_UI_CONTROL_CENTER, Pages.SOUND)) {
            assertEquals(Entry.Targets.SYSTEM_UI, features.restartTarget(page), page);
        }
        assertEquals(Entry.Targets.FRAMEWORK, features.restartTarget(Pages.FRAMEWORK_GENERAL), "general restart");
        assertEquals(Entry.Targets.WECHAT, features.restartTarget(Entry.Targets.WECHAT), "app stop");
        assertEquals(null, features.restartTarget(Pages.BATTERY), "read-only page");
        assertEquals(null, features.restartTarget(Entry.Targets.SCANNER), "hidden host");
        assertEquals(null, features.restartTarget("unknown"), "unregistered host");

        Map<String, String> values = new HashMap<>();
        for (int slot : new int[]{0, 7, 42, 18, 20, 21, 3, 4, Entry.State.POWER_WHITELIST,
                Entry.State.HEADSET_AUTO, Entry.State.DEVICE_EFFECT,
                Entry.State.PASSKEY, Entry.State.FREEFORM_UNLIMITED}) {
            values.put(Entry.State.cfg(Entry.State.key(slot)), "1");
        }
        values.put(Entry.State.cfg(Entry.Keys.key(0)), "1");
        values.put(Entry.State.cfg(Entry.State.key(Entry.State.SIM1_TXT)), "SIM");
        values.put(Entry.State.cfg(Entry.State.key(Entry.State.TXT)), "  ");
        String blur = Entry.State.cfg(Entry.State.key(Entry.State.CC_BLUR));
        values.put(blur, "0");
        assertEquals(1, features.count(Pages.SYSTEM_UI_STATUS, values::get), "status including blank text");
        assertEquals(3, features.count(Pages.SYSTEM_UI_CONTROL_CENTER, values::get), "control center");
        assertEquals(5, features.count(Entry.Targets.SYSTEM_UI, values::get), "system UI excludes sound");
        assertEquals(2, features.count(Pages.SOUND, values::get), "sound");
        assertEquals(3, features.count(Entry.Targets.WECHAT, values::get), "WeChat");
        assertEquals(3, features.count(Entry.Targets.POWER, values::get), "battery and performance");
        assertEquals(2, features.count(Pages.FRAMEWORK_GENERAL, values::get), "general only");
        assertEquals(3, features.count(Entry.Targets.FRAMEWORK, values::get), "framework total");
        assertEquals(0, features.count(Entry.Targets.SECURITY, values::get), "shared slot excluded");
        assertEquals(0, features.count(Entry.Targets.SETTINGS, values::get), "shared slot excluded");
        values.put(blur, "100");
        assertEquals(2, features.count(Pages.SYSTEM_UI_CONTROL_CENTER, values::get), "default blur");
        values.clear();
        assertEquals(0, features.count(Entry.Targets.SYSTEM_UI, values::get), "cleared settings");
    }

    private static void testActiveCounts() {
        PageFeatures features = PageFeatures.INSTANCE;
        Map<String, Integer> totals = Map.ofEntries(
                Map.entry(Entry.Targets.FRAMEWORK, 16), Map.entry(Pages.FRAMEWORK_GENERAL, 6),
                Map.entry(Entry.Targets.SYSTEM_UI, 25), Map.entry(Pages.SYSTEM_UI_STATUS, 9),
                Map.entry(Pages.SYSTEM_UI_CONTROL_CENTER, 9), Map.entry(Pages.SOUND, 2),
                Map.entry(Entry.Targets.SETTINGS, 1), Map.entry(Entry.Targets.POWER, 3),
                Map.entry(Entry.Targets.HTML, 1), Map.entry(Entry.Targets.DOWNLOADS, 1),
                Map.entry(Entry.Targets.SECURITY, 2), Map.entry(Entry.Targets.XMS, 1),
                Map.entry(Entry.Targets.WECHAT, 3), Map.entry(Entry.Targets.MISHARE, 5),
                Map.entry(Entry.Targets.CAMERA, 1), Map.entry(Entry.Targets.SCANNER, 0),
                Map.entry(Pages.BATTERY, 0), Map.entry("unknown", 0));
        totals.forEach((page, expected) -> {
            assertEquals(expected, features.count(page, key -> "1"), page + " all active");
            assertEquals(0, features.count(page, key -> null), page + " no saved settings");
        });

        Map<String, String> values = new HashMap<>();
        values.put(Entry.State.cfg(Entry.State.key(Entry.State.FREEFORM_LINE)), "1");
        for (int arrows : new int[]{0, 1, 0}) {
            values.put(Entry.State.cfg(Entry.State.key(8)), Integer.toString(arrows));
            assertEquals(arrows, features.count(Pages.SYSTEM_UI_STATUS, values::get), "status change");
            assertEquals(1 + arrows, features.count(Entry.Targets.SYSTEM_UI, values::get), "parent change");
            assertEquals(0, features.count(Pages.SYSTEM_UI_CONTROL_CENTER, values::get), "unrelated group");
        }
    }

    private static void testMethodSpec() {
        DexScanner.MethodSpec m0 = new DexScanner.MethodSpec("Lcom/example/Foo;", "bar", "()V", Modifier.PUBLIC);
        assertEquals("com.example.Foo", m0.className(), "className");
        assertEquals("V", m0.returnTypeDescriptor(), "void return");
        assertEquals(0, m0.paramCount(), "0 params");

        DexScanner.MethodSpec m1 = new DexScanner.MethodSpec(
                "Lcom/example/Foo;", "baz", "(I[Ljava/lang/String;[[BZLjava/lang/Object;)J", Modifier.STATIC);
        assertEquals("J", m1.returnTypeDescriptor(), "long return");
        assertEquals(5, m1.paramCount(), "5 mixed params");
        assertEquals("Lcom/example/Foo;->baz(I[Ljava/lang/String;[[BZLjava/lang/Object;)J", m1.ref(), "ref");
        assertEquals("I", DexScanner.classToDescriptor(int.class), "int desc");
        assertEquals("[Ljava/lang/String;", DexScanner.classToDescriptor(String[].class), "String[] desc");
        assertEquals("[[I", DexScanner.classToDescriptor(int[][].class), "int[][] desc");
    }

    public static final class CacheFixture {
        private int secretField = 42;
        public String overloaded(int a, String[] b, int[][] c) { return a + ":" + b.length + ":" + c.length; }
        public void overloaded(boolean flag) {}
    }

    private static void testDexCache(Path tempRoot) throws Exception {
        Method writeCache = DexCache.class.getDeclaredMethod("writeCache", File.class, String.class, String.class, DexCache.Result.class);
        Method readCache = DexCache.class.getDeclaredMethod("readCache", File.class, String.class, String.class, ClassLoader.class);
        writeCache.setAccessible(true);
        readCache.setAccessible(true);

        ClassLoader cl = CacheFixture.class.getClassLoader();
        Method m1 = CacheFixture.class.getDeclaredMethod("overloaded", int.class, String[].class, int[][].class);
        Method m2 = CacheFixture.class.getDeclaredMethod("overloaded", boolean.class);
        Field f1 = CacheFixture.class.getDeclaredField("secretField");

        // File.renameTo cannot replace an existing fixture on Windows. Isolate each run.
        Path cacheDir = Files.createTempDirectory(tempRoot, "dex-cache-");
        cacheDir.toFile().deleteOnExit();
        File posFile = cacheDir.resolve("pos.cache").toFile();
        posFile.deleteOnExit();
        DexCache.Result pos = new DexCache.Result(List.of(CacheFixture.class), List.of(m1, m2), List.of(f1));
        writeCache.invoke(null, posFile, "stamp-v1", "key-pos", pos);

        DexCache.Result loaded = (DexCache.Result) readCache.invoke(null, posFile, "stamp-v1", "key-pos", cl);
        assertTrue(loaded != null && !loaded.isEmpty(), "positive cache hit");
        assertEquals(1, loaded.classes.size(), "1 class");
        assertEquals(CacheFixture.class, loaded.classes.get(0), "class matches");
        assertEquals(2, loaded.methods.size(), "2 overloaded methods");
        assertEquals(m1, loaded.methods.get(0), "method 1 matches");
        assertEquals(m2, loaded.methods.get(1), "method 2 matches");
        assertEquals(1, loaded.fields.size(), "1 field");
        assertEquals(f1, loaded.fields.get(0), "field matches");

        assertTrue(readCache.invoke(null, posFile, "stamp-v2", "key-pos", cl) == null, "stamp mismatch invalidates");
        assertTrue(readCache.invoke(null, posFile, "stamp-v1", "key-other", cl) == null, "key mismatch invalidates");

        File negFile = cacheDir.resolve("neg.cache").toFile();
        negFile.deleteOnExit();
        writeCache.invoke(null, negFile, "stamp-v1", "key-neg", DexCache.Result.EMPTY);
        DexCache.Result loadedNeg = (DexCache.Result) readCache.invoke(null, negFile, "stamp-v1", "key-neg", cl);
        assertTrue(loadedNeg != null && loadedNeg.isEmpty(), "negative cache hit returns empty non-null");

        File badFile = cacheDir.resolve("bad.cache").toFile();
        badFile.deleteOnExit();
        Files.write(badFile.toPath(), new byte[] { 0, 5, 1, 2, 3 });
        assertTrue(readCache.invoke(null, badFile, "stamp-v1", "key-bad", cl) == null, "corrupt file returns null");
    }

    private static void testLiveSettings() throws Exception {
        Class<?> liveCls = Class.forName("com.cinexaft.hypercontrol.base.LiveSettings");
        Method onMethod = liveCls.getDeclaredMethod("on", Object.class, int.class, Runnable.class);
        Field listenersField = liveCls.getDeclaredField("LISTENERS");
        Field pendingField = liveCls.getDeclaredField("pendingChanges");
        Method notifyMethod = liveCls.getDeclaredMethod("notifyListeners");
        onMethod.setAccessible(true);
        listenersField.setAccessible(true);
        pendingField.setAccessible(true);
        notifyMethod.setAccessible(true);

        @SuppressWarnings("unchecked")
        List<?> listeners = (List<?>) listenersField.get(null);
        listeners.clear();

        int[] highSlotHits = { 0 };
        Object strongOwner = new Object();
        onMethod.invoke(null, strongOwner, 54, (Runnable) () -> highSlotHits[0]++);
        onMethod.invoke(null, strongOwner, 63, (Runnable) () -> highSlotHits[0] += 10);

        Object tempOwner = new Object();
        int[] deadHits = { 0 };
        onMethod.invoke(null, tempOwner, 44, (Runnable) () -> deadHits[0]++);
        assertEquals(3, listeners.size(), "3 listeners registered");

        pendingField.setLong(null, (1L << 54) | (1L << 63));
        notifyMethod.invoke(null);
        assertEquals(11, highSlotHits[0], "64-bit slots 54 and 63 dispatched");
        assertEquals(0, deadHits[0], "unmatched slot 44 not dispatched");

        tempOwner = null;
        for (int i = 0; i < 12 && listeners.size() > 2; i++) {
            System.gc();
            Thread.sleep(20);
            pendingField.setLong(null, 1L << 44);
            notifyMethod.invoke(null);
        }
        assertEquals(0, deadHits[0], "GC'd owner callback never fired");
        assertEquals(2, listeners.size(), "GC'd owner auto-pruned from LISTENERS");
        assertTrue(strongOwner != null, "strongOwner retained");
        listeners.clear();
    }

    private static class BaseObj {
        private int hidden = 7;
        private String greet(int count, boolean loud) { return loud ? "HI:" + count : "hi:" + count; }
        private String ping() { return "base-ping"; }
        private String shadowed(int value) { return "base:" + value; }
    }

    private static final class ChildObj extends BaseObj {
        private String greet(long id) { return "id:" + id; }
        private String shadowed(int value) { return "child:" + value; }
    }

    private static void testReflectionCache() {
        ChildObj obj = new ChildObj();
        assertEquals(7, R.get(obj, "hidden"), "superclass private field get");
        R.set(obj, "hidden", 99);
        assertEquals(99, R.get(obj, "hidden"), "superclass private field set+cached get");
        assertEquals("HI:3", R.call(obj, "greet", new Object[] { 3, true }), "superclass overloaded method");
        assertEquals("hi:5", R.call(obj, "greet", new Object[] { 5, false }), "cached superclass method");
        assertEquals("id:123456789012", R.call(obj, "greet", new Object[] { 123456789012L }), "subclass long overload");
        assertEquals("base-ping", R.noArgs(obj, "ping"), "superclass noArgs first call");
        assertEquals("base-ping", R.noArgs(obj, "ping"), "superclass noArgs cached call");
        assertEquals("base-ping", R.call(obj, "ping", new Object[0]), "call with empty args routes to noArgs");
        assertEquals("child:42", R.call(obj, "shadowed", new Object[] { 42 }), "subclass shadows superclass overload");
        boolean threw = false;
        try {
            R.get(obj, "nonExistent");
        } catch (Throwable expected) {
            threw = expected instanceof NoSuchFieldException;
        }
        assertTrue(threw, "missing field throws NoSuchFieldException");
        boolean threwMethod = false;
        try {
            R.noArgs(obj, "nonExistentMethod");
        } catch (Throwable expected) {
            threwMethod = expected instanceof NoSuchMethodException;
        }
        assertTrue(threwMethod, "missing noArgs throws NoSuchMethodException");
    }

    private static void testHookScopeDispatch() throws Exception {
        Class<?> xChainCls = Class.forName("io.github.libxposed.api.XposedInterface$Chain");
        Method dispatch = HookScope.class.getDeclaredMethod("dispatch", HookScope.Hooker.class, xChainCls);
        dispatch.setAccessible(true);
        Field poolField = HookScope.class.getDeclaredField("CHAIN_POOL");
        poolField.setAccessible(true);
        Field rawField = HookScope.Chain.class.getDeclaredField("raw");
        rawField.setAccessible(true);

        final Object[] capturedAfter = new Object[1];
        final Object[] rawRef = new Object[2];
        HookScope.Hooker innerHook = chain -> "inner:" + chain.getArg(0) + ":" + chain.proceed();
        rawRef[1] = java.lang.reflect.Proxy.newProxyInstance(
                xChainCls.getClassLoader(), new Class<?>[] { xChainCls }, (proxy, method, args) -> switch (method.getName()) {
                    case "getArg" -> "B";
                    case "getThisObject" -> "thisB";
                    case "proceed" -> "origB";
                    default -> null;
                });
        rawRef[0] = java.lang.reflect.Proxy.newProxyInstance(
                xChainCls.getClassLoader(), new Class<?>[] { xChainCls }, (proxy, method, args) -> switch (method.getName()) {
                    case "getArg" -> "A";
                    case "getThisObject" -> "thisA";
                    case "proceed" -> {
                        try {
                            yield dispatch.invoke(null, innerHook, rawRef[1]);
                        } catch (java.lang.reflect.InvocationTargetException ite) {
                            throw ite.getTargetException();
                        }
                    }
                    default -> null;
                });

        HookScope.Hooker outerHook = chain -> {
            Object before = chain.getArg(0);
            Object innerResult = chain.proceed();
            capturedAfter[0] = chain.getThisObject() + ":" + chain.getArg(0);
            return before + "->" + innerResult;
        };
        Object res = dispatch.invoke(null, outerHook, rawRef[0]);
        assertEquals("A->inner:B:origB", res, "nested reentrant dispatch result");
        assertEquals("thisA:A", capturedAfter[0], "outer Chain restored after nested hook");
        @SuppressWarnings("unchecked")
        ThreadLocal<HookScope.Chain> pool = (ThreadLocal<HookScope.Chain>) poolField.get(null);
        assertTrue(rawField.get(pool.get()) == null, "top-level exit clears pooled raw reference");

        // Exception path must also restore pooled raw reference to null.
        boolean threw = false;
        try {
            dispatch.invoke(null, (HookScope.Hooker) chain -> { throw new IllegalStateException("boom"); }, rawRef[1]);
        } catch (java.lang.reflect.InvocationTargetException expected) {
            threw = expected.getTargetException() instanceof IllegalStateException;
        }
        assertTrue(threw, "exception propagated cleanly");
        assertTrue(rawField.get(pool.get()) == null, "exception exit clears pooled raw reference");

        // GatedBridge skips delegate completely when slot is disabled.
        Class<?> gatedBridgeCls = Class.forName("com.cinexaft.hypercontrol.base.HookScope$GatedBridge");
        var ctor = gatedBridgeCls.getDeclaredConstructor(int.class, HookScope.Hooker.class);
        ctor.setAccessible(true);
        int[] delegateCalls = { 0 };
        Object bridge = ctor.newInstance(28, (HookScope.Hooker) chain -> {
            delegateCalls[0]++;
            return "hooked";
        });
        Method intercept = gatedBridgeCls.getDeclaredMethod("intercept", xChainCls);
        intercept.setAccessible(true);
        Object bypassed = intercept.invoke(bridge, rawRef[1]);
        assertEquals("origB", bypassed, "disabled slot bypasses delegate directly to raw.proceed()");
        assertEquals(0, delegateCalls[0], "disabled slot never enters delegate");
    }

    private static void testEngineLazyRules() throws Exception {
        Method parsedRules = Engine.class.getDeclaredMethod("parsedRules");
        parsedRules.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String>[] grouped = (List<String>[]) parsedRules.invoke(null);
        assertEquals(10, grouped.length, "10 Core Patch N feature buckets");
        int total = 0;
        for (List<String> bucket : grouped) {
            assertTrue(!bucket.isEmpty(), "every Core Patch N feature index has at least 1 rule");
            total += bucket.size();
        }
        assertEquals(29, total, "all 29 Core Patch N rules accounted for");
        Engine.loader = CoreRegressionTest.class.getClassLoader();
        Engine.syncEnabled(0L);
        Field installedMask = Engine.class.getDeclaredField("installedMask");
        installedMask.setAccessible(true);
        assertEquals(0, installedMask.getInt(null), "zero hooks installed when feature mask is 0");
    }

    private static void testFastDexScanner(Path tempRoot, Path d8Jar) throws Exception {
        Path fixtureDir = tempRoot.resolve("fixture");
        Path classesDir = fixtureDir.resolve("classes");
        Path dexOutDir = fixtureDir.resolve("dex");
        Files.createDirectories(classesDir);
        Files.createDirectories(dexOutDir);

        Path src = fixtureDir.resolve("SampleTarget.java");
        String code = """
                package com.example.synthetic;
                public class SampleTarget {
                    private int counter;
                    private static String label = "INIT";
                    public static int helper(String key, int mode) {
                        int[] table = new int[] { 10, 20, 30, 40, 50 };
                        switch (mode) {
                            case 0: return table[0];
                            case 1: return table[1];
                            case 2: return table[2];
                            case 1000: return table[3];
                            case 50000: return table[4];
                            default: return key.length();
                        }
                    }
                    public String matchTarget(String input, int count) {
                        this.counter = count;
                        label = "ANCHOR_ALPHA";
                        int v = helper(input, count);
                        return "ANCHOR_BETA:" + v + ":" + this.counter + ":" + label;
                    }
                    public void callerOfMatch(String x) {
                        String s = "CALLER_TAG";
                        if (x != null) matchTarget(s + x, 2);
                    }
                }
                """;
        Files.writeString(src, code);

        javax.tools.JavaCompiler compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
        assertTrue(compiler != null, "JDK javac available");
        int rc = compiler.run(null, null, null, "-d", classesDir.toString(), src.toString());
        assertEquals(0, rc, "fixture javac succeeded");

        Process proc = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", d8Jar.toString(),
                "com.android.tools.r8.D8",
                "--min-api", "34",
                "--output", dexOutDir.toString(),
                classesDir.resolve("com/example/synthetic/SampleTarget.class").toString()
        ).inheritIO().start();
        assertEquals(0, proc.waitFor(), "D8 compiled synthetic DEX");
        Path dexFile = dexOutDir.resolve("classes.dex");
        byte[] dexBytes = Files.readAllBytes(dexFile);

        Path storedApk = fixtureDir.resolve("stored.apk");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(storedApk.toFile()))) {
            ZipEntry e = new ZipEntry("classes.dex");
            e.setMethod(ZipEntry.STORED);
            e.setSize(dexBytes.length);
            e.setCompressedSize(dexBytes.length);
            CRC32 crc = new CRC32();
            crc.update(dexBytes);
            e.setCrc(crc.getValue());
            zos.putNextEntry(e);
            zos.write(dexBytes);
            zos.closeEntry();
        }
        Path deflatedApk = fixtureDir.resolve("deflated.apk");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(deflatedApk.toFile()))) {
            ZipEntry e = new ZipEntry("classes.dex");
            e.setMethod(ZipEntry.DEFLATED);
            zos.putNextEntry(e);
            zos.write(dexBytes);
            zos.closeEntry();
        }

        for (File container : List.of(dexFile.toFile(), storedApk.toFile(), deflatedApk.toFile())) {
            try (DexScanner scanner = FastDexScanner.openFiles(Collections.singletonList(container))) {
                List<String> clsHits = scanner.findClassesUsingString("ANCHOR_ALPHA");
                assertEquals(List.of("Lcom/example/synthetic/SampleTarget;"), clsHits,
                        "findClassesUsingString in " + container.getName());

                List<DexScanner.MethodSpec> found = scanner.findMethods(new DexScanner.MethodQuery()
                        .packagePrefix("com.example.synthetic")
                        .returnType("Ljava/lang/String;")
                        .paramTypes("Ljava/lang/String;", "I")
                        .requireStrings("ANCHOR_ALPHA", "ANCHOR_BETA:")
                        .requireInvokesAny("Lcom/example/synthetic/SampleTarget;->helper(Ljava/lang/String;I)I"));
                assertEquals(1, found.size(), "exact findMethods match in " + container.getName());
                DexScanner.MethodSpec target = found.get(0);
                assertEquals("matchTarget", target.name, "matched method name");

                List<DexScanner.FieldSpec> fields = scanner.findUsedFields(target);
                boolean hasCounter = fields.stream().anyMatch(f -> f.name.equals("counter") && f.typeDescriptor.equals("I"));
                boolean hasLabel = fields.stream().anyMatch(f -> f.name.equals("label") && f.typeDescriptor.equals("Ljava/lang/String;"));
                assertTrue(hasCounter && hasLabel, "findUsedFields detected counter & label");

                List<DexScanner.MethodSpec> callers = scanner.findCallers(target, "CALLER_TAG");
                assertEquals(1, callers.size(), "findCallers with required string");
                assertEquals("callerOfMatch", callers.get(0).name, "caller method name");
                assertEquals(0, scanner.findCallers(target, "MISSING_TAG").size(), "findCallers rejects absent string");

                List<DexScanner.MethodSpec> none = scanner.findMethods(new DexScanner.MethodQuery()
                        .requireStrings("NON_EXISTENT_STRING_XYZ"));
                assertEquals(0, none.size(), "absent string rejected in O(log N)");

                List<DexScanner.MethodSpec> wrongPkg = scanner.findMethods(new DexScanner.MethodQuery()
                        .packagePrefix("com.example.synthetic2")
                        .name("matchTarget"));
                assertEquals(0, wrongPkg.size(), "sibling package prefix rejected by typePrefixRange");

                List<DexScanner.MethodSpec> nonSys = scanner.findMethods(new DexScanner.MethodQuery()
                        .excludeSystemPackages()
                        .name("matchTarget"));
                assertEquals(1, nonSys.size(), "excludeSystemPackages keeps app class");
            }
        }
    }

    private static void testReleaseApkScan(Path releaseApk) throws Exception {
        try (DexScanner scanner = FastDexScanner.openFiles(Collections.singletonList(releaseApk.toFile()))) {
            List<DexScanner.MethodSpec> entryMethods = scanner.classMethods("Lcom/cinexaft/hypercontrol/base/Entry;");
            assertTrue(entryMethods.stream().anyMatch(m -> m.name.equals("onPackageReady")),
                    "Entry.onPackageReady present in release classes.dex");
            assertTrue(scanner.classMethods("Lcom/cinexaft/hypercontrol/provider/RestartProvider;")
                    .stream().anyMatch(method -> method.name.equals("call")), "restart provider in root DEX");
            List<DexScanner.MethodSpec> leakedKotlin = scanner.findMethods(
                    new DexScanner.MethodQuery().packagePrefix("kotlin"));
            assertEquals(0, leakedKotlin.size(), "zero kotlin.* classes in release root classes.dex");
        }
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(releaseApk.toFile())) {
            assertTrue(zip.getEntry("assets/h/dexapi.dex") != null, "dexapi.dex partition exists");
            assertTrue(zip.getEntry("assets/h/dex~.dex") != null, "dex~.dex depends on dexapi");
            assertTrue(zip.getEntry("assets/h/framework.dex") != null, "framework.dex needs neither shared nor dexapi");
            assertTrue(zip.getEntry("assets/h/systemui+.dex") != null, "systemui+.dex needs shared only");
            assertTrue(zip.getEntry("assets/h/ui+.dex") != null, "ui+.dex needs shared only");
            var entries = zip.entries();
            int checkedPartitions = 0;
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.startsWith("assets/h/") || !name.endsWith(".dex")) continue;
                checkedPartitions++;
                assertEquals(java.util.zip.ZipEntry.STORED, entry.getMethod(), name + " must be STORED");
                byte[] bytes;
                try (java.io.InputStream is = zip.getInputStream(entry)) {
                    bytes = is.readAllBytes();
                }
                String raw = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
                assertTrue(!raw.contains("io/github/libxposed") && !raw.contains("io.github.libxposed")
                        && !raw.contains("de/robv/android/xposed") && !raw.contains("de.robv.android.xposed"),
                        name + " must not reference Xposed/libxposed APIs");
            }
            assertTrue(checkedPartitions >= 10, "expected >= 10 partitioned DEX assets, got " + checkedPartitions);
        }
        Method scanMethod = DexHostLoader.class.getDeclaredMethod("scanStoredDexEntries", RandomAccessFile.class);
        scanMethod.setAccessible(true);
        try (RandomAccessFile raf = new RandomAccessFile(releaseApk.toFile(), "r")) {
            @SuppressWarnings("unchecked")
            Map<String, ?> index = (Map<String, ?>) scanMethod.invoke(null, raf);
            assertTrue(index.containsKey("dexapi"), "DexHostLoader indexed dexapi");
            assertTrue(index.containsKey("dex"), "DexHostLoader indexed dex");
            assertTrue(index.containsKey("systemui"), "DexHostLoader indexed systemui");
            assertTrue(index.containsKey("ui"), "DexHostLoader indexed ui");
            assertTrue(index.containsKey("framework"), "DexHostLoader indexed framework");
        }
    }
}
