package dev.moduled.discovery;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Small read-only DEX index. Inspects defined methods, without loading host classes. */
public final class DexScanner {
    private static final int MAX_DEX = 64 * 1024 * 1024;

    private DexScanner() { }

    public interface Filter { boolean accept(MethodRef method, int access); }
    public interface Visitor { void visit(Code method) throws IOException; }
    /** Enables the anchor-only fast path without changing callback semantics for other filters. */
    public static final Filter ALL_METHODS = (method, access) -> true;

    public static final class MethodRef {
        public final String owner, name, result;
        public final List<String> parameters;
        MethodRef(String owner, String name, String result, List<String> parameters) {
            this.owner = owner; this.name = name; this.result = result;
            this.parameters = Collections.unmodifiableList(parameters);
        }
        public boolean is(String owner, String name) { return this.owner.equals(owner) && this.name.equals(name); }
    }

    public static final class FieldRef {
        public final String owner, name, type;
        FieldRef(String owner, String name, String type) { this.owner = owner; this.name = name; this.type = type; }
        @Override public boolean equals(Object value) {
            if (!(value instanceof FieldRef)) return false;
            FieldRef other = (FieldRef) value;
            return owner.equals(other.owner) && name.equals(other.name) && type.equals(other.type);
        }
        @Override public int hashCode() { return (owner + ":" + name + ":" + type).hashCode(); }
    }

    public static final class Code {
        public final MethodRef method;
        public final int access;
        public final Set<String> strings = new LinkedHashSet<>();
        public final List<MethodRef> calls = new ArrayList<>();
        public final Set<FieldRef> reads = new LinkedHashSet<>(), writes = new LinkedHashSet<>();
        Code(MethodRef method, int access) { this.method = method; this.access = access; }
        public boolean calls(String owner, String name) {
            for (MethodRef call : calls) if (call.is(owner, name)) return true;
            return false;
        }
    }

    public static String descriptor(String className) { return "L" + className.replace('.', '/') + ";"; }
    public static String className(String descriptor) {
        if (!descriptor.startsWith("L") || !descriptor.endsWith(";")) throw new IllegalArgumentException("Not a class descriptor");
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }

