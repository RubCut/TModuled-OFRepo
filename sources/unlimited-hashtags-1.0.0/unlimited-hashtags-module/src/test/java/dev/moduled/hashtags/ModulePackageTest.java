package dev.moduled.hashtags;

import static org.junit.Assert.*;

import dev.moduled.core.ArchiveValidator;
import dev.moduled.core.ConfigValidator;
import dev.moduled.core.DexValidator;
import dev.moduled.core.ManifestValidator;
import dev.moduled.core.ModuleManifest;
import dev.moduled.core.Result;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ModulePackageTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void zipAndExtractedDexPassCurrentProductionValidators() throws Exception {
        Result<ArchiveValidator.ValidatedArchive> archive = ArchiveValidator.validate(
                Path.of(System.getProperty("hashtags.modulePackage")));
        assertTrue(archive.errorMessage(), archive.isOk());
        assertEquals(Set.of("module.json", "classes.dex", "default-config.txt"), archive.value().names());
        Result<ModuleManifest> manifest = ManifestValidator.validate(archive.value().get("module.json"));
        assertTrue(manifest.errorMessage(), manifest.isOk());
        assertEquals("dev.moduled.unlimited_hashtags", manifest.value().id);
        assertEquals(1, manifest.value().apiVersion);
        assertTrue(manifest.value().targetsPackage("com.zhiliaoapp.musically"));
        byte[] dex = archive.value().get("classes.dex");
        assertTrue(DexValidator.validate(dex).isOk());
        Path extracted = temporary.newFile("classes.dex").toPath(); Files.write(extracted, dex);
        assertTrue(DexValidator.validateFile(extracted).isOk());
        byte[] config = archive.value().get("default-config.txt");
        assertTrue(ConfigValidator.validate(config).isOk());
        assertTrue(UnlimitedHashtagsModule.enabled(new String(config, java.nio.charset.StandardCharsets.UTF_8)));
        boolean entrypoint = false;
        String expected = "L" + manifest.value().entrypoint.replace('.', '/') + ";";
        for (ClassDef type : new DexBackedDexFile(Opcodes.getDefault(), dex).getClasses()) {
            assertTrue("Unexpected class in module DEX: " + type.getType(),
                    type.getType().startsWith("Ldev/moduled/hashtags/"));
            if (type.getType().equals(expected)) {
                entrypoint = true;
                assertTrue(type.getInterfaces().contains("Ldev/moduled/api/TModule;"));
            }
        }
        assertTrue(entrypoint);
    }
}
