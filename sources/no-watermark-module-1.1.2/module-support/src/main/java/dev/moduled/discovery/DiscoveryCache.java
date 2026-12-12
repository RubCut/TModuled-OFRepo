package dev.moduled.discovery;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Disposable, bounded cache of discovery metadata in a module's private data directory. */
final class DiscoveryCache {
    private static final int VERSION = 1;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_RECORDS = 2048;
    private static final int MAX_ITEMS = 8192;

    private DiscoveryCache() { }

    static void scan(Iterable<File> apks, File directory, String queryKey, String requiredString,
                     DexScanner.Filter filter, DexScanner.Visitor visitor) throws IOException {
        interrupted();
        List<File> inputs = new ArrayList<>();
        for (File apk : apks) inputs.add(apk);
        byte[] fingerprint = null;
        File cache = null;
        if (directory != null && queryKey != null) {
            try {
                fingerprint = fingerprint(inputs, queryKey, requiredString);
                cache = new File(directory, "scan-" + hex(digest().digest(
                        queryKey.getBytes(StandardCharsets.UTF_8))) + ".bin");
            } catch (IOException | RuntimeException ignored) {
                // Cache failures must never prevent actual discovery.
            }
        }
        List<DexScanner.Code> records = cache == null ? null : read(cache, fingerprint);
        if (records != null) {
            for (DexScanner.Code code : records) {
                interrupted();
                visitor.visit(code);
            }
            return;
        }
        List<DexScanner.Code> found = new ArrayList<>();
        boolean[] cacheable = {cache != null};
        long[] retainedBytes = {72};
        DexScanner.scanApks(inputs, requiredString, filter, code -> {
            if (cacheable[0]) {
                retainedBytes[0] += weight(code);
                if (found.size() < MAX_RECORDS && retainedBytes[0] <= MAX_BYTES) found.add(copy(code));
                else { cacheable[0] = false; found.clear(); }
            }
            visitor.visit(code);
        });
        interrupted();
        if (cacheable[0]) {
            try {
                // Do not publish results if an APK changed during the scan.
                if (Arrays.equals(fingerprint, fingerprint(inputs, queryKey, requiredString))) {
                    write(cache, fingerprint, found);
                }
            } catch (IOException | RuntimeException ignored) {
                // An incomplete/unwritable cache is equivalent to a miss.
            }
        }
    }

    private static DexScanner.Code copy(DexScanner.Code code) {
        DexScanner.Code copy = new DexScanner.Code(code.method, code.access);
        copy.strings.addAll(code.strings);
        copy.calls.addAll(code.calls);
        copy.reads.addAll(code.reads);
        copy.writes.addAll(code.writes);
        return copy;
    }

    // Conservative serialized-size estimate also limits metadata retained during a cache miss.
    private static long weight(DexScanner.Code code) {
        long bytes = 20 + weight(code.method);
        for (String string : code.strings) bytes += 2 + 3L * string.length();
        for (DexScanner.MethodRef call : code.calls) bytes += weight(call);
        for (DexScanner.FieldRef field : code.reads) bytes += weight(field);
        for (DexScanner.FieldRef field : code.writes) bytes += weight(field);
        return bytes;
    }

    private static long weight(DexScanner.MethodRef method) {
        long bytes = 10 + 3L * (method.owner.length() + method.name.length() + method.result.length());
        for (String parameter : method.parameters) bytes += 2 + 3L * parameter.length();
        return bytes;
    }

    private static long weight(DexScanner.FieldRef field) {
        return 6 + 3L * (field.owner.length() + field.name.length() + field.type.length());
    }

