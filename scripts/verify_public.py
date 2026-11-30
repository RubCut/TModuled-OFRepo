#!/usr/bin/env python3
"""Check the published HTTPS site, metadata, exact ZIP hashes and source links."""
import argparse
import hashlib
import json
from pathlib import Path
import sys
import tempfile
from urllib.parse import urljoin
from urllib.request import Request, urlopen
from repository import ValidationError, inspect_archive, require, https_url, MANIFEST_FIELDS


def download(url, limit=64 * 1024 * 1024):
    https_url(url)
    request = Request(url, headers={"User-Agent": "TModuled-OFRepo-verifier", "Accept": "*/*"})
    with urlopen(request, timeout=30) as response:
        https_url(response.url)
        data = response.read(limit + 1)
        require(len(data) <= limit, f"Oversized response: {url}")
        return data


def verify(root, base):
    config = json.loads((root / "standard-modules.json").read_text())
    expected = {module["id"] for module in config["modules"]}
    index = json.loads(download(urljoin(base, "catalog.json"), 2 * 1024 * 1024))
    web = json.loads(download(urljoin(base, "data/catalog.json"), 2 * 1024 * 1024))
    require({module["id"] for module in index["modules"]} == expected, "Unexpected public module IDs")
    require({module["id"] for module in web["modules"]} == expected, "Unexpected public web module IDs")
    require(set(index) == {"schemaVersion", "name", "updatedAt", "modules"}, "Unsupported public index fields")
    for resource in ("", "author-guide.html", "styles.css", "app.js", "catalog-model.mjs", "app-logo.svg"):
        require(bool(download(urljoin(base, resource), 2 * 1024 * 1024)), f"Empty public resource: {resource}")
    with tempfile.TemporaryDirectory(prefix=".repository-test-public-", dir=root) as temporary:
        for entry in index["modules"]:
            descriptor = json.loads(download(entry["manifestUrl"], 256 * 1024))
            require(descriptor["id"] == entry["id"], "Descriptor ID mismatch")
            data = download(descriptor["downloadUrl"])
            digest = hashlib.sha256(data).hexdigest()
            require(digest == descriptor["archiveSha256"], "Downloaded ZIP SHA-256 mismatch")
            folder = root / "modules" / entry["id"]
            listing = json.loads((folder / "listing.json").read_text())
            require(data == (folder / listing["archive"]).read_bytes(), "Public ZIP differs from Git source package")
            package = Path(temporary) / "module.zip"
            package.write_bytes(data)
            manifest, _ = inspect_archive(package)
            require(manifest == {field: descriptor[field] for field in MANIFEST_FIELDS}, "Public manifest mismatch")
            require(bool(download(descriptor["sourceUrl"], 4 * 1024 * 1024)), "Source link unavailable")
            print(f"Verified public ZIP + descriptor + sources: {entry['id']} ({len(data)} bytes, SHA-256 {digest})")
    print(f"Public site and catalog verified: {base}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="https://rubcut.github.io/TModuled-OFRepo/")
    args = parser.parse_args()
    try:
        verify(Path(__file__).resolve().parents[1], args.base_url)
    except (ValidationError, OSError, ValueError) as error:
        print(f"Public verification failed: {error}", file=sys.stderr)
        sys.exit(1)
