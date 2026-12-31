package dev.ytmlyrics.hook;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public class DexReaderTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static ByteBuffer dex(int length) {
        ByteBuffer data = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        data.put("dex\n035\0".getBytes(StandardCharsets.US_ASCII));
        data.putInt(32, length).putInt(36, 112).putInt(40, 0x12345678);
        return data;
    }

    private static DexReader reader(ByteBuffer data) throws IOException {
        return new DexReader(data.array(), data.capacity());
    }

    @Test public void refusesContainersTruncatedTablesAndOverlongStrings() throws Exception {
        assertThrows(IOException.class, () -> new DexReader(new byte[3], 3));
        assertNotNull(reader(dex(112).put(6, (byte) '9'))); // 039 is a standard DEX.
        assertThrows(IOException.class, () -> reader(dex(112).put(5, (byte) '4').put(6, (byte) '1')));
        assertThrows(IOException.class, () -> reader(dex(112).putInt(56, 1).putInt(60, 112)));
        var overflow = dex(136).putInt(56, 1).putInt(60, 112).putInt(112, 116);
        for (int i = 0; i < 5; i++) overflow.put(116 + i, (byte) 0x80);
        assertThrows(IllegalArgumentException.class, () -> reader(overflow).string(0));
        var reused = dex(160).putInt(32, 112).putInt(80, 1).putInt(84, 120);
        assertThrows(IOException.class, () -> new DexReader(reused.array(), 112));
    }

    @Test public void preservesEmbeddedZeroAndUtf16ChunksOfProtobufMetadata() throws Exception {
        var data = dex(180).putInt(56, 1).putInt(60, 112).putInt(112, 116);
        String value = "\u0001\u0000\u1409\uef75\u0007";
        var modified = new ByteArrayOutputStream();
        new DataOutputStream(modified).writeUTF(value);
        data.position(116);
        data.put((byte) value.length()).put(modified.toByteArray(), 2, modified.size() - 2).put((byte) 0);
        var dex = reader(data);
        assertEquals(value, dex.string(0));
        assertEquals(0, dex.stringIndex(value));
        assertEquals(-1, dex.stringIndex("missing"));
    }

    @Test public void skipsSwitchAndArrayPayloadsAndDistinguishesJumboStrings() throws Exception {
        int[] units = {0x2012, 0x001b, 2, 1, 0x100, 1, 0x001a, 9, 0x001a, 8,
                0x200, 1, 0x001a, 7, 0x001a, 6, 0x300, 1, 3, 0, 0x001a, 5,
                0x0072, 777, 0, 0x000e};
        var data = dex(128 + 2 * units.length).putInt(124, units.length);
        data.position(128);
        for (int unit : units) data.putShort((short) unit);
        var ops = new ArrayList<String>();
        reader(data).instructions(112, (op, value) -> ops.add(op + ":" + value));
        assertEquals(List.of("18:2", "27:65538", "114:777"), ops);
        data.putInt(124, units.length - 2);
        assertThrows(IllegalArgumentException.class, () -> reader(data).instructions(112, (op, value) -> {}));
    }

    private File archive(String... entries) throws IOException {
        File file = temp.newFile();
        try (var out = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            for (String entry : entries) {
                out.putNextEntry(new ZipEntry(entry));
                out.write(entry.startsWith("classes") ? dex(112).array() : new byte[]{0});
                out.closeEntry();
            }
        }
        return file;
    }

    @Test public void scansCodeSplitsSkipsResourcesAndLeavesUnknownPlayerUntouched() throws Exception {
        var installed = List.of(archive("classes.dex", "classes2.dex", "assets/classes.dex"),
                archive("resources.arsc"), archive("classes.dex", "classes10.dex"));
        var progress = new ArrayList<Integer>();
        var failure = assertThrows(HostDiscovery.Mismatch.class, () ->
                HostDiscovery.scan(installed, (stage, done, total) -> {
                    if (done != 0) { assertEquals(4, total); progress.add(done); }
                }));
        assertEquals(List.of(1, 2, 3, 4), progress);
        assertEquals("panel_missing", failure.getMessage());
    }

    @Test public void noDexOrBrokenArchiveIsAnIoFailure() throws Exception {
        assertThrows(IOException.class, () -> new DexIndex(List.of(archive("assets/code.dex")), (a, b) -> {}));
        assertThrows(IOException.class, () -> new DexIndex(List.of(temp.newFile()), (a, b) -> {}));
    }

    @Test public void unknownDexFormatIsRememberedWithoutRetryingTheSameInstallation() throws Exception {
        File apk = temp.newFile();
        try (var out = new ZipOutputStream(Files.newOutputStream(apk.toPath()))) {
            out.putNextEntry(new ZipEntry("classes.dex"));
            out.write(dex(120).put(5, (byte) '4').put(6, (byte) '1').putInt(36, 120).putInt(112, 120).array());
            out.closeEntry();
        }
        var cache = new HostCache(temp.getRoot(), "old");
        var resolver = new HostResolver(cache, p -> p, () -> true, (e, d, err) -> {});
        HostDiscovery.Progress progress = (s, d, t) -> {};
        var result = resolver.discover(() -> HostDiscovery.scan(List.of(apk), progress), progress);
        assertNull(result.profile());
        assertEquals("dex_version_unsupported", cache.read().unsupported());
        assertEquals(result, resolver.cached());
        assertNull(new HostCache(temp.getRoot(), "next").read());
    }

    @Test public void rejectsAmbiguousAndAbsentCandidatesWithoutPickingTheFirstOne() {
        var names = List.of("alpha", "beta", "gamma");
        assertEquals("beta", HostDiscovery.only(names, s -> s.length() == 4, "entry"));
        assertEquals("entry_missing", assertThrows(HostDiscovery.Mismatch.class, () ->
                HostDiscovery.only(names, s -> false, "entry")).getMessage());
        assertEquals("entry_ambiguous", assertThrows(HostDiscovery.Mismatch.class, () ->
                HostDiscovery.only(names, s -> s.length() == 5, "entry")).getMessage());
    }
}
