#!/usr/bin/env python3
"""Copy a reviewed module package into this repository; no network or code execution."""
import argparse
from datetime import datetime, timezone
from pathlib import Path
import shutil
import sys
import tempfile
from repository import (ValidationError, confined_file, inspect_archive, json_bytes, load_listing,
                        require, validate_listing)


def import_module(root, archive, listing):
    manifest, digest = inspect_archive(archive)
    metadata = {**listing, "archive": f"{manifest['versionCode']}/module.zip"}
    validate_listing(metadata)  # Reject all invalid metadata before making directories.
    require(not (root / "modules").is_symlink(), "modules must not be a symlink")
    folder = root / "modules" / manifest["id"]
    require(not folder.is_symlink(), "Module folder must not be a symlink")
    current = folder / "listing.json"
    if current.exists():
        previous = load_listing(current)
        require(not current.is_symlink(), "Listing must not be a symlink")
        old_manifest, _ = inspect_archive(confined_file(folder, previous["archive"]))
        require(manifest["versionCode"] > old_manifest["versionCode"],
                "Updates require a strictly larger versionCode; published ZIPs are immutable")
    version_dir = folder / str(manifest["versionCode"])
    require(not version_dir.exists() and not version_dir.is_symlink(),
            "Version directory already exists; refusing to overwrite it")
    folder.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".import-", dir=folder) as temporary:
        staging = Path(temporary)
        target = staging / "version/module.zip"
        target.parent.mkdir()
        shutil.copyfile(archive, target)
        _, copied_hash = inspect_archive(target)
        require(copied_hash == digest, "Archive changed during import")
        metadata_file = staging / "listing.json"
        metadata_file.write_bytes(json_bytes(metadata))
        target.parent.rename(version_dir)
        metadata_file.replace(current)
    return manifest["id"], digest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--summary", required=True)
    parser.add_argument("--type", default="Интерфейс")
    parser.add_argument("--author", required=True)
    parser.add_argument("--author-url")
    parser.add_argument("--source-url", required=True, help="Public HTTPS source code URL")
    parser.add_argument("--tag", action="append", default=[])
    parser.add_argument("--tested-version", action="append", default=[])
    args = parser.parse_args()
    listing = {"summary": args.summary, "type": args.type, "authorName": args.author,
               "sourceUrl": args.source_url, "tags": args.tag,
               "updatedAt": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
               "compatibility": {"versions": args.tested_version}}
    if args.author_url:
        listing["authorUrl"] = args.author_url
    mid, digest = import_module(Path(__file__).resolve().parent.parent, args.archive, listing)
    print(f"Imported {mid}; SHA-256: {digest}\nReview modules/{mid}/listing.json, then run npm run build.")


if __name__ == "__main__":
    try:
        main()
    except (ValidationError, OSError) as error:
        print(f"Import failed: {error}", file=sys.stderr)
        sys.exit(1)
