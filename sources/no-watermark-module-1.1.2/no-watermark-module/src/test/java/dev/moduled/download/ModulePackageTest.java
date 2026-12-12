package dev.moduled.download;

import static org.junit.Assert.*;

import dev.moduled.core.ArchiveValidator;
import dev.moduled.core.ConfigValidator;
import dev.moduled.core.DexValidator;
import dev.moduled.core.ManifestValidator;
import dev.moduled.core.ModuleManifest;
import dev.moduled.core.Result;
import java.nio.file.Path;
import java.util.Set;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.junit.Test;

public class ModulePackageTest {
    @Test public void builtZipPassesProductionValidationAndContainsOnlyModuleClasses() {
        Result<ArchiveValidator.ValidatedArchive> archive = ArchiveValidator.validate(
                Path.of(System.getProperty("download.modulePackage")));
        assertTrue(archive.errorMessage(), archive.isOk());
        assertEquals(Set.of("module.json", "classes.dex", "default-config.txt"), archive.value().names());
        Result<ModuleManifest> manifest = ManifestValidator.validate(archive.value().get("module.json"));
        assertTrue(manifest.errorMessage(), manifest.isOk());
        assertEquals("dev.moduled.no_watermark", manifest.value().id);
        assertEquals(1, manifest.value().apiVersion);
        assertTrue(manifest.value().targetsPackage("com.zhiliaoapp.musically"));
        byte[] dex = archive.value().get("classes.dex");
        assertTrue(DexValidator.validate(dex).isOk());
        byte[] config = archive.value().get("default-config.txt");
        assertTrue(ConfigValidator.validate(config).isOk());
        boolean entrypoint = false;
        String declared = "L" + manifest.value().entrypoint.replace('.', '/') + ";";
        for (ClassDef type : new DexBackedDexFile(Opcodes.getDefault(), dex).getClasses()) {
            assertTrue("Unexpected bundled class: " + type.getType(),
                    type.getType().startsWith("Ldev/moduled/download/")
                            || type.getType().startsWith("Ldev/moduled/discovery/"));
            if (type.getType().equals(declared)) {
                entrypoint = true;
                assertTrue(type.getInterfaces().contains("Ldev/moduled/api/TModule;"));
            }
        }
        assertTrue(entrypoint);
    }
}
