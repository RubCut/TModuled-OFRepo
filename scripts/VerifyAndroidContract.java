import dev.moduled.core.ArchiveValidator;
import dev.moduled.core.CatalogIndex;
import dev.moduled.core.RemoteDescriptor;
import dev.moduled.core.Result;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Optional JVM check against the actual app validators, without changing/building the app. */
public final class VerifyAndroidContract {
    private static <T> T require(Result<T> result) {
        if (!result.isOk()) {
            throw new IllegalStateException(result.errorCode() + ": " + result.errorMessage());
        }
        return result.value();
    }

    public static void main(String[] args) throws Exception {
        Path dist = Path.of(args.length == 0 ? "dist" : args[0]);
        CatalogIndex catalog = require(CatalogIndex.validate(Files.readAllBytes(dist.resolve("catalog.json"))));
        for (CatalogIndex.Entry entry : catalog.modules) {
            RemoteDescriptor descriptor = require(RemoteDescriptor.validate(
                    Files.readAllBytes(dist.resolve("descriptors").resolve(entry.id + ".json"))));
            if (!entry.id.equals(descriptor.manifest.id)) throw new IllegalStateException("ID mismatch");
            String urlPath = URI.create(descriptor.downloadUrl).getPath();
            int offset = urlPath.indexOf("/downloads/");
            if (offset < 0) throw new IllegalStateException("Missing local download path");
            Path archive = dist.resolve(urlPath.substring(offset + 1));
            require(RemoteDescriptor.matchesArchiveManifest(descriptor,
                    require(ArchiveValidator.validateModulePackage(archive))));
            String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(archive)));
            if (!sha256.equals(descriptor.archiveSha256)) throw new IllegalStateException("SHA-256 mismatch");
            System.out.println("Android validators accepted index + descriptor + ZIP: " + entry.id);
        }
    }
}
