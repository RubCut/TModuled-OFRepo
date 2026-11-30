from html.parser import HTMLParser
from pathlib import Path
import shutil
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from repository import build


class Document(HTMLParser):
    def __init__(self, text):
        super().__init__()
        self.ids, self.links = [], []
        self.feed(text)

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if "id" in attrs:
            self.ids.append(attrs["id"])
        for field in ("href", "src"):
            if field in attrs:
                self.links.append(attrs[field])


class SiteTest(unittest.TestCase):
    def test_pages_state_that_patcher_is_tiktok_only(self):
        for name in ("index.html", "author-guide.html"):
            self.assertIn("Наш патчер предназначен только для TikTok",
                          (ROOT / "site" / name).read_text())

    def test_application_logo_and_favicon_are_shared_by_both_pages(self):
        svg = ET.parse(ROOT / "site/app-logo.svg").getroot()
        self.assertEqual("0 0 108 108", svg.attrib["viewBox"])
        paths = svg.findall("{http://www.w3.org/2000/svg}path")
        self.assertEqual(["#17161B", "#C6BFFF", "#4F46E5", "#2B2C63"],
                         [path.attrib["fill"] for path in paths])
        for name, count in (("index.html", 2), ("author-guide.html", 1)):
            text = (ROOT / "site" / name).read_text()
            self.assertEqual(count, text.count('class="brand-mark" src="app-logo.svg"'))
            self.assertIn('<link rel="icon" type="image/svg+xml" href="app-logo.svg">', text)

    def test_generated_site_local_links_and_anchors_exist(self):
        with tempfile.TemporaryDirectory(prefix=".repository-test-", dir=ROOT) as temporary:
            root = Path(temporary)
            shutil.copytree(ROOT / "site", root / "site")
            shutil.copyfile(ROOT / "repository.json", root / "repository.json")
            build(root)
            output = root / "dist"
            documents = {path: Document(path.read_text()) for path in output.glob("*.html")}
            for path, document in documents.items():
                self.assertEqual(len(document.ids), len(set(document.ids)), f"Duplicate IDs in {path.name}")
                for value in document.links:
                    url = urlsplit(value)
                    if url.scheme or url.netloc:
                        continue
                    target = path.parent / url.path if url.path else path
                    self.assertTrue(target.is_file(), f"Broken link: {path.name} -> {value}")
                    if url.fragment and target in documents:
                        self.assertIn(url.fragment, documents[target].ids, f"Missing anchor: {value}")


if __name__ == "__main__":
    unittest.main()
