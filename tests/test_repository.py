import copy
import hashlib
import json
from pathlib import Path
import sys
import struct
import tempfile
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from repository import (ValidationError, build, collect, confined_file, decode_json,
                        inspect_archive, json_bytes, validate_manifest, https_url)
from import_module import import_module

MANIFEST = {"id": "dev.example.banner", "name": "Banner", "description": "Profile appearance",
            "version": "1.0.0", "versionCode": 1, "apiVersion": 1,
            "entrypoint": "dev.example.Banner", "targetPackages": ["com.example.host"]}
LISTING = {"summary": "A banner", "type": "Интерфейс", "tags": ["profile"],
           "authorName": "Example", "sourceUrl": "https://github.com/example/banner",
           "updatedAt": "2026-11-30T00:00:00Z"}


def test_dex():
    data = bytearray(112)
    data[:8] = b"dex\n035\0"
    struct.pack_into("<III", data, 32, 112, 112, 0x12345678)
    return bytes(data)


class RepositoryTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix=".repository-test-", dir=Path(__file__).resolve().parents[1])
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / "site").mkdir()
        (self.root / "site/index.html").write_text("<!doctype html><title>Store</title>")
        (self.root / "repository.json").write_bytes(json_bytes({
            "schemaVersion": 1, "name": "Test repository",
            "baseUrl": "https://example.github.io/store/",
            "sourceUrl": "https://github.com/example/store"}))

    def archive(self, manifest=None, extras=None, dex=None):
        path = self.root / "input.zip"
        with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
            archive.writestr("module.json", json_bytes(manifest or MANIFEST))
            archive.writestr("classes.dex", test_dex() if dex is None else dex)
            for name, value in (extras or {}).items():
                archive.writestr(name, value)
        return path

    def add_module(self, **kwargs):
        return import_module(self.root, self.archive(**kwargs), copy.deepcopy(LISTING))

    def test_empty_repository_has_real_empty_indexes(self):
        build(self.root)
        self.assertEqual([], json.loads((self.root / "dist/catalog.json").read_text())["modules"])
        self.assertEqual([], json.loads((self.root / "dist/data/catalog.json").read_text())["modules"])

    def test_generated_index_has_only_android_supported_fields(self):
        self.add_module()
        index = build(self.root)
        self.assertEqual({"schemaVersion", "name", "updatedAt", "modules"}, set(index))
        self.assertEqual({"id", "name", "description", "manifestUrl"}, set(index["modules"][0]))
        self.assertTrue(index["modules"][0]["manifestUrl"].startswith("https://example.github.io/store/"))

    def test_descriptor_fields_and_archive_hash_match_exact_zip(self):
        self.add_module(extras={"default-config.txt": "country=US\n"})
        build(self.root)
        descriptor = json.loads((self.root / "dist/descriptors/dev.example.banner.json").read_text())
        self.assertEqual(set(MANIFEST) | {"downloadUrl", "archiveSha256", "sourceUrl", "authorName"},
                         set(descriptor))
        for key, value in MANIFEST.items():
            self.assertEqual(value, descriptor[key])
        relative = descriptor["downloadUrl"].split("/store/")[1]
        package = (self.root / "dist" / relative).read_bytes()
        self.assertEqual(hashlib.sha256(package).hexdigest(), descriptor["archiveSha256"])
        self.assertEqual((self.root / "input.zip").read_bytes(), package)

    def test_web_metadata_is_separate_from_install_descriptor(self):
        self.add_module()
        build(self.root)
        web = json.loads((self.root / "dist/data/catalog.json").read_text())
        module = web["modules"][0]
        self.assertEqual("listed", module["status"])
        self.assertEqual("A banner", module["summary"])
        self.assertEqual("Example", module["author"]["name"])
        self.assertEqual("https://example.github.io/store/catalog.json", web["catalogUrl"])

    def test_invalid_module_keeps_previous_build(self):
        self.add_module()
        build(self.root)
        before = (self.root / "dist/catalog.json").read_bytes()
        (self.root / "modules/dev.example.banner/1/module.zip").write_bytes(b"broken")
        with self.assertRaises(ValidationError):
            build(self.root)
        self.assertEqual(before, (self.root / "dist/catalog.json").read_bytes())

    def test_import_does_not_overwrite_existing_version(self):
        self.add_module()
        with self.assertRaisesRegex(ValidationError, "strictly larger"):
            self.add_module()

    def test_import_update_preserves_old_archive(self):
        self.add_module()
        before = (self.root / "modules/dev.example.banner/1/module.zip").read_bytes()
        self.add_module(manifest={**MANIFEST, "versionCode": 2, "version": "1.1.0"})
        self.assertEqual(before, (self.root / "modules/dev.example.banner/1/module.zip").read_bytes())
        self.assertEqual("2/module.zip", json.loads(
            (self.root / "modules/dev.example.banner/listing.json").read_text())["archive"])
        build(self.root)
        old_hash = hashlib.sha256(before).hexdigest()
        self.assertEqual(before, (self.root / f"dist/downloads/dev.example.banner/1/{old_hash}.zip").read_bytes())

    def test_rejects_unexpected_archive_entries(self):
        for name in ("../extra", "folder/classes.dex", "README.md"):
            with self.subTest(name=name), self.assertRaises(ValidationError):
                inspect_archive(self.archive(extras={name: "extra"}))

    def test_rejects_duplicate_zip_entries(self):
        path = self.archive()
        import warnings
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            with zipfile.ZipFile(path, "a") as archive:
                archive.writestr("module.json", json_bytes(MANIFEST))
        with self.assertRaisesRegex(ValidationError, "Duplicate ZIP"):
            inspect_archive(path)

    def test_rejects_invalid_dex_header(self):
        with self.assertRaises(ValidationError):
            inspect_archive(self.archive(dex=b"not dex"))

    def test_rejects_header_only_magic_and_unsupported_dex_versions(self):
        for value in (b"dex\n035\0", b"dex\n036\0" + test_dex()[8:],
                      b"dex\n041\0" + test_dex()[8:], b"dex\n035\0" + bytes(104)):
            with self.subTest(value=value[:8]), self.assertRaises(ValidationError):
                inspect_archive(self.archive(dex=value))

    def test_invalid_import_metadata_leaves_no_module(self):
        for change in ({"updatedAt": "invalid"}, {"unknown": True}, {"tags": "bad"},
                       {"compatibility": {"versions": ["48.0.4"]}}):
            with self.subTest(change=change), self.assertRaises(ValidationError):
                import_module(self.root, self.archive(), {**LISTING, **change})
        self.assertFalse((self.root / "modules/dev.example.banner").exists())

    def test_rejects_invalid_default_config(self):
        with self.assertRaises(ValidationError):
            inspect_archive(self.archive(extras={"default-config.txt": b"\xff"}))

    def test_rejects_duplicate_json_keys_and_non_json_numbers(self):
        for value in (b'{"id":"a","id":"b"}', b'{"value":NaN}', b"\xff"):
            with self.subTest(value=value), self.assertRaises(ValidationError):
                decode_json(value)

    def test_manifest_enforces_module_contract(self):
        for change in ({"id": "../a"}, {"versionCode": True}, {"apiVersion": 2},
                       {"entrypoint": "a/b"}, {"targetPackages": []}, {"unknown": "no"}):
            with self.subTest(change=change), self.assertRaises(ValidationError):
                validate_manifest({**MANIFEST, **change})

    def test_rejects_unsupported_listing_fields(self):
        self.add_module()
        listing = self.root / "modules/dev.example.banner/listing.json"
        value = json.loads(listing.read_text())
        listing.write_bytes(json_bytes({**value, "schemaVersion": 20}))
        with self.assertRaises(ValidationError):
            collect(self.root)

    def test_rejects_version_compatibility_binding(self):
        self.add_module()
        listing = self.root / "modules/dev.example.banner/listing.json"
        value = json.loads(listing.read_text())
        listing.write_bytes(json_bytes({**value, "compatibility": {"versions": ["48.0.4"]}}))
        with self.assertRaises(ValidationError) as caught:
            collect(self.root)
        self.assertIn("must not be bound", str(caught.exception))

    def test_rejects_symlinks_and_escaping_archive_paths(self):
        source = self.archive()
        (self.root / "linked.zip").symlink_to(source)
        for name in ("linked.zip", "../input.zip", str(source)):
            with self.subTest(name=name), self.assertRaises(ValidationError):
                confined_file(self.root, name)

    def test_rejects_static_site_symlinks(self):
        (self.root / "site/leak").symlink_to(self.root / "repository.json")
        with self.assertRaises(ValidationError):
            build(self.root)

    def test_https_urls_reject_userinfo_private_hosts_and_fragments(self):
        for url in ("http://example.com/a", "https://localhost/a", "https://127.0.0.1/a",
                    "https://user:password@example.com/a", "https://example.com/a#fragment",
                    "https://@example.com/a", "https://example.com/#", "https://bad_host.example/a"):
            with self.subTest(url=url), self.assertRaises(ValidationError):
                https_url(url)

    def test_missing_listing_does_not_silently_remove_module(self):
        (self.root / "modules/dev.example.banner").mkdir(parents=True)
        with self.assertRaisesRegex(ValidationError, "needs listing.json"):
            collect(self.root)

    def test_rejects_zip_crc_corruption(self):
        path = self.root / "corrupt.zip"
        with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_STORED) as archive:
            archive.writestr("module.json", json_bytes(MANIFEST))
            archive.writestr("classes.dex", test_dex())
        data = path.read_bytes()
        path.write_bytes(data.replace(b"dex\n035\0", b"dex\n037\0", 1))
        with self.assertRaises(ValidationError):
            inspect_archive(path)

    def test_rejects_zip64_even_with_small_entries(self):
        path = self.root / "zip64.zip"
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("module.json", json_bytes(MANIFEST))
            with archive.open("classes.dex", "w", force_zip64=True) as stream:
                stream.write(test_dex())
        with self.assertRaisesRegex(ValidationError, "ZIP64"):
            inspect_archive(path)

    def test_rejects_oversized_factory_config(self):
        with self.assertRaisesRegex(ValidationError, "Oversized"):
            inspect_archive(self.archive(extras={"default-config.txt": bytes(1024 * 1024 + 1)}))

    def test_rejects_invalid_historical_package(self):
        self.add_module()
        self.add_module(manifest={**MANIFEST, "versionCode": 2})
        (self.root / "modules/dev.example.banner/1/module.zip").write_bytes(b"corrupt old package")
        with self.assertRaises(ValidationError):
            build(self.root)


if __name__ == "__main__":
    unittest.main()
