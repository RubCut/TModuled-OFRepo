import hashlib
import json
from pathlib import Path
import sys
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from repository import collect, inspect_archive

EXPECTED = {"dev.moduled.region", "dev.moduled.always_on_banner", "dev.moduled.ad_block"}


class StandardModulesTest(unittest.TestCase):
    def test_catalog_contains_exactly_the_three_selected_packages(self):
        index, _, artifacts = collect(ROOT)
        self.assertEqual(EXPECTED, {module["id"] for module in index["modules"]})
        self.assertEqual(3, len(artifacts))

    def test_excluded_packages_and_sources_are_absent(self):
        self.assertFalse((ROOT / "modules/dev.moduled.clipboard").exists())
        self.assertFalse((ROOT / "modules/dev.moduled.sample").exists())
        self.assertFalse((ROOT / "modules/dev.moduled.inapp.manager").exists())
        for snapshot in (ROOT / "sources").iterdir():
            if snapshot.is_dir():
                self.assertFalse((snapshot / "clipboard-module").exists())
                self.assertFalse((snapshot / "sample-module").exists())
                self.assertFalse((snapshot / "inapp-manager").exists())

    def test_snapshotted_source_files_have_not_changed(self):
        config = json.loads((ROOT / "standard-modules.json").read_text())
        snapshot = ROOT / "sources" / config["sourceSnapshot"]
        inventory = json.loads((snapshot / "source-files.json").read_text())
        for relative, expected in inventory["sha256"].items():
            with self.subTest(path=relative):
                self.assertEqual(expected, hashlib.sha256((snapshot / relative).read_bytes()).hexdigest())

    def test_packages_match_manifest_config_and_provenance(self):
        config = json.loads((ROOT / "standard-modules.json").read_text())
        snapshot = ROOT / "sources" / config["sourceSnapshot"]
        for module in config["modules"]:
            with self.subTest(module=module["id"]):
                folder = ROOT / "modules" / module["id"]
                listing = json.loads((folder / "listing.json").read_text())
                package = folder / listing["archive"]
                manifest, digest = inspect_archive(package)
                source = snapshot / module["project"] / "src/main/module"
                self.assertEqual(json.loads((source / "module.json").read_text()), manifest)
                with zipfile.ZipFile(package) as archive:
                    self.assertEqual((source / "default-config.txt").read_bytes(), archive.read("default-config.txt"))
                provenance = json.loads((package.parent / "provenance.json").read_text())
                self.assertEqual(digest, provenance["archiveSha256"])
                self.assertEqual(hashlib.sha256((snapshot / "source-files.json").read_bytes()).hexdigest(),
                                 provenance["sourceInventorySha256"])
                self.assertTrue(listing["sourceUrl"].endswith(f"{config['sourceSnapshot']}/{module['project']}"))


if __name__ == "__main__":
    unittest.main()