    public static void scanApks(Iterable<File> apks, String requiredString, Filter filter, Visitor visitor)
            throws IOException {
        for (File apk : apks) {
            interrupted();
            try (ZipFile zip = new ZipFile(apk)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    interrupted();
                    ZipEntry entry = entries.nextElement();
                    if (!isDexEntry(entry.getName())) continue;
                    if (entry.getSize() > MAX_DEX) throw new IOException("Host DEX exceeds size limit");
                    try (InputStream input = zip.getInputStream(entry)) {
                        if (entry.getSize() >= 0) {
                            // APK entries normally declare their size. Avoid ByteArrayOutputStream's
                            // growing buffer and full-size toByteArray copy for each host DEX.
                            byte[] bytes = new byte[(int) entry.getSize()];
                            int offset = 0;
                            while (offset < bytes.length) {
                                interrupted();
                                int count = input.read(bytes, offset, bytes.length - offset);
                                if (count < 0) throw new IOException("Truncated host DEX entry");
                                offset += count;
                            }
                            if (input.read() != -1) throw new IOException("Host DEX entry size mismatch");
                            scanDex(bytes, requiredString, filter, visitor);
                            continue;
                        }
                        ByteArrayOutputStream output = new ByteArrayOutputStream();
                        byte[] buffer = new byte[16384];
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            interrupted();
                            if (output.size() > MAX_DEX - count) throw new IOException("Host DEX exceeds size limit");
                            output.write(buffer, 0, count);
                        }
                        scanDex(output.toByteArray(), requiredString, filter, visitor);
                    }
                }
            }
        }
    }

    /** Caches query results, never executable code; queryKey must change with the filter's contract. */
    public static void scanApksCached(Iterable<File> apks, File cacheDirectory, String queryKey,
                                      String requiredString, Filter filter, Visitor visitor) throws IOException {
        DiscoveryCache.scan(apks, cacheDirectory, queryKey, requiredString, filter, visitor);
    }

    public static void scanDex(byte[] bytes, String requiredString, Filter filter, Visitor visitor) throws IOException {
        try { new Metadata(bytes).scan(requiredString, filter, visitor); }
        catch (IndexOutOfBoundsException | IllegalArgumentException | ArithmeticException failure) {
            throw new IOException("Invalid or unsupported host DEX metadata", failure);
        }
    }

    private static void interrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Host DEX discovery cancelled");
    }

    static boolean isDexEntry(String name) {
        if (!name.startsWith("classes") || !name.endsWith(".dex")) return false;
        for (int i = 7; i < name.length() - 4; i++) {
            char digit = name.charAt(i);
            if (digit < '0' || digit > '9') return false;
        }
        return true;
    }

    private static final class Metadata {
        final ByteBuffer dex;
        final int stringsAt, typesAt, protosAt, fieldsAt, methodsAt, classesAt;
        final int stringCount, typeCount, protoCount, fieldCount, methodCount, classCount;
        final String[] types;

        Metadata(byte[] bytes) {
            if (bytes.length < 112 || bytes.length > MAX_DEX || bytes[0] != 'd' || bytes[1] != 'e'
                    || bytes[2] != 'x' || bytes[3] != '\n' || bytes[7] != 0) bad();
            String version = new String(bytes, 4, 3, StandardCharsets.US_ASCII);
            if (!(version.equals("035") || version.equals("037") || version.equals("038")
                    || version.equals("039") || version.equals("040"))) bad();
            dex = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            if (dex.getInt(32) != bytes.length || dex.getInt(36) != 112 || dex.getInt(40) != 0x12345678) bad();
            stringCount = dex.getInt(56); stringsAt = dex.getInt(60);
            typeCount = dex.getInt(64); typesAt = dex.getInt(68);
            protoCount = dex.getInt(72); protosAt = dex.getInt(76);
            fieldCount = dex.getInt(80); fieldsAt = dex.getInt(84);
            methodCount = dex.getInt(88); methodsAt = dex.getInt(92);
            classCount = dex.getInt(96); classesAt = dex.getInt(100);
            table(stringsAt, stringCount, 4); table(typesAt, typeCount, 4);
            table(protosAt, protoCount, 12); table(fieldsAt, fieldCount, 8);
            table(methodsAt, methodCount, 8); table(classesAt, classCount, 32);
            types = new String[typeCount];
        }

        static void bad() { throw new IllegalArgumentException("Malformed DEX"); }
        void table(int at, int count, int width) {
            if (at < 0 || count < 0 || (long) at + (long) count * width > dex.limit()) bad();
        }
        int index(int index, int count) { if (index < 0 || index >= count) bad(); return index; }
        int ushort(int at) { return Short.toUnsignedInt(dex.getShort(at)); }
        int uleb(int[] cursor) {
            int value = 0;
            for (int shift = 0; shift < 35; shift += 7) {
                int next = Byte.toUnsignedInt(dex.get(cursor[0]++));
                if (shift == 28 && (next & 0xf8) != 0) bad();
                value |= (next & 127) << shift;
                if ((next & 128) == 0) return value;
            }
            bad(); return 0;
        }
        String string(int id) {
            int[] cursor = {dex.getInt(stringsAt + 4 * index(id, stringCount))};
            uleb(cursor);
            int start = cursor[0], end = start;
            while (dex.get(end) != 0) end++;
            // All identifiers and feature anchors used by discovery are ASCII.
            return new String(dex.array(), start, end - start, StandardCharsets.UTF_8);
        }
        String type(int id) {
            index(id, typeCount);
            if (types[id] == null) types[id] = string(dex.getInt(typesAt + 4 * id));
            return types[id];
        }
        MethodRef method(int id) {
            int at = methodsAt + 8 * index(id, methodCount);
            int proto = protosAt + 12 * index(ushort(at + 2), protoCount);
            int parameters = dex.getInt(proto + 8);
            List<String> args = new ArrayList<>();
            if (parameters != 0) {
                int count = dex.getInt(parameters);
                table(parameters + 4, count, 2);
                for (int i = 0; i < count; i++) args.add(type(ushort(parameters + 4 + 2 * i)));
            }
            return new MethodRef(type(ushort(at)), string(dex.getInt(at + 4)), type(dex.getInt(proto + 4)), args);
        }
        FieldRef field(int id) {
            int at = fieldsAt + 8 * index(id, fieldCount);
            return new FieldRef(type(ushort(at)), string(dex.getInt(at + 4)), type(ushort(at + 2)));
        }

        void scan(String requiredString, Filter filter, Visitor visitor) throws IOException {
            boolean allMethods = filter == ALL_METHODS;
            int requiredStringId = -1;
            if (requiredString != null) {
                int low = 0, high = stringCount - 1;
                while (low <= high) {
                    int middle = low + (high - low) / 2;
                    int comparison = string(middle).compareTo(requiredString);
                    if (comparison == 0) { requiredStringId = middle; break; }
                    if (comparison < 0) low = middle + 1;
                    else high = middle - 1;
                }
                if (requiredStringId < 0) return;
            }
            for (int i = 0; i < classCount; i++) {
                interrupted();
                int base = classesAt + i * 32;
                int owner = index(dex.getInt(base), typeCount);
                int data = dex.getInt(base + 24);
                if (data == 0) continue;
                int[] cursor = {data};
                int staticFields = uleb(cursor), instanceFields = uleb(cursor);
                int directMethods = uleb(cursor), virtualMethods = uleb(cursor);
                if ((long) staticFields + instanceFields > fieldCount
                        || (long) directMethods + virtualMethods > methodCount) bad();
                for (int f = 0; f < staticFields + instanceFields; f++) { uleb(cursor); uleb(cursor); }
                for (int group : new int[]{directMethods, virtualMethods}) {
                    int id = 0;
                    for (int m = 0; m < group; m++) {
                        interrupted();
                        id = Math.addExact(id, uleb(cursor));
                        int access = uleb(cursor), codeAt = uleb(cursor);
                        index(id, methodCount);
                        if (codeAt == 0 || (access & (0x100 | 0x400)) != 0) continue;
                        if (allMethods && requiredStringId >= 0 && !containsString(codeAt, requiredStringId)) continue;
                        MethodRef method = method(id);
                        if (!method.owner.equals(type(owner))) bad();
                        if (!filter.accept(method, access)) continue;
                        // Most flag queries match only a handful of methods. Compare const-string
                        // indices before allocating Code, call lists, fields and decoded strings.
                        if (!allMethods && requiredStringId >= 0 && !containsString(codeAt, requiredStringId)) continue;
                        Code code = readCode(method, access, codeAt);
                        visitor.visit(code);
                    }
                }
            }
        }

        boolean containsString(int at, int stringId) {
            table(at, 1, 16);
            int size = dex.getInt(at + 12), start = at + 16;
            table(start, size, 2);
            for (int unit = 0; unit < size;) {
                int opcode = ushort(start + unit * 2) & 255;
                int width = instructionWidth(start, unit, size);
                if (opcode == 0x1a && ushort(start + (unit + 1) * 2) == stringId) return true;
                if (opcode == 0x1b && dex.getInt(start + (unit + 1) * 2) == stringId) return true;
                unit += width;
            }
            return false;
        }

        Code readCode(MethodRef method, int access, int at) {
            table(at, 1, 16);
            int size = dex.getInt(at + 12), start = at + 16;
            table(start, size, 2);
            Code result = new Code(method, access);
            for (int unit = 0; unit < size;) {
                int word = ushort(start + unit * 2), opcode = word & 255;
                int width = instructionWidth(start, unit, size);
                int ref = width >= 2 ? ushort(start + (unit + 1) * 2) : -1;
                if (opcode == 0x1a) result.strings.add(string(ref));
                else if (opcode == 0x1b) result.strings.add(string(dex.getInt(start + (unit + 1) * 2)));
                else if ((opcode >= 0x6e && opcode <= 0x72) || (opcode >= 0x74 && opcode <= 0x78)
                        || opcode == 0xfa || opcode == 0xfb) result.calls.add(method(ref));
                else if (opcode >= 0x52 && opcode <= 0x58) result.reads.add(field(ref));
                else if (opcode >= 0x59 && opcode <= 0x5f) result.writes.add(field(ref));
                unit += width;
            }
            return result;
        }

        int instructionWidth(int start, int unit, int size) {
            int word = ushort(start + unit * 2);
            int width = width(word & 255);
            if ((word & 255) == 0 && word != 0) {
                if (word == 0x100 || word == 0x200) {
                    if (size - unit < 2) bad();
                    int count = ushort(start + (unit + 1) * 2);
                    width = word == 0x100 ? 4 + 2 * count : 2 + 4 * count;
                } else if (word == 0x300) {
                    if (size - unit < 4) bad();
                    int elementWidth = ushort(start + (unit + 1) * 2);
                    long elements = Integer.toUnsignedLong(dex.getInt(start + (unit + 2) * 2));
                    long words = 4 + (elements * elementWidth + 1) / 2;
                    if (words > Integer.MAX_VALUE) bad();
                    width = (int) words;
                } else bad();
            }
            if (width <= 0 || width > size - unit) bad();
            return width;
        }

        static int width(int opcode) {
            if (opcode == 0x18) return 5;
            if (opcode == 0xfa || opcode == 0xfb) return 4;
            if (opcode == 0x03 || opcode == 0x06 || opcode == 0x09 || opcode == 0x14 || opcode == 0x17
                    || opcode == 0x1b || (opcode >= 0x24 && opcode <= 0x26) || opcode == 0x2a
                    || opcode == 0x2b || opcode == 0x2c || (opcode >= 0x6e && opcode <= 0x72)
                    || (opcode >= 0x74 && opcode <= 0x78) || opcode == 0xfc || opcode == 0xfd) return 3;
            if (opcode == 0x02 || opcode == 0x05 || opcode == 0x08 || (opcode >= 0x13 && opcode <= 0x16)
                    || opcode == 0x19 || opcode == 0x1a || opcode == 0x1c || opcode == 0x1f || opcode == 0x20
                    || opcode == 0x22 || opcode == 0x23 || opcode == 0x29 || (opcode >= 0x2d && opcode <= 0x3d)
                    || (opcode >= 0x44 && opcode <= 0x6d) || (opcode >= 0x90 && opcode <= 0xaf)
                    || (opcode >= 0xd0 && opcode <= 0xe2) || opcode == 0xfe || opcode == 0xff) return 2;
            if (opcode <= 0x12 || opcode == 0x1d || opcode == 0x1e || opcode == 0x21 || opcode == 0x27
                    || opcode == 0x28 || (opcode >= 0x7b && opcode <= 0x8f)
                    || (opcode >= 0xb0 && opcode <= 0xcf)) return 1;
            throw new IllegalArgumentException("Unsupported DEX opcode");
        }
    }
}
