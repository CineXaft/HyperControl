import com.android.tools.r8.ByteDataView;
import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.DexIndexedConsumer;
import com.android.tools.r8.DiagnosticsHandler;
import com.android.tools.r8.ProgramResource;
import com.android.tools.r8.ProgramResourceProvider;
import com.android.tools.r8.R8;
import com.android.tools.r8.R8Command;
import com.android.tools.r8.origin.Origin;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Build-time multi-partition R8 compiler powered by SDK d8.jar's native R8 FeatureSplit API.
 * Compiles pure-Java base (classes.dex), optional Kotlin runtime (assets/h/shared.dex),
 * on-demand DEX cache/scanner API (assets/h/dexapi.dex), and per-host FeatureSplit partitions
 * (assets/h/<partition>[+|~|*].dex) in one whole-program R8 pass so cross-partition
 * horizontal lambda/class merging is mathematically impossible.
 */
public final class PartitionDex {
    private static final String ROOT = "root";
    private static final String SHARED = "shared";
    private static final String DEXAPI = "dexapi";
    private static final int MIN_API = 34;

    private static final class DexInfo {
        final byte[] bytes;
        final Set<String> defined;
        final Set<String> referenced;

        DexInfo(byte[] bytes) {
            this.bytes = bytes;
            this.defined = readDefinedTypes(bytes);
            this.referenced = readReferencedTypes(bytes);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && "--verify-zip".equals(args[0])) {
            verifyZip(Path.of(args[1]));
            return;
        }
        if (args.length != 4) {
            throw new IllegalArgumentException(
                    "Usage: PartitionDex <input.apk> <partition-inputs.txt> <mapping-out.txt> <output.apk>");
        }
        Path inputApk = Path.of(args[0]);
        Path inputsFile = Path.of(args[1]);
        Path mappingOut = Path.of(args[2]);
        Path outputApk = Path.of(args[3]);
        if (inputApk.equals(outputApk)) {
            throw new IllegalArgumentException("Input and output APK must differ");
        }

        List<Path> programDirs = new ArrayList<>();
        List<Path> programJars = new ArrayList<>();
        List<Path> libraryFiles = new ArrayList<>();
        List<Path> proguardFiles = new ArrayList<>();
        for (String raw : Files.readAllLines(inputsFile)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String kind = line.substring(0, eq);
            Path path = Path.of(line.substring(eq + 1));
            switch (kind) {
                case "PROGRAM_DIR" -> programDirs.add(path);
                case "PROGRAM_JAR" -> programJars.add(path);
                case "LIBRARY_JAR" -> libraryFiles.add(path);
                case "PROGUARD" -> proguardFiles.add(path);
                default -> throw new IllegalArgumentException("Unknown input directive: " + kind);
            }
        }

        Map<String, List<ProgramResource>> buckets = new TreeMap<>();
        Set<String> seenDescriptors = new HashSet<>();
        for (Path dir : programDirs) {
            collectDirClasses(dir, buckets, seenDescriptors);
        }
        for (Path jar : programJars) {
            collectJarClasses(jar, buckets, seenDescriptors);
        }
        if (!buckets.containsKey(ROOT) || buckets.get(ROOT).isEmpty()) {
            throw new IllegalStateException("No root classes found in program inputs");
        }

        Map<String, byte[]> compiled = Collections.synchronizedMap(new LinkedHashMap<>());
        R8Command.Builder cmd = R8Command.builder()
                .setMode(CompilationMode.RELEASE)
                .setMinApiLevel(MIN_API)
                .setProguardMapOutputPath(mappingOut)
                .addProguardConfigurationFiles(proguardFiles)
                .addProgramResourceProvider(provider(buckets.get(ROOT)))
                .setProgramConsumer(singleDexConsumer(ROOT, compiled));
        for (Path lib : libraryFiles) {
            cmd.addLibraryFiles(lib);
        }
        for (Map.Entry<String, List<ProgramResource>> entry : buckets.entrySet()) {
            String part = entry.getKey();
            if (ROOT.equals(part) || entry.getValue().isEmpty()) continue;
            List<ProgramResource> resources = entry.getValue();
            cmd.addFeatureSplit(fs -> fs
                    .addProgramResourceProvider(provider(resources))
                    .setProgramConsumer(singleDexConsumer(part, compiled))
                    .build());
        }

