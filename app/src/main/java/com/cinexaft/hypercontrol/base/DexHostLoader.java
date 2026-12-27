package com.cinexaft.hypercontrol.base;

import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dalvik.system.InMemoryDexClassLoader;

/** Maps uncompressed per-host DEX assets directly from the APK into read-only page cache. */
public final class DexHostLoader {
    private static final String TAG = "HyperControl.Loader";
    private static final String PREFIX = "assets/h/";
    private static final byte[] PREFIX_BYTES = PREFIX.getBytes(StandardCharsets.US_ASCII);
    private static final byte[] DEX_SUFFIX_BYTES = ".dex".getBytes(StandardCharsets.US_ASCII);
    private static final String SHARED = "shared";
    private static final String DEXAPI = "dexapi";
    private static final int FLAG_SHARED = 1;
    private static final int FLAG_DEXAPI = 2;
    private static final int FAST_TAIL_BYTES = 8192;
    private static final int MAX_TAIL_BYTES = 65557;
    private static final int EOCD_SIG = 0x06054b50;
    private static final int CEN_SIG = 0x02014b50;
    private static final int LOC_SIG = 0x04034b50;

    private static final Map<String, ClassLoader> LOADERS = new HashMap<>();
    private static volatile Map<String, EntryRange> index;
    private static volatile String cachedApkPath;
    private static volatile ClassLoader sharedLoader;
    private static volatile ClassLoader dexApiLoader;
    private static volatile ClassLoader combinedParentLoader;
    private static volatile ClassLoader uiLoader;

    private static final class EntryRange {
        final long locOffset;
        final long size;
        final int flags;
        volatile long dataOffset = -1L;

        EntryRange(long locOffset, long size, int flags) {
            this.locOffset = locOffset;
            this.size = size;
            this.flags = flags;
        }
    }

    private DexHostLoader() {}

    public static synchronized ClassLoader partition(String name) throws IOException {
        ClassLoader existing = LOADERS.get(name);
        if (existing != null) return existing;
        String apkPath = moduleApkPath(null);
        ClassLoader kernel = DexHostLoader.class.getClassLoader();
        if (apkPath == null) return kernel;
        try (RandomAccessFile raf = new RandomAccessFile(apkPath, "r")) {
            Map<String, EntryRange> entries = ensureIndex(raf, apkPath);
            EntryRange target = entries.get(name);
            if (target == null) {
                // Fallback when running an unpartitioned single-DEX debug build.
                LOADERS.put(name, kernel);
                return kernel;
            }
            FileChannel channel = raf.getChannel();
            ClassLoader parent = resolveParent(raf, channel, entries, target.flags, kernel);
            MappedByteBuffer buffer = mapEntry(raf, channel, target);
            ClassLoader created = new InMemoryDexClassLoader(buffer, parent);
            LOADERS.put(name, created);
            return created;
        }
    }

    /** Lazily loads UI DEX inside Settings without duplicating classes.dex or mapping base.vdex. */
    public static synchronized ClassLoader loadUi(ApplicationInfo moduleInfo, ClassLoader settingsLoader)
            throws IOException {
        ClassLoader existing = uiLoader;
        if (existing != null) return existing;
        String apkPath = moduleApkPath(moduleInfo);
        if (apkPath == null) throw new IOException("Module APK path unavailable");
        try (RandomAccessFile raf = new RandomAccessFile(apkPath, "r")) {
            Map<String, EntryRange> entries = ensureIndex(raf, apkPath);
            ClassLoader kernel = DexHostLoader.class.getClassLoader();
            EntryRange uiRange = entries.get("ui");
            if (uiRange == null) {
                // Unpartitioned debug build fallback.
                ClassLoader fallback = new dalvik.system.PathClassLoader(apkPath, settingsLoader);
                uiLoader = fallback;
                return fallback;
            }
            FileChannel channel = raf.getChannel();
            ClassLoader bridgeBase = (uiRange.flags & FLAG_DEXAPI) != 0
                    ? ensureDexApiParent(raf, channel, entries, kernel) : kernel;
            ClassLoader bridgeParent = new SettingsBridgeClassLoader(bridgeBase, settingsLoader);
            List<ByteBuffer> buffers = new ArrayList<>(2);
            if ((uiRange.flags & FLAG_SHARED) != 0) {
                EntryRange sharedRange = entries.get(SHARED);
                if (sharedRange != null) buffers.add(mapEntry(raf, channel, sharedRange));
            }
            buffers.add(mapEntry(raf, channel, uiRange));
            ClassLoader created = new InMemoryDexClassLoader(buffers.toArray(new ByteBuffer[0]), bridgeParent);
            uiLoader = created;
            return created;
        }
    }

    public static Class<?> loadClass(String partition, String className) throws Exception {
        return partition(partition).loadClass(className);
    }

