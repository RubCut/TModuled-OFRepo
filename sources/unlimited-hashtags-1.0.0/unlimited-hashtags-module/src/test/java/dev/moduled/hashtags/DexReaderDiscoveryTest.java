package dev.moduled.hashtags;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DexReaderDiscoveryTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private byte[] fixture() throws IOException {
        return Files.readAllBytes(Path.of(System.getProperty("hashtags.readerFixtures")));
    }
    @Test public void discoversRenamedClassesFromRealDexWithoutLoadingThem() throws Exception {
        assertEquals(Set.of(ReaderFixture.class.getName(), ReaderFixture.Renamed.class.getName()),
                DexReaderDiscovery.findInDex(fixture()));
    }
    @Test public void referencedButUndefinedTypesAreNotCandidates() throws Exception {
        byte[] bytes = fixture();
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(96, 0);
        assertTrue(DexReaderDiscovery.findInDex(bytes).isEmpty());
    }
    @Test public void multidexDeduplicatesCandidatesAndIgnoresAssetDex() throws Exception {
        Path apk = temporary.newFile("fixture.apk").toPath();
        byte[] bytes = fixture();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(apk))) {
            for (String name : new String[]{"classes.dex", "classes2.dex", "assets/ignore.dex"}) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(name.startsWith("assets") ? new byte[]{1} : bytes); zip.closeEntry();
            }
        }
        assertEquals(DexReaderDiscovery.findInDex(bytes), DexReaderDiscovery.findInApk(apk.toFile()));
    }
    @Test public void corruptAndTruncatedMetadataIsRejected() throws Exception {
        byte[] bytes = fixture();
        assertThrows(IOException.class, () -> DexReaderDiscovery.findInDex(new byte[0]));
        assertThrows(IOException.class, () -> DexReaderDiscovery.findInDex(Arrays.copyOf(bytes, bytes.length - 1)));
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(92, Integer.MAX_VALUE);
        assertThrows(IOException.class, () -> DexReaderDiscovery.findInDex(bytes));
    }
}
