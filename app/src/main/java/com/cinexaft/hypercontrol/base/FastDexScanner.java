package com.cinexaft.hypercontrol.base;

import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.Inflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Pure-Java zero-native DEX indexer and bytecode matcher; lives in assets/h/dex~.dex and loads only on cache miss. */
public final class FastDexScanner implements DexScanner {
    private static final String TAG = "HyperControl.Dex";
    private static final int DEX_MAGIC = 0x0a786564; // "dex\n" little-endian
    private static final int EOCD_SIG = 0x06054b50;
    private static final int CEN_SIG = 0x02014b50;
    private static final int LOC_SIG = 0x04034b50;
    private static final int FAST_TAIL_BYTES = 8192;
    private static final int MAX_TAIL_BYTES = 65557;

    private static final String[] SYSTEM_PREFIXES = {
            "Landroid/", "Landroidx/", "Ljava/", "Ljavax/", "Lkotlin/", "Lkotlinx/", "Ldalvik/", "Llibcore/"
    };

    /** Instruction width in 16-bit code units for every Dalvik opcode 0x00..0xFF. */
    private static final byte[] OP_WIDTH = new byte[256];
    static {
        Arrays.fill(OP_WIDTH, (byte) 1);
        int[] w2 = {
                0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c, 0x1f, 0x20, 0x22, 0x23, 0x29,
                0x2d, 0x2e, 0x2f, 0x30, 0x31, 0x32, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3a, 0x3b, 0x3c, 0x3d,
                0x44, 0x45, 0x46, 0x47, 0x48, 0x49, 0x4a, 0x4b, 0x4c, 0x4d, 0x4e, 0x4f, 0x50, 0x51,
                0x52, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5a, 0x5b, 0x5c, 0x5d, 0x5e, 0x5f,
                0x60, 0x61, 0x62, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6a, 0x6b, 0x6c, 0x6d,
                0x90, 0x91, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9a, 0x9b, 0x9c, 0x9d, 0x9e, 0x9f,
                0xa0, 0xa1, 0xa2, 0xa3, 0xa4, 0xa5, 0xa6, 0xa7, 0xa8, 0xa9, 0xaa, 0xab, 0xac, 0xad, 0xae, 0xaf,
                0xd0, 0xd1, 0xd2, 0xd3, 0xd4, 0xd5, 0xd6, 0xd7,
                0xd8, 0xd9, 0xda, 0xdb, 0xdc, 0xdd, 0xde, 0xdf, 0xe0, 0xe1, 0xe2,
                0xfe, 0xff
        };
        for (int op : w2) OP_WIDTH[op] = 2;
        int[] w3 = {
                0x03, 0x06, 0x09, 0x14, 0x17, 0x1b, 0x24, 0x25, 0x26, 0x2a, 0x2b, 0x2c,
                0x6e, 0x6f, 0x70, 0x71, 0x72, 0x74, 0x75, 0x76, 0x77, 0x78, 0xfc, 0xfd
        };
        for (int op : w3) OP_WIDTH[op] = 3;
        OP_WIDTH[0xfa] = 4;
        OP_WIDTH[0xfb] = 4;
        OP_WIDTH[0x18] = 5;
    }

    private final List<DexUnit> units;

    private FastDexScanner(List<DexUnit> units) {
        this.units = units;
    }

    public static DexScanner open(ApplicationInfo info, ClassLoader loader, boolean apkOnly) {
        LinkedHashSet<File> files = new LinkedHashSet<>();
        if (info != null) {
            if (info.sourceDir != null) addReadable(files, new File(info.sourceDir));
            if (info.splitSourceDirs != null) {
                for (String split : info.splitSourceDirs) {
                    if (split != null) addReadable(files, new File(split));
                }
            }
        }
        if (!apkOnly && loader != null) {
            collectLoaderFiles(loader, files);
        }
        return openFiles(new ArrayList<>(files));
    }

    public static DexScanner openFiles(List<File> files) {
        List<DexUnit> loaded = new ArrayList<>();
        for (File file : files) {
            loadContainer(file, loaded);
        }
        return new FastDexScanner(loaded);
    }

    private static void addReadable(Set<File> out, File file) {
        if (file != null && file.isFile() && file.canRead()) out.add(file);
    }