    private static ClassLoader resolveParent(
            RandomAccessFile raf, FileChannel channel, Map<String, EntryRange> entries,
            int flags, ClassLoader kernel) throws IOException {
        boolean needShared = (flags & FLAG_SHARED) != 0;
        boolean needDexApi = (flags & FLAG_DEXAPI) != 0;
        if (!needShared && !needDexApi) return kernel;
        if (needShared && !needDexApi) return ensureSharedParent(raf, channel, entries, kernel);
        if (!needShared) return ensureDexApiParent(raf, channel, entries, kernel);
        if (combinedParentLoader != null) return combinedParentLoader;
        ClassLoader shared = ensureSharedParent(raf, channel, entries, kernel);
        ClassLoader dexApi = ensureDexApiParent(raf, channel, entries, kernel);
        if (shared == kernel) return dexApi;
        if (dexApi == kernel) return shared;
        ClassLoader combined = new CombinedParentClassLoader(shared, dexApi);
        combinedParentLoader = combined;
        return combined;
    }

    private static ClassLoader ensureSharedParent(
            RandomAccessFile raf, FileChannel channel, Map<String, EntryRange> entries,
            ClassLoader kernel) throws IOException {
        if (sharedLoader != null) return sharedLoader;
        ClassLoader created = mapParentPartition(raf, channel, entries.get(SHARED), kernel);
        sharedLoader = created;
        return created;
    }

    private static ClassLoader ensureDexApiParent(
            RandomAccessFile raf, FileChannel channel, Map<String, EntryRange> entries,
            ClassLoader kernel) throws IOException {
        if (dexApiLoader != null) return dexApiLoader;
        ClassLoader created = mapParentPartition(raf, channel, entries.get(DEXAPI), kernel);
        dexApiLoader = created;
        return created;
    }

    private static ClassLoader mapParentPartition(
            RandomAccessFile raf, FileChannel channel, EntryRange range, ClassLoader kernel) throws IOException {
        if (range == null) return kernel;
        return new InMemoryDexClassLoader(mapEntry(raf, channel, range), kernel);
    }

    private static String moduleApkPath(ApplicationInfo info) {
        if (info != null && info.sourceDir != null && !info.sourceDir.isEmpty()) return info.sourceDir;
        Entry mod = Entry.mod;
        if (mod != null) {
            ApplicationInfo modInfo = mod.getModuleApplicationInfo();
            if (modInfo != null && modInfo.sourceDir != null && !modInfo.sourceDir.isEmpty()) {
                return modInfo.sourceDir;
            }
        }
        return cachedApkPath;
    }

    private static Map<String, EntryRange> ensureIndex(RandomAccessFile raf, String apkPath) throws IOException {
        Map<String, EntryRange> existing = index;
        if (existing != null && apkPath.equals(cachedApkPath)) return existing;
        Map<String, EntryRange> parsed = scanStoredDexEntries(raf);
        cachedApkPath = apkPath;
        index = parsed;
        return parsed;
    }

    /** Resolves an entry's Local File Header once on first use and maps its uncompressed DEX bytes. */
    private static MappedByteBuffer mapEntry(RandomAccessFile raf, FileChannel channel, EntryRange entry)
            throws IOException {
        long dataOffset = entry.dataOffset;
        if (dataOffset < 0) {
            byte[] locHeader = new byte[30];
            raf.seek(entry.locOffset);
            raf.readFully(locHeader);
            if (le32(locHeader, 0) != LOC_SIG) {
                throw new IOException("Invalid ZIP local header at " + entry.locOffset);
            }
            dataOffset = entry.locOffset + 30L + le16(locHeader, 26) + le16(locHeader, 28);
            if (dataOffset + entry.size > raf.length()) {
                throw new IOException("Truncated DEX entry at " + dataOffset);
            }
            entry.dataOffset = dataOffset;
        }
        return channel.map(FileChannel.MapMode.READ_ONLY, dataOffset, entry.size);
    }

