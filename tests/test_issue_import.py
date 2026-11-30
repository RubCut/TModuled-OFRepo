import copy
import hashlib
import json
from pathlib import Path
import shutil
import sys
import tempfile
import unittest
from unittest.mock import patch
from urllib.request import Request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from import_issue import AssetRedirects, archive_url, import_submission, parse_submission
from repository import ValidationError, build, json_bytes
from verify_public import verify
from test_repository import MANIFEST, test_dex


class IssueImportTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix=".repository-test-issue-", dir=ROOT)
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        shutil.copytree(ROOT / "site", self.root / "site")
        shutil.copyfile(ROOT / "repository.json", self.root / "repository.json")
        self.manifest = {**MANIFEST, "targetPackages": ["com.zhiliaoapp.musically"]}
        self.archive = self.root / "submitted.zip"
        self.make_archive()
        self.fields = {
            "Module ID": self.manifest["id"], "Summary": "A submitted module", "Category": "Интерфейс",
            "Author": "Example", "Source URL": "https://github.com/example/module/tree/v1",
            "ZIP URL": "https://github.com/example/module/releases/download/v1/module.zip",
            "SHA-256": self.digest(), "License": "AGPL-3.0; upstream attribution preserved",
            "Testing and limitations": "JVM only; no device testing. No network access.",
            "Tags": "profile, appearance", "Confirmations": "- [x] Rights\n- [x] Limitations\n- [X] TikTok"
        }

    def make_archive(self):
        with zipfile.ZipFile(self.archive, "w") as package:
            package.writestr("module.json", json_bytes(self.manifest))
            package.writestr("classes.dex", test_dex())

    def digest(self):
        return hashlib.sha256(self.archive.read_bytes()).hexdigest()

    def issue(self):
        return {
            "number": 42, "url": "https://github.com/RubCut/TModuled-OFRepo/issues/42", "state": "OPEN",
            "labels": [{"name": "module-submission"}], "author": {"login": "example"},
            "updatedAt": "2026-11-30T00:00:00Z",
            "body": "\n\n".join(f"### {key}\n\n{value}" for key, value in self.fields.items())
        }

    def download(self, url, target):
        self.assertEqual(self.fields["ZIP URL"], url)
        target.write_bytes(self.archive.read_bytes())

    def do_import(self, **kwargs):
        return import_submission(self.root, self.issue(), self.fields["SHA-256"], downloader=self.download, **kwargs)

    def test_reviewed_issue_becomes_installable_catalog_and_preserves_provenance(self):
        result = self.do_import()
        self.assertEqual(self.digest(), result["sha256"])
        folder = self.root / "modules" / self.manifest["id"]
        self.assertEqual(self.archive.read_bytes(), (folder / "1/module.zip").read_bytes())
        provenance = json.loads((folder / "1/submission.json").read_text())
        self.assertEqual(self.issue()["url"], provenance["issue"])
        self.assertEqual("example", provenance["submittedBy"])
        self.assertEqual(self.fields["License"], provenance["license"])
        self.assertEqual(self.fields["Testing and limitations"], provenance["testingAndLimitations"])
        index = build(self.root)
        self.assertEqual([self.manifest["id"]], [entry["id"] for entry in index["modules"]])

    def test_update_retains_old_zip_and_rejects_duplicate_version(self):
        self.do_import()
        first = (self.root / "modules" / self.manifest["id"] / "1/module.zip").read_bytes()
        with self.assertRaisesRegex(ValidationError, "strictly larger"):
            self.do_import()
        self.manifest.update(versionCode=2, version="1.1")
        self.make_archive()
        self.fields["SHA-256"] = self.digest()
        self.do_import()
        self.assertEqual(first, (self.root / "modules" / self.manifest["id"] / "1/module.zip").read_bytes())
        build(self.root)

    def test_public_verification_accepts_new_submitted_ids_and_rejects_missing_ones(self):
        self.do_import()
        build(self.root)
        base = "https://rubcut.github.io/TModuled-OFRepo/"
        def published(url, limit=64 * 1024 * 1024):
            if not url.startswith(base):
                return b"Public source repository"
            relative = url[len(base):] or "index.html"
            return (self.root / "dist" / relative).read_bytes()
        with patch("verify_public.download", side_effect=published):
            verify(self.root, base)
            index = self.root / "dist/catalog.json"
            content = json.loads(index.read_text())
            content["modules"] = []
            index.write_bytes(json_bytes(content))
            with self.assertRaisesRegex(ValidationError, "Unexpected public module IDs"):
                verify(self.root, base)

    def test_changed_issue_hash_is_rejected_before_download(self):
        issue = self.issue()
        self.fields["SHA-256"] = "b" * 64
        with self.assertRaisesRegex(ValidationError, "changed since review"):
            import_submission(self.root, issue, self.fields["SHA-256"], downloader=lambda *_: self.fail("Downloaded unreviewed issue"))
        self.assertFalse((self.root / "modules").exists())

    def test_automatic_import_accepts_declared_digest_with_prefix_and_verifies_bytes(self):
        self.fields["SHA-256"] = "sha256:" + self.digest().upper()
        result = import_submission(self.root, self.issue(), downloader=self.download)
        self.assertEqual(self.digest(), result["sha256"])

    def test_automatic_import_rejects_wrong_declared_digest(self):
        self.fields["SHA-256"] = "sha256:" + "a" * 64
        with self.assertRaisesRegex(ValidationError, "differs from reviewed/declared"):
            import_submission(self.root, self.issue(), downloader=self.download)
        self.assertFalse((self.root / "modules").exists())

    def test_changed_download_or_id_leaves_no_module(self):
        reviewed = self.digest()
        self.manifest.update(description="Changed bytes")
        self.make_archive()
        with self.assertRaisesRegex(ValidationError, "differs from reviewed"):
            self.do_import()
        self.fields["SHA-256"] = self.digest()
        self.fields["Module ID"] = "dev.someone.else"
        with self.assertRaisesRegex(ValidationError, "ID differs"):
            self.do_import()
        self.assertNotEqual(reviewed, self.digest())
        self.assertFalse((self.root / "modules").exists())

    def test_other_hosts_and_unsupported_api_never_enter_catalog(self):
        for changes in ({"targetPackages": ["com.other.app"]}, {"apiVersion": 2}):
            with self.subTest(changes=changes):
                self.manifest.update(changes)
                self.make_archive()
                self.fields["SHA-256"] = self.digest()
                with self.assertRaises(ValidationError):
                    self.do_import()
                self.assertFalse((self.root / "modules").exists())

    def test_issue_requires_our_repository_open_state_and_submission_label(self):
        for changes in ({"url": "https://github.com/other/repo/issues/42"}, {"number": True},
                        {"state": "CLOSED"}, {"labels": []}):
            with self.subTest(changes=changes), self.assertRaises(ValidationError):
                parse_submission({**self.issue(), **changes}, self.digest())

    def test_duplicate_fields_unchecked_terms_and_missing_fields_are_rejected(self):
        original = copy.deepcopy(self.fields)
        for key in ("Source URL", "License", "SHA-256"):
            self.fields = {k: v for k, v in original.items() if k != key}
            with self.subTest(key=key), self.assertRaises(ValidationError):
                parse_submission(self.issue(), self.digest())
        self.fields = original
        issue = self.issue()
        issue["body"] += "\n\n### ZIP URL\n\nhttps://github.com/other/repo/releases/download/v1/module.zip"
        with self.assertRaisesRegex(ValidationError, "duplicate"):
            parse_submission(issue, self.digest())
        self.fields["Confirmations"] = "- [ ] Rights\n- [x] Limitations\n- [x] TikTok"
        with self.assertRaisesRegex(ValidationError, "confirmations"):
            parse_submission(self.issue(), self.digest())

    def test_issue_attachment_and_release_urls_work_but_private_or_unrelated_urls_do_not(self):
        for url in (self.fields["ZIP URL"], "https://github.com/user-attachments/files/123/module.zip"):
            self.assertEqual(url, archive_url(url, initial=True))
        for url in ("http://github.com/user-attachments/files/123/module.zip", "https://127.0.0.1/module.zip",
                    "https://github.com.evil.example/a.zip", "https://github.com/example/repo/blob/main/module.zip",
                    "https://github.com/user-attachments/files/123/module.zip?x=1",
                    "https://example.com/module.zip", "https://user:pass@github.com/a.zip"):
            with self.subTest(url=url), self.assertRaises(ValidationError):
                archive_url(url, initial=True)

    def test_each_redirect_is_checked_before_requesting_it(self):
        request = Request(self.fields["ZIP URL"])
        redirects = AssetRedirects()
        for url in ("https://evil.example/module.zip", "http://github.com/module.zip", "https://169.254.169.254/a"):
            with self.subTest(url=url), self.assertRaises(ValidationError):
                redirects.redirect_request(request, None, 302, "Found", {}, url)
        redirected = redirects.redirect_request(request, None, 302, "Found", {},
                "https://release-assets.githubusercontent.com/asset?signature=public")
        self.assertEqual("release-assets.githubusercontent.com", redirected.host)

    def test_shell_syntax_in_metadata_is_preserved_as_data(self):
        self.fields["Summary"] = '$(touch /never-execute); `echo data` <script>alert(1)</script>'
        self.do_import()
        listing = json.loads((self.root / "modules" / self.manifest["id"] / "listing.json").read_text())
        self.assertEqual(self.fields["Summary"], listing["summary"])
        build(self.root)


if __name__ == "__main__":
    unittest.main()