    private static byte[] fingerprint(List<File> apks, String key, String requiredString) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeUTF(key);
            out.writeBoolean(requiredString != null);
            if (requiredString != null) out.writeUTF(requiredString);
            out.writeInt(apks.size());
            for (File apk : apks) {
                interrupted();
                out.writeUTF(apk.getAbsolutePath());
                out.writeLong(apk.length());
                out.writeLong(apk.lastModified());
                // Central-directory CRCs cover every DEX, including split APKs, without
                // decompressing them or trusting versionCode/mtime alone.
                try (ZipFile zip = new ZipFile(apk)) {
                    Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry entry = entries.nextElement();
                        if (!DexScanner.isDexEntry(entry.getName())) continue;
                        out.writeBoolean(true);
                        out.writeUTF(entry.getName());
                        out.writeLong(entry.getSize());
                        out.writeLong(entry.getCrc());
                    }
                    out.writeBoolean(false);
                }
            }
        }
        return digest().digest(bytes.toByteArray());
    }

    private static List<DexScanner.Code> read(File file, byte[] fingerprint) {
        try {
            long size = Files.size(file.toPath());
            if (size < 72 || size > MAX_BYTES) return null;
            byte[] bytes = new byte[(int) size];
            try (DataInputStream input = new DataInputStream(Files.newInputStream(file.toPath()))) {
                input.readFully(bytes);
                if (input.read() != -1) return null;
            }
            MessageDigest checksum = digest();
            checksum.update(bytes, 0, bytes.length - 32);
            if (!MessageDigest.isEqual(checksum.digest(), Arrays.copyOfRange(bytes, bytes.length - 32, bytes.length))) {
                return null;
            }
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes, 0, bytes.length - 32))) {
                if (in.readInt() != VERSION) return null;
                byte[] stored = new byte[32];
                in.readFully(stored);
                if (!Arrays.equals(stored, fingerprint)) return null;
                int count = count(in, MAX_RECORDS);
                List<DexScanner.Code> records = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    interrupted();
                    DexScanner.Code code = new DexScanner.Code(method(in), in.readInt());
                    int strings = count(in, MAX_ITEMS);
                    for (int j = 0; j < strings; j++) code.strings.add(in.readUTF());
                    int calls = count(in, MAX_ITEMS);
                    for (int j = 0; j < calls; j++) code.calls.add(method(in));
                    fields(in, code.reads);
                    fields(in, code.writes);
                    records.add(code);
                }
                return in.read() == -1 ? records : null;
            }
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static void write(File file, byte[] fingerprint, List<DexScanner.Code> records) throws IOException {
        Path directory = file.toPath().getParent();
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, ".scan-", ".tmp");
        try {
            MessageDigest checksum = digest();
            try (OutputStream raw = new BufferedOutputStream(Files.newOutputStream(temp));
                 DigestOutputStream hashing = new DigestOutputStream(new LimitedOutputStream(raw), checksum);
                 DataOutputStream out = new DataOutputStream(hashing)) {
                out.writeInt(VERSION);
                out.write(fingerprint);
                out.writeInt(records.size());
                for (DexScanner.Code code : records) {
                    interrupted();
                    method(out, code.method);
                    out.writeInt(code.access);
                    count(out, code.strings.size(), MAX_ITEMS);
                    for (String string : code.strings) out.writeUTF(string);
                    count(out, code.calls.size(), MAX_ITEMS);
                    for (DexScanner.MethodRef call : code.calls) method(out, call);
                    fields(out, code.reads);
                    fields(out, code.writes);
                }
                out.flush();
                hashing.on(false);
                out.write(checksum.digest());
            }
            try {
                Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static DexScanner.MethodRef method(DataInputStream in) throws IOException {
        String owner = in.readUTF(), name = in.readUTF(), result = in.readUTF();
        int count = count(in, 255);
        List<String> parameters = new ArrayList<>(count);
        for (int i = 0; i < count; i++) parameters.add(in.readUTF());
        return new DexScanner.MethodRef(owner, name, result, parameters);
    }

    private static void method(DataOutputStream out, DexScanner.MethodRef method) throws IOException {
        out.writeUTF(method.owner);
        out.writeUTF(method.name);
        out.writeUTF(method.result);
        count(out, method.parameters.size(), 255);
        for (String parameter : method.parameters) out.writeUTF(parameter);
    }

    private static void fields(DataInputStream in, Set<DexScanner.FieldRef> fields) throws IOException {
        int count = count(in, MAX_ITEMS);
        for (int i = 0; i < count; i++) fields.add(new DexScanner.FieldRef(in.readUTF(), in.readUTF(), in.readUTF()));
    }

    private static void fields(DataOutputStream out, Set<DexScanner.FieldRef> fields) throws IOException {
        count(out, fields.size(), MAX_ITEMS);
        for (DexScanner.FieldRef field : fields) {
            out.writeUTF(field.owner);
            out.writeUTF(field.name);
            out.writeUTF(field.type);
        }
    }

    private static int count(DataInputStream in, int limit) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > limit) throw new IOException("Invalid discovery cache count");
        return count;
    }

    private static void count(DataOutputStream out, int count, int limit) throws IOException {
        if (count > limit) throw new IOException("Discovery result exceeds cache limit");
        out.writeInt(count);
    }

    private static void interrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Host DEX discovery cancelled");
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String hex(byte[] bytes) {
        char[] hex = new char[bytes.length * 2];
        char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            hex[2 * i] = digits[(bytes[i] & 255) >>> 4];
            hex[2 * i + 1] = digits[bytes[i] & 15];
        }
        return new String(hex);
    }

    private static final class LimitedOutputStream extends FilterOutputStream {
        private int written;
        LimitedOutputStream(OutputStream out) { super(out); }
        @Override public void write(int value) throws IOException {
            if (++written > MAX_BYTES) throw new IOException("Discovery cache exceeds size limit");
            out.write(value);
        }
        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            if (length > MAX_BYTES - written) throw new IOException("Discovery cache exceeds size limit");
            written += length;
            out.write(bytes, offset, length);
        }
    }
}