    /** Scans ZIP Central Directory in a single tail read without eager per-entry LFH seeks. */
    static Map<String, EntryRange> scanStoredDexEntries(RandomAccessFile raf) throws IOException {
        Map<String, EntryRange> map = new HashMap<>();
        try {
            long fileLen = raf.length();
            if (fileLen < 22) return map;
            int tailSize = (int) Math.min(fileLen, FAST_TAIL_BYTES);
            byte[] tail = new byte[tailSize];
            long tailStart = fileLen - tailSize;
            raf.seek(tailStart);
            raf.readFully(tail);
            int eocd = findEocd(tail, tailSize);
            if (eocd < 0 && fileLen > FAST_TAIL_BYTES) {
                tailSize = (int) Math.min(fileLen, MAX_TAIL_BYTES);
                tail = new byte[tailSize];
                tailStart = fileLen - tailSize;
                raf.seek(tailStart);
                raf.readFully(tail);
                eocd = findEocd(tail, tailSize);
            }
            if (eocd < 0) return map;
            int entryCount = le16(tail, eocd + 10);
            int cdSize = le32(tail, eocd + 12);
            long cdOffset = le32(tail, eocd + 16) & 0xffffffffL;
            if (cdSize <= 0 || cdOffset + cdSize > fileLen) return map;
            byte[] cd;
            int cdBase;
            if (cdOffset >= tailStart && cdOffset + cdSize <= fileLen) {
                cd = tail;
                cdBase = (int) (cdOffset - tailStart);
            } else {
                cd = new byte[cdSize];
                raf.seek(cdOffset);
                raf.readFully(cd);
                cdBase = 0;
            }
            int cdEnd = cdBase + cdSize;
            int cursor = cdBase;
            for (int idx = 0; idx < entryCount && cursor + 46 <= cdEnd; idx++) {
                if (le32(cd, cursor) != CEN_SIG) break;
                int method = le16(cd, cursor + 10);
                long size = le32(cd, cursor + 24) & 0xffffffffL;
                int nameLen = le16(cd, cursor + 28);
                int extraLen = le16(cd, cursor + 30);
                int commentLen = le16(cd, cursor + 32);
                long locOffset = le32(cd, cursor + 42) & 0xffffffffL;
                int nameOff = cursor + 46;
                if (method == 0 && size > 0 && nameLen > PREFIX_BYTES.length + DEX_SUFFIX_BYTES.length
                        && nameOff + nameLen <= cdEnd
                        && matchesBytes(cd, nameOff, PREFIX_BYTES)
                        && matchesBytes(cd, nameOff + nameLen - DEX_SUFFIX_BYTES.length, DEX_SUFFIX_BYTES)) {
                    int keyStart = nameOff + PREFIX_BYTES.length;
                    int keyLen = nameLen - PREFIX_BYTES.length - DEX_SUFFIX_BYTES.length;
                    int flags = 0;
                    byte tailByte = cd[keyStart + keyLen - 1];
                    if (tailByte == '+') {
                        flags = FLAG_SHARED;
                        keyLen--;
                    } else if (tailByte == '~') {
                        flags = FLAG_DEXAPI;
                        keyLen--;
                    } else if (tailByte == '*') {
                        flags = FLAG_SHARED | FLAG_DEXAPI;
                        keyLen--;
                    }
                    if (keyLen > 0) {
                        String key = new String(cd, keyStart, keyLen, StandardCharsets.UTF_8);
                        map.put(key, new EntryRange(locOffset, size, flags));
                    }
                }
                cursor += 46 + nameLen + extraLen + commentLen;
            }
        } catch (IOException error) {
            Log.w(TAG, "Failed to scan partitioned DEX index", error);
            throw error;
        }
        return map;
    }

    private static int findEocd(byte[] tail, int tailSize) {
        for (int pos = tailSize - 22; pos >= 0; pos--) {
            if (le32(tail, pos) == EOCD_SIG && pos + 22 + le16(tail, pos + 20) == tailSize) {
                return pos;
            }
        }
        return -1;
    }

    private static boolean matchesBytes(byte[] data, int offset, byte[] expected) {
        for (int idx = 0; idx < expected.length; idx++) {
            if (data[offset + idx] != expected[idx]) return false;
        }
        return true;
    }

    private static int le16(byte[] buf, int off) {
        return (buf[off] & 0xff) | ((buf[off + 1] & 0xff) << 8);
    }

    private static int le32(byte[] buf, int off) {
        return (buf[off] & 0xff)
                | ((buf[off + 1] & 0xff) << 8)
                | ((buf[off + 2] & 0xff) << 16)
                | ((buf[off + 3] & 0xff) << 24);
    }

    /** Delegates first to primary parent (and kernel/boot), then to secondary parent on miss. */
    private static final class CombinedParentClassLoader extends ClassLoader {
        private final ClassLoader secondary;

        CombinedParentClassLoader(ClassLoader primary, ClassLoader secondary) {
            super(primary);
            this.secondary = secondary;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            return secondary.loadClass(name);
        }
    }

    /** Delegates kernel classes to Entry's loader and Settings/AndroidX/MIUIX classes to Settings' loader. */
    private static final class SettingsBridgeClassLoader extends ClassLoader {
        private final ClassLoader kernelLoader;
        private final ClassLoader settingsLoader;

        SettingsBridgeClassLoader(ClassLoader kernelLoader, ClassLoader settingsLoader) {
            super(null);
            this.kernelLoader = kernelLoader;
            this.settingsLoader = settingsLoader;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (isHostUiPackage(name)) {
                return settingsLoader.loadClass(name);
            }
            return kernelLoader.loadClass(name);
        }

        private static boolean isHostUiPackage(String name) {
            return name.startsWith("com.android.settings.")
                    || name.startsWith("com.android.settingslib.")
                    || name.startsWith("androidx.")
                    || name.startsWith("miuix.")
                    || name.startsWith("miui.")
                    || name.startsWith("com.android.internal.");
        }
    }
}
