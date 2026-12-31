package dev.ytmlyrics.hook;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.CRC32;

/** One small, atomically replaced file in YTM's no-backup directory. No APK or DEX contents. */
final class HostCache {
    private static final int SCHEMA = 2;
    private static final int LIMIT = 16 * 1024;
    private final File directory, file;
    private final String identity;

    HostCache(File noBackup, String identity) {
        directory = new File(noBackup, "dev.ytmlyrics.host");
        file = new File(directory, "bindings");
        this.identity = identity;
    }

    // No ZIP traversal on a cache hit. Android changes the install directory on replacement.
    static String identity(String packageName, long version, long updated, List<File> installed,
                           int moduleVersion, File module) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(data)) {
            out.writeInt(SCHEMA);
            out.writeUTF(packageName);
            out.writeLong(version);
            out.writeLong(updated);
            out.writeInt(moduleVersion);
            List<File> files = new ArrayList<>(installed);
            files.sort(Comparator.comparing(File::getAbsolutePath));
            files.add(module);
            for (File apk : files) {
                out.writeUTF(apk.getAbsolutePath());
                out.writeLong(apk.length());
                out.writeLong(apk.lastModified());
            }
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data.toByteArray());
            StringBuilder result = new StringBuilder(64);
            for (byte value : digest) result.append(Integer.toHexString((value & 255) + 256), 1, 3);
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    record Entry(HostProfile profile, String unsupported) {
        Entry {
            if ((profile == null) == (unsupported == null)) throw new IllegalArgumentException("Invalid cache entry");
            if (unsupported != null && !unsupported.matches("[a-z0-9_]{1,80}"))
                throw new IllegalArgumentException("Invalid reason");
        }
    }

    Entry read() throws IOException {
        if (!file.isFile()) return null;
        byte[] data;
        try (var stream = Files.newInputStream(file.toPath())) { data = stream.readNBytes(LIMIT + 1); }
        if (data.length < 8 || data.length > LIMIT) throw new IOException("Bad cache length");
        CRC32 crc = new CRC32();
        crc.update(data, 4, data.length - 4);
        try (var in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != (int) crc.getValue()) throw new IOException("Damaged cache");
            if (in.readInt() != SCHEMA || !identity.equals(in.readUTF())) return null;
            Entry entry = ProfileCodec.read(in);
            if (entry == null || in.available() != 0) throw new IOException("Bad cache value");
            return entry;
        } catch (IllegalArgumentException e) {
            throw new IOException("Bad binding record", e);
        }
    }

    void save(Entry entry) throws IOException {
        var data = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(data)) {
            out.writeInt(SCHEMA);
            out.writeUTF(identity);
            ProfileCodec.write(out, entry);
        }
        if (data.size() > LIMIT - 4) throw new IOException("Binding record too large");
        CRC32 crc = new CRC32();
        crc.update(data.toByteArray());
        Files.createDirectories(directory.toPath());
        var temp = Files.createTempFile(directory.toPath(), "pending-", ".tmp");
        try {
            try (var stream = new FileOutputStream(temp.toFile()); var out = new DataOutputStream(stream)) {
                out.writeInt((int) crc.getValue());
                data.writeTo(out);
                stream.getFD().sync();
            }
            Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        if (!entry.equals(read())) throw new IOException("Binding readback failed");
    }

    /** Claim before any UI operation. A failed recreate, process death or damaged cache cannot rearm it. */
    boolean claimRefresh(HostProfile expected) throws IOException {
        Entry stored = read();
        if (stored == null || expected == null || !expected.equals(stored.profile())) return false;
        return new File(directory, "refresh-" + identity).createNewFile();
    }
}