        ExecutorService pool = Executors.newFixedThreadPool(Math.max(2, Runtime.getRuntime().availableProcessors()));
        try {
            R8.run(cmd.build(), pool);
        } finally {
            pool.shutdown();
        }

        Map<String, DexInfo> infos = new TreeMap<>();
        Map<String, String> ownerOf = new HashMap<>();
        for (Map.Entry<String, byte[]> entry : compiled.entrySet()) {
            DexInfo info = new DexInfo(entry.getValue());
            infos.put(entry.getKey(), info);
            for (String desc : info.defined) {
                String prev = ownerOf.put(desc, entry.getKey());
                if (prev != null && !prev.equals(entry.getKey())) {
                    throw new IllegalStateException("Duplicate class " + desc + " in " + prev + " and " + entry.getKey());
                }
            }
        }

        DexInfo rootInfo = infos.get(ROOT);
        if (rootInfo == null) throw new IllegalStateException("R8 produced no root classes.dex");
        for (String ref : rootInfo.referenced) {
            String owner = ownerOf.get(ref);
            if (owner != null && !ROOT.equals(owner)) {
                throw new IllegalStateException("Root classes.dex references non-root type " + ref + " in " + owner);
            }
        }
        DexInfo sharedInfo = infos.get(SHARED);
        if (sharedInfo != null) {
            for (String ref : sharedInfo.referenced) {
                String owner = ownerOf.get(ref);
                if (owner != null && !ROOT.equals(owner) && !SHARED.equals(owner)) {
                    throw new IllegalStateException("shared.dex references feature type " + ref + " in " + owner);
                }
            }
        }
        DexInfo dexApiInfo = infos.get(DEXAPI);
        if (dexApiInfo != null) {
            for (String ref : dexApiInfo.referenced) {
                String owner = ownerOf.get(ref);
                if (owner != null && !ROOT.equals(owner) && !DEXAPI.equals(owner)) {
                    throw new IllegalStateException("dexapi.dex references non-root type " + ref + " in " + owner);
                }
            }
        }

        Map<String, byte[]> outputs = new LinkedHashMap<>();
        outputs.put("classes.dex", rootInfo.bytes);
        System.out.printf("Partition %-12s -> %-26s (%3d classes, %6d bytes)%n",
                ROOT, "classes.dex", rootInfo.defined.size(), rootInfo.bytes.length);

        if (sharedInfo != null) {
            outputs.put("assets/h/shared.dex", sharedInfo.bytes);
            System.out.printf("Partition %-12s -> %-26s (%3d classes, %6d bytes)%n",
                    SHARED, "assets/h/shared.dex", sharedInfo.defined.size(), sharedInfo.bytes.length);
        }
        if (dexApiInfo != null) {
            outputs.put("assets/h/dexapi.dex", dexApiInfo.bytes);
            System.out.printf("Partition %-12s -> %-26s (%3d classes, %6d bytes)%n",
                    DEXAPI, "assets/h/dexapi.dex", dexApiInfo.defined.size(), dexApiInfo.bytes.length);
        }

        for (Map.Entry<String, DexInfo> entry : infos.entrySet()) {
            String part = entry.getKey();
            if (!ROOT.equals(part)) {
                assertNoXposedApiLeak(part, entry.getValue());
            }
        }