    private static void collectLoaderFiles(ClassLoader loader, Set<File> out) {
        for (ClassLoader cl = loader; cl != null; cl = cl.getParent()) {
            try {
                Field pathListField = findField(cl.getClass(), "pathList");
                if (pathListField == null) continue;
                Object pathList = pathListField.get(cl);
                if (pathList == null) continue;
                Field elementsField = findField(pathList.getClass(), "dexElements");
                if (elementsField == null) continue;
                Object[] elements = (Object[]) elementsField.get(pathList);
                if (elements == null) continue;
                for (Object elem : elements) {
                    if (elem == null) continue;
                    Field pathField = findField(elem.getClass(), "path");
                    if (pathField != null && pathField.get(elem) instanceof File f) addReadable(out, f);
                    Field dexField = findField(elem.getClass(), "dexFile");
                    if (dexField != null) {
                        Object dexFile = dexField.get(elem);
                        if (dexFile != null) {
                            Field nameField = findField(dexFile.getClass(), "mFileName");
                            if (nameField != null && nameField.get(dexFile) instanceof String p) {
                                addReadable(out, new File(p));
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Skip non-BaseDexClassLoader or restricted loaders cleanly.
            }
        }
    }

    private static Field findField(Class<?> cls, String name) {
        for (Class<?> cur = cls; cur != null; cur = cur.getSuperclass()) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        return null;
    }

    private static void loadContainer(File file, List<DexUnit> out) {
        String name = file.getName();
        if (name.endsWith(".dex")) {
            try (RandomAccessFile raf = new RandomAccessFile(file, "r");
                 FileChannel ch = raf.getChannel()) {
                DexUnit unit = DexUnit.parse(ch.map(FileChannel.MapMode.READ_ONLY, 0, file.length()));
                if (unit != null) out.add(unit);
            } catch (Throwable ignored) {}
            return;
        }
        if (!loadApkFast(file, out)) {
            loadContainerViaZipFile(file, out);
        }
    }

    /**
     * Single-FD APK loader: scans the Central Directory once without allocating entry Strings,
     * maps STORED classes*.dex via the same FileChannel, and directly inflates DEFLATED entries
     * from the same FD without opening ZipFile. Returns false to fall back to ZipFile on ZIP64.
     */
    private static boolean loadApkFast(File file, List<DexUnit> out) {
        int startSize = out.size();
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long fileLen = raf.length();
            if (fileLen < 22) return false;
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
            if (eocd < 0) return false;
            int count = le16(tail, eocd + 10);
            int cdSize = le32(tail, eocd + 12);
            long cdOffset = le32(tail, eocd + 16) & 0xffffffffL;
            if (count == 0xffff || cdSize <= 0 || cdOffset == 0xffffffffL || cdOffset + cdSize > fileLen) {
                return false;
            }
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
            long[] dexLocOffsets = new long[16];
            long[] dexCompSizes = new long[16];
            long[] dexSizes = new long[16];
            int[] dexMethods = new int[16];
            int dexCount = 0;
            int cursor = cdBase;
            for (int idx = 0; idx < count && cursor + 46 <= cdEnd; idx++) {
                if (le32(cd, cursor) != CEN_SIG) return false;
                int method = le16(cd, cursor + 10);
                long compSize = le32(cd, cursor + 20) & 0xffffffffL;
                long size = le32(cd, cursor + 24) & 0xffffffffL;
                int nameLen = le16(cd, cursor + 28);
                int extraLen = le16(cd, cursor + 30);
                int commentLen = le16(cd, cursor + 32);
                long locOffset = le32(cd, cursor + 42) & 0xffffffffL;
                int nameOff = cursor + 46;
                if (size > 112 && nameOff + nameLen <= cdEnd && isDexEntryBytes(cd, nameOff, nameLen)) {
                    if (method != 0 && method != 8) return false;
                    if (method == 8 && (compSize == 0 || size > 64L * 1024 * 1024)) return false;
                    if (dexCount == dexLocOffsets.length) {
                        int nextCap = dexCount * 2;
                        dexLocOffsets = Arrays.copyOf(dexLocOffsets, nextCap);
                        dexCompSizes = Arrays.copyOf(dexCompSizes, nextCap);
                        dexSizes = Arrays.copyOf(dexSizes, nextCap);
                        dexMethods = Arrays.copyOf(dexMethods, nextCap);
                    }
                    dexLocOffsets[dexCount] = locOffset;
                    dexCompSizes[dexCount] = compSize;
                    dexSizes[dexCount] = size;
                    dexMethods[dexCount] = method;
                    dexCount++;
                }
                cursor += 46 + nameLen + extraLen + commentLen;
            }
            if (dexCount > 0) {
                FileChannel channel = raf.getChannel();
                byte[] locHeader = new byte[30];
                Inflater inflater = null;
                try {
                    for (int idx = 0; idx < dexCount; idx++) {
                        long locOffset = dexLocOffsets[idx];
                        long size = dexSizes[idx];
                        int method = dexMethods[idx];
                        raf.seek(locOffset);
                        raf.readFully(locHeader);
                        if (le32(locHeader, 0) != LOC_SIG) {
                            out.subList(startSize, out.size()).clear();
                            return false;
                        }
                        long dataOffset = locOffset + 30L + le16(locHeader, 26) + le16(locHeader, 28);
                        if (method == 0) {
                            if (dataOffset + size > fileLen) {
                                out.subList(startSize, out.size()).clear();
                                return false;
                            }
                            DexUnit unit = DexUnit.parse(channel.map(FileChannel.MapMode.READ_ONLY, dataOffset, size));
                            if (unit != null) out.add(unit);
                        } else {
                            long compSize = dexCompSizes[idx];
                            if (dataOffset + compSize > fileLen) {
                                out.subList(startSize, out.size()).clear();
                                return false;
                            }
                            if (inflater == null) inflater = new Inflater(true);
                            else inflater.reset();
                            byte[] raw = inflateEntry(raf, dataOffset, (int) compSize, (int) size, inflater);
                            if (raw == null) {
                                out.subList(startSize, out.size()).clear();
                                return false;
                            }
                            DexUnit unit = DexUnit.parse(ByteBuffer.wrap(raw));
                            if (unit != null) out.add(unit);
                        }
                    }
                } finally {
                    if (inflater != null) inflater.end();
                }
            }
        } catch (Throwable error) {
            out.subList(startSize, out.size()).clear();
            Log.w(TAG, "Fast APK container read fell back to ZipFile: " + file, error);
            return false;
        }
        return true;
    }

    private static byte[] inflateEntry(
            RandomAccessFile raf, long dataOffset, int compSize, int uncompSize, Inflater inflater)
            throws Exception {
        byte[] comp = new byte[compSize];
        raf.seek(dataOffset);
        raf.readFully(comp);
        inflater.setInput(comp);
        byte[] out = new byte[uncompSize];
        int pos = 0;
        while (pos < uncompSize && !inflater.finished()) {
            int produced = inflater.inflate(out, pos, uncompSize - pos);
            if (produced == 0 && (inflater.needsInput() || inflater.needsDictionary())) break;
            pos += produced;
        }
        return pos == uncompSize ? out : null;
    }

    private static void loadContainerViaZipFile(File file, List<DexUnit> out) {
        try (ZipFile zip = new ZipFile(file)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String entryName = entry.getName();
                if (!isDexEntry(entryName) || entry.isDirectory() || entry.getSize() <= 112) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    byte[] bytes = readAll(in, (int) entry.getSize());
                    DexUnit unit = DexUnit.parse(ByteBuffer.wrap(bytes));
                    if (unit != null) out.add(unit);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable error) {
            Log.w(TAG, "Cannot read container: " + file, error);
        }
    }

    private static boolean isDexEntry(String name) {
        return name.startsWith("classes") && name.endsWith(".dex") && name.indexOf('/') < 0;
    }

    private static boolean isDexEntryBytes(byte[] data, int offset, int length) {
        if (length < 11) return false;
        if (data[offset] != 'c' || data[offset + 1] != 'l' || data[offset + 2] != 'a'
                || data[offset + 3] != 's' || data[offset + 4] != 's'
                || data[offset + 5] != 'e' || data[offset + 6] != 's') {
            return false;
        }
        int suffixOff = offset + length - 4;
        if (data[suffixOff] != '.' || data[suffixOff + 1] != 'd'
                || data[suffixOff + 2] != 'e' || data[suffixOff + 3] != 'x') {
            return false;
        }
        for (int idx = offset + 7; idx < suffixOff; idx++) {
            if (data[idx] == '/') return false;
        }
        return true;
    }

    private static int findEocd(byte[] tail, int tailSize) {
        for (int pos = tailSize - 22; pos >= 0; pos--) {
            if (le32(tail, pos) == EOCD_SIG && pos + 22 + le16(tail, pos + 20) == tailSize) {
                return pos;
            }
        }
        return -1;
    }

    private static byte[] readAll(InputStream in, int expectedSize) throws IOException {
        if (expectedSize > 0 && expectedSize < 64 * 1024 * 1024) {
            byte[] buf = new byte[expectedSize];
            int off = 0;
            while (off < expectedSize) {
                int n = in.read(buf, off, expectedSize - off);
                if (n <= 0) break;
                off += n;
            }
            return off == expectedSize ? buf : Arrays.copyOf(buf, off);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
        byte[] tmp = new byte[16384];
        for (int n; (n = in.read(tmp)) > 0; ) out.write(tmp, 0, n);
        return out.toByteArray();
    }

    private static int le16(byte[] b, int o) { return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8); }
    private static int le32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8) | ((b[o + 2] & 0xff) << 16) | ((b[o + 3] & 0xff) << 24);
    }

    @Override
    public List<MethodSpec> findMethods(MethodQuery query) {
        List<MethodSpec> results = new ArrayList<>();
        for (DexUnit dex : units) {
            dex.findMethods(query, results);
        }
        return results;
    }

    @Override
    public List<String> findClassesUsingString(String literal) {
        LinkedHashSet<String> classes = new LinkedHashSet<>();
        for (DexUnit dex : units) {
            dex.findClassesUsingString(literal, classes);
        }
        return new ArrayList<>(classes);
    }

    @Override
    public List<MethodSpec> classMethods(String classDescriptor) {
        List<MethodSpec> results = new ArrayList<>();
        for (DexUnit dex : units) {
            dex.classMethods(classDescriptor, results);
        }
        return results;
    }

    @Override
    public List<FieldSpec> findUsedFields(MethodSpec method) {
        LinkedHashSet<FieldSpec> results = new LinkedHashSet<>();
        for (DexUnit dex : units) {
            if (dex.findUsedFields(method, results)) break;
        }
        return new ArrayList<>(results);
    }

    @Override
    public List<MethodSpec> findCallers(MethodSpec target, String optionalRequiredString) {
        List<MethodSpec> results = new ArrayList<>();
        for (DexUnit dex : units) {
            dex.findCallers(target, optionalRequiredString, results);
        }
        return results;
    }

    @Override
    public void close() {
        units.clear();
    }

    private static final class DexUnit {
        private final ByteBuffer buf;
        private final int stringIdsSize, stringIdsOff;
        private final int typeIdsSize, typeIdsOff;
        private final int protoIdsSize, protoIdsOff;
        private final int fieldIdsSize, fieldIdsOff;
        private final int methodIdsSize, methodIdsOff;
        private final int classDefsSize, classDefsOff;
        private int[] systemTypeRanges;

        private DexUnit(ByteBuffer buf) {
            this.buf = buf;
            this.stringIdsSize = buf.getInt(0x38);
            this.stringIdsOff = buf.getInt(0x3c);
            this.typeIdsSize = buf.getInt(0x40);
            this.typeIdsOff = buf.getInt(0x44);
            this.protoIdsSize = buf.getInt(0x48);
            this.protoIdsOff = buf.getInt(0x4c);
            this.fieldIdsSize = buf.getInt(0x50);
            this.fieldIdsOff = buf.getInt(0x54);
            this.methodIdsSize = buf.getInt(0x58);
            this.methodIdsOff = buf.getInt(0x5c);
            this.classDefsSize = buf.getInt(0x60);
            this.classDefsOff = buf.getInt(0x64);
        }

        static DexUnit parse(ByteBuffer raw) {
            if (raw == null || raw.capacity() < 112) return null;
            ByteBuffer b = raw.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            if (b.getInt(0) != DEX_MAGIC) return null;
            return new DexUnit(b);
        }

        private int u16(int off) { return buf.getShort(off) & 0xffff; }
        private int s32(int off) { return buf.getInt(off); }

        private int readUleb128(int[] cursor) {
            int pos = cursor[0];
            int result = 0;
            int shift = 0;
            while (true) {
                int b = buf.get(pos++) & 0xff;
                result |= (b & 0x7f) << shift;
                if ((b & 0x80) == 0) break;
                shift += 7;
            }
            cursor[0] = pos;
            return result;
        }

        private String stringAt(int idx) {
            if (idx < 0 || idx >= stringIdsSize) return "";
            int pos = s32(stringIdsOff + idx * 4);
            int utf16Len = 0;
            int shift = 0;
            while (true) {
                int byteVal = buf.get(pos++) & 0xff;
                utf16Len |= (byteVal & 0x7f) << shift;
                if ((byteVal & 0x80) == 0) break;
                shift += 7;
            }
            char[] chars = new char[utf16Len];
            int out = 0;
            while (out < utf16Len) {
                int a = buf.get(pos++) & 0xff;
                if (a == 0) break;
                if (a < 0x80) {
                    chars[out++] = (char) a;
                } else if ((a & 0xe0) == 0xc0) {
                    int b = buf.get(pos++) & 0xff;
                    chars[out++] = (char) (((a & 0x1f) << 6) | (b & 0x3f));
                } else {
                    int b = buf.get(pos++) & 0xff;
                    int c = buf.get(pos++) & 0xff;
                    chars[out++] = (char) (((a & 0x0f) << 12) | ((b & 0x3f) << 6) | (c & 0x3f));
                }
            }
            return new String(chars, 0, out);
        }

        /** Compares DEX MUTF-8 string at idx against target in UTF-16 order without heap allocations. */
        private int compareStringAt(int idx, String target) {
            int pos = s32(stringIdsOff + idx * 4);
            int utf16Len = 0;
            int shift = 0;
            while (true) {
                int byteVal = buf.get(pos++) & 0xff;
                utf16Len |= (byteVal & 0x7f) << shift;
                if ((byteVal & 0x80) == 0) break;
                shift += 7;
            }
            int targetLen = target.length();
            int limit = Math.min(utf16Len, targetLen);
            int out = 0;
            while (out < limit) {
                int first = buf.get(pos++) & 0xff;
                if (first == 0) return out - targetLen;
                char decoded;
                if (first < 0x80) {
                    decoded = (char) first;
                } else if ((first & 0xe0) == 0xc0) {
                    int second = buf.get(pos++) & 0xff;
                    decoded = (char) (((first & 0x1f) << 6) | (second & 0x3f));
                } else {
                    int second = buf.get(pos++) & 0xff;
                    int third = buf.get(pos++) & 0xff;
                    decoded = (char) (((first & 0x0f) << 12) | ((second & 0x3f) << 6) | (third & 0x3f));
                }
                char expected = target.charAt(out);
                if (decoded != expected) return decoded - expected;
                out++;
            }
            return utf16Len - targetLen;
        }

        private int binarySearchString(String target) {
            int lo = 0, hi = stringIdsSize - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int cmp = compareStringAt(mid, target);
                if (cmp < 0) lo = mid + 1;
                else if (cmp > 0) hi = mid - 1;
                else return mid;
            }
            return -1;
        }

        private int lowerBoundString(String target) {
            int lo = 0, hi = stringIdsSize;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (compareStringAt(mid, target) < 0) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }

        private String typeAt(int typeIdx) {
            if (typeIdx < 0 || typeIdx >= typeIdsSize) return "";
            return stringAt(s32(typeIdsOff + typeIdx * 4));
        }

        private int lowerBoundType(int minStrIdx) {
            int lo = 0, hi = typeIdsSize;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (s32(typeIdsOff + mid * 4) < minStrIdx) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }

        /** Maps a type descriptor prefix to its exact contiguous [minType, maxType) range in type_ids. */
        private long typePrefixRange(String prefix) {
            int len = prefix.length();
            if (len == 0) return typeIdsSize & 0xffffffffL;
            int minStr = lowerBoundString(prefix);
            if (minStr >= stringIdsSize) return 0L;
            char last = prefix.charAt(len - 1);
            int maxStr;
            if (last < Character.MAX_VALUE) {
                String upper = prefix.substring(0, len - 1) + (char) (last + 1);
                maxStr = lowerBoundString(upper);
            } else {
                maxStr = stringIdsSize;
            }
            if (minStr >= maxStr) return 0L;
            int minType = lowerBoundType(minStr);
            int maxType = lowerBoundType(maxStr);
            if (minType >= maxType) return 0L;
            return ((long) minType << 32) | (maxType & 0xffffffffL);
        }

        private int binarySearchType(int descriptorStrIdx) {
            if (descriptorStrIdx < 0) return -1;
            int lo = 0, hi = typeIdsSize - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int cur = s32(typeIdsOff + mid * 4);
                if (cur < descriptorStrIdx) lo = mid + 1;
                else if (cur > descriptorStrIdx) hi = mid - 1;
                else return mid;
            }
            return -1;
        }

