package dev.moduled.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** CFG-05: сохранение транзакционно; temp-файлы не остаются в хранилище. */
public class AtomicFileTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void writesContentAndCreatesParents() throws IOException {
        Path target = tmp.getRoot().toPath().resolve("modules/region.module/config.txt");
        byte[] data = "region = us\r\n".getBytes(StandardCharsets.UTF_8);

        Result<Void> result = AtomicFile.write(target, data);
        assertTrue(result.errorMessage(), result.isOk());
        assertArrayEquals(data, Files.readAllBytes(target));
    }

    @Test
    public void overwriteIsCompleteNotMixed() throws IOException {
        Path target = tmp.getRoot().toPath().resolve("config.txt");
        byte[] first = "aaaaaaaaaaaaaaaa".getBytes(StandardCharsets.UTF_8);
        byte[] second = "bb".getBytes(StandardCharsets.UTF_8);
        assertTrue(AtomicFile.write(target, first).isOk());
        assertTrue(AtomicFile.write(target, second).isOk());
        assertArrayEquals(second, Files.readAllBytes(target));
    }

    @Test
    public void leavesNoTemporaryFiles() throws IOException {
        Path dir = tmp.getRoot().toPath();
        assertTrue(AtomicFile.write(dir.resolve("config.txt"), "x".getBytes(StandardCharsets.UTF_8)).isOk());
        try (var stream = Files.list(dir)) {
            stream.forEach(path -> assertFalse("temp file left behind: " + path,
                    path.getFileName().toString().endsWith(".tmp")));
        }
    }

    @Test
    public void rejectsBadInput() {
        assertEquals("WRITE_NO_TARGET", AtomicFile.write(null, new byte[0]).errorCode());
        Path target = tmp.getRoot().toPath().resolve("config.txt");
        assertEquals("WRITE_NULL_DATA", AtomicFile.write(target, null).errorCode());
    }

    @Test
    public void allowsEmptyFile() throws IOException {
        Path target = tmp.getRoot().toPath().resolve("empty.txt");
        assertTrue(AtomicFile.write(target, new byte[0]).isOk());
        assertEquals(0, Files.size(target));
    }

    @Test public void identicalCacheContentsAreNotRewritten() throws IOException {
        Path target = tmp.getRoot().toPath().resolve("cache.txt");
        byte[] data = new byte[20_000];
        assertTrue(AtomicFile.writeIfChanged(target, data).isOk());
        var stamp = java.nio.file.attribute.FileTime.fromMillis(1_000_000);
        Files.setLastModifiedTime(target, stamp);
        assertTrue(AtomicFile.writeIfChanged(target, data).isOk());
        assertEquals(stamp, Files.getLastModifiedTime(target));
        data[data.length - 1] = 1;
        assertTrue(AtomicFile.writeIfChanged(target, data).isOk());
        assertArrayEquals(data, Files.readAllBytes(target));
        assertFalse(stamp.equals(Files.getLastModifiedTime(target)));
    }

    @Test public void unchangedEmptyCacheAndInvalidInputAreHandled() throws IOException {
        Path target = tmp.getRoot().toPath().resolve("cache.txt");
        assertTrue(AtomicFile.writeIfChanged(target, new byte[0]).isOk());
        var stamp = java.nio.file.attribute.FileTime.fromMillis(1_000_000);
        Files.setLastModifiedTime(target, stamp);
        assertTrue(AtomicFile.writeIfChanged(target, new byte[0]).isOk());
        assertEquals(stamp, Files.getLastModifiedTime(target));
        assertEquals("WRITE_NO_TARGET", AtomicFile.writeIfChanged(null, new byte[0]).errorCode());
        assertEquals("WRITE_NULL_DATA", AtomicFile.writeIfChanged(target, null).errorCode());
    }
}
