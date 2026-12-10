import hashlib
import json
from pathlib import Path
import shutil
import struct
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from external_modules import load_registry
from import_module import import_module
from refresh_catalog import refresh
from repository import ValidationError, json_bytes

MANIFEST = {"id": "dev.example.external", "name": "External module", "description": "An external module",
            "version": "1.0.0", "versionCode": 1, "apiVersion": 1,
            "entrypoint": "dev.example.Module", "targetPackages": ["com.zhiliaoapp.musically"]}
SOURCE = {"id": MANIFEST["id"],
          "descriptorUrl": "https://raw.githubusercontent.com/example/module/main/module.json",
          "issue": "https://github.com/RubCut/TModuled-OFRepo/issues/42",
          "submittedBy": "example"}


class ExternalCatalogTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix=".repository-test-external-catalog-", dir=ROOT)
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        shutil.copytree(ROOT / "site", self.root / "site")
        (self.root / "repository.json").write_bytes(json_bytes({
            "schemaVersion": 1, "name": "Test repository",
            "baseUrl": "https://example.github.io/store/",
            "sourceUrl": "https://github.com/example/store"}))
        (self.root / "module-sources.json").write_bytes(json_bytes({"schemaVersion": 1, "modules": [SOURCE]}))
        self.item = self.fetched()

    def fetched(self, *, version_code=1, digest="a" * 64):
        manifest = {**MANIFEST, "versionCode": version_code}
        descriptor = {**manifest,
                      "downloadUrl": "https://github.com/example/module/releases/download/v1/module.zip",
                      "archiveSha256": digest, "summary": "Catalog card summary", "type": "Загрузки",
                      "tags": ["external"], "license": "AGPL-3.0",
                      "testingAndLimitations": "JVM only; no device test",
                      "authorName": "Example", "sourceUrl": "https://github.com/example/module"}
        return {"source": SOURCE, "descriptor": descriptor, "manifest": manifest, "sha256": digest}

    def run_refresh(self, *, previous=None, fetched=None):
        return refresh(self.root, source_fetcher=lambda source: fetched or self.item,
                       previous={} if previous is None else previous)

    def add_local_package(self, *, version_code=1):
        archive_path = self.root / "local.zip"
        dex = bytearray(112)
        dex[:8] = b"dex\n035\0"
        struct.pack_into("<III", dex, 32, 112, 112, 0x12345678)
        with zipfile.ZipFile(archive_path, "w") as archive:
            archive.writestr("module.json", json_bytes({**MANIFEST, "versionCode": version_code}))
            archive.writestr("classes.dex", dex)
        import_module(self.root, archive_path, {
            "summary": "Local listing", "type": "Interface", "tags": [],
            "authorName": "Example", "sourceUrl": "https://github.com/example/module",
            "updatedAt": "2026-11-30T00:00:00Z"})
        return archive_path.read_bytes(), hashlib.sha256(archive_path.read_bytes()).hexdigest()

    def test_refresh_publishes_external_descriptor_link_and_display_metadata(self):
        result = self.run_refresh()
        index = json.loads((self.root / "dist/catalog.json").read_text())
        web = json.loads((self.root / "dist/data/catalog.json").read_text())
        self.assertEqual([MANIFEST["id"]], [entry["id"] for entry in index["modules"]])
        self.assertEqual(SOURCE["descriptorUrl"], index["modules"][0]["manifestUrl"])
        self.assertEqual("Catalog card summary", index["modules"][0]["description"])
        module = web["modules"][0]
        self.assertEqual("listed", module["status"])
        self.assertEqual("Example", module["author"]["name"])
        self.assertEqual(self.item["sha256"], module["archiveSha256"])
        self.assertEqual(self.item["descriptor"]["downloadUrl"], module["downloadUrl"])
        self.assertEqual(1, result["modules"])

    def test_refresh_never_publishes_version_compatibility(self):
        self.item["descriptor"]["compatibility"] = {"versions": ["48.0.4"], "android": ["15+"]}
        self.run_refresh()
        module = json.loads((self.root / "dist/data/catalog.json").read_text())["modules"][0]
        self.assertNotIn("compatibility", module)

    def test_refresh_accepts_newer_release_and_keeps_same_version_timestamp(self):
        descriptor = self.item["descriptor"]
        old = {"versionCode": 1, "archiveSha256": "a" * 64,
               "updatedAt": "2026-11-30T00:00:00Z", "summary": descriptor["summary"],
               "type": descriptor["type"], "tags": descriptor["tags"], "license": descriptor["license"],
               "testingAndLimitations": descriptor["testingAndLimitations"], "repository": descriptor["sourceUrl"],
               "author": {"name": descriptor["authorName"]}, "compatibility": {}}
        self.run_refresh(previous={MANIFEST["id"]: old})
        module = json.loads((self.root / "dist/data/catalog.json").read_text())["modules"][0]
        self.assertEqual(old["updatedAt"], module["updatedAt"])
        newer = self.fetched(version_code=2, digest="b" * 64)
        self.run_refresh(previous={MANIFEST["id"]: old}, fetched=newer)
        module = json.loads((self.root / "dist/data/catalog.json").read_text())["modules"][0]
        self.assertEqual(2, module["versionCode"])

    def test_refresh_updates_timestamp_when_display_metadata_changes(self):
        old = {"versionCode": 1, "archiveSha256": "a" * 64,
               "updatedAt": "2026-11-30T00:00:00Z", "summary": "An old summary"}
        self.run_refresh(previous={MANIFEST["id"]: old})
        module = json.loads((self.root / "dist/data/catalog.json").read_text())["modules"][0]
        self.assertNotEqual(old["updatedAt"], module["updatedAt"])

    def test_category_alias_normalization_does_not_make_an_unchanged_module_look_updated(self):
        self.item["descriptor"]["type"] = "Interface"
        self.run_refresh()
        first = json.loads((self.root / "dist/data/catalog.json").read_text())["modules"][0]
        self.assertEqual("Интерфейс", first["type"])
        first["type"] = "Interface"
        self.run_refresh(previous={MANIFEST["id"]: first})
        second = json.loads((self.root / "dist/data/catalog.json").read_text())["modules"][0]
        self.assertEqual("Интерфейс", second["type"])
        self.assertEqual(first["updatedAt"], second["updatedAt"])

    def test_refresh_rejects_rollback_and_mutable_reuse_of_version_code(self):
        old = {"versionCode": 2, "archiveSha256": "b" * 64, "updatedAt": "2026-11-30T00:00:00Z"}
        with self.assertRaisesRegex(ValidationError, "rollback"):
            self.run_refresh(previous={MANIFEST["id"]: old})
        same_code_different_hash = self.fetched(version_code=2, digest="c" * 64)
        with self.assertRaisesRegex(ValidationError, "without increasing"):
            self.run_refresh(previous={MANIFEST["id"]: old}, fetched=same_code_different_hash)

    def test_migration_replaces_local_listing_and_preserves_existing_download_urls(self):
        package, digest = self.add_local_package()
        self.run_refresh(fetched=self.fetched(digest=digest))
        index = json.loads((self.root / "dist/catalog.json").read_text())
        web = json.loads((self.root / "dist/data/catalog.json").read_text())
        self.assertEqual([MANIFEST["id"]], [entry["id"] for entry in index["modules"]])
        self.assertEqual(SOURCE["descriptorUrl"], index["modules"][0]["manifestUrl"])
        self.assertEqual(1, len(web["modules"]))
        self.assertEqual("Catalog card summary", web["modules"][0]["summary"])
        old_download = self.root / f"dist/downloads/{MANIFEST['id']}/1/{digest}.zip"
        self.assertEqual(package, old_download.read_bytes())
        self.assertEqual(package, (self.root / f"modules/{MANIFEST['id']}/1/module.zip").read_bytes())
        self.run_refresh(previous={MANIFEST["id"]: web["modules"][0]},
                         fetched=self.fetched(version_code=2, digest="b" * 64))
        updated = json.loads((self.root / "dist/data/catalog.json").read_text())["modules"]
        self.assertEqual(1, len(updated))
        self.assertEqual(2, updated[0]["versionCode"])
        self.assertEqual(package, old_download.read_bytes())

    def test_migration_checks_local_and_published_version_baselines(self):
        _, digest = self.add_local_package(version_code=2)
        published = {MANIFEST["id"]: {"versionCode": 1, "archiveSha256": "a" * 64}}
        with self.assertRaisesRegex(ValidationError, "rollback"):
            self.run_refresh(previous=published)
        with self.assertRaisesRegex(ValidationError, "without increasing"):
            self.run_refresh(previous=published, fetched=self.fetched(version_code=2, digest="b" * 64))
        newer_publication = {MANIFEST["id"]: {"versionCode": 3, "archiveSha256": "c" * 64}}
        with self.assertRaisesRegex(ValidationError, "rollback"):
            self.run_refresh(previous=newer_publication, fetched=self.fetched(version_code=2, digest=digest))

    def test_registry_rejects_duplicate_sources_and_wrong_fields(self):
        (self.root / "module-sources.json").write_bytes(json_bytes({
            "schemaVersion": 1, "modules": [SOURCE, SOURCE]}))
        with self.assertRaisesRegex(ValidationError, "Duplicate"):
            load_registry(self.root)


if __name__ == "__main__":
    unittest.main()
