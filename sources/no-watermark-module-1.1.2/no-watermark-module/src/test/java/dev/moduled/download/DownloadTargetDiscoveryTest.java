package dev.moduled.download;

import static org.junit.Assert.*;

import dev.moduled.discovery.DexScanner;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DownloadTargetDiscoveryTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
    private static final String VIDEO = DexScanner.descriptor(DiscoveryFixture.Video.class.getName());
    private static final String URL = DexScanner.descriptor(DiscoveryFixture.Url.class.getName());
    private static final String AWEME = DexScanner.descriptor(DiscoveryFixture.Aweme.class.getName());
    private byte[] fixture() throws IOException {
        return Files.readAllBytes(Path.of(System.getProperty("download.discoveryFixtures")));
    }

    @Test public void actualCodeFindsRenamedSelectorsAndFieldRolesWithoutOldNames() throws Exception {
        List<DownloadTargetDiscovery.Spec> found = DownloadTargetDiscovery.findInDex(fixture(), VIDEO, URL, AWEME);
        assertEquals(Set.of(DiscoveryFixture.Renamed.class.getName(), DiscoveryFixture.OtherNames.class.getName()),
                found.stream().map(spec -> spec.owner).collect(Collectors.toSet()));
        DownloadTargetDiscovery.Spec spec = found.stream().filter(s -> s.owner.equals(DiscoveryFixture.Renamed.class.getName()))
                .findFirst().orElseThrow();
        assertEquals("selected", spec.address); assertEquals("fingerprint", spec.cache);
        assertEquals("stamp", spec.watermark); assertEquals("destination", spec.scene);
        assertEquals(Set.of("choose", "alternate:Z"), spec.methods.keySet());
        DownloadAdapter adapter = new DownloadAdapter(DiscoveryFixture.Video.class, DiscoveryFixture.Url.class,
                DiscoveryFixture.Aweme.class, true);
        DownloadAdapter.Selection selection = adapter.selection(DiscoveryFixture.Renamed.class, spec);
        DiscoveryFixture.Renamed selector = new DiscoveryFixture.Renamed();
        selection.replaceSelection(selector, new DiscoveryFixture.Aweme());
        java.lang.reflect.Field address = selector.getClass().getDeclaredField("selected"); address.setAccessible(true);
        assertNotNull(address.get(selector));
    }

    @Test public void opcodeDecodingHandlesRealSwitchAndArrayPayloads() throws Exception {
        List<String> methods = new ArrayList<>();
        DexScanner.scanDex(fixture(), null, (m, access) -> true, code -> methods.add(code.method.name));
        assertTrue(methods.contains("payloads"));
        assertTrue(methods.contains("alternate"));
    }

    @Test public void optionalModelGettersSupportH264FallbackAndCleanOnlyLayouts() throws Exception {
        DiscoveryFixture.H264Video playing = new DiscoveryFixture.H264Video();
        DownloadAdapter adapter = new DownloadAdapter(DiscoveryFixture.H264Video.class, DiscoveryFixture.Url.class,
                DiscoveryFixture.H264Aweme.class, true);
        assertSame(playing.source, adapter.cleanSource(playing));
        assertThrows(NoSuchMethodException.class, () -> new DownloadAdapter(DiscoveryFixture.H264Video.class,
                DiscoveryFixture.Url.class, DiscoveryFixture.H264Aweme.class, false));
        DiscoveryFixture.CleanOnlyVideo clean = new DiscoveryFixture.CleanOnlyVideo();
        adapter = new DownloadAdapter(DiscoveryFixture.CleanOnlyVideo.class, DiscoveryFixture.Url.class,
                DiscoveryFixture.CleanOnlyAweme.class, true);
        assertSame(clean.source, adapter.cleanSource(clean));
    }

    @Test public void undefinedClassesAndMalformedMetadataDoNotProduceTargets() throws Exception {
        byte[] bytes = fixture();
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(96, 0);
        assertTrue(DownloadTargetDiscovery.findInDex(bytes, VIDEO, URL, AWEME).isEmpty());
        assertThrows(IOException.class, () -> DownloadTargetDiscovery.findInDex(new byte[112], VIDEO, URL, AWEME));
        bytes = fixture(); ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(92, Integer.MAX_VALUE);
        final byte[] corrupt = bytes;
        assertThrows(IOException.class, () -> DownloadTargetDiscovery.findInDex(corrupt, VIDEO, URL, AWEME));
    }

    @Test public void scansBaseAndSplitApksAndIgnoresAssetDex() throws Exception {
        byte[] dex = fixture(); Path base = temporary.newFile("base.apk").toPath();
        Path split = temporary.newFile("split.apk").toPath();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(base))) {
            zip.putNextEntry(new ZipEntry("assets/ignore.dex")); zip.write(new byte[]{1}); zip.closeEntry();
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(split))) {
            zip.putNextEntry(new ZipEntry("classes2.dex")); zip.write(dex); zip.closeEntry();
        }
        assertEquals(2, DownloadTargetDiscovery.findInApks(List.of(base.toFile(), split.toFile()), VIDEO, URL, AWEME).size());
        var cache = temporary.newFolder("discovery-cache");
        var first = DownloadTargetDiscovery.findInApks(List.of(base.toFile(), split.toFile()), VIDEO, URL, AWEME, cache);
        var second = DownloadTargetDiscovery.findInApks(List.of(base.toFile(), split.toFile()), VIDEO, URL, AWEME, cache);
        assertEquals(2, second.size());
        for (int i = 0; i < first.size(); i++) {
            assertEquals(first.get(i).owner, second.get(i).owner);
            assertEquals(first.get(i).methods, second.get(i).methods);
            assertEquals(first.get(i).address, second.get(i).address);
            assertEquals(first.get(i).cache, second.get(i).cache);
            assertEquals(first.get(i).scene, second.get(i).scene);
            assertEquals(first.get(i).watermark, second.get(i).watermark);
        }
    }
}