        for (Map.Entry<String, DexInfo> entry : infos.entrySet()) {
            String part = entry.getKey();
            if (ROOT.equals(part) || SHARED.equals(part) || DEXAPI.equals(part)) continue;
            DexInfo info = entry.getValue();
            boolean usesShared = false;
            boolean usesDexApi = false;
            for (String ref : info.referenced) {
                String owner = ownerOf.get(ref);
                if (owner == null || ROOT.equals(owner) || part.equals(owner)) continue;
                if (SHARED.equals(owner)) {
                    usesShared = true;
                } else if (DEXAPI.equals(owner)) {
                    usesDexApi = true;
                } else {
                    throw new IllegalStateException(
                            "Cross-partition reference from " + part + " to " + owner + " (" + ref + ")");
                }
            }
            String suffix = (usesShared && usesDexApi) ? "*" : (usesShared ? "+" : (usesDexApi ? "~" : ""));
            String assetName = "assets/h/" + part + suffix + ".dex";
            outputs.put(assetName, info.bytes);
            System.out.printf("Partition %-12s -> %-26s (%3d classes, %6d bytes, shared=%s, dexapi=%s)%n",
                    part, assetName, info.defined.size(), info.bytes.length, usesShared, usesDexApi);
        }

        repackApk(inputApk, outputApk, outputs);
    }

    private static void collectDirClasses(Path rootDir, Map<String, List<ProgramResource>> buckets,
                                          Set<String> seen) throws IOException {
        if (!Files.isDirectory(rootDir)) return;
        try (Stream<Path> stream = Files.walk(rootDir)) {
            for (Path file : stream.filter(Files::isRegularFile).toList()) {
                String rel = rootDir.relativize(file).toString().replace('\\', '/');
                addClassResource(rel, Files.readAllBytes(file), buckets, seen);
            }
        }
    }