        private int typeIndex(String descriptor) {
            return binarySearchType(binarySearchString(descriptor));
        }

        private String protoShorty(int protoIdx) {
            return stringAt(s32(protoIdsOff + protoIdx * 12));
        }

        private int protoReturnTypeIdx(int protoIdx) {
            return s32(protoIdsOff + protoIdx * 12 + 4);
        }

        private int protoParamCount(int protoIdx) {
            int paramsOff = s32(protoIdsOff + protoIdx * 12 + 8);
            return paramsOff == 0 ? 0 : s32(paramsOff);
        }

        private int protoParamTypeIdx(int protoIdx, int index) {
            int paramsOff = s32(protoIdsOff + protoIdx * 12 + 8);
            return u16(paramsOff + 4 + index * 2);
        }

        private String protoDescriptor(int protoIdx) {
            int paramsOff = s32(protoIdsOff + protoIdx * 12 + 8);
            StringBuilder sb = new StringBuilder(32);
            sb.append('(');
            if (paramsOff != 0) {
                int count = s32(paramsOff);
                for (int i = 0; i < count; i++) {
                    sb.append(typeAt(u16(paramsOff + 4 + i * 2)));
                }
            }
            sb.append(')').append(typeAt(protoReturnTypeIdx(protoIdx)));
            return sb.toString();
        }

