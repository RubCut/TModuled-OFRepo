from pathlib import Path
import re
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from repository import CategoryValidationError, collect, module_categories, module_category


class ModuleCategoryTest(unittest.TestCase):
    def test_registry_accepts_canonical_labels_ids_and_english_aliases(self):
        categories = module_categories()
        self.assertEqual(5, len(categories))
        for category in categories:
            for value in (category["id"], category["label"], *category["aliases"]):
                with self.subTest(value=value):
                    self.assertEqual(category, module_category(f"  {value.upper()}  "))
        for value in (None, "", "Video", "Interface<script>", {"id": "interface"}):
            with self.subTest(value=value), self.assertRaisesRegex(CategoryValidationError, "Допустимые категории"):
                module_category(value)

    def test_form_dropdown_and_author_docs_match_the_category_registry(self):
        form = (ROOT / ".github/ISSUE_TEMPLATE/module.yml").read_text()
        category_block = form.split("label: Module category\n", 1)[1].split("    validations:", 1)[0]
        options = re.findall(r"^        - (.+)$", category_block, re.MULTILINE)
        self.assertEqual([item["label"] for item in module_categories()], options)
        for item in module_categories():
            self.assertIn(f'<strong>{item["label"]}</strong>', (ROOT / "site/author-guide.html").read_text())
            self.assertIn(f'`{item["label"]}`', (ROOT / "docs/EXTERNAL_MODULE_DESCRIPTOR.md").read_text())

    def test_built_web_categories_are_canonical_and_archives_are_unchanged(self):
        _, web, artifacts = collect(ROOT)
        self.assertEqual(module_categories(), web["categories"])
        modules = {module["id"]: module for module in web["modules"]}
        self.assertEqual("Интерфейс", modules["dev.moduled.tiktok_you_badges"]["type"])
        self.assertEqual("Публикации", modules["dev.moduled.unlimited_hashtags"]["type"])
        self.assertTrue(artifacts)


if __name__ == "__main__":
    unittest.main()