    private static void collectJarClasses(Path jarFile, Map<String, List<ProgramResource>> buckets,
                                          Set<String> seen) throws IOException {
        if (!Files.isRegularFile(jarFile)) return;
        try (ZipFile zip = new ZipFile(jarFile.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if (!name.endsWith(".class")) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    addClassResource(name, in.readAllBytes(), buckets, seen);
                }
            }
        }
    }

    private static void addClassResource(String entryPath, byte[] bytes,
                                         Map<String, List<ProgramResource>> buckets, Set<String> seen) {
        if (!entryPath.endsWith(".class") || entryPath.startsWith("META-INF/") || entryPath.endsWith("module-info.class")) {
            return;
        }
        String internal = entryPath.substring(0, entryPath.length() - ".class".length());
        String descriptor = "L" + internal + ";";
        if (!seen.add(descriptor)) return;
        String part = classify(internal);
        ProgramResource res = ProgramResource.fromBytes(
                Origin.unknown(), ProgramResource.Kind.CF, bytes, Collections.singleton(descriptor));
        buckets.computeIfAbsent(part, k -> new ArrayList<>()).add(res);
    }

    private static String classify(String internal) {
        if (internal.startsWith("com/cinexaft/hypercontrol/base/FastDexScanner")) return "dex";
        if (internal.startsWith("com/cinexaft/hypercontrol/base/DexCache")
                || internal.startsWith("com/cinexaft/hypercontrol/base/DexScanner")) {
            return DEXAPI;
        }
        if (internal.startsWith("com/cinexaft/hypercontrol/base/")) return ROOT;
        if (internal.startsWith("com/cinexaft/hypercontrol/provider/")) return ROOT;
        if (internal.equals("com/cinexaft/hypercontrol/R")
                || internal.startsWith("com/cinexaft/hypercontrol/R$")) return ROOT;
        if (internal.equals("com/cinexaft/hypercontrol/hook/mishare/ApkViewerActivity")
                || internal.startsWith("com/cinexaft/hypercontrol/hook/mishare/ApkViewerActivity$")) return ROOT;
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/systemframework/PasskeyScannerHooks")) return "scanner";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/systemframework/")) return "framework";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/settings/")) return "settings";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/mishare/")) return "mishare";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/xms/")) return "xms";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/systemui/")) return "systemui";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/home/")) return "home";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/power/")) return "power";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/html/")) return "html";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/downloads/")) return "downloads";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/security/")) return "security";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/securitycenter/")) return "security";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/wechat/")) return "wechat";
        if (internal.startsWith("com/cinexaft/hypercontrol/hook/camera/")) return "camera";
        if (internal.startsWith("com/cinexaft/hypercontrol/ui/")) return "ui";
        if (internal.startsWith("kotlin/") || internal.startsWith("kotlinx/")
                || internal.startsWith("org/jetbrains/") || internal.startsWith("org/intellij/")) {
            return SHARED;
        }
        throw new IllegalStateException("Unmapped program class: " + internal);
    }

    private static ProgramResourceProvider provider(List<ProgramResource> resources) {
        return new ProgramResourceProvider() {
            @Override
            public Collection<ProgramResource> getProgramResources() {
                return resources;
            }
        };
    }

    private static DexIndexedConsumer singleDexConsumer(String name, Map<String, byte[]> out) {
        return new DexIndexedConsumer() {
            @Override
            public void accept(int fileIndex, ByteDataView data, Set<String> descriptors, DiagnosticsHandler handler) {
                if (fileIndex != 0) throw new IllegalStateException("DEX overflow in partition " + name);
                out.put(name, data.copyByteData());
            }

            @Override
            public void finished(DiagnosticsHandler handler) {}
        };
    }

    private static Set<String> readDefinedTypes(byte[] dexBytes) {
        ByteBuffer buf = ByteBuffer.wrap(dexBytes).order(ByteOrder.LITTLE_ENDIAN);
        int stringIdsSize = buf.getInt(0x38);
        int stringIdsOff = buf.getInt(0x3c);
        int typeIdsSize = buf.getInt(0x40);
        int typeIdsOff = buf.getInt(0x44);
        int classDefsSize = buf.getInt(0x60);
        int classDefsOff = buf.getInt(0x64);
        Set<String> defs = new HashSet<>(classDefsSize * 2);
        for (int i = 0; i < classDefsSize; i++) {
            int typeIdx = buf.getInt(classDefsOff + i * 32);
            if (typeIdx < 0 || typeIdx >= typeIdsSize) continue;
            int strIdx = buf.getInt(typeIdsOff + typeIdx * 4);
            if (strIdx < 0 || strIdx >= stringIdsSize) continue;
            defs.add(readMutf8String(buf, buf.getInt(stringIdsOff + strIdx * 4)));
        }
        return defs;
    }

    /** Reads all type descriptors from DEX type_ids table (stripping array '[' prefixes). */
    private static Set<String> readReferencedTypes(byte[] dexBytes) {
        ByteBuffer buf = ByteBuffer.wrap(dexBytes).order(ByteOrder.LITTLE_ENDIAN);
        int stringIdsSize = buf.getInt(0x38);
        int stringIdsOff = buf.getInt(0x3c);
        int typeIdsSize = buf.getInt(0x40);
        int typeIdsOff = buf.getInt(0x44);
        Set<String> refs = new HashSet<>(typeIdsSize * 2);
        for (int i = 0; i < typeIdsSize; i++) {
            int strIdx = buf.getInt(typeIdsOff + i * 4);
            if (strIdx < 0 || strIdx >= stringIdsSize) continue;
            String desc = readMutf8String(buf, buf.getInt(stringIdsOff + strIdx * 4));
            int pos = 0;
            while (pos < desc.length() && desc.charAt(pos) == '[') pos++;
            if (pos < desc.length() && desc.charAt(pos) == 'L') {
                refs.add(pos == 0 ? desc : desc.substring(pos));
            }
        }
        return refs;
    }

    /** Enforces that no dynamically loaded assets/h/*.dex partition references Xposed/libxposed APIs. */
    private static void assertNoXposedApiLeak(String partition, DexInfo info) {
        for (String ref : info.referenced) {
            if (ref.startsWith("Lio/github/libxposed/") || ref.startsWith("Lde/robv/android/xposed/")) {
                throw new IllegalStateException(
                        "Partition " + partition + " leaks Xposed API type descriptor: " + ref);
            }
        }
        ByteBuffer buf = ByteBuffer.wrap(info.bytes).order(ByteOrder.LITTLE_ENDIAN);
        int stringIdsSize = buf.getInt(0x38);
        int stringIdsOff = buf.getInt(0x3c);
        for (int i = 0; i < stringIdsSize; i++) {
            String s = readMutf8String(buf, buf.getInt(stringIdsOff + i * 4));
            if (s.contains("io/github/libxposed/") || s.contains("io.github.libxposed.")
                    || s.contains("de/robv/android/xposed/") || s.contains("de.robv.android.xposed.")) {
                throw new IllegalStateException(
                        "Partition " + partition + " leaks Xposed API string: " + s);
            }
        }
    }

    private static String readMutf8String(ByteBuffer buf, int off) {
        int pos = off;
        int utf16Len = 0;
        int shift = 0;
        while (true) {
            int b = buf.get(pos++) & 0xff;
            utf16Len |= (b & 0x7f) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        char[] out = new char[utf16Len];
        int idx = 0;
        while (idx < utf16Len) {
            int a = buf.get(pos++) & 0xff;
            if (a == 0) break;
            if (a < 0x80) {
                out[idx++] = (char) a;
            } else if ((a & 0xe0) == 0xc0) {
                int b = buf.get(pos++) & 0xff;
                out[idx++] = (char) (((a & 0x1f) << 6) | (b & 0x3f));
            } else {
                int b = buf.get(pos++) & 0xff;
                int c = buf.get(pos++) & 0xff;
                out[idx++] = (char) (((a & 0x0f) << 12) | ((b & 0x3f) << 6) | (c & 0x3f));
            }
        }
        return new String(out, 0, idx);
    }

    private static void repackApk(Path inputApk, Path outputApk, Map<String, byte[]> dexOutputs) throws IOException {
        Files.createDirectories(outputApk.getParent());
        Files.deleteIfExists(outputApk);
        try (ZipFile inZip = new ZipFile(inputApk.toFile());
             ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(outputApk))) {
            out.setLevel(Deflater.BEST_COMPRESSION);
            Enumeration<? extends ZipEntry> entries = inZip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry src = entries.nextElement();
                String name = src.getName();
                if (name.equals("classes.dex") || name.matches("classes[0-9]+\\.dex")) continue;
                if (name.startsWith("assets/h/") && name.endsWith(".dex")) continue;
                byte[] bytes;
                try (InputStream is = inZip.getInputStream(src)) {
                    bytes = is.readAllBytes();
                }
                writeEntry(out, name, bytes, src.getMethod());
            }
            for (Map.Entry<String, byte[]> entry : dexOutputs.entrySet()) {
                String name = entry.getKey();
                writeEntry(out, name, entry.getValue(), "classes.dex".equals(name) ? ZipEntry.DEFLATED : ZipEntry.STORED);
            }
        }
    }

    private static void writeEntry(ZipOutputStream out, String name, byte[] bytes, int method) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(method);
        entry.setSize(bytes.length);
        entry.setCompressedSize(method == ZipEntry.STORED ? bytes.length : deflatedSize(bytes));
        CRC32 crc = new CRC32();
        crc.update(bytes);
        entry.setCrc(crc.getValue());
        entry.setTime(0L);
        out.putNextEntry(entry);
        out.write(bytes);
        out.closeEntry();
    }

    private static long deflatedSize(byte[] bytes) throws IOException {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try (var stream = new DeflaterOutputStream(OutputStream.nullOutputStream(), deflater)) {
            stream.write(bytes);
            stream.finish();
            return deflater.getBytesWritten();
        } finally {
            deflater.end();
        }
    }

    private static void verifyZip(Path apk) throws IOException {
        try (var directory = new ZipFile(apk.toFile());
             var stream = new ZipInputStream(Files.newInputStream(apk))) {
            Set<String> names = new HashSet<>();
            for (ZipEntry entry; (entry = stream.getNextEntry()) != null; ) {
                String name = entry.getName();
                ZipEntry indexed = directory.getEntry(name);
                long size = stream.transferTo(OutputStream.nullOutputStream());
                if (indexed == null || !names.add(name) || size != indexed.getSize()
                        || indexed.getCrc() != entry.getCrc() || indexed.getMethod() != entry.getMethod()
                        || indexed.getCompressedSize() != entry.getCompressedSize()) {
                    throw new IOException("Inconsistent ZIP entry: " + name);
                }
            }
            if (names.size() != directory.size() || !names.contains("classes.dex")) {
                throw new IOException("Incomplete APK local entries");
            }
        }
    }
}
