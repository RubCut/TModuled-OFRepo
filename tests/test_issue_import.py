import copy
import hashlib
import json
from pathlib import Path
import shutil
import struct
import sys
import tempfile
import unittest
import zipfile
from unittest.mock import Mock
from urllib.request import Request

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from external_modules import (_CheckedRedirects, load_registry, validate_archive_url,
                              validate_descriptor_url, validate_external_descriptor,
                              validate_external_package)
from import_issue import import_submission, parse_submission
from repository import CategoryValidationError, ValidationError, json_bytes

MANIFEST = {"id": "dev.example.module", "name": "Example", "description": "Example module",
            "version": "1.0.0", "versionCode": 1, "apiVersion": 1,
            "entrypoint": "dev.example.Module", "targetPackages": ["com.zhiliaoapp.musically"]}
DESCRIPTOR_URL = "https://raw.githubusercontent.com/example/module/main/module.json"
ARCHIVE_URL = "https://github.com/example/module/releases/download/v1/module.zip"


def test_dex():
    data = bytearray(112)
    data[:8] = b"dex\n035\0"
    struct.pack_into("<III", data, 32, 112, 112, 0x12345678)
    return bytes(data)


class ExternalModuleSubmissionTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix=".repository-test-external-", dir=ROOT)
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        shutil.copyfile(ROOT / "module-sources.json", self.root / "module-sources.json")
        self.manifest = copy.deepcopy(MANIFEST)
        self.archive = self.make_archive()
        self.descriptor = self.make_descriptor()
        self.fields = {
            "Module JSON URL": DESCRIPTOR_URL,
            "Module category": "Загрузки",
            "Confirmations": "- [x] Rights\n- [x] Limitations\n- [X] TikTok",
        }

    def make_archive(self):
        path = self.root / "module.zip"
        with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
            archive.writestr("module.json", json_bytes(self.manifest))
            archive.writestr("classes.dex", test_dex())
        return path

    def make_descriptor(self):
        return {**self.manifest, "downloadUrl": ARCHIVE_URL,
                "archiveSha256": hashlib.sha256(self.archive.read_bytes()).hexdigest(),
                "summary": "A short summary", "type": "Загрузки", "tags": ["download"],
                "license": "AGPL-3.0", "testingAndLimitations": "JVM only; no device testing.",
                "authorName": "Example author", "sourceUrl": "https://github.com/example/module"}

    def issue(self):
        return {
            "number": 42, "url": "https://github.com/RubCut/TModuled-OFRepo/issues/42", "state": "OPEN",
            "labels": [{"name": "module-submission"}], "author": {"login": "example"},
            "updatedAt": "2026-11-30T00:00:00Z",
            "body": "\n\n".join(f"### {key}\n\n{value}" for key, value in self.fields.items())
        }

    def import_it(self):
        return import_submission(
            self.root, self.issue(),
            descriptor_fetcher=lambda url: json_bytes(self.descriptor),
            archive_fetcher=lambda url: self.archive.read_bytes())

    def test_issue_registers_descriptor_only_after_validating_archive(self):
        previous = load_registry(self.root)
        result = self.import_it()
        self.assertEqual(self.manifest["id"], result["id"])
        self.assertEqual(1, result["versionCode"])
        self.assertEqual(self.descriptor["archiveSha256"], result["sha256"])
        self.assertEqual("Загрузки", result["category"])
        registry = load_registry(self.root)
        self.assertEqual(len(previous) + 1, len(registry))
        self.assertTrue(all(source in registry for source in previous))
        registered = next(source for source in registry if source["id"] == self.manifest["id"])
        self.assertEqual(DESCRIPTOR_URL, registered["descriptorUrl"])
        self.assertEqual(self.issue()["url"], registered["issue"])
        self.assertEqual("example", registered["submittedBy"])
        self.assertNotIn("license", registered)
        self.assertFalse((self.root / "modules").exists())

    def test_downloaded_archive_must_match_descriptor_manifest_hash_and_tiktok_target(self):
        for change in (
            {"archiveSha256": "a" * 64},
            {"name": "Changed name"},
        ):
            with self.subTest(change=change):
                self.descriptor.update(change)
                with self.assertRaises(ValidationError):
                    self.import_it()
                self.descriptor = self.make_descriptor()
        self.manifest["targetPackages"] = ["com.other.app"]
        self.archive = self.make_archive()
        self.descriptor = self.make_descriptor()
        with self.assertRaisesRegex(ValidationError, "TikTok only"):
            self.import_it()

    def test_unknown_or_missing_issue_category_is_rejected_before_any_download_or_registry_write(self):
        baseline = (self.root / "module-sources.json").read_bytes()
        for category in ["Новая категория", "_No response_", "", "Unknown"]:
            self.fields["Module category"] = category
            descriptor_fetcher, archive_fetcher = Mock(), Mock()
            with self.subTest(category=category), self.assertRaises(CategoryValidationError):
                import_submission(self.root, self.issue(), descriptor_fetcher=descriptor_fetcher, archive_fetcher=archive_fetcher)
            descriptor_fetcher.assert_not_called()
            archive_fetcher.assert_not_called()
            self.assertEqual(baseline, (self.root / "module-sources.json").read_bytes())
        del self.fields["Module category"]
        with self.assertRaisesRegex(CategoryValidationError, "Module category"):
            self.import_it()

    def test_unknown_descriptor_category_or_mismatch_rejects_before_zip_download_and_registration(self):
        baseline = (self.root / "module-sources.json").read_bytes()
        for category in ["Some new category", "Интерфейс"]:
            self.descriptor["type"] = category
            archive_fetcher = Mock()
            with self.subTest(category=category), self.assertRaises(CategoryValidationError):
                import_submission(self.root, self.issue(), descriptor_fetcher=lambda url: json_bytes(self.descriptor),
                                  archive_fetcher=archive_fetcher)
            archive_fetcher.assert_not_called()
            self.assertEqual(baseline, (self.root / "module-sources.json").read_bytes())

    def test_approved_english_alias_matches_the_issue_category(self):
        self.fields["Module category"] = "Интерфейс"
        self.descriptor["type"] = "Interface"
        self.assertEqual("Интерфейс", self.import_it()["category"])

    def test_registered_ids_and_urls_are_unique(self):
        self.import_it()
        with self.assertRaisesRegex(ValidationError, "already registered"):
            self.import_it()

    def test_issue_requires_correct_repository_open_state_and_submission_label(self):
        for changes in ({"url": "https://github.com/other/repo/issues/42"}, {"number": True},
                        {"state": "CLOSED"}, {"labels": []}):
            with self.subTest(changes=changes), self.assertRaises(ValidationError):
                parse_submission({**self.issue(), **changes})

    def test_form_rejects_missing_duplicate_or_unchecked_fields(self):
        issue = self.issue()
        issue["body"] += "\n\n### Module JSON URL\n\n" + DESCRIPTOR_URL
        with self.assertRaisesRegex(ValidationError, "duplicate"):
            parse_submission(issue)
        self.fields["Confirmations"] = "- [ ] Rights\n- [x] Limitations\n- [x] TikTok"
        with self.assertRaisesRegex(ValidationError, "confirmations"):
            parse_submission(self.issue())

    def test_only_raw_github_module_json_and_direct_github_zip_urls_are_accepted(self):
        self.assertEqual(DESCRIPTOR_URL, validate_descriptor_url(DESCRIPTOR_URL))
        self.assertEqual(ARCHIVE_URL, validate_archive_url(ARCHIVE_URL, initial=True))
        for url in ("https://github.com/example/module/blob/main/module.json",
                    "http://raw.githubusercontent.com/example/module/main/module.json",
                    "https://raw.githubusercontent.com.evil.example/example/module/main/module.json",
                    "https://raw.githubusercontent.com/example/module/main/module.json?x=1"):
            with self.subTest(url=url), self.assertRaises(ValidationError):
                validate_descriptor_url(url)
        for url in ("https://evil.example/module.zip", "https://github.com.evil.example/a.zip",
                    "https://github.com/example/module/archive/refs/heads/main.zip"):
            with self.subTest(url=url), self.assertRaises(ValidationError):
                validate_archive_url(url, initial=True)

    def test_external_descriptor_and_package_contract(self):
        manifest = validate_external_descriptor(self.descriptor)
        self.assertEqual(self.manifest, manifest)
        checked, digest = validate_external_package(self.descriptor, self.archive)
        self.assertEqual(self.manifest, checked)
        self.assertEqual(self.descriptor["archiveSha256"], digest)

    def test_each_external_redirect_is_checked_against_the_download_host_allowlist(self):
        redirects = _CheckedRedirects({"github.com"})
        request = Request(ARCHIVE_URL)
        for target in ("https://evil.example/module.zip", "http://github.com/module.zip",
                       "https://127.0.0.1/module.zip"):
            with self.subTest(target=target), self.assertRaises(ValidationError):
                redirects.redirect_request(request, None, 302, "Found", {}, target)


if __name__ == "__main__":
    unittest.main()