        private int methodClassIdx(int methodIdx) { return u16(methodIdsOff + methodIdx * 8); }
        private int methodProtoIdx(int methodIdx) { return u16(methodIdsOff + methodIdx * 8 + 2); }
        private int methodNameIdx(int methodIdx) { return s32(methodIdsOff + methodIdx * 8 + 4); }

        private MethodSpec methodSpec(int methodIdx, int accessFlags) {
            return new MethodSpec(
                    typeAt(methodClassIdx(methodIdx)),
                    stringAt(methodNameIdx(methodIdx)),
                    protoDescriptor(methodProtoIdx(methodIdx)),
                    accessFlags
            );
        }

        /** Resolves "Lpkg/Cls;->name(params)ret" to method_idx in O(log N). */
        private int resolveMethodRef(String ref) {
            int arrow = ref.indexOf("->");
            int paren = ref.indexOf('(', arrow + 2);
            if (arrow <= 0 || paren <= arrow + 2) return -1;
            int clsIdx = typeIndex(ref.substring(0, arrow));
            if (clsIdx < 0) return -1;
            int nameIdx = binarySearchString(ref.substring(arrow + 2, paren));
            if (nameIdx < 0) return -1;
            String wantedDesc = ref.substring(paren);
            int lo = 0, hi = methodIdsSize - 1;
            int found = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int c = methodClassIdx(mid);
                if (c < clsIdx) { lo = mid + 1; continue; }
                if (c > clsIdx) { hi = mid - 1; continue; }
                int n = methodNameIdx(mid);
                if (n < nameIdx) lo = mid + 1;
                else if (n > nameIdx) hi = mid - 1;
                else { found = mid; break; }
            }
            if (found < 0) return -1;
            int start = found;
            while (start > 0 && methodClassIdx(start - 1) == clsIdx && methodNameIdx(start - 1) == nameIdx) start--;
            for (int idx = start; idx < methodIdsSize && methodClassIdx(idx) == clsIdx && methodNameIdx(idx) == nameIdx; idx++) {
                if (protoDescriptor(methodProtoIdx(idx)).equals(wantedDesc)) return idx;
            }
            return -1;
        }

        private int[] resolveMethodRefs(String[] refs) {
            if (refs == null || refs.length == 0) return null;
            int[] tmp = new int[refs.length];
            int count = 0;
            for (String ref : refs) {
                int idx = resolveMethodRef(ref);
                if (idx >= 0) tmp[count++] = idx;
            }
            return count == 0 ? new int[0] : Arrays.copyOf(tmp, count);
        }

        private boolean isExcludedSystemType(int classTypeIdx) {
            int[] ranges = systemTypeRanges;
            if (ranges == null) {
                ranges = new int[SYSTEM_PREFIXES.length * 2];
                for (int idx = 0; idx < SYSTEM_PREFIXES.length; idx++) {
                    long packed = typePrefixRange(SYSTEM_PREFIXES[idx]);
                    ranges[idx * 2] = (int) (packed >>> 32);
                    ranges[idx * 2 + 1] = (int) packed;
                }
                systemTypeRanges = ranges;
            }
            for (int idx = 0; idx < ranges.length; idx += 2) {
                if (classTypeIdx >= ranges[idx] && classTypeIdx < ranges[idx + 1]) return true;
            }
            return false;
        }

        void findMethods(MethodQuery query, List<MethodSpec> out) {
            // Fast whole-DEX rejection using O(log N) sorted tables before inspecting any class_def.
            int pkgMinType = 0;
            int pkgMaxType = typeIdsSize;
            if (query.packageDescriptorPrefix != null) {
                long packed = typePrefixRange(query.packageDescriptorPrefix);
                pkgMinType = (int) (packed >>> 32);
                pkgMaxType = (int) packed;
                if (pkgMinType >= pkgMaxType) return;
            }
            int[] reqStrIds = null;
            if (query.requireStrings != null && query.requireStrings.length > 0) {
                reqStrIds = new int[query.requireStrings.length];
                for (int i = 0; i < query.requireStrings.length; i++) {
                    int idx = binarySearchString(query.requireStrings[i]);
                    if (idx < 0) return;
                    reqStrIds[i] = idx;
                }
            }
            int[] anyStrIds = null;
            if (query.anyStrings != null && query.anyStrings.length > 0) {
                int[] tmp = new int[query.anyStrings.length];
                int count = 0;
                for (String s : query.anyStrings) {
                    int idx = binarySearchString(s);
                    if (idx >= 0) tmp[count++] = idx;
                }
                if (count == 0) return;
                anyStrIds = Arrays.copyOf(tmp, count);
            }
            int[] invokeGroup1 = resolveMethodRefs(query.requireInvokesAny);
            if (invokeGroup1 != null && invokeGroup1.length == 0) return;
            int[] invokeGroup2 = resolveMethodRefs(query.requireInvokesAny2);
            if (invokeGroup2 != null && invokeGroup2.length == 0) return;

            int reqNameIdx = -1;
            if (query.name != null) {
                reqNameIdx = binarySearchString(query.name);
                if (reqNameIdx < 0) return;
            }
            int reqRetTypeIdx = -1;
            if (query.returnTypeDescriptor != null) {
                reqRetTypeIdx = typeIndex(query.returnTypeDescriptor);
                if (reqRetTypeIdx < 0) return;
            }
            int reqShortyIdx = -1;
            if (query.protoShorty != null) {
                reqShortyIdx = binarySearchString(query.protoShorty);
                if (reqShortyIdx < 0) return;
            }
            int[] exactParamTypeIds = null;
            if (query.exactParamDescriptors != null) {
                exactParamTypeIds = new int[query.exactParamDescriptors.length];
                for (int i = 0; i < query.exactParamDescriptors.length; i++) {
                    int t = typeIndex(query.exactParamDescriptors[i]);
                    if (t < 0) return;
                    exactParamTypeIds[i] = t;
                }
            }
            int[] prefixParamTypeIds = null;
            if (query.prefixParamDescriptors != null) {
                prefixParamTypeIds = new int[query.prefixParamDescriptors.length];
                for (int i = 0; i < query.prefixParamDescriptors.length; i++) {
                    int t = typeIndex(query.prefixParamDescriptors[i]);
                    if (t < 0) return;
                    prefixParamTypeIds[i] = t;
                }
            }
            int[] exactClassTypeIds = null;
            if (query.exactClassDescriptors != null && query.exactClassDescriptors.length > 0) {
                int[] tmp = new int[query.exactClassDescriptors.length];
                int matched = 0;
                for (String desc : query.exactClassDescriptors) {
                    int typeIdx = typeIndex(desc);
                    if (typeIdx >= 0) tmp[matched++] = typeIdx;
                }
                if (matched == 0) return;
                exactClassTypeIds = matched == tmp.length ? tmp : Arrays.copyOf(tmp, matched);
            }

            boolean needsBytecode = reqStrIds != null || anyStrIds != null || invokeGroup1 != null || invokeGroup2 != null;
            boolean checkPkg = query.packageDescriptorPrefix != null;
            boolean excludeSys = query.excludeSystemPackages;
            int[] cursor = new int[1];

            for (int c = 0; c < classDefsSize; c++) {
                int defOff = classDefsOff + c * 32;
                int classDataOff = s32(defOff + 24);
                if (classDataOff == 0) continue;
                int classTypeIdx = s32(defOff);
                if (checkPkg && (classTypeIdx < pkgMinType || classTypeIdx >= pkgMaxType)) continue;
                if (exactClassTypeIds != null && !containsInt(exactClassTypeIds, classTypeIdx)) continue;
                if (excludeSys && isExcludedSystemType(classTypeIdx)) continue;
                cursor[0] = classDataOff;
                int staticFields = readUleb128(cursor);
                int instanceFields = readUleb128(cursor);
                int directMethods = readUleb128(cursor);
                int virtualMethods = readUleb128(cursor);
                skipEncodedFields(cursor, staticFields + instanceFields);
                scanEncodedMethods(cursor, directMethods, query, reqNameIdx, reqRetTypeIdx, reqShortyIdx,
                        exactParamTypeIds, prefixParamTypeIds, needsBytecode, reqStrIds, anyStrIds,
                        invokeGroup1, invokeGroup2, out);
                scanEncodedMethods(cursor, virtualMethods, query, reqNameIdx, reqRetTypeIdx, reqShortyIdx,
                        exactParamTypeIds, prefixParamTypeIds, needsBytecode, reqStrIds, anyStrIds,
                        invokeGroup1, invokeGroup2, out);
            }
        }

        private void skipEncodedFields(int[] cursor, int count) {
            for (int i = 0; i < count; i++) {
                readUleb128(cursor);
                readUleb128(cursor);
            }
        }

        private void scanEncodedMethods(
                int[] cursor, int count, MethodQuery q,
                int reqNameIdx, int reqRetTypeIdx, int reqShortyIdx,
                int[] exactParamIds, int[] prefixParamIds, boolean needsBytecode,
                int[] reqStrIds, int[] anyStrIds, int[] invoke1, int[] invoke2,
                List<MethodSpec> out) {
            int methodIdx = 0;
            for (int i = 0; i < count; i++) {
                methodIdx += readUleb128(cursor);
                int access = readUleb128(cursor);
                int codeOff = readUleb128(cursor);
                if (q.requireModifiers != 0 && (access & q.requireModifiers) != q.requireModifiers) continue;
                if (q.forbidModifiers != 0 && (access & q.forbidModifiers) != 0) continue;
                if (reqNameIdx >= 0 && methodNameIdx(methodIdx) != reqNameIdx) continue;
                int protoIdx = methodProtoIdx(methodIdx);
                if (reqRetTypeIdx >= 0 && protoReturnTypeIdx(protoIdx) != reqRetTypeIdx) continue;
                if (reqShortyIdx >= 0 && s32(protoIdsOff + protoIdx * 12) != reqShortyIdx) continue;
                if (q.paramCount >= 0 && protoParamCount(protoIdx) != q.paramCount) continue;
                if (exactParamIds != null && !matchesParams(protoIdx, exactParamIds, true)) continue;
                if (prefixParamIds != null && !matchesParams(protoIdx, prefixParamIds, false)) continue;
                if (needsBytecode) {
                    if (codeOff == 0 || !codeMatches(codeOff, reqStrIds, anyStrIds, invoke1, invoke2)) continue;
                }
                out.add(methodSpec(methodIdx, access));
            }
        }

        private boolean matchesParams(int protoIdx, int[] wanted, boolean exact) {
            int count = protoParamCount(protoIdx);
            if (exact ? count != wanted.length : count < wanted.length) return false;
            for (int i = 0; i < wanted.length; i++) {
                if (protoParamTypeIdx(protoIdx, i) != wanted[i]) return false;
            }
            return true;
        }

        private boolean codeMatches(int codeOff, int[] reqStrs, int[] anyStrs, int[] inv1, int[] inv2) {
            int insnsSize = s32(codeOff + 12);
            if (insnsSize <= 0) return false;
            int base = codeOff + 16;
            int reqMask = reqStrs == null ? 0 : (reqStrs.length >= 32 ? -1 : (1 << reqStrs.length) - 1);
            int seenReq = 0;
            boolean seenAny = anyStrs == null;
            boolean seenInv1 = inv1 == null;
            boolean seenInv2 = inv2 == null;
            int pc = 0;
            while (pc < insnsSize) {
                int unit = u16(base + pc * 2);
                int op = unit & 0xff;
                if (op == 0x00 && unit != 0) {
                    pc += payloadWidth(base, pc, unit);
                    continue;
                }
                if (op == 0x1a || op == 0x1b) {
                    int strIdx = op == 0x1a ? u16(base + (pc + 1) * 2) : s32(base + (pc + 1) * 2);
                    if (reqStrs != null && seenReq != reqMask) {
                        for (int i = 0; i < reqStrs.length; i++) {
                            if (reqStrs[i] == strIdx) seenReq |= (1 << i);
                        }
                    }
                    if (!seenAny && containsInt(anyStrs, strIdx)) seenAny = true;
                } else if ((op >= 0x6e && op <= 0x72) || (op >= 0x74 && op <= 0x78) || op == 0xfa || op == 0xfb) {
                    int mIdx = u16(base + (pc + 1) * 2);
                    if (!seenInv1 && containsInt(inv1, mIdx)) seenInv1 = true;
                    if (!seenInv2 && containsInt(inv2, mIdx)) seenInv2 = true;
                }
                if (seenReq == reqMask && seenAny && seenInv1 && seenInv2) return true;
                pc += OP_WIDTH[op];
            }
            return seenReq == reqMask && seenAny && seenInv1 && seenInv2;
        }

        private int payloadWidth(int base, int pc, int ident) {
            if (ident == 0x0100) {
                int size = u16(base + (pc + 1) * 2);
                return 4 + size * 2;
            }
            if (ident == 0x0200) {
                int size = u16(base + (pc + 1) * 2);
                return 2 + size * 4;
            }
            if (ident == 0x0300) {
                int elemWidth = u16(base + (pc + 1) * 2);
                int elemCount = s32(base + (pc + 2) * 2);
                return 4 + ((elemCount * elemWidth + 1) >>> 1);
            }
            return 1;
        }

        private static boolean containsInt(int[] arr, int value) {
            for (int v : arr) if (v == value) return true;
            return false;
        }

        void findClassesUsingString(String literal, Set<String> out) {
            int strIdx = binarySearchString(literal);
            if (strIdx < 0) return;
            int[] req = { strIdx };
            int[] cursor = new int[1];
            for (int c = 0; c < classDefsSize; c++) {
                int defOff = classDefsOff + c * 32;
                int classDataOff = s32(defOff + 24);
                if (classDataOff == 0) continue;
                cursor[0] = classDataOff;
                int staticFields = readUleb128(cursor);
                int instanceFields = readUleb128(cursor);
                int directMethods = readUleb128(cursor);
                int virtualMethods = readUleb128(cursor);
                skipEncodedFields(cursor, staticFields + instanceFields);
                if (anyMethodMatches(cursor, directMethods, req) || anyMethodMatches(cursor, virtualMethods, req)) {
                    out.add(typeAt(s32(defOff)));
                }
            }
        }

        private boolean anyMethodMatches(int[] cursor, int count, int[] reqStr) {
            for (int i = 0; i < count; i++) {
                readUleb128(cursor);
                readUleb128(cursor);
                int codeOff = readUleb128(cursor);
                if (codeOff != 0 && codeMatches(codeOff, reqStr, null, null, null)) return true;
            }
            return false;
        }

        void classMethods(String classDescriptor, List<MethodSpec> out) {
            int targetTypeIdx = typeIndex(classDescriptor);
            if (targetTypeIdx < 0) return;
            int[] cursor = new int[1];
            for (int c = 0; c < classDefsSize; c++) {
                int defOff = classDefsOff + c * 32;
                if (s32(defOff) != targetTypeIdx) continue;
                int classDataOff = s32(defOff + 24);
                if (classDataOff == 0) return;
                cursor[0] = classDataOff;
                int staticFields = readUleb128(cursor);
                int instanceFields = readUleb128(cursor);
                int directMethods = readUleb128(cursor);
                int virtualMethods = readUleb128(cursor);
                skipEncodedFields(cursor, staticFields + instanceFields);
                collectMethods(cursor, directMethods, out);
                collectMethods(cursor, virtualMethods, out);
                return;
            }
        }

        private void collectMethods(int[] cursor, int count, List<MethodSpec> out) {
            int methodIdx = 0;
            for (int i = 0; i < count; i++) {
                methodIdx += readUleb128(cursor);
                int access = readUleb128(cursor);
                readUleb128(cursor);
                out.add(methodSpec(methodIdx, access));
            }
        }

        boolean findUsedFields(MethodSpec target, Set<FieldSpec> out) {
            int targetMethodIdx = resolveMethodRef(target.ref());
            if (targetMethodIdx < 0) return false;
            int targetClassIdx = methodClassIdx(targetMethodIdx);
            int[] cursor = new int[1];
            for (int c = 0; c < classDefsSize; c++) {
                int defOff = classDefsOff + c * 32;
                if (s32(defOff) != targetClassIdx) continue;
                int classDataOff = s32(defOff + 24);
                if (classDataOff == 0) return false;
                cursor[0] = classDataOff;
                int staticFields = readUleb128(cursor);
                int instanceFields = readUleb128(cursor);
                int directMethods = readUleb128(cursor);
                int virtualMethods = readUleb128(cursor);
                skipEncodedFields(cursor, staticFields + instanceFields);
                int codeOff = findCodeOff(cursor, directMethods, targetMethodIdx);
                if (codeOff == 0) codeOff = findCodeOff(cursor, virtualMethods, targetMethodIdx);
                if (codeOff == 0) return false;
                collectUsedFields(codeOff, out);
                return true;
            }
            return false;
        }

        private int findCodeOff(int[] cursor, int count, int wantedMethodIdx) {
            int methodIdx = 0;
            int found = 0;
            for (int i = 0; i < count; i++) {
                methodIdx += readUleb128(cursor);
                readUleb128(cursor);
                int codeOff = readUleb128(cursor);
                if (methodIdx == wantedMethodIdx) found = codeOff;
            }
            return found;
        }

        private void collectUsedFields(int codeOff, Set<FieldSpec> out) {
            int insnsSize = s32(codeOff + 12);
            int base = codeOff + 16;
            int pc = 0;
            while (pc < insnsSize) {
                int unit = u16(base + pc * 2);
                int op = unit & 0xff;
                if (op == 0x00 && unit != 0) {
                    pc += payloadWidth(base, pc, unit);
                    continue;
                }
                if (op >= 0x52 && op <= 0x6d) {
                    int fieldIdx = u16(base + (pc + 1) * 2);
                    if (fieldIdx >= 0 && fieldIdx < fieldIdsSize) {
                        int off = fieldIdsOff + fieldIdx * 8;
                        out.add(new FieldSpec(typeAt(u16(off)), stringAt(s32(off + 4)), typeAt(u16(off + 2)), 0));
                    }
                }
                pc += OP_WIDTH[op];
            }
        }

        void findCallers(MethodSpec target, String optionalRequiredString, List<MethodSpec> out) {
            int targetIdx = resolveMethodRef(target.ref());
            if (targetIdx < 0) return;
            int[] inv = { targetIdx };
            int[] reqStr = null;
            if (optionalRequiredString != null) {
                int strIdx = binarySearchString(optionalRequiredString);
                if (strIdx < 0) return;
                reqStr = new int[] { strIdx };
            }
            int[] cursor = new int[1];
            for (int c = 0; c < classDefsSize; c++) {
                int defOff = classDefsOff + c * 32;
                int classDataOff = s32(defOff + 24);
                if (classDataOff == 0) continue;
                cursor[0] = classDataOff;
                int staticFields = readUleb128(cursor);
                int instanceFields = readUleb128(cursor);
                int directMethods = readUleb128(cursor);
                int virtualMethods = readUleb128(cursor);
                skipEncodedFields(cursor, staticFields + instanceFields);
                collectCallers(cursor, directMethods, reqStr, inv, out);
                collectCallers(cursor, virtualMethods, reqStr, inv, out);
            }
        }

        private void collectCallers(int[] cursor, int count, int[] reqStr, int[] inv, List<MethodSpec> out) {
            int methodIdx = 0;
            for (int i = 0; i < count; i++) {
                methodIdx += readUleb128(cursor);
                int access = readUleb128(cursor);
                int codeOff = readUleb128(cursor);
                if (codeOff != 0 && codeMatches(codeOff, reqStr, null, inv, null)) {
                    out.add(methodSpec(methodIdx, access));
                }
            }
        }
    }
}
